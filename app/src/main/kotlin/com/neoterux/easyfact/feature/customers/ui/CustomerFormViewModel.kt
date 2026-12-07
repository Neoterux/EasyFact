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

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.data.remote.LookupFailure
import com.neoterux.easyfact.data.remote.LookupResult
import com.neoterux.easyfact.data.remote.RucLookup
import com.neoterux.easyfact.data.remote.RucRecord
import com.neoterux.easyfact.data.repository.CustomerRepository
import com.neoterux.easyfact.data.repository.TemplateFieldCount
import com.neoterux.easyfact.feature.customers.domain.Customer
import com.neoterux.easyfact.feature.customers.domain.CustomerField
import com.neoterux.easyfact.feature.customers.domain.CustomerFieldError
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.domain.CustomerInput
import com.neoterux.easyfact.feature.customers.domain.CustomerSaveError
import com.neoterux.easyfact.feature.customers.domain.LookupState
import com.neoterux.easyfact.feature.customers.domain.LookupStateMachine
import com.neoterux.easyfact.feature.customers.domain.NameSource
import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarnings
import com.neoterux.easyfact.invoicing.mapping.AdditionalInfoBudget
import com.neoterux.easyfact.invoicing.result.Outcome
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * State holder of the customer form (UI-SPEC S6, CUST-01..07, D-15..D-20, D-31).
 *
 * Validation runs only in [save]; every failure comes back typed and sits under its own field. The RUC lookup is a
 * convenience that never blocks: it starts by itself only when [LookupStateMachine.shouldLookup] says the number is
 * a check-digit-valid RUC, it runs in one job that every edit of the number or type cancels, and its result is
 * applied only if it still describes the field (research Pitfall 9). A prefilled name never overwrites typing
 * (D-16), a status or fraud flag is shown and never prevents saving (D-17, D-18).
 *
 * A found record is stored with its date through [CustomerRepository.recordLookup]: at once when it describes the
 * stored identification of the customer being edited (the refresh on open, D-18), and otherwise right after the
 * save that stores the identification it belongs to. The repository drops a lookup whose identification changed,
 * so a record is never written ahead of the save that changes the number.
 *
 * The primary constructor takes plain functions so a test can drive it; Hilt uses the assisted one. A storage
 * exception is caught at this boundary and shown as a plain message, because the repository types only the
 * refusals it can name.
 */
