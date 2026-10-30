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
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.CounterConfirmationKey
import com.neoterux.easyfact.core.ui.EasyFactScreen
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.core.ui.Notice
import com.neoterux.easyfact.core.ui.NoticeTone
import com.neoterux.easyfact.feature.sequentials.domain.CorrectionMode
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.CounterKey

/** The heading of the confirmation screen for [mode]. */
@StringRes
internal fun counterConfirmationTitle(mode: CorrectionMode): Int = when (mode) {
    CorrectionMode.CONFLICT -> R.string.counter_confirmation_conflict_title
    CorrectionMode.DISCREPANCY -> R.string.counter_confirmation_discrepancy_title
}

/** The plain-words reason the number is in doubt, for [mode]. */
@StringRes
internal fun counterConfirmationExplanation(mode: CorrectionMode): Int = when (mode) {
    CorrectionMode.CONFLICT -> R.string.counter_confirmation_conflict_body
    CorrectionMode.DISCREPANCY -> R.string.counter_confirmation_discrepancy_body
}

/** The test tags of the screen's controls, for the tests that look for them. */
object CounterConfirmationTags {
    const val KNOWN = "counter-confirmation-known"
    const val FIELD = "counter-confirmation-field"
    const val PREVIEW = "counter-confirmation-preview"
    const val CONFIRM = "counter-confirmation-confirm"
    const val LEAVE = "counter-confirmation-leave"
}

/**
 * Everything the screen can ask its state holder to do, as plain functions so the screen stays stateless.
 * [onBack] is both the bar's back arrow and Dejar sin cambios: neither confirms, saves or applies a default.
 */
class CounterConfirmationActions(
    val onBack: () -> Unit,
    val onInputChange: (String) -> Unit,
    val onConfirm: () -> Unit,
) {
    companion object {
        /** Actions that do nothing: previews and tests that only look at the screen. */
        val None = CounterConfirmationActions(onBack = {}, onInputChange = {}, onConfirm = {})
    }
}

/** Wires [CounterConfirmationViewModel] for the counter [target] carries to [CounterConfirmationScreen]; [onBack] leaves the screen. */
@Composable
fun CounterConfirmationRoute(
    target: CounterConfirmationKey,
    onBack: () -> Unit,
    viewModel: CounterConfirmationViewModel =
        hiltViewModel<CounterConfirmationViewModel, CounterConfirmationViewModel.Factory>(
            creationCallback = { factory -> factory.create(target) },
        ),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(state.done) {
        if (state.done) onBack()
    }
    CounterConfirmationScreen(
        state = state,
        actions = CounterConfirmationActions(
            onBack = onBack,
            onInputChange = viewModel::onInput,
            onConfirm = viewModel::confirm,
        ),
    )
}

/**
 * The counter confirmation screen (04-UI-SPEC S7), for both reasons a number is in doubt: why, the highest number
 * known, a field for the number to continue from, the invoice number it would give, and two buttons.
 *
 * The field starts empty and the highest known number is only shown, so no number is ever offered as a default.
 * Confirmar número is disabled until a number the rule can accept is typed; Dejar sin cambios and the bar's back
 * leave the counter untouched and still blocked. The frame's single scroll container carries everything, so the
 * screen scrolls only when the font is large.
 */
@Composable
fun CounterConfirmationScreen(state: CounterConfirmationUiState, actions: CounterConfirmationActions) {
    EasyFactScreen(title = stringResource(R.string.counter_confirmation_title), onBack = actions.onBack) {
        Text(
            text = stringResource(counterConfirmationTitle(state.mode)),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(counterConfirmationExplanation(state.mode)),
            style = MaterialTheme.typography.bodyLarge,
        )
        Card(modifier = Modifier.fillMaxWidth().testTag(CounterConfirmationTags.KNOWN)) {
            Text(
                text = stringResource(R.string.counter_confirmation_known, state.highestKnownText),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(16.dp),
            )
        }
        val messageId = state.message
        val messageArg = state.messageArg
        val supporting = when {
            messageId == null -> stringResource(R.string.counter_confirmation_field_help)
            messageArg == null -> stringResource(messageId)
            else -> stringResource(messageId, messageArg)
        }
        OutlinedTextField(
            value = state.input,
            onValueChange = actions.onInputChange,
            label = { Text(text = stringResource(R.string.counter_confirmation_field_label)) },
            supportingText = { Text(text = supporting) },
            isError = messageId != null,
            singleLine = true,
            enabled = !state.saving,
            // Done only closes the keyboard: confirming is always the explicit button.
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            textStyle = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.fillMaxWidth().testTag(CounterConfirmationTags.FIELD),
        )
        state.preview?.let { PreviewCard(it, Modifier.testTag(CounterConfirmationTags.PREVIEW)) }
        Text(text = stringResource(R.string.counter_confirmation_blocked_note), style = MaterialTheme.typography.bodyMedium)
        state.failure?.let { Notice(tone = NoticeTone.BLOCKING, text = stringResource(it)) }
        Button(
            onClick = actions.onConfirm,
            enabled = state.canConfirm,
            modifier = Modifier.fillMaxWidth().testTag(CounterConfirmationTags.CONFIRM),
        ) {
            Text(stringResource(if (state.saving) R.string.counter_confirmation_saving else R.string.counter_confirmation_confirm))
        }
        OutlinedButton(
            onClick = actions.onBack,
            enabled = !state.saving,
            modifier = Modifier.fillMaxWidth().testTag(CounterConfirmationTags.LEAVE),
        ) {
            Text(stringResource(R.string.counter_confirmation_leave))
        }
    }
}

// --- Previews: synthetic data only, one set of three renderings per meaningful state ---------------------------

@Preview(name = "light", showBackground = true, heightDp = 900)
@Preview(name = "dark", showBackground = true, heightDp = 900, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "largest font", showBackground = true, heightDp = 1800, fontScale = 2f)
private annotation class CounterConfirmationPreviews

private val previewKey = CounterKey(Environment.TEST, CounterKey.FACTURA, "001", "002")

private fun previewState(mode: CorrectionMode = CorrectionMode.DISCREPANCY) =
    CounterConfirmationUiState(mode = mode, key = previewKey, highestKnown = 10)

@Composable
private fun PreviewHost(state: CounterConfirmationUiState) {
    EasyFactTheme {
        Surface {
            CounterConfirmationScreen(state = state, actions = CounterConfirmationActions.None)
        }
    }
}

@CounterConfirmationPreviews
@Composable
private fun CounterConfirmationDiscrepancyPreview() = PreviewHost(previewState())

@CounterConfirmationPreviews
@Composable
private fun CounterConfirmationConflictPreview() = PreviewHost(previewState(CorrectionMode.CONFLICT))

@CounterConfirmationPreviews
@Composable
private fun CounterConfirmationTypedPreview() = PreviewHost(previewState().copy(input = "11", preview = "001-002-000000011"))

@CounterConfirmationPreviews
@Composable
private fun CounterConfirmationAtOrBelowPreview() = PreviewHost(
    previewState().copy(input = "10", message = R.string.counter_confirmation_error_at_or_below, messageArg = 10),
)

@CounterConfirmationPreviews
@Composable
private fun CounterConfirmationSavingPreview() = PreviewHost(
    previewState().copy(input = "11", preview = "001-002-000000011", saving = true),
)

@CounterConfirmationPreviews
@Composable
private fun CounterConfirmationFailurePreview() = PreviewHost(
    previewState().copy(input = "11", preview = "001-002-000000011", failure = R.string.sequentials_error_rolled_back),
)
