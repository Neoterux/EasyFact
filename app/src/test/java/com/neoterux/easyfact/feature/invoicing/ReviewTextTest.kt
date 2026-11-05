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

import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.NoticeTone
import com.neoterux.easyfact.feature.invoicing.domain.CommitError
import com.neoterux.easyfact.feature.invoicing.domain.ReviewNotice
import com.neoterux.easyfact.feature.invoicing.ui.EmitirBlock
import com.neoterux.easyfact.feature.invoicing.ui.ReviewCopy
import com.neoterux.easyfact.feature.invoicing.ui.TaxRow
import com.neoterux.easyfact.feature.invoicing.ui.TaxRowKind
import com.neoterux.easyfact.feature.invoicing.ui.commitErrorText
import com.neoterux.easyfact.feature.invoicing.ui.emitirBlockCopy
import com.neoterux.easyfact.feature.invoicing.ui.emitirBlockText
import com.neoterux.easyfact.feature.invoicing.ui.reviewIssueDate
import com.neoterux.easyfact.feature.invoicing.ui.reviewNoticeCopy
import com.neoterux.easyfact.feature.invoicing.ui.reviewNoticeText
import com.neoterux.easyfact.feature.invoicing.ui.reviewNoticeTone
import com.neoterux.easyfact.feature.invoicing.ui.reviewPaymentLabel
import com.neoterux.easyfact.feature.invoicing.ui.taxGroupLabel
import com.neoterux.easyfact.feature.invoicing.ui.taxRows
import com.neoterux.easyfact.invoicing.mapping.PaymentMethod
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.totals.InvoiceCalculator
import com.neoterux.easyfact.invoicing.totals.InvoiceTotals
import com.neoterux.easyfact.invoicing.totals.LineInput
import com.neoterux.easyfact.invoicing.totals.TotalsError
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The words of the review screen: every notice, every Emitir reason and every commit error reaches a resource of its
 * own, and the totals rows come out of the core totals without a single amount computed here. The strings are judged
 * for blankness, duplicates and the plural quantities by `SetupStringsTest`; here the mapping from each variant is
 * exercised, because a shared or missing string would otherwise only show on a device.
 */
class ReviewTextTest {

    private fun everyNotice(): List<ReviewNotice> = buildList {
        add(ReviewNotice.CapExceeded)
        add(ReviewNotice.AdditionalInfoOverflow(excess = 2))
        add(ReviewNotice.MissingBuyerEmail)
        everyRefusal().forEach { add(ReviewNotice.CalculationRefused(it)) }
        add(ReviewNotice.ConsumidorFinal)
        add(ReviewNotice.UnknownTokens(listOf("PREFIX")))
        add(ReviewNotice.ZeroQuantities(count = 2))
        add(ReviewNotice.ZeroTotal)
        add(ReviewNotice.CarriedOver(YearMonth.of(2026, 9), lumpSum = false))
        add(ReviewNotice.CarriedOver(YearMonth.of(2026, 9), lumpSum = true))
    }

    private fun everyRefusal(): List<TotalsError> = listOf(
        TotalsError.NoLines,
        TotalsError.NegativeQuantity(0),
        TotalsError.NegativeUnitPrice(0),
        TotalsError.UnknownIvaCode(0),
        TotalsError.IvaCodeNotComputable(0),
    )

    private fun totalsOf(vararg lines: Pair<String, String>): InvoiceTotals {
        val inputs = lines.map { (price, iva) -> LineInput(BigDecimal.ONE, BigDecimal(price), iva) }
        return (InvoiceCalculator.calculate(inputs) as Outcome.Ok).value.value
    }

    @Test
    fun tracer_everyNoticeVariantMapsToARealResource() {
        for (notice in everyNotice()) {
            assertTrue("no resource for $notice", reviewNoticeText(notice) != 0)
        }
    }

