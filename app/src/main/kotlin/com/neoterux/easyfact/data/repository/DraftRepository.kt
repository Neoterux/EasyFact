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
import com.neoterux.easyfact.data.local.invoice.InvoiceEntity
import com.neoterux.easyfact.data.local.invoice.InvoiceLineInputEntity
import com.neoterux.easyfact.data.local.invoice.InvoiceStatus
import com.neoterux.easyfact.data.local.invoice.WorklistSkipEntity
import com.neoterux.easyfact.feature.invoicing.domain.DraftId
import com.neoterux.easyfact.feature.invoicing.domain.DraftNumbers
import com.neoterux.easyfact.feature.invoicing.domain.DraftSnapshot
import com.neoterux.easyfact.feature.invoicing.domain.DraftWriteError
import com.neoterux.easyfact.feature.invoicing.domain.OpenDraftError
import com.neoterux.easyfact.feature.invoicing.domain.PrefillSource
import com.neoterux.easyfact.feature.invoicing.domain.SkipError
import com.neoterux.easyfact.invoicing.result.Outcome
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.format.DateTimeParseException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * Drafts of the monthly worklist (ISSUE-02) and the repository half of the duplicate guard (ISSUE-03).
 *
 * A draft is one `invoice` row in the draft status, keyed by `(template, month)` (D-09). Opening is get-or-create
 * inside one write transaction, so a double tap, a crash or a stale screen resumes the same draft and can never
 * fork a document. A draft holds only what the user typed (D-10): quantities per template line, or the lump-sum
 * total. Every write is constrained to the draft status in SQL, so nothing committed is changed through here.
 *
 * Nothing in this class touches the network: it reads and writes Room only. The transaction is opened with the
 * database's own write-transaction function and the DAOs are captured before it, as in `SequenceAllocator`.
 */
