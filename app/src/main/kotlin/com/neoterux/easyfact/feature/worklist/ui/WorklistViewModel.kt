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

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.data.repository.BillingCutoffRepository
import com.neoterux.easyfact.data.repository.CustomerRepository
import com.neoterux.easyfact.data.repository.DraftRepository
import com.neoterux.easyfact.data.repository.TemplateRepository
import com.neoterux.easyfact.data.repository.WorklistRepository
import com.neoterux.easyfact.feature.customers.domain.Customer
import com.neoterux.easyfact.feature.invoicing.domain.DraftId
import com.neoterux.easyfact.feature.invoicing.domain.DraftWriteError
import com.neoterux.easyfact.feature.invoicing.domain.OpenDraftError
import com.neoterux.easyfact.feature.invoicing.domain.SkipError
import com.neoterux.easyfact.feature.setup.domain.ReadinessUseCase
import com.neoterux.easyfact.feature.templates.domain.Template
import com.neoterux.easyfact.feature.worklist.domain.OpenRowDecision
import com.neoterux.easyfact.feature.worklist.domain.OverflowAction
import com.neoterux.easyfact.feature.worklist.domain.RowAction
import com.neoterux.easyfact.feature.worklist.domain.WorklistPage
import com.neoterux.easyfact.feature.worklist.domain.WorklistRow
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.ItemState
import com.neoterux.easyfact.invoicing.setup.ReadinessItemId
import com.neoterux.easyfact.invoicing.setup.ReadinessReport
import com.neoterux.easyfact.invoicing.setup.Severity
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.YearMonth
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The four writes a worklist row can start, as plain functions so a test can hand the model one that refuses or
 * throws. Production binds them to [DraftRepository].
 */
internal class RowWrites(
    val openOrCreate: suspend (templateId: Long, month: YearMonth, confirmedSecond: Boolean) -> Outcome<DraftId, OpenDraftError>,
    val skip: suspend (templateId: Long, month: YearMonth, discardDraft: Boolean) -> Outcome<Unit, SkipError>,
    val restore: suspend (templateId: Long, month: YearMonth) -> Unit,
    val discard: suspend (draftId: DraftId) -> Outcome<Unit, DraftWriteError>,
)

