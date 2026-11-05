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

import com.neoterux.easyfact.invoicing.limits.DocumentLimits
import com.neoterux.easyfact.invoicing.mapping.AdditionalInfoBudget
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.text.SanitizerError
import com.neoterux.easyfact.invoicing.text.TextSanitizer
import java.math.BigDecimal
import java.text.Normalizer
import java.util.Locale

/**
 * Validates and cleans a submitted template (TMPL-01..07, D-22..D-27). Pure: no clock, no storage, no platform
 * class, so every rule runs on the JVM.
 *
 * Every field is checked and every fault is returned, the first fault of each field, in field order. The
 * returned input carries the cleaned text of every field that passed (NFC, folded spaces, collapsed runs), so a
 * save stores exactly what was validated.
 *
 * The limits here are the editor's own bounds on stored text. The resolved text, with the placeholders replaced
 * by a period's values, is checked against `DocumentLimits` as a live warning (plan 05-12), and the mapper's
 * refusal at commit stays the authority.
 */
object TemplateValidator {

    /** The longest template name, in UTF-16 code units. The name is never written to a document. */
    const val MAX_NAME = 100

    /** The longest stored pattern, in UTF-16 code units. A pattern is not document text until it is resolved. */
    const val MAX_PATTERN = 300

    /** The fewest and the most days of a credit term. */
    const val MIN_CREDIT_DAYS = 1
    const val MAX_CREDIT_DAYS = 9999

    /** The most decimals a unit price may carry (OD-7). */
    private const val PRICE_SCALE = 2

    private const val NAME_FIELD = "nombrePlantilla"
    private const val CODE_FIELD = "codigoPrincipal"
    private const val DESCRIPTION_FIELD = "descripcion"
    private const val FIELD_NAME_FIELD = "campoAdicional/@nombre"
    private const val FIELD_VALUE_FIELD = "campoAdicional"

    /**
     * Validates [input]. [customerHasAddress] and [customerHasPhone] describe the bound customer: the mapper
     * writes those two entries itself, and the extra fields must fit in what is left of the document's
     * `infoAdicional` cap (D-25).
     */
    fun validate(
        input: TemplateInput,
        customerHasAddress: Boolean,
        customerHasPhone: Boolean,
    ): Pair<TemplateInput, List<TemplateFieldError>> {
        val errors = mutableListOf<TemplateFieldError>()
        val name = nameOf(input.name, errors)
        if (input.customerId == null) errors += TemplateFieldError.CustomerRequired
        val strategy = input.strategy
        if (strategy == null) errors += TemplateFieldError.StrategyRequired
        val lines = linesOf(input.lines, strategy, errors)
        val creditTerm = input.creditTerm
        if (creditTerm != null && creditTerm.days !in MIN_CREDIT_DAYS..MAX_CREDIT_DAYS) {
            errors += TemplateFieldError.CreditTermOutOfRange
        }
        val extraFields = extraFieldsOf(input.extraFields, errors)
        val remaining = AdditionalInfoBudget.remaining(customerHasAddress, customerHasPhone, input.extraFields.size)
        if (remaining < 0) errors += TemplateFieldError.TooManyFields(remaining)
        val cleaned = input.copy(name = name, lines = lines, extraFields = extraFields)
        return cleaned to errors
    }

    private fun nameOf(raw: String, errors: MutableList<TemplateFieldError>): String =
        when (val result = TextSanitizer.required(NAME_FIELD, raw, MAX_NAME)) {
            is Outcome.Ok -> result.value
            is Outcome.Err -> {
                errors += if (result.error is SanitizerError.Empty) {
                    TemplateFieldError.NameRequired
                } else {
                    TemplateFieldError.NameText(result.error)
                }
                raw
            }
        }

    private fun linesOf(
        raw: List<LineDefinition>,
        strategy: TemplateStrategy?,
        errors: MutableList<TemplateFieldError>,
    ): List<LineDefinition> {
        when (strategy) {
            TemplateStrategy.ITEMISED -> if (raw.isEmpty()) errors += TemplateFieldError.NoLines
            TemplateStrategy.LUMP_SUM -> if (raw.size != 1) errors += TemplateFieldError.LumpSumNeedsOneLine
            null -> Unit
        }
        return raw.mapIndexed { index, line -> lineOf(index, line, strategy, errors) }
    }

