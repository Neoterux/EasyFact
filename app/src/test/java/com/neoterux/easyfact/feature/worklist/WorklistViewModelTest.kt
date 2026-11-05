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
import com.neoterux.easyfact.data.repository.BillingCutoffRepository
import com.neoterux.easyfact.data.repository.CustomerRepository
import com.neoterux.easyfact.data.repository.DraftRepository
import com.neoterux.easyfact.data.repository.TemplateRig
import com.neoterux.easyfact.data.repository.WorklistRepository
import com.neoterux.easyfact.data.repository.templateInput
import com.neoterux.easyfact.feature.worklist.domain.WorklistRow
import com.neoterux.easyfact.feature.worklist.domain.WorklistState
import com.neoterux.easyfact.feature.worklist.domain.WorklistSummary
import com.neoterux.easyfact.feature.worklist.ui.RowWrites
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
    ): WorklistViewModel {
        val model = WorklistViewModel(
            defaultPeriod = cutoff.observeDefaultPeriod(),
            observePage = worklist::observeMonth,
            customers = customers.observeAll(),
            templates = rig.repository.observeAll(),
            readiness = readiness,
            writes = RowWrites(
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
}
