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

package com.neoterux.easyfact.invoicing.identification

import com.neoterux.easyfact.invoicing.limits.DocumentLimits

/**
 * The outcome of [EmailShape.check]. No case carries the address that was checked: a verdict can reach a
 * log, and an address is customer data (NFR-04).
 */
sealed interface EmailVerdict {

    /** The address has a plausible shape. */
    data object Valid : EmailVerdict

    /** Nothing but whitespace was entered. */
    data object Blank : EmailVerdict

    /** The trimmed address is [actualLength] UTF-16 units, above the document's [maxLength]. */
    data class TooLong(val maxLength: Int, val actualLength: Int) : EmailVerdict

    /** The address is not a local part, one at sign, and a dotted domain. */
    data object Malformed : EmailVerdict
}

/**
 * A deliberately lenient email shape check (CUST-06, D-19; research Pitfall 8). A false rejection would
 * block a customer from being billed, and delivery is by the user's own mail client, so only the shape
 * that no mail system accepts is refused: exactly one `@`, a non-empty local part, a domain of at least
 * two non-empty dot-separated labels, and no whitespace or control character.
 *
 * A single linear scan with no regex and no platform pattern class (the latter is Android-only, so it
 * could not be tested on the JVM). The length is checked before anything else is parsed.
 */
object EmailShape {

    /** Checks [raw] after trimming it. Never throws and never echoes [raw]. */
    fun check(raw: String): EmailVerdict {
        val address = raw.trim()
        if (address.isEmpty()) return EmailVerdict.Blank
        val max = DocumentLimits.ADDITIONAL_FIELD_VALUE
        if (address.length > max) return EmailVerdict.TooLong(max, address.length)

        var at = -1
        for (i in address.indices) {
            val ch = address[i]
            if (ch.isWhitespace() || Character.isISOControl(ch)) return EmailVerdict.Malformed
            if (ch == '@') {
                if (at >= 0) return EmailVerdict.Malformed
                at = i
            }
        }
        if (at <= 0) return EmailVerdict.Malformed

        val labels = address.substring(at + 1).split('.')
        if (labels.size < 2 || labels.any { it.isEmpty() }) return EmailVerdict.Malformed
        return EmailVerdict.Valid
    }
}
