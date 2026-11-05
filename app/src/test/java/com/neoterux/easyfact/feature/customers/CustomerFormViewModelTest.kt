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

import androidx.lifecycle.viewModelScope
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
import com.neoterux.easyfact.feature.customers.domain.Customer
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.domain.LookupState
import com.neoterux.easyfact.feature.customers.domain.NameSource
import com.neoterux.easyfact.feature.customers.ui.CustomerFormEvent
import com.neoterux.easyfact.feature.customers.ui.CustomerFormTarget
import com.neoterux.easyfact.feature.customers.ui.CustomerFormViewModel
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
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

    /** A lookup that records every call and can be held open, and held open past cancellation. */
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
                if (ignoreCancellation) withContext(NonCancellable) { held.await() } else held.await()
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
        created.forEach { it.viewModelScope.cancel() }
        collectors.cancel()
        db.close()
        Dispatchers.resetMain()
    }

    private fun viewModel(target: CustomerFormTarget = CustomerFormTarget(null)): CustomerFormViewModel =
        CustomerFormViewModel(
            target = target,
            observeCustomer = repository::observe,
            saveCustomer = repository::save,
            recordLookup = repository::recordLookup,
            templateFieldCounts = repository::templateFieldCounts,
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
}
