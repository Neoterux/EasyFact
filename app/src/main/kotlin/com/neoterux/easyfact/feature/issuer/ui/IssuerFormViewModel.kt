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
import androidx.lifecycle.viewModelScope
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.data.repository.IssuerRepository
import com.neoterux.easyfact.data.repository.StoredIssuerForm
import com.neoterux.easyfact.feature.issuer.domain.VaultStateSource
import com.neoterux.easyfact.feature.vault.domain.VaultState
import com.neoterux.easyfact.invoicing.mapping.RimpeLegend
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.IssuerField
import com.neoterux.easyfact.invoicing.setup.IssuerForm
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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

/**
 * Everything the issuer form screen shows. [errors] holds one string-resource id per field, shown under that
 * field; it is filled only by [IssuerFormViewModel.save] (D-28). [failure] is a string-resource id for a save
 * that could not reach storage.
 */
data class IssuerFormUiState(
    val fields: IssuerFormFields = IssuerFormFields(),
    val errors: Map<IssuerField, Int> = emptyMap(),
    val prefill: PrefillOffer? = null,
    val legendNeedsReview: Boolean = false,
    val loaded: Boolean = false,
    /** `true` when an issuer had already been saved before this screen opened; no prefill is offered then. */
    val hadStoredProfile: Boolean = false,
    /** `true` once the prefill offer was accepted or dismissed. */
    val prefillHandled: Boolean = false,
    val saving: Boolean = false,
    val saved: Boolean = false,
    val failure: Int? = null,
) {
    override fun toString(): String = "IssuerFormUiState(redacted)"
}

/**
 * State holder of the issuer form (SETUP-01..04).
 *
 * Nothing is judged while the user types: validation runs only in [save] (D-28). The primary constructor takes
 * the certificate state as a flow so a test can drive it; Hilt uses the secondary one.
 */
