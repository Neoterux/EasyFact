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

package com.neoterux.easyfact.feature.templates.domain

import com.neoterux.easyfact.invoicing.totals.IvaRateKind
import com.neoterux.easyfact.invoicing.totals.IvaRateTable

/**
 * The IVA `codigoPorcentaje` values a template line may use: the entries of [IvaRateTable] that
 * `InvoiceCalculator` can compute, in table order. Code 8 (IVA diferenciado) has no fixed rate and the
 * calculator refuses it, so it is not offered. The historical 12% and 14% codes stay listed (OD-3); register
 * item 16 stays outside the app.
 *
 * The labels are a UI mapping keyed by code and never a second catalogue (UI-SPEC S8.3), and templates store
 * only the code: the rate and every amount come from the core table and calculator (Phase 3 D-29).
 *
 * This object deliberately has no default and no suggested member: the app never chooses a tax for the user
 * (D-23).
 */
object IvaChoices {

    /** The offered codes in [IvaRateTable.entries] order. */
    val offered: List<String> = IvaRateTable.entries
        .filter { it.kind != IvaRateKind.DIFFERENTIATED }
        .map { it.code }

    /** Whether [code] is one of [offered]. */
    fun isOffered(code: String): Boolean = code in offered
}