    private fun lineOf(
        index: Int,
        line: LineDefinition,
        strategy: TemplateStrategy?,
        errors: MutableList<TemplateFieldError>,
    ): LineDefinition {
        val code = when (val result = TextSanitizer.required(CODE_FIELD, line.codePattern, MAX_PATTERN)) {
            is Outcome.Ok -> result.value
            is Outcome.Err -> {
                errors += if (result.error is SanitizerError.Empty) {
                    TemplateFieldError.LineCodeRequired(index)
                } else {
                    TemplateFieldError.LineText(index, TemplateTextPart.CODE, result.error)
                }
                line.codePattern
            }
        }
        val description = when (val result = TextSanitizer.required(DESCRIPTION_FIELD, line.descriptionPattern, MAX_PATTERN)) {
            is Outcome.Ok -> result.value
            is Outcome.Err -> {
                errors += if (result.error is SanitizerError.Empty) {
                    TemplateFieldError.LineDescriptionRequired(index)
                } else {
                    TemplateFieldError.LineText(index, TemplateTextPart.DESCRIPTION, result.error)
                }
                line.descriptionPattern
            }
        }
        val price = when (strategy) {
            TemplateStrategy.ITEMISED -> priceOf(index, line.unitPrice, errors)
            // A lump-sum line has no price: the total is typed when the invoice is issued (D-22).
            TemplateStrategy.LUMP_SUM, null -> null
        }
        val iva = line.ivaCode
        when {
            iva == null -> errors += TemplateFieldError.LineIvaRequired(index)
            !IvaChoices.isOffered(iva) -> errors += TemplateFieldError.LineIvaNotOffered(index)
        }
        return line.copy(codePattern = code, descriptionPattern = description, unitPrice = price, ivaCode = iva)
    }

    private fun priceOf(index: Int, raw: BigDecimal?, errors: MutableList<TemplateFieldError>): BigDecimal? {
        when {
            raw == null -> errors += TemplateFieldError.LinePriceRequired(index)
            raw.signum() < 0 -> errors += TemplateFieldError.LinePriceNegative(index)
            raw.stripTrailingZeros().scale() > PRICE_SCALE -> errors += TemplateFieldError.LinePriceTooPrecise(index)
        }
        return raw
    }

    private fun extraFieldsOf(raw: List<ExtraField>, errors: MutableList<TemplateFieldError>): List<ExtraField> {
        val seen = mutableSetOf<String>()
        return raw.mapIndexed { index, field ->
            var nameCleaned = false
            val name = when (val result = TextSanitizer.required(FIELD_NAME_FIELD, field.name, DocumentLimits.ADDITIONAL_FIELD_NAME)) {
                is Outcome.Ok -> {
                    nameCleaned = true
                    result.value
                }
                is Outcome.Err -> {
                    errors += if (result.error is SanitizerError.Empty) {
                        TemplateFieldError.FieldNameRequired(index)
                    } else {
                        TemplateFieldError.FieldText(index, TemplateTextPart.NAME, result.error)
                    }
                    field.name
                }
            }
            val fault = if (nameCleaned) nameFaultOf(index, name, seen) else null
            if (fault != null) errors += fault
            val value = when (val result = TextSanitizer.required(FIELD_VALUE_FIELD, field.valuePattern, MAX_PATTERN)) {
                is Outcome.Ok -> result.value
                is Outcome.Err -> {
                    errors += TemplateFieldError.FieldText(index, TemplateTextPart.VALUE, result.error)
                    field.valuePattern
                }
            }
            ExtraField(name, value)
        }
    }

    /**
     * The reserved-name or duplicate fault of a field name that cleaned successfully, `null` when there is
     * none. Every name that passes is remembered in [seen], folded, so a later field can be compared with it.
     */
    private fun nameFaultOf(index: Int, name: String, seen: MutableSet<String>): TemplateFieldError? {
        if (AdditionalInfoBudget.isReservedName(name)) return TemplateFieldError.FieldNameReserved(index)
        return if (seen.add(fold(name))) null else TemplateFieldError.FieldNameDuplicate(index)
    }

    /** The name without accents or case, the comparison the reserved-name check uses too. */
    private fun fold(name: String): String {
        val decomposed = Normalizer.normalize(name.trim(), Normalizer.Form.NFD)
        val out = StringBuilder(decomposed.length)
        for (ch in decomposed) {
            if (Character.getType(ch) != Character.NON_SPACING_MARK.toInt()) out.append(ch)
        }
        return out.toString().lowercase(Locale.ROOT)
    }
}
