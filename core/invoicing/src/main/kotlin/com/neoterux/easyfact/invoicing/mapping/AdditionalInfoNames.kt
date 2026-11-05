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

/**
 * The names of the four fixed `infoAdicional` entries the mapper writes (D-18, D-19, LD-5), in document
 * order. They are document content, so they keep their Spanish spelling. [InvoiceMapper] reads its names
 * from here, which keeps the list the app checks user fields against identical to the bytes emitted.
 */
object AdditionalInfoNames {

    const val EMAIL = "Email"
    const val ADDRESS = "Dirección"
    const val PHONE = "Teléfono"
    const val PROVIDER_RUC = "RUC Proveedor"

    /** The four reserved names in document order. */
    val RESERVED: List<String> = listOf(EMAIL, ADDRESS, PHONE, PROVIDER_RUC)
}
