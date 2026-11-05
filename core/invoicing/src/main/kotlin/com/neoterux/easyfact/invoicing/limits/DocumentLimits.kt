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

import com.neoterux.easyfact.invoicing.mapping.FieldLimits
import com.neoterux.easyfact.invoicing.mapping.InvoiceMapper

/**
 * The SRI limits the app checks before a document is built, as a public read-only view of the writer's
 * facet table (research Pitfall 1: [FieldLimits] is `internal`).
 *
 * Every value delegates to [FieldLimits.maxLength], or for [ADDITIONAL_INFO_MAX_ENTRIES] to the cap the
 * mapper enforces, so no length is written here and none can drift from the schema. A missing facet is an
 * engine bug, not a user error, and fails with a constant message.
 *
 * Lengths count UTF-16 code units (D-13). The app checks RESOLVED text against them at save time as a
 * warning; the mapper's refusal at commit stays the authority.
 */
object DocumentLimits {

    /** Longest buyer legal name (`razonSocialComprador`). */
    val BUYER_NAME: Int = limit(FieldLimits.BUYER_LEGAL_NAME)

    /** Longest buyer identification (`identificacionComprador`). */
    val BUYER_IDENTIFICATION: Int = limit(FieldLimits.BUYER_IDENTIFICATION)

    /** Longest line code (`codigoPrincipal`). */
    val LINE_CODE: Int = limit(FieldLimits.LINE_CODE)

    /** Longest line description (`descripcion`). */
    val LINE_DESCRIPTION: Int = limit(FieldLimits.LINE_DESCRIPTION)

    /** Longest additional-field name (`campoAdicional/@nombre`). */
    val ADDITIONAL_FIELD_NAME: Int = limit(FieldLimits.ADDITIONAL_FIELD_NAME)

    /** Longest additional-field value (`campoAdicional`). */
    val ADDITIONAL_FIELD_VALUE: Int = limit(FieldLimits.ADDITIONAL_FIELD)

    /** Longest credit-term unit (`unidadTiempo`). */
    val CREDIT_TERM_UNIT: Int = limit(FieldLimits.CREDIT_TERM_UNIT)

    /** Most `campoAdicional` entries one document may carry, fixed entries included. */
    val ADDITIONAL_INFO_MAX_ENTRIES: Int = checkNotNull(InvoiceMapper.ADDITIONAL_FIELD_CAP) {
        "the writer has no occurrence cap for campoAdicional"
    }

    private fun limit(path: String): Int = checkNotNull(FieldLimits.maxLength(path)) {
        "the writer has no maxLength facet for a document limit"
    }
}
