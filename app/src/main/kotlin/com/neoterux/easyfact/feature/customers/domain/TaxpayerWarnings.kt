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

package com.neoterux.easyfact.feature.customers.domain

/**
 * One reason to double-check a customer before billing it (D-17, CUST-07). A warning is information for the
 * person at the screen: it never blocks saving a customer or issuing to it.
 */
sealed interface TaxpayerWarning {

    /** The SRI taxpayer status is not the active one; [value] is the status as the SRI wrote it, cleaned by [TaxpayerWarnings.cleanLookupText]. */
    data class Status(val value: String) : TaxpayerWarning

    /** The SRI marks the taxpayer as a ghost taxpayer. */
    data object Ghost : TaxpayerWarning

    /** The SRI marks the taxpayer as having nonexistent transactions. */
    data object NonexistentTransactions : TaxpayerWarning
}

/**
 * Turns the strings stored from the SRI lookup into warnings.
 *
 * The status and both flags are text, compared as text. The status is never mapped onto a closed set of known
 * statuses and a flag is never read as a two-valued switch: the SRI documents neither the status vocabulary
 * nor the flag wire format (research assumption A3), so anything unexpected must surface rather than be
 * guessed away. The status is shown as written apart from cleaning: control and format characters are removed and the length is capped, so whatever readable text the SRI sends reaches the person.
 */
object TaxpayerWarnings {

    /** The one status that is not a warning. */
    const val ACTIVE_STATUS = "ACTIVO"

    /** The longest lookup text that is shown or stored, in UTF-16 code units. */
    const val MAX_LOOKUP_TEXT = 200

    private const val CLEAR_FLAG = "NO"
    private const val SET_FLAG = "SI"

    /**
     * What a taxpayer flag becomes when the SRI sent anything other than a clean `SI` or `NO`. It is plain
     * ASCII (no control or format characters), short, never blank and never `NO`, so it is safe to store and
     * show and always reads as a warning. It is a marker, not a translation of what the SRI wrote.
     */
    const val ANOMALOUS_FLAG = "UNEXPECTED"

    /**
     * The one cleaning rule for a taxpayer flag, shared by the parser, the store and the form so a fresh lookup
     * and a stored row give the same warnings. Absent, empty or only ASCII whitespace (space, tab, CR, LF) is
     * `null`; a value that, with ASCII whitespace trimmed, is exactly `SI` or `NO` ignoring case is returned
     * trimmed; anything else, including a value hiding a control or format character or made only of invisible or
     * non-ASCII space characters (NBSP, line separator, ideographic space), becomes [ANOMALOUS_FLAG] so it is
     * never guessed into a clear reading. Status text uses [cleanLookupText] instead.
     */
    fun normaliseFlag(raw: String?): String? {
        val trimmed = raw?.trim { it == ' ' || it == '\t' || it == '\r' || it == '\n' } ?: return null
        if (trimmed.isEmpty()) return null
        return if (trimmed.equals(CLEAR_FLAG, ignoreCase = true) || trimmed.equals(SET_FLAG, ignoreCase = true)) {
            trimmed
        } else {
            ANOMALOUS_FLAG
        }
    }

    /**
     * Makes a string from the untrusted SRI lookup safe to show and to store: tab, CR, LF and the line and paragraph separators (U+2028, U+2029) become spaces, every
     * other control character and every format character (bidirectional overrides, zero-width space, byte-order
     * mark) is dropped, leading whitespace is skipped so it never eats into the cap, the text is cut at
     * [MAX_LOOKUP_TEXT] without splitting a surrogate pair, then trailing whitespace is trimmed.
     * Returns `null` when nothing is left. The form and the store both use it, so they agree.
     */
    fun cleanLookupText(raw: String?): String? {
        if (raw == null) return null
        val out = StringBuilder(minOf(raw.length, MAX_LOOKUP_TEXT + 2))
        var i = 0
        while (i < raw.length && out.length <= MAX_LOOKUP_TEXT) {
            val cp = raw.codePointAt(i)
            i += Character.charCount(cp)
            when {
                cp == '\t'.code || cp == '\r'.code || cp == '\n'.code || cp == 0x2028 || cp == 0x2029 ->
                    if (out.isNotEmpty()) out.append(' ')
                Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT.toInt() -> Unit
                out.isEmpty() && (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) -> Unit
                else -> out.appendCodePoint(cp)
            }
        }
        var end = minOf(out.length, MAX_LOOKUP_TEXT)
        if (end > 0 && Character.isHighSurrogate(out[end - 1]) && end < out.length) end--
        return out.substring(0, end).trim().takeIf { it.isNotEmpty() }
    }

    /**
     * The warnings for one stored lookup, in the fixed order status, ghost, nonexistent transactions.
     *
     * A status is a warning when, trimmed, it is not [ACTIVE_STATUS] ignoring case;
     * the status is first passed through [cleanLookupText]; an absent or blank status
     * says nothing and warns of nothing. A flag is clear only when [normaliseFlag] gives `null` or `NO` ignoring case; any
     * other value, including an anomalous one, warns.
     */
    fun warningsFor(status: String?, ghostFlag: String?, nonexistentFlag: String?): List<TaxpayerWarning> {
        val warnings = mutableListOf<TaxpayerWarning>()
        val trimmedStatus = cleanLookupText(status).orEmpty()
        if (trimmedStatus.isNotEmpty() && !trimmedStatus.equals(ACTIVE_STATUS, ignoreCase = true)) {
            warnings += TaxpayerWarning.Status(trimmedStatus)
        }
        if (!isClear(ghostFlag)) warnings += TaxpayerWarning.Ghost
        if (!isClear(nonexistentFlag)) warnings += TaxpayerWarning.NonexistentTransactions
        return warnings
    }

    private fun isClear(flag: String?) = normaliseFlag(flag).let { it == null || it.equals(CLEAR_FLAG, ignoreCase = true) }
}
