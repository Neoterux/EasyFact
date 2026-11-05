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
}
