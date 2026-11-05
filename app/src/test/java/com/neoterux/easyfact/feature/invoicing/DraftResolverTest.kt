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

package com.neoterux.easyfact.feature.invoicing

import com.neoterux.easyfact.feature.invoicing.ReviewFixtures.customer
import com.neoterux.easyfact.feature.invoicing.ReviewFixtures.lumpLine
import com.neoterux.easyfact.feature.invoicing.ReviewFixtures.snapshot
import com.neoterux.easyfact.feature.invoicing.ReviewFixtures.template
import com.neoterux.easyfact.feature.invoicing.domain.DraftResolver
import com.neoterux.easyfact.feature.invoicing.domain.ReviewNotice
import com.neoterux.easyfact.feature.templates.domain.CreditTermSetting
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.invoicing.mapping.PaymentMethod
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.totals.InvoiceCalculator
import com.neoterux.easyfact.invoicing.totals.InvoiceTotals
import com.neoterux.easyfact.invoicing.totals.LineInput
import com.neoterux.easyfact.invoicing.totals.TotalsError
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A stored draft resolves into the lines and totals the document will carry, recomputed from the current template
 * and customer (D-10). Every amount is compared with the core calculator's own output, so a drift between what the
 * review shows and what core computes fails here.
 */
class DraftResolverTest {

    private fun calculated(vararg inputs: LineInput): InvoiceTotals =
        (InvoiceCalculator.calculate(inputs.toList()) as Outcome.Ok).value.value

    @Test
    fun tracer_aStoredDraftResolvesIntoDocumentLinesAndCoreTotals() {
        val model = DraftResolver.resolve(
            snapshot(quantities = mapOf(1L to "3", 2L to "2")),
            template(),
            customer(),
        )

        assertEquals(listOf("2610", "2610-B"), model.lines.map { it.code })
        assertEquals("Servicios profesionales Octubre 2026", model.lines[0].description)
        assertEquals("Consulta adicional", model.lines[1].description)

        val expected = calculated(
            LineInput(BigDecimal("3"), BigDecimal("40.00"), "0"),
            LineInput(BigDecimal("2"), BigDecimal("25.50"), "4"),
        )
        assertEquals(expected, model.totals)
        assertEquals(expected.lines[0].base, model.lines[0].subtotal)
        assertEquals(expected.lines[1].base, model.lines[1].subtotal)
        assertEquals(0, BigDecimal("120.00").compareTo(model.lines[0].subtotal))
        assertEquals(0, BigDecimal("51.00").compareTo(model.lines[1].subtotal))
        // Two groups, one per IVA code, grouped by core (TMPL-05 adjacency).
        assertEquals(listOf("0", "4"), model.totals?.taxTotals?.map { it.rateCode })
        assertEquals(0, model.missingInputs)
    }

    @Test
    fun aLumpSumTemplateResolvesToOneLineOfQuantityOneAtTheTypedTotal() {
        val model = DraftResolver.resolve(
            snapshot(lumpSum = "450.00"),
            template(TemplateStrategy.LUMP_SUM, listOf(lumpLine(3, "4"))),
            customer(),
        )

        assertEquals(1, model.lines.size)
        val line = model.lines.single()
        assertEquals(0, BigDecimal("450.00").compareTo(line.unitPrice))
        assertEquals(0, BigDecimal("450.00").compareTo(line.input))
        val expected = calculated(LineInput(BigDecimal.ONE, BigDecimal("450.00"), "4"))
        assertEquals(expected, model.totals)
        assertEquals(expected.lines.single().base, line.subtotal)
        assertEquals(0, BigDecimal.ONE.compareTo(expected.lines.single().quantity))
    }

    @Test
    fun nothingIsFrozenBeforeCommitSoAChangedPatternChangesTheResolvedText() {
        val draft = snapshot(quantities = mapOf(1L to "1", 2L to "1"))
        val first = DraftResolver.resolve(draft, template(), customer())

        val edited = template(
            lines = template().lines.map { it.copy(descriptionPattern = "Consulta de {MONTH_NAME}") },
        )
        val second = DraftResolver.resolve(draft, edited, customer())

        assertEquals("Servicios profesionales Octubre 2026", first.lines[0].description)
        assertEquals("Consulta de OCTUBRE", second.lines[0].description)
    }

    @Test
    fun theBuyerPaymentAndCreditTermComeFromTheCurrentTemplateAndCustomer() {
        val model = DraftResolver.resolve(
            snapshot(quantities = mapOf(1L to "1", 2L to "1")),
            template(
                payment = PaymentMethod.CREDIT_CARD,
                creditTerm = CreditTermSetting(30),
            ),
            customer(),
        )

        assertEquals(ReviewFixtures.CUSTOMER_NAME, model.buyerName)
        assertEquals(PaymentMethod.CREDIT_CARD, model.payment)
        assertEquals(30, model.creditTerm?.days)
        assertEquals("Monthly plan", model.templateName)
    }

    @Test
    fun theSequencePlaceholderShowsAsTheEllipsisNeverTheInternalMarker() {
        val model = DraftResolver.resolve(
            snapshot(quantities = mapOf(1L to "1")),
            template(lines = listOf(ReviewFixtures.line(1, code = "{YY}{MM}", description = "Invoice {SEQ}"))),
            customer(),
        )

        assertEquals("Invoice …", model.lines.single().description)
        assertTrue(model.lines.single().unknownTokens.isEmpty())
    }

    @Test
    fun aCustomerNamePlaceholderIsResolvedAgainstTheCurrentCustomer() {
        val model = DraftResolver.resolve(
            snapshot(quantities = mapOf(1L to "1")),
            template(lines = listOf(ReviewFixtures.line(1, description = "For {CUSTOMER_NAME}"))),
            customer(),
        )

        assertEquals("For ${ReviewFixtures.CUSTOMER_NAME}", model.lines.single().description)
    }

    @Test
    fun anInputForALineTheTemplateNoLongerHasIsIgnored() {
        // Line 99 was removed from the template but a stale screen still wrote an input for it.
        val model = DraftResolver.resolve(
            snapshot(quantities = mapOf(1L to "3", 2L to "2", 99L to "7")),
            template(),
            customer(),
        )

        assertEquals(listOf(1L, 2L), model.lines.map { it.lineId })
        assertEquals(0, model.missingInputs)
        assertEquals(
            calculated(
                LineInput(BigDecimal("3"), BigDecimal("40.00"), "0"),
                LineInput(BigDecimal("2"), BigDecimal("25.50"), "4"),
            ),
            model.totals,
        )
    }

    @Test
    fun anEmptyQuantityIsMissingNotZero() {
        val model = DraftResolver.resolve(snapshot(quantities = mapOf(2L to "2")), template(), customer())

        assertEquals(1, model.missingInputs)
        assertNull(model.lines[0].input)
        // The calculator is given zero for display, so the totals still exist.
        assertNotNull(model.totals)
    }

    @Test
    fun aLineWithoutAnIvaCodeIsRefusedByTheCalculatorAndLeavesNoTotals() {
        val model = DraftResolver.resolve(
            snapshot(quantities = mapOf(1L to "1")),
            template(lines = listOf(ReviewFixtures.line(1, iva = null))),
            customer(),
        )

        assertNull(model.totals)
        assertNull(model.lines.single().subtotal)
        assertEquals(listOf<ReviewNotice>(ReviewNotice.CalculationRefused(TotalsError.UnknownIvaCode(0))), model.notices)
    }
}