@Singleton
class DraftRepository @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
) {

    /**
     * Opens the draft for [templateId] and [month], creating it when there is none.
     *
     * In order, inside one write transaction: the template must exist ([OpenDraftError.TemplateNotFound]); its
     * customer must not be archived from [month] on ([OpenDraftError.CustomerArchived]); a document of the same
     * template and month that is neither a draft nor authorized, or has an unknown status, refuses with
     * [OpenDraftError.UnfinishedDocument] whatever [confirmedSecond] says (D-13); a live draft is resumed; an
     * authorized document refuses with [OpenDraftError.AuthorizedExists] unless [confirmedSecond] is `true`.
     * Otherwise a new draft is created, prefilled from the last committed document of the template (D-14).
     */
    suspend fun openOrCreate(
        templateId: Long,
        month: YearMonth,
        confirmedSecond: Boolean,
    ): Outcome<DraftId, OpenDraftError> {
        val templates = db.templateDao()
        val customers = db.customerDao()
        val invoices = db.invoiceDao()
        val key = month.toString()
        val now = clock.millis()
        return db.withWriteTransaction<Outcome<DraftId, OpenDraftError>> {
            val template = templates.get(templateId)
                ?: return@withWriteTransaction Outcome.Err(OpenDraftError.TemplateNotFound)
            val customer = customers.get(template.customerId)
            val archivedFrom = customer?.archivedFromPeriod?.let(::parseMonthOrNull)
            if (archivedFrom != null && month >= archivedFrom) {
                return@withWriteTransaction Outcome.Err(OpenDraftError.CustomerArchived)
            }
            val existing = invoices.forTemplateAndMonth(templateId, key)
            existing.firstOrNull { it.status != InvoiceStatus.DRAFT_NAME && it.status != InvoiceStatus.AUTHORIZED_NAME }
                ?.let { return@withWriteTransaction Outcome.Err(OpenDraftError.UnfinishedDocument(it.id)) }
            existing.firstOrNull { it.status == InvoiceStatus.DRAFT_NAME }
                ?.let { return@withWriteTransaction Outcome.Ok(DraftId(it.id)) }
            existing.firstOrNull { it.status == InvoiceStatus.AUTHORIZED_NAME }
                ?.takeUnless { confirmedSecond }
                ?.let { return@withWriteTransaction Outcome.Err(OpenDraftError.AuthorizedExists(it.id)) }

            val source = invoices.lastCommittedForTemplate(templateId)
            val sourceInputs = source?.let { invoices.inputs(it.id) }.orEmpty()
            val lineIds = templates.lines(templateId).mapTo(HashSet()) { it.id }
            val draftKey = InvoiceEntity.draftKeyOf(templateId, key)
            val newId = invoices.insertDraftOrIgnore(
                InvoiceEntity(
                    templateId = templateId,
                    customerId = template.customerId,
                    yearMonth = key,
                    status = InvoiceStatus.DRAFT_NAME,
                    draftKey = draftKey,
                    lumpSumAmount = source?.lumpSumAmount?.let(DraftNumbers::fromStored)?.let(DraftNumbers::toStored),
                    prefillSourceId = source?.id,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            if (newId == TAKEN) {
                // Unreachable inside this transaction, kept so a taken key resumes instead of failing.
                val resumed = invoices.draftByKey(draftKey)
                    ?: return@withWriteTransaction Outcome.Err(OpenDraftError.TemplateNotFound)
                return@withWriteTransaction Outcome.Ok(DraftId(resumed.id))
            }
            // A line that no longer exists in the template has no counterpart and is dropped (D-10, D-14).
            val carried = sourceInputs.filter { it.templateLineId in lineIds }.mapNotNull { input ->
                DraftNumbers.fromStored(input.quantity)?.let {
                    InvoiceLineInputEntity(newId, input.templateLineId, DraftNumbers.toStored(it))
                }
            }
            if (carried.isNotEmpty()) invoices.putInputs(carried)
            Outcome.Ok(DraftId(newId))
        }
    }

    /** The live draft of [templateId] and [month], or `null` when there is none. */
    suspend fun findDraft(templateId: Long, month: YearMonth): DraftId? =
        db.invoiceDao().draftByKey(InvoiceEntity.draftKeyOf(templateId, month.toString()))?.let { DraftId(it.id) }

    /**
     * The draft [id] as the user typed it, re-emitted when the row or an input changes. `null` when there is no
     * such row or it is no longer a draft (committed, or discarded).
     */
    fun observe(id: DraftId): Flow<DraftSnapshot?> {
        val invoices = db.invoiceDao()
        return combine(invoices.observe(id.value), invoices.observeInputs(id.value)) { row, inputs ->
            if (row == null || row.status != InvoiceStatus.DRAFT_NAME) return@combine null
            val month = parseMonthOrNull(row.yearMonth) ?: return@combine null
            DraftSnapshot(
                id = id,
                templateId = row.templateId,
                customerId = row.customerId,
                month = month,
                quantities = quantitiesOf(inputs),
                lumpSum = row.lumpSumAmount?.let(DraftNumbers::fromStored),
                prefill = row.prefillSourceId?.let { prefillOf(it) },
                updatedAt = Instant.ofEpochMilli(row.updatedAt),
            )
        }
    }

    /**
     * Stores [quantity] for template line [lineId] of draft [id]; `null` clears the input. A committed or missing
     * document is [DraftWriteError.NotADraft], a quantity below zero is [DraftWriteError.Negative]; nothing is
     * written in either case.
     */
    suspend fun setQuantity(id: DraftId, lineId: Long, quantity: BigDecimal?): Outcome<Unit, DraftWriteError> {
        if (quantity != null && quantity.signum() < 0) return Outcome.Err(DraftWriteError.Negative)
        val invoices = db.invoiceDao()
        val now = clock.millis()
        return db.withWriteTransaction<Outcome<Unit, DraftWriteError>> {
            // The touch is constrained to drafts, so a count of zero means there is no draft to write to.
            if (invoices.touch(id.value, now) == 0) {
                return@withWriteTransaction Outcome.Err(DraftWriteError.NotADraft)
            }
            if (quantity == null) {
                invoices.deleteInput(id.value, lineId)
            } else {
                invoices.putInput(id.value, lineId, DraftNumbers.toStored(quantity))
            }
            Outcome.Ok(Unit)
        }
    }

    /** Stores the lump-sum total [amount] of draft [id]; `null` clears it. Refusals are as for [setQuantity]. */
    suspend fun setLumpSum(id: DraftId, amount: BigDecimal?): Outcome<Unit, DraftWriteError> {
        if (amount != null && amount.signum() < 0) return Outcome.Err(DraftWriteError.Negative)
        val changed = db.invoiceDao().setLumpSum(id.value, amount?.let(DraftNumbers::toStored), clock.millis())
        return if (changed == 0) Outcome.Err(DraftWriteError.NotADraft) else Outcome.Ok(Unit)
    }

    /**
     * Removes draft [id] and its inputs ("Descartar borrador", D-09). A committed document is never matched and
     * answers [DraftWriteError.NotADraft].
     */
    suspend fun discard(id: DraftId): Outcome<Unit, DraftWriteError> =
        if (db.invoiceDao().deleteDraft(id.value) == 0) Outcome.Err(DraftWriteError.NotADraft) else Outcome.Ok(Unit)

    /**
     * Marks [month] as not to be billed for [templateId] (D-05). Refused with [SkipError.HasDocument] when a
     * committed document exists for the template and month, and with [SkipError.DraftExists] when a draft exists
     * and [discardDraft] is `false`; with [discardDraft] `true` the draft is deleted and the skip stored in the
     * same transaction.
     */
    suspend fun skip(templateId: Long, month: YearMonth, discardDraft: Boolean): Outcome<Unit, SkipError> {
        val invoices = db.invoiceDao()
        val key = month.toString()
        val now = clock.millis()
        return db.withWriteTransaction<Outcome<Unit, SkipError>> {
            val existing = invoices.forTemplateAndMonth(templateId, key)
            if (existing.any { it.status != InvoiceStatus.DRAFT_NAME }) {
                return@withWriteTransaction Outcome.Err(SkipError.HasDocument)
            }
            val draft = existing.firstOrNull()
            if (draft != null) {
                if (!discardDraft) return@withWriteTransaction Outcome.Err(SkipError.DraftExists)
                invoices.deleteDraft(draft.id)
            }
            invoices.insertSkip(WorklistSkipEntity(templateId, key, now))
            Outcome.Ok(Unit)
        }
    }

    /** Removes the skip of [templateId] for [month]; the same template's other months are untouched. */
    suspend fun restore(templateId: Long, month: YearMonth) {
        db.invoiceDao().deleteSkip(templateId, month.toString())
    }

    private suspend fun prefillOf(sourceId: Long): PrefillSource? {
        val invoices = db.invoiceDao()
        val source = invoices.get(sourceId) ?: return null
        val month = parseMonthOrNull(source.yearMonth) ?: return null
        return PrefillSource(
            invoiceId = source.id,
            month = month,
            quantities = quantitiesOf(invoices.inputs(source.id)),
            lumpSum = source.lumpSumAmount?.let(DraftNumbers::fromStored),
        )
    }

    private fun quantitiesOf(inputs: List<InvoiceLineInputEntity>): Map<Long, BigDecimal> =
        inputs.mapNotNull { row -> DraftNumbers.fromStored(row.quantity)?.let { row.templateLineId to it } }.toMap()

    /** An unreadable stored period reads as none, so a corrupt value never blocks opening or hides a draft. */
    private fun parseMonthOrNull(text: String): YearMonth? =
        try {
            YearMonth.parse(text)
        } catch (_: DateTimeParseException) {
            null
        }

    private companion object {
        /** What an insert that lost to the unique draft key returns. */
        const val TAKEN = -1L
    }
}