@HiltViewModel(assistedFactory = CustomerFormViewModel.Factory::class)
class CustomerFormViewModel internal constructor(
    private val target: CustomerFormTarget,
    private val observeCustomer: (Long) -> Flow<Customer?>,
    private val saveCustomer: suspend (CustomerInput) -> Outcome<Long, CustomerSaveError>,
    private val recordLookup: suspend (Long, RucRecord, Instant) -> Outcome<Unit, CustomerSaveError>,
    private val templateFieldCounts: suspend (Long) -> List<TemplateFieldCount>,
    private val rucLookup: RucLookup,
    private val clock: Clock,
    private val logger: Logger,
) : ViewModel() {

    @AssistedInject
    constructor(
        @Assisted target: CustomerFormTarget,
        customers: CustomerRepository,
        rucLookup: RucLookup,
        clock: Clock,
        logger: Logger,
    ) : this(
        target = target,
        observeCustomer = customers::observe,
        saveCustomer = customers::save,
        recordLookup = customers::recordLookup,
        templateFieldCounts = customers::templateFieldCounts,
        rucLookup = rucLookup,
        clock = clock,
        logger = logger,
    )

    /** Creates the state holder for the customer a navigation entry carries. */
    @AssistedFactory
    interface Factory {
        fun create(target: CustomerFormTarget): CustomerFormViewModel
    }

    /** A found record that has not been stored yet, with the instant it was received. */
    private class PendingLookup(val ruc: String, val record: RucRecord, val at: Instant)

    private val mutableState = MutableStateFlow(CustomerFormUiState(loading = target.customerId != null))
    val uiState: StateFlow<CustomerFormUiState> = mutableState.asStateFlow()

    private val eventChannel = Channel<CustomerFormEvent>(Channel.BUFFERED)

    /** One-shot events; each is delivered once. */
    val events: Flow<CustomerFormEvent> = eventChannel.receiveAsFlow()

    /** The one in-flight lookup, cancelled on every edit of the number or type. */
    private var lookupJob: Job? = null

    /** A record that arrived while a save was in flight; its name prefill waits for a save that fails. */
    private var deferredPrefill: RucRecord? = null

    /** The found record waiting for the save that stores its identification. */
    private var pending: PendingLookup? = null

    /** The RUC the edited customer is stored with, or `null` for a new customer or a non-RUC one. */
    private var storedIdentification: String? = null

    private var templateCounts: List<TemplateFieldCount> = emptyList()

    init {
        target.customerId?.let { id -> viewModelScope.launch { load(id) } }
    }

    fun onTypeChange(type: CustomerIdType) {
        val state = mutableState.value
        if (!identityEditable(state) || type == state.idType || type !in CustomerIdType.formChoices) return
        mutableState.update {
            it.copy(idType = type, errors = it.errors - CustomerField.IDENTIFICATION, dirty = true)
        }
        onIdentityEdited()
    }

    fun onNumberChange(text: String) {
        if (!identityEditable(mutableState.value)) return
        mutableState.update {
            it.copy(identification = text, errors = it.errors - CustomerField.IDENTIFICATION, dirty = true)
        }
        onIdentityEdited()
    }

    fun onNameChange(text: String) {
        if (!identityEditable(mutableState.value)) return
        mutableState.update {
            it.copy(
                legalName = text,
                nameSource = LookupStateMachine.onNameTyped(text),
                nameClearedByIdentityChange = false,
                errors = it.errors - CustomerField.LEGAL_NAME,
                dirty = true,
            )
        }
    }

    fun onEmailChange(text: String) = editable {
        it.copy(billingEmail = text, errors = it.errors - CustomerField.BILLING_EMAIL, dirty = true)
    }

    fun onAddExtraEmail() = editable {
        if (it.canAddExtraEmail) it.copy(extraEmails = it.extraEmails + "", dirty = true) else it
    }

    fun onExtraEmailChange(index: Int, text: String) = editable {
        if (index !in it.extraEmails.indices) {
            it
        } else {
            it.copy(
                extraEmails = it.extraEmails.toMutableList().also { rows -> rows[index] = text },
                extraEmailErrors = it.extraEmailErrors - index,
                dirty = true,
            )
        }
    }

    fun onRemoveExtraEmail(index: Int) = editable {
        if (index !in it.extraEmails.indices) {
            it
        } else {
            // Rows shift up, so the per-row faults would point at the wrong rows; they come back on the next save.
            it.copy(
                extraEmails = it.extraEmails.toMutableList().also { rows -> rows.removeAt(index) },
                extraEmailErrors = emptyMap(),
                errors = it.errors - CustomerField.EXTRA_EMAIL,
                dirty = true,
            )
        }
    }

    fun onAddressChange(text: String) = editable {
        it.copy(address = text, errors = it.errors - CustomerField.ADDRESS, dirty = true).withOverflow()
    }

    fun onPhoneChange(text: String) = editable {
        it.copy(phone = text, errors = it.errors - CustomerField.PHONE, dirty = true).withOverflow()
    }

    fun onNotesChange(text: String) = editable {
        it.copy(notes = text, errors = it.errors - CustomerField.NOTES, dirty = true)
    }

    /** "Consultar el RUC de nuevo": asks again for the number in the field; conditions already shown stay until it answers. */
    fun onRetryLookup() {
        val state = mutableState.value
        if (state.loading || state.loadFailed || state.saving) return
        if (LookupStateMachine.shouldLookup(state.idType, state.identification)) {
            startLookup(state.identification.trim())
        }
    }

    /** Validates and stores the customer, then records the pending lookup result; nothing is stored on a refusal. */
    fun save() {
        val state = mutableState.value
        if (state.saving || state.loading || state.loadFailed) return
        mutableState.update {
            it.copy(saving = true, saveFailed = false, errors = emptyMap(), extraEmailErrors = emptyMap(), duplicate = null)
        }
        val input = state.toInput(target.customerId)
        viewModelScope.launch {
            val outcome = try {
                saveCustomer(input)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
                logger.error(TAG, "customer save failed", failure)
                mutableState.update { it.copy(saving = false, saveFailed = true) }
                applyDeferredPrefill()
                return@launch
            }
            when (outcome) {
                is Outcome.Ok -> {
                    val toRecord = pending?.takeIf { input.idType == CustomerIdType.RUC && it.ruc == input.identification.trim() }
                    if (toRecord != null) recordGuarded(outcome.value, toRecord.record, toRecord.at)
                    pending = null
                    deferredPrefill = null
                    mutableState.update { it.copy(saving = false, dirty = false, nameClearedByIdentityChange = false) }
                    eventChannel.send(CustomerFormEvent.Saved)
                }
                is Outcome.Err -> {
                    when (outcome.error) {
                        CustomerSaveError.BuiltInIdentityLocked -> logger.error(TAG, "built-in identity edit refused", null)
                        CustomerSaveError.NotFound -> logger.error(TAG, "customer to save not found", null)
                        is CustomerSaveError.Fields, is CustomerSaveError.DuplicateIdentification -> Unit
                    }
                    mutableState.update { it.withSaveError(outcome.error) }
                    applyDeferredPrefill()
                }
            }
        }
    }

    /**
     * Type, number and name are editable only on a loaded, non-built-in customer (D-20), and no field is editable
     * while a save is in flight: the stored row is a snapshot, so a keystroke after it would be lost on close.
     */
    private fun identityEditable(state: CustomerFormUiState) =
        !state.builtIn && !state.loading && !state.loadFailed && !state.saving

    private inline fun editable(change: (CustomerFormUiState) -> CustomerFormUiState) {
        if (mutableState.value.let { it.loading || it.loadFailed || it.saving }) return
        mutableState.update { change(it) }
    }

    /**
     * The number or type changed: whatever was asked or found describes another taxpayer, so the job is
     * cancelled, the block and the conditions are cleared, and a new lookup starts if the new text qualifies.
     * A legal name that is still the untouched prefill of this session's earlier lookup belongs to that other
     * taxpayer too, so it is cleared and the next lookup prefills afresh. A typed or edited name, and a stored
     * customer's name (loaded as typed), is never cleared.
     */
    private fun onIdentityEdited() {
        cancelLookup()
        mutableState.update {
            val source = it.nameSource
            val stalePrefill = source is NameSource.Prefilled && it.legalName == source.value
            it.copy(
                legalName = if (stalePrefill) "" else it.legalName,
                nameSource = if (stalePrefill) NameSource.Empty else source,
                nameClearedByIdentityChange = stalePrefill || it.nameClearedByIdentityChange,
                duplicate = null,
                lookup = LookupState.Waiting,
                warnings = emptyList(),
                warningsCheckedAt = null,
            )
        }
        val state = mutableState.value
        if (LookupStateMachine.shouldLookup(state.idType, state.identification)) {
            startLookup(state.identification.trim())
        }
    }

    private fun cancelLookup() {
        lookupJob?.cancel()
        lookupJob = null
        pending = null
        deferredPrefill = null
    }

    /** A save that did not store anything leaves the form open, so the name a lookup offered mid-save is applied now. */
    private fun applyDeferredPrefill() {
        val record = deferredPrefill ?: return
        deferredPrefill = null
        val state = mutableState.value
        val (name, source) = LookupStateMachine.prefillName(state.legalName, state.nameSource, record)
        if (name == state.legalName) return
        mutableState.update {
            it.copy(
                legalName = name,
                nameSource = source,
                nameClearedByIdentityChange = false,
                errors = it.errors - CustomerField.LEGAL_NAME,
            )
        }
    }

    private fun startLookup(ruc: String) {
        lookupJob?.cancel()
        mutableState.update { it.copy(lookup = LookupState.Running(ruc)) }
        lookupJob = viewModelScope.launch {
            val result = try {
                rucLookup.lookup(ruc)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
                logger.error(TAG, "ruc lookup failed", failure)
                LookupResult.Failed(LookupFailure.UNEXPECTED_BODY)
            }
            applyResult(ruc, result)
        }
    }

    /** Applies a finished lookup only if it still describes the field (Pitfall 9); a stale one changes nothing. */
    private fun applyResult(queriedRuc: String, result: LookupResult) {
        val at = clock.instant()
        val state = mutableState.value
        if (state.idType != CustomerIdType.RUC) return
        val next = LookupStateMachine.onResult(queriedRuc, state.identification, result, at) ?: return
        if (next !is LookupState.Found) {
            mutableState.update { it.copy(lookup = next) }
            return
        }
        val record = next.record
        // A save in flight has already snapshotted the name, so a prefill waits: the screen must show what is stored.
        val (name, source) = if (state.saving) {
            deferredPrefill = record
            state.legalName to state.nameSource
        } else {
            LookupStateMachine.prefillName(state.legalName, state.nameSource, record)
        }
        val warnings = TaxpayerWarnings.warningsFor(record.taxpayerStatus, record.ghostFlag, record.nonexistentTransactionsFlag)
        mutableState.update {
            it.copy(
                lookup = next,
                legalName = name,
                nameSource = source,
                nameClearedByIdentityChange = it.nameClearedByIdentityChange && name == state.legalName,
                errors = if (name != state.legalName) it.errors - CustomerField.LEGAL_NAME else it.errors,
                warnings = warnings,
                warningsCheckedAt = at,
            )
        }
        val id = target.customerId
        if (id != null && storedIdentification == queriedRuc) {
            pending = null
            viewModelScope.launch { recordGuarded(id, record, at) }
        } else {
            pending = PendingLookup(queriedRuc, record, at)
        }
    }

    /** Stores a lookup result; a failure here is logged and ignored, because the lookup is a convenience. */
    private suspend fun recordGuarded(id: Long, record: RucRecord, at: Instant) {
        try {
            if (recordLookup(id, record, at) is Outcome.Err) logger.warn(TAG, "lookup result not recorded", null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            logger.error(TAG, "lookup record failed", failure)
        }
    }

    private suspend fun load(id: Long) {
        val customer = try {
            observeCustomer(id).first()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            logger.error(TAG, "customer load failed", failure)
            null
        }
        if (customer == null) {
            mutableState.update { it.copy(loading = false, loadFailed = true) }
            return
        }
        templateCounts = try {
            templateFieldCounts(id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            logger.error(TAG, "template counts load failed", failure)
            emptyList()
        }
        val isRuc = customer.idType == CustomerIdType.RUC && !customer.builtIn
        if (isRuc) storedIdentification = customer.identification
        val stored = customer.lookup?.takeIf { isRuc }
        mutableState.value = CustomerFormUiState(
            idType = customer.idType,
            identification = customer.identification,
            legalName = customer.legalName,
            billingEmail = customer.billingEmail,
            extraEmails = customer.extraEmails,
            address = customer.address.orEmpty(),
            phone = customer.phone.orEmpty(),
            notes = customer.notes.orEmpty(),
            builtIn = customer.builtIn,
            // The stored name is the user's: the refresh below must never replace it (D-16).
            nameSource = if (customer.legalName.isEmpty()) NameSource.Empty else NameSource.Typed,
            lookup = stored?.let {
                LookupState.Found(
                    RucRecord(
                        customer.identification,
                        null,
                        TaxpayerWarnings.cleanLookupText(it.status),
                        TaxpayerWarnings.normaliseFlag(it.ghostFlag),
                        TaxpayerWarnings.normaliseFlag(it.nonexistentFlag),
                    ),
                    it.checkedAt,
                )
            } ?: LookupState.Waiting,
            warnings = stored?.let { TaxpayerWarnings.warningsFor(it.status, it.ghostFlag, it.nonexistentFlag) }.orEmpty(),
            warningsCheckedAt = stored?.checkedAt,
        ).withOverflow()
        if (LookupStateMachine.shouldLookup(customer.idType, customer.identification)) {
            startLookup(customer.identification.trim())
        }
    }

    /** The templates a typed address or phone would push past the entry cap; the budget formula is the core's (D-25). */
    private fun CustomerFormUiState.withOverflow(): CustomerFormUiState = copy(
        templateOverflow = templateCounts
            .filter { AdditionalInfoBudget.remaining(address.isNotBlank(), phone.isNotBlank(), it.fieldCount) < 0 }
            .map { it.templateName },
    )

    private fun CustomerFormUiState.toInput(id: Long?) = CustomerInput(
        id = id,
        idType = idType,
        identification = identification,
        legalName = legalName,
        billingEmail = billingEmail,
        extraEmails = extraEmails,
        address = address,
        phone = phone,
        notes = notes,
    )

    private fun CustomerFormUiState.withSaveError(error: CustomerSaveError): CustomerFormUiState = when (error) {
        is CustomerSaveError.Fields -> {
            val rows = mutableMapOf<Int, CustomerFieldError.Email>()
            val fields = mutableMapOf<CustomerField, CustomerFieldError>()
            for (fault in error.errors) {
                val index = (fault as? CustomerFieldError.Email)?.index
                if (fault is CustomerFieldError.Email && fault.field == CustomerField.EXTRA_EMAIL && index != null) {
                    rows.putIfAbsent(index, fault)
                } else {
                    fields.putIfAbsent(fault.field, fault)
                }
            }
            copy(saving = false, errors = fields, extraEmailErrors = rows, failedSaves = failedSaves + 1)
        }
        is CustomerSaveError.DuplicateIdentification -> copy(saving = false, duplicate = error, failedSaves = failedSaves + 1)
        CustomerSaveError.BuiltInIdentityLocked, CustomerSaveError.NotFound -> copy(saving = false, saveFailed = true)
    }

    private companion object {
        const val TAG = "CustomerForm"
    }
}
