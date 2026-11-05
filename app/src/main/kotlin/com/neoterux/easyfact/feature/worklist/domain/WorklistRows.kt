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

package com.neoterux.easyfact.feature.worklist.domain

import com.neoterux.easyfact.data.local.invoice.InvoiceStatus
import java.math.BigDecimal
import java.time.YearMonth
import java.util.Locale

/**
 * One template as the worklist sees it: its name, its customer, the month it was created in and, when the customer
 * is archived, the first period from which it is no longer listed (D-21). Worklist rows carry no taxpayer flag; the
 * warnings of D-17 show on the customer and template rows instead.
 *
 * The row names a customer, so [toString] is a fixed string.
 */
data class WorklistTemplate(
    val templateId: Long,
    val templateName: String,
    val customerId: Long,
    val customerName: String,
    val createdIn: YearMonth,
    val customerArchivedFrom: YearMonth?,
) {
    override fun toString(): String = "WorklistTemplate(redacted)"
}

/**
 * One stored document of a template in the month being listed. [status] is the stored text, not an enum, so a value
 * written by a later build is still carried (and shown as needing attention). [authorizedTotal] is the committed
 * total of an authorized document, or `null` while the total is not stored yet (Phase 6 adds it, D-08).
 *
 * The record holds an amount, so [toString] is a fixed string.
 */
data class WorklistRecord(
    val invoiceId: Long,
    val templateId: Long,
    val status: String,
    val hasInputs: Boolean,
    val authorizedTotal: BigDecimal?,
) {
    override fun toString(): String = "WorklistRecord(redacted)"
}

/** The optional detail line under a row's state word. The screen turns each case into its Spanish sentence. */
sealed interface RowDetail {

    /** No detail line. */
    data object None : RowDetail

    /** A draft with at least one quantity or a lump-sum amount saved. */
    data object InputsSaved : RowDetail

    /** A draft with nothing typed yet. */
    data object NoInputsYet : RowDetail

    /** The SRI is processing the document; this can take up to 24 hours. */
    data object Processing : RowDetail

    /** The authorized total of the document. */
    data class Total(val amount: BigDecimal) : RowDetail {
        override fun toString(): String = "Total(redacted)"
    }

    /** A returned or not-authorized document that must be corrected and sent again. */
    data object NeedsFix : RowDetail

    /** The template is skipped for [month]. */
    data class SkippedIn(val month: YearMonth) : RowDetail

    /** A draft exists although an authorized document already exists for the month. */
    data object AlreadyAuthorized : RowDetail
}

/**
 * One worklist row (D-03: one per listed template, never one per customer), for the billing [month] it was derived
 * for, so a tap can name the template and the period without the screen carrying the month beside every row.
 *
 * [documentId] is the committed document the row opens, and only for the committed states (Needs attention, In
 * progress, Authorized); it is `null` for Due, Draft and Skipped. [draftId] is the live draft of the month when one
 * exists, whatever the row's state; [authorizedId] is the latest authorized document of the month when one exists,
 * whatever the row's state (a Draft row beside an authorized document has both).
 *
 * The row names a customer, so [toString] is a fixed string.
 */
data class WorklistRow(
    val template: WorklistTemplate,
    val month: YearMonth,
    val state: WorklistState,
    val detail: RowDetail,
    val documentId: Long?,
    val draftId: Long?,
    val authorizedId: Long?,
) {
    override fun toString(): String = "WorklistRow(redacted)"
}

/**
 * The headline counts (UI-SPEC S1 counting rule). [total] is the rows that are not skipped (M), [issued] the rows
 * with any committed document (N, Needs attention included), [pending] is [total] minus [issued] (K), [skipped] the
 * skipped rows.
 */
data class WorklistSummary(
    val issued: Int,
    val total: Int,
    val pending: Int,
    val skipped: Int,
)

/** The month's rows, already sorted for display, and their headline counts. */
data class WorklistPage(
    val month: YearMonth,
    val rows: List<WorklistRow>,
    val summary: WorklistSummary,
)

/**
 * The row state of one stored status (D-04). The `when` is exhaustive over [InvoiceStatus] with no fallback branch,
 * so a status Phase 6 adds fails to compile until it is mapped here; a stored text no build knows (`null`) is Needs
 * attention, so a row never silently vanishes.
 */
fun stateOf(storedStatus: String): WorklistState = when (InvoiceStatus.fromStored(storedStatus)) {
    InvoiceStatus.DRAFT -> WorklistState.DRAFT
    InvoiceStatus.SIGNED,
    InvoiceStatus.SUBMITTED,
    InvoiceStatus.RECEIVED,
    -> WorklistState.IN_PROGRESS
    InvoiceStatus.AUTHORIZED -> WorklistState.AUTHORIZED
    InvoiceStatus.RETURNED,
    InvoiceStatus.NOT_AUTHORIZED,
    null,
    -> WorklistState.NEEDS_ATTENTION
}

