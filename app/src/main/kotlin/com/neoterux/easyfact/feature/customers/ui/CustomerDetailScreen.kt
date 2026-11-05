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

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.EasyFactPreviews
import com.neoterux.easyfact.core.ui.EasyFactScreen
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.core.ui.MonthLabel
import com.neoterux.easyfact.core.ui.Notice
import com.neoterux.easyfact.core.ui.NoticeTone
import com.neoterux.easyfact.core.ui.StatusLabel
import com.neoterux.easyfact.feature.customers.domain.Customer
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.domain.TaxpayerLookup
import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarning
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.invoicing.setup.ItemState
import java.time.Instant
import java.time.YearMonth

/** What the customer detail can do; every callback is a plain function so the screen stays preview-able. */
data class CustomerDetailActions(
    val onBack: () -> Unit,
    val onAddTemplate: () -> Unit,
    val onEditCustomer: () -> Unit,
    val onOpenTemplate: (Long) -> Unit,
    val onArchiveRequested: () -> Unit,
    val onArchiveConfirmed: () -> Unit,
    val onArchiveDismissed: () -> Unit,
    val onRestore: () -> Unit,
) {
    companion object {
        /** Every action does nothing, for previews. */
        val None = CustomerDetailActions({}, {}, {}, {}, {}, {}, {}, {})
    }
}

/**
 * One customer's page wired to [CustomerDetailViewModel]. Adding a template, editing the customer and opening a
 * template are the caller's navigation (plan 05-18); the unfinished count is read again each time the page comes
 * back to the front.
 */
@Composable
fun CustomerDetailRoute(
    target: CustomerDetailTarget,
    onAddTemplate: (customerId: Long) -> Unit,
    onEditCustomer: (Long) -> Unit,
    onOpenTemplate: (Long) -> Unit,
    onBack: () -> Unit,
    viewModel: CustomerDetailViewModel = hiltViewModel<CustomerDetailViewModel, CustomerDetailViewModel.Factory>(
        creationCallback = { factory -> factory.create(target) },
    ),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleResumeEffect(viewModel) {
        viewModel.onResume()
        onPauseOrDispose {}
    }
    CustomerDetailScreen(
        state = state,
        actions = CustomerDetailActions(
            onBack = onBack,
            onAddTemplate = { onAddTemplate(target.customerId) },
            onEditCustomer = { onEditCustomer(target.customerId) },
            onOpenTemplate = onOpenTemplate,
            onArchiveRequested = viewModel::onArchiveRequested,
            onArchiveConfirmed = viewModel::onArchiveConfirmed,
            onArchiveDismissed = viewModel::onArchiveDismissed,
            onRestore = viewModel::onRestore,
        ),
    )
}

/**
 * The customer's page (UI-SPEC S5), top to bottom: the name and identification, one attention notice per taxpayer
 * condition with the day it was checked, the notice that explains a disabled archive, the data card, the templates,
 * the failure of the last archive or restore, and the actions. The failure notice sits directly above the actions
 * and stays until a retry succeeds; it is never a dialog. "Archivar cliente" is the last sibling, separated from the
 * other actions by the extra padding the destructive-gap rule asks for.
 */
@Composable
fun CustomerDetailScreen(state: CustomerDetailUiState, actions: CustomerDetailActions) {
    EasyFactScreen(title = stringResource(R.string.customers_detail_title), onBack = actions.onBack, scrollable = true) {
        val customer = state.customer
        if (state.loadFailed) {
            Notice(tone = NoticeTone.BLOCKING, text = stringResource(R.string.customers_load_failed))
        } else if (customer != null) {
            Header(customer = customer, archived = state.archived)
            Warnings(state)
            state.archiveBlocked?.let { count ->
                Notice(
                    tone = NoticeTone.ATTENTION,
                    text = pluralStringResource(R.plurals.customers_detail_archive_blocked, count, count),
                )
            }
            DataCard(rows = state.dataRows, lookup = customer.lookup)
            Templates(state = state, onOpenTemplate = actions.onOpenTemplate)
            if (state.archiveFailed) {
                Notice(tone = NoticeTone.BLOCKING, text = stringResource(R.string.customers_detail_archive_failed))
            }
            if (state.restoreFailed) {
                Notice(tone = NoticeTone.BLOCKING, text = stringResource(R.string.customers_detail_restore_failed))
            }
            Actions(state = state, actions = actions)
        }
    }
    val dialog = state.dialog
    if (dialog != null && state.customer != null) {
        ArchiveCustomerDialog(
            name = state.customer.legalName,
            stays = dialog.stays,
            leavesFrom = dialog.leavesFrom,
            onKeep = actions.onArchiveDismissed,
            onArchive = actions.onArchiveConfirmed,
        )
    }
}

@Composable
private fun Header(customer: Customer, archived: Boolean) {
    Text(text = customer.legalName, style = MaterialTheme.typography.titleLarge)
    Text(
        text = stringResource(idTypeLabel(customer.idType)) + " " + customer.identification,
        style = MaterialTheme.typography.bodyLarge,
    )
    if (archived) {
        StatusLabel(state = ItemState.NOT_CHECKED, text = stringResource(R.string.customers_archived_label))
    }
}

