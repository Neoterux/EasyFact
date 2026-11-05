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

package com.neoterux.easyfact.feature.billingcutoff.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.EasyFactPreviews
import com.neoterux.easyfact.core.ui.EasyFactScreen
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.core.ui.MonthLabel
import com.neoterux.easyfact.core.ui.Notice
import com.neoterux.easyfact.core.ui.NoticeTone
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The test tags of the screen's controls, for the tests that look for them. */
object BillingCutoffTags {
    const val FIELD = "billing-cutoff-field"
    const val EXAMPLE = "billing-cutoff-example"
    const val SAVE = "billing-cutoff-save"
}

private val todayFormat: DateTimeFormatter =
    DateTimeFormatter.ofPattern("d 'de' MMMM 'de' yyyy", Locale.forLanguageTag("es-EC"))

/**
 * Wires [BillingCutoffViewModel] to [BillingCutoffScreen]. [onDone] runs after a day was stored, [onBack] when the
 * user leaves without saving; both pop the screen, so nothing typed is kept (the field is a single number).
 */
@Composable
fun BillingCutoffRoute(onDone: () -> Unit, onBack: () -> Unit, viewModel: BillingCutoffViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val currentOnDone by rememberUpdatedState(onDone)
    LaunchedEffect(viewModel) { viewModel.saved.collect { currentOnDone() } }
    BillingCutoffScreen(
        state = state,
        onDayChange = viewModel::onDayChange,
        onSave = viewModel::save,
        onBack = onBack,
    )
}

/**
 * The cutoff screen (05-UI-SPEC S9, D-02). The visual anchor is the example card: it names today's date and the month
 * the list would show for the day being typed, so the effect of the setting is visible before it is saved. The
 * frame's single scroll container carries everything, so the screen scrolls only when the font is large.
 */
@Composable
fun BillingCutoffScreen(
    state: BillingCutoffUiState,
    onDayChange: (String) -> Unit,
    onSave: () -> Unit,
    onBack: () -> Unit,
) {
    EasyFactScreen(title = stringResource(R.string.billing_cutoff_title), onBack = onBack, scrollable = true) {
        if (!state.loaded) return@EasyFactScreen
        Text(
            text = stringResource(R.string.billing_cutoff_explanation, state.explainedDay),
            style = MaterialTheme.typography.bodyLarge,
        )
        OutlinedTextField(
            value = state.dayText,
            onValueChange = onDayChange,
            label = { Text(text = stringResource(R.string.billing_cutoff_field_label)) },
            supportingText = {
                Text(
                    text = stringResource(
                        if (state.error) R.string.billing_cutoff_error_range else R.string.billing_cutoff_field_help,
                    ),
                )
            },
            isError = state.error,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            textStyle = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.fillMaxWidth().testTag(BillingCutoffTags.FIELD),
        )
        state.exampleMonth?.let { ExampleCard(today = state.today, month = it, modifier = Modifier.testTag(BillingCutoffTags.EXAMPLE)) }
        if (state.saveFailed) {
            Notice(tone = NoticeTone.BLOCKING, text = stringResource(R.string.billing_cutoff_save_failed))
        }
        Button(
            onClick = onSave,
            enabled = !state.saving,
            modifier = Modifier.fillMaxWidth().testTag(BillingCutoffTags.SAVE),
        ) {
            Text(
                stringResource(if (state.saving) R.string.billing_cutoff_saving else R.string.billing_cutoff_save),
            )
        }
    }
}

/** "Hoy es {fecha}: la lista mostrará {Mes año}." as one merged node, so a screen reader reads one sentence. */
@Composable
private fun ExampleCard(today: LocalDate, month: YearMonth, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {},
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.billing_cutoff_example, today.format(todayFormat), MonthLabel.format(month)),
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}

// --- Previews: synthetic dates only, one set of three renderings per meaningful state -------------------------

private val previewToday: LocalDate = LocalDate.of(2026, 11, 5)

private fun previewState(
    dayText: String = "10",
    savedDay: Int = 10,
    exampleMonth: YearMonth? = YearMonth.of(2026, 10),
    error: Boolean = false,
    saving: Boolean = false,
    saveFailed: Boolean = false,
) = BillingCutoffUiState(
    loaded = true,
    dayText = dayText,
    savedDay = savedDay,
    today = previewToday,
    exampleMonth = exampleMonth,
    error = error,
    saving = saving,
    saveFailed = saveFailed,
)

@Composable
private fun PreviewHost(state: BillingCutoffUiState) {
    EasyFactTheme {
        Surface {
            BillingCutoffScreen(state = state, onDayChange = {}, onSave = {}, onBack = {})
        }
    }
}

/** The stored day, 10: on 5 November the list still shows October. */
@EasyFactPreviews
@Composable
private fun BillingCutoffDefaultPreview() = PreviewHost(previewState())

/** A typed value that is not saved yet: day 4 moves the example to November. */
@EasyFactPreviews
@Composable
private fun BillingCutoffTypedValuePreview() = PreviewHost(previewState(dayText = "4", exampleMonth = YearMonth.of(2026, 11)))

/** A day outside 1..28: the field refuses it and the example disappears. */
@EasyFactPreviews
@Composable
private fun BillingCutoffInvalidPreview() = PreviewHost(previewState(dayText = "29", exampleMonth = null, error = true))

/** The day could not be stored: the typed value stays and a blocking notice says so. */
@EasyFactPreviews
@Composable
private fun BillingCutoffSaveFailedPreview() = PreviewHost(previewState(dayText = "15", exampleMonth = YearMonth.of(2026, 10), saveFailed = true))

/** The save is running: the button says so and is disabled. */
@EasyFactPreviews
@Composable
private fun BillingCutoffSavingPreview() = PreviewHost(previewState(dayText = "15", exampleMonth = YearMonth.of(2026, 10), saving = true))
