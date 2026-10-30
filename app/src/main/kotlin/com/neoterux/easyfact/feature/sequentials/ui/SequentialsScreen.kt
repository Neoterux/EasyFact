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

package com.neoterux.easyfact.feature.sequentials.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.EasyFactScreen
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.core.ui.Notice
import com.neoterux.easyfact.core.ui.NoticeTone
import com.neoterux.easyfact.feature.sequentials.domain.CounterSnapshot
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.CounterHealth
import com.neoterux.easyfact.invoicing.setup.CounterKey
import com.neoterux.easyfact.shared.environment.EnvironmentLabels

/** The test tags of the screen's controls, for the tests that look for them. */
object SequentialsTags {
    const val FIELD = "sequentials-field"
    const val PREVIEW = "sequentials-preview"
    const val SAVE = "sequentials-save"
    const val OPEN_ISSUER = "sequentials-open-issuer"
    const val GAP_CHANGE = "sequentials-gap-change"
    const val GAP_CONFIRM = "sequentials-gap-confirm"
}

/** Everything the screen can ask its state holder to do, as plain functions so the screen stays stateless. */
class SequentialsActions(
    val onBack: () -> Unit,
    val onInputChange: (String) -> Unit,
    val onSave: () -> Unit,
    val onConfirmGap: () -> Unit,
    val onCancelGap: () -> Unit,
    val onOpenIssuer: () -> Unit,
) {
    companion object {
        /** Actions that do nothing: previews and tests that only look at the screen. */
        val None = SequentialsActions(
            onBack = {},
            onInputChange = {},
            onSave = {},
            onConfirmGap = {},
            onCancelGap = {},
            onOpenIssuer = {},
        )
    }
}

/** Wires [SequentialsViewModel] to [SequentialsScreen]; [onBack] leaves the screen, [onOpenIssuer] opens the issuer form. */
@Composable
fun SequentialsRoute(onBack: () -> Unit, onOpenIssuer: () -> Unit, viewModel: SequentialsViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    SequentialsScreen(
        state = state,
        actions = SequentialsActions(
            onBack = onBack,
            onInputChange = viewModel::onInput,
            onSave = viewModel::save,
            onConfirmGap = viewModel::confirmGap,
            onCancelGap = viewModel::cancelGap,
            onOpenIssuer = onOpenIssuer,
        ),
    )
}

/**
 * The sequentials screen (04-UI-SPEC S6): the counter in words, the last number used, the next number as a preview, and
 * one button. The preview card is the visual anchor. The frame's single scroll container carries everything, so the
 * screen scrolls only when the font is large; the confirmation dialog holds its text without scrolling.
 */
@Composable
fun SequentialsScreen(state: SequentialsUiState, actions: SequentialsActions) {
    EasyFactScreen(title = stringResource(R.string.sequentials_title), onBack = actions.onBack) {
        val key = state.key
        when {
            !state.loaded -> Unit
            key == null -> NoIssuerContent(onOpenIssuer = actions.onOpenIssuer)
            else -> CounterContent(key = key, state = state, actions = actions)
        }
    }
    val gap = state.gapConfirmation
    if (gap != null) GapDialog(gap = gap, actions = actions)
}

@Composable
private fun ColumnScope.NoIssuerContent(onOpenIssuer: () -> Unit) {
    Notice(tone = NoticeTone.NEUTRAL, text = stringResource(R.string.sequentials_no_issuer))
    Button(onClick = onOpenIssuer, modifier = Modifier.fillMaxWidth().testTag(SequentialsTags.OPEN_ISSUER)) {
        Text(stringResource(R.string.sequentials_open_issuer))
    }
}

@Composable
private fun ColumnScope.CounterContent(key: CounterKey, state: SequentialsUiState, actions: SequentialsActions) {
    Text(
        text = stringResource(
            R.string.sequentials_counter_words,
            key.establishment,
            key.emissionPoint,
            stringResource(EnvironmentLabels.name(key.environment)),
        ),
        style = MaterialTheme.typography.bodyLarge,
    )
    val messageId = state.message
    val messageArg = state.messageArg
    val supporting = when {
        messageId == null -> stringResource(R.string.sequentials_field_help)
        messageArg == null -> stringResource(messageId)
        else -> stringResource(messageId, messageArg)
    }
    OutlinedTextField(
        value = state.input,
        onValueChange = actions.onInputChange,
        label = { Text(text = stringResource(R.string.sequentials_field_label)) },
        supportingText = { Text(text = supporting) },
        isError = messageId != null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        textStyle = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.fillMaxWidth().testTag(SequentialsTags.FIELD),
    )
    state.preview?.let { PreviewCard(it, Modifier.testTag(SequentialsTags.PREVIEW)) }
    val snapshot = state.snapshot
    Text(
        text = if (snapshot == null) {
            stringResource(R.string.sequentials_not_configured)
        } else {
            stringResource(R.string.sequentials_current, snapshot.lastUsed, snapshot.lastUsed + 1)
        },
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(text = stringResource(R.string.sequentials_issuer_note), style = MaterialTheme.typography.bodyMedium)
    state.failure?.let { Notice(tone = NoticeTone.BLOCKING, text = stringResource(it)) }
    if (state.saved) {
        Notice(tone = NoticeTone.NEUTRAL, text = stringResource(R.string.sequentials_saved), success = true)
    }
    Button(
        onClick = actions.onSave,
        enabled = !state.saving,
        modifier = Modifier.fillMaxWidth().testTag(SequentialsTags.SAVE),
    ) {
        Text(stringResource(R.string.sequentials_save))
    }
}

/**
 * "Su próxima factura será" over the number the next invoice will carry; merged so a screen reader reads one sentence.
 * Shared with the counter confirmation screen, which shows the same preview for the number the user typed.
 */
@Composable
internal fun PreviewCard(preview: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {},
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(text = stringResource(R.string.sequentials_preview_label), style = MaterialTheme.typography.bodyMedium)
            Text(text = preview, style = MaterialTheme.typography.titleLarge)
        }
    }
}

