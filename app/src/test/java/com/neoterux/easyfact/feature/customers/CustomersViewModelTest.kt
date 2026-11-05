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
import com.neoterux.easyfact.core.log.LogSink
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.data.remote.RucRecord
import com.neoterux.easyfact.data.repository.CustomerRepository
import com.neoterux.easyfact.data.repository.TemplateRig
import com.neoterux.easyfact.data.repository.templateInput
import com.neoterux.easyfact.feature.customers.domain.Customer
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.domain.CustomerInput
import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarning
import com.neoterux.easyfact.feature.customers.ui.CustomerRowUi
import com.neoterux.easyfact.feature.customers.ui.CustomersUiState
import com.neoterux.easyfact.feature.customers.ui.CustomersViewModel
import com.neoterux.easyfact.feature.customers.ui.RowFlag
import com.neoterux.easyfact.feature.customers.ui.rowFlags
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The Clientes list's state holder (CUST-07..09, D-17, D-20, D-21) over a real in-memory Room database and the real
 * repositories. Room runs its queries on its own executor, so a test waits for the state it expects instead of
 * assuming a call has finished when it returns.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CustomersViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val created = mutableListOf<CustomersViewModel>()
    private val logged = CopyOnWriteArrayList<String>()
    private val logger = Logger(LogSink { _, _, message -> logged += message })
    private val instant = Instant.parse("2026-10-05T15:00:00Z")

    private lateinit var rig: TemplateRig
    private lateinit var customers: CustomerRepository
    private var nextIndex = 30

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        rig = TemplateRig()
        customers = CustomerRepository(rig.db, Clock.fixed(instant, ZoneOffset.UTC))
    }

    @After
    fun tearDown() {
        // Cancel and wait for every scope: a Room write started by a model must not outlive the database.
        runBlocking { created.forEach { it.viewModelScope.coroutineContext[Job]?.cancelAndJoin() } }
        rig.close()
        Dispatchers.resetMain()
    }

    private fun viewModel(): CustomersViewModel =
        CustomersViewModel(customers.observeAll(), rig.repository.observeAll(), logger).also { created += it }

    private suspend fun addCustomer(name: String): Long {
        val input = CustomerInput(
            null, CustomerIdType.RUC, SyntheticIdNumbers.privateRuc(nextIndex++), name,
            "customer@example.com", emptyList(), null, null, null,
        )
        return (customers.save(input) as Outcome.Ok).value
    }

    private suspend fun addTemplate(customerId: Long, name: String) {
        check(rig.repository.save(templateInput(customerId, name = name)) is Outcome.Ok)
    }

    private suspend fun CustomersViewModel.ready(condition: (CustomersUiState) -> Boolean = { true }) =
        uiState.first { !it.loading && condition(it) }

    @Test
    fun tracer_consumidorFinalComesFirstThenCustomersByNameWithTheirTemplateCountsAndFlags() = runTest {
        val zeta = addCustomer("Zeta Test S.A.")
        val alfa = addCustomer("Alfa Test S.A.")
        addTemplate(zeta, "Servicios mensuales")
        addTemplate(zeta, "Consultas adicionales")
        customers.recordLookup(alfa, RucRecord("0", "ALFA", "SUSPENDIDO", "NO", "NO"), instant)

        val state = viewModel().ready { it.active.size == 2 && it.active.last().templateCount == 2 }

        assertEquals(CustomerIdType.CONSUMIDOR_FINAL, state.consumidorFinal?.idType)
        assertEquals(listOf("Alfa Test S.A.", "Zeta Test S.A."), state.active.map { it.name })
        assertEquals(listOf(0, 2), state.active.map { it.templateCount })
        assertEquals(listOf(TaxpayerWarning.Status("SUSPENDIDO")), state.active.first().warnings)
        assertTrue(state.active.last().warnings.isEmpty())
        assertFalse(state.isEmpty)
        assertFalse(state.loadFailed)
    }

    @Test
    fun archivedCustomersAreHiddenUntilTheSwitchIsOnThenListedLast() = runTest {
        val kept = addCustomer("Beta Test S.A.")
        val gone = addCustomer("Alfa Test S.A.")
        check(customers.archive(gone) is Outcome.Ok)
        val model = viewModel()

        val hidden = model.ready { it.active.isNotEmpty() }
        assertEquals(listOf(kept), hidden.active.map { it.id })
        assertEquals(1, hidden.archivedCount)
        assertTrue(hidden.archived.isEmpty())

        model.onShowArchived(true)
        val shown = model.ready { it.showArchived }
        assertEquals(listOf(gone), shown.archived.map { it.id })
        assertTrue(shown.archived.single().archived)
        assertEquals(listOf(kept), shown.active.map { it.id })

        model.onShowArchived(false)
        assertTrue(model.ready { !it.showArchived }.archived.isEmpty())
    }

    @Test
    fun onlyConsumidorFinalIsTheEmptyState() = runTest {
        val state = viewModel().ready { it.consumidorFinal != null }

        assertTrue(state.isEmpty)
        assertTrue(state.active.isEmpty())
        assertEquals(0, state.archivedCount)
    }

    @Test
    fun anArchivedCustomerAloneIsNotTheEmptyStateAndStillOffersTheSwitch() = runTest {
        val only = addCustomer("Alfa Test S.A.")
        check(customers.archive(only) is Outcome.Ok)

        val state = viewModel().ready { it.archivedCount == 1 }

        assertFalse(state.isEmpty)
        assertTrue(state.active.isEmpty())
    }

    @Test
    fun aFailingRepositoryFlowIsLoadFailedAndIsLoggedWithoutTheCause() = runTest {
        val broken: Flow<List<Customer>> =
            flow { throw IllegalStateException("storage unavailable for 9999999999001") }
        val model = CustomersViewModel(broken, rig.repository.observeAll(), logger).also { created += it }

        val state = model.ready()

        assertTrue(state.loadFailed)
        assertFalse(state.isEmpty)
        assertNull(state.consumidorFinal)
        assertTrue("the failure is logged", logged.any { it.contains("customer list read failed") })
        assertTrue("no identification reaches the log", logged.none { it.contains("9999999999001") })
    }

    @Test
    fun theStateAndTheRowAreRedactedWhenPrinted() {
        val row = CustomerRowUi(1, "Test Customer S.A.", CustomerIdType.RUC, "9999999999001", 0, emptyList(), false)

        assertEquals("CustomerRowUi(redacted)", row.toString())
        assertEquals("CustomersUiState(redacted)", CustomersUiState(consumidorFinal = row).toString())
    }

    @Test
    fun theRowLinesStateTheStatusAndAtMostOneLineForTheFlags() {
        assertEquals(emptyList<RowFlag>(), rowFlags(emptyList()))
        assertEquals(listOf(RowFlag.Flagged), rowFlags(listOf(TaxpayerWarning.Ghost, TaxpayerWarning.NonexistentTransactions)))
        assertEquals(
            listOf(RowFlag.Status("PASIVO"), RowFlag.Flagged),
            rowFlags(listOf(TaxpayerWarning.Status("PASIVO"), TaxpayerWarning.NonexistentTransactions)),
        )
    }
}
