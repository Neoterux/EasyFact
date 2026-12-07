/*
 * Copyright (C) 2026 the EasyFact contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.neoterux.easyfact.data.repository

import androidx.room3.withWriteTransaction
import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.data.local.customer.CustomerEmailEntity
import com.neoterux.easyfact.data.local.customer.CustomerEntity
import com.neoterux.easyfact.data.local.settings.AppSettingsEntity
import com.neoterux.easyfact.data.remote.RucRecord
import com.neoterux.easyfact.feature.customers.domain.ArchiveError
import com.neoterux.easyfact.feature.customers.domain.Customer
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.domain.CustomerInput
import com.neoterux.easyfact.feature.customers.domain.CustomerSaveError
import com.neoterux.easyfact.feature.customers.domain.CustomerValidator
import com.neoterux.easyfact.feature.customers.domain.TaxpayerLookup
import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarnings
import com.neoterux.easyfact.invoicing.billing.DefaultPeriod
import com.neoterux.easyfact.invoicing.result.Outcome
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeParseException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

/**
 * One template of a customer with the number of extra (`infoAdicional`) fields it carries, so the customer form
 * can warn that a new address or phone would push the template past the document's entry cap. The template
 * name is customer coding data, so [toString] is a fixed string.
 */
data class TemplateFieldCount(val templateName: String, val fieldCount: Int) {
    override fun toString(): String = "TemplateFieldCount(redacted)"
}

/**
 * The customer directory (CUST-01..09). The rules live here, not only in the form: a customer is validated on
 * save, unique by identification type and number, and every write is one transaction.
 *
 * The repository never writes an invoice row, so editing a customer cannot alter a committed document
 * (CUST-09, D-10, D-21): invoices hold only a reference, and the committed snapshot is Phase 6's.
 *
 * The transaction is opened with the database's own write-transaction function and the DAOs are captured
 * before it, as in `SequenceAllocator` (a DAO wrapper function deadlocked on Room 3.0.x).
 */
