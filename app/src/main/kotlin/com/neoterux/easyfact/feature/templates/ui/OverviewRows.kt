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

package com.neoterux.easyfact.feature.templates.ui

import androidx.annotation.StringRes
import com.neoterux.easyfact.R
import com.neoterux.easyfact.feature.templates.domain.EditorModel
import com.neoterux.easyfact.feature.templates.domain.OverviewRow
import com.neoterux.easyfact.feature.templates.domain.TemplateFieldError
import com.neoterux.easyfact.feature.templates.domain.TemplatePreviewResult
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.invoicing.mapping.PaymentMethod

/**
 * What a row of the overview says under its title (UI-SPEC S8.0). A value, not a string: the screen words each one,
 * so the mapping from the editor's model stays free of Android and a test can read it.
 *
 * The customer and the names it carries are customer data, so none of these values has a readable [toString].
 */
sealed interface OverviewDetail {

    /** A customer is chosen; [name] is `null` only for the instant before the customer list has arrived. */
    data class CustomerChosen(val name: String?) : OverviewDetail {
        override fun toString(): String = "CustomerChosen(redacted)"
    }

    /** No customer is chosen yet. */
    data object CustomerPrompt : OverviewDetail

    /** A non-draft invoice exists, so the customer is shown with the note that it cannot change (D-30). */
    data class CustomerLocked(val name: String?) : OverviewDetail {
        override fun toString(): String = "CustomerLocked(redacted)"
    }

    /** The name and the strategy are set. */
    data class NameAndStrategy(val name: String, val strategy: TemplateStrategy) : OverviewDetail {
        override fun toString(): String = "NameAndStrategy(redacted)"
    }

    /** The name or the strategy is still missing. */
    data object NameTypePrompt : OverviewDetail

    /** The lines cannot be opened before the strategy is chosen, because the strategy decides their shape. */
    data object LinesNeedType : OverviewDetail

    /** An itemised template with no line. */
    data object LinesPrompt : OverviewDetail

    /** An itemised template whose [count] lines are not all complete. */
    data class LinesIncomplete(val count: Int) : OverviewDetail

    /** An itemised template whose [count] lines are all complete. */
    data class LineCount(val count: Int) : OverviewDetail

    /** A lump-sum template with no line yet. */
    data object LumpSumPrompt : OverviewDetail

    /** A lump-sum template whose one line is not complete. */
    data object LumpSumIncomplete : OverviewDetail

    /** A lump-sum template ready to save: the resolved description of its one line, as an example. */
    data class ExampleDescription(val text: String) : OverviewDetail {
        override fun toString(): String = "ExampleDescription(redacted)"
    }

    /** The payment method and, with a credit term, its [creditDays], or the digits the user [creditDaysTyped] when they are too long to be a number. */
    data class Payment(val method: PaymentMethod, val creditDays: Int?, val creditDaysTyped: String? = null) : OverviewDetail

    /** No extra field. */
    data object NoExtraFields : OverviewDetail

    /** [count] extra fields and the [remaining] slots, never negative. */
    data class ExtraFields(val count: Int, val remaining: Int) : OverviewDetail

    /** The hint on the preview row. */
    data object PreviewHint : OverviewDetail
}

/**
 * One row of the overview. [label] is the row's title, which differs for the lines row by strategy. [ready] is the
 * model's readiness. [enabled] is whether a tap opens the step: the customer row is read-only once documents exist
 * (D-30) and the lines row waits for a strategy. [hasError] is set when the last refused save named a fault that
 * belongs to this row, so the user is told which step to open.
 */
data class OverviewRowUi(
    val row: OverviewRow,
    @StringRes val label: Int,
    val ready: Boolean,
    val detail: OverviewDetail,
    val enabled: Boolean,
    val hasError: Boolean,
)

/** Whether "Duplicar plantilla" is shown, and if so, whether it can be used (UI-SPEC S8.0). */
enum class DuplicateOffer {