    @Test
    fun theFiveRefusalsOfTheCalculatorHaveFiveDistinctSentences() {
        val ids = everyRefusal().map { reviewNoticeText(ReviewNotice.CalculationRefused(it)) }

        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun aTemplateLineWithNoIvaCodeIsTheBlockingUnknownIvaSentence() {
        val notice = ReviewNotice.CalculationRefused(TotalsError.UnknownIvaCode(0))

        assertEquals(R.string.review_notice_refused_iva, reviewNoticeText(notice))
        assertEquals(NoticeTone.BLOCKING, reviewNoticeTone(notice))
    }

    @Test
    fun theToneOfANoticeFollowsItsBlockingFlag() {
        for (notice in everyNotice()) {
            val tone = reviewNoticeTone(notice)
            assertEquals("tone of $notice", notice.isBlocking, tone == NoticeTone.BLOCKING)
        }
        assertEquals(NoticeTone.NEUTRAL, reviewNoticeTone(ReviewNotice.CarriedOver(YearMonth.of(2026, 9), false)))
        assertEquals(NoticeTone.ATTENTION, reviewNoticeTone(ReviewNotice.ConsumidorFinal))
        assertEquals(NoticeTone.ATTENTION, reviewNoticeTone(ReviewNotice.ZeroTotal))
    }

    @Test
    fun theCapSentenceTakesTheCapFromTheCoreGuardAndWritesItAsMoney() {
        val copy = reviewNoticeCopy(ReviewNotice.CapExceeded) as ReviewCopy.Str

        assertEquals(R.string.review_notice_cap_exceeded, copy.resId)
        assertEquals(listOf<Any>("\$50,00"), copy.args)
    }

    @Test
    fun theZeroTotalSentenceWritesZeroAsMoney() {
        val copy = reviewNoticeCopy(ReviewNotice.ZeroTotal) as ReviewCopy.Str

        assertEquals(listOf<Any>("\$0,00"), copy.args)
    }

    @Test
    fun theNonAnnulmentNoticeHasItsOwnSentenceApartFromTheCapNotice() {
        assertNotEquals(
            reviewNoticeText(ReviewNotice.ConsumidorFinal),
            reviewNoticeText(ReviewNotice.CapExceeded),
        )
    }

    @Test
    fun theCarriedNoticeSpeaksOfQuantitiesOrOfTheTotal() {
        val quantities = reviewNoticeText(ReviewNotice.CarriedOver(YearMonth.of(2026, 9), lumpSum = false))
        val total = reviewNoticeText(ReviewNotice.CarriedOver(YearMonth.of(2026, 9), lumpSum = true))

        assertEquals(R.string.review_notice_carried_quantities, quantities)
        assertEquals(R.string.review_notice_carried_total, total)
    }

    @Test
    fun unknownTokensAreWrappedInBracesAndAtMostThreeAreListed() {
        val one = reviewNoticeCopy(ReviewNotice.UnknownTokens(listOf("FOO"))) as ReviewCopy.Plural
        val three = reviewNoticeCopy(ReviewNotice.UnknownTokens(listOf("A", "B", "C"))) as ReviewCopy.Plural
        val five = reviewNoticeCopy(ReviewNotice.UnknownTokens(listOf("A", "B", "C", "D", "E"))) as ReviewCopy.Plural

        assertEquals(R.plurals.review_notice_unknown_tokens, one.resId)
        assertEquals(1, one.quantity)
        assertEquals(listOf<Any>("{FOO}"), one.args)
        assertEquals(R.plurals.review_notice_unknown_tokens, three.resId)
        assertEquals(listOf<Any>("{A}, {B}, {C}"), three.args)
        assertEquals(R.plurals.review_notice_unknown_tokens_more, five.resId)
        assertEquals(listOf<Any>("{A}, {B}, {C}", 2), five.args)
    }

    @Test
    fun emitirBlockMapsMissingInputsToAPluralAndTheLumpSumToItsTotalSentence() {
        val itemised = emitirBlockCopy(EmitirBlock.MissingInputs(count = 3), lumpSum = false)
        val lumpSum = emitirBlockCopy(EmitirBlock.MissingInputs(count = 1), lumpSum = true)
        val blocking = emitirBlockCopy(EmitirBlock.Blocking, lumpSum = false)

        assertEquals(ReviewCopy.Plural(R.plurals.review_emitir_missing_quantities, 3, listOf(3)), itemised)
        assertEquals(ReviewCopy.Str(R.string.review_emitir_missing_total), lumpSum)
        assertEquals(R.string.review_emitir_blocked, blocking.resId)
        assertEquals(R.string.review_emitir_blocked, emitirBlockText(EmitirBlock.Blocking, lumpSum = true))
    }

    @Test
    fun everyCommitErrorMapsToItsOwnString() {
        val errors = listOf(
            CommitError.NotReady,
            CommitError.DraftNotFound,
            CommitError.DraftIncomplete,
            CommitError.ConsumidorFinalCapExceeded,
            CommitError.MappingFailed,
        )
        val ids = errors.map { commitErrorText(it) }

        assertTrue(ids.all { it != 0 })
        assertEquals("each error needs its own message", errors.size, ids.toSet().size)
    }

    @Test
    fun theTotalsHaveOneSubtotalPerGroupAndAnIvaRowOnlyForARatedGroup() {
        val totals = totalsOf("40.00" to "0", "25.50" to "4", "10.00" to "6", "5.00" to "7")

        val rows = taxRows(totals)

        assertEquals(
            listOf(
                TaxRow("0", TaxRowKind.SUBTOTAL, totals.taxTotals.first { it.rateCode == "0" }.taxableBase),
                TaxRow("4", TaxRowKind.SUBTOTAL, totals.taxTotals.first { it.rateCode == "4" }.taxableBase),
                TaxRow("4", TaxRowKind.TAX, totals.taxTotals.first { it.rateCode == "4" }.amount),
                TaxRow("6", TaxRowKind.SUBTOTAL, totals.taxTotals.first { it.rateCode == "6" }.taxableBase),
                TaxRow("7", TaxRowKind.SUBTOTAL, totals.taxTotals.first { it.rateCode == "7" }.taxableBase),
            ),
            rows,
        )
    }

    @Test
    fun theTotalsRowsAreTheCoreAmountsUntouched() {
        val totals = totalsOf("25.50" to "4")

        val tax = taxRows(totals).single { it.kind == TaxRowKind.TAX }

        assertTrue(tax.amount === totals.taxTotals.single().amount)
    }

    @Test
    fun theTaxGroupLabelsReadTheCoreTableThroughTheIvaMapping() {
        assertEquals(
            ReviewCopy.Str(R.string.review_totals_subtotal_rated, listOf("0")),
            taxGroupLabel("0", TaxRowKind.SUBTOTAL),
        )
        assertEquals(
            ReviewCopy.Str(R.string.review_totals_subtotal_rated, listOf("15")),
            taxGroupLabel("4", TaxRowKind.SUBTOTAL),
        )
        assertEquals(
            ReviewCopy.Str(R.string.review_totals_tax_rated, listOf("15")),
            taxGroupLabel("4", TaxRowKind.TAX),
        )
        assertEquals(ReviewCopy.Str(R.string.review_totals_subtotal_not_subject), taxGroupLabel("6", TaxRowKind.SUBTOTAL))
        assertEquals(ReviewCopy.Str(R.string.review_totals_subtotal_exempt), taxGroupLabel("7", TaxRowKind.SUBTOTAL))
        assertEquals(
            ReviewCopy.Str(R.string.review_totals_subtotal_unavailable),
            taxGroupLabel("99", TaxRowKind.SUBTOTAL),
        )
    }

    @Test
    fun eachPaymentMethodHasItsOwnPlainLabel() {
        val ids = PaymentMethod.entries.map { reviewPaymentLabel(it) }

        assertTrue(ids.all { it != 0 })
        assertEquals(PaymentMethod.entries.size, ids.toSet().size)
    }

    @Test
    fun theIssueDateIsWrittenInSpanishAsText() {
        assertEquals("5 de noviembre de 2026", reviewIssueDate(LocalDate.of(2026, 11, 5)))
    }
}
