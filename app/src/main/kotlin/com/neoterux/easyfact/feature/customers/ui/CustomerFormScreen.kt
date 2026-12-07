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

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.BusyLabel
import com.neoterux.easyfact.core.ui.DiscardChangesDialog
import com.neoterux.easyfact.core.ui.EasyFactPreviews
import com.neoterux.easyfact.core.ui.EasyFactScreen
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.core.ui.Notice
import com.neoterux.easyfact.core.ui.NoticeTone
import com.neoterux.easyfact.core.ui.StatusLabel
import com.neoterux.easyfact.core.ui.fieldError
import com.neoterux.easyfact.core.ui.mergedRow
import com.neoterux.easyfact.core.ui.politeStatus
import com.neoterux.easyfact.core.ui.tabMovesFocus
import com.neoterux.easyfact.data.remote.LookupFailure
import com.neoterux.easyfact.data.remote.RucRecord
import com.neoterux.easyfact.feature.customers.domain.CustomerField
import com.neoterux.easyfact.feature.customers.domain.CustomerFieldError
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.domain.CustomerSaveError
import com.neoterux.easyfact.feature.customers.domain.LookupState
import com.neoterux.easyfact.feature.customers.domain.NameSource
import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarning
import com.neoterux.easyfact.invoicing.identification.EmailVerdict
import com.neoterux.easyfact.invoicing.identification.IdentificationVerdict
import com.neoterux.easyfact.invoicing.setup.ItemState
import java.time.Instant
import kotlinx.coroutines.CancellationException

/** The test tags of the form's controls, for the tests that look for them. */
object CustomerFormTags {
    const val TYPE = "customer-form-type"
    const val NUMBER = "customer-form-number"
    const val LOOKUP = "customer-form-lookup"
    const val LOOKUP_STATUS = "customer-form-lookup-status"
    const val LOOKUP_RETRY = "customer-form-lookup-retry"
    const val NAME = "customer-form-name"
    const val NAME_CLEARED_NOTICE = "customer-form-name-cleared-notice"
    const val EMAIL = "customer-form-email"
    const val EXTRA_ADD = "customer-form-extra-add"
    const val ADDRESS = "customer-form-address"
    const val PHONE = "customer-form-phone"
    const val NOTES = "customer-form-notes"
    const val SAVE_FAILED = "customer-form-save-failed"
    const val SAVE = "customer-form-save"

    fun extra(index: Int): String = "customer-form-extra-$index"

    fun extraRemove(index: Int): String = "customer-form-extra-remove-$index"
}

/** Everything the form can ask its ViewModel to do, as plain functions so the screen stays stateless. */
class CustomerFormActions(
    val onBack: () -> Unit,
    val onTypeChange: (CustomerIdType) -> Unit,
    val onNumberChange: (String) -> Unit,
    val onNameChange: (String) -> Unit,
    val onEmailChange: (String) -> Unit,
    val onAddExtraEmail: () -> Unit,
    val onExtraEmailChange: (Int, String) -> Unit,
    val onRemoveExtraEmail: (Int) -> Unit,
    val onAddressChange: (String) -> Unit,
    val onPhoneChange: (String) -> Unit,
    val onNotesChange: (String) -> Unit,
    val onRetryLookup: () -> Unit,
    val onSave: () -> Unit,
) {
    companion object {
        /** Actions that do nothing: previews and tests that only look at the screen. */
        val None = CustomerFormActions(
            onBack = {},
            onTypeChange = {},
            onNumberChange = {},
            onNameChange = {},
            onEmailChange = {},
            onAddExtraEmail = {},
            onExtraEmailChange = { _, _ -> },
            onRemoveExtraEmail = {},
            onAddressChange = {},
            onPhoneChange = {},
            onNotesChange = {},
            onRetryLookup = {},
            onSave = {},
        )
    }
}

/**
 * The customer form destination. [onDone] runs once the customer is stored; [onBack] leaves without saving. Back, from
 * the system or the bar, asks first when something typed was not saved (`DiscardChangesDialog`); it never saves.
 */
