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

package com.neoterux.easyfact.feature.worklist

import androidx.lifecycle.viewModelScope
import com.neoterux.easyfact.core.log.LogSink
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.data.local.invoice.InvoiceStatus
import com.neoterux.easyfact.data.repository.BillingCutoffRepository
import com.neoterux.easyfact.data.repository.CustomerRepository
import com.neoterux.easyfact.data.repository.DraftRepository
import com.neoterux.easyfact.data.repository.TemplateRig
import com.neoterux.easyfact.data.repository.WorklistRepository
import com.neoterux.easyfact.data.repository.templateInput
import com.neoterux.easyfact.feature.worklist.domain.OverflowAction
import com.neoterux.easyfact.feature.worklist.domain.WorklistPage
import com.neoterux.easyfact.feature.worklist.domain.WorklistRow
import com.neoterux.easyfact.feature.worklist.domain.WorklistState
import com.neoterux.easyfact.feature.worklist.domain.WorklistSummary
import com.neoterux.easyfact.feature.worklist.ui.EmptyKind
import com.neoterux.easyfact.feature.worklist.ui.RowActionKind
import com.neoterux.easyfact.feature.worklist.ui.RowFailure
import com.neoterux.easyfact.feature.worklist.ui.RowWrites
import com.neoterux.easyfact.feature.worklist.ui.WorklistDialog
import com.neoterux.easyfact.feature.worklist.ui.WorklistEvent
import com.neoterux.easyfact.feature.worklist.ui.WorklistUiState
import com.neoterux.easyfact.feature.worklist.ui.WorklistViewModel
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.ItemState
import com.neoterux.easyfact.invoicing.setup.ReadinessItem
import com.neoterux.easyfact.invoicing.setup.ReadinessItemId
import com.neoterux.easyfact.invoicing.setup.ReadinessReason
import com.neoterux.easyfact.invoicing.setup.ReadinessReport
import com.neoterux.easyfact.invoicing.setup.Severity
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The Facturas home screen's state holder (UI-SPEC S1, ISSUE-01, ISSUE-03) over a real in-memory Room database and
 * the real repositories, with the readiness report supplied through the model's seam. Room runs its queries on its
 * own executor, so a test waits for the state it expects instead of assuming a call has finished when it returns.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WorklistViewModelTest {

    private val zone = ZoneId.of("America/Guayaquil")
    private val clock = Clock.fixed(Instant.parse("2026-11-05T15:00:00Z"), zone)
    private val dispatcher = UnconfinedTestDispatcher()
    private val created = mutableListOf<WorklistViewModel>()
    private val collectors = CoroutineScope(dispatcher + Job())
    private val logged = CopyOnWriteArrayList<String>()
    private val logger = Logger(LogSink { _, _, message -> logged += message })

    private lateinit var rig: TemplateRig
    private lateinit var worklist: WorklistRepository
    private lateinit var cutoff: BillingCutoffRepository
    private lateinit var drafts: DraftRepository
    private lateinit var customers: CustomerRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        rig = TemplateRig()
        worklist = WorklistRepository(rig.db, clock)
        cutoff = BillingCutoffRepository(rig.db, clock)
        drafts = DraftRepository(rig.db, clock)
        customers = CustomerRepository(rig.db, clock)
    }

    @After
    fun tearDown() {
        // Cancel and wait for every scope: a Room write started by a model must not outlive the database.
        collectors.cancel()
        runBlocking { created.forEach { it.viewModelScope.coroutineContext[Job]?.cancelAndJoin() } }
        rig.close()
        Dispatchers.resetMain()
    }

    private fun viewModel(
        readiness: Flow<ReadinessReport> = flowOf(report()),
        repository: DraftRepository = drafts,
        writes: RowWrites? = null,
        observePage: (YearMonth, YearMonth) -> Flow<WorklistPage> = worklist::observeMonth,
        defaultPeriod: Flow<YearMonth> = cutoff.observeDefaultPeriod(),
    ): WorklistViewModel {
        val model = WorklistViewModel(
            defaultPeriod = defaultPeriod,
            observePage = observePage,
            customers = customers.observeAll(),
            templates = rig.repository.observeAll(),
            readiness = readiness,
            writes = writes ?: RowWrites(
                openOrCreate = repository::openOrCreate,
                skip = repository::skip,
                restore = repository::restore,
                discard = repository::discard,
            ),
            clock = clock,
            logger = logger,
        )
        created += model
        // A standing collector keeps the model's flows hot between the waits below.
        collectors.launch { model.uiState.collect {} }
        return model
    }

    private suspend fun addTemplate(name: String = "Servicios profesionales mensuales"): Pair<Long, Long> {
        val customerId = rig.customer()
        val templateId = (rig.repository.save(templateInput(customerId, name = name)) as Outcome.Ok).value
        return customerId to templateId
    }

    private suspend fun WorklistViewModel.ready(condition: (WorklistUiState) -> Boolean = { true }) =
        uiState.first { !it.loading && !it.loadFailed && condition(it) }

    private fun eventsOf(model: WorklistViewModel): Channel<WorklistEvent> {
        val received = Channel<WorklistEvent>(Channel.UNLIMITED)
        collectors.launch { model.events.collect { received.send(it) } }
        return received
    }

    private fun WorklistUiState.only(): WorklistRow = page!!.rows.single()

    /** A report whose rows all pass, except those named in [failing]; the hard and soft rows keep their severity. */
    private fun report(vararg failing: ReadinessItemId): ReadinessReport {
        val failed = failing.toSet()
        val hard = listOf(
            ReadinessItemId.ISSUER,
            ReadinessItemId.CERTIFICATE,
            ReadinessItemId.CERTIFICATE_RUC,
            ReadinessItemId.SEQUENTIAL,
        )
        val soft = listOf(ReadinessItemId.CLOCK, ReadinessItemId.ENVIRONMENT)
        val items = hard.map { it to Severity.HARD }.plus(soft.map { it to Severity.SOFT }).map { (id, severity) ->
            val broken = id in failed
            ReadinessItem(
                id = id,
                severity = severity,
                state = if (broken) ItemState.FAIL else ItemState.PASS,
                reason = if (broken) ReadinessReason.CERTIFICATE_ABSENT else ReadinessReason.OK,
            )
        }
        return ReadinessReport(items)
    }

    @Test
    fun tracer_theHomeOpensOnTheDefaultMonthAndADueRowOpensItsDraft() = runTest {
        val (_, templateId) = addTemplate()
        val model = viewModel()
        val events = eventsOf(model)

        val state = model.ready { it.page?.rows?.size == 1 }

        assertEquals(YearMonth.of(2026, 10), state.month)
        assertTrue(state.canGoNext)
        assertEquals(WorklistState.DUE, state.only().state)
        assertEquals(WorklistSummary(issued = 0, total = 1, pending = 1, skipped = 0), state.page!!.summary)
        assertTrue(state.missingSetup.isEmpty())

        model.onRowTap(state.only())

        assertEquals(WorklistEvent.OpenReview(templateId, "2026-10"), events.receive())
        assertNotNull(drafts.findDraft(templateId, YearMonth.of(2026, 10)))
    }

    @Test
    fun theBannerNamesOnlyTheHardRowsThatDoNotPass() = runTest {
        addTemplate()
        val readiness = MutableStateFlow(
            report(ReadinessItemId.CERTIFICATE, ReadinessItemId.CLOCK),
        )
        val model = viewModel(readiness)

        val blocked = model.ready { it.missingSetup.isNotEmpty() }
        assertEquals(listOf(ReadinessItemId.CERTIFICATE), blocked.missingSetup)

        readiness.value = report()
        val clear = model.ready { it.missingSetup.isEmpty() }
        assertTrue(clear.missingSetup.isEmpty())
    }

    // --- Month switching and the empty kinds ---------------------------------------------------------------

    @Test
    fun theSwitcherStepsForwardOnlyToTheCurrentMonthAndBackWithoutLimit() = runTest {
        addTemplate()
        val model = viewModel()
        model.ready { it.month == YearMonth.of(2026, 10) }

        model.onNextMonth()
        val current = model.ready { it.month == YearMonth.of(2026, 11) }
        assertFalse(current.canGoNext)

        model.onNextMonth()
        assertEquals(YearMonth.of(2026, 11), model.ready { it.month == YearMonth.of(2026, 11) }.month)

        repeat(3) { model.onPreviousMonth() }
        val back = model.ready { it.month == YearMonth.of(2026, 8) }
        assertTrue(back.canGoNext)
    }

    @Test
    fun aPastMonthWithNoListedRowIsEmptyAsPastMonthAndKeepsTheSwitcherState() = runTest {
        addTemplate()
        val model = viewModel()
        model.ready { it.page?.rows?.size == 1 }

        model.onPreviousMonth()
        model.onPreviousMonth()
        val state = model.ready { it.month == YearMonth.of(2026, 8) }

        assertEquals(EmptyKind.PAST_MONTH_EMPTY, state.emptyKind)
        assertTrue(state.page!!.rows.isEmpty())
    }

    @Test
    fun noCustomerExceptConsumidorFinalIsNoCustomersThenACustomerWithoutATemplateIsNoTemplates() = runTest {
        val model = viewModel()
        assertEquals(EmptyKind.NO_CUSTOMERS, model.ready { it.emptyKind != null }.emptyKind)

        rig.customer()
        assertEquals(EmptyKind.NO_TEMPLATES, model.ready { it.emptyKind == EmptyKind.NO_TEMPLATES }.emptyKind)

        addTemplate()
        assertNull(model.ready { it.page?.rows?.size == 1 }.emptyKind)
    }

    // --- Row actions ------------------------------------------------------------------------------------

    @Test
    fun skippingADueRowIsImmediateAndTappingTheSkippedRowAsksBeforeRestoring() = runTest {
        addTemplate()
        val model = viewModel()
        val due = model.ready { it.page?.rows?.size == 1 }.only()

        model.onOverflow(due, OverflowAction.SKIP)
        val skipped = model.ready { it.page?.rows?.singleOrNull()?.state == WorklistState.SKIPPED }
        assertNull(skipped.dialog)
        assertEquals(WorklistSummary(issued = 0, total = 0, pending = 0, skipped = 1), skipped.page!!.summary)

        model.onRowTap(skipped.only())
        val asking = model.ready { it.dialog is WorklistDialog.RestoreSkipped }
        assertEquals(WorklistState.SKIPPED, asking.only().state)

        model.onDialogConfirm()
        val restored = model.ready { it.page?.rows?.singleOrNull()?.state == WorklistState.DUE }
        assertNull(restored.dialog)
    }

    @Test
    fun skippingARowWithADraftAsksFirstAndThenReplacesTheDraft() = runTest {
        val (_, templateId) = addTemplate()
        drafts.openOrCreate(templateId, YearMonth.of(2026, 10), confirmedSecond = false)
        val model = viewModel()
        val draft = model.ready { it.page?.rows?.singleOrNull()?.state == WorklistState.DRAFT }.only()

        model.onOverflow(draft, OverflowAction.SKIP_WITH_DRAFT)
        val asking = model.ready { it.dialog is WorklistDialog.SkipWithDraft }
        assertEquals(WorklistState.DRAFT, asking.only().state)
        assertNotNull(drafts.findDraft(templateId, YearMonth.of(2026, 10)))

        model.onDialogConfirm()
        model.ready { it.page?.rows?.singleOrNull()?.state == WorklistState.SKIPPED }
        assertNull(drafts.findDraft(templateId, YearMonth.of(2026, 10)))
    }

    @Test
    fun discardingADraftAsksFirstAndTheRowBecomesDueAgain() = runTest {
        val (_, templateId) = addTemplate()
        drafts.openOrCreate(templateId, YearMonth.of(2026, 10), confirmedSecond = false)
        val model = viewModel()
        val draft = model.ready { it.page?.rows?.singleOrNull()?.state == WorklistState.DRAFT }.only()

        model.onOverflow(draft, OverflowAction.DISCARD_DRAFT)
        model.ready { it.dialog is WorklistDialog.DiscardDraft }
        assertNotNull(drafts.findDraft(templateId, YearMonth.of(2026, 10)))

        model.onDialogConfirm()
        model.ready { it.page?.rows?.singleOrNull()?.state == WorklistState.DUE }
        assertNull(drafts.findDraft(templateId, YearMonth.of(2026, 10)))
    }

    @Test
    fun anOverflowItemTheStateDoesNotOfferIsIgnored() = runTest {
        addTemplate()
        val model = viewModel()
        val due = model.ready { it.page?.rows?.size == 1 }.only()

        model.onOverflow(due, OverflowAction.DISCARD_DRAFT)
        model.onOverflow(due, OverflowAction.SKIP_WITH_DRAFT)
        model.onOverflow(due, OverflowAction.ISSUE_ANOTHER)

        assertNull(model.ready().dialog)
        assertNull(model.ready().failure)
    }

    @Test
    fun issuingAnotherAfterAnAuthorizedDocumentAlwaysPassesTheGuardDialog() = runTest {
        val (customerId, templateId) = addTemplate()
        rig.invoice(templateId, customerId, InvoiceStatus.AUTHORIZED_NAME, "2026-10")
        val model = viewModel()
        val events = eventsOf(model)
        val authorized = model.ready { it.page?.rows?.singleOrNull()?.state == WorklistState.AUTHORIZED }.only()

        model.onIssueAnother(authorized)
        model.ready { it.dialog is WorklistDialog.DuplicateGuard }
        model.onDialogDismiss()
        assertNull(model.ready { it.dialog == null }.dialog)
        assertNull(drafts.findDraft(templateId, YearMonth.of(2026, 10)))

        model.onOverflow(authorized, OverflowAction.ISSUE_ANOTHER)
        model.ready { it.dialog is WorklistDialog.DuplicateGuard }
        assertNull(drafts.findDraft(templateId, YearMonth.of(2026, 10)))

        model.onDialogConfirm()
        assertEquals(WorklistEvent.OpenReview(templateId, "2026-10"), events.receive())
        assertNotNull(drafts.findDraft(templateId, YearMonth.of(2026, 10)))
    }

    @Test
    fun tappingARowThatIsInProgressOrAuthorizedOpensItsDocument() = runTest {
        val (customerId, templateId) = addTemplate()
        val invoiceId = rig.invoice(templateId, customerId, InvoiceStatus.SIGNED.name, "2026-10")
        val model = viewModel()
        val events = eventsOf(model)
        val row = model.ready { it.page?.rows?.singleOrNull()?.state == WorklistState.IN_PROGRESS }.only()

        model.onRowTap(row)

        assertEquals(WorklistEvent.OpenDocument(invoiceId), events.receive())
        assertNull(drafts.findDraft(templateId, YearMonth.of(2026, 10)))
    }

    @Test
    fun aStaleDueRowThatNowHasADocumentInProgressStillOpensThatDocument() = runTest {
        val (customerId, templateId) = addTemplate()
        val model = viewModel()
        val events = eventsOf(model)
        val due = model.ready { it.page?.rows?.size == 1 }.only()
        val invoiceId = rig.invoice(templateId, customerId, InvoiceStatus.SUBMITTED.name, "2026-10")

        model.onRowTap(due)

        assertEquals(WorklistEvent.OpenDocument(invoiceId), events.receive())
        assertNull(model.ready().failure)
    }

    // --- Failures: the row is left as it was and the same action retries -----------------------------------

    /** Writes whose first call throws and every later one reaches the real repository. */
    private fun flakyWrites(): RowWrites {
        val remaining = AtomicInteger(1)

        fun maybeFail() {
            if (remaining.getAndDecrement() > 0) throw IllegalStateException("synthetic failure text")
        }
        return RowWrites(
            openOrCreate = { template, month, second -> maybeFail(); drafts.openOrCreate(template, month, second) },
            skip = { template, month, discard -> maybeFail(); drafts.skip(template, month, discard) },
            restore = { template, month -> maybeFail(); drafts.restore(template, month) },
            discard = { id -> maybeFail(); drafts.discard(id) },
        )
    }

    private val templateName = "Servicios profesionales mensuales"

    @Test
    fun anErrorFromARowWriteIsNotShownAsARetryableNotice() {
        // An Error is not a failed row: it must escape the model's catch and reach the uncaught-exception path,
        // which runTest rethrows when the test body ends.
        val thrown = assertThrows(StackOverflowError::class.java) {
            runTest {
                addTemplate()
                val broken = RowWrites(
                    openOrCreate = { _, _, _ -> throw StackOverflowError("synthetic") },
                    skip = { template, month, discard -> drafts.skip(template, month, discard) },
                    restore = { template, month -> drafts.restore(template, month) },
                    discard = { id -> drafts.discard(id) },
                )
                val model = viewModel(writes = broken)
                val due = model.ready { it.page?.rows?.size == 1 }.only()

                model.onRowTap(due)

                assertNull(model.uiState.value.failure)
                assertTrue(logged.none { it.startsWith("worklist open failed") })
            }
        }
        assertEquals("synthetic", thrown.message)
    }

    @Test
    fun resumingWithAnUnchangedPeriodDoesNotResubscribeThePageQuery() = runTest {
        addTemplate()
        val subscriptions = AtomicInteger(0)
        val model = viewModel(
            defaultPeriod = flowOf(YearMonth.of(2026, 10)),
            observePage = { month, default ->
                worklist.observeMonth(month, default).onStart { subscriptions.incrementAndGet() }
            },
        )
        model.ready { it.page?.rows?.size == 1 }
        assertEquals(1, subscriptions.get())

        model.onResume()
        model.onResume()
        model.ready { it.page?.rows?.size == 1 }

        assertEquals(1, subscriptions.get())
    }

    @Test
    fun aFailedOpenNamesTheActionAndTheTemplateAndRepeatingTheTapClearsIt() = runTest {
        val (_, templateId) = addTemplate()
        val model = viewModel(writes = flakyWrites())
        val events = eventsOf(model)
        val due = model.ready { it.page?.rows?.size == 1 }.only()

        model.onRowTap(due)
        val failed = model.ready { it.failure != null }
        assertEquals(RowFailure(RowActionKind.OPEN, templateName), failed.failure)
        assertEquals(WorklistState.DUE, failed.only().state)
        assertNull(drafts.findDraft(templateId, YearMonth.of(2026, 10)))
        assertTrue(logged.any { it.startsWith("worklist open failed") })
        assertTrue(logged.none { it.contains("synthetic") })

        model.onRowTap(due)
        assertEquals(WorklistEvent.OpenReview(templateId, "2026-10"), events.receive())
        assertNull(model.ready { it.failure == null }.failure)
    }

    @Test
    fun aFailedSkipLeavesTheRowDueAndRepeatingItClearsTheNotice() = runTest {
        addTemplate()
        val model = viewModel(writes = flakyWrites())
        val due = model.ready { it.page?.rows?.size == 1 }.only()

        model.onOverflow(due, OverflowAction.SKIP)
        val failed = model.ready { it.failure != null }
        assertEquals(RowFailure(RowActionKind.SKIP, templateName), failed.failure)
        assertEquals(WorklistState.DUE, failed.only().state)

        model.onOverflow(due, OverflowAction.SKIP)
        val retried = model.ready { it.failure == null && it.page?.rows?.singleOrNull()?.state == WorklistState.SKIPPED }
        assertNull(retried.failure)
    }

    @Test
    fun aFailedRestoreLeavesTheRowSkippedAndRepeatingItClearsTheNotice() = runTest {
        val (_, templateId) = addTemplate()
        drafts.skip(templateId, YearMonth.of(2026, 10), discardDraft = false)
        val model = viewModel(writes = flakyWrites())
        val skipped = model.ready { it.page?.rows?.singleOrNull()?.state == WorklistState.SKIPPED }.only()

        model.onRowTap(skipped)
        model.ready { it.dialog is WorklistDialog.RestoreSkipped }
        model.onDialogConfirm()
        val failed = model.ready { it.failure != null }
        assertEquals(RowFailure(RowActionKind.RESTORE, templateName), failed.failure)
        assertNull(failed.dialog)
        assertEquals(WorklistState.SKIPPED, failed.only().state)

        model.onRowTap(skipped)
        model.ready { it.dialog is WorklistDialog.RestoreSkipped }
        model.onDialogConfirm()
        val retried = model.ready { it.failure == null && it.page?.rows?.singleOrNull()?.state == WorklistState.DUE }
        assertNull(retried.failure)
    }

    @Test
    fun aFailedDiscardLeavesTheDraftAndRepeatingItClearsTheNotice() = runTest {
        val (_, templateId) = addTemplate()
        drafts.openOrCreate(templateId, YearMonth.of(2026, 10), confirmedSecond = false)
        val model = viewModel(writes = flakyWrites())
        val draft = model.ready { it.page?.rows?.singleOrNull()?.state == WorklistState.DRAFT }.only()

        model.onOverflow(draft, OverflowAction.DISCARD_DRAFT)
        model.ready { it.dialog is WorklistDialog.DiscardDraft }
        model.onDialogConfirm()
        val failed = model.ready { it.failure != null }
        assertEquals(RowFailure(RowActionKind.DISCARD, templateName), failed.failure)
        assertEquals(WorklistState.DRAFT, failed.only().state)
        assertNotNull(drafts.findDraft(templateId, YearMonth.of(2026, 10)))

        model.onOverflow(draft, OverflowAction.DISCARD_DRAFT)
        model.ready { it.dialog is WorklistDialog.DiscardDraft }
        model.onDialogConfirm()
        val retried = model.ready { it.failure == null && it.page?.rows?.singleOrNull()?.state == WorklistState.DUE }
        assertNull(retried.failure)
    }

    @Test
    fun aFailedIssueAnotherCreatesNoDraftAndRepeatingItOpensTheReview() = runTest {
        val (customerId, templateId) = addTemplate()
        rig.invoice(templateId, customerId, InvoiceStatus.AUTHORIZED_NAME, "2026-10")
        val model = viewModel(writes = flakyWrites())
        val events = eventsOf(model)
        val authorized = model.ready { it.page?.rows?.singleOrNull()?.state == WorklistState.AUTHORIZED }.only()

        model.onIssueAnother(authorized)
        model.ready { it.dialog is WorklistDialog.DuplicateGuard }
        model.onDialogConfirm()
        val failed = model.ready { it.failure != null }
        assertEquals(RowFailure(RowActionKind.ISSUE_ANOTHER, templateName), failed.failure)
        assertEquals(WorklistState.AUTHORIZED, failed.only().state)
        assertNull(drafts.findDraft(templateId, YearMonth.of(2026, 10)))

        model.onIssueAnother(authorized)
        model.ready { it.dialog is WorklistDialog.DuplicateGuard }
        model.onDialogConfirm()
        assertEquals(WorklistEvent.OpenReview(templateId, "2026-10"), events.receive())
        assertNull(model.ready { it.failure == null }.failure)
    }

    @Test
    fun aRefusalFromTheRepositoryIsAFailureToo() = runTest {
        val (customerId, templateId) = addTemplate()
        val model = viewModel()
        val due = model.ready { it.page?.rows?.size == 1 }.only()
        // The list has not caught up yet: a document now exists, so the repository refuses to skip the month.
        rig.invoice(templateId, customerId, InvoiceStatus.AUTHORIZED_NAME, "2026-10")

        model.onOverflow(due, OverflowAction.SKIP)

        assertEquals(RowFailure(RowActionKind.SKIP, templateName), model.ready { it.failure != null }.failure)
    }

    @Test
    fun leavingTheScreenClearsTheFailureNotice() = runTest {
        addTemplate()
        val model = viewModel(writes = flakyWrites())
        val due = model.ready { it.page?.rows?.size == 1 }.only()
        model.onOverflow(due, OverflowAction.SKIP)
        model.ready { it.failure != null }

        model.onFailureCleared()

        assertNull(model.ready { it.failure == null }.failure)
    }

    @Test
    fun theStateNeverPrintsACustomerOrTemplateName() = runTest {
        addTemplate()
        val state = viewModel().ready { it.page?.rows?.size == 1 }

        assertEquals("WorklistUiState(redacted)", state.toString())
        assertFalse(state.only().toString().contains("Test Customer"))
        assertFalse(RowFailure(RowActionKind.OPEN, templateName).toString().contains("Servicios"))
    }
}