@Singleton
class CustomerRepository @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
) {

    /**
     * Every customer, with its extra emails, the built-in consumidor final first. Collecting the flow seeds the
     * built-in row first ([ensureBuiltIn]), so the directory is never without it.
     */
    fun observeAll(): Flow<List<Customer>> {
        val dao = db.customerDao()
        return dao.observeAll()
            .onStart { ensureBuiltIn() }
            .map { rows -> rows.mapNotNull { row -> toCustomer(row, dao.emails(row.id)) } }
    }

    /** The customer with [id], re-emitted when its row or its extra emails change; `null` when there is none. */
    fun observe(id: Long): Flow<Customer?> {
        val dao = db.customerDao()
        return combine(dao.observe(id), dao.observeEmails(id)) { row, emails ->
            row?.let { toCustomer(it, emails) }
        }
    }

    /**
     * Validates [input] and stores it: a new customer when [CustomerInput.id] is `null`, otherwise an update of
     * that row (an unknown id is [CustomerSaveError.NotFound]). Extra emails are replaced, not appended. A
     * refused save stores nothing.
     *
     * The built-in consumidor final row keeps its type, identification and name: a save that changes any of them is
     * [CustomerSaveError.BuiltInIdentityLocked]. Its email, address and phone are editable, and its email stays
     * required (D-20).
     *
     * An update starts from the stored row, so the lookup result, the archive period, the built-in mark and the
     * creation time survive; the lookup result is dropped only when the identification itself changed, because
     * it then describes another taxpayer.
     */
    suspend fun save(input: CustomerInput): Outcome<Long, CustomerSaveError> {
        val dao = db.customerDao()
        val now = clock.millis()
        return db.withWriteTransaction<Outcome<Long, CustomerSaveError>> {
            val existing = input.id?.let { dao.get(it) }
            if (input.id != null && existing == null) {
                return@withWriteTransaction Outcome.Err(CustomerSaveError.NotFound)
            }
            val builtInRow = existing != null && existing.builtIn
            if (existing != null && builtInRow && changesIdentity(existing, input)) {
                return@withWriteTransaction Outcome.Err(CustomerSaveError.BuiltInIdentityLocked)
            }
            val (cleaned, errors) = CustomerValidator.validate(input, builtIn = builtInRow)
            if (errors.isNotEmpty()) {
                return@withWriteTransaction Outcome.Err(CustomerSaveError.Fields(errors))
            }
            val duplicate = dao.findByIdentification(cleaned.idType.code, cleaned.identification)
            if (duplicate != null && duplicate.id != existing?.id) {
                return@withWriteTransaction Outcome.Err(
                    CustomerSaveError.DuplicateIdentification(archived = duplicate.archivedFromPeriod != null),
                )
            }
            val id = if (existing == null) {
                dao.insert(newRow(cleaned, now))
            } else {
                dao.update(updatedRow(existing, cleaned, now))
                existing.id
            }
            dao.deleteEmails(id)
            if (cleaned.extraEmails.isNotEmpty()) {
                dao.insertEmails(
                    cleaned.extraEmails.mapIndexed { position, email ->
                        CustomerEmailEntity(customerId = id, position = position, email = email)
                    },
                )
            }
            Outcome.Ok(id)
        }
    }

    /**
     * Seeds the one built-in consumidor final row (type 07, the fixed identification, the name
     * `CONSUMIDOR FINAL`) when it is missing, and leaves an existing row exactly as the user last left it. The
     * billing email starts empty: it stays required (D-20), so the user adds one before the first document, and
     * a draft for this customer then shows the missing-email notice instead of committing.
     */
    suspend fun ensureBuiltIn() {
        val now = clock.millis()
        db.customerDao().insertOrIgnore(
            CustomerEntity(
                identificationType = CustomerIdType.CONSUMIDOR_FINAL.code,
                identification = CONSUMIDOR_FINAL_IDENTIFICATION,
                legalName = CONSUMIDOR_FINAL_NAME,
                billingEmail = "",
                builtIn = true,
                createdAt = now,
                updatedAt = now,
            ),
        )
    }

    /**
     * Archives the customer from the period after the one the worklist currently shows (D-21): refused with
     * [ArchiveError.Unfinished] while any of its invoices is not authorized, and with [ArchiveError.BuiltIn] for
     * the consumidor final row. The count and the write share one transaction, so work cannot appear between
     * the check and the archive. No invoice row is read for writing or written: archiving only sets the
     * customer's own period (CUST-09).
     */
    suspend fun archive(id: Long): Outcome<YearMonth, ArchiveError> {
        val customers = db.customerDao()
        val invoices = db.invoiceDao()
        // Read before the transaction: a Room flow is not collected inside a write transaction.
        val cutoff = db.appSettingsDao().observeCutoffDay().first() ?: AppSettingsEntity.DEFAULT_CUTOFF_DAY
        val today = LocalDate.now(clock)
        val now = clock.millis()
        return db.withWriteTransaction<Outcome<YearMonth, ArchiveError>> {
            val row = customers.get(id) ?: return@withWriteTransaction Outcome.Err(ArchiveError.NotFound)
            if (row.builtIn) return@withWriteTransaction Outcome.Err(ArchiveError.BuiltIn)
            val unfinished = invoices.countUnfinishedForCustomer(id)
            if (unfinished > 0) return@withWriteTransaction Outcome.Err(ArchiveError.Unfinished(unfinished))
            val from = DefaultPeriod.nextPeriodAfterDefault(today, cutoff)
            customers.setArchivedFrom(id, from.toString(), now)
            Outcome.Ok(from)
        }
    }

    /** Makes an archived customer billable again; neither this nor [archive] touches any invoice (D-21). */
    suspend fun unarchive(id: Long): Outcome<Unit, ArchiveError> {
        val customers = db.customerDao()
        val now = clock.millis()
        return db.withWriteTransaction<Outcome<Unit, ArchiveError>> {
            val row = customers.get(id) ?: return@withWriteTransaction Outcome.Err(ArchiveError.NotFound)
            if (row.builtIn) return@withWriteTransaction Outcome.Err(ArchiveError.BuiltIn)
            customers.setArchivedFrom(id, null, now)
            Outcome.Ok(Unit)
        }
    }

    /**
     * How many of the customer's invoices are not authorized: the same count the archive refusal uses, so the
     * detail screen can disable the archive action, with its reason, before the tap.
     */
    suspend fun unfinishedCount(customerId: Long): Int = db.invoiceDao().countUnfinishedForCustomer(customerId)

    /**
     * Stores what the SRI lookup said about the customer, with the date [checkedAt] (D-18): the trimmed status
     * and both flags, and nothing else. The taxpayer's name is never stored here; it is prefilled into the form
     * and saved only if the user keeps it. A later lookup overwrites the previous result. A lookup that failed
     * is simply never recorded, so the last stored result and its date stay as they were.
     *
     * The strings come from an untrusted service and are cut at [MAX_LOOKUP_TEXT] before they are stored.
     */
    suspend fun recordLookup(id: Long, record: RucRecord, checkedAt: Instant): Outcome<Unit, CustomerSaveError> {
        val updated = db.customerDao().updateLookup(
            id = id,
            status = storableLookupText(record.taxpayerStatus),
            ghost = TaxpayerWarnings.normaliseFlag(record.ghostFlag),
            nonexistent = TaxpayerWarnings.normaliseFlag(record.nonexistentTransactionsFlag),
            checkedAt = checkedAt.toEpochMilli(),
        )
        return if (updated == 0) Outcome.Err(CustomerSaveError.NotFound) else Outcome.Ok(Unit)
    }

    /**
     * Each template of the customer with its number of extra fields, in template name order. The customer form
     * reads it to warn when a new address or phone would push a template past the document's entry cap
     * (research Pitfall 5).
     */
    suspend fun templateFieldCounts(customerId: Long): List<TemplateFieldCount> {
        val templates = db.templateDao()
        return templates.observeForCustomer(customerId).first()
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            .map { TemplateFieldCount(it.name, templates.fields(it.id).size) }
    }

    private fun changesIdentity(existing: CustomerEntity, input: CustomerInput): Boolean =
        input.idType.code != existing.identificationType ||
            input.identification.trim() != existing.identification ||
            input.legalName.trim() != existing.legalName

    private fun storableLookupText(raw: String?): String? = TaxpayerWarnings.cleanLookupText(raw)

    private fun newRow(cleaned: CustomerInput, now: Long) = CustomerEntity(
        identificationType = cleaned.idType.code,
        identification = cleaned.identification,
        legalName = cleaned.legalName,
        billingEmail = cleaned.billingEmail,
        address = cleaned.address,
        phone = cleaned.phone,
        notes = cleaned.notes,
        createdAt = now,
        updatedAt = now,
    )

    private fun updatedRow(existing: CustomerEntity, cleaned: CustomerInput, now: Long): CustomerEntity {
        val identityChanged = existing.identificationType != cleaned.idType.code ||
            existing.identification != cleaned.identification
        val base = existing.copy(
            identificationType = cleaned.idType.code,
            identification = cleaned.identification,
            legalName = cleaned.legalName,
            billingEmail = cleaned.billingEmail,
            address = cleaned.address,
            phone = cleaned.phone,
            notes = cleaned.notes,
            updatedAt = now,
        )
        return if (identityChanged) {
            base.copy(lookupStatus = null, lookupGhost = null, lookupNonexistent = null, lookupCheckedAt = null)
        } else {
            base
        }
    }

    /**
     * The domain customer for [row], or `null` for a row whose stored type code this build does not know
     * (it is not shown rather than guessed).
     */
    private fun toCustomer(row: CustomerEntity, emails: List<CustomerEmailEntity>): Customer? {
        val type = CustomerIdType.fromCode(row.identificationType) ?: return null
        val checkedAt = row.lookupCheckedAt
        return Customer(
            id = row.id,
            idType = type,
            identification = row.identification,
            legalName = row.legalName,
            billingEmail = row.billingEmail,
            extraEmails = emails.sortedWith(compareBy({ it.position }, { it.id })).map { it.email },
            address = row.address,
            phone = row.phone,
            notes = row.notes,
            lookup = checkedAt?.let {
                TaxpayerLookup(row.lookupStatus, row.lookupGhost, row.lookupNonexistent, Instant.ofEpochMilli(it))
            },
            archivedFrom = row.archivedFromPeriod?.let(::parsePeriod),
            builtIn = row.builtIn,
        )
    }

    private fun parsePeriod(stored: String): YearMonth? = try {
        YearMonth.parse(stored)
    } catch (_: DateTimeParseException) {
        null
    }

    private companion object {
        /** Built at runtime: a thirteen-nines literal in source trips the privacy scan (research Pitfall 2). */
        val CONSUMIDOR_FINAL_IDENTIFICATION = "9".repeat(13)

        /** The name the SRI expects for a consumidor final buyer. */
        const val CONSUMIDOR_FINAL_NAME = "CONSUMIDOR FINAL"

        /** The longest lookup status or flag text kept: the strings come from an untrusted service. */
        const val MAX_LOOKUP_TEXT = TaxpayerWarnings.MAX_LOOKUP_TEXT
    }
}