@Composable
fun CustomerFormRoute(
    target: CustomerFormTarget,
    onDone: () -> Unit,
    onBack: () -> Unit,
    viewModel: CustomerFormViewModel = hiltViewModel<CustomerFormViewModel, CustomerFormViewModel.Factory>(
        creationCallback = { factory -> factory.create(target) },
    ),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var confirmLeave by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                CustomerFormEvent.Saved -> onDone()
            }
        }
    }
    // The system back and the bar's arrow take the same road: ask first only when typing would be lost.
    BackHandler(enabled = state.dirty) { confirmLeave = true }
    CustomerFormScreen(
        state = state,
        actions = CustomerFormActions(
            onBack = { if (state.dirty) confirmLeave = true else onBack() },
            onTypeChange = viewModel::onTypeChange,
            onNumberChange = viewModel::onNumberChange,
            onNameChange = viewModel::onNameChange,
            onEmailChange = viewModel::onEmailChange,
            onAddExtraEmail = viewModel::onAddExtraEmail,
            onExtraEmailChange = viewModel::onExtraEmailChange,
            onRemoveExtraEmail = viewModel::onRemoveExtraEmail,
            onAddressChange = viewModel::onAddressChange,
            onPhoneChange = viewModel::onPhoneChange,
            onNotesChange = viewModel::onNotesChange,
            onRetryLookup = viewModel::onRetryLookup,
            onSave = viewModel::save,
        ),
    )
    if (confirmLeave) {
        DiscardChangesDialog(
            onKeepEditing = { confirmLeave = false },
            onLeave = {
                confirmLeave = false
                onBack()
            },
        )
    }
}

/** The form, stateless: the one scroll container is the frame's, and nothing here scrolls on its own. */
@Composable
fun CustomerFormScreen(state: CustomerFormUiState, actions: CustomerFormActions) {
    EasyFactScreen(title = stringResource(R.string.customer_form_title), onBack = actions.onBack) {
        when {
            state.loadFailed -> Notice(NoticeTone.BLOCKING, stringResource(R.string.customer_form_load_failed))
            state.loading -> BusyLabel()
            else -> CustomerFormFields(state, actions)
        }
    }
}

