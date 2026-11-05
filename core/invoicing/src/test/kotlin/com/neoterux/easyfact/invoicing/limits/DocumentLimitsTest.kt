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

package com.neoterux.easyfact.invoicing.limits

import com.neoterux.easyfact.invoicing.factura.FacturaWriter
import org.junit.Assert.assertEquals
import org.junit.Test

/** The public limits equal the writer's own facets, so the app and the document cannot disagree. */
class DocumentLimitsTest {

    private fun facetMax(path: String): Int? = FacturaWriter.FACETS.first { it.path == path }.maxLength

    @Test
    fun limits_haveTheSriValues() {
        assertEquals(300, DocumentLimits.BUYER_NAME)
        assertEquals(20, DocumentLimits.BUYER_IDENTIFICATION)
        assertEquals(25, DocumentLimits.LINE_CODE)
        assertEquals(300, DocumentLimits.LINE_DESCRIPTION)
        assertEquals(300, DocumentLimits.ADDITIONAL_FIELD_NAME)
        assertEquals(300, DocumentLimits.ADDITIONAL_FIELD_VALUE)
        assertEquals(10, DocumentLimits.CREDIT_TERM_UNIT)
        assertEquals(15, DocumentLimits.ADDITIONAL_INFO_MAX_ENTRIES)
    }

    @Test
    fun limits_equalTheWritersFacets() {
        assertEquals(facetMax("factura/infoFactura/razonSocialComprador"), DocumentLimits.BUYER_NAME)
        assertEquals(facetMax("factura/infoFactura/identificacionComprador"), DocumentLimits.BUYER_IDENTIFICATION)
        assertEquals(facetMax("factura/detalles/detalle/codigoPrincipal"), DocumentLimits.LINE_CODE)
        assertEquals(facetMax("factura/detalles/detalle/descripcion"), DocumentLimits.LINE_DESCRIPTION)
        assertEquals(facetMax("factura/infoAdicional/campoAdicional/@nombre"), DocumentLimits.ADDITIONAL_FIELD_NAME)
        assertEquals(facetMax("factura/infoAdicional/campoAdicional"), DocumentLimits.ADDITIONAL_FIELD_VALUE)
        assertEquals(facetMax("factura/infoFactura/pagos/pago/unidadTiempo"), DocumentLimits.CREDIT_TERM_UNIT)
        assertEquals(
            FacturaWriter.FACETS.first { it.path == "factura/infoAdicional/campoAdicional" }.maxOccurs,
            DocumentLimits.ADDITIONAL_INFO_MAX_ENTRIES,
        )
    }
}
