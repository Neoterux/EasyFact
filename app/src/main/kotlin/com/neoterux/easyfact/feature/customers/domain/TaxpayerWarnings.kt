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

/** One reason to double-check a customer before billing it. Skeleton: the rule arrives with the implementation. */
sealed interface TaxpayerWarning {

    /** The SRI taxpayer status is not the active one; [value] is the status exactly as the SRI wrote it. */
    data class Status(val value: String) : TaxpayerWarning

    /** The SRI marks the taxpayer as a ghost taxpayer. */
    data object Ghost : TaxpayerWarning

    /** The SRI marks the taxpayer as having nonexistent transactions. */
    data object NonexistentTransactions : TaxpayerWarning
}

/** Turns the stored lookup strings into warnings. Skeleton. */
object TaxpayerWarnings {

    /** The one status that is not a warning. */
    const val ACTIVE_STATUS = "ACTIVO"

    fun warningsFor(status: String?, ghostFlag: String?, nonexistentFlag: String?): List<TaxpayerWarning> =
        emptyList()
}
