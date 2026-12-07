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

package com.neoterux.easyfact.feature.customers

import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarning
import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarnings
import org.junit.Assert.assertEquals
import org.junit.Test

/** The taxpayer warning rule (D-17, CUST-07): strings compared as strings, a warning never blocks. */
class TaxpayerWarningsTest {

    private fun warnings(status: String?, ghost: String?, nonexistent: String?) =
        TaxpayerWarnings.warningsFor(status, ghost, nonexistent)

    @Test
    fun anActiveCleanTaxpayerHasNoWarning() {
        assertEquals(emptyList<TaxpayerWarning>(), warnings("ACTIVO", "NO", "NO"))
    }

    @Test
    fun caseSpacingAndBlankFlagsAreTolerated() {
        assertEquals(emptyList<TaxpayerWarning>(), warnings("activo ", "no", ""))
        assertEquals(emptyList<TaxpayerWarning>(), warnings("  ACTIVO", " NO ", "\t"))
    }

    @Test
    fun nothingKnownIsNoWarning() {
        assertEquals(emptyList<TaxpayerWarning>(), warnings(null, null, null))
        assertEquals(emptyList<TaxpayerWarning>(), warnings("   ", null, null))
    }

    @Test
    fun anyOtherStatusIsShownVerbatimAsTheSriWroteIt() {
        assertEquals(listOf(TaxpayerWarning.Status("SUSPENDIDO")), warnings("SUSPENDIDO", "NO", "NO"))
        assertEquals(listOf(TaxpayerWarning.Status("En proceso de cancelacion")), warnings("  En proceso de cancelacion ", null, null))
    }

    @Test
    fun aGhostFlagOtherThanNoWarns() {
        assertEquals(listOf(TaxpayerWarning.Ghost), warnings("ACTIVO", "SI", "NO"))
    }

    @Test
    fun anyNonBlankNonNoFlagValueWarnsBecauseTheWireFormatIsNotKnown() {
        assertEquals(listOf(TaxpayerWarning.NonexistentTransactions), warnings("ACTIVO", "NO", "true"))
        assertEquals(listOf(TaxpayerWarning.Ghost), warnings("ACTIVO", "1", null))
    }

    @Test
    fun severalWarningsComeInTheOrderStatusGhostNonexistent() {
        assertEquals(
            listOf(
                TaxpayerWarning.Status("PASIVO"),
                TaxpayerWarning.Ghost,
                TaxpayerWarning.NonexistentTransactions,
            ),
            warnings("PASIVO", "SI", "SI"),
        )
    }

    @Test
    fun theActiveStatusConstantIsTheSriWord() {
        assertEquals("ACTIVO", TaxpayerWarnings.ACTIVE_STATUS)
    }

    @Test
    fun aStatusLosesControlAndFormatCharactersBeforeItIsShown() {
        val raw = "SUSPEN\u202EDIDO\u0007\u200B"
        assertEquals(listOf(TaxpayerWarning.Status("SUSPENDIDO")), warnings(raw, null, null))
        assertEquals(listOf(TaxpayerWarning.Status("A B")), warnings("A\nB", null, null))
    }

    @Test
    fun aStatusMadeOnlyOfInvisibleCharactersIsNoWarning() {
        assertEquals(emptyList<TaxpayerWarning>(), warnings("\u202E\u0000\u200B", null, null))
    }

    @Test
    fun anOversizedStatusIsCutAtTheStoredCap() {
        val shown = warnings("X".repeat(10_000), null, null).single() as TaxpayerWarning.Status
        assertEquals(TaxpayerWarnings.MAX_LOOKUP_TEXT, shown.value.length)
        assertEquals(200, TaxpayerWarnings.MAX_LOOKUP_TEXT)
    }

    @Test
    fun theStoredTextAndTheShownStatusAreTheSameValue() {
        val raw = "  SUS\u202EPENDIDO " + "Y".repeat(500)
        val shown = (warnings(raw, null, null).single() as TaxpayerWarning.Status).value
        assertEquals(TaxpayerWarnings.cleanLookupText(raw), shown)
    }

    @Test
    fun aCutNeverLeavesALoneSurrogate() {
        val raw = "X".repeat(TaxpayerWarnings.MAX_LOOKUP_TEXT - 1) + "\uD83D\uDE00"
        val cleaned = TaxpayerWarnings.cleanLookupText(raw)!!
        assertEquals(TaxpayerWarnings.MAX_LOOKUP_TEXT - 1, cleaned.length)
    }

    @Test
    fun aSpanishStatusWithAccentsAndADashPassesThroughUnchanged() {
        val status = "SUSPENSI\u00D3N TEMPORAL \u2013 A\u00D1O"
        assertEquals(listOf(TaxpayerWarning.Status(status)), warnings(status, null, null))
    }

