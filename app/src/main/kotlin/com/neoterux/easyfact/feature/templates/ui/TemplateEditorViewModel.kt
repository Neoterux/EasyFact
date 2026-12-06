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

package com.neoterux.easyfact.feature.templates.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.core.ui.DecimalInput
import com.neoterux.easyfact.data.repository.BillingCutoffRepository
import com.neoterux.easyfact.data.repository.CustomerRepository
import com.neoterux.easyfact.data.repository.TemplateRepository
import com.neoterux.easyfact.feature.customers.domain.Customer
import com.neoterux.easyfact.feature.templates.domain.CreditTermSetting
import com.neoterux.easyfact.feature.templates.domain.EditorModel
import com.neoterux.easyfact.feature.templates.domain.EditorStep
import com.neoterux.easyfact.feature.templates.domain.LineDefinition
import com.neoterux.easyfact.feature.templates.domain.PaymentChoices
import com.neoterux.easyfact.feature.templates.domain.Template
import com.neoterux.easyfact.feature.templates.domain.TemplateInput
import com.neoterux.easyfact.feature.templates.domain.TemplatePreview
import com.neoterux.easyfact.feature.templates.domain.TemplateSaveError
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.invoicing.mapping.PaymentMethod
import com.neoterux.easyfact.invoicing.result.Outcome
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigDecimal
import java.time.Clock
import java.time.YearMonth
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * State holder of the template editor (UI-SPEC S8, TMPL-01..07). The rules are the pure [EditorModel]'s; this class
 * loads a template, applies the user's actions to the model, keeps the texts of the price and credit fields, and
 * saves.
 *
 * Edits stay in memory until [save]. A refused or failed save goes to the failure slot or to [fieldErrors] and
 * never discards an edit; a successful save reloads the template from the repository, so the editor shows what was
 * stored (cleaned text, stable line ids) and is no longer dirty.
 *
 * The preview resolves the template being edited, step edits included, with core's resolver for
 * [TemplateEditorUiState.previewMonth], which has its own state and no forward limit (D-26). Duplicate (D-27) first proves the copy can be made, so a
 * failure shows in the failure slot of the editor the user is on, and then asks the screen to open the copy; the new
 * editor builds it again from [TemplateEditorTarget.copyOfTemplateId] with the localised suffix the route passes in.
 *
 * The primary constructor takes plain functions so a test can drive it; Hilt uses the assisted one. A storage
 * exception is caught at this boundary and shown through the failure slot, because the repository types only the
 * refusals it can name.
 */
