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

package com.neoterux.easyfact.feature.invoicing.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.EasyFactPreviews
import com.neoterux.easyfact.core.ui.EasyFactScreen
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.core.ui.MonthLabel
import com.neoterux.easyfact.core.ui.Notice
import com.neoterux.easyfact.core.ui.NoticeTone
import com.neoterux.easyfact.core.ui.WorklistStatusLabel
import com.neoterux.easyfact.data.repository.DocumentSummary
import com.neoterux.easyfact.feature.worklist.domain.WorklistState
import com.neoterux.easyfact.feature.worklist.ui.DuplicateGuardDialog
import java.time.YearMonth

/** The one notice a document state shows on the document screen: its [tone] and the string it reads. */
internal data class DocumentNotice(val tone: NoticeTone, @StringRes val text: Int)

/**
 * The notice of [state] (UI-SPEC S3). Exhaustive with no fallback branch, so a state added to the worklist scale
 * fails to compile here until it is decided. A document that is not yet committed (due, draft, skipped) has no notice:
 * the screen is for committed documents, and the status label alone describes such a row.
 */
internal fun documentNoticeOf(state: WorklistState): DocumentNotice? = when (state) {
    WorklistState.IN_PROGRESS -> DocumentNotice(NoticeTone.NEUTRAL, R.string.review_document_in_progress)
    WorklistState.NEEDS_ATTENTION -> DocumentNotice(NoticeTone.ATTENTION, R.string.review_document_needs_attention)
    WorklistState.AUTHORIZED -> DocumentNotice(NoticeTone.NEUTRAL, R.string.review_document_authorized)
    WorklistState.DUE -> null
    WorklistState.DRAFT -> null
    WorklistState.SKIPPED -> null
}

/** Whether the document screen offers "issue another": only for an authorized document (D-13). */
internal fun offersIssueAnother(state: WorklistState): Boolean = state == WorklistState.AUTHORIZED

/** What a tap on the document screen can do; plain functions so the screen stays preview-able. */
data class DocumentActions(
    val onBack: () -> Unit,
    val onIssueAnother: () -> Unit,
    val onConfirmIssue: () -> Unit,
    val onDismissIssue: () -> Unit,
) {
    companion object {
        /** Every action does nothing, for previews. */
        val None = DocumentActions({}, {}, {}, {})
    }
}

/**
 * The document screen wired to [DocumentViewModel]. Opening the review of the new draft and leaving are the caller's
 * navigation (plan 05-18): the view model sends the first once, and the top bar's back arrow leaves.
 */
@Composable
fun DocumentRoute(
    target: DocumentTarget,
    onOpenReview: (templateId: Long, yearMonth: String) -> Unit,
    onBack: () -> Unit,
    viewModel: DocumentViewModel = hiltViewModel<DocumentViewModel, DocumentViewModel.Factory>(
        creationCallback = { factory -> factory.create(target) },
    ),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is DocumentEvent.OpenReview -> onOpenReview(event.templateId, event.yearMonth)
            }
        }
    }
    DocumentScreen(
        state = state,
        actions = DocumentActions(
            onBack = onBack,
            onIssueAnother = viewModel::onIssueAnother,
            onConfirmIssue = viewModel::onConfirmIssue,
            onDismissIssue = viewModel::onDismissIssue,
        ),
    )
}

/**
 * The document screen, a stub in Phase 5 (UI-SPEC S3): the customer, the template and period, the status label and
 * one notice for the state. Nothing on it is editable. For an authorized document it also offers **Emitir otra
 * factura de este mes**, which opens the duplicate guard before any second draft exists. Phase 6 and 7 replace the
 * body in place and keep the destination.
 */