@HiltViewModel
class IssuerFormViewModel internal constructor(
    private val repository: IssuerRepository,
    private val vaultState: Flow<VaultState>,
    private val logger: Logger,
) : ViewModel() {

    @Inject
    constructor(repository: IssuerRepository, vault: VaultStateSource, logger: Logger) :
        this(repository, vault.state(), logger)

    private val mutableState = MutableStateFlow(IssuerFormUiState())
    val uiState: StateFlow<IssuerFormUiState> = mutableState.asStateFlow()

    /** The latest certificate state; read inside the state updates, which re-run until they win, so the last one is right. */
    @Volatile
    private var latestVault: VaultState = VaultState.Empty

    init {
        viewModelScope.launch {
            val stored = guarded("load") { repository.loadForm() }
            mutableState.update { state ->
                val loaded = if (stored == null) state.copy(loaded = true) else state.withStored(stored)
                loaded.withOffer()
            }
        }
        viewModelScope.launch {
            vaultState.collect { vault ->
                latestVault = vault
                mutableState.update { it.withOffer() }
            }
        }
    }

    fun onFieldChange(field: IssuerField, value: String) = edit(field) { fields ->
        when (field) {
            IssuerField.RUC -> fields.copy(ruc = value)
            IssuerField.LEGAL_NAME -> fields.copy(legalName = value)
            IssuerField.TRADE_NAME -> fields.copy(tradeName = value)
            IssuerField.HEAD_OFFICE_ADDRESS -> fields.copy(headOfficeAddress = value)
            IssuerField.ESTABLISHMENT -> fields.copy(establishment = value)
            IssuerField.EMISSION_POINT -> fields.copy(emissionPoint = value)
            IssuerField.SPECIAL_TAXPAYER_NUMBER -> fields.copy(specialTaxpayerNumber = value)
            IssuerField.WITHHOLDING_AGENT_NUMBER -> fields.copy(withholdingAgentNumber = value)
            IssuerField.PROVIDER_RUC -> fields.copy(providerRuc = value)
        }
    }

    fun onAccountingChange(value: Boolean) = mutableState.update {
        it.copy(fields = it.fields.copy(accountingRequired = value))
    }

    fun onRimpeChange(value: RimpeLegend) = mutableState.update {
        it.copy(fields = it.fields.copy(rimpeLegend = value), legendNeedsReview = false)
    }

    /** Turning the toggle off keeps what was typed but [save] sends it off, so nothing is stored (SETUP-04). */
    fun onProviderToggle(value: Boolean) = mutableState.update {
        it.copy(
            fields = it.fields.copy(providerRucEnabled = value),
            errors = if (value) it.errors else it.errors - IssuerField.PROVIDER_RUC,
        )
    }

    /** Fills the RUC (only when the certificate holds exactly one) and the legal name; nothing else is touched. */
    fun acceptPrefill() = mutableState.update { state ->
        val offer = state.prefill ?: return@update state
        val fields = state.fields.copy(
            legalName = offer.holderName,
            ruc = offer.ruc ?: state.fields.ruc,
        )
        state.copy(fields = fields, prefill = null, prefillHandled = true)
    }

    fun dismissPrefill() = mutableState.update { it.copy(prefill = null, prefillHandled = true) }

    /** Validates and stores the form. Errors appear only now, each under its own field. */
    fun save() {
        if (mutableState.value.saving) return
        mutableState.update { it.copy(saving = true, saved = false, errors = emptyMap(), failure = null) }
        viewModelScope.launch {
            val form = mutableState.value.fields.toForm()
            val result = guarded("save") { repository.save(form) }
            mutableState.update { state ->
                when (result) {
                    null -> state.copy(saving = false, failure = R.string.issuer_save_failed)
                    is Outcome.Ok -> state.copy(saving = false, saved = true)
                    is Outcome.Err -> state.copy(
                        saving = false,
                        errors = result.error.associate { it.field to issuerErrorText(it) },
                    )
                }
            }
        }
    }

    private fun edit(field: IssuerField, change: (IssuerFormFields) -> IssuerFormFields) = mutableState.update {
        it.copy(fields = change(it.fields), errors = it.errors - field)
    }

    /** Runs [block]; a storage failure is logged by kind and answered with `null`, never thrown at the screen. */
    private suspend fun <T> guarded(what: String, block: suspend () -> T): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
        logger.error(TAG, "issuer $what failed", failure)
        null
    }

    /** The offer for the current certificate: only before any issuer is saved and until it is answered (D-04). */
    private fun IssuerFormUiState.withOffer(): IssuerFormUiState {
        val vault = latestVault
        val offer = if (loaded && !hadStoredProfile && !prefillHandled && vault is VaultState.Ready) {
            PrefillOffer(holderName = vault.summary.holderName, ruc = vault.summary.rucCandidates.singleOrNull())
        } else {
            null
        }
        return copy(prefill = offer)
    }

    private fun IssuerFormUiState.withStored(stored: StoredIssuerForm): IssuerFormUiState {
        val form = stored.form
        return copy(
            fields = IssuerFormFields(
                ruc = form.ruc,
                legalName = form.legalName,
                tradeName = form.tradeName.orEmpty(),
                headOfficeAddress = form.headOfficeAddress,
                establishment = form.establishment,
                emissionPoint = form.emissionPoint,
                accountingRequired = form.accountingRequired,
                specialTaxpayerNumber = form.specialTaxpayerNumber.orEmpty(),
                rimpeLegend = form.rimpeLegend,
                withholdingAgentNumber = form.withholdingAgentNumber.orEmpty(),
                providerRucEnabled = form.providerRucEnabled,
                providerRuc = form.providerRuc.orEmpty(),
            ),
            legendNeedsReview = stored.legendNeedsReview,
            loaded = true,
            hadStoredProfile = true,
        )
    }

    private fun IssuerFormFields.toForm() = IssuerForm(
        ruc = ruc,
        legalName = legalName,
        tradeName = tradeName,
        headOfficeAddress = headOfficeAddress,
        establishment = establishment,
        emissionPoint = emissionPoint,
        accountingRequired = accountingRequired,
        specialTaxpayerNumber = specialTaxpayerNumber,
        rimpeLegend = rimpeLegend,
        withholdingAgentNumber = withholdingAgentNumber,
        providerRucEnabled = providerRucEnabled,
        providerRuc = providerRuc,
    )

    private companion object {
        const val TAG = "IssuerForm"
    }
}
