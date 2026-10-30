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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.core.ui.Notice
import com.neoterux.easyfact.core.ui.NoticeTone
import com.neoterux.easyfact.core.ui.SecretField
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode

/** Test tags of the entry dialog, for the instrumented tests. */
object SecretEntryTags {
    const val FIELD = "secretEntry.field"
    const val CONFIRM = "secretEntry.confirm"
    const val CANCEL = "secretEntry.cancel"
}

/**
 * The dialog that asks for the secret the stored protection needs: the app PIN (digits only, masked, no show toggle)
 * or the certificate password (masked, with a show toggle, never trimmed). It has no scroll region of its own.
 *
 * A dialog is a window of its own that the activity-level secure flag does not cover, so this one asks the platform
 * to keep it out of screenshots, screen recordings and the recents thumbnail with [SecureFlagPolicy.SecureOn]
 * (T-04-45). The typed text is a plain string held only while the dialog is composed and emptied on submit; the
 * caller converts it to a `CharArray` it owns and wipes.
 *
 * [error] is shown inside the dialog, above the actions, and the field is outlined as in error. While [checking] the
 * field and the actions are off and the confirm action reads "Comprobando…". The confirm action stays off until
 * one character is typed.
 */
@Composable
fun SecretEntry(
    mode: ProtectionMode,
    purpose: SecretPurpose,
    checking: Boolean,
    error: AccessMessage?,
    onSubmit: (CharArray) -> Unit,
    onCancel: () -> Unit,
) {
    var typed by remember(mode, purpose) { mutableStateOf("") }
    val pin = mode == ProtectionMode.APP_PIN
    val submit = {
        if (typed.isNotEmpty() && !checking) {
            val chars = typed.toCharArray()
            typed = ""
            onSubmit(chars)
        }
    }
    AlertDialog(
        onDismissRequest = { if (!checking) onCancel() },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(stringResource(if (pin) R.string.secret_entry_title_pin else R.string.secret_entry_title_password)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SecretField(
                    value = typed,
                    onValueChange = { typed = it },
                    label = stringResource(if (pin) R.string.import_pin_label else R.string.import_password_label),
                    modifier = Modifier.testTag(SecretEntryTags.FIELD),
                    isError = error != null,
                    pin = pin,
                    imeAction = ImeAction.Done,
                    onImeAction = { submit() },
                    enabled = !checking,
                )
                if (error != null) Notice(tone = NoticeTone.BLOCKING, text = accessMessageText(error))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, enabled = !checking, modifier = Modifier.testTag(SecretEntryTags.CANCEL)) {
                Text(stringResource(cancelLabel(purpose)))
            }
        },
        confirmButton = {
            TextButton(
                onClick = { submit() },
                enabled = typed.isNotEmpty() && !checking,
                modifier = Modifier.testTag(SecretEntryTags.CONFIRM),
            ) {
                Text(stringResource(if (checking) R.string.certificate_check_busy else confirmLabel(purpose, pin)))
            }
        },
    )
}

private fun cancelLabel(purpose: SecretPurpose): Int = when (purpose) {
    SecretPurpose.CHECK -> R.string.secret_entry_cancel_check
    SecretPurpose.UPGRADE -> R.string.secret_entry_cancel_upgrade
}

private fun confirmLabel(purpose: SecretPurpose, pin: Boolean): Int = when (purpose) {
    SecretPurpose.CHECK -> if (pin) R.string.secret_entry_confirm_pin else R.string.secret_entry_confirm_password
    SecretPurpose.UPGRADE -> R.string.secret_entry_confirm_upgrade
}

/** The sentence for [message]: counts become plurals, so "Le queda 1 intento" and "Espere 1 minuto" read correctly. */
@Composable
internal fun accessMessageText(message: AccessMessage): String = when (message) {
    is AccessMessage.Success -> stringResource(message.id)
    is AccessMessage.Text -> {
        val date = message.date
        if (date == null) stringResource(message.id) else stringResource(message.id, formatCertificateDate(date))
    }
    is AccessMessage.WrongPin -> pluralStringResource(R.plurals.certificate_error_pin_wrong_left, message.attemptsLeft, message.attemptsLeft)
    is AccessMessage.Throttled -> pluralStringResource(R.plurals.certificate_error_pin_throttled_minutes, message.minutes, message.minutes)
}

// --- Previews: synthetic data only, each meaningful state in light, dark and the largest font ---------------------

@Preview(name = "light", showBackground = true, heightDp = 480)
@Preview(name = "dark", showBackground = true, heightDp = 480, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "largest font", showBackground = true, heightDp = 900, fontScale = 2f)
private annotation class SecretEntryPreviews

@Composable
private fun EntryHost(
    mode: ProtectionMode,
    error: AccessMessage? = null,
    purpose: SecretPurpose = SecretPurpose.CHECK,
    checking: Boolean = false,
) {
    EasyFactTheme {
        Surface {
            SecretEntry(mode = mode, purpose = purpose, checking = checking, error = error, onSubmit = {}, onCancel = {})
        }
    }
}

@SecretEntryPreviews
@Composable
private fun SecretEntryPinPreview() = EntryHost(ProtectionMode.APP_PIN)

@SecretEntryPreviews
@Composable
private fun SecretEntryPasswordPreview() = EntryHost(ProtectionMode.ASK_EACH_TIME)

@SecretEntryPreviews
@Composable
private fun SecretEntryWrongPinPreview() = EntryHost(ProtectionMode.APP_PIN, error = AccessMessage.WrongPin(3))

@SecretEntryPreviews
@Composable
private fun SecretEntryThrottledPreview() = EntryHost(ProtectionMode.APP_PIN, error = AccessMessage.Throttled(5))

@SecretEntryPreviews
@Composable
private fun SecretEntryDiscardedPreview() = EntryHost(
    ProtectionMode.APP_PIN,
    error = AccessMessage.Text(R.string.certificate_error_pin_discarded),
)

@SecretEntryPreviews
@Composable
private fun SecretEntryWrongPasswordPreview() = EntryHost(
    ProtectionMode.ASK_EACH_TIME,
    error = AccessMessage.Text(R.string.certificate_error_wrong_password),
)

@SecretEntryPreviews
@Composable
private fun SecretEntryCheckingPreview() = EntryHost(ProtectionMode.APP_PIN, checking = true)

@SecretEntryPreviews
@Composable
private fun SecretEntryUpgradePreview() = EntryHost(ProtectionMode.ASK_EACH_TIME, purpose = SecretPurpose.UPGRADE)
