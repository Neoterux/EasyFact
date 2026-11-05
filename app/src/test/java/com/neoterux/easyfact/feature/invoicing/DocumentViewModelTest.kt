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

package com.neoterux.easyfact.feature.invoicing

import androidx.lifecycle.viewModelScope
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.log.LogSink
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.core.ui.NoticeTone
import com.neoterux.easyfact.data.local.invoice.InvoiceStatus
import com.neoterux.easyfact.data.repository.DocumentRepository
import com.neoterux.easyfact.data.repository.DraftRepository
import com.neoterux.easyfact.data.repository.TemplateRig
import com.neoterux.easyfact.data.repository.templateInput
import com.neoterux.easyfact.feature.invoicing.domain.DraftId
import com.neoterux.easyfact.feature.invoicing.domain.OpenDraftError
import com.neoterux.easyfact.feature.invoicing.ui.DocumentEvent
import com.neoterux.easyfact.feature.invoicing.ui.DocumentTarget
import com.neoterux.easyfact.feature.invoicing.ui.DocumentUiState
import com.neoterux.easyfact.feature.invoicing.ui.DocumentViewModel
import com.neoterux.easyfact.feature.invoicing.ui.documentNoticeOf
import com.neoterux.easyfact.feature.invoicing.ui.offersIssueAnother
import com.neoterux.easyfact.feature.worklist.domain.WorklistState
import com.neoterux.easyfact.invoicing.result.Outcome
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
import kotlinx.coroutines.flow.first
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The document screen's state holder (UI-SPEC S3, D-13, ISSUE-03) over a real in-memory Room database and the real
 * repositories. The screen is read-only except for "issue another", which must always pass the duplicate guard, so the
 * tests check what is stored as well as what is shown. Room runs its queries on its own executor, so a test waits for
 * the state it expects instead of assuming a call has finished when it returns.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DocumentViewModelTest {

    private val zone = ZoneId.of("America/Guayaquil")
    private val clock = Clock.fixed(Instant.parse("2026-11-05T15:00:00Z"), zone)
    private val dispatcher = UnconfinedTestDispatcher()
    private val created = mutableListOf<DocumentViewModel>()
    private val collectors = CoroutineScope(dispatcher + Job())
    private val logged = CopyOnWriteArrayList<String>()
    private val logger = Logger(LogSink { _, _, message -> logged += message })

    private lateinit var rig: TemplateRig
    private lateinit var documents: DocumentRepository
    private lateinit var drafts: DraftRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        rig = TemplateRig()
        documents = DocumentRepository(rig.db)
        drafts = DraftRepository(rig.db, clock)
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
        documentId: Long,
        openOrCreate: suspend (Long, YearMonth, Boolean) -> Outcome<DraftId, OpenDraftError> =
            drafts::openOrCreate,
    ): DocumentViewModel {
        val model = DocumentViewModel(
            target = DocumentTarget(documentId),
            observeSummary = documents::observeSummary,
            openOrCreate = openOrCreate,
            logger = logger,
        )
        created += model
        // A standing collector keeps the model's flows hot between the waits below.
        collectors.launch { model.uiState.collect {} }
        return model
    }

    private suspend fun DocumentViewModel.ready(condition: (DocumentUiState) -> Boolean = { true }) =
        uiState.first { !it.loading && condition(it) }

    private fun eventsOf(model: DocumentViewModel): Channel<DocumentEvent> {
        val received = Channel<DocumentEvent>(Channel.UNLIMITED)
        collectors.launch { model.events.collect { received.send(it) } }
        return received
    }

    /** A saved template with a document of [status] in [month]; returns the template, customer and document ids. */
    private suspend fun documentOf(status: String, month: String = "2026-09", archivedFrom: String? = null): Triple<Long, Long, Long> {
        val customerId = rig.customer()
        val templateId = (rig.repository.save(templateInput(customerId)) as Outcome.Ok).value
        val documentId = rig.invoice(templateId, customerId, status, month)
        // Archived afterwards: a template cannot be saved for a customer that is already archived.
        if (archivedFrom != null) rig.db.customerDao().setArchivedFrom(customerId, archivedFrom, 1)
        return Triple(templateId, customerId, documentId)
    }

    private suspend fun storedCount(templateId: Long, month: String): Int =
        rig.db.invoiceDao().forTemplateAndMonth(templateId, month).size

    // --- What each state shows ------------------------------------------------------------------------------

    @Test
    fun aSubmittedDocumentIsInProgressWithTheNeutralNoticeAndNoIssueAnother() = runTest {
        val (_, _, documentId) = documentOf(InvoiceStatus.SUBMITTED.name)
        val model = viewModel(documentId)

        val state = model.ready()

        assertEquals(WorklistState.IN_PROGRESS, state.summary!!.state)
        assertEquals("Test Customer S.A.", state.summary!!.customerName)
        assertEquals("Servicios profesionales mensuales", state.summary!!.templateName)
        assertEquals(YearMonth.of(2026, 9), state.summary!!.month)
        assertEquals(NoticeTone.NEUTRAL, documentNoticeOf(WorklistState.IN_PROGRESS)!!.tone)
        assertEquals(R.string.review_document_in_progress, documentNoticeOf(WorklistState.IN_PROGRESS)!!.text)
        assertFalse(offersIssueAnother(WorklistState.IN_PROGRESS))
    }

    @Test
    fun aReturnedDocumentNeedsAttentionWithTheAttentionNotice() = runTest {
        val (_, _, documentId) = documentOf(InvoiceStatus.RETURNED.name)
        val model = viewModel(documentId)

        val state = model.ready()

        assertEquals(WorklistState.NEEDS_ATTENTION, state.summary!!.state)
        assertEquals(NoticeTone.ATTENTION, documentNoticeOf(WorklistState.NEEDS_ATTENTION)!!.tone)
        assertEquals(R.string.review_document_needs_attention, documentNoticeOf(WorklistState.NEEDS_ATTENTION)!!.text)
        assertFalse(offersIssueAnother(WorklistState.NEEDS_ATTENTION))
    }

    @Test
    fun anAuthorizedDocumentIsAuthorizedWithTheNeutralNoticeAndTheIssueAnotherAction() = runTest {
        val (_, _, documentId) = documentOf(InvoiceStatus.AUTHORIZED_NAME)
        val model = viewModel(documentId)

        val state = model.ready()

        assertEquals(WorklistState.AUTHORIZED, state.summary!!.state)
        assertEquals(NoticeTone.NEUTRAL, documentNoticeOf(WorklistState.AUTHORIZED)!!.tone)
        assertEquals(R.string.review_document_authorized, documentNoticeOf(WorklistState.AUTHORIZED)!!.text)
        assertTrue(offersIssueAnother(WorklistState.AUTHORIZED))
    }

    @Test
    fun everyStateThatIsNotCommittedHasNoNoticeAndNoIssueAnother() {
        for (state in listOf(WorklistState.DUE, WorklistState.DRAFT, WorklistState.SKIPPED)) {
            assertNull("notice of $state", documentNoticeOf(state))
            assertFalse(offersIssueAnother(state))
        }
    }

    @Test
    fun aMissingDocumentIsNotFound() = runTest {
        val model = viewModel(documentId = 9999)

        val state = model.ready()

        assertTrue(state.notFound)
        assertNull(state.summary)
        assertFalse(state.loadFailed)
    }

    @Test
    fun theStateNeverPrintsTheCustomerName() = runTest {
        val (_, _, documentId) = documentOf(InvoiceStatus.AUTHORIZED_NAME)
        val model = viewModel(documentId)

        val state = model.ready()

        assertFalse(state.toString().contains("Test Customer"))
        assertFalse(state.summary.toString().contains("Test Customer"))
    }

    // --- Issue another: always behind the guard -------------------------------------------------------------

    @Test
    fun issueAnotherOpensTheGuardAndCreatesNoDraft() = runTest {
        val (templateId, _, documentId) = documentOf(InvoiceStatus.AUTHORIZED_NAME)
        val model = viewModel(documentId)
        model.ready()

        model.onIssueAnother()

        assertTrue(model.ready { it.showDuplicateDialog }.showDuplicateDialog)
        assertNull(drafts.findDraft(templateId, YearMonth.of(2026, 9)))
        assertEquals(1, storedCount(templateId, "2026-09"))
    }

    @Test
    fun decliningTheGuardWritesNothing() = runTest {
        val (templateId, _, documentId) = documentOf(InvoiceStatus.AUTHORIZED_NAME)
        val model = viewModel(documentId)
        model.ready()
        model.onIssueAnother()
        model.ready { it.showDuplicateDialog }

        model.onDismissIssue()

        assertFalse(model.ready { !it.showDuplicateDialog }.showDuplicateDialog)
        assertNull(drafts.findDraft(templateId, YearMonth.of(2026, 9)))
        assertEquals(1, storedCount(templateId, "2026-09"))
    }

    @Test
    fun confirmingTheGuardCreatesTheDraftAndOpensItsReview() = runTest {
        val (templateId, _, documentId) = documentOf(InvoiceStatus.AUTHORIZED_NAME)
        val model = viewModel(documentId)
        val events = eventsOf(model)
        model.ready()
        model.onIssueAnother()
        model.ready { it.showDuplicateDialog }

        model.onConfirmIssue()

        assertEquals(DocumentEvent.OpenReview(templateId, "2026-09"), events.receive())
        assertNotNull(drafts.findDraft(templateId, YearMonth.of(2026, 9)))
        assertEquals(2, storedCount(templateId, "2026-09"))
        assertFalse(model.ready().issueFailed)
    }

    @Test
    fun confirmingWithoutTheGuardOpenNeverCreatesADraft() = runTest {
        val (templateId, _, documentId) = documentOf(InvoiceStatus.AUTHORIZED_NAME)
        val calls = AtomicInteger()
        val model = viewModel(documentId) { _, _, _ ->
            calls.incrementAndGet()
            Outcome.Err(OpenDraftError.TemplateNotFound)
        }
        model.ready()

        model.onConfirmIssue()

        assertEquals(0, calls.get())
        assertNull(drafts.findDraft(templateId, YearMonth.of(2026, 9)))
    }

    @Test
    fun issueAnotherIsIgnoredWhenTheDocumentIsNotAuthorized() = runTest {
        val (templateId, _, documentId) = documentOf(InvoiceStatus.SUBMITTED.name)
        val model = viewModel(documentId)
        model.ready()

        model.onIssueAnother()
        model.onConfirmIssue()

        assertFalse(model.ready().showDuplicateDialog)
        assertNull(drafts.findDraft(templateId, YearMonth.of(2026, 9)))
        assertEquals(1, storedCount(templateId, "2026-09"))
    }

    @Test
    fun theConfirmationAsksForTheSecondDocumentAndNothingElseDoes() = runTest {
        val (templateId, _, documentId) = documentOf(InvoiceStatus.AUTHORIZED_NAME)
        val asked = CopyOnWriteArrayList<Boolean>()
        val model = viewModel(documentId) { template, month, confirmedSecond ->
            asked += confirmedSecond
            drafts.openOrCreate(template, month, confirmedSecond)
        }
        val events = eventsOf(model)
        model.ready()

        model.onIssueAnother()
        model.ready { it.showDuplicateDialog }
        model.onDismissIssue()
        model.onIssueAnother()
        model.ready { it.showDuplicateDialog }
        assertTrue(asked.isEmpty())
        model.onConfirmIssue()
        events.receive()

        assertEquals(listOf(true), asked.toList())
        assertEquals(templateId, rig.db.invoiceDao().forTemplateAndMonth(templateId, "2026-09").last().templateId)
    }

    // --- Failures are shown inline --------------------------------------------------------------------------

    @Test
    fun aRefusalFromTheRepositoryIsShownInlineAndCreatesNothing() = runTest {
        // The customer is archived from this very month, so the repository refuses a new document.
        val (templateId, _, documentId) = documentOf(InvoiceStatus.AUTHORIZED_NAME, archivedFrom = "2026-09")
        val model = viewModel(documentId)
        val events = eventsOf(model)
        model.ready()
        model.onIssueAnother()
        model.ready { it.showDuplicateDialog }

        model.onConfirmIssue()

        val state = model.ready { it.issueFailed }
        assertTrue(state.issueFailed)
        assertFalse(state.showDuplicateDialog)
        assertNull(drafts.findDraft(templateId, YearMonth.of(2026, 9)))
        assertTrue(events.tryReceive().isFailure)
    }

    @Test
    fun anExceptionIsShownInlineAndLoggedWithAConstantMessage() = runTest {
        val (_, _, documentId) = documentOf(InvoiceStatus.AUTHORIZED_NAME)
        val model = viewModel(documentId) { _, _, _ -> error("Test Customer S.A. broke") }
        model.ready()
        model.onIssueAnother()
        model.ready { it.showDuplicateDialog }

        model.onConfirmIssue()

        assertTrue(model.ready { it.issueFailed }.issueFailed)
        assertTrue(logged.isNotEmpty())
        assertTrue(logged.none { it.contains("Test Customer") })
    }

    @Test
    fun askingAgainClearsTheEarlierFailure() = runTest {
        val (_, _, documentId) = documentOf(InvoiceStatus.AUTHORIZED_NAME)
        val model = viewModel(documentId) { _, _, _ -> Outcome.Err(OpenDraftError.TemplateNotFound) }
        model.ready()
        model.onIssueAnother()
        model.ready { it.showDuplicateDialog }
        model.onConfirmIssue()
        model.ready { it.issueFailed }

        model.onIssueAnother()

        val state = model.ready { it.showDuplicateDialog }
        assertFalse(state.issueFailed)
    }
}