@Composable
private fun CustomerFormFields(state: CustomerFormUiState, actions: CustomerFormActions) {
    val focus = LocalFocusManager.current
    val moveDown = KeyboardActions(onNext = { focus.moveFocus(FocusDirection.Down) })
    val closeKeyboard = KeyboardActions(onDone = { focus.clearFocus() })
    val requesters = remember { FieldFocus() }
    FocusFirstInvalidOnRefusedSave(state, requesters)

    if (state.builtIn) {
        LockedRow(R.string.customer_form_type_label, stringResource(idTypeLabel(state.idType)))
        LockedRow(R.string.customer_form_number_label, state.identification)
        LockedRow(R.string.customer_form_name_label, state.legalName)
    } else {
        IdTypePicker(selected = state.idType, enabled = !state.saving, onSelect = actions.onTypeChange)
        IdentificationField(state, actions.onNumberChange, moveDown, requesters.number)
        if (state.idType == CustomerIdType.RUC) LookupBlock(state, actions.onRetryLookup)
        NameField(state, actions.onNameChange, moveDown, requesters.name)
    }

    val emailMessage = fieldMessage(state.errors[CustomerField.BILLING_EMAIL], state.idType)
    OutlinedTextField(
        value = state.billingEmail,
        onValueChange = actions.onEmailChange,
        readOnly = state.saving,
        label = { Text(stringResource(R.string.customer_form_email_label)) },
        supportingText = { Text(emailMessage ?: stringResource(R.string.customer_form_email_help)) },
        isError = emailMessage != null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false, imeAction = ImeAction.Next),
        keyboardActions = moveDown,
        modifier = Modifier.fillMaxWidth().fieldError(emailMessage).tracked(requesters.email).testTag(CustomerFormTags.EMAIL),
    )

    val extraListFault = fieldMessage(state.errors[CustomerField.EXTRA_EMAIL], state.idType)
    state.extraEmails.forEachIndexed { index, email ->
        ExtraEmailRow(
            index = index,
            email = email,
            state = state,
            onChange = { actions.onExtraEmailChange(index, it) },
            onRemove = { actions.onRemoveExtraEmail(index) },
            keyboardActions = moveDown,
            focusRequester = requesters.extra(index),
            // Defensive: the list-wide "too many" fault cannot appear while "add" stops at the maximum. If it ever
            // does, the last field carries it so it is read with a field.
            listFault = if (index == state.extraEmails.lastIndex) extraListFault else null,
        )
    }
    if (state.canAddExtraEmail) {
        TextButton(onClick = actions.onAddExtraEmail, enabled = !state.saving, modifier = Modifier.testTag(CustomerFormTags.EXTRA_ADD)) {
            Text(stringResource(R.string.customer_form_extra_add))
        }
    }

    val addressMessage = fieldMessage(state.errors[CustomerField.ADDRESS], state.idType)
    OutlinedTextField(
        value = state.address,
        onValueChange = actions.onAddressChange,
        readOnly = state.saving,
        label = { Text(stringResource(R.string.customer_form_address_label)) },
        supportingText = addressMessage?.let { message -> { Text(message) } },
        isError = addressMessage != null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
        keyboardActions = moveDown,
        modifier = Modifier.fillMaxWidth().fieldError(addressMessage).tracked(requesters.address).testTag(CustomerFormTags.ADDRESS),
    )
    val phoneMessage = fieldMessage(state.errors[CustomerField.PHONE], state.idType)
    OutlinedTextField(
        value = state.phone,
        onValueChange = actions.onPhoneChange,
        readOnly = state.saving,
        label = { Text(stringResource(R.string.customer_form_phone_label)) },
        supportingText = phoneMessage?.let { message -> { Text(message) } },
        isError = phoneMessage != null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next),
        keyboardActions = moveDown,
        modifier = Modifier.fillMaxWidth().fieldError(phoneMessage).tracked(requesters.phone).testTag(CustomerFormTags.PHONE),
    )
    for (templateName in state.templateOverflow) {
        Notice(NoticeTone.ATTENTION, stringResource(R.string.customer_form_warning_template_overflow, templateName))
    }
    val notesMessage = fieldMessage(state.errors[CustomerField.NOTES], state.idType)
    OutlinedTextField(
        value = state.notes,
        onValueChange = actions.onNotesChange,
        readOnly = state.saving,
        label = { Text(stringResource(R.string.customer_form_notes_label)) },
        supportingText = notesMessage?.let { message -> { Text(message) } },
        isError = notesMessage != null,
        minLines = 3,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        keyboardActions = closeKeyboard,
        modifier = Modifier.fillMaxWidth().fieldError(notesMessage).tracked(requesters.notes).tabMovesFocus().testTag(CustomerFormTags.NOTES),
    )

    if (state.saveFailed) {
        Notice(
            tone = NoticeTone.BLOCKING,
            text = stringResource(R.string.customer_form_save_failed),
            modifier = Modifier.testTag(CustomerFormTags.SAVE_FAILED),
        )
    }
    Button(
        onClick = actions.onSave,
        enabled = !state.saving,
        modifier = Modifier.fillMaxWidth().testTag(CustomerFormTags.SAVE),
    ) {
        Text(
            text = stringResource(if (state.saving) R.string.customer_form_saving else R.string.customer_form_save),
            modifier = Modifier.politeStatus(),
        )
    }
}

/**
 * A field's focus requester and whether the field holds focus now; the screen needs both to refocus well. [holder] is
 * a focus target wrapped around the field that can take focus only while [holding]: the place focus rests for one
 * frame when the field has to lose it and regain it outside touch mode (see [FocusFirstInvalidOnRefusedSave]).
 */
private class TrackedFocus {
    val requester = FocusRequester()
    val holder = FocusRequester()
    var focused = false
    var holding by mutableStateOf(false)
}

private fun Modifier.tracked(field: TrackedFocus): Modifier =
    focusProperties { canFocus = field.holding }
        .focusRequester(field.holder)
        .focusTarget()
        .focusRequester(field.requester)
        .onFocusChanged { field.focused = it.hasFocus }

