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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import java.time.Instant

/** What the import steps can ask of the view model; each is a function so the steps stay stateless and previewable. */
class ImportActions(
    val onChooseFile: () -> Unit,
    val onPasswordSubmit: (CharArray) -> Unit,
    val onCancel: () -> Unit,
) {
    companion object {
        val None = ImportActions(onChooseFile = {}, onPasswordSubmit = {}, onCancel = {})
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
    when (state.import) {
        ImportStep.PickFile -> PickFileStep(state, actions)
        ImportStep.EnterPassword -> PasswordStep(state, actions)
        ImportStep.Saving -> SavingStep()
        else -> Unit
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

@Composable
private fun CancelImport(onCancel: () -> Unit) {
    TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.import_cancel))
    }
}

@Composable
private fun PickFileStep(state: CertificateUiState, actions: ImportActions) {
    StepHeader(stringResource(R.string.import_pick_title), stringResource(R.string.import_pick_instruction))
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
    StepHeader(stringResource(R.string.import_password_title), stringResource(R.string.import_password_instruction))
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
    CancelImport(actions.onCancel)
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
private fun SavingPreview() = StepHost(CertificateUiState(loaded = true, import = ImportStep.Saving))
