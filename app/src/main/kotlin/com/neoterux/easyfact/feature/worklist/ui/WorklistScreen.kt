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

package com.neoterux.easyfact.feature.worklist.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.EasyFactPreviews
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.core.ui.EasyFactTopLevelScreen
import com.neoterux.easyfact.core.ui.MoneyFormatter
import com.neoterux.easyfact.core.ui.MonthLabel
import com.neoterux.easyfact.core.ui.MonthSwitcher
import com.neoterux.easyfact.core.ui.Notice
import com.neoterux.easyfact.core.ui.NoticeTone
import com.neoterux.easyfact.core.ui.TopLevelTab
import com.neoterux.easyfact.core.ui.WorklistStatusLabel
import com.neoterux.easyfact.feature.setup.ui.ReadinessText
import com.neoterux.easyfact.feature.worklist.domain.OpenRowDecision
import com.neoterux.easyfact.feature.worklist.domain.OverflowAction
import com.neoterux.easyfact.feature.worklist.domain.RowDetail
import com.neoterux.easyfact.feature.worklist.domain.WorklistPage
import com.neoterux.easyfact.feature.worklist.domain.WorklistRow
import com.neoterux.easyfact.feature.worklist.domain.WorklistState
import com.neoterux.easyfact.feature.worklist.domain.WorklistSummary
import com.neoterux.easyfact.feature.worklist.domain.WorklistTemplate
import com.neoterux.easyfact.invoicing.setup.ReadinessItemId
import java.math.BigDecimal
import java.time.YearMonth

/** What a tap on the Facturas screen can do; every callback is a plain function so the screen stays preview-able. */
data class WorklistActions(
    val onRowTap: (WorklistRow) -> Unit,
    val onOverflow: (WorklistRow, OverflowAction) -> Unit,
    val onPreviousMonth: () -> Unit,
    val onNextMonth: () -> Unit,
    val onOpenSetup: () -> Unit,
    val onAddCustomer: () -> Unit,
    val onCreateTemplate: () -> Unit,
    val onSelectTab: (TopLevelTab) -> Unit,
    val onDialogConfirm: () -> Unit,
    val onDialogDismiss: () -> Unit,
) {
    companion object {
        /** Every action does nothing, for previews. */
        val None = WorklistActions({}, { _, _ -> }, {}, {}, {}, {}, {}, {}, {}, {})
    }
}

/**
 * The Facturas tab wired to [WorklistViewModel]. Opening a review or a document, the Setup hub, the two empty-state
 * buttons and switching tabs are the caller's navigation (plan 05-18). Coming back to the front reads the default
 * period again, and leaving the screen clears a failure notice.
 */
@Composable
fun WorklistRoute(
    onOpenReview: (templateId: Long, yearMonth: String) -> Unit,
    onOpenDocument: (documentId: Long) -> Unit,
    onOpenSetup: () -> Unit,
    onAddCustomer: () -> Unit,
    onCreateTemplate: () -> Unit,
    onSelectTab: (TopLevelTab) -> Unit,
    viewModel: WorklistViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is WorklistEvent.OpenReview -> onOpenReview(event.templateId, event.yearMonth)
                is WorklistEvent.OpenDocument -> onOpenDocument(event.documentId)
            }
        }
    }
    LifecycleStartEffect(viewModel) {
        viewModel.onResume()
        onStopOrDispose {}
    }
    DisposableEffect(viewModel) { onDispose { viewModel.onFailureCleared() } }
    WorklistScreen(
        state = state,
        actions = WorklistActions(
            onRowTap = viewModel::onRowTap,
            onOverflow = viewModel::onOverflow,
            onPreviousMonth = viewModel::onPreviousMonth,
            onNextMonth = viewModel::onNextMonth,
            onOpenSetup = onOpenSetup,
            onAddCustomer = onAddCustomer,
            onCreateTemplate = onCreateTemplate,
            onSelectTab = onSelectTab,
            onDialogConfirm = viewModel::onDialogConfirm,
            onDialogDismiss = viewModel::onDialogDismiss,
        ),
    )
}

/**
 * The month's checklist (UI-SPEC S1): the failure notice, the readiness banner, the summary card with the month
 * switcher, then one row per template. One lazy column is the screen's only scroll container. While the period and
 * the rows are not known nothing is drawn; the test band is already on screen above it.
 */
