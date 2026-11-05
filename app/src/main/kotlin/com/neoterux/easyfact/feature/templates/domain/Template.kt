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

package com.neoterux.easyfact.feature.templates.domain

import com.neoterux.easyfact.invoicing.mapping.PaymentMethod
import com.neoterux.easyfact.invoicing.text.SanitizerError
import java.math.BigDecimal
import java.time.Instant

/**
 * How a template's lines are priced (D-22). An ITEMISED template has several lines, each a fixed unit price
 * multiplied by a quantity typed at issue time; a LUMP_SUM template has exactly one line whose total is typed at
 * issue time, so the line stores no price. The strategy of a saved template never changes (OD-4).
 */
enum class TemplateStrategy { ITEMISED, LUMP_SUM }

/**
 * One line of a template. [id] is `null` for a line that has not been saved yet and stable afterwards: a draft's
 * quantities are keyed by it (research Pitfall 3). [codePattern] and [descriptionPattern] carry placeholder
 * tokens resolved against the billing period. [unitPrice] is `null` for a lump-sum line. [ivaCode] is the SRI
 * `codigoPorcentaje` the user chose, or `null` while none is chosen: the app never picks one (D-23).
 *
 * The patterns are customer coding data, so [toString] is a fixed string.
 */
data class LineDefinition(
    val id: Long?,
    val codePattern: String,
    val descriptionPattern: String,
    val unitPrice: BigDecimal?,
    val ivaCode: String?,
) {
    override fun toString(): String = "LineDefinition(redacted)"
}

/** An additional-information entry of a template: a fixed [name] and a [valuePattern] resolved per period. */
data class ExtraField(val name: String, val valuePattern: String) {
    override fun toString(): String = "ExtraField(redacted)"
}

/** A credit term of whole [days] (D-24, D-29: days only); the unit written to the document is `CreditUnit.DAYS`. */
data class CreditTermSetting(val days: Int)

/**
 * What the template editor submits: [id] is `null` for a new template. [customerId] and [strategy] are `null`
 * while the user has not chosen them. Text is raw as typed; the repository validates and cleans it on save.
 * [toString] is a fixed string: the name and patterns are customer coding data.
 */
data class TemplateInput(
    val id: Long?,
    val customerId: Long?,
    val name: String,
    val strategy: TemplateStrategy?,
    val lines: List<LineDefinition>,
    val paymentMethod: PaymentMethod,
    val creditTerm: CreditTermSetting?,
    val extraFields: List<ExtraField>,
) {
    override fun toString(): String = "TemplateInput(redacted)"
}

/**
 * A saved template. [lines] and [extraFields] are in the order the user gave them, every line with its stable
 * id. [customerLocked] is `true` once any non-draft invoice exists for the template, from which point the
 * customer can no longer change (D-30). [toString] is a fixed string.
 */
data class Template(
    val id: Long,
    val customerId: Long,
    val name: String,
    val strategy: TemplateStrategy,
    val lines: List<LineDefinition>,
    val paymentMethod: PaymentMethod,
    val creditTerm: CreditTermSetting?,
    val extraFields: List<ExtraField>,
    val createdAt: Instant,
    val customerLocked: Boolean,
) {
    /** This template as an editor submission, ids kept, so saving it again is an update in place. */
    fun toInput(): TemplateInput = TemplateInput(
        id = id,
        customerId = customerId,
        name = name,
        strategy = strategy,
        lines = lines,
        paymentMethod = paymentMethod,
        creditTerm = creditTerm,
        extraFields = extraFields,
    )

    override fun toString(): String = "Template(redacted)"
}

/** Which text of a line or an extra field a [SanitizerError] belongs to. */
enum class TemplateTextPart { NAME, CODE, DESCRIPTION, VALUE }

/**
 * One fault in a submitted template, kept typed so the editor can word it beside its own field. The `index`
 * of a line or field fault is the zero-based position in the submitted list. No variant carries the text that
 * was checked: the sanitiser error names the fault and, at most, a measured length.
 */
sealed interface TemplateFieldError {

    /** The template name is empty. */
    data object NameRequired : TemplateFieldError

    /** The template name was refused by the sanitiser or is over its limit. */
    data class NameText(val error: SanitizerError) : TemplateFieldError

    /** No customer is chosen. */
    data object CustomerRequired : TemplateFieldError

    /** No item strategy is chosen. */
    data object StrategyRequired : TemplateFieldError

    /** An itemised template has no line. */
    data object NoLines : TemplateFieldError

    /** A lump-sum template does not have exactly one line. */
    data object LumpSumNeedsOneLine : TemplateFieldError

    /** The code pattern of line [index] is empty. */
    data class LineCodeRequired(val index: Int) : TemplateFieldError

    /** The description pattern of line [index] is empty. */
    data class LineDescriptionRequired(val index: Int) : TemplateFieldError

    /** A pattern of line [index] was refused by the sanitiser or is over the pattern limit. */
    data class LineText(val index: Int, val part: TemplateTextPart, val error: SanitizerError) : TemplateFieldError

    /** An itemised line [index] has no unit price. */
    data class LinePriceRequired(val index: Int) : TemplateFieldError

    /** The unit price of line [index] is below zero. */
    data class LinePriceNegative(val index: Int) : TemplateFieldError

    /** The unit price of line [index] has more than two decimals (OD-7). */
    data class LinePriceTooPrecise(val index: Int) : TemplateFieldError

    /** Line [index] has no IVA code; the app never preselects one (D-23). */
    data class LineIvaRequired(val index: Int) : TemplateFieldError

    /** The IVA code of line [index] is not one the app offers, so it is neither kept nor replaced silently. */
    data class LineIvaNotOffered(val index: Int) : TemplateFieldError

    /** The credit term is outside 1..9999 days. */
    data object CreditTermOutOfRange : TemplateFieldError

    /** The name of extra field [index] is empty. */
    data class FieldNameRequired(val index: Int) : TemplateFieldError

    /** The name of extra field [index] is one the document writes itself. */
    data class FieldNameReserved(val index: Int) : TemplateFieldError

    /** The name of extra field [index] repeats an earlier field's name, ignoring case and accents. */
    data class FieldNameDuplicate(val index: Int) : TemplateFieldError

    /** A text of extra field [index] was refused by the sanitiser or is over its limit. */
    data class FieldText(val index: Int, val part: TemplateTextPart, val error: SanitizerError) : TemplateFieldError

    /**
     * More extra fields than the document has room for. [remaining] is the slots left after the customer's
     * entries, and negative: its absolute value is how many fields to remove (research Pitfall 5).
     */
    data class TooManyFields(val remaining: Int) : TemplateFieldError
}

/** Why a template could not be saved or duplicated. */
sealed interface TemplateSaveError {

    /** One or more fields failed validation; nothing was stored. */
    data class Fields(val errors: List<TemplateFieldError>) : TemplateSaveError

    /** The strategy of a saved template cannot change (OD-4, research Pitfall 4). */
    data object StrategyLocked : TemplateSaveError

    /** A non-draft invoice exists for the template, so its customer cannot change (D-30). */
    data object CustomerLocked : TemplateSaveError

    /** The chosen customer does not exist or is archived. */
    data object CustomerNotAvailable : TemplateSaveError

    /** The template, or a line the submission names, does not exist. */
    data object NotFound : TemplateSaveError

    /** Something threw inside the write; the transaction rolled back and nothing changed. */
    data object RolledBack : TemplateSaveError
}
