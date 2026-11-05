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
import com.neoterux.easyfact.feature.templates.domain.PreviewPart
import com.neoterux.easyfact.feature.templates.domain.TemplateFieldError
import com.neoterux.easyfact.feature.templates.domain.TemplateTextPart
import com.neoterux.easyfact.invoicing.text.SanitizerError

/**
 * The plain-Spanish message for [error], shown under its own field (UI-SPEC "Field errors").
 *
 * Every `when` here is exhaustive with no fallback branch, so a variant added to [TemplateFieldError] or to the
 * core's [SanitizerError] fails compilation in this file instead of reaching the user as a blank or a wrong
 * message. The messages carry no number: where a fault has one (a length, a count of fields over budget) the
 * sentence says what to do without it.
 */
@StringRes
fun templateFieldErrorText(error: TemplateFieldError): Int = when (error) {
    TemplateFieldError.NameRequired -> R.string.template_steps_error_name_required
    is TemplateFieldError.NameText -> sanitizerErrorText(error.error)
    TemplateFieldError.CustomerRequired -> R.string.template_steps_error_customer_required
    TemplateFieldError.StrategyRequired -> R.string.template_steps_error_strategy_required
    TemplateFieldError.NoLines -> R.string.template_steps_error_no_lines
    TemplateFieldError.LumpSumNeedsOneLine -> R.string.template_steps_error_lump_sum_one_line
    is TemplateFieldError.LineCodeRequired -> R.string.template_steps_error_code_required
    is TemplateFieldError.LineDescriptionRequired -> R.string.template_steps_error_description_required
    is TemplateFieldError.LineText -> sanitizerErrorText(error.error)
    is TemplateFieldError.LinePriceRequired -> R.string.template_steps_error_price_required
    is TemplateFieldError.LinePriceNegative -> R.string.template_steps_error_price_negative
    is TemplateFieldError.LinePriceTooPrecise -> R.string.template_steps_error_decimal_format
    is TemplateFieldError.LineIvaRequired -> R.string.template_steps_error_iva_required
    is TemplateFieldError.LineIvaNotOffered -> R.string.template_steps_error_iva_not_offered
    TemplateFieldError.CreditTermOutOfRange -> R.string.template_steps_error_credit_term_range
    is TemplateFieldError.FieldNameRequired -> R.string.template_steps_error_field_name_required
    is TemplateFieldError.FieldNameReserved -> R.string.template_steps_error_field_name_reserved
    is TemplateFieldError.FieldNameDuplicate -> R.string.template_steps_error_field_name_duplicate
    is TemplateFieldError.FieldText -> sanitizerErrorText(error.error)
    is TemplateFieldError.TooManyFields -> R.string.template_steps_error_too_many_fields
}

@StringRes
private fun sanitizerErrorText(error: SanitizerError): Int = when (error) {
    is SanitizerError.ControlCharacter -> R.string.template_steps_error_unsupported_characters
    is SanitizerError.UnsupportedCharacter -> R.string.template_steps_error_unsupported_characters
    is SanitizerError.TooLong -> R.string.template_steps_error_text_too_long
    is SanitizerError.Empty -> R.string.template_steps_error_text_empty
}

/**
 * The non-blocking warning for a resolved text over its limit. The string takes the resolved length as its first
 * argument and the limit as its second (`LengthWarning.actual` and `LengthWarning.limit`). It never blocks saving:
 * the mapper's refusal at commit stays the authority.
 */
@StringRes
fun lengthWarningText(part: PreviewPart): Int = when (part) {
    PreviewPart.CODE -> R.string.template_steps_length_code
    PreviewPart.DESCRIPTION -> R.string.template_steps_length_description
    PreviewPart.FIELD_NAME -> R.string.template_steps_length_field_name
    PreviewPart.FIELD_VALUE -> R.string.template_steps_length_field_value
}

// --- Which error belongs under which field -------------------------------------------------------------------
// The editor reports every fault of a refused save in one list, indexed by zero-based position. Each step shows
// only the faults of the line or field it is editing, each under its own control.

/** The fault under the code field of line [index], if any. */
fun lineCodeError(errors: List<TemplateFieldError>, index: Int): TemplateFieldError? = errors.firstOrNull {
    (it is TemplateFieldError.LineCodeRequired && it.index == index) ||
        (it is TemplateFieldError.LineText && it.index == index && it.part == TemplateTextPart.CODE)
}

/** The fault under the description field of line [index], if any. */
fun lineDescriptionError(errors: List<TemplateFieldError>, index: Int): TemplateFieldError? = errors.firstOrNull {
    (it is TemplateFieldError.LineDescriptionRequired && it.index == index) ||
        (it is TemplateFieldError.LineText && it.index == index && it.part == TemplateTextPart.DESCRIPTION)
}

/** The fault under the price field of line [index], if any. */
fun linePriceError(errors: List<TemplateFieldError>, index: Int): TemplateFieldError? = errors.firstOrNull {
    (it is TemplateFieldError.LinePriceRequired && it.index == index) ||
        (it is TemplateFieldError.LinePriceNegative && it.index == index) ||
        (it is TemplateFieldError.LinePriceTooPrecise && it.index == index)
}

/** The fault under the IVA choice of line [index], if any. */
fun lineIvaError(errors: List<TemplateFieldError>, index: Int): TemplateFieldError? = errors.firstOrNull {
    (it is TemplateFieldError.LineIvaRequired && it.index == index) ||
        (it is TemplateFieldError.LineIvaNotOffered && it.index == index)
}

/** The fault under the name field of extra field [index], if any. */
fun fieldNameError(errors: List<TemplateFieldError>, index: Int): TemplateFieldError? = errors.firstOrNull {
    (it is TemplateFieldError.FieldNameRequired && it.index == index) ||
        (it is TemplateFieldError.FieldNameReserved && it.index == index) ||
        (it is TemplateFieldError.FieldNameDuplicate && it.index == index) ||
        (it is TemplateFieldError.FieldText && it.index == index && it.part == TemplateTextPart.NAME)
}

/** The fault under the value field of extra field [index], if any. */
fun fieldValueError(errors: List<TemplateFieldError>, index: Int): TemplateFieldError? = errors.firstOrNull {
    it is TemplateFieldError.FieldText && it.index == index && it.part == TemplateTextPart.VALUE
}