/**
 * The state that wins when several records share one template and month: Needs attention, In progress, Draft,
 * Authorized. Skipped and Due are not record states; they apply only when no record exists.
 */
private val RECORD_PRECEDENCE = listOf(
    WorklistState.NEEDS_ATTENTION,
    WorklistState.IN_PROGRESS,
    WorklistState.DRAFT,
    WorklistState.AUTHORIZED,
)

/**
 * The worklist page for [month] (D-03, D-04, D-06, D-21).
 *
 * Listing: a template with a record in [month] is always listed, so no document ever leaves its month. Otherwise a
 * template of an archived customer is listed only before the archive period; a template is listed from
 * [defaultPeriod] on whatever its age; and in a month before [defaultPeriod] it is listed only if it was created by
 * then or has a skip there.
 *
 * Rows sort by [WorklistState.sortGroup], then customer name, then template name (case-insensitively, ties by id).
 * [skippedTemplateIds] are the templates skipped for [month].
 */
fun derive(
    month: YearMonth,
    defaultPeriod: YearMonth,
    templates: List<WorklistTemplate>,
    records: List<WorklistRecord>,
    skippedTemplateIds: Set<Long>,
): WorklistPage {
    val recordsByTemplate = records.groupBy { it.templateId }
    val rows = templates.mapNotNull { template ->
        val own = recordsByTemplate[template.templateId].orEmpty()
        val skipped = template.templateId in skippedTemplateIds
        if (isListed(template, month, defaultPeriod, hasRecord = own.isNotEmpty(), skipped = skipped)) {
            rowOf(template, month, own, skipped)
        } else {
            null
        }
    }.sortedWith(
        compareBy<WorklistRow> { it.state.sortGroup }
            .thenBy { it.template.customerName.lowercase(Locale.ROOT) }
            .thenBy { it.template.templateName.lowercase(Locale.ROOT) }
            .thenBy { it.template.templateId },
    )
    val total = rows.count { it.state != WorklistState.SKIPPED }
    val issued = rows.count { row -> row.state != WorklistState.SKIPPED && hasCommitted(row, records) }
    return WorklistPage(
        month = month,
        rows = rows,
        summary = WorklistSummary(
            issued = issued,
            total = total,
            pending = total - issued,
            skipped = rows.count { it.state == WorklistState.SKIPPED },
        ),
    )
}

private fun isListed(
    template: WorklistTemplate,
    month: YearMonth,
    defaultPeriod: YearMonth,
    hasRecord: Boolean,
    skipped: Boolean,
): Boolean {
    if (hasRecord) return true
    val archivedFrom = template.customerArchivedFrom
    if (archivedFrom != null && month >= archivedFrom) return false
    if (month >= defaultPeriod) return true
    return skipped || template.createdIn <= month
}

private fun rowOf(
    template: WorklistTemplate,
    month: YearMonth,
    own: List<WorklistRecord>,
    skipped: Boolean,
): WorklistRow {
    val byState = own.groupBy { stateOf(it.status) }
    // The newest record of a state is the one the row opens (highest id).
    fun latest(state: WorklistState): WorklistRecord? = byState[state]?.maxByOrNull { it.invoiceId }

    val state = RECORD_PRECEDENCE.firstOrNull { byState.containsKey(it) }
        ?: if (skipped) WorklistState.SKIPPED else WorklistState.DUE
    val draft = latest(WorklistState.DRAFT)
    val authorized = latest(WorklistState.AUTHORIZED)
    val detail = when (state) {
        WorklistState.NEEDS_ATTENTION -> RowDetail.NeedsFix
        WorklistState.IN_PROGRESS -> RowDetail.Processing
        WorklistState.DRAFT -> when {
            authorized != null -> RowDetail.AlreadyAuthorized
            draft?.hasInputs == true -> RowDetail.InputsSaved
            else -> RowDetail.NoInputsYet
        }
        WorklistState.AUTHORIZED -> authorized?.authorizedTotal?.let { RowDetail.Total(it) } ?: RowDetail.None
        WorklistState.SKIPPED -> RowDetail.SkippedIn(month)
        WorklistState.DUE -> RowDetail.None
    }
    val documentId = when (state) {
        WorklistState.NEEDS_ATTENTION,
        WorklistState.IN_PROGRESS,
        WorklistState.AUTHORIZED,
        -> latest(state)?.invoiceId
        WorklistState.DRAFT,
        WorklistState.DUE,
        WorklistState.SKIPPED,
        -> null
    }
    return WorklistRow(
        template = template,
        month = month,
        state = state,
        detail = detail,
        documentId = documentId,
        draftId = draft?.invoiceId,
        authorizedId = authorized?.invoiceId,
    )
}

/** Whether the row's template has any record whose status is not a draft (an unknown stored text counts). */
private fun hasCommitted(row: WorklistRow, records: List<WorklistRecord>): Boolean =
    records.any { it.templateId == row.template.templateId && it.status != InvoiceStatus.DRAFT_NAME }
