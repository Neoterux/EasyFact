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

package com.neoterux.easyfact.feature.customers.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.painterResource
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
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarning
import com.neoterux.easyfact.invoicing.setup.ItemState

/** What a tap on the Clientes list can do; every callback is a plain function so the screen stays preview-able. */
data class CustomersActions(
    val onOpenCustomer: (Long) -> Unit,
    val onAddCustomer: () -> Unit,
    val onSelectTab: (TopLevelTab) -> Unit,
    val onSettings: () -> Unit,
    val onShowArchived: (Boolean) -> Unit,
) {
    companion object {
        /** Every action does nothing, for previews. */
        val None = CustomersActions({}, {}, {}, {}, {})
    }
}

/**
 * The Clientes tab wired to [CustomersViewModel]. Opening a customer, adding one and switching tabs are the
 * caller's navigation (plan 05-18).
 */
@Composable
fun CustomersRoute(
    onOpenCustomer: (Long) -> Unit,
    onAddCustomer: () -> Unit,
    onSelectTab: (TopLevelTab) -> Unit,
    onSettings: () -> Unit,
    viewModel: CustomersViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    CustomersScreen(
        state = state,
        actions = CustomersActions(
            onOpenCustomer = onOpenCustomer,
            onAddCustomer = onAddCustomer,
            onSelectTab = onSelectTab,
            onSettings = onSettings,
            onShowArchived = viewModel::onShowArchived,
        ),
    )
}

/**
 * The customer directory (UI-SPEC S4): consumidor final first, the active customers by name, then, only when some
 * exist, a switch that reveals the archived ones. One lazy column is the screen's only scroll container; its bottom
 * padding is the FAB's height plus margin and clearance, so the last row can always be tapped.
 */
