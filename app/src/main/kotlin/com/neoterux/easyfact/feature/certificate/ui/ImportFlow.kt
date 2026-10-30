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

package com.neoterux.easyfact.feature.certificate.ui

import android.content.res.Configuration
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.core.ui.Notice
import com.neoterux.easyfact.core.ui.NoticeTone
import com.neoterux.easyfact.core.ui.SecretField
import com.neoterux.easyfact.core.ui.SecureWindowEffect
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import java.time.Instant

/** What the import steps can ask of the view model; each is a function so the steps stay stateless and previewable. */
class ImportActions(
    val onChooseFile: () -> Unit,
    val onPasswordSubmit: (CharArray) -> Unit,
    val onEntryChosen: (Int) -> Unit,
    val onProtectionChosen: (ProtectionMode) -> Unit,
    val onPinSubmit: (CharArray, CharArray) -> Unit,
    val onCancel: () -> Unit,
) {
    companion object {
        val None = ImportActions(
            onChooseFile = {},
            onPasswordSubmit = {},
            onEntryChosen = {},
            onProtectionChosen = {},
            onPinSubmit = { _, _ -> },
            onCancel = {},
        )
    }
}

/**
 * Opens the system file picker for any file type and reports the chosen document's address. The type filter is
 * the wildcard because file managers label a `.p12` file differently (research A2); the picker grants read access to
 * the one document, so the app asks for no storage permission. A cancelled picker reports nothing.
 */
@Composable
fun rememberCertificatePicker(onPicked: (String) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onPicked(uri.toString())
    }
    return { launcher.launch(arrayOf("*/*")) }
}

/** The failure to show above the current step, in the blocking tone, or nothing. */
@Composable
internal fun MessageNotice(state: CertificateUiState) {
    val message = state.message ?: return
    val date = state.messageDate
    val text = if (date == null) stringResource(message) else stringResource(message, formatCertificateDate(date))
    Notice(tone = NoticeTone.BLOCKING, text = text)
}

/** The step the import is on. A step that does not apply to this file or phone is never drawn. */
@Composable
fun ColumnScope.ImportStepContent(state: CertificateUiState, actions: ImportActions) {
    val reentering = state.purpose == FlowPurpose.REENTER
    when (val step = state.import) {
        ImportStep.Idle, ImportStep.Done -> Unit
        ImportStep.PickFile -> PickFileStep(state, actions)
        ImportStep.EnterPassword -> PasswordStep(state, actions)
        is ImportStep.ChooseEntry -> ChooseEntryStep(step.options, actions)
        is ImportStep.ChooseProtection -> ChooseProtectionStep(step.modes, actions, reentering)
        ImportStep.SetPin -> SetPinStep(state, actions)
        ImportStep.Saving -> SavingStep()
    }
}

@Composable
private fun StepHeader(title: String, instruction: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.semantics { heading() },
    )
    Text(text = instruction, style = MaterialTheme.typography.bodyLarge)
}

/** The way out of a step: "Cancelar importación" while importing or renewing, "Volver sin cambios" while typing the password again. */
@Composable
private fun CancelImport(onCancel: () -> Unit, reentering: Boolean = false) {
    TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(if (reentering) R.string.reenter_cancel else R.string.import_cancel))
    }
}

@Composable
private fun PickFileStep(state: CertificateUiState, actions: ImportActions) {
    StepHeader(stringResource(R.string.import_pick_title), stringResource(R.string.import_pick_instruction))
    if (state.purpose == FlowPurpose.RENEW) {
        Text(text = stringResource(R.string.import_renew_note), style = MaterialTheme.typography.bodyLarge)
    }
    MessageNotice(state)
    Button(onClick = actions.onChooseFile, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.import_pick_action))
    }
    CancelImport(actions.onCancel)
}