@HiltViewModel(assistedFactory = TemplateEditorViewModel.Factory::class)
class TemplateEditorViewModel internal constructor(
    private val target: TemplateEditorTarget,
    private val copySuffix: String,
    private val getTemplate: suspend (Long) -> Template?,
    private val saveTemplate: suspend (TemplateInput) -> Outcome<Long, TemplateSaveError>,
    private val duplicateTemplate: suspend (Long, String) -> Outcome<TemplateInput, TemplateSaveError>,
    private val observeCustomers: () -> Flow<List<Customer>>,
    private val defaultPeriod: suspend () -> YearMonth,
    private val clock: Clock,
    private val logger: Logger,
) : ViewModel() {

    @AssistedInject
    constructor(
        @Assisted target: TemplateEditorTarget,
        @Assisted copySuffix: String,
        templates: TemplateRepository,
        customers: CustomerRepository,
        cutoff: BillingCutoffRepository,
        clock: Clock,
        logger: Logger,
    ) : this(
        target = target,
        copySuffix = copySuffix,
        getTemplate = templates::get,
        saveTemplate = templates::save,
        duplicateTemplate = templates::duplicate,
        observeCustomers = customers::observeAll,
        defaultPeriod = cutoff::defaultPeriodNow,
        clock = clock,
        logger = logger,
    )

    /**
     * Creates the state holder for the template a navigation entry carries. The route passes [copySuffix], the
     * localised text appended to the name of a copy, so no wording lives here.
     */
    @AssistedFactory
    interface Factory {
        fun create(target: TemplateEditorTarget, copySuffix: String): TemplateEditorViewModel
    }

    private val mutableState = MutableStateFlow(TemplateEditorUiState(previewMonth = YearMonth.now(clock)))
    val uiState: StateFlow<TemplateEditorUiState> = mutableState.asStateFlow()

    private val eventChannel = Channel<TemplateEditorEvent>(Channel.BUFFERED)

    /** One-shot events; each is delivered once. */
    val events: Flow<TemplateEditorEvent> = eventChannel.receiveAsFlow()

    /** Every customer, archived ones included: the chosen customer may have been archived since. */
    @Volatile
    private var allCustomers: List<Customer> = emptyList()

    init {
        viewModelScope.launch { observeCustomerList() }
        viewModelScope.launch { load() }
    }

    // --- Steps --------------------------------------------------------------------------------------------------

    fun openStep(step: EditorStep, index: Int? = null) = move { it.openStep(step, index) }

    /** The open step's primary action: its edits become part of the in-memory template. */
    fun applyStep() = move { it.applyStep() }

    /** The open step's back: its edits are dropped and the overview is shown. */
    fun discardStep() = move { it.discardStep() }

    /**
     * Back from anywhere: a step goes back to the overview and drops its edits; the overview asks first when the
     * template is dirty and otherwise leaves.
     */
    fun onBack() {
        val state = mutableState.value
        if (state.saving) return
        val model = state.model
        when {
            model == null -> sendEvent(TemplateEditorEvent.Close)
            model.step != EditorStep.OVERVIEW -> move { it.discardStep() }
            model.dirty -> mutableState.update { it.copy(showDiscardDialog = true) }
            else -> sendEvent(TemplateEditorEvent.Close)
        }
    }

    /** The user confirmed leaving with unsaved changes. */
    fun onDiscardConfirm() {
        mutableState.update { it.copy(showDiscardDialog = false) }
        sendEvent(TemplateEditorEvent.Close)
    }

    /** The user chose to keep editing. */
    fun onDiscardDismiss() = mutableState.update { it.copy(showDiscardDialog = false) }

    // --- Edits --------------------------------------------------------------------------------------------------

    fun onNameChange(text: String) = edit { it.editInput { input -> input.copy(name = text) } }

    fun onStrategyChange(strategy: TemplateStrategy) = edit { it.withStrategy(strategy) }

    /** Chooses a customer from the picker; an archived or unknown customer, or a locked customer, is ignored. */
    fun onCustomerChoose(customerId: Long) {
        if (allCustomers.none { it.id == customerId && it.archivedFrom == null }) return
        edit { it.withCustomer(customerId) }
    }

    fun addLine() = move { it.addLine() }

    fun removeLine(index: Int) = move { it.removeLine(index) }

    fun onLineCodeChange(text: String) = editLine { it.copy(codePattern = text) }

    fun onLineDescriptionChange(text: String) = editLine { it.copy(descriptionPattern = text) }

    /** The unit price of the open line, typed through [DecimalInput]; the field keeps the filtered text as typed. */
    fun onLinePriceChange(raw: String) {
        val text = DecimalInput.filter(raw)
        val price = DecimalInput.parse(text)
        edit(texts = { it.copy(priceText = text) }) { model ->
            val index = model.stepIndex
            if (model.step == EditorStep.LINE_PRICE && index != null && model.stepEdit.strategy != TemplateStrategy.LUMP_SUM) {
                model.editLine(index) { line -> line.copy(unitPrice = price) }
            } else {
                model
            }
        }
    }

    /** Chooses the IVA code of the open line; the app never picks one itself (D-23). */
    fun onLineIvaChoose(code: String) = editLine { it.copy(ivaCode = code) }

    fun onPaymentChoose(method: PaymentMethod) = edit { it.editInput { input -> input.copy(paymentMethod = method) } }

    /**
     * "Pago a plazo": on starts a term with no days typed yet, which a save refuses until it is filled; off drops it.
     * A toggle that leaves the term as it is keeps the days text.
     */
    fun onCreditToggle(enabled: Boolean) = edit(
        texts = { state -> if ((state.model?.stepEdit?.creditTerm != null) == enabled) state else state.copy(creditDaysText = "") },
    ) { model ->
        model.editInput { input ->
            input.copy(creditTerm = if (enabled) input.creditTerm ?: CreditTermSetting(0) else null)
        }.let { if (enabled) it else it.copy(stepCreditOverflow = null) }
    }

    /**
     * The credit term's days; only digits are kept, and every one of them, so a paste is never cut to a different
     * term. Only digits too long for an Int are stored as [CREDIT_DAYS_UNREPRESENTABLE], with the typed text kept
     * on the model so it is shown back as typed; the save refuses any value outside 1..9999.
     */
    fun onCreditDaysChange(raw: String) {
        val text = raw.filter { it in '0'..'9' }
        val parsed = text.toIntOrNull()
        val days = if (text.isEmpty()) 0 else parsed ?: CREDIT_DAYS_UNREPRESENTABLE
        val overflow = if (text.isNotEmpty() && parsed == null) text else null
        edit(texts = { it.copy(creditDaysText = text) }) { model -> model.withCreditDays(days, overflow) }
    }

    fun addField() = edit { it.addField() }

    fun removeField(index: Int) = edit { it.removeField(index) }

    fun onFieldNameChange(index: Int, text: String) = edit { it.editField(index) { field -> field.copy(name = text) } }

    fun onFieldValueChange(index: Int, text: String) = edit { it.editField(index) { field -> field.copy(valuePattern = text) } }

    // --- Preview ------------------------------------------------------------------------------------------------

    /** The preview step's month, one earlier. Its state is its own: it never changes what is edited. */
    fun onPreviousPreviewMonth() = update { it.copy(previewMonth = it.previewMonth.minusMonths(1)) }

    /** The preview step's month, one later, without limit: it is a rehearsal, not an invoice (D-26). */
    fun onNextPreviewMonth() = update { it.copy(previewMonth = it.previewMonth.plusMonths(1)) }

    // --- Duplicate ----------------------------------------------------------------------------------------------

    /**
     * "Duplicar plantilla", offered only on a saved template with no unsaved changes. The copy is built once here
     * to prove it can be, and then the screen is asked to open the editor on it; a failure stays in this editor's
     * failure slot with every edit untouched.
     */
    fun duplicate() {
        val state = mutableState.value
        val model = state.model ?: return
        val templateId = model.saved?.id
        if (templateId == null || state.saving || state.loading || !model.canDuplicate) return
        update { it.copy(saving = true) }
        viewModelScope.launch {
            val made = try {
                duplicateTemplate(templateId, copySuffix) is Outcome.Ok
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
                logger.error(TAG, "template duplicate failed", failure)
                false
            }
            update { it.copy(saving = false, failure = if (made) null else EditorFailure.DuplicateFailed) }
            if (made) sendEvent(TemplateEditorEvent.OpenCopy(templateId))
        }
    }

    // --- Save ---------------------------------------------------------------------------------------------------

    /**
     * Stores the applied template. Only the overview offers it, and only when the three required rows are ready. A
     * refusal or failure is shown and every edit stays; a success reloads the saved template.
     */
    fun save() {
        val state = mutableState.value
        val model = state.model ?: return
        if (state.saving || state.loading || !model.canSave) return
        update { it.copy(saving = true, fieldErrors = emptyList()) }
        val input = model.applied
        viewModelScope.launch {
            val outcome = try {
                saveTemplate(input)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
                logger.error(TAG, "template save failed", failure)
                update { it.copy(saving = false, failure = EditorFailure.SaveFailed) }
                return@launch
            }
            when (outcome) {
                is Outcome.Ok -> finishSave(outcome.value)
                is Outcome.Err -> update { it.withSaveError(outcome.error) }
            }
        }
    }

    /** Reloads both the saved and the applied template from storage, so the editor is exactly what was stored. */
    private suspend fun finishSave(id: Long) {
        val reloaded = try {
            getTemplate(id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            logger.error(TAG, "saved template reload failed", failure)
            null
        }
        if (reloaded == null) {
            // The save went through, so the editor must not stay open on a template it believes is new: a second
            // save would create another one. The screen leaves on the event.
            update { it.copy(saving = false, loadFailed = true, model = null) }
        } else {
            update {
                it.copy(
                    model = savedModel(reloaded),
                    saving = false,
                    failure = null,
                    fieldErrors = emptyList(),
                    priceText = "",
                    creditDaysText = "",
                    showDiscardDialog = false,
                )
            }
        }
        sendEvent(TemplateEditorEvent.Saved(id))
    }

    private fun TemplateEditorUiState.withSaveError(error: TemplateSaveError): TemplateEditorUiState = when (error) {
        is TemplateSaveError.Fields -> copy(saving = false, failure = null, fieldErrors = error.errors)
        TemplateSaveError.StrategyLocked -> copy(saving = false, failure = EditorFailure.StrategyLocked)
        TemplateSaveError.CustomerLocked -> copy(saving = false, failure = EditorFailure.CustomerLocked)
        TemplateSaveError.CustomerNotAvailable -> copy(saving = false, failure = EditorFailure.CustomerNotAvailable)
        TemplateSaveError.NotFound, TemplateSaveError.RolledBack -> {
            logger.error(TAG, "template save refused: ${error::class.simpleName}", null)
            copy(saving = false, failure = EditorFailure.SaveFailed)
        }
    }

    // --- Loading ------------------------------------------------------------------------------------------------

    private suspend fun observeCustomerList() {
        try {
            observeCustomers().collect { customers ->
                allCustomers = customers
                update { it }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            logger.error(TAG, "customer list failed", failure)
        }
    }

    private suspend fun load() {
        var failure: EditorFailure? = null
        val model: EditorModel? = try {
            val templateId = target.templateId
            val copyOf = target.copyOfTemplateId
            when {
                templateId != null -> getTemplate(templateId)?.let(::savedModel)
                copyOf != null -> when (val copy = duplicateTemplate(copyOf, copySuffix)) {
                    is Outcome.Ok -> copyModel(copy.value)
                    is Outcome.Err -> {
                        failure = EditorFailure.DuplicateFailed
                        null
                    }
                }
                else -> newModel()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (@Suppress("TooGenericExceptionCaught") thrown: Exception) {
            logger.error(TAG, "template load failed", thrown)
            if (target.copyOfTemplateId != null) failure = EditorFailure.DuplicateFailed
            null
        }
        val month = try {
            defaultPeriod()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (@Suppress("TooGenericExceptionCaught") thrown: Exception) {
            logger.error(TAG, "default period failed", thrown)
            YearMonth.now(clock)
        }
        update {
            it.copy(loading = false, loadFailed = model == null, model = model, previewMonth = month, failure = failure)
        }
    }

    /**
     * An unsaved copy of a template (D-27): nothing is saved, so both locks are open and the strategy and the
     * customer can change; the original's customer stays preselected. A lock of the original is never carried over.
     */
    private fun copyModel(input: TemplateInput) = EditorModel(saved = null, applied = input)

    /** A saved template: the strategy is locked from the start (OD-4) and the customer once a document exists (D-30). */
    private fun savedModel(template: Template): EditorModel {
        val input = template.toInput()
        return EditorModel(
            saved = input,
            applied = input,
            strategyLocked = true,
            customerLocked = template.customerLocked,
        )
    }

    /**
     * A new template: payment is the suggested method, no credit term, no IVA, and the customer when the editor was
     * opened from one. Without a customer the editor starts on the customer step (UI-SPEC S8.1).
     */
    private fun newModel(): EditorModel {
        val input = TemplateInput(
            id = null,
            customerId = target.customerId,
            name = "",
            strategy = null,
            lines = emptyList(),
            paymentMethod = PaymentChoices.SUGGESTED,
            creditTerm = null,
            extraFields = emptyList(),
        )
        val start = if (target.customerId == null) EditorStep.CUSTOMER else EditorStep.OVERVIEW
        return EditorModel(saved = null, applied = input, step = start)
    }

    // --- State plumbing -----------------------------------------------------------------------------------------

    /**
     * Applies [change] to the model of a loaded, idle editor.
     *
     * [texts] is applied to the incoming state whether or not the model changed, because a keystroke can leave the
     * parsed value equal (12 to "12,", 0 to "0,") and the field must still show what was typed. The faults of the
     * last refused save are cleared only when the model changed.
     */
    private fun edit(texts: (TemplateEditorUiState) -> TemplateEditorUiState = { it }, change: (EditorModel) -> EditorModel) {
        update { state ->
            val model = state.model
            if (model == null || state.saving || state.loading) {
                state
            } else {
                val next = change(model)
                val shown = texts(state)
                if (next == model) shown else shown.copy(model = next, fieldErrors = emptyList())
            }
        }
    }

    private fun editLine(change: (LineDefinition) -> LineDefinition) =
        edit { model ->
            val index = model.stepIndex
            if (index != null && (model.step == EditorStep.LINE_TEXT || model.step == EditorStep.LINE_PRICE)) {
                model.editLine(index, change)
            } else {
                model
            }
        }

    /** A step transition: the price and credit fields are refilled from the template the new step starts on. */
    private fun move(change: (EditorModel) -> EditorModel) {
        update { state ->
            val model = state.model
            if (model == null || state.saving || state.loading) {
                state
            } else {
                val next = change(model)
                state.copy(
                    model = next,
                    priceText = if (next.step == EditorStep.LINE_PRICE) priceTextOf(next) else "",
                    creditDaysText = if (next.step == EditorStep.PAYMENT) creditTextOf(next) else "",
                    fieldErrors = if (next.applied == model.applied) state.fieldErrors else emptyList(),
                )
            }
        }
    }

    private fun priceTextOf(model: EditorModel): String {
        val price = model.stepIndex?.let { model.stepEdit.lines.getOrNull(it) }?.unitPrice
        return price?.let(::plainPriceOf)?.replace('.', ',').orEmpty()
    }

    /**
     * A stored price as plain digits. One that only has trailing zeros past two decimals (12.500) opens at two
     * decimals, exactly and without rounding, so reopening it never flags a price the validator accepts.
     */
    private fun plainPriceOf(price: BigDecimal): String =
        if (price.scale() > DecimalInput.MAX_DECIMALS && !DecimalInput.isTooPrecise(price)) {
            price.setScale(DecimalInput.MAX_DECIMALS).toPlainString()
        } else {
            price.toPlainString()
        }

    private fun creditTextOf(model: EditorModel): String =
        model.stepCreditOverflow ?: model.stepEdit.creditTerm?.days?.takeIf { it > 0 }?.toString().orEmpty()

    /** Applies [transform] and then brings the customer-derived parts of the state in line with the model. */
    private fun update(transform: (TemplateEditorUiState) -> TemplateEditorUiState) {
        mutableState.update { derive(transform(it)) }
    }

    /**
     * The parts of the state that follow from the customer list and the model: the picker rows (active customers
     * only, D-21), the chosen customer's name, the budget facts of the chosen customer and the preview of the template
     * being edited.
     */
    private fun derive(state: TemplateEditorUiState): TemplateEditorUiState {
        val customers = allCustomers
        val chosen = state.model?.stepEdit?.customerId?.let { id -> customers.firstOrNull { it.id == id } }
        val model = state.model?.withCustomerFacts(chosen?.address != null, chosen?.phone != null)
        return state.copy(
            customers = customers.filter { it.archivedFrom == null }.map {
                CustomerChoice(it.id, it.legalName, it.identification, it.builtIn)
            },
            customerName = chosen?.legalName,
            model = model,
            preview = model?.let {
                TemplatePreview.resolve(it.stepEdit, chosen?.legalName.orEmpty(), chosen?.identification.orEmpty(), state.previewMonth)
            },
        )
    }

    private fun sendEvent(event: TemplateEditorEvent) {
        eventChannel.trySend(event)
    }

    private companion object {
        const val TAG = "TemplateEditor"
        const val CREDIT_DAYS_UNREPRESENTABLE = Int.MAX_VALUE
    }
}
