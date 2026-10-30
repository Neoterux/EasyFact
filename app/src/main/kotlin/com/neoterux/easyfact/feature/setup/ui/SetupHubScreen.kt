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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.CounterKey
import com.neoterux.easyfact.shared.environment.EnvironmentLabels
import com.neoterux.easyfact.shared.environment.TestEnvironmentBand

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
            SetupRow(row = row, onClick = { row.review?.let(onReview) ?: onOpen(row.item) })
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
                text = stringResource(row.status, *row.statusArgs.toTypedArray()),
                style = MaterialTheme.typography.labelLarge,
            )
        },
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
    )
}

private fun previewRows(issuerStatus: Int, issuerPassed: Boolean) = listOf(
    SetupRowUi(
        item = SetupItem.ISSUER,
        title = R.string.setup_row_issuer,
        status = issuerStatus,
        passed = issuerPassed,
    ),
    SetupRowUi(
        item = SetupItem.ENVIRONMENT,
        title = R.string.setup_row_environment,
        status = EnvironmentLabels.name(Environment.TEST),
        passed = true,
    ),
)

private val previewState = SetupHubUiState(
    environment = Environment.TEST,
    rows = previewRows(R.string.issuer_status_incomplete, issuerPassed = false),
)

@Preview(name = "Setup hub, light", showSystemUi = true)
@Preview(name = "Setup hub, dark", showSystemUi = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Setup hub, largest font", showSystemUi = true, fontScale = 2f)
@Composable
private fun SetupHubScreenPreview() {
    EasyFactTheme {
        Surface {
            Column {
                TestEnvironmentBand(environment = previewState.environment)
                SetupHubScreen(state = previewState, onOpen = {}, onReview = {})
            }
        }
    }
}

@Preview(name = "Setup hub, issuer complete", showBackground = true)
@Preview(name = "Setup hub, issuer complete, dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SetupHubScreenIssuerCompletePreview() {
    val state = previewState.copy(rows = previewRows(R.string.issuer_status_complete, issuerPassed = true))
    EasyFactTheme { Surface { SetupHubScreen(state = state, onOpen = {}, onReview = {}) } }
}

@Preview(name = "Setup hub, issuer needs review", showBackground = true)
@Composable
private fun SetupHubScreenIssuerReviewPreview() {
    val state = previewState.copy(rows = previewRows(R.string.issuer_status_review, issuerPassed = false))
    EasyFactTheme { Surface { SetupHubScreen(state = state, onOpen = {}, onReview = {}) } }
}

@Preview(name = "Setup hub, before the environment is known", showBackground = true)
@Composable
private fun SetupHubScreenEmptyPreview() {
    EasyFactTheme { Surface { SetupHubScreen(state = SetupHubUiState(), onOpen = {}, onReview = {}) } }
}

@Preview(name = "Numeración, light", showBackground = true)
@Preview(name = "Numeración, dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Numeración, largest font", showBackground = true, fontScale = 2f, heightDp = 900)
private annotation class SequentialsRowPreviews

private fun sequentialsPreviewState(
    status: Int,
    passed: Boolean,
    args: List<String> = emptyList(),
    review: CounterReview? = null,
) =
    previewState.copy(
        rows = listOf(
            SetupRowUi(SetupItem.ISSUER, R.string.setup_row_issuer, R.string.issuer_status_complete, passed = true),
            SetupRowUi(SetupItem.SEQUENTIALS, R.string.setup_row_sequentials, status, passed, args, review),
            SetupRowUi(SetupItem.ENVIRONMENT, R.string.setup_row_environment, EnvironmentLabels.name(Environment.TEST), passed = true),
        ),
    )

@SequentialsRowPreviews
@Composable
private fun SetupHubSequentialsNextPreview() {
    val state = sequentialsPreviewState(R.string.sequentials_status_next, passed = true, args = listOf("001-001-000000124"))
    EasyFactTheme { Surface { SetupHubScreen(state = state, onOpen = {}, onReview = {}) } }
}

@SequentialsRowPreviews
@Composable
private fun SetupHubSequentialsNotConfiguredPreview() {
    val state = sequentialsPreviewState(R.string.sequentials_status_not_configured, passed = false)
    EasyFactTheme { Surface { SetupHubScreen(state = state, onOpen = {}, onReview = {}) } }
}

@SequentialsRowPreviews
@Composable
private fun SetupHubSequentialsReviewPreview() {
    val review = CounterReview(CounterKey(Environment.TEST, CounterKey.FACTURA, "001", "002"), highestKnown = 10)
    val state = sequentialsPreviewState(R.string.sequentials_status_review, passed = false, review = review)
    EasyFactTheme { Surface { SetupHubScreen(state = state, onOpen = {}, onReview = {}) } }
}

@SequentialsRowPreviews
@Composable
private fun SetupHubSequentialsNeedsIssuerPreview() {
    val state = sequentialsPreviewState(R.string.sequentials_status_needs_issuer, passed = false)
    EasyFactTheme { Surface { SetupHubScreen(state = state, onOpen = {}, onReview = {}) } }
}