@Composable
private fun PasswordStep(state: CertificateUiState, actions: ImportActions) {
    SecureWindowEffect()
    var typed by remember { mutableStateOf("") }
    val submit = {
        if (typed.isNotEmpty()) {
            val chars = typed.toCharArray()
            typed = ""
            actions.onPasswordSubmit(chars)
        }
    }
    val reentering = state.purpose == FlowPurpose.REENTER
    StepHeader(
        stringResource(R.string.import_password_title),
        stringResource(if (reentering) R.string.reenter_password_instruction else R.string.import_password_instruction),
    )
    MessageNotice(state)
    SecretField(
        value = typed,
        onValueChange = { typed = it },
        label = stringResource(R.string.import_password_label),
        supportingText = stringResource(R.string.import_password_help),
        imeAction = ImeAction.Done,
        onImeAction = { submit() },
    )
    Button(onClick = { submit() }, enabled = typed.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.import_password_action))
    }
    CancelImport(actions.onCancel, reentering)
}

/** One large card per usable entry: the holder and the expiry, never the file's own entry name (D-14, SETUP-06). */
@Composable
private fun ChooseEntryStep(options: List<EntryOption>, actions: ImportActions) {
    StepHeader(stringResource(R.string.import_entry_title), stringResource(R.string.import_entry_instruction))
    for (option in options) {
        Card(onClick = { actions.onEntryChosen(option.id) }, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(text = option.holderName, style = MaterialTheme.typography.titleLarge)
                Text(
                    text = stringResource(R.string.certificate_expires_on, formatCertificateDate(option.notAfter)),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
    CancelImport(actions.onCancel)
}

/**
 * For a phone without a screen lock: the app PIN or typing the password every time. The note recommends adding a
 * screen lock, and never says a fingerprint protects the certificate now (SETUP-08, D-09).
 */
@Composable
private fun ChooseProtectionStep(modes: List<ProtectionMode>, actions: ImportActions, reentering: Boolean) {
    var selected by remember { mutableStateOf<ProtectionMode?>(null) }
    StepHeader(stringResource(R.string.import_protection_title), stringResource(R.string.import_protection_instruction))
    Column(modifier = Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (mode in modes) {
            ProtectionCard(
                text = stringResource(protectionLabel(mode)),
                selected = mode == selected,
                onSelect = { selected = mode },
            )
        }
    }
    Notice(tone = NoticeTone.ATTENTION, text = stringResource(R.string.import_protection_recommendation))
    Button(
        onClick = { selected?.let(actions.onProtectionChosen) },
        enabled = selected != null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.import_protection_action))
    }
    CancelImport(actions.onCancel, reentering)
}

@Composable
private fun ProtectionCard(text: String, selected: Boolean, onSelect: () -> Unit) {
    val border = if (selected) {
        BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton),
        border = border,
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = null)
            Text(text = text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        }
    }
}

private fun protectionLabel(mode: ProtectionMode): Int = when (mode) {
    ProtectionMode.APP_PIN -> R.string.import_protection_pin
    ProtectionMode.ASK_EACH_TIME -> R.string.import_protection_ask
    ProtectionMode.DEVICE_CREDENTIAL -> R.string.certificate_mode_device
}

/** The PIN typed twice. Too short and mismatch are field errors; the numbers are masked and there is no show toggle. */
@Composable
private fun SetPinStep(state: CertificateUiState, actions: ImportActions) {
    SecureWindowEffect()
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    val submit = {
        if (first.isNotEmpty() && second.isNotEmpty()) {
            val one = first.toCharArray()
            val two = second.toCharArray()
            first = ""
            second = ""
            actions.onPinSubmit(one, two)
        }
    }
    val error = state.message?.let { stringResource(it) }
    StepHeader(stringResource(R.string.import_pin_title), stringResource(R.string.import_pin_instruction))
    SecretField(
        value = first,
        onValueChange = { first = it },
        label = stringResource(R.string.import_pin_label),
        supportingText = stringResource(R.string.import_pin_help),
        pin = true,
        imeAction = ImeAction.Next,
    )
    SecretField(
        value = second,
        onValueChange = { second = it },
        label = stringResource(R.string.import_pin_repeat_label),
        supportingText = error,
        isError = error != null,
        pin = true,
        imeAction = ImeAction.Done,
        onImeAction = { submit() },
    )
    Button(
        onClick = { submit() },
        enabled = first.isNotEmpty() && second.isNotEmpty(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.import_pin_action))
    }
    CancelImport(actions.onCancel, state.purpose == FlowPurpose.REENTER)
}