@Composable
fun DocumentScreen(state: DocumentUiState, actions: DocumentActions) {
    EasyFactScreen(title = stringResource(R.string.review_document_title), onBack = actions.onBack, scrollable = true) {
        val summary = state.summary
        when {
            state.loading -> Unit
            state.loadFailed -> Notice(NoticeTone.BLOCKING, stringResource(R.string.review_document_load_failed))
            summary == null -> Notice(NoticeTone.BLOCKING, stringResource(R.string.review_document_not_found))
            else -> DocumentBody(state, summary, actions)
        }
    }
    val summary = state.summary
    if (state.showDuplicateDialog && summary != null) {
        DuplicateGuardDialog(
            templateName = summary.templateName,
            month = summary.month,
            onKeep = actions.onDismissIssue,
            onIssue = actions.onConfirmIssue,
        )
    }
}

@Composable
private fun DocumentBody(state: DocumentUiState, summary: DocumentSummary, actions: DocumentActions) {
    Text(text = summary.customerName, style = MaterialTheme.typography.titleLarge)
    Text(
        text = stringResource(
            R.string.review_document_template_period,
            summary.templateName,
            MonthLabel.format(summary.month),
        ),
        style = MaterialTheme.typography.bodyLarge,
    )
    WorklistStatusLabel(summary.state)
    documentNoticeOf(summary.state)?.let { notice ->
        Notice(tone = notice.tone, text = stringResource(notice.text))
    }
    if (offersIssueAnother(summary.state)) {
        if (state.issueFailed) {
            Notice(
                tone = NoticeTone.BLOCKING,
                text = stringResource(R.string.worklist_failure_issue_another, summary.templateName),
            )
        }
        OutlinedButton(onClick = actions.onIssueAnother, modifier = Modifier.fillMaxWidth()) {
            Text(text = stringResource(R.string.review_document_issue_another))
        }
    }
}

// --- Previews: synthetic values only ------------------------------------------------------------------------------

private fun previewSummary(state: WorklistState, customerName: String = "Test Customer S.A.") = DocumentSummary(
    id = 41,
    templateId = 5,
    templateName = "Servicios profesionales mensuales",
    customerName = customerName,
    month = YearMonth.of(2026, 10),
    state = state,
)

private fun previewState(
    state: WorklistState,
    customerName: String = "Test Customer S.A.",
    showDuplicateDialog: Boolean = false,
    issueFailed: Boolean = false,
) = DocumentUiState(
    loading = false,
    summary = previewSummary(state, customerName),
    showDuplicateDialog = showDuplicateDialog,
    issueFailed = issueFailed,
)

@Composable
private fun PreviewHost(state: DocumentUiState) {
    EasyFactTheme {
        Surface {
            DocumentScreen(state = state, actions = DocumentActions.None)
        }
    }
}

@EasyFactPreviews
@Composable
private fun DocumentInProgressPreview() = PreviewHost(previewState(WorklistState.IN_PROGRESS))

@EasyFactPreviews
@Composable
private fun DocumentNeedsAttentionPreview() = PreviewHost(previewState(WorklistState.NEEDS_ATTENTION))

@EasyFactPreviews
@Composable
private fun DocumentAuthorizedPreview() = PreviewHost(previewState(WorklistState.AUTHORIZED))

@EasyFactPreviews
@Composable
private fun DocumentAuthorizedLongNamePreview() = PreviewHost(
    previewState(
        WorklistState.AUTHORIZED,
        customerName = "Compañía de Servicios Profesionales de Prueba y Asociados Test S.A.",
    ),
)

@EasyFactPreviews
@Composable
private fun DocumentIssueAnotherGuardPreview() =
    PreviewHost(previewState(WorklistState.AUTHORIZED, showDuplicateDialog = true))

@EasyFactPreviews
@Composable
private fun DocumentIssueAnotherFailedPreview() =
    PreviewHost(previewState(WorklistState.AUTHORIZED, issueFailed = true))

@EasyFactPreviews
@Composable
private fun DocumentNotFoundPreview() = PreviewHost(DocumentUiState(loading = false, notFound = true))

@EasyFactPreviews
@Composable
private fun DocumentLoadFailedPreview() = PreviewHost(DocumentUiState(loading = false, loadFailed = true))