/** The tracked focus of each field that can fail on a save. The extra email ones are created on demand, one per row. */
private class FieldFocus {
    val number = TrackedFocus()
    val name = TrackedFocus()
    val email = TrackedFocus()
    private val extras = mutableMapOf<Int, TrackedFocus>()
    val address = TrackedFocus()
    val phone = TrackedFocus()
    val notes = TrackedFocus()

    fun extra(index: Int): TrackedFocus = extras.getOrPut(index) { TrackedFocus() }
}

/**
 * Moves focus to the first invalid field, in screen order, each time a save is refused ([CustomerFormUiState.failedSaves]
 * grew). Focus lands on the field itself, so TalkBack, which follows input focus, reads it with its error. Focus
 * moving from another field keeps the keyboard up. Only when the target already holds focus, which fires no event, is
 * focus taken off it and given back one frame later, so the user hears the field again on every refusal.
 *
 * How focus is taken off depends on the input mode. By touch, [androidx.compose.ui.focus.FocusManager.clearFocus] is
 * enough. Outside touch mode (keyboard, D-pad) the platform answers a clear by handing focus to the first focusable
 * node on the screen, the back button, so the user would hear that node and then the field. There focus rests on the
 * field's own [TrackedFocus.holder] for the frame instead, which has no semantics and is not reachable by traversal,
 * and the field then takes it back.
 *
 * The count the screen starts with is the form's history, not news, so a screen that is composed again never moves
 * focus. The handled count is saveable, so a refusal that lands while the screen is being rebuilt (a rotation
 * mid-save) still moves focus.
 */
@Composable
private fun FocusFirstInvalidOnRefusedSave(state: CustomerFormUiState, fields: FieldFocus) {
    val focus = LocalFocusManager.current
    val inputMode = LocalInputModeManager.current
    val latest by rememberUpdatedState(state)
    var handled by rememberSaveable { mutableIntStateOf(state.failedSaves) }
    LaunchedEffect(state.failedSaves) {
        if (state.failedSaves == handled) return@LaunchedEffect
        handled = state.failedSaves
        var target = firstInvalidField(state, fields) ?: return@LaunchedEffect
        var held: TrackedFocus? = null
        var handedBack = false
        try {
            if (target.focused) {
                if (inputMode.inputMode == InputMode.Touch) {
                    focus.clearFocus()
                } else {
                    held = target
                    target.holding = true
                    target.holder.requestFocus()
                }
                withFrameNanos { }
                // The form may have changed during the frame (a row removed); aim again at what is there now. When
                // nothing is invalid any more, the field that gave up focus takes it back rather than leave it parked.
                target = firstInvalidField(latest, fields) ?: held ?: return@LaunchedEffect
            }
            handedBack = true
            target.requester.requestFocus()
        } catch (@Suppress("SwallowedException") detached: IllegalStateException) {
            // CancellationException is an IllegalStateException on the JVM: the effect's own cancellation (from
            // withFrameNanos) must propagate, not be mistaken for a detached field.
            if (detached is CancellationException) throw detached
            // The field left the screen between the choice and the request: nothing to focus.
        } finally {
            // Also on cancellation: the holder must neither stay focusable nor keep focus.
            if (held != null && !handedBack) held.requester.requestFocusOrIgnore()
            held?.holding = false
        }
    }
}

/** Requests focus unless the field has left the screen. */
private fun FocusRequester.requestFocusOrIgnore() {
    try {
        requestFocus()
    } catch (@Suppress("SwallowedException") detached: IllegalStateException) {
        // The field is gone; there is nothing to give focus to.
    }
}

/** The requester of the first field with a fault, top to bottom as drawn; `null` when no editable field has one. */
private fun firstInvalidField(state: CustomerFormUiState, fields: FieldFocus): TrackedFocus? {
    val errors = state.errors
    if (!state.builtIn) {
        if (state.duplicate != null || CustomerField.IDENTIFICATION in errors) return fields.number
        if (CustomerField.LEGAL_NAME in errors) return fields.name
    }
    if (CustomerField.BILLING_EMAIL in errors) return fields.email
    val lastExtra = state.extraEmails.lastIndex
    for (index in state.extraEmails.indices) {
        val listFault = index == lastExtra && CustomerField.EXTRA_EMAIL in errors
        if (index in state.extraEmailErrors || listFault) return fields.extra(index)
    }
    if (CustomerField.ADDRESS in errors) return fields.address
    if (CustomerField.PHONE in errors) return fields.phone
    if (CustomerField.NOTES in errors) return fields.notes
    return null
}