@Composable
private fun SavingStep() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator()
        Text(text = stringResource(R.string.import_saving), style = MaterialTheme.typography.bodyLarge)
    }
}

// --- Previews: synthetic data only, each meaningful step in light, dark and the largest font ------------------

@Preview(name = "light", showBackground = true, heightDp = 560)
@Preview(name = "dark", showBackground = true, heightDp = 560, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "largest font", showBackground = true, heightDp = 1100, fontScale = 2f)
private annotation class ImportPreviews

@Composable
private fun StepHost(state: CertificateUiState) {
    EasyFactTheme {
        Surface {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ImportStepContent(state = state, actions = ImportActions.None)
            }
        }
    }
}

@ImportPreviews
@Composable
private fun PickFilePreview() = StepHost(CertificateUiState(loaded = true, import = ImportStep.PickFile))

@ImportPreviews
@Composable
private fun PickFileTooLargePreview() = StepHost(
    CertificateUiState(loaded = true, import = ImportStep.PickFile, message = R.string.certificate_error_too_large),
)

@ImportPreviews
@Composable
private fun PickFileRenewPreview() = StepHost(
    CertificateUiState(loaded = true, import = ImportStep.PickFile, purpose = FlowPurpose.RENEW),
)

@ImportPreviews
@Composable
private fun PasswordReentryPreview() = StepHost(
    CertificateUiState(loaded = true, import = ImportStep.EnterPassword, purpose = FlowPurpose.REENTER),
)

@ImportPreviews
@Composable
private fun PasswordPreview() = StepHost(CertificateUiState(loaded = true, import = ImportStep.EnterPassword))

@ImportPreviews
@Composable
private fun PasswordWrongPreview() = StepHost(
    CertificateUiState(loaded = true, import = ImportStep.EnterPassword, message = R.string.certificate_error_wrong_password),
)

@ImportPreviews
@Composable
private fun PasswordExpiredPreview() = StepHost(
    CertificateUiState(
        loaded = true,
        import = ImportStep.EnterPassword,
        message = R.string.certificate_error_expired,
        messageDate = Instant.parse("2026-01-15T12:00:00Z"),
    ),
)

@ImportPreviews
@Composable
private fun ChooseEntryPreview() = StepHost(
    CertificateUiState(
        loaded = true,
        import = ImportStep.ChooseEntry(
            listOf(
                EntryOption(0, "Test Holder", Instant.parse("2030-01-15T12:00:00Z")),
                EntryOption(1, "Test Holder With A Very Long Name That Needs To Wrap Onto Several Lines S.A.", Instant.parse("2028-06-30T12:00:00Z")),
            ),
        ),
    ),
)

@ImportPreviews
@Composable
private fun ChooseProtectionPreview() = StepHost(
    CertificateUiState(
        loaded = true,
        import = ImportStep.ChooseProtection(listOf(ProtectionMode.APP_PIN, ProtectionMode.ASK_EACH_TIME)),
    ),
)

@ImportPreviews
@Composable
private fun SetPinPreview() = StepHost(CertificateUiState(loaded = true, import = ImportStep.SetPin))

@ImportPreviews
@Composable
private fun SetPinMismatchPreview() = StepHost(
    CertificateUiState(loaded = true, import = ImportStep.SetPin, message = R.string.certificate_error_pin_mismatch),
)

@ImportPreviews
@Composable
private fun SetPinTooShortPreview() = StepHost(
    CertificateUiState(loaded = true, import = ImportStep.SetPin, message = R.string.certificate_error_pin_too_short),
)

@ImportPreviews
@Composable
private fun SavingPreview() = StepHost(CertificateUiState(loaded = true, import = ImportStep.Saving))
