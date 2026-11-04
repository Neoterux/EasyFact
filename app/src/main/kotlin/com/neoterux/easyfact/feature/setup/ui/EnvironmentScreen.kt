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

package com.neoterux.easyfact.feature.setup.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.EasyFactScreen
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.core.ui.Notice
import com.neoterux.easyfact.core.ui.NoticeTone
import com.neoterux.easyfact.invoicing.mapping.Environment

/** Wires [EnvironmentViewModel] to [EnvironmentScreen]; [onBack] returns to the hub. */
@Composable
fun EnvironmentRoute(onBack: () -> Unit, viewModel: EnvironmentViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    EnvironmentScreen(state = state, onSelect = { viewModel.select(it) }, onBack = onBack)
}

/**
 * The environment screen (04-UI-SPEC S8, SETUP-11): a radio group with the test environment first and selected and
 * production second, visible but disabled with its note, then the plain statement that test documents have no legal
 * validity and a line that the coloured band at the top shows the active environment.
 *
 * The note under production is information, not a disabled control, so it keeps full contrast; only the radio
 * button takes Material's disabled look. The screen is stateless and adds no scroll container of its own.
 */
@Composable
fun EnvironmentScreen(state: EnvironmentUiState, onSelect: (Environment) -> Unit, onBack: () -> Unit) {
    EasyFactScreen(title = stringResource(R.string.setup_row_environment), onBack = onBack) {
        if (state.options.isEmpty()) return@EasyFactScreen
        Column(modifier = Modifier.selectableGroup()) {
            for (option in state.options) {
                OptionRow(option = option, onSelect = onSelect)
                HorizontalDivider()
            }
        }
        state.legalNote?.let { Notice(NoticeTone.NEUTRAL, stringResource(it)) }
        Text(
            text = stringResource(R.string.environment_screen_band_explanation),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** One option: the whole row selects, the radio button only shows the state. A disabled row cannot be selected. */
@Composable
private fun OptionRow(option: EnvironmentOption, onSelect: (Environment) -> Unit) {
    ListItem(
        headlineContent = { Text(text = stringResource(option.name)) },
        supportingContent = option.note?.let { note -> { Text(text = stringResource(note)) } },
        leadingContent = { RadioButton(selected = option.selected, onClick = null, enabled = option.enabled) },
        modifier = Modifier.selectable(
            selected = option.selected,
            enabled = option.enabled,
            role = Role.RadioButton,
            onClick = { onSelect(option.environment) },
        ),
    )
}

// --- Previews: the real state mapping, synthetic nothing to hide ---------------------------------------------------

@Preview(name = "light", showBackground = true, heightDp = 640)
@Preview(name = "dark", showBackground = true, heightDp = 640, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "largest font", showBackground = true, heightDp = 1400, fontScale = 2f)
private annotation class EnvironmentPreviews

/** The default: Pruebas selected, Producción disabled with its note. */
@EnvironmentPreviews
@Composable
private fun EnvironmentDefaultPreview() {
    EasyFactTheme {
        Surface { EnvironmentScreen(state = environmentUiState(Environment.TEST), onSelect = {}, onBack = {}) }
    }
}
