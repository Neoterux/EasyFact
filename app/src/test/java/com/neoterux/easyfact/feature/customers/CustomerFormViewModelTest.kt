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

package com.neoterux.easyfact.feature.customers

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.neoterux.easyfact.core.log.LogSink
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.data.remote.LookupFailure
import com.neoterux.easyfact.data.remote.LookupResult
import com.neoterux.easyfact.data.remote.RucLookup
import com.neoterux.easyfact.data.remote.RucRecord
import com.neoterux.easyfact.data.repository.CustomerRepository
import com.neoterux.easyfact.data.repository.TemplateFieldCount
import com.neoterux.easyfact.feature.customers.domain.Customer
import com.neoterux.easyfact.feature.customers.domain.CustomerField
import com.neoterux.easyfact.feature.customers.domain.CustomerFieldError
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.domain.CustomerInput
import com.neoterux.easyfact.feature.customers.domain.CustomerSaveError
import com.neoterux.easyfact.feature.customers.domain.LookupState
import com.neoterux.easyfact.feature.customers.domain.NameSource
import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarning
import com.neoterux.easyfact.feature.customers.ui.CustomerFormEvent
import com.neoterux.easyfact.feature.customers.ui.CustomerFormTarget
import com.neoterux.easyfact.feature.customers.ui.CustomerFormViewModel
import com.neoterux.easyfact.feature.joinViewModelScopes
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
 * The customer form's state holder (CUST-01..07, D-15..D-20), over a real in-memory Room database and the real
 * [CustomerRepository], a fake lookup and a fixed clock. Everything runs on one unconfined test dispatcher; the
 * Room writes run on Room's own executor, so a test waits for the state or the event it expects rather than
 * assuming a call has finished when it returns.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CustomerFormViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val collectors = CoroutineScope(Job() + Dispatchers.Unconfined)
    private val created = mutableListOf<CustomerFormViewModel>()

    private lateinit var db: AppDatabase
    private lateinit var repository: CustomerRepository
    private val instant = Instant.parse("2026-10-05T15:00:00Z")
    private val clock = Clock.fixed(instant, ZoneOffset.UTC)
    private val lookup = FakeLookup()
    private val logged = CopyOnWriteArrayList<String>()
    private val logger = Logger(LogSink { _, _, message -> logged += message })
    private val ruc = SyntheticIdNumbers.privateRuc(5)

    /**
     * A lookup that records every call and can be held open. With [ignoreCancellation] it swallows the cancellation
     * that interrupts the hold and still answers, as a client that does not honour cancellation would, so a test
     * can prove a stale answer is discarded by its own check and not only by the job being cancelled.
     */
    private class FakeLookup : RucLookup {
        val calls = CopyOnWriteArrayList<String>()

        @Volatile var answer: (String) -> LookupResult = { queried ->
            LookupResult.Found(RucRecord(queried, "TEST TAXPAYER S.A.", "ACTIVO", "NO", "NO"))
        }

        @Volatile var gate: CompletableDeferred<Unit>? = null

        @Volatile var ignoreCancellation = false

        override suspend fun lookup(ruc: String): LookupResult {
            calls += ruc
            val held = gate
            if (held != null) {
                if (ignoreCancellation) {
                    try {
                        held.await()
                    } catch (_: CancellationException) {
                        // Deliberately swallowed: this fake models a client that does not honour cancellation.
                    }
                } else {
                    held.await()
                }
            }
            return answer(ruc)
        }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        db = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
        repository = CustomerRepository(db, clock)
    }

    @After
    fun tearDown() {
        joinViewModelScopes(created)
        collectors.cancel()
        db.close()
        Dispatchers.resetMain()
    }

    private fun viewModel(
        target: CustomerFormTarget = CustomerFormTarget(null),
        saveCustomer: suspend (CustomerInput) -> Outcome<Long, CustomerSaveError> = repository::save,
        templateFieldCounts: suspend (Long) -> List<TemplateFieldCount> = repository::templateFieldCounts,
    ): CustomerFormViewModel = CustomerFormViewModel(
        target = target,
        observeCustomer = repository::observe,
        saveCustomer = saveCustomer,
        recordLookup = repository::recordLookup,
        templateFieldCounts = templateFieldCounts,
        rucLookup = lookup,
        clock = clock,
        logger = logger,
    ).also { created += it }

    /** The events the model sends, as a channel the test can wait on. */
    private fun eventsOf(model: CustomerFormViewModel): Channel<CustomerFormEvent> {
        val received = Channel<CustomerFormEvent>(Channel.UNLIMITED)
        collectors.launch { model.events.collect { received.send(it) } }
        return received
    }

    /** Types [text] one character at a time, as the keyboard does. */
    private fun CustomerFormViewModel.typeNumber(text: String) {
        var typed = ""
        for (digit in text) {
            typed += digit
            onNumberChange(typed)
        }
    }

    private suspend fun storedCustomers(): List<Customer> = repository.observeAll().first().filter { !it.builtIn }

    @Test
    fun tracer_aTypedRucIsLookedUpTheNamePrefillsAndSavingStoresTheLookupDate() = runTest {
        val model = viewModel()
        val events = eventsOf(model)

        model.typeNumber(ruc)

        assertEquals("the lookup ran exactly once, on the 13th digit", listOf(ruc), lookup.calls.toList())
        val prefilled = model.uiState.value
        assertEquals("TEST TAXPAYER S.A.", prefilled.legalName)
        assertEquals(NameSource.Prefilled("TEST TAXPAYER S.A."), prefilled.nameSource)
        assertTrue(prefilled.lookup is LookupState.Found)

        model.onEmailChange("customer@example.com")
        model.save()

        assertEquals(CustomerFormEvent.Saved, events.receive())
        val stored = storedCustomers().single()
        assertEquals("TEST TAXPAYER S.A.", stored.legalName)
        assertEquals(CustomerIdType.RUC, stored.idType)
        assertEquals("ACTIVO", stored.lookup?.status)
        assertEquals(instant, stored.lookup?.checkedAt)
        assertEquals(false, model.uiState.value.dirty)
    }

    // --- helpers for the cases below -----------------------------------------------------------------

    private suspend fun existingCustomer(
        identification: String = ruc,
        type: CustomerIdType = CustomerIdType.RUC,
        name: String = "Stored Name S.A.",
        address: String? = null,
        phone: String? = null,
        extras: List<String> = emptyList(),
    ): Long {
        val input = CustomerInput(null, type, identification, name, "customer@example.com", extras, address, phone, null)
        val result = repository.save(input)
        assertTrue("the fixture customer was refused", result is Outcome.Ok)
        return (result as Outcome.Ok).value
    }

    private suspend fun CustomerFormViewModel.settled() = uiState.first { !it.saving && !it.loading }

    private suspend fun CustomerFormViewModel.saveAndSettle() {
        save()
        uiState.first { !it.saving }
    }

    private fun found(status: String = "ACTIVO", ghost: String = "NO", name: String = "TEST TAXPAYER S.A.") =
        { queried: String -> LookupResult.Found(RucRecord(queried, name, status, ghost, "NO")) }

    // --- a late or stale answer never lands ----------------------------------------------------------

    @Test
    fun anAnswerThatArrivesAfterTheNumberWasEditedIsDiscardedEvenWhenTheClientIgnoresCancellation() = runTest {
        lookup.gate = CompletableDeferred()
        lookup.ignoreCancellation = true
        val model = viewModel()

        model.typeNumber(ruc)
        assertTrue(model.uiState.value.lookup is LookupState.Running)
        model.onNumberChange(ruc.dropLast(1))
        lookup.gate?.complete(Unit)

        val state = model.uiState.value
        assertEquals("", state.legalName)
        assertEquals(NameSource.Empty, state.nameSource)
        assertEquals(LookupState.Waiting, state.lookup)
        assertTrue(state.warnings.isEmpty())
    }

    @Test
    fun editingTheNumberCancelsTheRunningLookupSoItsAnswerNeverArrives() = runTest {
        lookup.gate = CompletableDeferred()
        val model = viewModel()

        model.typeNumber(ruc)
        model.onNumberChange(ruc.dropLast(1))
        lookup.gate?.complete(Unit)

        assertEquals(listOf(ruc), lookup.calls.toList())
        assertEquals("", model.uiState.value.legalName)
        assertEquals(LookupState.Waiting, model.uiState.value.lookup)
    }

    @Test
    fun aDigitTypedBackToAValidRucStartsOneNewLookupAndTheOldAnswerIsLost() = runTest {
        lookup.gate = CompletableDeferred()
        val model = viewModel()

        model.typeNumber(ruc)
        model.onNumberChange(ruc.dropLast(1))
        model.onNumberChange(ruc)
        lookup.gate?.complete(Unit)

        assertEquals(listOf(ruc, ruc), lookup.calls.toList())
        assertEquals("TEST TAXPAYER S.A.", model.uiState.value.legalName)
    }

    @Test
    fun changingTheTypeFromRucToCedulaClearsTheLookupBlockAndItsConditions() = runTest {
        lookup.answer = found(status = "SUSPENDIDO", ghost = "SI")
        val model = viewModel()
        model.typeNumber(ruc)
        assertEquals(2, model.uiState.value.warnings.size)

        model.onTypeChange(CustomerIdType.CEDULA)

        val state = model.uiState.value
        assertEquals(LookupState.Waiting, state.lookup)
        assertTrue(state.warnings.isEmpty())
        assertNull(state.warningsCheckedAt)
        assertEquals(1, lookup.calls.size)
    }

    @Test
    fun aNumberOfAnotherTypeNeverStartsALookup() = runTest {
        val model = viewModel()

        model.onTypeChange(CustomerIdType.PASSPORT)
        model.typeNumber("AB123456")

        assertTrue(lookup.calls.isEmpty())
        assertEquals(LookupState.Waiting, model.uiState.value.lookup)
    }

    // --- the prefill never overwrites typing (CUST-03) -----------------------------------------------

    @Test
    fun aLookupNeverOverwritesANameTheUserTyped() = runTest {
        val model = viewModel()
        model.onNameChange("My own name")

        model.typeNumber(ruc)

        val state = model.uiState.value
        assertEquals("My own name", state.legalName)
        assertEquals(NameSource.Typed, state.nameSource)
        assertTrue("the lookup still answered", state.lookup is LookupState.Found)
    }

    @Test
    fun aSecondRucReplacesAnUntouchedPrefillButNotAnEditedOne() = runTest {
        val other = SyntheticIdNumbers.privateRuc(8)
        lookup.answer = { queried ->
            val name = if (queried == ruc) "FIRST TAXPAYER S.A." else "SECOND TAXPAYER S.A."
            LookupResult.Found(RucRecord(queried, name, "ACTIVO", "NO", "NO"))
        }
        val model = viewModel()
        model.typeNumber(ruc)
        model.onNumberChange(other)
        assertEquals("SECOND TAXPAYER S.A.", model.uiState.value.legalName)

        model.onNameChange("SECOND TAXPAYER S.A. (my branch)")
        model.onNumberChange(ruc)

        assertEquals("SECOND TAXPAYER S.A. (my branch)", model.uiState.value.legalName)
    }

    @Test
    fun anUntouchedPrefillIsClearedWhenTheNumberChangesAndTheNewLookupIsHeld() = runTest {
        val other = SyntheticIdNumbers.privateRuc(8)
        lookup.answer = { queried ->
            val name = if (queried == ruc) "FIRST TAXPAYER S.A." else "SECOND TAXPAYER S.A."
            LookupResult.Found(RucRecord(queried, name, "ACTIVO", "NO", "NO"))
        }
        val model = viewModel()
        model.typeNumber(ruc)
        assertEquals("FIRST TAXPAYER S.A.", model.uiState.value.legalName)
        model.onEmailChange("customer@example.com")
        lookup.gate = CompletableDeferred()

        model.onNumberChange(other)
        assertEquals("", model.uiState.value.legalName)
        assertEquals(NameSource.Empty, model.uiState.value.nameSource)
        model.save()

        val state = model.uiState.first { !it.saving }
        assertEquals(
            CustomerFieldError.Required(CustomerField.LEGAL_NAME),
            state.errors[CustomerField.LEGAL_NAME],
        )
        assertTrue("nothing was stored under the previous taxpayer's name", storedCustomers().isEmpty())
    }

    @Test
    fun anUntouchedPrefillIsClearedWhenTheTypeChangesAwayFromRuc() = runTest {
        val model = viewModel()
        model.typeNumber(ruc)
        assertEquals("TEST TAXPAYER S.A.", model.uiState.value.legalName)

        model.onTypeChange(CustomerIdType.CEDULA)

        assertEquals("", model.uiState.value.legalName)
        assertEquals(NameSource.Empty, model.uiState.value.nameSource)
    }

    @Test
    fun aTypedNameSurvivesANumberChange() = runTest {
        val model = viewModel()
        model.onNameChange("Typed Customer S.A.")
        model.typeNumber(ruc)
        assertTrue("the first lookup found a record", model.uiState.value.lookup is LookupState.Found)
        lookup.gate = CompletableDeferred()

        model.onNumberChange(SyntheticIdNumbers.privateRuc(8))

        assertEquals("Typed Customer S.A.", model.uiState.value.legalName)
        assertEquals(NameSource.Typed, model.uiState.value.nameSource)
    }

    @Test
    fun anEditedPrefillSurvivesANumberChange() = runTest {
        val model = viewModel()
        model.typeNumber(ruc)
        model.onNameChange("TEST TAXPAYER S.A")
        lookup.gate = CompletableDeferred()

        model.onNumberChange(SyntheticIdNumbers.privateRuc(8))

        assertEquals("TEST TAXPAYER S.A", model.uiState.value.legalName)
        assertEquals(NameSource.Typed, model.uiState.value.nameSource)
    }

    // --- the cleared-name notice (owner decision: clear with a notice) -------------------------------

    @Test
    fun clearingAnUntouchedPrefillOnAnIdentityEditRaisesTheNotice() = runTest {
        val model = viewModel()
        model.typeNumber(ruc)
        assertFalse(model.uiState.value.nameClearedByIdentityChange)
        lookup.gate = CompletableDeferred()

        model.onNumberChange(SyntheticIdNumbers.privateRuc(8))

        assertEquals("", model.uiState.value.legalName)
        assertTrue(model.uiState.value.nameClearedByIdentityChange)
    }

    @Test
    fun theNoticeIsNotRaisedForATypedAnEditedOrAnEmptyName() = runTest {
        val typed = viewModel()
        typed.onNameChange("Typed Customer S.A.")
        typed.typeNumber(ruc)
        lookup.gate = CompletableDeferred()
        typed.onNumberChange(SyntheticIdNumbers.privateRuc(8))
        assertFalse("typed name", typed.uiState.value.nameClearedByIdentityChange)

        lookup.gate = null
        val edited = viewModel()
        edited.typeNumber(ruc)
        edited.onNameChange("TEST TAXPAYER S.A")
        lookup.gate = CompletableDeferred()
        edited.onNumberChange(SyntheticIdNumbers.privateRuc(8))
        assertFalse("edited prefill", edited.uiState.value.nameClearedByIdentityChange)

        val empty = viewModel()
        empty.onNumberChange(ruc)
        assertFalse("nothing to clear", empty.uiState.value.nameClearedByIdentityChange)
    }

    @Test
    fun theNoticeIsNotRaisedForAStoredName() = runTest {
        val id = existingCustomer(name = "Stored Customer S.A.")
        lookup.gate = CompletableDeferred()
        val model = viewModel(CustomerFormTarget(id))
        model.uiState.first { !it.loading }

        model.onNumberChange(SyntheticIdNumbers.privateRuc(8))

        assertEquals("Stored Customer S.A.", model.uiState.value.legalName)
        assertFalse(model.uiState.value.nameClearedByIdentityChange)
    }

    @Test
    fun typingInTheNameClearsTheNotice() = runTest {
        val model = viewModel()
        model.typeNumber(ruc)
        lookup.gate = CompletableDeferred()
        model.onNumberChange(SyntheticIdNumbers.privateRuc(8))
        assertTrue(model.uiState.value.nameClearedByIdentityChange)

        model.onNameChange("T")

        assertFalse(model.uiState.value.nameClearedByIdentityChange)
    }

    @Test
    fun aLaterPrefillClearsTheNotice() = runTest {
        val model = viewModel()
        model.typeNumber(ruc)
        val gate = CompletableDeferred<Unit>()
        lookup.gate = gate
        model.onNumberChange(SyntheticIdNumbers.privateRuc(8))
        assertTrue(model.uiState.value.nameClearedByIdentityChange)

        gate.complete(Unit)
        model.uiState.first { it.lookup is LookupState.Found }

        assertEquals("TEST TAXPAYER S.A.", model.uiState.value.legalName)
        assertFalse(model.uiState.value.nameClearedByIdentityChange)
    }

    private suspend fun CustomerFormViewModel.withNoticeRaised(): CompletableDeferred<Unit> {
        typeNumber(ruc)
        val gate = CompletableDeferred<Unit>()
        lookup.gate = gate
        onNumberChange(SyntheticIdNumbers.privateRuc(8))
        assertTrue(uiState.value.nameClearedByIdentityChange)
        return gate
    }

    @Test
    fun aFailedLookupKeepsTheNotice() = runTest {
        val model = viewModel()
        val gate = model.withNoticeRaised()
        lookup.answer = { LookupResult.Failed(LookupFailure.OFFLINE) }

        gate.complete(Unit)
        model.uiState.first { it.lookup is LookupState.Failed }

        assertTrue(model.uiState.value.nameClearedByIdentityChange)
    }

    @Test
    fun aSecondIdentityEditKeepsTheNotice() = runTest {
        val model = viewModel()
        model.withNoticeRaised()

        model.onNumberChange(SyntheticIdNumbers.privateRuc(9))

        assertEquals("", model.uiState.value.legalName)
        assertTrue(model.uiState.value.nameClearedByIdentityChange)
    }

    @Test
    fun revertingTheIdentificationKeepsTheNoticeUntilAPrefillClearsIt() = runTest {
        val model = viewModel()
        model.withNoticeRaised()
        val gate = CompletableDeferred<Unit>()
        lookup.gate = gate

        model.onNumberChange(ruc)
        assertTrue(model.uiState.value.nameClearedByIdentityChange)

        gate.complete(Unit)
        model.uiState.first { it.lookup is LookupState.Found }
        assertEquals("TEST TAXPAYER S.A.", model.uiState.value.legalName)
        assertFalse(model.uiState.value.nameClearedByIdentityChange)
    }

    @Test
    fun aDeferredPrefillAppliedAfterARefusedSaveClearsTheNotice() = runTest {
        val saveGate = CompletableDeferred<Unit>()
        val model = viewModel(saveCustomer = { input ->
            saveGate.await()
            repository.save(input)
        })
        val lookupGate = model.withNoticeRaised()
        model.onEmailChange("customer@example.com")

        model.save()
        assertTrue(model.uiState.value.saving)
        lookupGate.complete(Unit)
        model.uiState.first { it.lookup is LookupState.Found }
        assertTrue("the prefill waits for the save", model.uiState.value.nameClearedByIdentityChange)
        saveGate.complete(Unit)

        val state = model.uiState.first { !it.saving && it.legalName.isNotEmpty() }
        assertEquals("TEST TAXPAYER S.A.", state.legalName)
        assertFalse(state.nameClearedByIdentityChange)
    }

    @Test
    fun aLookupThatLeavesTheNameAsItIsLeavesTheNoticeAlone() = runTest {
        val model = viewModel()
        val gate = model.withNoticeRaised()
        lookup.answer = { queried -> LookupResult.Found(RucRecord(queried, null, "ACTIVO", "NO", "NO")) }

        gate.complete(Unit)
        model.uiState.first { it.lookup is LookupState.Found }

        assertEquals("", model.uiState.value.legalName)
        assertTrue(model.uiState.value.nameClearedByIdentityChange)
    }

    @Test
    fun aRefusedSaveKeepsTheNoticeBecauseTheNameIsStillMissing() = runTest {
        val model = viewModel()
        model.typeNumber(ruc)
        lookup.gate = CompletableDeferred()
        model.onNumberChange(SyntheticIdNumbers.privateRuc(8))
        model.onEmailChange("customer@example.com")

        model.save()

        val state = model.uiState.first { !it.saving }
        assertEquals(CustomerFieldError.Required(CustomerField.LEGAL_NAME), state.errors[CustomerField.LEGAL_NAME])
        assertTrue(state.nameClearedByIdentityChange)
    }

    // --- a failure or a flag never blocks saving (CUST-04, CUST-07) ----------------------------------

    @Test
    fun everyLookupFailureIsShownAndSavingStillSucceedsWithTheTypedData() = runTest {
        for ((index, reason) in LookupFailure.entries.withIndex()) {
            lookup.answer = { LookupResult.Failed(reason) }
            val model = viewModel()
            val events = eventsOf(model)
            val number = SyntheticIdNumbers.privateRuc(20 + index)

            model.onNameChange("Typed Customer $index S.A.")
            model.typeNumber(number)
            assertEquals("failure $reason", LookupState.Failed(reason), model.uiState.value.lookup)
            model.onEmailChange("customer@example.com")
            model.save()

            assertEquals("failure $reason", CustomerFormEvent.Saved, events.receive())
        }
        assertEquals(LookupFailure.entries.size, storedCustomers().size)
    }

    @Test
    fun aLookupThatThrowsIsAnUnexpectedAnswerAndNothingEscapes() = runTest {
        lookup.answer = { throw IllegalStateException("boom") }
        val model = viewModel()

        model.typeNumber(ruc)

        assertEquals(LookupState.Failed(LookupFailure.UNEXPECTED_BODY), model.uiState.value.lookup)
        assertTrue(logged.none { it.contains(ruc) })
    }

    @Test
    fun aSuspendedStatusAndAGhostFlagShowAsWarningsWithTheirDateAndSavingSucceeds() = runTest {
        lookup.answer = found(status = "SUSPENDIDO", ghost = "SI")
        val model = viewModel()
        val events = eventsOf(model)

        model.typeNumber(ruc)

        val state = model.uiState.value
        assertEquals(listOf(TaxpayerWarning.Status("SUSPENDIDO"), TaxpayerWarning.Ghost), state.warnings)
        assertEquals(instant, state.warningsCheckedAt)

        model.onEmailChange("customer@example.com")
        model.save()

        assertEquals(CustomerFormEvent.Saved, events.receive())
        assertEquals("SI", storedCustomers().single().lookup?.ghostFlag)
    }

    @Test
    fun anAnomalousFlagFromTheLookupWarnsOnThePrefillAndAfterReopening() = runTest {
        lookup.answer = found(ghost = "N\u0007O")
        val model = viewModel()
        val events = eventsOf(model)

        model.typeNumber(ruc)

        assertEquals(listOf(TaxpayerWarning.Ghost), model.uiState.value.warnings)

        model.onEmailChange("customer@example.com")
        model.save()
        assertEquals(CustomerFormEvent.Saved, events.receive())
        val id = storedCustomers().single().id

        lookup.answer = { LookupResult.Failed(LookupFailure.NO_ANSWER) }
        val reopened = viewModel(CustomerFormTarget(id))
        reopened.uiState.first { it.lookup is LookupState.Failed }

        assertEquals(listOf(TaxpayerWarning.Ghost), reopened.uiState.value.warnings)
    }

    // --- refresh on open (D-18) ----------------------------------------------------------------------

    @Test
    fun openingAnExistingRucCustomerRunsOneLookupAndStoresAFoundResultWithTheClockInstant() = runTest {
        val id = existingCustomer()
        repository.recordLookup(id, RucRecord(ruc, null, "ACTIVO", "NO", "NO"), Instant.parse("2026-01-10T12:00:00Z"))
        lookup.answer = found(status = "SUSPENDIDO", name = "RENAMED TAXPAYER S.A.")

        val model = viewModel(CustomerFormTarget(id))
        model.uiState.first { (it.lookup as? LookupState.Found)?.record?.taxpayerStatus == "SUSPENDIDO" }

        assertEquals(listOf(ruc), lookup.calls.toList())
        val stored = repository.observe(id).first { it?.lookup?.status == "SUSPENDIDO" }
        assertEquals(instant, stored?.lookup?.checkedAt)
        val state = model.uiState.value
        assertEquals("the stored name is the user's and is not replaced", "Stored Name S.A.", state.legalName)
        assertFalse("opening and refreshing is not an edit", state.dirty)
        assertEquals(listOf(TaxpayerWarning.Status("SUSPENDIDO")), state.warnings)
    }

    @Test
    fun aFailedRefreshLeavesTheStoredStatusAndDateAndKeepsTheirWarningsVisible() = runTest {
        val id = existingCustomer()
        val oldDate = Instant.parse("2026-01-10T12:00:00Z")
        repository.recordLookup(id, RucRecord(ruc, null, "SUSPENDIDO", "NO", "NO"), oldDate)
        lookup.answer = { LookupResult.Failed(LookupFailure.NO_ANSWER) }

        val model = viewModel(CustomerFormTarget(id))
        model.uiState.first { it.lookup is LookupState.Failed }

        val state = model.uiState.value
        assertEquals(listOf(TaxpayerWarning.Status("SUSPENDIDO")), state.warnings)
        assertEquals(oldDate, state.warningsCheckedAt)
        val stored = repository.observe(id).first()
        assertEquals("SUSPENDIDO", stored?.lookup?.status)
        assertEquals(oldDate, stored?.lookup?.checkedAt)
    }

    @Test
    fun aResultForANumberEditedInIsRecordedOnlyAfterTheSaveThatStoresIt() = runTest {
        val other = SyntheticIdNumbers.privateRuc(9)
        lookup.answer = { queried ->
            LookupResult.Found(RucRecord(queried, "TEST TAXPAYER S.A.", if (queried == ruc) "ACTIVO" else "SUSPENDIDO", "NO", "NO"))
        }
        val id = existingCustomer()
        val model = viewModel(CustomerFormTarget(id))
        val events = eventsOf(model)
        model.settled()
        repository.observe(id).first { it?.lookup?.status == "ACTIVO" }

        model.onNumberChange(other)
        model.uiState.first { (it.lookup as? LookupState.Found)?.record?.ruc == other }

        assertEquals(
            "the result belongs to the new number and must not be written ahead of the save",
            "ACTIVO",
            repository.observe(id).first()?.lookup?.status,
        )
        model.save()
        assertEquals(CustomerFormEvent.Saved, events.receive())
        val stored = repository.observe(id).first()
        assertEquals(other, stored?.identification)
        assertEquals("SUSPENDIDO", stored?.lookup?.status)
    }

    @Test
    fun aCustomerThatCannotBeFoundShowsALoadFailureInsteadOfAForm() = runTest {
        val model = viewModel(CustomerFormTarget(9_999L))

        val state = model.uiState.first { !it.loading }

        assertTrue(state.loadFailed)
        assertTrue(lookup.calls.isEmpty())
    }

    // --- consumidor final (D-20) ---------------------------------------------------------------------

    @Test
    fun consumidorFinalOpensWithItsIdentityLockedAndItsEmailStillRequired() = runTest {
        repository.ensureBuiltIn()
        val builtInId = repository.observeAll().first().single { it.builtIn }.id
        val model = viewModel(CustomerFormTarget(builtInId))
        val events = eventsOf(model)
        val opened = model.settled()

        assertTrue(opened.builtIn)
        assertEquals(CustomerIdType.CONSUMIDOR_FINAL, opened.idType)
        model.onTypeChange(CustomerIdType.RUC)
        model.onNumberChange("123")
        model.onNameChange("Another name")
        assertEquals("identity edits are ignored", opened, model.uiState.value)
        assertTrue(lookup.calls.isEmpty())

        model.saveAndSettle()
        assertEquals(
            CustomerFieldError.Required(CustomerField.BILLING_EMAIL),
            model.uiState.value.errors[CustomerField.BILLING_EMAIL],
        )

        model.onEmailChange("customer@example.com")
        model.save()
        assertEquals(CustomerFormEvent.Saved, events.receive())
    }

    // --- saving: refusals, storage failure, in-flight (UI-SPEC S6) -----------------------------------

    @Test
    fun aDuplicateIdentificationSetsTheDuplicateStateAndSendsNoSavedEvent() = runTest {
        existingCustomer()
        lookup.answer = { LookupResult.Failed(LookupFailure.OFFLINE) }
        val model = viewModel()
        val events = eventsOf(model)
        model.onNameChange("Typed Customer S.A.")
        model.typeNumber(ruc)
        model.onEmailChange("customer@example.com")

        model.saveAndSettle()

        assertEquals(CustomerSaveError.DuplicateIdentification(archived = false), model.uiState.value.duplicate)
        assertTrue(events.tryReceive().isFailure)

        model.onNumberChange(ruc.dropLast(1))
        assertNull("editing the number clears the refusal", model.uiState.value.duplicate)
    }

    @Test
    fun aDuplicateOfAnArchivedCustomerSaysSo() = runTest {
        val id = existingCustomer()
        assertTrue(repository.archive(id) is Outcome.Ok)
        lookup.answer = { LookupResult.Failed(LookupFailure.OFFLINE) }
        val model = viewModel()
        model.onNameChange("Typed Customer S.A.")
        model.typeNumber(ruc)
        model.onEmailChange("customer@example.com")

        model.saveAndSettle()

        assertEquals(CustomerSaveError.DuplicateIdentification(archived = true), model.uiState.value.duplicate)
    }

    @Test
    fun everyFieldFaultIsKeptUnderItsOwnFieldAndEachExtraEmailRowKeepsItsOwn() = runTest {
        val model = viewModel()
        model.onAddExtraEmail()
        model.onAddExtraEmail()
        model.onExtraEmailChange(0, "not-an-email")
        model.onExtraEmailChange(1, "also not")

        model.saveAndSettle()

        val state = model.uiState.value
        assertTrue(state.errors[CustomerField.IDENTIFICATION] is CustomerFieldError.Identification)
        assertEquals(CustomerFieldError.Required(CustomerField.LEGAL_NAME), state.errors[CustomerField.LEGAL_NAME])
        assertEquals(CustomerFieldError.Required(CustomerField.BILLING_EMAIL), state.errors[CustomerField.BILLING_EMAIL])
        assertEquals(setOf(0, 1), state.extraEmailErrors.keys)
        model.onExtraEmailChange(0, "ok@example.com")
        assertEquals(setOf(1), model.uiState.value.extraEmailErrors.keys)
        model.onNameChange("Typed Customer S.A.")
        assertNull("typing in a field clears that field's fault", model.uiState.value.errors[CustomerField.LEGAL_NAME])
    }

    @Test
    fun everySaveRefusedOnAFieldCountsOnceSoTheScreenCanMoveFocusAgain() = runTest {
        val model = viewModel()
        assertEquals(0, model.uiState.value.failedSaves)

        model.saveAndSettle()
        assertEquals(1, model.uiState.value.failedSaves)

        // The same fault again is a new refusal: the counter, not the error map, tells the screen to refocus.
        model.saveAndSettle()
        assertEquals(2, model.uiState.value.failedSaves)
    }

    @Test
    fun aDuplicateRefusalCountsAndAStorageFailureDoesNot() = runTest {
        existingCustomer()
        lookup.answer = { LookupResult.Failed(LookupFailure.OFFLINE) }
        val duplicate = viewModel()
        duplicate.onNameChange("Typed Customer S.A.")
        duplicate.typeNumber(ruc)
        duplicate.onEmailChange("customer@example.com")
        duplicate.saveAndSettle()
        assertEquals(1, duplicate.uiState.value.failedSaves)

        val storage = viewModel(saveCustomer = { throw IllegalStateException("storage") })
        storage.onNameChange("Typed Customer S.A.")
        storage.saveAndSettle()
        assertEquals("no field is invalid, so there is nothing to focus", 0, storage.uiState.value.failedSaves)
    }

    @Test
    fun aStorageExceptionOnSaveBecomesAPlainFailureAndKeepsTheTyping() = runTest {
        val model = viewModel(saveCustomer = { throw IllegalStateException("storage") })
        val events = eventsOf(model)
        model.onNameChange("Typed Customer S.A.")

        model.saveAndSettle()

        val state = model.uiState.value
        assertTrue(state.saveFailed)
        assertFalse(state.saving)
        assertTrue(state.dirty)
        assertEquals("Typed Customer S.A.", state.legalName)
        assertTrue(events.tryReceive().isFailure)
        assertTrue("the log line is constant text", logged.none { it.contains("Typed Customer") })
    }

    @Test
    fun theSaveFlagIsOnWhileTheSaveIsInFlightAndASecondSaveIsIgnored() = runTest {
        val gate = CompletableDeferred<Unit>()
        var saves = 0
        val model = viewModel(saveCustomer = { input ->
            saves++
            gate.await()
            repository.save(input)
        })
        val events = eventsOf(model)
        lookup.answer = { LookupResult.Failed(LookupFailure.OFFLINE) }
        model.onNameChange("Typed Customer S.A.")
        model.typeNumber(ruc)
        model.onEmailChange("customer@example.com")

        model.save()
        model.save()

        assertTrue(model.uiState.value.saving)
        gate.complete(Unit)
        assertEquals(CustomerFormEvent.Saved, events.receive())
        assertFalse(model.uiState.value.saving)
        assertEquals(1, saves)
    }

    @Test
    fun editsMadeWhileTheSaveIsInFlightAreRefusedSoNothingTypedIsLostOnClose() = runTest {
        val gate = CompletableDeferred<Unit>()
        val model = viewModel(saveCustomer = { input ->
            gate.await()
            repository.save(input)
        })
        val events = eventsOf(model)
        lookup.answer = { LookupResult.Failed(LookupFailure.OFFLINE) }
        model.onNameChange("Typed Customer S.A.")
        model.typeNumber(ruc)
        model.onEmailChange("customer@example.com")

        model.save()
        model.onNameChange("Typed Customer S.A. (late)")
        model.onNotesChange("typed during the save")
        model.onAddExtraEmail()
        model.onRemoveExtraEmail(0)

        val during = model.uiState.value
        assertTrue(during.saving)
        assertEquals("Typed Customer S.A.", during.legalName)
        assertEquals("", during.notes)
        assertTrue(during.extraEmails.isEmpty())
        gate.complete(Unit)
        assertEquals(CustomerFormEvent.Saved, events.receive())
        val stored = storedCustomers().single()
        assertEquals("Typed Customer S.A.", stored.legalName)
        assertNull(stored.notes)
        assertTrue(stored.extraEmails.isEmpty())
    }

    @Test
    fun aLookupAnswerThatArrivesMidSaveDoesNotReplaceTheNameThatWasSnapshotted() = runTest {
        val gate = CompletableDeferred<Unit>()
        val model = viewModel(saveCustomer = { input ->
            gate.await()
            repository.save(input)
        })
        val events = eventsOf(model)
        model.typeNumber(ruc)
        assertEquals("TEST TAXPAYER S.A.", model.uiState.value.legalName)
        model.onEmailChange("customer@example.com")
        lookup.gate = CompletableDeferred()
        lookup.answer = { queried -> LookupResult.Found(RucRecord(queried, "OTHER TAXPAYER S.A.", "ACTIVO", "NO", "NO")) }
        model.onRetryLookup()

        model.save()
        lookup.gate?.complete(Unit)
        assertEquals("the name does not move mid-save", "TEST TAXPAYER S.A.", model.uiState.value.legalName)
        val found = model.uiState.value.lookup
        assertTrue(found is LookupState.Found)
        assertEquals("OTHER TAXPAYER S.A.", (found as LookupState.Found).record.legalName)
        assertNotNull(model.uiState.value.warningsCheckedAt)
        gate.complete(Unit)

        assertEquals(CustomerFormEvent.Saved, events.receive())
        assertEquals(model.uiState.value.legalName, storedCustomers().single().legalName)
    }

    @Test
    fun aNamePrefillThatArrivesMidSaveIsAppliedWhenTheSaveIsRefused() = runTest {
        val saveGate = CompletableDeferred<Unit>()
        val model = viewModel(saveCustomer = {
            saveGate.await()
            Outcome.Err(CustomerSaveError.Fields(listOf(CustomerFieldError.Required(CustomerField.LEGAL_NAME))))
        })
        lookup.gate = CompletableDeferred()
        model.typeNumber(ruc)
        model.onEmailChange("customer@example.com")
        assertEquals("", model.uiState.value.legalName)

        model.save()
        lookup.gate?.complete(Unit)
        assertEquals("the name waits while the save is in flight", "", model.uiState.value.legalName)
        saveGate.complete(Unit)

        val state = model.uiState.value
        assertFalse(state.saving)
        assertEquals("TEST TAXPAYER S.A.", state.legalName)
        assertNull(state.errors[CustomerField.LEGAL_NAME])
    }

    @Test
    fun aNamePrefillThatArrivesMidSaveIsAppliedWhenTheSaveThrows() = runTest {
        val saveGate = CompletableDeferred<Unit>()
        val model = viewModel(saveCustomer = {
            saveGate.await()
            throw IllegalStateException("boom")
        })
        lookup.gate = CompletableDeferred()
        model.typeNumber(ruc)
        model.onEmailChange("customer@example.com")

        model.save()
        lookup.gate?.complete(Unit)
        assertEquals("the name waits while the save is in flight", "", model.uiState.value.legalName)
        saveGate.complete(Unit)

        val state = model.uiState.value
        assertFalse(state.saving)
        assertTrue(state.saveFailed)
        assertEquals("TEST TAXPAYER S.A.", state.legalName)
    }

    @Test
    fun theNumberCannotBeEditedAndRetryDoesNothingWhileTheSaveIsInFlight() = runTest {
        val gate = CompletableDeferred<Unit>()
        val model = viewModel(saveCustomer = { input ->
            gate.await()
            repository.save(input)
        })
        val events = eventsOf(model)
        model.typeNumber(ruc)
        model.onEmailChange("customer@example.com")
        val before = model.uiState.value
        val calls = lookup.calls.size

        model.save()
        model.onNumberChange(ruc.dropLast(1))
        model.onRetryLookup()

        val during = model.uiState.value
        assertEquals(before.identification, during.identification)
        assertEquals(before.lookup, during.lookup)
        assertEquals(calls, lookup.calls.size)
        gate.complete(Unit)
        assertEquals(CustomerFormEvent.Saved, events.receive())
    }

    @Test
    fun theFormIsEditableAgainAfterAStorageFailureAndAfterAFieldsRefusal() = runTest {
        var next: suspend () -> Outcome<Long, CustomerSaveError> = { throw IllegalStateException("storage") }
        val model = viewModel(saveCustomer = { next() })
        model.onNameChange("Typed Customer S.A.")

        model.save()
        assertTrue(model.uiState.value.saveFailed)
        model.onNotesChange("after the failure")
        model.onNameChange("Renamed Customer S.A.")
        assertEquals("after the failure", model.uiState.value.notes)
        assertEquals("Renamed Customer S.A.", model.uiState.value.legalName)

        next = { Outcome.Err(CustomerSaveError.Fields(listOf(CustomerFieldError.Required(CustomerField.BILLING_EMAIL)))) }
        model.save()
        assertFalse(model.uiState.value.saving)
        model.onNotesChange("after the refusal")
        model.onNameChange("Renamed Again S.A.")
        assertEquals("after the refusal", model.uiState.value.notes)
        assertEquals("Renamed Again S.A.", model.uiState.value.legalName)
    }

    // --- dirty (UI-SPEC S6, DiscardChangesDialog) ----------------------------------------------------

    @Test
    fun everyEditSetsDirtyAndANewFormStartsClean() = runTest {
        val edits: Map<String, (CustomerFormViewModel) -> Unit> = linkedMapOf(
            "type" to { it.onTypeChange(CustomerIdType.CEDULA) },
            "number" to { it.onNumberChange("1") },
            "name" to { it.onNameChange("x") },
            "email" to { it.onEmailChange("x") },
            "add extra email" to { it.onAddExtraEmail() },
            "address" to { it.onAddressChange("x") },
            "phone" to { it.onPhoneChange("x") },
            "notes" to { it.onNotesChange("x") },
        )
        for ((name, edit) in edits) {
            val model = viewModel()
            assertFalse("a new form is clean before $name", model.uiState.value.dirty)
            edit(model)
            assertTrue("$name sets dirty", model.uiState.value.dirty)
        }
    }

    @Test
    fun editingOrRemovingAnExtraEmailRowSetsDirty() = runTest {
        lookup.answer = { LookupResult.Failed(LookupFailure.OFFLINE) }
        val id = existingCustomer(extras = listOf("billing@example.com"))
        val changed = viewModel(CustomerFormTarget(id)).also { it.settled() }
        val removed = viewModel(CustomerFormTarget(id)).also { it.settled() }
        assertFalse(changed.uiState.value.dirty)

        changed.onExtraEmailChange(0, "other@example.com")
        removed.onRemoveExtraEmail(0)

        assertTrue(changed.uiState.value.dirty)
        assertTrue(removed.uiState.value.dirty)
        assertTrue(removed.uiState.value.extraEmails.isEmpty())
    }

    @Test
    fun theAddButtonStopsAtTheMostExtraEmailsAllowed() = runTest {
        val model = viewModel()

        repeat(8) { model.onAddExtraEmail() }

        assertEquals(5, model.uiState.value.extraEmails.size)
        assertFalse(model.uiState.value.canAddExtraEmail)
    }

    // --- template overflow (D-25, research Pitfall 5) ------------------------------------------------

    private val oneTemplateWithTwelveFields: suspend (Long) -> List<TemplateFieldCount> =
        { listOf(TemplateFieldCount("Plantilla A", 12)) }

    @Test
    fun anAddressAndThenAPhoneTypedIntoACustomerPushATemplatePastTheCapAndTheNoticeNamesIt() = runTest {
        lookup.answer = { LookupResult.Failed(LookupFailure.OFFLINE) }
        val id = existingCustomer()
        val model = viewModel(CustomerFormTarget(id), templateFieldCounts = oneTemplateWithTwelveFields)
        model.settled()
        assertTrue(model.uiState.value.templateOverflow.isEmpty())

        model.onAddressChange("Av. Example 123")
        assertEquals("remaining is exactly 0", emptyList<String>(), model.uiState.value.templateOverflow)
        model.onPhoneChange("099 000 0000")
        assertEquals("remaining is -1", listOf("Plantilla A"), model.uiState.value.templateOverflow)

        model.onPhoneChange("")
        assertEquals(emptyList<String>(), model.uiState.value.templateOverflow)
    }

    @Test
    fun savingWithTheOverflowNoticeShownStillSucceeds() = runTest {
        lookup.answer = { LookupResult.Failed(LookupFailure.OFFLINE) }
        val id = existingCustomer()
        val model = viewModel(CustomerFormTarget(id), templateFieldCounts = oneTemplateWithTwelveFields)
        val events = eventsOf(model)
        model.settled()
        model.onAddressChange("Av. Example 123")
        model.onPhoneChange("099 000 0000")
        assertEquals(listOf("Plantilla A"), model.uiState.value.templateOverflow)

        model.save()

        assertEquals(CustomerFormEvent.Saved, events.receive())
        assertEquals("099 000 0000", repository.observe(id).first()?.phone)
    }

    @Test
    fun aNewCustomerNeverLoadsTemplateCountsAndShowsNoOverflow() = runTest {
        var loads = 0
        val model = viewModel(templateFieldCounts = { loads++; emptyList() })

        model.onAddressChange("Av. Example 123")
        model.onPhoneChange("099 000 0000")

        assertTrue(model.uiState.value.templateOverflow.isEmpty())
        assertEquals(0, loads)
    }

    @Test
    fun theFormStateNeverPrintsCustomerData() = runTest {
        val model = viewModel()
        model.onNameChange("Typed Customer S.A.")
        model.onEmailChange("customer@example.com")

        assertEquals("CustomerFormUiState(redacted)", model.uiState.value.toString())
    }
}
