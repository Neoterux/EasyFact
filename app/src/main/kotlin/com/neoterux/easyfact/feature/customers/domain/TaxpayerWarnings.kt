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

    /** The SRI taxpayer status is not the active one; [value] is the status exactly as the SRI wrote it, trimmed. */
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
 * guessed away. The status is shown verbatim, so whatever the SRI says reaches the person unchanged.
 */
object TaxpayerWarnings {

    /** The one status that is not a warning. */
    const val ACTIVE_STATUS = "ACTIVO"

    private const val CLEAR_FLAG = "NO"

    /**
     * The warnings for one stored lookup, in the fixed order status, ghost, nonexistent transactions.
     *
     * A status is a warning when, trimmed, it is not [ACTIVE_STATUS] ignoring case; an absent or blank status
     * says nothing and warns of nothing. A flag is clear only when absent, blank or `NO` ignoring case; any
     * other value warns, which tolerates a wire format that is not exactly `SI` and `NO`.
     */
    fun warningsFor(status: String?, ghostFlag: String?, nonexistentFlag: String?): List<TaxpayerWarning> {
        val warnings = mutableListOf<TaxpayerWarning>()
        val trimmedStatus = status?.trim().orEmpty()
        if (trimmedStatus.isNotEmpty() && !trimmedStatus.equals(ACTIVE_STATUS, ignoreCase = true)) {
            warnings += TaxpayerWarning.Status(trimmedStatus)
        }
        if (!isClear(ghostFlag)) warnings += TaxpayerWarning.Ghost
        if (!isClear(nonexistentFlag)) warnings += TaxpayerWarning.NonexistentTransactions
        return warnings
    }

    private fun isClear(flag: String?) = flag.isNullOrBlank() || flag.trim().equals(CLEAR_FLAG, ignoreCase = true)
}