/** The text of a field fault, with its number when the message has one; `null` when there is no fault. */
@Composable
private fun fieldMessage(error: CustomerFieldError?, idType: CustomerIdType): String? {
    if (error == null) return null
    val arg = customerFormErrorArg(error)
    val message = customerFormErrorText(error, idType)
    return if (arg != null) stringResource(message, arg) else stringResource(message)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IdTypePicker(selected: CustomerIdType, enabled: Boolean, onSelect: (CustomerIdType) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = enabled && it }) {
        OutlinedTextField(
            value = stringResource(idTypeLabel(selected)),
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text(stringResource(R.string.customer_form_type_label)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth()
                .testTag(CustomerFormTags.TYPE),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            for (type in CustomerIdType.formChoices) {
                DropdownMenuItem(
                    text = { Text(stringResource(idTypeLabel(type))) },
                    onClick = {
                        onSelect(type)
                        expanded = false
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
            }
        }
    }
}

@Composable
private fun IdentificationField(
    state: CustomerFormUiState,
    onChange: (String) -> Unit,
    keyboardActions: KeyboardActions,
    focusRequester: TrackedFocus,
) {
    val duplicate = state.duplicate?.let { stringResource(duplicateText(it)) }
    val message = duplicate ?: fieldMessage(state.errors[CustomerField.IDENTIFICATION], state.idType)
    val numeric = state.idType == CustomerIdType.RUC || state.idType == CustomerIdType.CEDULA
    OutlinedTextField(
        value = state.identification,
        onValueChange = onChange,
        readOnly = state.saving,
        label = { Text(stringResource(R.string.customer_form_number_label)) },
        supportingText = message?.let { text -> { Text(text) } },
        isError = message != null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text,
            autoCorrectEnabled = false,
            imeAction = ImeAction.Next,
        ),
        keyboardActions = keyboardActions,
        modifier = Modifier.fillMaxWidth().fieldError(message).tracked(focusRequester).testTag(CustomerFormTags.NUMBER),
    )
}

@Composable
private fun NameField(
    state: CustomerFormUiState,
    onChange: (String) -> Unit,
    keyboardActions: KeyboardActions,
    focusRequester: TrackedFocus,
) {
    val error = fieldMessage(state.errors[CustomerField.LEGAL_NAME], state.idType)
    val source = state.nameSource
    val prefilled = source is NameSource.Prefilled && state.legalName == source.value
    val message = error ?: if (prefilled) stringResource(R.string.customer_form_name_prefilled) else null
    // No spacing: the notice node is always there and empty most of the time, so it must not leave a gap.
    Column(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = state.legalName,
            onValueChange = onChange,
            readOnly = state.saving,
            label = { Text(stringResource(R.string.customer_form_name_label)) },
            supportingText = message?.let { text -> { Text(text) } },
            isError = error != null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
            keyboardActions = keyboardActions,
            modifier = Modifier.fillMaxWidth().fieldError(error).tracked(focusRequester).testTag(CustomerFormTags.NAME),
        )
        // A sibling of the field, not part of it: inside the field's supporting text a live region would merge into the
        // editable node. The node is always there so the text appearing is what a screen reader announces, politely.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .mergedRow()
                .politeStatus()
                .testTag(CustomerFormTags.NAME_CLEARED_NOTICE),
        ) {
            if (state.nameClearedByIdentityChange) {
                Text(
                    text = stringResource(R.string.customer_form_name_cleared),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

/** One extra email: the field full width and, under it, its own remove button, so a large font never squeezes the field. */
@Composable
private fun ExtraEmailRow(
    index: Int,
    email: String,
    state: CustomerFormUiState,
    onChange: (String) -> Unit,
    onRemove: () -> Unit,
    keyboardActions: KeyboardActions,
    focusRequester: TrackedFocus,
    listFault: String?,
) {
    val rowFault = fieldMessage(state.extraEmailErrors[index], state.idType)
    val error = listOfNotNull(rowFault, listFault).joinToString(" ").ifEmpty { null }
    // The help shows once, under the first extra email; a fault takes the same slot.
    val message = error ?: if (index == 0) stringResource(R.string.customer_form_extra_help) else null
    // The rows share one visible label and one visible button text. What a screen reader or Voice Access hears
    // replaces the text itself (not the field or button, whose description would be read beside it) with its number.
    val fieldName = stringResource(R.string.customer_form_extra_label_numbered, index + 1)
    val removeName = stringResource(R.string.customer_form_extra_remove_numbered, index + 1)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = email,
            onValueChange = onChange,
            readOnly = state.saving,
            label = { Text(stringResource(R.string.customer_form_extra_label), Modifier.semantics { contentDescription = fieldName }) },
            supportingText = message?.let { text -> { Text(text) } },
            isError = error != null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false, imeAction = ImeAction.Next),
            keyboardActions = keyboardActions,
            modifier = Modifier.fillMaxWidth().fieldError(error).tracked(focusRequester).testTag(CustomerFormTags.extra(index)),
        )
        TextButton(onClick = onRemove, enabled = !state.saving, modifier = Modifier.testTag(CustomerFormTags.extraRemove(index))) {
            Text(stringResource(R.string.customer_form_extra_remove), Modifier.semantics { contentDescription = removeName })
        }
    }
}

/** A value the user can read but not edit (consumidor final's identity): a small label over the value, one node. */
@Composable
private fun LockedRow(label: Int, value: String) {
    Column(modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(
            text = stringResource(label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text = value, style = MaterialTheme.typography.bodyLarge)
    }
}

/**
 * The lookup block under the number (RUC only): nothing while waiting, a progress line while running, the result
 * with its date when found, and a quiet note with a retry when it failed. The taxpayer conditions follow as one
 * attention notice each; they stay while a refresh runs or fails, and none of this ever blocks saving.
 */
@Composable
private fun LookupBlock(state: CustomerFormUiState, onRetry: () -> Unit) {
    // No spacing on this column: the status node is always there and empty while waiting, and a spaced column would
    // still leave a gap for it. Each part adds its own 8dp below itself, only when it has something to show.
    Column(modifier = Modifier.fillMaxWidth().testTag(CustomerFormTags.LOOKUP)) {
        // One node that is always there, so the change of its text is what a screen reader announces, politely and
        // once: the progress line, the result, or the failure with its reason. The retry button stays its own stop.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = if (state.lookup is LookupState.Waiting) 0.dp else 8.dp)
                .mergedRow()
                .politeStatus()
                .testTag(CustomerFormTags.LOOKUP_STATUS),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (val lookup = state.lookup) {
                LookupState.Waiting -> Unit
                is LookupState.Running -> Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp).clearAndSetSemantics {}, strokeWidth = 3.dp)
                    Text(stringResource(R.string.customer_form_lookup_running), style = MaterialTheme.typography.bodyMedium)
                }
                is LookupState.Found -> {
                    StatusLabel(
                        ItemState.PASS,
                        stringResource(R.string.customer_form_lookup_found, lookupCheckedDate(lookup.checkedAt)),
                    )
                    lookup.record.taxpayerStatus?.let { status ->
                        Text(stringResource(R.string.customer_form_lookup_status, status), style = MaterialTheme.typography.bodyMedium)
                    }
                    WarningCountLine(state.warnings.size)
                }
                is LookupState.Failed -> {
                    StatusLabel(ItemState.NOT_CHECKED, stringResource(R.string.customer_form_lookup_failed))
                    Text(stringResource(lookupFailureText(lookup.reason)), style = MaterialTheme.typography.bodyMedium)
                    WarningCountLine(state.warnings.size)
                }
            }
        }
        if (state.lookup is LookupState.Failed) {
            TextButton(
                onClick = onRetry,
                enabled = !state.saving,
                modifier = Modifier.padding(bottom = if (state.warnings.isEmpty()) 0.dp else 8.dp).testTag(CustomerFormTags.LOOKUP_RETRY),
            ) {
                Text(stringResource(R.string.customer_form_lookup_retry))
            }
        }
        val checkedOn = state.warningsCheckedAt?.let(::lookupCheckedDate).orEmpty()
        if (state.warnings.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (warning in state.warnings) {
                    Notice(
                        NoticeTone.ATTENTION,
                        stringResource(taxpayerWarningText(warning), *taxpayerWarningArgs(warning, checkedOn).toTypedArray()),
                    )
                }
            }
        }
    }
}