/** One attention notice per condition the SRI reported, each with the day the lookup was made (D-17, D-18). */
@Composable
private fun Warnings(state: CustomerDetailUiState) {
    val checkedAt = state.warningsCheckedAt ?: return
    val checkedOn = lookupCheckedDate(checkedAt)
    state.warnings.forEach { warning ->
        Notice(
            tone = NoticeTone.ATTENTION,
            text = stringResource(taxpayerWarningText(warning), *taxpayerWarningArgs(warning, checkedOn).toTypedArray()),
        )
    }
}

@Composable
private fun DataCard(rows: List<CustomerDataRow>, lookup: TaxpayerLookup?) {
    if (rows.isEmpty() && lookup == null) return
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rows.forEach { row ->
                Column {
                    Text(
                        text = stringResource(dataLabel(row.field)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(text = row.value, style = MaterialTheme.typography.bodyLarge)
                }
            }
            if (lookup != null) {
                Text(
                    text = stringResource(R.string.customers_detail_lookup_checked, lookupCheckedDate(lookup.checkedAt)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@StringRes
private fun dataLabel(field: CustomerDataField): Int = when (field) {
    CustomerDataField.BILLING_EMAIL -> R.string.customers_detail_label_billing_email
    CustomerDataField.EXTRA_EMAILS -> R.string.customers_detail_label_extra_emails
    CustomerDataField.ADDRESS -> R.string.customers_detail_label_address
    CustomerDataField.PHONE -> R.string.customers_detail_label_phone
    CustomerDataField.NOTES -> R.string.customers_detail_label_notes
}

@Composable
private fun Templates(state: CustomerDetailUiState, onOpenTemplate: (Long) -> Unit) {
    Text(
        text = stringResource(R.string.customers_detail_templates_heading),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() },
    )
    if (state.noTemplates) {
        Text(
            text = stringResource(R.string.customers_detail_templates_empty),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
    state.templates.forEach { template ->
        ListItem(
            headlineContent = { Text(text = template.name) },
            supportingContent = {
                Text(
                    text = when (template.strategy) {
                        TemplateStrategy.ITEMISED -> pluralStringResource(
                            R.plurals.customers_detail_template_itemised,
                            template.lineCount,
                            template.lineCount,
                        )
                        TemplateStrategy.LUMP_SUM -> stringResource(R.string.customers_detail_template_lump_sum)
                    },
                )
            },
            modifier = Modifier.clickable(role = Role.Button) { onOpenTemplate(template.id) },
        )
    }
}

/**
 * The action stack. Consumidor final has no archive action; its identity is locked inside the form it opens, so the
 * edit button stays for the contact data that can change (D-20). An archived customer gets Restaurar cliente in the
 * archive slot and no Agregar plantilla.
 */
@Composable
private fun Actions(state: CustomerDetailUiState, actions: CustomerDetailActions) {
    if (state.canAddTemplate) {
        Button(onClick = actions.onAddTemplate, modifier = Modifier.fillMaxWidth()) {
            Text(text = stringResource(R.string.customers_detail_add_template))
        }
    }
    OutlinedButton(onClick = actions.onEditCustomer, modifier = Modifier.fillMaxWidth()) {
        Text(text = stringResource(R.string.customers_detail_edit))
    }
    if (state.archived) {
        Button(onClick = actions.onRestore, modifier = Modifier.fillMaxWidth()) {
            Text(text = stringResource(R.string.customers_detail_restore_action))
        }
    } else if (state.canArchive) {
        // The last sibling: 12dp of column spacing plus 12dp of padding puts it 24dp below the others, no Spacer.
        TextButton(
            onClick = actions.onArchiveRequested,
            enabled = state.archiveEnabled,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        ) {
            Text(text = stringResource(R.string.customers_detail_archive_action))
        }
    }
}

/**
 * The confirmation before a customer is archived (D-21): it names the month the customer stays listed and the month
 * it stops appearing from. The safe action, [onKeep], is on the left and is also what dismissing does.
 */
@Composable
fun ArchiveCustomerDialog(
    name: String,
    stays: YearMonth,
    leavesFrom: YearMonth,
    onKeep: () -> Unit,
    onArchive: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(text = stringResource(R.string.customers_archive_dialog_title, name)) },
        text = {
            Text(
                text = stringResource(
                    R.string.customers_archive_dialog_body,
                    MonthLabel.format(stays),
                    MonthLabel.format(leavesFrom),
                ),
            )
        },
        dismissButton = {
            TextButton(onClick = onKeep) { Text(text = stringResource(R.string.customers_archive_dialog_keep)) }
        },
        confirmButton = {
            TextButton(onClick = onArchive) { Text(text = stringResource(R.string.customers_detail_archive_action)) }
        },
    )
}

// --- Previews: synthetic data only, on the stateless screen, in light, dark and the largest font -------------

private const val PREVIEW_RUC = "9999999999001"
private val previewChecked: Instant = Instant.parse("2026-10-01T15:00:00Z")

private fun previewCustomer(
    name: String = "Test Customer S.A.",
    address: String? = "Av. Example 123",
    phone: String? = "099 000 0000",
    notes: String? = "Test note",
    extraEmails: List<String> = listOf("second@example.com"),
    lookup: TaxpayerLookup? = null,
    archivedFrom: YearMonth? = null,
    builtIn: Boolean = false,
) = Customer(
    id = 1,
    idType = if (builtIn) CustomerIdType.CONSUMIDOR_FINAL else CustomerIdType.RUC,
    identification = if (builtIn) "9".repeat(13) else PREVIEW_RUC,
    legalName = if (builtIn) "CONSUMIDOR FINAL" else name,
    billingEmail = "customer@example.com",
    extraEmails = extraEmails,
    address = address,
    phone = phone,
    notes = notes,
    lookup = lookup,
    archivedFrom = archivedFrom,
    builtIn = builtIn,
)

private val previewTemplates = listOf(
    TemplateSummaryUi(1, "Servicios profesionales mensuales", TemplateStrategy.ITEMISED, 2),
    TemplateSummaryUi(2, "Consulta única", TemplateStrategy.LUMP_SUM, 1),
)

private fun previewState(customer: Customer = previewCustomer(), templates: List<TemplateSummaryUi> = previewTemplates) =
    CustomerDetailUiState(
        loading = false,
        customer = customer,
        warnings = emptyList(),
        templates = templates,
    )

@Composable
private fun PreviewHost(state: CustomerDetailUiState) {
    EasyFactTheme {
        // A fixed canvas tall enough for the largest font, so the whole scrolling column is rendered.
        Surface(modifier = Modifier.height(PREVIEW_HEIGHT)) {
            CustomerDetailScreen(state = state, actions = CustomerDetailActions.None)
        }
    }
}

private val PREVIEW_HEIGHT = 2400.dp

@EasyFactPreviews
@Composable
private fun CustomerDetailPopulatedPreview() = PreviewHost(previewState())

@EasyFactPreviews
@Composable
private fun CustomerDetailPartialPreview() = PreviewHost(
    previewState(previewCustomer(address = null, phone = null, notes = null, extraEmails = emptyList())),
)

@EasyFactPreviews
@Composable
private fun CustomerDetailFlaggedPreview() = PreviewHost(
    previewState(
        previewCustomer(lookup = TaxpayerLookup("SUSPENDIDO", "SI", "SI", previewChecked)),
    ).copy(
        warnings = listOf(
            TaxpayerWarning.Status("SUSPENDIDO"),
            TaxpayerWarning.Ghost,
            TaxpayerWarning.NonexistentTransactions,
        ),
        warningsCheckedAt = previewChecked,
    ),
)

@EasyFactPreviews
@Composable
private fun CustomerDetailNoTemplatesPreview() = PreviewHost(previewState(templates = emptyList()))

@EasyFactPreviews
@Composable
private fun CustomerDetailLongNamePreview() = PreviewHost(
    previewState(previewCustomer(name = "Compañía de Servicios Profesionales de Prueba y Asociados Test S.A.")),
)

@EasyFactPreviews
@Composable
private fun CustomerDetailArchivedPreview() =
    PreviewHost(previewState(previewCustomer(archivedFrom = YearMonth.of(2026, 10))))

@EasyFactPreviews
@Composable
private fun CustomerDetailArchiveBlockedPreview() = PreviewHost(previewState().copy(unfinished = 2))

@EasyFactPreviews
@Composable
private fun CustomerDetailArchiveBlockedByOnePreview() = PreviewHost(previewState().copy(unfinished = 1))

@EasyFactPreviews
@Composable
private fun CustomerDetailArchiveFailedPreview() = PreviewHost(previewState().copy(archiveFailed = true))

@EasyFactPreviews
@Composable
private fun CustomerDetailRestoreFailedPreview() = PreviewHost(
    previewState(previewCustomer(archivedFrom = YearMonth.of(2026, 10))).copy(restoreFailed = true),
)

@EasyFactPreviews
@Composable
private fun CustomerDetailConsumidorFinalPreview() = PreviewHost(
    previewState(previewCustomer(builtIn = true, address = null, phone = null, notes = null, extraEmails = emptyList())),
)

@EasyFactPreviews
@Composable
private fun CustomerDetailLoadFailedPreview() =
    PreviewHost(CustomerDetailUiState(loading = false, loadFailed = true))

@EasyFactPreviews
@Composable
private fun CustomerDetailArchiveDialogPreview() = PreviewHost(
    previewState().copy(dialog = ArchiveDialogUi(YearMonth.of(2026, 9), YearMonth.of(2026, 10))),
)

@EasyFactPreviews
@Composable
private fun ArchiveCustomerDialogPreview() {
    EasyFactTheme {
        ArchiveCustomerDialog(
            name = "Test Customer S.A.",
            stays = YearMonth.of(2026, 9),
            leavesFrom = YearMonth.of(2026, 10),
            onKeep = {},
            onArchive = {},
        )
    }
}
