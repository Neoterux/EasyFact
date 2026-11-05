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

package com.neoterux.easyfact.invoicing.mapping

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The infoAdicional budget and the reserved names (D-25, LD-5). */
class AdditionalInfoBudgetTest {

    @Test
    fun remaining_countsTheFixedEntries() {
        assertEquals(13, AdditionalInfoBudget.remaining(hasAddress = false, hasPhone = false, templateFieldCount = 0))
        assertEquals(12, AdditionalInfoBudget.remaining(hasAddress = true, hasPhone = false, templateFieldCount = 0))
        assertEquals(12, AdditionalInfoBudget.remaining(hasAddress = false, hasPhone = true, templateFieldCount = 0))
        assertEquals(11, AdditionalInfoBudget.remaining(hasAddress = true, hasPhone = true, templateFieldCount = 0))
    }

    @Test
    fun remaining_reachesZeroAndGoesNegativeOnOverflow() {
        assertEquals(0, AdditionalInfoBudget.remaining(true, true, 11))
        assertEquals(-1, AdditionalInfoBudget.remaining(true, true, 12))
        assertEquals(0, AdditionalInfoBudget.remaining(false, false, 13))
    }

    @Test
    fun fixedEntries_alwaysIncludeEmailAndProviderRuc() {
        assertEquals(2, AdditionalInfoBudget.fixedEntries(hasAddress = false, hasPhone = false))
        assertEquals(4, AdditionalInfoBudget.fixedEntries(hasAddress = true, hasPhone = true))
    }

    @Test
    fun isReservedName_ignoresCaseAccentsAndSurroundingSpace() {
        for (name in listOf(
            "Email", "email", " EMAIL ", "Dirección", "direccion", "DIRECCIÓN", "Telefono", "Teléfono",
            "RUC Proveedor", "ruc proveedor",
        )) {
            assertTrue("reserved: $name", AdditionalInfoBudget.isReservedName(name))
        }
    }

    @Test
    fun isReservedName_leavesOtherNamesAlone() {
        for (name in listOf("Correo", "Orden de compra", "", "   ", "Email 2", "RUC")) {
            assertFalse("not reserved: $name", AdditionalInfoBudget.isReservedName(name))
        }
    }

    @Test
    fun names_matchTheMapperOutput() {
        assertEquals("Email", AdditionalInfoNames.EMAIL)
        assertEquals("Dirección", AdditionalInfoNames.ADDRESS)
        assertEquals("Teléfono", AdditionalInfoNames.PHONE)
        assertEquals("RUC Proveedor", AdditionalInfoNames.PROVIDER_RUC)
        assertEquals(
            listOf("Email", "Dirección", "Teléfono", "RUC Proveedor"),
            AdditionalInfoNames.RESERVED,
        )
    }
}
