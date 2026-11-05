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

package com.neoterux.easyfact.feature.templates

import com.neoterux.easyfact.R
import com.neoterux.easyfact.feature.templates.domain.PreviewPart
import com.neoterux.easyfact.feature.templates.domain.TemplateFieldError
import com.neoterux.easyfact.feature.templates.domain.TemplateTextPart
import com.neoterux.easyfact.feature.templates.ui.fieldNameError
import com.neoterux.easyfact.feature.templates.ui.fieldValueError
import com.neoterux.easyfact.feature.templates.ui.lengthWarningText
import com.neoterux.easyfact.feature.templates.ui.lineCodeError
import com.neoterux.easyfact.feature.templates.ui.lineDescriptionError
import com.neoterux.easyfact.feature.templates.ui.lineIvaError
import com.neoterux.easyfact.feature.templates.ui.linePriceError
import com.neoterux.easyfact.feature.templates.ui.templateFieldErrorText
import com.neoterux.easyfact.invoicing.text.SanitizerError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every template field error and length warning reaches a real resource, and the messages that must differ do
 * differ. The strings are judged for blankness and duplicates by `SetupStringsTest`; here the mapping from each
 * variant is exercised, because a shared or missing string would otherwise only show on a screen.
 */
class TemplateStepTextTest {

    private val everySanitizerError: List<SanitizerError> = listOf(
        SanitizerError.ControlCharacter("f"),
        SanitizerError.UnsupportedCharacter("f"),
        SanitizerError.Empty("f"),
        SanitizerError.TooLong("f", maxLength = 300, actualLength = 301),
    )

    /** One of every variant, and every sanitiser error inside the three variants that carry one. */
    private fun everyError(): List<TemplateFieldError> = buildList {
        add(TemplateFieldError.NameRequired)
        everySanitizerError.forEach { add(TemplateFieldError.NameText(it)) }
        add(TemplateFieldError.CustomerRequired)
        add(TemplateFieldError.StrategyRequired)
        add(TemplateFieldError.NoLines)
        add(TemplateFieldError.LumpSumNeedsOneLine)
        add(TemplateFieldError.LineCodeRequired(0))
        add(TemplateFieldError.LineDescriptionRequired(0))
        for (part in TemplateTextPart.entries) {
            everySanitizerError.forEach { add(TemplateFieldError.LineText(0, part, it)) }
        }
        add(TemplateFieldError.LinePriceRequired(0))
        add(TemplateFieldError.LinePriceNegative(0))
        add(TemplateFieldError.LinePriceTooPrecise(0))
        add(TemplateFieldError.LineIvaRequired(0))
        add(TemplateFieldError.LineIvaNotOffered(0))
        add(TemplateFieldError.CreditTermOutOfRange)
        add(TemplateFieldError.FieldNameRequired(0))
        add(TemplateFieldError.FieldNameReserved(0))
        add(TemplateFieldError.FieldNameDuplicate(0))
        for (part in TemplateTextPart.entries) {
            everySanitizerError.forEach { add(TemplateFieldError.FieldText(0, part, it)) }
        }
        add(TemplateFieldError.TooManyFields(remaining = -2))
    }

    @Test
    fun everyFieldErrorVariantMapsToARealString() {
        for (error in everyError()) {
            assertTrue("no string for $error", templateFieldErrorText(error) != 0)
        }
    }

    @Test
    fun everyLengthWarningPartMapsToItsOwnString() {
        val ids = PreviewPart.entries.map { lengthWarningText(it) }

        assertTrue(ids.all { it != 0 })
        assertEquals("each part needs its own message", ids.size, ids.toSet().size)
    }

    @Test
    fun theLengthWarningsAreTheTextsTheStringsResearchNamed() {
        assertEquals(R.string.template_steps_length_code, lengthWarningText(PreviewPart.CODE))
        assertEquals(R.string.template_steps_length_description, lengthWarningText(PreviewPart.DESCRIPTION))
        assertEquals(R.string.template_steps_length_field_name, lengthWarningText(PreviewPart.FIELD_NAME))
        assertEquals(R.string.template_steps_length_field_value, lengthWarningText(PreviewPart.FIELD_VALUE))
    }