@Composable
fun CustomersScreen(state: CustomersUiState, actions: CustomersActions) {
    EasyFactTopLevelScreen(
        title = stringResource(R.string.customers_title),
        selectedTab = TopLevelTab.CUSTOMERS,
        onSelectTab = actions.onSelectTab,
        onSettings = actions.onSettings,
        floatingAction = {
            ExtendedFloatingActionButton(
                onClick = actions.onAddCustomer,
                icon = { Icon(painter = painterResource(R.drawable.ic_add), contentDescription = null) },
                text = { Text(text = stringResource(R.string.customers_add_action)) },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = FAB_CLEARANCE),
        ) {
            if (state.loadFailed) {
                item(key = "load-failed") {
                    Notice(
                        tone = NoticeTone.BLOCKING,
                        text = stringResource(R.string.customers_load_failed),
                        modifier = Modifier.padding(16.dp),
                    )
                }
            } else {
                if (state.isEmpty) {
                    item(key = "empty") { EmptyHeading() }
                }
                state.consumidorFinal?.let { row ->
                    item(key = "consumidor-final") {
                        ListItem(
                            headlineContent = { Text(text = row.name) },
                            supportingContent = { Text(text = stringResource(R.string.customers_consumidor_final_note)) },
                            modifier = Modifier.clickable(role = Role.Button) { actions.onOpenCustomer(row.id) },
                        )
                    }
                }
                items(state.active, key = { it.id }) { row ->
                    CustomerRow(row = row, onClick = { actions.onOpenCustomer(row.id) })
                }
                if (state.archivedCount > 0) {
                    item(key = "show-archived") {
                        ListItem(
                            headlineContent = {
                                Text(text = stringResource(R.string.customers_show_archived, state.archivedCount))
                            },
                            trailingContent = { Switch(checked = state.showArchived, onCheckedChange = null) },
                            modifier = Modifier.toggleable(
                                value = state.showArchived,
                                role = Role.Switch,
                                onValueChange = actions.onShowArchived,
                            ),
                        )
                    }
                    items(state.archived, key = { "archived-${it.id}" }) { row ->
                        CustomerRow(row = row, onClick = { actions.onOpenCustomer(row.id) })
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyHeading() {
    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.customers_empty_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        Text(text = stringResource(R.string.customers_empty_body), style = MaterialTheme.typography.bodyLarge)
    }
}

/**
 * One customer: the legal name (wraps), then the type, number and template count, then one line per kind of SRI
 * condition, then the word Archivado for an archived one. The whole row is one button node.
 */
@Composable
private fun CustomerRow(row: CustomerRowUi, onClick: () -> Unit) {
    val type = stringResource(idTypeLabel(row.idType))
    ListItem(
        headlineContent = { Text(text = row.name, style = MaterialTheme.typography.bodyLarge) },
        supportingContent = {
            Column {
                Text(
                    text = if (row.templateCount == 0) {
                        stringResource(R.string.customers_row_no_templates, type, row.identification)
                    } else {
                        pluralStringResource(
                            R.plurals.customers_row_summary,
                            row.templateCount,
                            type,
                            row.identification,
                            row.templateCount,
                        )
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                rowFlags(row.warnings).forEach { flag ->
                    StatusLabel(
                        state = ItemState.WARN,
                        text = when (flag) {
                            is RowFlag.Status -> stringResource(R.string.customers_row_flag_status, flag.value)
                            RowFlag.Flagged -> stringResource(R.string.customers_row_flag_fraud)
                        },
                    )
                }
                if (row.archived) {
                    StatusLabel(state = ItemState.NOT_CHECKED, text = stringResource(R.string.customers_archived_label))
                }
            }
        },
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
    )
}

/** The kinds of condition a row line can state; the two SRI flags read as one line, the status as another. */
sealed interface RowFlag {
    data class Status(val value: String) : RowFlag

    data object Flagged : RowFlag
}

/** The row lines for [warnings]: the status as the SRI wrote it, then at most one line for the two flags. */
fun rowFlags(warnings: List<TaxpayerWarning>): List<RowFlag> {
    val lines = mutableListOf<RowFlag>()
    warnings.filterIsInstance<TaxpayerWarning.Status>().firstOrNull()?.let { lines += RowFlag.Status(it.value) }
    if (warnings.any { it == TaxpayerWarning.Ghost || it == TaxpayerWarning.NonexistentTransactions }) {
        lines += RowFlag.Flagged
    }
    return lines
}

/** The 56dp FAB, its 16dp margin and 16dp of clearance (05-UI-SPEC Spacing exception). */
private val FAB_CLEARANCE = 88.dp

// --- Previews: synthetic data only, on the stateless screen, in light, dark and the largest font -------------

private const val PREVIEW_RUC = "9999999999001"

private fun previewRow(
    id: Long,
    name: String,
    templates: Int,
    warnings: List<TaxpayerWarning> = emptyList(),
    archived: Boolean = false,
) = CustomerRowUi(id, name, CustomerIdType.RUC, PREVIEW_RUC, templates, warnings, archived)

private val previewConsumidorFinal = CustomerRowUi(
    id = 1,
    name = "CONSUMIDOR FINAL",
    idType = CustomerIdType.CONSUMIDOR_FINAL,
    identification = "9".repeat(13),
    templateCount = 0,
    warnings = emptyList(),
    archived = false,
)

private val previewPopulated = CustomersUiState(
    loading = false,
    consumidorFinal = previewConsumidorFinal,
    active = listOf(
        previewRow(2, "Alfa Test S.A.", 0),
        previewRow(3, "Test Customer S.A.", 1),
        previewRow(4, "Zeta Test S.A. con un nombre largo que debe pasar a la línea siguiente sin cortarse", 2),
    ),
)

@Composable
private fun PreviewHost(state: CustomersUiState) {
    EasyFactTheme {
        Surface(modifier = Modifier.height(PREVIEW_HEIGHT)) {
            CustomersScreen(state = state, actions = CustomersActions.None)
        }
    }
}

private val PREVIEW_HEIGHT = 900.dp

@EasyFactPreviews
@Composable
private fun CustomersEmptyPreview() =
    PreviewHost(CustomersUiState(loading = false, consumidorFinal = previewConsumidorFinal))

@EasyFactPreviews
@Composable
private fun CustomersPopulatedPreview() = PreviewHost(previewPopulated)

@EasyFactPreviews
@Composable
private fun CustomersFlaggedPreview() = PreviewHost(
    previewPopulated.copy(
        active = listOf(
            previewRow(2, "Alfa Test S.A.", 0, listOf(TaxpayerWarning.Status("SUSPENDIDO"))),
            previewRow(3, "Test Customer S.A.", 1, listOf(TaxpayerWarning.Ghost, TaxpayerWarning.NonexistentTransactions)),
            previewRow(4, "Zeta Test S.A.", 2, listOf(TaxpayerWarning.Status("PASIVO"), TaxpayerWarning.Ghost)),
        ),
    ),
)

@EasyFactPreviews
@Composable
private fun CustomersArchivedHiddenPreview() = PreviewHost(previewPopulated.copy(archivedCount = 2))

@EasyFactPreviews
@Composable
private fun CustomersArchivedShownPreview() = PreviewHost(
    previewPopulated.copy(
        archivedCount = 2,
        showArchived = true,
        archived = listOf(
            previewRow(5, "Beta Test S.A.", 1, archived = true),
            previewRow(6, "Gamma Test S.A.", 0, archived = true),
        ),
    ),
)

@EasyFactPreviews
@Composable
private fun CustomersLoadFailedPreview() = PreviewHost(CustomersUiState(loading = false, loadFailed = true))
