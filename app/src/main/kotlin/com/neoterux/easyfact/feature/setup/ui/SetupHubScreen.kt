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

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neoterux.easyfact.R
import com.neoterux.easyfact.feature.setup.domain.CounterReview

/**
 * Wires [SetupHubViewModel] to [SetupHubScreen]; [onOpen] is told which row was tapped, and [onReview] which counter
 * to review when the tapped row asks for it.
 */
@Composable
fun SetupHubRoute(onOpen: (SetupItem) -> Unit, onReview: (CounterReview) -> Unit, viewModel: SetupHubViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    SetupHubScreen(state = state, onOpen = onOpen, onReview = onReview)
}

/**
 * The setup hub: a title and one Material 3 [ListItem] per setup item, in one scrolling column.
 *
 * The column is the screen's only scroll container (LD-7): rows grow with the font scale and the whole hub scrolls
 * together at the largest size, where a fixed column would run off the screen. Rows keep the stock [ListItem]
 * styles, the title as the headline and the status under it.
 */
@Composable
fun SetupHubScreen(state: SetupHubUiState, onOpen: (SetupItem) -> Unit, onReview: (CounterReview) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState()),
    ) {
        Text(
            text = stringResource(R.string.setup_hub_title),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 16.dp)
                .semantics { heading() },
        )
        for (row in state.rows) {
            SetupRow(row = row, onClick = { row.review?.let(onReview) ?: row.destination?.let(onOpen) })
            HorizontalDivider()
        }
    }
}

@Composable
private fun SetupRow(row: SetupRowUi, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(text = stringResource(row.title)) },
        supportingContent = {
            Text(
                text = stringResource(row.status),
                style = MaterialTheme.typography.labelLarge,
            )
        },
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
    )
}