/**
 * One short line inside the status node saying how many taxpayer warnings follow, so a screen reader announces it
 * with the result instead of leaving the warning notices (which appear silently) unheard. Nothing when there are none.
 */
@Composable
private fun WarningCountLine(count: Int) {
    if (count > 0) {
        Text(
            text = pluralStringResource(R.plurals.customer_form_lookup_warning_count, count, count),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

// --- Previews: synthetic data only, on the stateless screen, in light, dark and the largest font -------------

private const val PREVIEW_RUC = "9999999999001"
private val previewDate: Instant = Instant.parse("2026-10-05T15:00:00Z")

private fun previewRecord(status: String = "ACTIVO", name: String? = "TEST CUSTOMER S.A.") =
    RucRecord(PREVIEW_RUC, name, status, "NO", "NO")

private val previewFilled = CustomerFormUiState(
    identification = PREVIEW_RUC,
    legalName = "Test Customer S.A.",
    nameSource = NameSource.Typed,
    billingEmail = "customer@example.com",
    address = "Av. Example 123",
    phone = "099 000 0000",
    dirty = true,
)

private val previewFound = previewFilled.copy(
    lookup = LookupState.Found(previewRecord(), previewDate),
    warningsCheckedAt = previewDate,
)

@Composable
private fun PreviewHost(state: CustomerFormUiState) {
    EasyFactTheme {
        // A fixed canvas tall enough for the largest font, so the whole scrolling column is rendered.
        Surface(modifier = Modifier.height(2600.dp)) {
            CustomerFormScreen(state = state, actions = CustomerFormActions.None)
        }
    }
}

@EasyFactPreviews
@Composable
private fun CustomerFormEmptyPreview() = PreviewHost(CustomerFormUiState())

@EasyFactPreviews
@Composable
private fun CustomerFormFilledPreview() = PreviewHost(previewFilled)

@EasyFactPreviews
@Composable
private fun CustomerFormLookupRunningPreview() = PreviewHost(
    previewFilled.copy(legalName = "", nameSource = NameSource.Empty, lookup = LookupState.Running(PREVIEW_RUC)),
)

@EasyFactPreviews
@Composable
private fun CustomerFormLookupFoundPreview() = PreviewHost(previewFound)

@EasyFactPreviews
@Composable
private fun CustomerFormLookupFoundWithThreeFlagsPreview() = PreviewHost(
    previewFound.copy(
        lookup = LookupState.Found(previewRecord(status = "SUSPENDIDO"), previewDate),
        warnings = listOf(
            TaxpayerWarning.Status("SUSPENDIDO"),
            TaxpayerWarning.Ghost,
            TaxpayerWarning.NonexistentTransactions,
        ),
    ),
)

@EasyFactPreviews
@Composable
private fun CustomerFormLookupOfflineWithStoredWarningPreview() = PreviewHost(
    previewFilled.copy(
        lookup = LookupState.Failed(LookupFailure.OFFLINE),
        warnings = listOf(TaxpayerWarning.Ghost),
        warningsCheckedAt = previewDate,
    ),
)

@EasyFactPreviews
@Composable
private fun CustomerFormLookupOfflinePreview() = PreviewHost(
    previewFilled.copy(lookup = LookupState.Failed(LookupFailure.OFFLINE)),
)

@EasyFactPreviews
@Composable
private fun CustomerFormLookupNoAnswerPreview() = PreviewHost(
    previewFilled.copy(lookup = LookupState.Failed(LookupFailure.NO_ANSWER)),
)

@EasyFactPreviews
@Composable
private fun CustomerFormLookupNotFoundPreview() = PreviewHost(
    previewFilled.copy(lookup = LookupState.Failed(LookupFailure.NOT_FOUND)),
)

@EasyFactPreviews
@Composable
private fun CustomerFormLookupUnexpectedPreview() = PreviewHost(
    previewFilled.copy(lookup = LookupState.Failed(LookupFailure.UNEXPECTED_BODY)),
)

@EasyFactPreviews
@Composable
private fun CustomerFormNameClearedNoticePreview() = PreviewHost(
    previewFilled.copy(legalName = "", nameSource = NameSource.Empty, nameClearedByIdentityChange = true),
)

@EasyFactPreviews
@Composable
private fun CustomerFormNameClearedNoticeWithRequiredErrorPreview() = PreviewHost(
    previewFilled.copy(
        legalName = "",
        nameSource = NameSource.Empty,
        nameClearedByIdentityChange = true,
        errors = mapOf(CustomerField.LEGAL_NAME to CustomerFieldError.Required(CustomerField.LEGAL_NAME)),
    ),
)

@EasyFactPreviews
@Composable
private fun CustomerFormPrefilledNamePreview() = PreviewHost(
    previewFound.copy(nameSource = NameSource.Prefilled("Test Customer S.A.")),
)

@EasyFactPreviews
@Composable
private fun CustomerFormWithErrorsPreview() = PreviewHost(
    CustomerFormUiState(
        identification = "123",
        billingEmail = "customer",
        extraEmails = listOf("not-an-email"),
        errors = mapOf(
            CustomerField.IDENTIFICATION to CustomerFieldError.Identification(IdentificationVerdict.WrongLength(13, 3)),
            CustomerField.LEGAL_NAME to CustomerFieldError.Required(CustomerField.LEGAL_NAME),
            CustomerField.BILLING_EMAIL to CustomerFieldError.Email(CustomerField.BILLING_EMAIL, null, EmailVerdict.Malformed),
        ),
        extraEmailErrors = mapOf(0 to CustomerFieldError.Email(CustomerField.EXTRA_EMAIL, 0, EmailVerdict.Malformed)),
        saveFailed = true,
        dirty = true,
    ),
)

@EasyFactPreviews
@Composable
private fun CustomerFormDuplicatePreview() = PreviewHost(
    previewFilled.copy(duplicate = CustomerSaveError.DuplicateIdentification(archived = false)),
)

@EasyFactPreviews
@Composable
private fun CustomerFormDuplicateArchivedPreview() = PreviewHost(
    previewFilled.copy(duplicate = CustomerSaveError.DuplicateIdentification(archived = true)),
)

@EasyFactPreviews
@Composable
private fun CustomerFormTwoExtraEmailsPreview() = PreviewHost(
    previewFound.copy(extraEmails = listOf("billing@example.com", "accounts@example.com")),
)

@EasyFactPreviews
@Composable
private fun CustomerFormTemplateOverflowPreview() = PreviewHost(
    previewFound.copy(templateOverflow = listOf("Servicios profesionales mensuales", "Servicios por unidad")),
)

@EasyFactPreviews
@Composable
private fun CustomerFormSavingPreview() = PreviewHost(previewFound.copy(saving = true))

@EasyFactPreviews
@Composable
private fun CustomerFormConsumidorFinalPreview() = PreviewHost(
    CustomerFormUiState(
        idType = CustomerIdType.CONSUMIDOR_FINAL,
        identification = "9".repeat(13),
        legalName = "CONSUMIDOR FINAL",
        builtIn = true,
        nameSource = NameSource.Typed,
    ),
)

@EasyFactPreviews
@Composable
private fun CustomerFormConsumidorFinalEmailRequiredPreview() = PreviewHost(
    CustomerFormUiState(
        idType = CustomerIdType.CONSUMIDOR_FINAL,
        identification = "9".repeat(13),
        legalName = "CONSUMIDOR FINAL",
        builtIn = true,
        nameSource = NameSource.Typed,
        errors = mapOf(CustomerField.BILLING_EMAIL to CustomerFieldError.Required(CustomerField.BILLING_EMAIL)),
    ),
)

@EasyFactPreviews
@Composable
private fun CustomerFormLoadFailedPreview() = PreviewHost(CustomerFormUiState(loadFailed = true))
