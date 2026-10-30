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
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.EasyFactScreen
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.core.ui.Notice
import com.neoterux.easyfact.core.ui.NoticeTone
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import com.neoterux.easyfact.invoicing.setup.ExpiryReminder
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Test tags of the certificate overview, for the instrumented tests. */
object CertificateTags {
    const val CHECK_ACCESS = "certificate.checkAccess"
    const val ACCESS_RESULT = "certificate.accessResult"
}

/** What the certificate screen can ask for; each is a function so the screen stays stateless and previewable. */
class CertificateActions(
    val onBack: () -> Unit,
    val onImport: () -> Unit,
    val import: ImportActions,
    val onCheckAccess: () -> Unit = {},
    val onSecretSubmit: (CharArray) -> Unit = {},
    val onSecretCancel: () -> Unit = {},
) {
    companion object {
        val None = CertificateActions(onBack = {}, onImport = {}, import = ImportActions.None)
    }
}

private val certificateDateFormat: DateTimeFormatter =
    DateTimeFormatter.ofPattern("d 'de' MMMM 'de' yyyy", Locale.forLanguageTag("es-EC")).withZone(ExpiryReminder.ZONE)

/** A date for the user, as in "15 de enero de 2026", in the Guayaquil day the expiry count uses. */
internal fun formatCertificateDate(instant: Instant): String = certificateDateFormat.format(instant)

/** Wires [CertificateViewModel] to [CertificateScreen]; [onBack] leaves the screen. */
@Composable
fun CertificateRoute(onBack: () -> Unit, viewModel: CertificateViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val choose = rememberCertificatePicker(viewModel::onFilePicked)
    val inImport = state.import != ImportStep.Idle && state.import != ImportStep.Done
    val back = { if (inImport) viewModel.stepBack() else onBack() }
    BackHandler(enabled = inImport, onBack = back)
    CertificateScreen(
        state = state,
        actions = CertificateActions(
            onBack = back,
            onImport = viewModel::startImport,
            onCheckAccess = { viewModel.checkAccess() },
            onSecretSubmit = viewModel::submitSecret,
            onSecretCancel = viewModel::cancelSecretEntry,
            import = ImportActions(
                onChooseFile = choose,
                onPasswordSubmit = viewModel::onPasswordSubmitted,
                onEntryChosen = viewModel::onEntryChosen,
                onProtectionChosen = viewModel::onProtectionChosen,
                onPinSubmit = viewModel::onPinSubmitted,
                onCancel = viewModel::cancelImport,
            ),
        ),
    )
}

/** The certificate screen: the stored certificate at a glance, or the step of the import the user is on. */
@Composable
fun CertificateScreen(state: CertificateUiState, actions: CertificateActions) {
    EasyFactScreen(title = stringResource(R.string.certificate_title), onBack = actions.onBack) {
        val importing = state.import != ImportStep.Idle && state.import != ImportStep.Done
        when {
            !state.loaded -> Unit
            importing -> ImportStepContent(state = state, actions = actions.import)
            state.overview == null -> EmptyCertificate(onImport = actions.onImport)
            else -> Overview(overview = state.overview, state = state, actions = actions)
        }
    }
    // A dialog is a window of its own, so it sits beside the screen and not inside its one scroll container.
    state.secretRequest?.let { mode ->
        SecretEntry(
            mode = mode,
            purpose = state.secretPurpose,
            checking = state.checking,
            error = state.secretError,
            onSubmit = actions.onSecretSubmit,
            onCancel = actions.onSecretCancel,
        )
    }
}

@Composable
private fun EmptyCertificate(onImport: () -> Unit) {
    Text(
        text = stringResource(R.string.certificate_empty_title),
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.semantics { heading() },
    )
    Text(text = stringResource(R.string.certificate_empty_body), style = MaterialTheme.typography.bodyLarge)
    Button(onClick = onImport, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.certificate_import_action))
    }
}

