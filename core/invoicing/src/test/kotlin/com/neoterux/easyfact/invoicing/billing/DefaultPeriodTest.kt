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

package com.neoterux.easyfact.invoicing.billing

import com.neoterux.easyfact.invoicing.placeholder.BillingPeriod
import com.neoterux.easyfact.invoicing.placeholder.PlaceholderContext
import com.neoterux.easyfact.invoicing.placeholder.PlaceholderResolver
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The default billing period, its cutoff rule and the calendar-month factory (D-01, D-02). */
class DefaultPeriodTest {

    private fun on(year: Int, month: Int, day: Int) = LocalDate.of(year, month, day)

    private fun ym(year: Int, month: Int) = YearMonth.of(year, month)

    @Test
    fun defaultFor_cutoffDayItselfStillBillsThePreviousMonth() {
        assertEquals(ym(2026, 9), DefaultPeriod.defaultFor(on(2026, 10, 10), 10))
    }

    @Test
    fun defaultFor_dayAfterCutoffBillsTheCurrentMonth() {
        assertEquals(ym(2026, 10), DefaultPeriod.defaultFor(on(2026, 10, 11), 10))
    }

    @Test
    fun defaultFor_firstDaysOfJanuaryRollBackToDecember() {
        for (day in 1..10) {
            assertEquals("day $day", ym(2026, 12), DefaultPeriod.defaultFor(on(2027, 1, day), 10))
        }
        assertEquals(ym(2027, 1), DefaultPeriod.defaultFor(on(2027, 1, 11), 10))
    }

    @Test
    fun defaultFor_edgeCutoffsOneAndTwentyEight() {
        assertEquals(ym(2026, 10), DefaultPeriod.defaultFor(on(2026, 10, 31), 28))
        assertEquals(ym(2026, 9), DefaultPeriod.defaultFor(on(2026, 10, 28), 28))
        assertEquals(ym(2026, 2), DefaultPeriod.defaultFor(on(2026, 3, 1), 1))
        assertEquals(ym(2026, 3), DefaultPeriod.defaultFor(on(2026, 3, 2), 1))
    }

    @Test
    fun defaultFor_outOfRangeCutoffBehavesAsTheDefault() {
        for (bad in listOf(0, 29, -3, 31, Int.MAX_VALUE, Int.MIN_VALUE)) {
            for (day in listOf(1, 10, 11, 28, 31)) {
                val today = on(2026, 10, day)
                assertEquals(
                    "cutoff $bad, day $day",
                    DefaultPeriod.defaultFor(today, DefaultPeriod.DEFAULT_CUTOFF_DAY),
                    DefaultPeriod.defaultFor(today, bad),
                )
            }
        }
    }

    @Test
    fun isValidCutoffDay_acceptsExactlyOneToTwentyEight() {
        assertTrue(DefaultPeriod.isValidCutoffDay(1))
        assertTrue(DefaultPeriod.isValidCutoffDay(28))
        assertFalse(DefaultPeriod.isValidCutoffDay(0))
        assertFalse(DefaultPeriod.isValidCutoffDay(29))
        assertEquals(10, DefaultPeriod.DEFAULT_CUTOFF_DAY)
    }

    @Test
    fun nextPeriodAfterDefault_isTheMonthAfterTheDefault() {
        assertEquals(ym(2026, 10), DefaultPeriod.nextPeriodAfterDefault(on(2026, 10, 5), 10))
        assertEquals(ym(2026, 11), DefaultPeriod.nextPeriodAfterDefault(on(2026, 10, 20), 10))
        assertEquals(ym(2027, 1), DefaultPeriod.nextPeriodAfterDefault(on(2026, 12, 20), 10))
    }

    @Test
    fun ofMonth_spansTheWholeCalendarMonth() {
        val leap = BillingPeriod.ofMonth(ym(2028, 2))
        assertEquals(on(2028, 2, 1), leap.start)
        assertEquals(on(2028, 2, 29), leap.end)
        assertEquals(on(2027, 2, 28), BillingPeriod.ofMonth(ym(2027, 2)).end)
        assertEquals(on(2026, 12, 31), BillingPeriod.ofMonth(ym(2026, 12)).end)
    }

    @Test
    fun tracer_todayAndCutoffResolveTheYearMonthPatternOfTheOpeningPeriod() {
        fun previewFor(today: LocalDate): String {
            val period = BillingPeriod.ofMonth(DefaultPeriod.defaultFor(today, 10))
            val context = PlaceholderContext(period, "Test Customer S.A.", "9".repeat(13))
            val computed = PlaceholderResolver.preview("{YY}{MM}", context)
            assertTrue("no warning for $today", computed.warnings.isEmpty())
            return computed.value.text
        }
        assertEquals("2609", previewFor(on(2026, 10, 10)))
        assertEquals("2610", previewFor(on(2026, 10, 11)))
        // December and January: the rollover the worklist hits every year.
        assertEquals("2612", previewFor(on(2027, 1, 5)))
        assertEquals("2701", previewFor(on(2027, 2, 5)))
    }

    @Test
    fun preview_resolvesRolloverMonthsFromOfMonth() {
        fun text(month: YearMonth): String {
            val context = PlaceholderContext(BillingPeriod.ofMonth(month), "Test Customer S.A.", "9".repeat(13))
            return PlaceholderResolver.preview("{YY}{MM}", context).value.text
        }
        assertEquals("2612", text(ym(2026, 12)))
        assertEquals("2701", text(ym(2027, 1)))
    }
}
