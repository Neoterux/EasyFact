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

import com.neoterux.easyfact.invoicing.mapping.CreditTerm
import com.neoterux.easyfact.invoicing.mapping.PaymentMethod
import com.neoterux.easyfact.invoicing.totals.IvaRateKind
import com.neoterux.easyfact.invoicing.totals.IvaRateTable
import java.math.BigDecimal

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

/**
 * The payment methods a template may use, in [PaymentMethod] order (01, 15, 16, 17, 18, 19, 20, 21). The
 * labels are a UI mapping keyed by code (UI-SPEC S8.4).
 */
object PaymentChoices {

    /** Every payment method, in the order the core enum lists them. */
    val ordered: List<PaymentMethod> = PaymentMethod.entries

    /**
     * The method a new template starts with, so the payment method is never empty (D-24). It is a suggestion
     * the user can change, not a rule.
     */
    val SUGGESTED: PaymentMethod = PaymentMethod.OTHER_WITH_FINANCIAL_SYSTEM
}

/**
 * The unit of a credit term. Only days exist (D-29): the Ficha's examples show only `dias`, and no other unit
 * is written until the specification names one (research Pitfall 7). [documentValue] is the text of
 * `unidadTiempo`, which is document content and so keeps its Spanish spelling.
 */
enum class CreditUnit(val documentValue: String) {
    DAYS("dias"),
}

/** This term as the engine's `plazo` and `unidadTiempo` pair, in days. */
fun CreditTermSetting.toCore(): CreditTerm = CreditTerm(BigDecimal(days), CreditUnit.DAYS.documentValue)
