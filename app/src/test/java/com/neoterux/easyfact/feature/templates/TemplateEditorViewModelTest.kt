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

package com.neoterux.easyfact.feature.templates

import androidx.lifecycle.viewModelScope
import com.neoterux.easyfact.core.log.LogSink
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.data.repository.CustomerRepository
import com.neoterux.easyfact.data.repository.TemplateRig
import com.neoterux.easyfact.feature.templates.domain.EditorStep
import com.neoterux.easyfact.feature.templates.domain.OverviewRow
import com.neoterux.easyfact.feature.templates.domain.TemplateInput
import com.neoterux.easyfact.feature.templates.domain.TemplateSaveError
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.feature.templates.ui.TemplateEditorEvent
import com.neoterux.easyfact.feature.templates.ui.TemplateEditorTarget
import com.neoterux.easyfact.feature.templates.ui.TemplateEditorUiState
import com.neoterux.easyfact.feature.templates.ui.TemplateEditorViewModel
import com.neoterux.easyfact.invoicing.mapping.PaymentMethod
import com.neoterux.easyfact.invoicing.result.Outcome
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The template editor's state holder (TMPL-01..07), over a real in-memory Room database and the real
 * repositories on a fixed clock. Everything runs on one unconfined test dispatcher; Room's writes run on its own
 * executor, so a test waits for the state or the event it expects instead of assuming a call has finished when it
 * returns, and every view model's scope is cancelled before the database closes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TemplateEditorViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val collectors = CoroutineScope(Job() + Dispatchers.Unconfined)
    private val created = mutableListOf<TemplateEditorViewModel>()
    private val clock = Clock.fixed(Instant.parse("2026-10-05T15:00:00Z"), ZoneOffset.UTC)
    private val logged = CopyOnWriteArrayList<String>()
    private val logger = Logger(LogSink { _, _, message -> logged += message })

    private lateinit var rig: TemplateRig
    private lateinit var customers: CustomerRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        rig = TemplateRig()
        customers = CustomerRepository(rig.db, clock)
    }

    @After
    fun tearDown() {
        created.forEach { it.viewModelScope.cancel() }
        collectors.cancel()
        rig.close()
        Dispatchers.resetMain()
    }

    private fun viewModel(
        target: TemplateEditorTarget,
        save: suspend (TemplateInput) -> Outcome<Long, TemplateSaveError> = rig.repository::save,
    ): TemplateEditorViewModel = TemplateEditorViewModel(
        target = target,
        getTemplate = rig.repository::get,
        saveTemplate = save,
        observeCustomers = customers::observeAll,
        logger = logger,
    ).also { created += it }

    private fun eventsOf(model: TemplateEditorViewModel): Channel<TemplateEditorEvent> {
        val received = Channel<TemplateEditorEvent>(Channel.UNLIMITED)
        collectors.launch { model.events.collect { received.send(it) } }
        return received
    }

    /** Waits until the template has loaded and the customer list has arrived and been applied. */
    private suspend fun TemplateEditorViewModel.settled(): TemplateEditorUiState =
        uiState.first { !it.loading && !it.saving && it.customers.isNotEmpty() }

    @Test
    fun tracer_aTemplateBuiltStepByStepInMemoryIsSavedAndReloadsCleanWithAStableLineId() = runTest {
        val customerId = rig.customer()
        val model = viewModel(TemplateEditorTarget(templateId = null, customerId = customerId, copyOfTemplateId = null))
        val events = eventsOf(model)

        val opened = model.settled().model!!
        assertEquals(EditorStep.OVERVIEW, opened.step)
        assertTrue(opened.rowReady(OverviewRow.CUSTOMER))
        assertFalse(opened.rowReady(OverviewRow.NAME_TYPE))
        assertFalse(opened.rowReady(OverviewRow.LINES))
        assertEquals(PaymentMethod.OTHER_WITH_FINANCIAL_SYSTEM, opened.applied.paymentMethod)
        assertNull(opened.applied.creditTerm)
        assertFalse(opened.canSave)
        assertEquals(listOf(OverviewRow.NAME_TYPE, OverviewRow.LINES), opened.missingRows())
        assertFalse("nothing typed yet", opened.dirty)

        model.openStep(EditorStep.NAME_TYPE)
        model.onNameChange("Servicios profesionales mensuales")
        model.onStrategyChange(TemplateStrategy.ITEMISED)
        model.applyStep()
        val named = model.uiState.value.model!!
        assertEquals(EditorStep.OVERVIEW, named.step)
        assertTrue(named.rowReady(OverviewRow.NAME_TYPE))
        assertTrue(named.dirty)

        model.openStep(EditorStep.LINES)
        model.addLine()
        assertEquals(EditorStep.LINE_TEXT, model.uiState.value.model!!.step)
        assertEquals(0, model.uiState.value.model!!.stepIndex)
        model.onLineCodeChange("{YY}{MM}")
        model.onLineDescriptionChange("Servicios profesionales {Month_name} {YYYY}")
        model.applyStep()
        assertEquals(EditorStep.LINE_PRICE, model.uiState.value.model!!.step)
        assertEquals(0, model.uiState.value.model!!.stepIndex)

        model.onLinePriceChange("40,00")
        assertEquals("the field keeps the text as typed", "40,00", model.uiState.value.priceText)
        model.onLineIvaChoose("0")
        model.applyStep()
        val lined = model.uiState.value.model!!
        assertEquals(EditorStep.LINES, lined.step)
        assertTrue(lined.rowReady(OverviewRow.CUSTOMER))
        assertTrue(lined.rowReady(OverviewRow.NAME_TYPE))
        assertTrue(lined.rowReady(OverviewRow.LINES))
        assertTrue(lined.canSave)
        assertEquals(BigDecimal("40.00"), lined.applied.lines.single().unitPrice)

        model.applyStep()
        assertEquals(EditorStep.OVERVIEW, model.uiState.value.model!!.step)
        model.save()
        val saved = events.receive()

        assertTrue(saved is TemplateEditorEvent.Saved)
        val stored = rig.repository.get((saved as TemplateEditorEvent.Saved).id)
        assertNotNull(stored)
        val reloaded = model.uiState.first { !it.saving }.model!!
        assertNotNull("a saved line has a stable id", reloaded.applied.lines.single().id)
        assertEquals(stored!!.toInput(), reloaded.saved)
        assertEquals(stored.toInput(), reloaded.applied)
        assertFalse("the reloaded template is not dirty", reloaded.dirty)
        assertTrue("a saved, clean template can be duplicated", reloaded.canDuplicate)
        assertNull(model.uiState.value.failure)
    }
}