@Composable
fun WorklistScreen(state: WorklistUiState, actions: WorklistActions) {
    if (state.loading) return
    EasyFactTopLevelScreen(
        title = stringResource(R.string.worklist_title),
        selectedTab = TopLevelTab.INVOICES,
        onSelectTab = actions.onSelectTab,
        onSettings = actions.onOpenSetup,
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.loadFailed) {
                item(key = "load-failed") {
                    Notice(
                        tone = NoticeTone.BLOCKING,
                        text = stringResource(R.string.worklist_load_failed),
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            } else {
                content(state, actions)
            }
        }
    }
    state.dialog?.let { WorklistDialogHost(it, actions) }
}

private fun LazyListScope.content(state: WorklistUiState, actions: WorklistActions) {
    val page = state.page ?: return
    state.failure?.let { failure ->
        item(key = "failure") {
            Notice(
                tone = NoticeTone.BLOCKING,
                text = stringResource(failureText(failure.action), failure.templateName),
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
    if (state.missingSetup.isNotEmpty()) {
        item(key = "banner") {
            val titles = state.missingSetup.map { stringResource(ReadinessText.title(it)) }.distinct()
            ReadinessBanner(
                missingTitles = titles,
                onOpen = actions.onOpenSetup,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
    val firstRun = state.emptyKind == EmptyKind.NO_CUSTOMERS || state.emptyKind == EmptyKind.NO_TEMPLATES
    if (firstRun) {
        item(key = "empty") { FirstRunEmpty(state.emptyKind, actions) }
        return
    }
    item(key = "summary") {
        SummaryCard(
            month = state.month,
            canGoNext = state.canGoNext,
            summary = page.summary,
            actions = actions,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
    if (page.summary.total > 0 && page.summary.pending == 0) {
        item(key = "all-done") {
            Notice(
                tone = NoticeTone.NEUTRAL,
                text = stringResource(R.string.worklist_all_done, MonthLabel.format(state.month)),
                modifier = Modifier.padding(horizontal = 16.dp),
                success = true,
            )
        }
    }
    if (state.emptyKind == EmptyKind.PAST_MONTH_EMPTY) {
        item(key = "past-empty") {
            Text(
                text = stringResource(R.string.worklist_empty_past_month, MonthLabel.format(state.month)),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
    items(page.rows, key = { it.template.templateId }) { row ->
        Column {
            WorklistRowItem(
                row = row,
                onTap = { actions.onRowTap(row) },
                onOverflow = { actions.onOverflow(row, it) },
            )
            HorizontalDivider()
        }
    }
}

@StringRes
private fun failureText(action: RowActionKind): Int = when (action) {
    RowActionKind.OPEN -> R.string.worklist_failure_open
    RowActionKind.SKIP -> R.string.worklist_failure_skip
    RowActionKind.RESTORE -> R.string.worklist_failure_restore
    RowActionKind.DISCARD -> R.string.worklist_failure_discard
    RowActionKind.ISSUE_ANOTHER -> R.string.worklist_failure_issue_another
}

@Composable
private fun FirstRunEmpty(kind: EmptyKind?, actions: WorklistActions) {
    val noCustomers = kind == EmptyKind.NO_CUSTOMERS
    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(
                if (noCustomers) R.string.worklist_empty_no_customers_title else R.string.worklist_empty_no_templates_title,
            ),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(
                if (noCustomers) R.string.worklist_empty_no_customers_body else R.string.worklist_empty_no_templates_body,
            ),
            style = MaterialTheme.typography.bodyLarge,
        )
        Button(onClick = if (noCustomers) actions.onAddCustomer else actions.onCreateTemplate) {
            Text(
                text = stringResource(
                    if (noCustomers) R.string.worklist_empty_no_customers_action else R.string.worklist_empty_no_templates_action,
                ),
            )
        }
    }
}

/**
 * The visual anchor: the month switcher, the headline "3 de 5 emitidas, 2 pendientes" and the progress bar. The
 * headline and the bar are announced as one sentence, "{Mes}: {headline}", and the bar says nothing on its own; the
 * switcher keeps its own buttons.
 */
@Composable
private fun SummaryCard(
    month: YearMonth,
    canGoNext: Boolean,
    summary: WorklistSummary,
    actions: WorklistActions,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MonthSwitcher(
                period = month,
                onPrevious = actions.onPreviousMonth,
                onNext = actions.onNextMonth,
                canGoNext = canGoNext,
            )
            val headline = headlineOf(summary)
            val announcement = stringResource(R.string.worklist_summary_description, MonthLabel.format(month), headline)
            Column(
                modifier = Modifier.clearAndSetSemantics { contentDescription = announcement },
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(text = headline, style = MaterialTheme.typography.bodyLarge)
                LinearProgressIndicator(
                    progress = { progressOf(summary) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** Issued over total; an empty month is an empty bar, never a division by zero. */
private fun progressOf(summary: WorklistSummary): Float =
    if (summary.total <= 0) 0f else (summary.issued.toFloat() / summary.total).coerceIn(0f, 1f)

/**
 * "3 de 5 emitidas, 2 pendientes", with ", 1 omitida" only when something is skipped. Three small plurals joined by
 * commas, never one plural with three arguments.
 */
@Composable
private fun headlineOf(summary: WorklistSummary): String {
    val issued = pluralStringResource(R.plurals.worklist_issued, summary.total, summary.issued, summary.total)
    val pending = pluralStringResource(R.plurals.worklist_pending, summary.pending, summary.pending)
    if (summary.skipped < 1) return stringResource(R.string.worklist_headline, issued, pending)
    val skipped = pluralStringResource(R.plurals.worklist_skipped, summary.skipped, summary.skipped)
    return stringResource(R.string.worklist_headline_with_skipped, issued, pending, skipped)
}

/**
 * One template for the month: the customer's name (wraps), the template name, the state word with its glyph and an
 * optional detail line. The row is one button node; the overflow trigger is a separate node and exists only on the
 * states that have actions.
 */
@Composable
internal fun WorklistRowItem(
    row: WorklistRow,
    onTap: () -> Unit,
    onOverflow: (OverflowAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val overflow = OpenRowDecision.overflowActions(row)
    val detail = detailText(row.detail)
    ListItem(
        headlineContent = { Text(text = row.template.customerName, style = MaterialTheme.typography.bodyLarge) },
        supportingContent = {
            Column {
                Text(
                    text = row.template.templateName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                WorklistStatusLabel(state = row.state)
                if (detail != null) Text(text = detail, style = MaterialTheme.typography.bodyMedium)
            }
        },
        trailingContent = if (overflow.isEmpty()) {
            null
        } else {
            { OverflowMenu(templateName = row.template.templateName, actions = overflow, onAction = onOverflow) }
        },
        modifier = modifier.clickable(role = Role.Button, onClick = onTap),
    )
}

@Composable
private fun detailText(detail: RowDetail): String? = when (detail) {
    RowDetail.None -> null
    RowDetail.InputsSaved -> stringResource(R.string.worklist_detail_inputs_saved)
    RowDetail.NoInputsYet -> stringResource(R.string.worklist_detail_no_inputs)
    RowDetail.Processing -> stringResource(R.string.worklist_detail_processing)
    is RowDetail.Total -> stringResource(R.string.worklist_detail_total, MoneyFormatter.format(detail.amount))
    RowDetail.NeedsFix -> stringResource(R.string.worklist_detail_needs_fix)
    is RowDetail.SkippedIn -> stringResource(R.string.worklist_detail_skipped, monthInSentence(detail.month))
    RowDetail.AlreadyAuthorized -> stringResource(R.string.worklist_detail_already_authorized)
}

@Composable
private fun OverflowMenu(templateName: String, actions: List<OverflowAction>, onAction: (OverflowAction) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                painter = painterResource(R.drawable.ic_more_vert),
                contentDescription = stringResource(R.string.worklist_row_more_actions, templateName),
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            actions.forEach { action ->
                DropdownMenuItem(
                    text = { Text(text = stringResource(overflowLabel(action))) },
                    onClick = {
                        expanded = false
                        onAction(action)
                    },
                )
            }
        }
    }
}

@StringRes
private fun overflowLabel(action: OverflowAction): Int = when (action) {
    OverflowAction.SKIP -> R.string.worklist_action_skip
    OverflowAction.SKIP_WITH_DRAFT -> R.string.worklist_action_skip
    OverflowAction.DISCARD_DRAFT -> R.string.worklist_action_discard
    OverflowAction.ISSUE_ANOTHER -> R.string.worklist_action_issue_another
}

@Composable
private fun WorklistDialogHost(dialog: WorklistDialog, actions: WorklistActions) {
    when (dialog) {
        is WorklistDialog.DuplicateGuard -> DuplicateGuardDialog(
            templateName = dialog.row.template.templateName,
            month = dialog.row.month,
            onKeep = actions.onDialogDismiss,
            onIssue = actions.onDialogConfirm,
        )
        is WorklistDialog.RestoreSkipped -> RestoreSkippedDialog(
            templateName = dialog.row.template.templateName,
            month = dialog.row.month,
            onKeep = actions.onDialogDismiss,
            onRestore = actions.onDialogConfirm,
        )
        is WorklistDialog.SkipWithDraft -> SkipWithDraftDialog(
            templateName = dialog.row.template.templateName,
            onKeep = actions.onDialogDismiss,
            onSkip = actions.onDialogConfirm,
        )
        is WorklistDialog.DiscardDraft -> DiscardDraftDialog(
            onKeep = actions.onDialogDismiss,
            onDiscard = actions.onDialogConfirm,
        )
    }
}

// --- Previews: synthetic data only, on the stateless screen, in light, dark and the largest font -------------

private val PREVIEW_DEFAULT: YearMonth = YearMonth.of(2026, 10)
private val PREVIEW_HEIGHT = 900.dp

private fun previewRow(
    id: Long,
    state: WorklistState,
    detail: RowDetail = RowDetail.None,
    customer: String = "Test Customer S.A.",
    template: String = "Servicios profesionales mensuales",
    month: YearMonth = PREVIEW_DEFAULT,
) = WorklistRow(
    template = WorklistTemplate(
        templateId = id,
        templateName = template,
        customerId = id,
        customerName = customer,
        createdIn = YearMonth.of(2026, 1),
        customerArchivedFrom = null,
    ),
    month = month,
    state = state,
    detail = detail,
    documentId = if (state == WorklistState.DUE || state == WorklistState.DRAFT || state == WorklistState.SKIPPED) null else id,
    draftId = if (state == WorklistState.DRAFT) id else null,
    authorizedId = if (state == WorklistState.AUTHORIZED) id else null,
)

private fun summaryOf(rows: List<WorklistRow>): WorklistSummary {
    val live = rows.filter { it.state != WorklistState.SKIPPED }
    val issued = live.count {
        it.state == WorklistState.AUTHORIZED ||
            it.state == WorklistState.IN_PROGRESS ||
            it.state == WorklistState.NEEDS_ATTENTION
    }
    return WorklistSummary(
        issued = issued,
        total = live.size,
        pending = live.size - issued,
        skipped = rows.size - live.size,
    )
}

private fun previewState(
    rows: List<WorklistRow>,
    month: YearMonth = PREVIEW_DEFAULT,
    canGoNext: Boolean = true,
    missing: List<ReadinessItemId> = emptyList(),
    emptyKind: EmptyKind? = null,
    failure: RowFailure? = null,
) = WorklistUiState(
    loading = false,
    month = month,
    canGoNext = canGoNext,
    page = WorklistPage(month, rows, summaryOf(rows)),
    missingSetup = missing,
    emptyKind = emptyKind,
    failure = failure,
)

private val previewMixed = listOf(
    previewRow(1, WorklistState.NEEDS_ATTENTION, RowDetail.NeedsFix, customer = "Alfa Test S.A.", template = "Consultas"),
    previewRow(2, WorklistState.DUE, customer = "Beta Test S.A."),
    previewRow(3, WorklistState.DRAFT, RowDetail.InputsSaved, customer = "Gamma Test S.A."),
    previewRow(4, WorklistState.IN_PROGRESS, RowDetail.Processing, customer = "Delta Test S.A."),
    previewRow(5, WorklistState.AUTHORIZED, RowDetail.Total(BigDecimal("1250.50")), customer = "Epsilon Test S.A."),
    previewRow(6, WorklistState.SKIPPED, RowDetail.SkippedIn(PREVIEW_DEFAULT), customer = "Zeta Test S.A."),
)

@Composable
private fun PreviewHost(state: WorklistUiState) {
    EasyFactTheme {
        Surface(modifier = Modifier.height(PREVIEW_HEIGHT)) {
            WorklistScreen(state = state, actions = WorklistActions.None)
        }
    }
}

@EasyFactPreviews
@Composable
private fun WorklistNoCustomersPreview() =
    PreviewHost(previewState(emptyList(), emptyKind = EmptyKind.NO_CUSTOMERS))

@EasyFactPreviews
@Composable
private fun WorklistNoTemplatesPreview() =
    PreviewHost(previewState(emptyList(), emptyKind = EmptyKind.NO_TEMPLATES))

@EasyFactPreviews
@Composable
private fun WorklistMixedPreview() = PreviewHost(previewState(previewMixed))

@EasyFactPreviews
@Composable
private fun WorklistAllIssuedPreview() = PreviewHost(
    previewState(
        listOf(
            previewRow(1, WorklistState.AUTHORIZED, RowDetail.Total(BigDecimal("400.00")), customer = "Alfa Test S.A."),
            previewRow(2, WorklistState.AUTHORIZED, RowDetail.Total(BigDecimal("62.25")), customer = "Beta Test S.A."),
        ),
    ),
)

@EasyFactPreviews
@Composable
private fun WorklistBannerPreview() = PreviewHost(
    previewState(previewMixed, missing = listOf(ReadinessItemId.CERTIFICATE, ReadinessItemId.SEQUENTIAL)),
)

@EasyFactPreviews
@Composable
private fun WorklistPastMonthPreview() {
    val month = YearMonth.of(2026, 8)
    PreviewHost(
        previewState(
            listOf(
                previewRow(1, WorklistState.AUTHORIZED, RowDetail.Total(BigDecimal("400.00")), month = month),
                previewRow(2, WorklistState.SKIPPED, RowDetail.SkippedIn(month), customer = "Beta Test S.A.", month = month),
            ),
            month = month,
        ),
    )
}

@EasyFactPreviews
@Composable
private fun WorklistCurrentMonthPreview() =
    PreviewHost(previewState(previewMixed, month = YearMonth.of(2026, 11), canGoNext = false))

@EasyFactPreviews
@Composable
private fun WorklistTwoTemplatesPreview() = PreviewHost(
    previewState(
        listOf(
            previewRow(1, WorklistState.DUE, template = "Servicios profesionales mensuales"),
            previewRow(2, WorklistState.DUE, template = "Consultas adicionales"),
        ),
    ),
)

@EasyFactPreviews
@Composable
private fun WorklistPastMonthExistingOnlyPreview() {
    val month = YearMonth.of(2026, 8)
    PreviewHost(
        previewState(listOf(previewRow(1, WorklistState.DUE, month = month)), month = month),
    )
}

@EasyFactPreviews
@Composable
private fun WorklistPastMonthEmptyPreview() {
    val month = YearMonth.of(2026, 8)
    PreviewHost(previewState(emptyList(), month = month, emptyKind = EmptyKind.PAST_MONTH_EMPTY))
}

@EasyFactPreviews
@Composable
private fun WorklistFailurePreview() = PreviewHost(
    previewState(previewMixed, failure = RowFailure(RowActionKind.SKIP, "Servicios profesionales mensuales")),
)

@EasyFactPreviews
@Composable
private fun WorklistLoadFailedPreview() = PreviewHost(WorklistUiState(loading = false, loadFailed = true))

@EasyFactPreviews
@Composable
private fun WorklistRowsPreview() {
    EasyFactTheme {
        Surface {
            Column {
                previewMixed.forEach { row ->
                    WorklistRowItem(row = row, onTap = {}, onOverflow = {})
                    HorizontalDivider()
                }
                WorklistRowItem(
                    row = previewRow(
                        7,
                        WorklistState.DUE,
                        customer = "Test Customer Sociedad Anónima con un nombre largo que debe pasar a la línea siguiente",
                    ),
                    onTap = {},
                    onOverflow = {},
                )
            }
        }
    }
}
