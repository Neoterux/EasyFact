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

package com.neoterux.easyfact.feature.customers.ui

import com.neoterux.easyfact.feature.customers.domain.CustomerField
import com.neoterux.easyfact.feature.customers.domain.CustomerFieldError
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.domain.CustomerSaveError
import com.neoterux.easyfact.feature.customers.domain.CustomerValidator
import com.neoterux.easyfact.feature.customers.domain.LookupState
import com.neoterux.easyfact.feature.customers.domain.NameSource
import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarning
import java.time.Instant

/**
 * Which customer the form edits: [customerId] is `null` for a new customer. Plain ids only, so the destination
 * that carries it survives the process being recreated (plan 05-18 wires the navigation key).
 */
data class CustomerFormTarget(val customerId: Long?)

/**
 * Everything the customer form (UI-SPEC S6) shows. Text fields hold what was typed, as typed; nothing is judged
 * until [CustomerFormViewModel.save] (D-28 of Phase 4, UI-SPEC Global rules).
 *
 * - [errors] holds the first fault of each field, shown under that field; [extraEmailErrors] holds the fault of
 *   each extra-email row by its position, because several rows can fail at once and one map key per field cannot
 *   carry them. [duplicate] is the refusal for an identification another customer already has.
 * - [lookup] is the lookup block; [warnings] and [warningsCheckedAt] are the stored or fresh taxpayer conditions
 *   with the day they were checked. They are separate from [lookup] so a running or failed refresh never hides a
 *   condition the SRI reported earlier (CUST-07), and they are cleared only when the identification itself changes.
 * - [templateOverflow] names the templates a typed address or phone would push past the document's entry cap
 *   (D-25); it informs and never blocks.
 * - [nameClearedByIdentityChange] is set when an identification edit cleared a name the lookup had prefilled and
 *   the user never touched; the form tells the user why the name went. Typing a name, a later prefill or a saved
 *   customer clears it again.
 * - [builtIn] is consumidor final: type, number and name are read-only.
 * - [failedSaves] counts the saves refused because a field is invalid (a field fault or a duplicate). It only ever
 *   grows, so the screen sees a change on every refusal, even when the same field fails twice, and moves focus to
 *   the first invalid field each time.
 * - [saveFailed] is a storage failure on save; [loadFailed] is a customer that could not be read.
 *
 * [toString] is fixed text: every field is customer data.
 */
data class CustomerFormUiState(
    val idType: CustomerIdType = CustomerIdType.RUC,
    val identification: String = "",
    val legalName: String = "",
    val billingEmail: String = "",
    val extraEmails: List<String> = emptyList(),
    val address: String = "",
    val phone: String = "",
    val notes: String = "",
    val builtIn: Boolean = false,
    val nameSource: NameSource = NameSource.Empty,
    val nameClearedByIdentityChange: Boolean = false,
    val errors: Map<CustomerField, CustomerFieldError> = emptyMap(),
    val extraEmailErrors: Map<Int, CustomerFieldError.Email> = emptyMap(),
    val duplicate: CustomerSaveError.DuplicateIdentification? = null,
    val lookup: LookupState = LookupState.Waiting,
    val warnings: List<TaxpayerWarning> = emptyList(),
    val warningsCheckedAt: Instant? = null,
    val templateOverflow: List<String> = emptyList(),
    val saving: Boolean = false,
    val saveFailed: Boolean = false,
    val failedSaves: Int = 0,
    val dirty: Boolean = false,
    val loading: Boolean = false,
    val loadFailed: Boolean = false,
) {
    /** The "Agregar otro correo" button is offered until the customer holds the most extra emails allowed. */
    val canAddExtraEmail: Boolean get() = extraEmails.size < CustomerValidator.MAX_EXTRA_EMAILS

    override fun toString(): String = "CustomerFormUiState(redacted)"
}

/** A one-shot thing the form tells its screen. */
sealed interface CustomerFormEvent {

    /** The customer was stored (and its lookup recorded); the screen returns to the previous one, no snackbar. */
    data object Saved : CustomerFormEvent
}
