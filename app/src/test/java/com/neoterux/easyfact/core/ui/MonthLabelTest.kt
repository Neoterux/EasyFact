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

package com.neoterux.easyfact.core.ui

import com.neoterux.easyfact.feature.worklist.domain.WorklistState
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Test

class MonthLabelTest {

    @Test
    fun theMonthIsSpelledOutWithACapitalLetter() {
        assertEquals("Octubre 2026", MonthLabel.format(YearMonth.of(2026, 10)))
        assertEquals("Septiembre 2026", MonthLabel.format(YearMonth.of(2026, 9)))
        assertEquals("Enero 2027", MonthLabel.format(YearMonth.of(2027, 1)))
    }

    @Test
    fun theWorklistStatesSortFromNeedsAttentionToSkipped() {
        val sorted = WorklistState.entries.sortedBy { it.sortGroup }

        assertEquals(
            listOf(
                WorklistState.NEEDS_ATTENTION,
                WorklistState.DUE,
                WorklistState.DRAFT,
                WorklistState.IN_PROGRESS,
                WorklistState.AUTHORIZED,
                WorklistState.SKIPPED,
            ),
            sorted,
        )
        assertEquals(listOf(1, 2, 3, 4, 5, 6), sorted.map { it.sortGroup })
    }

    @Test
    fun aRatedCodeKeepsOnlyThePercentage() {
        assertEquals(IvaLabelKind.Rated("15"), ivaLabelKind("4"))
        assertEquals(IvaLabelKind.Rated("0"), ivaLabelKind("0"))
        assertEquals(IvaLabelKind.Rated("5"), ivaLabelKind("5"))
    }

    @Test
    fun theNonRatedCodesKeepTheirOwnKind() {
        assertEquals(IvaLabelKind.NotSubject, ivaLabelKind("6"))
        assertEquals(IvaLabelKind.Exempt, ivaLabelKind("7"))
    }

    @Test
    fun theDifferentiatedUnknownAndMissingCodesAreUnavailable() {
        assertEquals(IvaLabelKind.Unavailable, ivaLabelKind("8"))
        assertEquals(IvaLabelKind.Unavailable, ivaLabelKind("99"))
        assertEquals(IvaLabelKind.Unavailable, ivaLabelKind(null))
    }
}