@Composable
private fun Overview(overview: CertificateOverview, state: CertificateUiState, actions: CertificateActions) {
    val saved = state.import == ImportStep.Done
    Text(text = overview.holderName, style = MaterialTheme.typography.titleLarge)
    Text(
        text = stringResource(R.string.certificate_expires_on, formatCertificateDate(overview.notAfter)),
        style = MaterialTheme.typography.bodyLarge,
    )
    overview.daysLeft?.let { days ->
        Text(
            text = if (days == 0L) {
                stringResource(R.string.certificate_expires_today)
            } else {
                pluralStringResource(R.plurals.certificate_days_left, days.toInt(), days.toInt())
            },
            style = MaterialTheme.typography.bodyLarge,
        )
    }
    overview.mode?.let { mode ->
        Text(
            text = stringResource(R.string.certificate_protected_with, stringResource(modeName(mode))),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    when {
        overview.expired -> Notice(
            NoticeTone.BLOCKING,
            stringResource(R.string.certificate_error_expired, formatCertificateDate(overview.notAfter)),
        )
        overview.notYetValid -> Notice(
            NoticeTone.BLOCKING,
            stringResource(R.string.certificate_error_not_yet_valid, formatCertificateDate(overview.notAfter)),
        )
        overview.needsReentry -> Notice(NoticeTone.ATTENTION, stringResource(R.string.certificate_error_security_changed))
        saved -> Notice(NoticeTone.NEUTRAL, stringResource(R.string.certificate_notice_saved), success = true)
    }
    state.access?.let { AccessNotice(it) }
    Button(
        onClick = actions.onCheckAccess,
        enabled = !state.checking,
        modifier = Modifier.fillMaxWidth().testTag(CertificateTags.CHECK_ACCESS),
    ) {
        Text(stringResource(if (state.checking) R.string.certificate_check_busy else R.string.certificate_check_action))
    }
}

/** The result of the last access check: a neutral line with a check when it worked, a blocking one when it did not. */
@Composable
private fun AccessNotice(message: AccessMessage) {
    val ok = message is AccessMessage.Success
    Notice(
        tone = if (ok) NoticeTone.NEUTRAL else NoticeTone.BLOCKING,
        text = accessMessageText(message),
        success = ok,
        modifier = Modifier.testTag(CertificateTags.ACCESS_RESULT),
    )
}

private fun modeName(mode: ProtectionMode): Int = when (mode) {
    ProtectionMode.DEVICE_CREDENTIAL -> R.string.certificate_mode_device
    ProtectionMode.APP_PIN -> R.string.certificate_mode_pin
    ProtectionMode.ASK_EACH_TIME -> R.string.certificate_mode_ask
}

// --- Previews: synthetic data only, each meaningful state in light, dark and the largest font ----------------

@Preview(name = "light", showBackground = true, heightDp = 640)
@Preview(name = "dark", showBackground = true, heightDp = 640, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "largest font", showBackground = true, heightDp = 1200, fontScale = 2f)
private annotation class CertificatePreviews

private val previewOverview = CertificateOverview(
    holderName = "Test Holder",
    notAfter = Instant.parse("2030-01-15T12:00:00Z"),
    daysLeft = 45,
    reminderTier = 60,
    expired = false,
    notYetValid = false,
    mode = ProtectionMode.DEVICE_CREDENTIAL,
    needsReentry = false,
)

@Composable
private fun ScreenHost(state: CertificateUiState) {
    EasyFactTheme { Surface { CertificateScreen(state = state, actions = CertificateActions.None) } }
}

@CertificatePreviews
@Composable
private fun CertificateEmptyPreview() = ScreenHost(CertificateUiState(loaded = true))

@CertificatePreviews
@Composable
private fun CertificateValidPreview() = ScreenHost(CertificateUiState(loaded = true, overview = previewOverview))

@CertificatePreviews
@Composable
private fun CertificateSavedPreview() = ScreenHost(
    CertificateUiState(loaded = true, overview = previewOverview, import = ImportStep.Done),
)

@CertificatePreviews
@Composable
private fun CertificateLastDayPreview() = ScreenHost(
    CertificateUiState(loaded = true, overview = previewOverview.copy(daysLeft = 0, reminderTier = 7)),
)

@CertificatePreviews
@Composable
private fun CertificateExpiredPreview() = ScreenHost(
    CertificateUiState(
        loaded = true,
        overview = previewOverview.copy(daysLeft = null, reminderTier = null, expired = true, notAfter = Instant.parse("2026-01-15T12:00:00Z")),
    ),
)

@CertificatePreviews
@Composable
private fun CertificateNotYetValidPreview() = ScreenHost(
    CertificateUiState(
        loaded = true,
        overview = previewOverview.copy(daysLeft = null, reminderTier = null, notYetValid = true),
    ),
)

@CertificatePreviews
@Composable
private fun CertificateNeedsPasswordPreview() = ScreenHost(
    CertificateUiState(
        loaded = true,
        overview = previewOverview.copy(mode = null, needsReentry = true),
    ),
)

@CertificatePreviews
@Composable
private fun CertificatePinProtectedPreview() = ScreenHost(
    CertificateUiState(loaded = true, overview = previewOverview.copy(mode = ProtectionMode.APP_PIN, daysLeft = 1)),
)
