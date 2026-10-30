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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.lifecycle.compose.LifecycleResumeEffect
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
    const val REENTER = "certificate.reenter"
    const val UPGRADE = "certificate.upgrade"
    const val RENEW = "certificate.renew"
    const val REMOVE = "certificate.remove"
    const val REMOVE_CONFIRM = "certificate.removeConfirm"
    const val REMOVE_KEEP = "certificate.removeKeep"
}

/** What the certificate screen can ask for; each is a function so the screen stays stateless and previewable. */
class CertificateActions(
    val onBack: () -> Unit,
    val onImport: () -> Unit,
    val import: ImportActions,
    val onCheckAccess: () -> Unit = {},
    val onSecretSubmit: (CharArray) -> Unit = {},
    val onSecretCancel: () -> Unit = {},
    val onRenew: () -> Unit = {},
    val onReenter: () -> Unit = {},
    val onUpgrade: () -> Unit = {},
    val onRemove: () -> Unit = {},
    val onConfirmRemove: () -> Unit = {},
    val onCancelRemove: () -> Unit = {},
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
    // Each time the screen comes back to the front: look for a lost key, and read the date and the lock screen again.
    LifecycleResumeEffect(Unit) {
        viewModel.onResume()
        onPauseOrDispose {}
    }
    CertificateScreen(
        state = state,
        actions = CertificateActions(
            onBack = back,
            onImport = viewModel::startImport,
            onCheckAccess = { viewModel.checkAccess() },
            onSecretSubmit = viewModel::submitSecret,
            onSecretCancel = viewModel::cancelSecretEntry,
            onRenew = viewModel::renew,
            onReenter = viewModel::startReentry,
            onUpgrade = { viewModel.upgradeToScreenLock() },
            onRemove = viewModel::requestRemove,
            onConfirmRemove = viewModel::confirmRemove,
            onCancelRemove = viewModel::cancelRemove,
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
    if (state.confirmingRemove) {
        RemoveDialog(onConfirm = actions.onConfirmRemove, onCancel = actions.onCancelRemove)
    }
}

/** Two steps, as the threat model requires: the button asks, this dialog confirms and says what stays (D-18). */
@Composable
private fun RemoveDialog(onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.certificate_remove_title)) },
        text = { Text(stringResource(R.string.certificate_remove_body)) },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag(CertificateTags.REMOVE_KEEP)) {
                Text(stringResource(R.string.certificate_remove_keep))
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.testTag(CertificateTags.REMOVE_CONFIRM),
            ) {
                Text(stringResource(R.string.certificate_remove_action))
            }
        },
    )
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
    val pinDiscarded = (state.access as? AccessMessage.Text)?.id == R.string.certificate_error_pin_discarded
    val upgradeOffer = state.canUpgrade && !overview.needsReentry
    // One condition notice, the most pressing first (04-UI-SPEC S3). A discarded PIN is explained by the result below.
    when {
        overview.expired -> Notice(
            NoticeTone.BLOCKING,
            stringResource(R.string.certificate_error_expired, formatCertificateDate(overview.notAfter)),
        )
        overview.notYetValid -> Notice(
            NoticeTone.BLOCKING,
            stringResource(R.string.certificate_error_not_yet_valid, formatCertificateDate(overview.notAfter)),
        )
        overview.needsReentry && pinDiscarded -> Unit
        overview.needsReentry -> Notice(NoticeTone.ATTENTION, stringResource(R.string.certificate_error_security_changed))
        overview.reminderTier != null && overview.daysLeft != null ->
            Notice(NoticeTone.ATTENTION, reminderText(overview.reminderTier, overview.daysLeft.toInt()))
        upgradeOffer -> Notice(
            NoticeTone.ATTENTION,
            stringResource(
                if (overview.mode == ProtectionMode.ASK_EACH_TIME) R.string.certificate_notice_upgrade_ask else R.string.certificate_notice_upgrade_pin,
            ),
        )
        saved -> Notice(NoticeTone.NEUTRAL, stringResource(R.string.certificate_notice_saved), success = true)
    }
    state.access?.let { AccessNotice(it) }
    LifecycleActions(overview = overview, state = state, actions = actions, upgradeOffer = upgradeOffer)
}

/** A reminder is a warning at every tier; at 14 and 7 days the urgency is in the words, not in the error colour (D-02). */
@Composable
private fun reminderText(tier: Int, daysLeft: Int): String = when {
    tier <= URGENT_TIER_DAYS && daysLeft == 0 -> stringResource(R.string.certificate_notice_expiring_today)
    tier <= URGENT_TIER_DAYS -> pluralStringResource(R.plurals.certificate_notice_expiring_urgent, daysLeft, daysLeft)
    else -> pluralStringResource(R.plurals.certificate_notice_expiring, daysLeft, daysLeft)
}

private const val URGENT_TIER_DAYS = 14

/**
 * The actions, shown only when they apply: the primary one is "Comprobar acceso", or "Volver a escribir la
 * contraseña" when the password is needed again; the others are outlined; removing is last, in the error colour,
 * and set apart. All are off while something runs.
 */
