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

import com.neoterux.easyfact.data.repository.line
import com.neoterux.easyfact.data.repository.templateInput
import com.neoterux.easyfact.feature.templates.domain.ExtraField
import com.neoterux.easyfact.feature.templates.domain.LengthWarning
import com.neoterux.easyfact.feature.templates.domain.PreviewPart
import com.neoterux.easyfact.feature.templates.domain.TemplatePreview
import com.neoterux.easyfact.feature.templates.domain.TemplatePreviewResult
import com.neoterux.easyfact.invoicing.limits.DocumentLimits
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The live preview of a template (D-26, D-38): it shows what core's resolver writes for any month, with the typed
 * unknown-token names and the resolved-length warnings. Customer values are synthetic placeholders.
 */
class TemplatePreviewTest {

    private val customerName = "Test Customer S.A."
    private val customerId = "9999999999001"

    private fun preview(
        code: String = "{YY}{MM}",
        description: String = "Servicios profesionales {Month_name} {YYYY}",
        fields: List<ExtraField> = emptyList(),
        month: YearMonth = YearMonth.of(2026, 10),
        name: String = customerName,
    ): TemplatePreviewResult = TemplatePreview.resolve(
        input = templateInput(customerId = 1, lines = listOf(line(code = code, description = description)), extraFields = fields),
        customerName = name,
        customerId = customerId,
        month = month,
    )

    @Test
    fun theCodeAndDescriptionResolveForTheMonthShownIncludingAYearRollover() {
        assertEquals("2612", preview(month = YearMonth.of(2026, 12)).lines.single().first.text)
        assertEquals("2701", preview(month = YearMonth.of(2027, 1)).lines.single().first.text)
        assertEquals(
            "Servicios profesionales Octubre 2026",
            preview(month = YearMonth.of(2026, 10)).lines.single().second.text,
        )
    }

    @Test
    fun thereIsNoForwardLimitOnTheMonth() {
        assertEquals("9901", preview(month = YearMonth.of(2099, 1)).lines.single().first.text)
    }

    @Test
    fun adjacentTokensResolveIndependentlyWithNothingMerged() {
        val item = preview(code = "{YY}{MM}", month = YearMonth.of(2026, 3)).lines.single().first

        assertEquals("2603", item.text)
        assertTrue(item.unknownTokens.isEmpty())
    }

    @Test
    fun unknownTokensStayLiteralAndAreListedInFirstOccurrenceOrder() {
        val item = preview(code = "{PREFIX}-{YY}{MM}-{SUFFIX}").lines.single().first

        assertEquals("{PREFIX}-2610-{SUFFIX}", item.text)
        assertEquals(listOf("PREFIX", "SUFFIX"), item.unknownTokens)
    }

    @Test
    fun theSameUnknownTokenTwiceIsListedOnce() {
        val item = preview(code = "{FOO}{YY}{FOO}{BAR}{FOO}").lines.single().first

        assertEquals("{FOO}26{FOO}{BAR}{FOO}", item.text)
        assertEquals(listOf("FOO", "BAR"), item.unknownTokens)
    }

    @Test
    fun unknownTokensArePerFieldNotMergedAcrossCodeAndDescription() {
        val (code, description) = preview(code = "{AAA}", description = "{BBB} {AAA}").lines.single()

        assertEquals(listOf("AAA"), code.unknownTokens)
        assertEquals(listOf("BBB", "AAA"), description.unknownTokens)
    }

    @Test
    fun aMalformedOpeningBraceKeepsTheLiteralAndStillResolvesTheTokenAfterIt() {
        val item = preview(code = "{{MM}").lines.single().first

        assertEquals("the lone brace stays and the month resolves", "{10", item.text)
        // The core reports the lone brace as an unrecognised fragment; with its braces stripped it is the empty name.
        assertEquals(listOf(""), item.unknownTokens)
    }

    @Test
    fun anUnclosedTokenStaysLiteralWithOneWarning() {
        val item = preview(code = "{MM").lines.single().first

        assertEquals("{MM", item.text)
        assertEquals(listOf("MM"), item.unknownTokens)
    }

    @Test
    fun anEmptyPatternPreviewsAsEmptyText() {
        val (code, description) = preview(code = "", description = "").lines.single()

        assertEquals("", code.text)
        assertEquals("", description.text)
        assertTrue(code.unknownTokens.isEmpty())
        assertTrue(preview(fields = listOf(ExtraField("Referencia", ""))).fields.single().second.text.isEmpty())
    }

    @Test
    fun theCustomerTokensCarryTheChosenCustomer() {
        val item = preview(code = "{CUSTOMER_ID}", description = "{CUSTOMER_NAME}").lines.single()

        assertEquals(customerId, item.first.text)
        assertEquals(customerName, item.second.text)
    }

