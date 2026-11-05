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

package com.neoterux.easyfact.feature.templates.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.EasyFactPreviews
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.core.ui.EasyFactTopLevelScreen
import com.neoterux.easyfact.core.ui.Notice
import com.neoterux.easyfact.core.ui.NoticeTone
import com.neoterux.easyfact.core.ui.StatusLabel
import com.neoterux.easyfact.core.ui.TopLevelTab
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.invoicing.setup.ItemState

/** What a tap on the Plantillas tab can do; every callback is a plain function so the screen stays preview-able. */
data class TemplatesActions(
    val onOpenTemplate: (Long) -> Unit = {},
    val onCreateTemplate: () -> Unit = {},
    val onAddCustomer: () -> Unit = {},
    val onSelectTab: (TopLevelTab) -> Unit = {},
    val onSettings: () -> Unit = {},
)

/**
 * The Plantillas tab wired to [TemplatesViewModel]. Opening a template, creating one, adding a customer and switching
 * tabs are the caller's navigation (plan 05-18).
 */
@Composable
fun TemplatesRoute(
    onOpenTemplate: (Long) -> Unit,
    onCreateTemplate: () -> Unit,
    onAddCustomer: () -> Unit,
    onSelectTab: (TopLevelTab) -> Unit,
    onSettings: () -> Unit,
    viewModel: TemplatesViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    TemplatesScreen(
        state = state,
        actions = TemplatesActions(onOpenTemplate, onCreateTemplate, onAddCustomer, onSelectTab, onSettings),
    )
}

/**
 * The template list (UI-SPEC S7): each template with its customer, how it bills, and a warning when the customer was
 * flagged. One lazy column is the screen's only scroll container; its bottom padding is the button's height plus margin
 * and clearance, so the last row can always be tapped. With nobody to bill the body asks for a customer and the
 * floating button gives way to it, so there is one call to action; with customers and no templates the button is the
 * call to action.
 */
@Composable
fun TemplatesScreen(state: TemplatesUiState, actions: TemplatesActions) {
    EasyFactTopLevelScreen(
        title = stringResource(R.string.templates_title),
        selectedTab = TopLevelTab.TEMPLATES,
        onSelectTab = actions.onSelectTab,
        onSettings = actions.onSettings,
        floatingAction = if (state.emptyKind == TemplatesEmpty.NO_CUSTOMER) {
            null
        } else {
            {
                ExtendedFloatingActionButton(
                    onClick = actions.onCreateTemplate,
                    icon = { Icon(painter = painterResource(R.drawable.ic_add), contentDescription = null) },
                    text = { Text(text = stringResource(R.string.templates_create_action)) },
                )
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = FAB_CLEARANCE),
        ) {
            when {
                state.loadFailed -> item(key = "load-failed") {
                    Notice(
                        tone = NoticeTone.BLOCKING,
                        text = stringResource(R.string.templates_list_load_failed),
                        modifier = Modifier.padding(16.dp),
                    )
                }
                state.emptyKind == TemplatesEmpty.NO_CUSTOMER -> item(key = "empty-no-customer") {
                    NoCustomerNotice(onAddCustomer = actions.onAddCustomer, modifier = Modifier.padding(16.dp))
                }
                state.emptyKind == TemplatesEmpty.NO_TEMPLATES -> item(key = "empty-no-templates") { NoTemplatesHeading() }
                else -> items(state.rows, key = { it.id }) { row ->
                    TemplateRow(row = row, onClick = { actions.onOpenTemplate(row.id) })
                }
            }
        }
    }
}

@Composable
private fun NoTemplatesHeading() {
    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.templates_empty_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        Text(text = stringResource(R.string.templates_empty_body), style = MaterialTheme.typography.bodyLarge)
    }
}

/**
 * One template: its name (wraps), then its customer, then how it bills, then the word that asks the user to check the
 * customer when the SRI flagged it. The whole row is one button node.
 */
@Composable
private fun TemplateRow(row: TemplateRowUi, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(text = row.name, style = MaterialTheme.typography.bodyLarge) },
        supportingContent = {
            Column {
                Text(text = row.customerName, style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = when (row.strategy) {
                        TemplateStrategy.ITEMISED ->
                            pluralStringResource(R.plurals.templates_row_itemised, row.lineCount, row.lineCount)
                        TemplateStrategy.LUMP_SUM -> stringResource(R.string.templates_row_single_total)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (row.flagged) {
                    StatusLabel(state = ItemState.WARN, text = stringResource(R.string.templates_row_flag))
                }
            }
        },
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
    )
}

/** The 56dp button, its 16dp margin and 16dp of clearance (05-UI-SPEC Spacing exception). */
private val FAB_CLEARANCE = 88.dp

// --- Previews: synthetic data only, on the stateless screen, in light, dark and the largest font -------------

private val PREVIEW_HEIGHT = 900.dp

private fun previewRow(id: Long, name: String, customer: String, strategy: TemplateStrategy, lines: Int, flagged: Boolean = false) =
    TemplateRowUi(id, name, customer, strategy, lines, flagged)

private val previewPopulated = TemplatesUiState(
    loading = false,
    rows = listOf(
        previewRow(1, "Servicios profesionales mensuales", "Test Customer S.A.", TemplateStrategy.ITEMISED, 3),
        previewRow(2, "Consultas adicionales", "Alfa Test S.A.", TemplateStrategy.LUMP_SUM, 1),
        previewRow(
            3,
            "Plantilla con un nombre largo que debe pasar a la línea siguiente sin cortarse",
            "Zeta Test S.A. con un nombre largo que también debe pasar a la línea siguiente",
            TemplateStrategy.ITEMISED,
            1,
        ),
    ),
)

@Composable
private fun PreviewHost(state: TemplatesUiState) {
    EasyFactTheme {
        Surface(modifier = Modifier.height(PREVIEW_HEIGHT)) {
            TemplatesScreen(state = state, actions = TemplatesActions())
        }
    }
}

@EasyFactPreviews
@Composable
private fun TemplatesNoCustomerPreview() =
    PreviewHost(TemplatesUiState(loading = false, emptyKind = TemplatesEmpty.NO_CUSTOMER))

@EasyFactPreviews
@Composable
private fun TemplatesNoTemplatesPreview() =
    PreviewHost(TemplatesUiState(loading = false, emptyKind = TemplatesEmpty.NO_TEMPLATES))

@EasyFactPreviews
@Composable
private fun TemplatesPopulatedPreview() = PreviewHost(previewPopulated)

@EasyFactPreviews
@Composable
private fun TemplatesFlaggedCustomerPreview() = PreviewHost(
    previewPopulated.copy(rows = previewPopulated.rows.mapIndexed { index, row -> row.copy(flagged = index != 1) }),
)

@EasyFactPreviews
@Composable
private fun TemplatesLoadFailedPreview() = PreviewHost(TemplatesUiState(loading = false, loadFailed = true))
