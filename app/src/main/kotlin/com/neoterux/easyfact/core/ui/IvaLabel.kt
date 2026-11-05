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

package com.neoterux.easyfact.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.neoterux.easyfact.R
import com.neoterux.easyfact.invoicing.totals.IvaRateKind
import com.neoterux.easyfact.invoicing.totals.IvaRateTable

/** What an IVA code means to the user, before it is turned into words. */
sealed interface IvaLabelKind {
    /** A fixed rate; [percent] is the plain number, `15` for 15%. */
    data class Rated(val percent: String) : IvaLabelKind

    /** No objeto de IVA. */
    data object NotSubject : IvaLabelKind

    /** Exento de IVA. */
    data object Exempt : IvaLabelKind

    /** No code, an unknown code, or a code with no fixed rate. */
    data object Unavailable : IvaLabelKind
}

/**
 * The one mapping from an IVA code to its meaning (05-UI-SPEC S8.3, D-23), read from the core [IvaRateTable] so the
 * UI keeps no second catalogue. A missing or unknown code, and the differentiated code with no fixed rate, are
 * [IvaLabelKind.Unavailable].
 */
fun ivaLabelKind(code: String?): IvaLabelKind {
    val rate = code?.let { IvaRateTable.lookup(it) } ?: return IvaLabelKind.Unavailable
    return when (rate.kind) {
        IvaRateKind.RATED -> rate.percent
            ?.let { IvaLabelKind.Rated(it.stripTrailingZeros().toPlainString()) }
            ?: IvaLabelKind.Unavailable
        IvaRateKind.NOT_SUBJECT -> IvaLabelKind.NotSubject
        IvaRateKind.EXEMPT -> IvaLabelKind.Exempt
        IvaRateKind.DIFFERENTIATED -> IvaLabelKind.Unavailable
    }
}

/** The IVA words for [code]: `15%`, `No objeto de IVA`, `Exento de IVA` or `IVA no disponible`. */
@Composable
fun ivaLabel(code: String?): String = when (val kind = ivaLabelKind(code)) {
    is IvaLabelKind.Rated -> stringResource(R.string.shared_iva_rated, kind.percent)
    IvaLabelKind.NotSubject -> stringResource(R.string.shared_iva_not_subject)
    IvaLabelKind.Exempt -> stringResource(R.string.shared_iva_exempt)
    IvaLabelKind.Unavailable -> stringResource(R.string.shared_iva_unavailable)
}