    @Test
    fun theSequentialShowsAsAnEllipsisAndNeverAsThePrivateUseMarker() {
        val item = preview(code = "{SEQ}").lines.single().first

        assertEquals(TemplatePreview.SEQUENCE_DISPLAY, item.text)
        assertFalse(item.text.contains(''))
        assertTrue(item.unknownTokens.isEmpty())
    }

    @Test
    fun aCodeAtOrUnderTheLimitHasNoLengthWarning() {
        assertEquals(25, DocumentLimits.LINE_CODE)
        // "Test Customer S.A." is 18 UTF-16 units.
        assertEquals(18, customerName.length)
        assertTrue(preview(code = "{CUSTOMER_NAME}").lengthWarnings.isEmpty())
        assertTrue(preview(code = "x".repeat(25)).lengthWarnings.isEmpty())
    }

    @Test
    fun aResolvedCodeOverTheLimitWarnsWithTheMeasuredLength() {
        val longName = customerName.padEnd(30, 'x')

        val result = preview(code = "{CUSTOMER_NAME}", name = longName)

        assertEquals(listOf(LengthWarning(PreviewPart.CODE, 0, 25, 30)), result.lengthWarnings)
    }

    @Test
    fun theSequentialCountsAtItsCommittedWidthNotAsOneUnit() {
        // The preview shows one ellipsis for {SEQ}; the document will carry EEE-PPP-NNNNNNNNN, 17 units.
        val result = preview(code = "{SEQ}-{CUSTOMER_NAME}", name = "Test Co.")

        assertEquals("…-Test Co.", result.lines.single().first.text)
        assertEquals(listOf(LengthWarning(PreviewPart.CODE, 0, 25, 17 + 1 + 8)), result.lengthWarnings)
    }

    @Test
    fun aResolvedDescriptionOverTheLimitWarns() {
        val limit = DocumentLimits.LINE_DESCRIPTION
        val result = preview(description = "x".repeat(limit + 1))

        assertEquals(listOf(LengthWarning(PreviewPart.DESCRIPTION, 0, limit, limit + 1)), result.lengthWarnings)
        assertTrue(preview(description = "x".repeat(limit)).lengthWarnings.isEmpty())
    }

    @Test
    fun anExtraFieldNameAndValueOverTheirLimitsWarnByFieldIndex() {
        val nameLimit = DocumentLimits.ADDITIONAL_FIELD_NAME
        val valueLimit = DocumentLimits.ADDITIONAL_FIELD_VALUE
        val fields = listOf(
            ExtraField("Referencia", "ok"),
            ExtraField("n".repeat(nameLimit + 1), "v".repeat(valueLimit + 1)),
        )

        val result = preview(fields = fields)

        assertEquals(
            listOf(
                LengthWarning(PreviewPart.FIELD_NAME, 1, nameLimit, nameLimit + 1),
                LengthWarning(PreviewPart.FIELD_VALUE, 1, valueLimit, valueLimit + 1),
            ),
            result.lengthWarnings,
        )
    }

    @Test
    fun anExtraFieldValueTakesTokensAndItsNameIsShownAsTyped() {
        val result = preview(fields = listOf(ExtraField("Periodo {YY}", "{PERIOD_START} - {PERIOD_END}")))

        val (name, value) = result.fields.single()
        assertEquals("Periodo {YY}", name)
        assertEquals("01/10/2026 - 31/10/2026", value.text)
    }

    @Test
    fun warningsComeInLineOrderThenFieldOrder() {
        val limit = DocumentLimits.LINE_DESCRIPTION
        val input = templateInput(
            customerId = 1,
            lines = listOf(
                line(code = "x".repeat(26), description = "ok"),
                line(code = "ok", description = "y".repeat(limit + 1)),
            ),
            extraFields = listOf(ExtraField("a", "z".repeat(DocumentLimits.ADDITIONAL_FIELD_VALUE + 1))),
        )

        val warnings = TemplatePreview.resolve(input, customerName, customerId, YearMonth.of(2026, 10)).lengthWarnings

        assertEquals(
            listOf(PreviewPart.CODE to 0, PreviewPart.DESCRIPTION to 1, PreviewPart.FIELD_VALUE to 0),
            warnings.map { it.part to it.index },
        )
    }

    @Test
    fun theResultNeverPrintsCustomerOrPatternText() {
        val result = preview(code = "{CUSTOMER_NAME}", description = "{CUSTOMER_NAME}")

        assertFalse(result.toString().contains("Test Customer"))
        assertFalse(result.lines.single().first.toString().contains("Test Customer"))
    }
}