@Composable
private fun LifecycleActions(overview: CertificateOverview, state: CertificateUiState, actions: CertificateActions, upgradeOffer: Boolean) {
    val idle = !state.checking
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (overview.needsReentry) {
            Button(onClick = actions.onReenter, enabled = idle, modifier = Modifier.fillMaxWidth().testTag(CertificateTags.REENTER)) {
                Text(stringResource(R.string.certificate_reenter_action))
            }
        } else {
            Button(
                onClick = actions.onCheckAccess,
                enabled = idle,
                modifier = Modifier.fillMaxWidth().testTag(CertificateTags.CHECK_ACCESS),
            ) {
                Text(stringResource(if (state.checking) R.string.certificate_check_busy else R.string.certificate_check_action))
            }
        }
        if (upgradeOffer) {
            OutlinedButton(onClick = actions.onUpgrade, enabled = idle, modifier = Modifier.fillMaxWidth().testTag(CertificateTags.UPGRADE)) {
                Text(stringResource(R.string.certificate_upgrade_action))
            }
        }
        OutlinedButton(onClick = actions.onRenew, enabled = idle, modifier = Modifier.fillMaxWidth().testTag(CertificateTags.RENEW)) {
            Text(stringResource(R.string.certificate_renew_action))
        }
    }
    Spacer(modifier = Modifier.height(12.dp))
    TextButton(
        onClick = actions.onRemove,
        enabled = idle,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        modifier = Modifier.fillMaxWidth().testTag(CertificateTags.REMOVE),
    ) {
        Text(stringResource(R.string.certificate_remove_action))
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
    daysLeft = 400,
    reminderTier = null,
    expired = false,
    notYetValid = false,
    mode = ProtectionMode.DEVICE_CREDENTIAL,
    needsReentry = false,
)

@Composable
private fun ScreenHost(state: CertificateUiState) {
    EasyFactTheme { Surface { CertificateScreen(state = state, actions = CertificateActions.None) } }
}

private fun populated(overview: CertificateOverview = previewOverview) = CertificateUiState(loaded = true, overview = overview)

@CertificatePreviews
@Composable
private fun CertificateEmptyPreview() = ScreenHost(CertificateUiState(loaded = true))

@CertificatePreviews
@Composable
private fun CertificateValidPreview() = ScreenHost(populated())

@CertificatePreviews
@Composable
private fun CertificateSavedPreview() = ScreenHost(populated().copy(import = ImportStep.Done))

@CertificatePreviews
@Composable
private fun CertificateFortyFiveDaysPreview() = ScreenHost(populated(previewOverview.copy(daysLeft = 45, reminderTier = 60)))

@CertificatePreviews
@Composable
private fun CertificateSevenDaysPreview() = ScreenHost(populated(previewOverview.copy(daysLeft = 7, reminderTier = 7)))

@CertificatePreviews
@Composable
private fun CertificateLastDayPreview() = ScreenHost(populated(previewOverview.copy(daysLeft = 0, reminderTier = 7)))

@CertificatePreviews
@Composable
private fun CertificateExpiredPreview() = ScreenHost(
    populated(previewOverview.copy(daysLeft = null, expired = true, notAfter = Instant.parse("2026-01-15T12:00:00Z"))),
)

@CertificatePreviews
@Composable
private fun CertificateNotYetValidPreview() = ScreenHost(populated(previewOverview.copy(daysLeft = null, notYetValid = true)))

@CertificatePreviews
@Composable
private fun CertificateNeedsPasswordPreview() = ScreenHost(populated(previewOverview.copy(mode = null, needsReentry = true)))

@CertificatePreviews
@Composable
private fun CertificatePinDiscardedPreview() = ScreenHost(
    populated(previewOverview.copy(mode = null, needsReentry = true))
        .copy(access = AccessMessage.Text(R.string.certificate_error_pin_discarded)),
)

@CertificatePreviews
@Composable
private fun CertificateUpgradeOfferedPreview() = ScreenHost(
    populated(previewOverview.copy(mode = ProtectionMode.APP_PIN)).copy(canUpgrade = true),
)

@CertificatePreviews
@Composable
private fun CertificateUpgradeOfferedAskPreview() = ScreenHost(
    populated(previewOverview.copy(mode = ProtectionMode.ASK_EACH_TIME)).copy(canUpgrade = true),
)

@CertificatePreviews
@Composable
private fun CertificateCheckingPreview() = ScreenHost(populated().copy(checking = true))

@CertificatePreviews
@Composable
private fun CertificateAccessOkPreview() = ScreenHost(populated().copy(access = AccessMessage.Success()))

@CertificatePreviews
@Composable
private fun CertificateAccessFailedPreview() = ScreenHost(
    populated().copy(access = AccessMessage.Text(R.string.certificate_error_prompt_cancelled)),
)

@CertificatePreviews
@Composable
private fun CertificateRemoveConfirmationPreview() = ScreenHost(populated().copy(confirmingRemove = true))

@CertificatePreviews
@Composable
private fun CertificatePinProtectedPreview() = ScreenHost(populated(previewOverview.copy(mode = ProtectionMode.APP_PIN, daysLeft = 1, reminderTier = 7)))
