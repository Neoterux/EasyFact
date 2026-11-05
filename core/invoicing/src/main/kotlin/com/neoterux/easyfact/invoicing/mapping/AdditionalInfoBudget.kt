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

import com.neoterux.easyfact.invoicing.limits.DocumentLimits
import java.text.Normalizer
import java.util.Locale

/**
 * How many `infoAdicional` slots a template may still use (D-25, owner decision LD-5).
 *
 * The document carries at most [DocumentLimits.ADDITIONAL_INFO_MAX_ENTRIES] entries. The mapper always
 * writes the email and the issuer RUC, and writes the buyer's address and phone when the customer has
 * them; the rest belong to the template's own fields.
 */
object AdditionalInfoBudget {

    /** The entries the mapper writes itself: email and issuer RUC always, address and phone when present. */
    fun fixedEntries(hasAddress: Boolean, hasPhone: Boolean): Int =
        2 + (if (hasAddress) 1 else 0) + (if (hasPhone) 1 else 0)

    /**
     * The slots left for [templateFieldCount] template fields. Negative when they overflow: a negative
     * value is the amount to remove (research Pitfall 5), so callers must not clamp it away silently.
     */
    fun remaining(hasAddress: Boolean, hasPhone: Boolean, templateFieldCount: Int): Int =
        DocumentLimits.ADDITIONAL_INFO_MAX_ENTRIES - fixedEntries(hasAddress, hasPhone) - templateFieldCount

    /**
     * Whether [name] collides with a fixed entry's name once trimmed and compared without case or accents,
     * so a user field `direccion` or ` EMAIL ` cannot shadow a reserved entry (research A7).
     */
    fun isReservedName(name: String): Boolean = fold(name) in reservedFolded

    private val reservedFolded: Set<String> by lazy { AdditionalInfoNames.RESERVED.map(::fold).toSet() }

    private fun fold(name: String): String {
        val decomposed = Normalizer.normalize(name.trim(), Normalizer.Form.NFD)
        val out = StringBuilder(decomposed.length)
        for (ch in decomposed) {
            if (Character.getType(ch) != Character.NON_SPACING_MARK.toInt()) out.append(ch)
        }
        return out.toString().lowercase(Locale.ROOT)
    }
}