/**
 * Asks before a raise leaves numbers unused for good. Dismissing it, by the back gesture or outside the dialog, is the
 * same as [SequentialsActions.onCancelGap]: nothing is written until the confirm action is chosen.
 */
@Composable
private fun GapDialog(gap: Long, actions: SequentialsActions) {
    val count = gap.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    AlertDialog(
        onDismissRequest = actions.onCancelGap,
        title = { Text(text = stringResource(R.string.sequentials_gap_title)) },
        text = { Text(text = pluralStringResource(R.plurals.sequentials_gap_body, count, count)) },
        dismissButton = {
            TextButton(onClick = actions.onCancelGap, modifier = Modifier.testTag(SequentialsTags.GAP_CHANGE)) {
                Text(stringResource(R.string.sequentials_gap_change))
            }
        },
        confirmButton = {
            TextButton(onClick = actions.onConfirmGap, modifier = Modifier.testTag(SequentialsTags.GAP_CONFIRM)) {
                Text(stringResource(R.string.sequentials_gap_confirm, count))
            }
        },
    )
}

// --- Previews: synthetic data only, one set of three renderings per meaningful state ---------------------------

@Preview(name = "light", showBackground = true, heightDp = 760)
@Preview(name = "dark", showBackground = true, heightDp = 760, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "largest font", showBackground = true, heightDp = 1400, fontScale = 2f)
private annotation class SequentialsPreviews

private val previewKey = CounterKey(Environment.TEST, CounterKey.FACTURA, "001", "001")

private fun configured(lastUsed: Long, maxIssued: Long = 0L) = CounterSnapshot(
    lastUsed = lastUsed,
    maxIssued = maxIssued,
    hasLedgerRows = maxIssued > 0,
    health = CounterHealth.OK,
)

private val previewEmpty = SequentialsUiState(loaded = true, key = previewKey)

@Composable
private fun PreviewHost(state: SequentialsUiState) {
    EasyFactTheme {
        Surface {
            SequentialsScreen(state = state, actions = SequentialsActions.None)
        }
    }
}

@SequentialsPreviews
@Composable
private fun SequentialsNoIssuerPreview() = PreviewHost(SequentialsUiState(loaded = true))

@SequentialsPreviews
@Composable
private fun SequentialsEmptyFieldPreview() = PreviewHost(previewEmpty)

@SequentialsPreviews
@Composable
private fun SequentialsValidPreviewPreview() = PreviewHost(
    previewEmpty.copy(input = "123", preview = "001-001-000000124", snapshot = configured(lastUsed = 100)),
)

@SequentialsPreviews
@Composable
private fun SequentialsInvalidInputPreview() = PreviewHost(
    previewEmpty.copy(input = "12a", message = R.string.sequentials_error_not_digits),
)

@SequentialsPreviews
@Composable
private fun SequentialsBelowIssuedPreview() = PreviewHost(
    previewEmpty.copy(
        input = "9",
        message = R.string.sequentials_error_below_issued,
        messageArg = 10,
        snapshot = configured(lastUsed = 10, maxIssued = 10),
    ),
)

@SequentialsPreviews
@Composable
private fun SequentialsGapDialogPreview() = PreviewHost(
    previewEmpty.copy(
        input = "15",
        preview = "001-001-000000016",
        snapshot = configured(lastUsed = 10, maxIssued = 10),
        gapConfirmation = 5,
    ),
)

@SequentialsPreviews
@Composable
private fun SequentialsSavedPreview() = PreviewHost(
    previewEmpty.copy(
        input = "123",
        preview = "001-001-000000124",
        snapshot = configured(lastUsed = 123),
        saved = true,
    ),
)

@SequentialsPreviews
@Composable
private fun SequentialsSaveFailedPreview() = PreviewHost(
    previewEmpty.copy(
        input = "123",
        preview = "001-001-000000124",
        failure = R.string.sequentials_error_rolled_back,
    ),
)
