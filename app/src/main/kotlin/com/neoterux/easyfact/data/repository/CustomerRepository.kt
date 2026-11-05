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
import com.neoterux.easyfact.data.remote.RucRecord
import com.neoterux.easyfact.feature.customers.domain.ArchiveError
import com.neoterux.easyfact.feature.customers.domain.Customer
import com.neoterux.easyfact.feature.customers.domain.CustomerFieldError
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.domain.CustomerInput
import com.neoterux.easyfact.feature.customers.domain.CustomerSaveError
import com.neoterux.easyfact.feature.customers.domain.CustomerValidator
import com.neoterux.easyfact.feature.customers.domain.TaxpayerLookup
import com.neoterux.easyfact.invoicing.result.Outcome
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.format.DateTimeParseException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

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

    /** Every customer, with its extra emails. */
    fun observeAll(): Flow<List<Customer>> {
        val dao = db.customerDao()
        return dao.observeAll().map { rows -> rows.mapNotNull { row -> toCustomer(row, dao.emails(row.id)) } }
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
            val (cleaned, errors) = CustomerValidator.validate(input)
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

    /** Skeleton: the built-in consumidor final arrives with the implementation commit. */
    suspend fun ensureBuiltIn() = Unit

    /** Skeleton. */
    suspend fun archive(id: Long): Outcome<YearMonth, ArchiveError> = Outcome.Err(ArchiveError.NotFound)

    /** Skeleton. */
    suspend fun unarchive(id: Long): Outcome<Unit, ArchiveError> = Outcome.Err(ArchiveError.NotFound)

    /** Skeleton. */
    suspend fun unfinishedCount(customerId: Long): Int = 0

    /** Skeleton. */
    suspend fun recordLookup(id: Long, record: RucRecord, checkedAt: Instant): Outcome<Unit, CustomerSaveError> =
        Outcome.Err(CustomerSaveError.NotFound)

    /** Skeleton. */
    suspend fun templateFieldCounts(customerId: Long): List<TemplateFieldCount> = emptyList()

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
}
