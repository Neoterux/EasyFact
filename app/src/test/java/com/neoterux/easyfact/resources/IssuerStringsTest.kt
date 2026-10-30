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

package com.neoterux.easyfact.resources

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * The issuer form's binding Spanish copy (owner decisions LD-4 and LD-5), read from `strings_issuer.xml`.
 *
 * A plain JVM test in the style of `SetupStringsTest`: Gradle runs `:app` unit tests with the module directory as
 * the working directory, and the file is asserted to exist so a changed one fails loudly.
 */
class IssuerStringsTest {

    private val file = File("src/main/res/values/strings_issuer.xml")

    private fun strings(): Map<String, String> {
        assertTrue("strings_issuer.xml not found at ${file.path}", file.isFile)
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = document.getElementsByTagName("string")
        return (0 until nodes.length).map { nodes.item(it) as Element }
            .associate { it.getAttribute("name") to it.textContent }
    }

    @Test
    fun theSaveButtonNamesWhatItSaves() {
        assertEquals("Guardar datos del emisor", strings().getValue("issuer_save"))
    }

    @Test
    fun theDeclineButtonOffersToTypeTheDataByHand() {
        assertEquals("Escribir los datos a mano", strings().getValue("issuer_prefill_dismiss"))
    }

    @Test
    fun theReadOnlyNoteSaysTheIssuerRucIsWrittenAsRucProveedor() {
        assertEquals(
            "En cada factura se incluye su mismo RUC como «RUC Proveedor», como lo pide el SRI. No tiene que hacer nada.",
            strings().getValue("issuer_provider_ruc_note"),
        )
    }

    @Test
    fun noProviderSwitchFieldOrErrorStringRemains() {
        val leftovers = strings().keys.filter { it.contains("provider") && it != "issuer_provider_ruc_note" }

        assertEquals(emptyList<String>(), leftovers)
        assertFalse(strings().containsKey("issuer_switch_provider"))
    }
}
