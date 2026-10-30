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

package com.neoterux.easyfact.feature.issuer.ui

import androidx.lifecycle.ViewModel
import com.neoterux.easyfact.data.repository.IssuerRepository
import com.neoterux.easyfact.feature.issuer.domain.VaultStateSource
import com.neoterux.easyfact.feature.vault.domain.VaultState
import com.neoterux.easyfact.invoicing.mapping.RimpeLegend
import com.neoterux.easyfact.invoicing.setup.IssuerField
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The issuer form fields as typed. Holds identity data, so [toString] is fixed text. */
data class IssuerFormFields(
    val ruc: String = "",
    val legalName: String = "",
    val tradeName: String = "",
    val headOfficeAddress: String = "",
    val establishment: String = "",
    val emissionPoint: String = "",
    val accountingRequired: Boolean = false,
    val specialTaxpayerNumber: String = "",
    val rimpeLegend: RimpeLegend = RimpeLegend.NONE,
    val withholdingAgentNumber: String = "",
    val providerRucEnabled: Boolean = false,
    val providerRuc: String = "",
) {
    override fun toString(): String = "IssuerFormFields(redacted)"
}

/** A starting value read from the stored certificate, offered to the user and never applied silently (D-04). */
class PrefillOffer(val holderName: String, val ruc: String?) {
    override fun toString(): String = "PrefillOffer(redacted)"
}

data class IssuerFormUiState(
    val fields: IssuerFormFields = IssuerFormFields(),
    /** One string-resource id per field with an error; shown under that field. */
    val errors: Map<IssuerField, Int> = emptyMap(),
    val prefill: PrefillOffer? = null,
    val legendNeedsReview: Boolean = false,
    val loaded: Boolean = false,
    val saving: Boolean = false,
    val saved: Boolean = false,
) {
    override fun toString(): String = "IssuerFormUiState(redacted)"
}

/** Placeholder: compiles, does nothing. Replaced by the real ViewModel in the GREEN commit. */
@HiltViewModel
class IssuerFormViewModel internal constructor(
    repository: IssuerRepository,
    vaultState: Flow<VaultState>,
) : ViewModel() {

    @Inject
    constructor(repository: IssuerRepository, vault: VaultStateSource) : this(repository, vault.state())

    val uiState: StateFlow<IssuerFormUiState> = MutableStateFlow(IssuerFormUiState(loaded = true))

    fun onFieldChange(field: IssuerField, value: String) = Unit

    fun onAccountingChange(value: Boolean) = Unit

    fun onRimpeChange(value: RimpeLegend) = Unit

    fun onProviderToggle(value: Boolean) = Unit

    fun acceptPrefill() = Unit

    fun dismissPrefill() = Unit

    fun save() = Unit
}