    /** A template that was never saved has nothing to copy. */
    HIDDEN,

    /** A saved template with no unsaved changes. */
    AVAILABLE,

    /** A saved template with unsaved changes: the button is disabled with the reason to save first. */
    SAVE_FIRST,
}

/**
 * The overview of the template editor as data (UI-SPEC S8.0), judged only from the pure [EditorModel] and the preview.
 * The screen words and draws what this returns.
 */
object OverviewRows {

    /**
     * The six rows in screen order. [customerName] is the name of the chosen customer, archived or not;
     * [preview] resolves the template for the example the lines row shows; [fieldErrors] are the faults of the last
     * refused save, which flag the rows they belong to.
     */
    fun build(
        model: EditorModel,
        customerName: String?,
        preview: TemplatePreviewResult?,
        fieldErrors: List<TemplateFieldError> = emptyList(),
    ): List<OverviewRowUi> {
        val flagged = fieldErrors.map(::rowOf).toSet()
        val strategy = model.applied.strategy
        return OverviewRow.entries.map { row ->
            OverviewRowUi(
                row = row,
                label = label(row, strategy),
                ready = model.rowReady(row),
                detail = detail(row, model, customerName, preview),
                enabled = when (row) {
                    OverviewRow.CUSTOMER -> !model.customerLocked
                    OverviewRow.LINES -> strategy != null
                    OverviewRow.NAME_TYPE, OverviewRow.PAYMENT, OverviewRow.EXTRA_FIELDS, OverviewRow.PREVIEW -> true
                },
                hasError = row in flagged,
            )
        }
    }

    /** The titles of the rows still missing before the template can be saved, in screen order: "Falta: Líneas." */
    fun missingLabels(model: EditorModel): List<Int> =
        model.missingRows().map { label(it, model.applied.strategy) }

    /** The titles of the rows that the last refused save blames, in screen order and without repeats. */
    fun refusedLabels(model: EditorModel, fieldErrors: List<TemplateFieldError>): List<Int> {
        val rows = fieldErrors.map(::rowOf).toSet()
        return OverviewRow.entries.filter { it in rows }.map { label(it, model.applied.strategy) }
    }

    /** Whether "Duplicar plantilla" is shown and usable. */
    fun duplicateOffer(model: EditorModel): DuplicateOffer = when {
        model.saved == null -> DuplicateOffer.HIDDEN
        model.canDuplicate -> DuplicateOffer.AVAILABLE
        else -> DuplicateOffer.SAVE_FIRST
    }

    /** The row a field fault belongs to. Exhaustive with no fallback, so a new fault must be placed on a row. */
    fun rowOf(error: TemplateFieldError): OverviewRow = when (error) {
        TemplateFieldError.CustomerRequired -> OverviewRow.CUSTOMER
        TemplateFieldError.NameRequired,
        is TemplateFieldError.NameText,
        TemplateFieldError.StrategyRequired,
        -> OverviewRow.NAME_TYPE
        TemplateFieldError.NoLines,
        TemplateFieldError.LumpSumNeedsOneLine,
        is TemplateFieldError.LineCodeRequired,
        is TemplateFieldError.LineDescriptionRequired,
        is TemplateFieldError.LineText,
        is TemplateFieldError.LinePriceRequired,
        is TemplateFieldError.LinePriceNegative,
        is TemplateFieldError.LinePriceTooPrecise,
        is TemplateFieldError.LineIvaRequired,
        is TemplateFieldError.LineIvaNotOffered,
        -> OverviewRow.LINES
        TemplateFieldError.CreditTermOutOfRange -> OverviewRow.PAYMENT
        is TemplateFieldError.FieldNameRequired,
        is TemplateFieldError.FieldNameReserved,
        is TemplateFieldError.FieldNameDuplicate,
        is TemplateFieldError.FieldText,
        is TemplateFieldError.TooManyFields,
        -> OverviewRow.EXTRA_FIELDS
    }