    @Test
    fun theReservedAndTheDuplicateFieldNameHaveTheirTwoDistinctStrings() {
        val reserved = templateFieldErrorText(TemplateFieldError.FieldNameReserved(0))
        val duplicate = templateFieldErrorText(TemplateFieldError.FieldNameDuplicate(0))

        assertEquals(R.string.template_steps_error_field_name_reserved, reserved)
        assertEquals(R.string.template_steps_error_field_name_duplicate, duplicate)
        assertNotEquals(reserved, duplicate)
    }

    @Test
    fun theUnsupportedCharacterMessageServesEverySanitiserFaultOfAnyText() {
        val expected = R.string.template_steps_error_unsupported_characters
        for (part in TemplateTextPart.entries) {
            for (error in listOf(SanitizerError.ControlCharacter("f"), SanitizerError.UnsupportedCharacter("f"))) {
                assertEquals(expected, templateFieldErrorText(TemplateFieldError.LineText(0, part, error)))
                assertEquals(expected, templateFieldErrorText(TemplateFieldError.FieldText(0, part, error)))
            }
        }
        assertEquals(
            expected,
            templateFieldErrorText(TemplateFieldError.NameText(SanitizerError.UnsupportedCharacter("f"))),
        )
    }

    @Test
    fun theFaultsTheSpecNamesEachHaveTheirOwnString() {
        val distinct = listOf(
            TemplateFieldError.LineCodeRequired(0),
            TemplateFieldError.LineDescriptionRequired(0),
            TemplateFieldError.LinePriceRequired(0),
            TemplateFieldError.LinePriceNegative(0),
            TemplateFieldError.LineIvaRequired(0),
            TemplateFieldError.LineIvaNotOffered(0),
            TemplateFieldError.FieldNameRequired(0),
            TemplateFieldError.NameRequired,
            TemplateFieldError.NoLines,
            TemplateFieldError.TooManyFields(-1),
        ).map { templateFieldErrorText(it) }

        assertEquals(distinct.size, distinct.toSet().size)
        assertEquals(R.string.template_steps_error_code_required, templateFieldErrorText(TemplateFieldError.LineCodeRequired(3)))
        assertEquals(R.string.template_steps_error_iva_required, templateFieldErrorText(TemplateFieldError.LineIvaRequired(3)))
        assertEquals(
            R.string.template_steps_error_decimal_format,
            templateFieldErrorText(TemplateFieldError.LinePriceTooPrecise(3)),
        )
    }

    // --- Which error belongs under which field -----------------------------------------------------

    @Test
    fun aLineErrorIsFoundOnlyForItsOwnLineAndItsOwnField() {
        val errors = listOf(
            TemplateFieldError.LineCodeRequired(1),
            TemplateFieldError.LineText(0, TemplateTextPart.DESCRIPTION, SanitizerError.UnsupportedCharacter("f")),
            TemplateFieldError.LinePriceRequired(1),
            TemplateFieldError.LineIvaNotOffered(0),
        )

        assertEquals(TemplateFieldError.LineCodeRequired(1), lineCodeError(errors, 1))
        assertNull(lineCodeError(errors, 0))
        assertEquals(errors[1], lineDescriptionError(errors, 0))
        assertNull(lineDescriptionError(errors, 1))
        assertEquals(TemplateFieldError.LinePriceRequired(1), linePriceError(errors, 1))
        assertNull(linePriceError(errors, 0))
        assertEquals(TemplateFieldError.LineIvaNotOffered(0), lineIvaError(errors, 0))
        assertNull(lineIvaError(errors, 1))
    }

    @Test
    fun anExtraFieldNameErrorAndAValueErrorStayUnderTheirOwnControl() {
        val unsupported = SanitizerError.UnsupportedCharacter("f")
        val errors = listOf(
            TemplateFieldError.FieldNameReserved(2),
            TemplateFieldError.FieldText(2, TemplateTextPart.VALUE, unsupported),
            TemplateFieldError.FieldText(0, TemplateTextPart.NAME, unsupported),
        )

        assertEquals(TemplateFieldError.FieldNameReserved(2), fieldNameError(errors, 2))
        assertEquals(errors[2], fieldNameError(errors, 0))
        assertNull(fieldNameError(errors, 1))
        assertEquals(errors[1], fieldValueError(errors, 2))
        assertNull(fieldValueError(errors, 0))
    }
}