/**
 * The state holder of the Facturas home screen (UI-SPEC S1, ISSUE-01, ISSUE-03): the month's checklist, the month
 * switcher, the readiness banner and every row action.
 *
 * What a tap or an overflow item means is decided once, by [OpenRowDecision]; this model only carries the decision
 * out. A write that needs the user's agreement waits for [onDialogConfirm], and the one place a second document is
 * ever requested is that confirmation. Any refusal or exception from a write leaves the row as it was and becomes a
 * [RowFailure]; repeating the same action is the retry.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class WorklistViewModel internal constructor(
    private val defaultPeriod: Flow<YearMonth>,
    private val observePage: (month: YearMonth, defaultPeriod: YearMonth) -> Flow<WorklistPage>,
    customers: Flow<List<Customer>>,
    templates: Flow<List<Template>>,
    readiness: Flow<ReadinessReport>,
    private val writes: RowWrites,
    private val clock: Clock,
    private val logger: Logger,
) : ViewModel() {

    @Inject
    constructor(
        worklist: WorklistRepository,
        cutoff: BillingCutoffRepository,
        drafts: DraftRepository,
        customers: CustomerRepository,
        templates: TemplateRepository,
        readiness: ReadinessUseCase,
        clock: Clock,
        logger: Logger,
    ) : this(
        defaultPeriod = cutoff.observeDefaultPeriod(),
        observePage = worklist::observeMonth,
        customers = customers.observeAll(),
        templates = templates.observeAll(),
        readiness = readiness.report,
        writes = RowWrites(
            openOrCreate = drafts::openOrCreate,
            skip = drafts::skip,
            restore = drafts::restore,
            discard = drafts::discard,
        ),
        clock = clock,
        logger = logger,
    )

    /** The month the user stepped to, or `null` while the screen follows the default period (D-02). */
    private val selected = MutableStateFlow<YearMonth?>(null)

    /** Bumped when the screen comes back to the front, so the default period is read again at that moment. */
    private val resumes = MutableStateFlow(0)

    private val failure = MutableStateFlow<RowFailure?>(null)
    private val dialog = MutableStateFlow<WorklistDialog?>(null)

    private val eventChannel = Channel<WorklistEvent>(Channel.BUFFERED)

    /** Where the route must go next, each delivered once. */
    val events: Flow<WorklistEvent> = eventChannel.receiveAsFlow()

    private data class Period(val shown: YearMonth, val default: YearMonth)

    /**
     * The shown month and the default period. Collecting [defaultPeriod] again on every resume recomputes it from the
     * clock, which the repository's own flow does not do at midnight.
     */
    private val period: StateFlow<Period?> = combine(
        resumes.flatMapLatest { defaultPeriod },
        selected,
    ) { default, chosen -> Period(shown = chosen ?: default, default = default) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    private class Shown(val period: Period, val page: WorklistPage)

    private class Facts(val shown: Shown, val customers: List<Customer>, val templates: List<Template>)

    private class Overlay(val missing: List<ReadinessItemId>, val failure: RowFailure?, val dialog: WorklistDialog?)

    val uiState: StateFlow<WorklistUiState> = combine(
        combine(
            period.filterNotNull().flatMapLatest { p -> observePage(p.shown, p.default).map { Shown(p, it) } },
            customers,
            templates,
        ) { shown, people, owned -> Facts(shown, people, owned) },
        combine(
            readiness.map<ReadinessReport, ReadinessReport?> { it }.catch { cause ->
                if (cause is CancellationException) throw cause
                logger.error(TAG, "readiness read failed", cause)
                emit(null)
            },
            failure,
            dialog,
        ) { report, failed, asking -> Overlay(missingSetup(report), failed, asking) },
    ) { facts, overlay -> build(facts, overlay) }
        .catch { cause ->
            if (cause is CancellationException) throw cause
            logger.error(TAG, "worklist read failed", cause)
            emit(WorklistUiState(loading = false, loadFailed = true))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), WorklistUiState())

    /** The screen came back to the front: read the default period again, because midnight may have passed. */
    fun onResume() {
        resumes.update { it + 1 }
    }

    /** One month earlier, without limit. */
    fun onPreviousMonth() {
        val current = period.value ?: return
        selected.value = current.shown.minusMonths(1)
    }

    /** One month later, up to the current calendar month; a later period has no meaning (D-06). */
    fun onNextMonth() {
        val current = period.value ?: return
        if (current.shown >= YearMonth.now(clock)) return
        selected.value = current.shown.plusMonths(1)
    }

    /** The row was tapped: open its draft or its document, or ask before restoring a skipped month (D-13). */
    fun onRowTap(row: WorklistRow) {
        when (val action = OpenRowDecision.onTap(row)) {
            is RowAction.OpenDraft -> viewModelScope.launch {
                openDraft(row, action.confirmedSecond, RowActionKind.OPEN)
            }
            is RowAction.OpenDocument -> send(WorklistEvent.OpenDocument(action.documentId))
            is RowAction.ConfirmRestore -> dialog.value = WorklistDialog.RestoreSkipped(row)
            is RowAction.ConfirmSecondDocument -> dialog.value = WorklistDialog.DuplicateGuard(row)
        }
    }

    /** An item of the row's overflow menu; an item the row's state does not offer is ignored. */
    fun onOverflow(row: WorklistRow, action: OverflowAction) {
        if (action !in OpenRowDecision.overflowActions(row)) return
        when (action) {
            OverflowAction.SKIP -> viewModelScope.launch { skip(row, discardDraft = false) }
            OverflowAction.SKIP_WITH_DRAFT -> dialog.value = WorklistDialog.SkipWithDraft(row)
            OverflowAction.DISCARD_DRAFT -> dialog.value = WorklistDialog.DiscardDraft(row)
            OverflowAction.ISSUE_ANOTHER -> onIssueAnother(row)
        }
    }

    /** "Issue another invoice" always asks first; no draft exists until [onDialogConfirm]. */
    fun onIssueAnother(row: WorklistRow) {
        if (OpenRowDecision.onIssueAnother(row) is RowAction.ConfirmSecondDocument) {
            dialog.value = WorklistDialog.DuplicateGuard(row)
        }
    }

    /** The user agreed to what the open dialog asks; this is the only place a second document is requested. */
    fun onDialogConfirm() {
        val asked = dialog.value ?: return
        dialog.value = null
        viewModelScope.launch {
            when (asked) {
                is WorklistDialog.DuplicateGuard ->
                    openDraft(asked.row, confirmedSecond = true, kind = RowActionKind.ISSUE_ANOTHER)
                is WorklistDialog.RestoreSkipped -> restore(asked.row)
                is WorklistDialog.SkipWithDraft -> skip(asked.row, discardDraft = true)
                is WorklistDialog.DiscardDraft -> discard(asked.row)
            }
        }
    }

    /** The user declined; nothing was written. */
    fun onDialogDismiss() {
        dialog.value = null
    }

    /** The screen was left: the failure notice does not outlive it. */
    fun onFailureCleared() {
        failure.value = null
    }

    private suspend fun openDraft(row: WorklistRow, confirmedSecond: Boolean, kind: RowActionKind) {
        val outcome = attempt(kind, row) { writes.openOrCreate(row.template.templateId, row.month, confirmedSecond) }
            ?: return
        when (outcome) {
            is Outcome.Ok -> {
                succeeded(kind, row)
                send(WorklistEvent.OpenReview(row.template.templateId, row.month.toString()))
            }
            is Outcome.Err -> {
                val error = outcome.error
                // Tapping a row steers to a document that is already in progress; "issue another" never does.
                if (kind == RowActionKind.OPEN && error is OpenDraftError.UnfinishedDocument) {
                    succeeded(kind, row)
                    send(WorklistEvent.OpenDocument(error.documentId))
                } else {
                    failed(kind, row)
                }
            }
        }
    }

    private suspend fun skip(row: WorklistRow, discardDraft: Boolean) {
        val outcome = attempt(RowActionKind.SKIP, row) {
            writes.skip(row.template.templateId, row.month, discardDraft)
        } ?: return
        settle(outcome, RowActionKind.SKIP, row)
    }

    private suspend fun restore(row: WorklistRow) {
        attempt(RowActionKind.RESTORE, row) { writes.restore(row.template.templateId, row.month) } ?: return
        succeeded(RowActionKind.RESTORE, row)
    }

    private suspend fun discard(row: WorklistRow) {
        val draftId = row.draftId
        if (draftId == null) {
            failed(RowActionKind.DISCARD, row)
            return
        }
        val outcome = attempt(RowActionKind.DISCARD, row) { writes.discard(DraftId(draftId)) } ?: return
        settle(outcome, RowActionKind.DISCARD, row)
    }

    private fun settle(outcome: Outcome<Unit, *>, kind: RowActionKind, row: WorklistRow) {
        when (outcome) {
            is Outcome.Ok -> succeeded(kind, row)
            is Outcome.Err -> failed(kind, row)
        }
    }

    /** Runs [write]; an exception other than cancellation is logged by kind and becomes the row's failure. */
    private suspend fun <T> attempt(kind: RowActionKind, row: WorklistRow, write: suspend () -> T): T? =
        try {
            write()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (@Suppress("TooGenericExceptionCaught") cause: Exception) {
            logger.error(TAG, "worklist ${kind.name.lowercase()} failed", cause)
            failed(kind, row)
            null
        }

    private fun failed(kind: RowActionKind, row: WorklistRow) {
        failure.value = RowFailure(kind, row.template.templateName)
    }

    /** Repeating the action that failed, and succeeding, clears its notice. */
    private fun succeeded(kind: RowActionKind, row: WorklistRow) {
        failure.update { shown ->
            if (shown != null && shown.action == kind && shown.templateName == row.template.templateName) null else shown
        }
    }

    private fun send(event: WorklistEvent) {
        eventChannel.trySend(event)
    }

    private fun missingSetup(report: ReadinessReport?): List<ReadinessItemId> =
        report?.items.orEmpty().filter { it.severity == Severity.HARD && it.state != ItemState.PASS }.map { it.id }

    private fun build(facts: Facts, overlay: Overlay): WorklistUiState {
        val shown = facts.shown.period.shown
        val page = facts.shown.page
        return WorklistUiState(
            loading = false,
            month = shown,
            canGoNext = shown < YearMonth.now(clock),
            page = page,
            missingSetup = overlay.missing,
            emptyKind = emptyKindOf(facts, page),
            failure = overlay.failure,
            dialog = overlay.dialog,
        )
    }

    /**
     * Why there are no rows, in the order the user can act on: no customer, then no template, then a past month
     * that simply lists nothing. A month with rows has no empty kind.
     */
    private fun emptyKindOf(facts: Facts, page: WorklistPage): EmptyKind? {
        if (page.rows.isNotEmpty()) return null
        val active = facts.customers.filter { it.archivedFrom == null }
        return when {
            active.none { !it.builtIn } -> EmptyKind.NO_CUSTOMERS
            facts.templates.none { template -> active.any { it.id == template.customerId } } -> EmptyKind.NO_TEMPLATES
            facts.shown.period.shown < facts.shown.period.default -> EmptyKind.PAST_MONTH_EMPTY
            else -> null
        }
    }

    private companion object {
        const val TAG = "Worklist"
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