    @Test
    fun supplementaryFormatCharactersAreRemoved() {
        val raw = "\uDB40\uDC01SUS\uDB40\uDC41PENDIDO\uD834\uDD73"
        assertEquals("SUSPENDIDO", TaxpayerWarnings.cleanLookupText(raw))
    }

    @Test
    fun leadingSpacesDoNotCountTowardTheCap() {
        assertEquals("ACTIVO", TaxpayerWarnings.cleanLookupText(" ".repeat(250) + "ACTIVO"))
    }

    @Test
    fun leadingNewlinesDoNotCountTowardTheCap() {
        assertEquals("SI", TaxpayerWarnings.cleanLookupText("\n".repeat(250) + "SI"))
    }

    @Test
    fun leadingSpacesThenALongRunKeepsExactlyTheCap() {
        val cleaned = TaxpayerWarnings.cleanLookupText(" ".repeat(250) + "A".repeat(300))
        assertEquals("A".repeat(TaxpayerWarnings.MAX_LOOKUP_TEXT), cleaned)
    }

    @Test
    fun leadingNonBreakingSpacesDoNotCountTowardTheCap() {
        assertEquals("ACTIVO", TaxpayerWarnings.cleanLookupText("\u00A0".repeat(250) + "ACTIVO"))
    }

    @Test
    fun leadingWhitespaceMixedWithFormatAndControlCharsDoesNotCountTowardTheCap() {
        assertEquals("ACTIVO", TaxpayerWarnings.cleanLookupText("\u200B" + " ".repeat(250) + "\u0000ACTIVO"))
    }

    @Test
    fun normaliseFlagKeepsOnlyAbsenceAndACleanSiOrNo() {
        assertEquals(null, TaxpayerWarnings.normaliseFlag(null))
        assertEquals(null, TaxpayerWarnings.normaliseFlag("  "))
        assertEquals("NO", TaxpayerWarnings.normaliseFlag("NO "))
        assertEquals("si", TaxpayerWarnings.normaliseFlag("si"))
        assertEquals("SI", TaxpayerWarnings.normaliseFlag(" SI"))
    }

    @Test
    fun normaliseFlagTurnsAnythingUnexpectedIntoTheAnomalousConstant() {
        val anomalous = TaxpayerWarnings.ANOMALOUS_FLAG
        assertEquals(anomalous, TaxpayerWarnings.normaliseFlag("N\u0007O"))
        assertEquals(anomalous, TaxpayerWarnings.normaliseFlag("\u200B"))
        assertEquals(anomalous, TaxpayerWarnings.normaliseFlag("N\u200BO"))
        assertEquals(anomalous, TaxpayerWarnings.normaliseFlag("true"))
    }

    @Test
    fun theAnomalousConstantIsSafeAndNeverReadsAsClear() {
        val c = TaxpayerWarnings.ANOMALOUS_FLAG
        assertEquals(c, TaxpayerWarnings.cleanLookupText(c))
        assertEquals(c, TaxpayerWarnings.normaliseFlag(c))
        assertEquals(
            listOf(TaxpayerWarning.Ghost, TaxpayerWarning.NonexistentTransactions),
            warnings(null, c, c),
        )
    }

    @Test
    fun anAnomalousFlagWarnsEvenWhenItIsOnlyInvisibleOrHasAControlInside() {
        assertEquals(listOf(TaxpayerWarning.Ghost), warnings(null, "N\u0007O", "NO"))
        assertEquals(listOf(TaxpayerWarning.NonexistentTransactions), warnings(null, "NO", "\u200B"))
        assertEquals(emptyList<TaxpayerWarning>(), warnings(null, "NO ", "no"))
    }

    @Test
    fun lineAndParagraphSeparatorsInsideAStatusBecomeASpace() {
        assertEquals("A B C", TaxpayerWarnings.cleanLookupText("A\u2028B\u2029C"))
        assertEquals("A", TaxpayerWarnings.cleanLookupText("\u2028\u2029A"))
    }

    @Test
    fun aFlagOfOnlyNonAsciiSpacesIsAnomalousButAsciiWhitespaceIsAbsent() {
        val anomalous = TaxpayerWarnings.ANOMALOUS_FLAG
        assertEquals(anomalous, TaxpayerWarnings.normaliseFlag("\u00A0"))
        assertEquals(anomalous, TaxpayerWarnings.normaliseFlag("\u2028"))
        assertEquals(anomalous, TaxpayerWarnings.normaliseFlag("\u3000"))
        assertEquals(anomalous, TaxpayerWarnings.normaliseFlag("NO\u2028"))
        assertEquals(null, TaxpayerWarnings.normaliseFlag(" \t\r\n"))
        assertEquals("NO", TaxpayerWarnings.normaliseFlag("\tNO\r\n"))
        assertEquals(listOf(TaxpayerWarning.Ghost), TaxpayerWarnings.warningsFor(null, "\u00A0", "NO"))
    }
}
