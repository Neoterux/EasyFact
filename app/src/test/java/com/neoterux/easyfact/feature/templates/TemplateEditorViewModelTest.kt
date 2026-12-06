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
import com.neoterux.easyfact.core.ui.DecimalInput
import com.neoterux.easyfact.data.local.invoice.InvoiceStatus
import com.neoterux.easyfact.data.repository.BillingCutoffRepository
import com.neoterux.easyfact.data.repository.CustomerRepository
import com.neoterux.easyfact.data.repository.TemplateRig
import com.neoterux.easyfact.data.repository.line
import com.neoterux.easyfact.data.repository.templateInput
import com.neoterux.easyfact.feature.templates.domain.EditorModel
import com.neoterux.easyfact.feature.templates.domain.EditorStep
import com.neoterux.easyfact.feature.templates.domain.ExtraField
import com.neoterux.easyfact.feature.templates.domain.OverviewRow
import com.neoterux.easyfact.feature.templates.domain.TemplateFieldError
import com.neoterux.easyfact.feature.templates.domain.TemplateInput
import com.neoterux.easyfact.feature.templates.domain.TemplateSaveError
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.feature.templates.ui.CustomerChoice
import com.neoterux.easyfact.feature.templates.ui.EditorFailure
import com.neoterux.easyfact.feature.templates.ui.OverviewDetail
import com.neoterux.easyfact.feature.templates.ui.OverviewRows
import com.neoterux.easyfact.feature.templates.ui.TemplateEditorEvent
import com.neoterux.easyfact.feature.templates.ui.TemplateEditorTarget
import com.neoterux.easyfact.feature.templates.ui.TemplateEditorUiState
import com.neoterux.easyfact.feature.templates.ui.TemplateEditorViewModel
import com.neoterux.easyfact.feature.templates.ui.afterSave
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
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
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
    private lateinit var cutoff: BillingCutoffRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        rig = TemplateRig()
        customers = CustomerRepository(rig.db, clock)
        cutoff = BillingCutoffRepository(rig.db, clock)
    }

    @After
    fun tearDown() {
        // Cancel and then JOIN every scope before the database closes and Main is reset: the view model collects a Room
        // flow, whose producer finishes on a worker thread and resumes its parent on Main. Resetting Main first leaves
        // that completion to throw into whichever test class runs next ("uncaught exceptions before the test").
        runBlocking {
            withTimeout(TEARDOWN_TIMEOUT_MS) {
                created.forEach { it.viewModelScope.coroutineContext.job.cancelAndJoin() }
                collectors.coroutineContext.job.cancelAndJoin()
            }
        }
        rig.close()
        Dispatchers.resetMain()
    }

    private fun viewModel(
        target: TemplateEditorTarget,
        save: suspend (TemplateInput) -> Outcome<Long, TemplateSaveError> = rig.repository::save,
        duplicate: suspend (Long, String) -> Outcome<TemplateInput, TemplateSaveError> = rig.repository::duplicate,
    ): TemplateEditorViewModel = TemplateEditorViewModel(
        target = target,
        copySuffix = COPY_SUFFIX,
        getTemplate = rig.repository::get,
        saveTemplate = save,
        duplicateTemplate = duplicate,
        observeCustomers = customers::observeAll,
        defaultPeriod = cutoff::defaultPeriodNow,
        clock = clock,
        logger = logger,
    ).also { created += it }

    @Test
    fun aSavedNewTemplateOrCopyIsReachedByItsStoredIdAfterTheProcessIsRecreated() {
        val stored = TemplateEditorTarget(templateId = 7, customerId = null, copyOfTemplateId = null)

        assertEquals(stored, newFor(null).afterSave(7))
        assertEquals(stored, newFor(3).afterSave(7))
        assertEquals(stored, copyOf(2).afterSave(7))
    }

    @Test
    fun aTargetThatAlreadyNamesATemplateIsKeptAfterASave() {
        assertEquals(editing(5), editing(5).afterSave(5))
    }

    private fun newFor(customerId: Long?) = TemplateEditorTarget(templateId = null, customerId = customerId, copyOfTemplateId = null)

    private fun editing(templateId: Long) = TemplateEditorTarget(templateId = templateId, customerId = null, copyOfTemplateId = null)

    private fun copyOf(templateId: Long) = TemplateEditorTarget(templateId = null, customerId = null, copyOfTemplateId = templateId)

    /** Stores a complete itemised template through the real repository and returns its id. */
    private suspend fun storedTemplate(customerId: Long, name: String = "Servicios profesionales mensuales"): Long =
        (rig.repository.save(templateInput(customerId = customerId, name = name)) as Outcome.Ok).value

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

    @Test
    fun aNewTemplateSavedOnceAndReopenedByTheKeyAfterRestoreIsUpdatedNotDuplicated() = runTest {
        val customerId = rig.customer()
        val original = newFor(customerId)
        val first = viewModel(original)
        val firstEvents = eventsOf(first)
        first.settled()
        first.openStep(EditorStep.NAME_TYPE)
        first.onNameChange("Servicios profesionales mensuales")
        first.onStrategyChange(TemplateStrategy.ITEMISED)
        first.applyStep()
        first.openStep(EditorStep.LINES)
        first.addLine()
        first.onLineCodeChange("{YY}{MM}")
        first.onLineDescriptionChange("Servicios profesionales {Month_name} {YYYY}")
        first.applyStep()
        first.onLinePriceChange("40,00")
        first.onLineIvaChoose("0")
        first.applyStep()
        first.applyStep()
        first.save()
        val id = (firstEvents.receive() as TemplateEditorEvent.Saved).id

        // The back stack key was replaced by the stored id, so a recreated process builds the editor from it.
        val restored = viewModel(original.afterSave(id))
        val loaded = restored.settled().model!!
        assertEquals(id, loaded.saved?.id)
        val restoredEvents = eventsOf(restored)
        restored.openStep(EditorStep.NAME_TYPE)
        restored.onNameChange("Servicios profesionales trimestrales")
        restored.applyStep()
        restored.save()
        assertEquals(TemplateEditorEvent.Saved(id), restoredEvents.receive())

        assertEquals(1, rig.repository.observeAll().first().size)
    }

    // --- The customer picker, the locks and the budget -----------------------------------------------------------

    @Test
    fun theCustomerStepListsActiveCustomersAndConsumidorFinalAndNeverAnArchivedOne() = runTest {
        val active = rig.customer()
        val archived = rig.customer(archivedFrom = "2026-09")

        val state = viewModel(newFor(active)).settled()

        val ids = state.customers.map { it.id }
        assertTrue(active in ids)
        assertFalse(archived in ids)
        assertTrue("consumidor final is offered", state.customers.any { it.builtIn })
    }

    @Test
    fun aCustomerThatIsArchivedOrUnknownCannotBeChosenFromThePicker() = runTest {
        val active = rig.customer()
        val archived = rig.customer(archivedFrom = "2026-09")
        val model = viewModel(newFor(active))
        model.settled()

        model.openStep(EditorStep.CUSTOMER)
        model.onCustomerChoose(archived)
        model.onCustomerChoose(987_654)

        assertEquals(active, model.uiState.value.model!!.stepEdit.customerId)
    }

    @Test
    fun aNewEditorOpenedWithoutACustomerStartsOnTheCustomerStep() = runTest {
        rig.customer()

        val opened = viewModel(newFor(null)).settled().model!!

        assertEquals(EditorStep.CUSTOMER, opened.step)
        assertFalse(opened.rowReady(OverviewRow.CUSTOMER))
    }

    @Test
    fun anAuthorizedInvoiceLocksTheCustomerButADraftDoesNot() = runTest {
        val customer = rig.customer()
        val withAuthorized = storedTemplate(customer, "Autorizada")
        val withDraft = storedTemplate(customer, "Borrador")
        rig.invoice(withAuthorized, customer, InvoiceStatus.AUTHORIZED_NAME)
        rig.invoice(withDraft, customer, InvoiceStatus.DRAFT_NAME)

        val locked = viewModel(editing(withAuthorized)).settled().model!!
        val open = viewModel(editing(withDraft)).settled().model!!

        assertTrue(locked.customerLocked)
        assertFalse(open.customerLocked)
    }

    @Test
    fun theCustomerOfALockedTemplateDoesNotChangeFromTheEditor() = runTest {
        val customer = rig.customer()
        val other = rig.customer()
        val id = storedTemplate(customer)
        rig.invoice(id, customer, InvoiceStatus.AUTHORIZED_NAME)
        val model = viewModel(editing(id))
        model.settled()

        model.openStep(EditorStep.CUSTOMER)
        model.onCustomerChoose(other)

        assertEquals(customer, model.uiState.value.model!!.stepEdit.customerId)
    }

    @Test
    fun theStrategyIsLockedOnASavedTemplateAndFreeOnANewOne() = runTest {
        val customer = rig.customer()
        val saved = viewModel(editing(storedTemplate(customer))).settled().model!!
        val new = viewModel(newFor(customer)).settled().model!!

        assertTrue(saved.strategyLocked)
        assertFalse(new.strategyLocked)
    }

    @Test
    fun theStrategyOfASavedTemplateDoesNotChangeThroughTheViewModel() = runTest {
        val id = storedTemplate(rig.customer())
        val model = viewModel(editing(id))
        model.settled()

        model.openStep(EditorStep.NAME_TYPE)
        model.onStrategyChange(TemplateStrategy.LUMP_SUM)

        assertEquals(TemplateStrategy.ITEMISED, model.uiState.value.model!!.stepEdit.strategy)
    }

    @Test
    fun theExtraFieldBudgetFollowsTheChosenCustomer() = runTest {
        val full = rig.customer(address = "Test Street 1", phone = "0000000")
        val bare = rig.customer()
        val model = viewModel(newFor(null))
        model.settled()

        model.onCustomerChoose(full)
        model.applyStep()
        model.openStep(EditorStep.EXTRA_FIELDS)
        repeat(3) { model.addField() }
        assertEquals("11 slots with address and phone, minus 3 fields", 8, model.uiState.value.model!!.remainingSlots())
        model.applyStep()

        model.openStep(EditorStep.CUSTOMER)
        model.onCustomerChoose(bare)
        assertEquals("two more slots without them", 10, model.uiState.value.model!!.remainingSlots())
        assertEquals(bare, model.uiState.value.model!!.stepEdit.customerId)
    }

    @Test
    fun anExtraFieldCannotBeAddedAtZeroSlots() = runTest {
        val full = rig.customer(address = "Test Street 1", phone = "0000000")
        val model = viewModel(newFor(full))
        model.settled()

        model.openStep(EditorStep.EXTRA_FIELDS)
        repeat(15) { model.addField() }

        val state = model.uiState.value.model!!
        assertEquals(11, state.stepEdit.extraFields.size)
        assertEquals(0, state.remainingSlots())
    }

    @Test
    fun aCustomerArchivedSinceIsStillNamedButNotOfferedAndASaveIsRefusedWithAMessage() = runTest {
        val customer = rig.customer()
        val id = storedTemplate(customer)
        customers.archive(customer)

        val model = viewModel(editing(id))
        val opened = model.settled()
        assertEquals("Test Customer S.A.", opened.customerName)
        assertFalse(customer in opened.customers.map(CustomerChoice::id))

        model.openStep(EditorStep.NAME_TYPE)
        model.onNameChange("Nuevo nombre")
        model.applyStep()
        model.save()
        val refused = model.uiState.first { !it.saving }

        assertEquals(EditorFailure.CustomerNotAvailable, refused.failure)
        assertEquals("the edit is kept", "Nuevo nombre", refused.model!!.applied.name)
        assertTrue(refused.model.dirty)
    }

    // --- The preview ---------------------------------------------------------------------------------------------

    @Test
    fun thePreviewMonthStartsOnTheWorklistsDefaultPeriodAndHasNoForwardLimit() = runTest {
        val customer = rig.customer()
        val model = viewModel(newFor(customer))
        val start = cutoff.defaultPeriodNow()

        assertEquals(start, model.settled().previewMonth)
        repeat(14) { model.onNextPreviewMonth() }
        assertEquals(start.plusMonths(14), model.uiState.value.previewMonth)
        repeat(30) { model.onPreviousPreviewMonth() }
        assertEquals(start.minusMonths(16), model.uiState.value.previewMonth)
    }

    @Test
    fun thePreviewFollowsTheMonthAndTheEditInProgress() = runTest {
        val customer = rig.customer()
        val id = storedTemplate(customer)
        val model = viewModel(editing(id))
        val start = cutoff.defaultPeriodNow()
        val first = model.settled()

        val yy = "%02d".format(start.year % 100)
        val mm = "%02d".format(start.monthValue)
        assertEquals(yy + mm, first.preview!!.lines.first().first.text)

        model.onNextPreviewMonth()
        val next = start.plusMonths(1)
        assertEquals(
            "%02d%02d".format(next.year % 100, next.monthValue),
            model.uiState.value.preview!!.lines.first().first.text,
        )

        model.openStep(EditorStep.LINE_TEXT, 0)
        model.onLineCodeChange("{PREFIX}-{YY}")
        val live = model.uiState.value
        assertEquals(listOf("PREFIX"), live.preview!!.lines.first().first.unknownTokens)
        assertEquals("the applied template is untouched", "{YY}{MM}", live.model!!.applied.lines.first().codePattern)

        model.discardStep()
        assertTrue(model.uiState.value.preview!!.lines.first().first.unknownTokens.isEmpty())
    }

    @Test
    fun thePreviewUsesTheChosenCustomersIdentificationAndFollowsASwitch() = runTest {
        val first = rig.customer()
        val second = rig.customer()
        val model = viewModel(newFor(first))
        val choices = model.settled().customers.associateBy { it.id }
        model.openStep(EditorStep.LINES)
        model.addLine()
        model.onLineCodeChange("{CUSTOMER_ID}")
        model.onLineDescriptionChange("Servicio")
        model.applyStep()
        model.applyStep()
        model.applyStep()
        val before = model.uiState.value.preview!!.lines.single().first.text

        model.openStep(EditorStep.CUSTOMER)
        model.onCustomerChoose(second)
        val after = model.uiState.value.preview!!.lines.single().first.text

        assertEquals(choices.getValue(first).identification, before)
        assertEquals(choices.getValue(second).identification, after)
    }

    // --- Typed fields --------------------------------------------------------------------------------------------

    @Test
    fun tracer_typingAPriceWithCentsOneKeyAtATimeShowsAndStoresWhatWasTyped() = runTest {
        val id = storedTemplate(rig.customer())
        val model = viewModel(editing(id))
        model.settled()

        model.openStep(EditorStep.LINE_PRICE, 0)
        for (typed in listOf("", "1", "12", "12,", "12,5")) {
            model.onLinePriceChange(typed)
            assertEquals("after typing \"$typed\" the field shows it", typed, model.uiState.value.priceText)
        }
        assertEquals(BigDecimal("12.5"), model.uiState.value.model!!.stepEdit.lines[0].unitPrice)
    }

    @Test
    fun thePriceFieldKeepsWhatWasTypedAndIsRefilledFromTheLineWhenReopened() = runTest {
        val id = storedTemplate(rig.customer())
        val model = viewModel(editing(id))
        model.settled()

        model.openStep(EditorStep.LINE_PRICE, 0)
        assertEquals("40,00", model.uiState.value.priceText)
        model.onLinePriceChange("12,")
        assertEquals("a trailing separator survives", "12,", model.uiState.value.priceText)
        assertEquals(0, BigDecimal("12").compareTo(model.uiState.value.model!!.stepEdit.lines[0].unitPrice))
        model.onLinePriceChange("12,555x")
        assertEquals("a third decimal is kept as typed", "12,555", model.uiState.value.priceText)
        assertNull("and is never stored as a price", model.uiState.value.model!!.stepEdit.lines[0].unitPrice)
        model.onLinePriceChange("12,5556")
        assertEquals("a flagged price follows what is typed", "12,5556", model.uiState.value.priceText)
        assertNull(model.uiState.value.model!!.stepEdit.lines[0].unitPrice)
        assertTrue(DecimalInput.isFlagged(model.uiState.value.priceText))
        model.onLinePriceChange("")
        assertEquals("a flagged price can be cleared", "", model.uiState.value.priceText)
        assertNull(model.uiState.value.model!!.stepEdit.lines[0].unitPrice)
    }

    @Test
    fun aCommaTypedAfterAZeroOrIntoAnEmptyFieldIsKeptSoCentsCanBeTyped() = runTest {
        val id = storedTemplate(rig.customer())
        val model = viewModel(editing(id))
        model.settled()

        model.openStep(EditorStep.LINE_PRICE, 0)
        for (typed in listOf("", "0", "0,", "0,5")) {
            model.onLinePriceChange(typed)
            assertEquals("after typing \"$typed\" the field shows it", typed, model.uiState.value.priceText)
        }
        assertEquals(BigDecimal("0.5"), model.uiState.value.model!!.stepEdit.lines[0].unitPrice)

        for (typed in listOf("", ",", ",5")) {
            model.onLinePriceChange(typed)
            assertEquals("after typing \"$typed\" the field shows it", typed, model.uiState.value.priceText)
        }
        assertEquals(BigDecimal("0.5"), model.uiState.value.model!!.stepEdit.lines[0].unitPrice)
    }

    @Test
    fun aGroupedPriceTypedOneKeyAtATimeEndsLikeThePastedPrice() = runTest {
        val id = storedTemplate(rig.customer())
        val model = viewModel(editing(id))
        model.settled()

        model.openStep(EditorStep.LINE_PRICE, 0)
        model.onLinePriceChange("")
        val full = "1.234,50"
        for (length in 1..full.length) {
            val typed = full.take(length)
            model.onLinePriceChange(typed)
            assertEquals("after typing \"$typed\" the field shows it", typed, model.uiState.value.priceText)
            if (typed == "1.234") {
                assertNull("three digits after one period are a typing state, never stored", model.uiState.value.model!!.stepEdit.lines[0].unitPrice)
                assertTrue(DecimalInput.isFlagged(model.uiState.value.priceText))
            }
        }
        val typedText = model.uiState.value.priceText
        val typedPrice = model.uiState.value.model!!.stepEdit.lines[0].unitPrice
        assertEquals(BigDecimal("1234.50"), typedPrice)

        model.onLinePriceChange("")
        model.onLinePriceChange(full)
        assertEquals(typedText, model.uiState.value.priceText)
        assertEquals(typedPrice, model.uiState.value.model!!.stepEdit.lines[0].unitPrice)
    }

    @Test
    fun aStoredPriceWithOnlyTrailingZerosPastTwoDecimalsOpensAsTwoDecimalsUnflagged() = runTest {
        val customer = rig.customer()
        val id = (rig.repository.save(templateInput(customerId = customer, lines = listOf(line(price = "12.500")))) as Outcome.Ok).value
        val model = viewModel(editing(id))
        model.settled()

        model.openStep(EditorStep.LINE_PRICE, 0)

        assertEquals("12,50", model.uiState.value.priceText)
        assertFalse(DecimalInput.isFlagged(model.uiState.value.priceText))
        assertEquals(0, BigDecimal("12.5").compareTo(model.uiState.value.model!!.stepEdit.lines[0].unitPrice))
    }

    @Test
    fun theCreditTermIsDaysOnlyDigitsAndIsRefusedOnSaveUntilItHasDays() = runTest {
        val id = storedTemplate(rig.customer())
        val model = viewModel(editing(id))
        model.settled()

        model.openStep(EditorStep.PAYMENT)
        model.onCreditToggle(true)
        model.applyStep()
        model.save()
        val refused = model.uiState.first { !it.saving }
        assertEquals(listOf<TemplateFieldError>(TemplateFieldError.CreditTermOutOfRange), refused.fieldErrors)
        assertNull("a refusal is a field error, not the failure slot", refused.failure)
        assertTrue("the edit is kept", refused.model!!.applied.creditTerm != null)

        model.openStep(EditorStep.PAYMENT)
        assertEquals("", model.uiState.value.creditDaysText)
        model.onCreditDaysChange("3a0")
        assertEquals("30", model.uiState.value.creditDaysText)
        assertEquals(30, model.uiState.value.model!!.stepEdit.creditTerm!!.days)
        assertTrue("an edit clears the old faults", model.uiState.value.fieldErrors.isEmpty())
        model.applyStep()
        model.save()
        assertNull(model.uiState.first { !it.saving }.failure)
        assertEquals(30, rig.repository.get(id)!!.creditTerm!!.days)
    }

    @Test
    fun pastedCreditDaysBeyondFourDigitsAreKeptAndRefusedNeverCutToAValidTerm() = runTest {
        val id = storedTemplate(rig.customer())
        val storedTerm = rig.repository.get(id)!!.creditTerm
        val model = viewModel(editing(id))
        model.settled()

        model.openStep(EditorStep.PAYMENT)
        model.onCreditToggle(true)
        for (pasted in listOf("12345", (Int.MAX_VALUE.toLong() + 1).toString(), "99999999999999999999")) {
            model.onCreditDaysChange(pasted)
            assertEquals("every pasted digit is kept", pasted, model.uiState.value.creditDaysText)
            val days = model.uiState.value.model!!.stepEdit.creditTerm!!.days
            assertTrue("\"$pasted\" is never stored as a valid term, got $days", days !in 1..9999)
            model.applyStep()
            val overview = model.uiState.value.model!!
            assertEquals("the overview payment row shows what was typed", pasted, shownCreditDays(overview))
            model.save()
            val refused = model.uiState.first { !it.saving }
            assertEquals(listOf<TemplateFieldError>(TemplateFieldError.CreditTermOutOfRange), refused.fieldErrors)
            assertEquals("a refused save stores nothing", storedTerm, rig.repository.get(id)!!.creditTerm)
            model.openStep(EditorStep.PAYMENT)
            assertEquals("reopening the step shows what was typed", pasted, model.uiState.value.creditDaysText)
        }
        model.onCreditDaysChange("9999")
        assertEquals(9999, model.uiState.value.model!!.stepEdit.creditTerm!!.days)
        model.applyStep()
        assertNull("a representable value drops the typed overflow", overviewPayment(model.uiState.value.model!!).creditDaysTyped)
        assertEquals(9999, overviewPayment(model.uiState.value.model!!).creditDays)
    }

    /** The days the overview payment row shows: the typed digits when they overflow, else the number. */
    private fun shownCreditDays(model: EditorModel): String? =
        overviewPayment(model).let { it.creditDaysTyped ?: it.creditDays?.toString() }

    private fun overviewPayment(model: EditorModel): OverviewDetail.Payment =
        OverviewRows.build(model, null, null).first { it.row == OverviewRow.PAYMENT }.detail as OverviewDetail.Payment

    @Test
    fun anUnappliedCreditOverflowIsDroppedOnDiscardAndATogglePastItClearsTheText() = runTest {
        val id = storedTemplate(rig.customer())
        val model = viewModel(editing(id))
        model.settled()

        model.openStep(EditorStep.PAYMENT)
        model.onCreditToggle(true)
        model.onCreditDaysChange("30")
        model.applyStep()

        model.openStep(EditorStep.PAYMENT)
        model.onCreditDaysChange("99999999999999999999")
        assertEquals("99999999999999999999", model.uiState.value.creditDaysText)

        model.discardStep()
        assertEquals(EditorStep.OVERVIEW, model.uiState.value.model!!.step)
        assertNull("an unapplied overflow is not on the overview", overviewPayment(model.uiState.value.model!!).creditDaysTyped)

        model.openStep(EditorStep.PAYMENT)
        assertEquals("reopening the step shows the applied days", "30", model.uiState.value.creditDaysText)
        assertNull(overviewPayment(model.uiState.value.model!!).creditDaysTyped)

        model.onCreditToggle(false)
        assertEquals("", model.uiState.value.creditDaysText)
        model.onCreditToggle(true)
        assertEquals("a toggle back on starts with no days typed", "", model.uiState.value.creditDaysText)
        assertNull(model.uiState.value.model!!.stepCreditOverflow)
        model.applyStep()
        assertNull(overviewPayment(model.uiState.value.model!!).creditDaysTyped)
    }

    @Test
    fun aCreditDaysEditThatLeavesTheTermUnchangedKeepsItsTextAndOnlyAChangeClearsTheFaults() = runTest {
        val id = storedTemplate(rig.customer())
        val model = viewModel(editing(id))
        model.settled()

        model.openStep(EditorStep.PAYMENT)
        model.onCreditToggle(true)
        model.applyStep()
        model.save()
        val refused = model.uiState.first { !it.saving }
        val fault = listOf<TemplateFieldError>(TemplateFieldError.CreditTermOutOfRange)
        assertEquals(fault, refused.fieldErrors)

        model.openStep(EditorStep.PAYMENT)
        assertEquals("", model.uiState.value.creditDaysText)
        model.onCreditDaysChange("0")
        assertEquals("0", model.uiState.value.creditDaysText)
        assertEquals(0, model.uiState.value.model!!.stepEdit.creditTerm!!.days)
        assertEquals("a keystroke that leaves the days equal keeps the faults", fault, model.uiState.value.fieldErrors)
        model.onCreditDaysChange("")
        assertEquals("", model.uiState.value.creditDaysText)
        assertEquals(0, model.uiState.value.model!!.stepEdit.creditTerm!!.days)
        assertEquals(fault, model.uiState.value.fieldErrors)
        model.onCreditDaysChange("30")
        assertEquals("30", model.uiState.value.creditDaysText)
        assertEquals(30, model.uiState.value.model!!.stepEdit.creditTerm!!.days)
        assertTrue("a keystroke that changes the days clears the faults", model.uiState.value.fieldErrors.isEmpty())
    }

    @Test
    fun aCreditToggleThatLeavesTheTermUnchangedKeepsTheDaysTextShown() = runTest {
        val id = storedTemplate(rig.customer())
        val model = viewModel(editing(id))
        model.settled()

        model.openStep(EditorStep.PAYMENT)
        model.onCreditToggle(true)
        assertEquals("", model.uiState.value.creditDaysText)
        assertEquals(0, model.uiState.value.model!!.stepEdit.creditTerm!!.days)
        model.onCreditDaysChange("12")
        assertEquals("12", model.uiState.value.creditDaysText)
        assertEquals(12, model.uiState.value.model!!.stepEdit.creditTerm!!.days)
        model.onCreditToggle(true)
        assertEquals("a toggle that leaves the term on keeps its days text", "12", model.uiState.value.creditDaysText)
        assertEquals(12, model.uiState.value.model!!.stepEdit.creditTerm!!.days)
        model.onCreditToggle(false)
        assertNull(model.uiState.value.model!!.stepEdit.creditTerm)
        assertEquals("", model.uiState.value.creditDaysText)
        model.onCreditToggle(true)
        assertEquals(0, model.uiState.value.model!!.stepEdit.creditTerm!!.days)
        assertEquals("", model.uiState.value.creditDaysText)
    }

    @Test
    fun anExtraFieldIsEditedByIndexAndSavedInOrder() = runTest {
        val id = storedTemplate(rig.customer())
        val model = viewModel(editing(id))
        model.settled()

        model.openStep(EditorStep.EXTRA_FIELDS)
        model.addField()
        model.addField()
        model.onFieldNameChange(0, "Referencia")
        model.onFieldValueChange(0, "{YYYY}-{MM}")
        model.onFieldNameChange(1, "Contrato")
        model.onFieldValueChange(1, "A")
        model.removeField(5)
        model.applyStep()
        model.save()
        model.uiState.first { !it.saving }

        assertEquals(
            listOf(ExtraField("Referencia", "{YYYY}-{MM}"), ExtraField("Contrato", "A")),
            rig.repository.get(id)!!.extraFields,
        )
    }

    // --- Duplicate -----------------------------------------------------------------------------------------------

    @Test
    fun duplicateOnASavedCleanTemplateAsksForACopyAndTheCopyStartsUnsavedAndFree() = runTest {
        val customer = rig.customer()
        val other = rig.customer()
        val id = storedTemplate(customer, "Servicios")
        rig.invoice(id, customer, InvoiceStatus.AUTHORIZED_NAME)
        val original = viewModel(editing(id))
        val originalEvents = eventsOf(original)
        assertTrue(original.settled().model!!.canDuplicate)

        original.duplicate()
        assertEquals(TemplateEditorEvent.OpenCopy(id), originalEvents.receive())

        val copy = viewModel(copyOf(id))
        val opened = copy.settled().model!!
        assertNull("a copy has never been saved", opened.saved)
        assertEquals("Servicios$COPY_SUFFIX", opened.applied.name)
        assertEquals(customer, opened.applied.customerId)
        assertTrue(opened.applied.lines.all { it.id == null })
        assertEquals(2, opened.applied.lines.size)
        assertFalse(opened.dirty)
        assertFalse("the original's lock is not inherited", opened.customerLocked)
        assertFalse(opened.strategyLocked)
        assertEquals(EditorStep.OVERVIEW, opened.step)

        copy.openStep(EditorStep.CUSTOMER)
        copy.onCustomerChoose(other)
        assertEquals("the customer is switchable", other, copy.uiState.value.model!!.stepEdit.customerId)
        copy.applyStep()
        copy.openStep(EditorStep.NAME_TYPE)
        copy.onStrategyChange(TemplateStrategy.LUMP_SUM)
        assertEquals("the strategy is free on a copy", TemplateStrategy.LUMP_SUM, copy.uiState.value.model!!.stepEdit.strategy)
        copy.discardStep()

        val copyEvents = eventsOf(copy)
        copy.save()
        val savedEvent = copyEvents.receive() as TemplateEditorEvent.Saved
        assertTrue("a new template", savedEvent.id != id)
        val stored = rig.repository.get(savedEvent.id)!!
        assertEquals(other, stored.customerId)
        assertEquals("the original is untouched", customer, rig.repository.get(id)!!.customerId)
        assertTrue(copy.uiState.value.model!!.strategyLocked)
        assertTrue(stored.lines.none { line -> line.id in rig.repository.get(id)!!.lines.map { it.id } })
    }

    @Test
    fun duplicateIsNotOfferedWhileThereAreUnsavedChanges() = runTest {
        val id = storedTemplate(rig.customer())
        val model = viewModel(editing(id))
        val events = eventsOf(model)
        model.settled()
        model.openStep(EditorStep.NAME_TYPE)
        model.onNameChange("Changed")
        model.applyStep()

        model.duplicate()

        assertTrue(events.tryReceive().isFailure)
        assertNull(model.uiState.value.failure)
        assertFalse(model.uiState.value.saving)
    }

    @Test
    fun duplicateIsNotOfferedOnATemplateThatWasNeverSaved() = runTest {
        val model = viewModel(newFor(rig.customer()))
        val events = eventsOf(model)
        model.settled()

        model.duplicate()

        assertTrue(events.tryReceive().isFailure)
    }

    @Test
    fun aDuplicateThatFailsGoesToTheFailureSlotAndKeepsTheEditor() = runTest {
        val id = storedTemplate(rig.customer())
        var mode = "refuse"
        val model = viewModel(
            editing(id),
            duplicate = { _, _ ->
                if (mode == "throw") error("storage") else Outcome.Err(TemplateSaveError.RolledBack)
            },
        )
        val events = eventsOf(model)
        val before = model.settled().model

        model.duplicate()
        assertEquals(EditorFailure.DuplicateFailed, model.uiState.value.failure)
        mode = "throw"
        model.duplicate()

        assertEquals(EditorFailure.DuplicateFailed, model.uiState.value.failure)
        assertEquals(before, model.uiState.value.model)
        assertFalse(model.uiState.value.saving)
        assertTrue(events.tryReceive().isFailure)
    }

    @Test
    fun aCopyThatCannotBeBuiltLeavesTheEditorOnTheFailureSlot() = runTest {
        val state = viewModel(copyOf(987_654)).uiState.first { !it.loading }

        assertTrue(state.loadFailed)
        assertEquals(EditorFailure.DuplicateFailed, state.failure)
        assertNull(state.model)
    }

    // --- Save failures -------------------------------------------------------------------------------------------

    @Test
    fun aSaveTheRepositoryRefusesShowsInTheFailureSlotKeepsEveryEditAndALaterSaveClearsIt() = runTest {
        val customer = rig.customer()
        val id = storedTemplate(customer)
        var answer: suspend (TemplateInput) -> Outcome<Long, TemplateSaveError> =
            { Outcome.Err(TemplateSaveError.StrategyLocked) }
        val model = viewModel(editing(id), save = { answer(it) })
        val events = eventsOf(model)
        model.settled()
        model.openStep(EditorStep.NAME_TYPE)
        model.onNameChange("Edited name")
        model.applyStep()
        val edited = model.uiState.value.model

        model.save()
        assertEquals(EditorFailure.StrategyLocked, model.uiState.value.failure)
        assertEquals("every edit is kept", edited, model.uiState.value.model)

        answer = { Outcome.Err(TemplateSaveError.CustomerLocked) }
        model.save()
        assertEquals(EditorFailure.CustomerLocked, model.uiState.value.failure)

        answer = { Outcome.Err(TemplateSaveError.CustomerNotAvailable) }
        model.save()
        assertEquals(EditorFailure.CustomerNotAvailable, model.uiState.value.failure)

        answer = { error("storage is full") }
        model.save()
        assertEquals(EditorFailure.SaveFailed, model.uiState.value.failure)
        assertEquals(edited, model.uiState.value.model)
        assertTrue(events.tryReceive().isFailure)

        answer = rig.repository::save
        model.save()
        val done = model.uiState.first { !it.saving && it.failure == null }
        assertEquals(TemplateEditorEvent.Saved(id), events.receive())
        assertEquals("Edited name", rig.repository.get(id)!!.name)
        assertFalse(done.model!!.dirty)
    }

    @Test
    fun aSaveIsOnlyAttemptedWhenTheThreeRequiredRowsAreReady() = runTest {
        var calls = 0
        val model = viewModel(newFor(rig.customer()), save = { calls++; Outcome.Ok(1L) })
        model.settled()

        model.save()

        assertEquals(0, calls)
    }

    // --- Back ----------------------------------------------------------------------------------------------------

    @Test
    fun backOnACleanOverviewLeavesAndOnADirtyOneAsksFirst() = runTest {
        val customer = rig.customer()
        val clean = viewModel(newFor(customer))
        val cleanEvents = eventsOf(clean)
        clean.settled()
        clean.onBack()
        assertEquals(TemplateEditorEvent.Close, cleanEvents.receive())
        assertFalse(clean.uiState.value.showDiscardDialog)

        val dirty = viewModel(newFor(customer))
        val dirtyEvents = eventsOf(dirty)
        dirty.settled()
        dirty.openStep(EditorStep.NAME_TYPE)
        dirty.onNameChange("Typed")
        dirty.applyStep()
        dirty.onBack()
        assertTrue(dirty.uiState.value.showDiscardDialog)
        assertTrue(dirtyEvents.tryReceive().isFailure)

        dirty.onDiscardDismiss()
        assertFalse(dirty.uiState.value.showDiscardDialog)
        assertEquals("the edit is still there", "Typed", dirty.uiState.value.model!!.applied.name)

        dirty.onBack()
        dirty.onDiscardConfirm()
        assertEquals(TemplateEditorEvent.Close, dirtyEvents.receive())
    }

    @Test
    fun backInsideAStepDropsThatStepsEditsAndShowsTheOverview() = runTest {
        val model = viewModel(newFor(rig.customer()))
        val events = eventsOf(model)
        model.settled()
        model.openStep(EditorStep.NAME_TYPE)
        model.onNameChange("Never applied")

        model.onBack()

        val state = model.uiState.value.model!!
        assertEquals(EditorStep.OVERVIEW, state.step)
        assertEquals("", state.applied.name)
        assertFalse(model.uiState.value.showDiscardDialog)
        assertTrue(events.tryReceive().isFailure)
    }

    // --- Redaction -----------------------------------------------------------------------------------------------

    @Test
    fun theStateAndTheChoicesNeverPrintCustomerOrPatternText() = runTest {
        val model = viewModel(editing(storedTemplate(rig.customer())))
        val state = model.settled()

        assertEquals("TemplateEditorUiState(redacted)", state.toString())
        assertEquals("CustomerChoice(redacted)", state.customers.first().toString())
        assertFalse(state.model.toString().contains("Servicios"))
    }

    private companion object {
        const val COPY_SUFFIX = " (copia)"
        const val TEARDOWN_TIMEOUT_MS = 10_000L
    }
}