    @StringRes
    private fun label(row: OverviewRow, strategy: TemplateStrategy?): Int = when (row) {
        OverviewRow.CUSTOMER -> R.string.templates_row_customer
        OverviewRow.NAME_TYPE -> R.string.templates_row_name_type
        OverviewRow.LINES ->
            if (strategy == TemplateStrategy.LUMP_SUM) R.string.templates_row_lump_sum else R.string.templates_row_lines
        OverviewRow.PAYMENT -> R.string.templates_row_payment
        OverviewRow.EXTRA_FIELDS -> R.string.templates_row_extra_fields
        OverviewRow.PREVIEW -> R.string.templates_row_preview
    }

    private fun detail(
        row: OverviewRow,
        model: EditorModel,
        customerName: String?,
        preview: TemplatePreviewResult?,
    ): OverviewDetail {
        val applied = model.applied
        return when (row) {
            OverviewRow.CUSTOMER -> when {
                applied.customerId == null -> OverviewDetail.CustomerPrompt
                model.customerLocked -> OverviewDetail.CustomerLocked(customerName)
                else -> OverviewDetail.CustomerChosen(customerName)
            }
            OverviewRow.NAME_TYPE -> {
                val strategy = applied.strategy
                if (model.rowReady(row) && strategy != null) {
                    OverviewDetail.NameAndStrategy(applied.name.trim(), strategy)
                } else {
                    OverviewDetail.NameTypePrompt
                }
            }
            OverviewRow.LINES -> linesDetail(model, preview)
            OverviewRow.PAYMENT -> OverviewDetail.Payment(
                applied.paymentMethod,
                applied.creditTerm?.days,
                model.creditOverflow.takeIf { applied.creditTerm != null },
            )
            OverviewRow.EXTRA_FIELDS ->
                if (applied.extraFields.isEmpty()) {
                    OverviewDetail.NoExtraFields
                } else {
                    OverviewDetail.ExtraFields(applied.extraFields.size, model.remainingSlots().coerceAtLeast(0))
                }
            OverviewRow.PREVIEW -> OverviewDetail.PreviewHint
        }
    }

    private fun linesDetail(model: EditorModel, preview: TemplatePreviewResult?): OverviewDetail {
        val lines = model.applied.lines
        val ready = model.rowReady(OverviewRow.LINES)
        return when (model.applied.strategy) {
            null -> OverviewDetail.LinesNeedType
            TemplateStrategy.ITEMISED -> when {
                lines.isEmpty() -> OverviewDetail.LinesPrompt
                ready -> OverviewDetail.LineCount(lines.size)
                else -> OverviewDetail.LinesIncomplete(lines.size)
            }
            TemplateStrategy.LUMP_SUM -> when {
                lines.isEmpty() -> OverviewDetail.LumpSumPrompt
                ready -> OverviewDetail.ExampleDescription(preview?.lines?.firstOrNull()?.second?.text.orEmpty())
                else -> OverviewDetail.LumpSumIncomplete
            }
        }
    }
}

/**
 * The words for a save or duplicate failure, shown in the blocking notice above "Guardar plantilla" (UI-SPEC S8.0).
 * Exhaustive with no fallback, so a failure added to [EditorFailure] fails compilation here instead of showing as a
 * blank notice. Each value has its own resource.
 */
@StringRes
fun editorFailureText(failure: EditorFailure): Int = when (failure) {
    EditorFailure.SaveFailed -> R.string.templates_failure_save
    EditorFailure.DuplicateFailed -> R.string.templates_failure_duplicate
    EditorFailure.StrategyLocked -> R.string.templates_failure_strategy_locked
    EditorFailure.CustomerLocked -> R.string.templates_failure_customer_locked
    EditorFailure.CustomerNotAvailable -> R.string.templates_failure_customer_not_available
}
