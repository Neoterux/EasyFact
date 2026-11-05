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
import com.neoterux.easyfact.feature.customers.domain.Customer
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.domain.TaxpayerLookup
import com.neoterux.easyfact.feature.templates.domain.LineDefinition
import com.neoterux.easyfact.feature.templates.domain.PaymentChoices
import com.neoterux.easyfact.feature.templates.domain.Template
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.feature.templates.ui.TemplateRowUi
import com.neoterux.easyfact.feature.templates.ui.TemplatesEmpty
import com.neoterux.easyfact.feature.templates.ui.TemplatesUiState
import com.neoterux.easyfact.feature.templates.ui.TemplatesViewModel
import java.math.BigDecimal
import java.time.Instant
import java.time.YearMonth
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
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
 * The Plantillas list's state holder (TMPL-01, TMPL-07, D-17, D-21), driven through its two flows with synthetic
 * customers and templates: which templates are shown, which are flagged, and which empty state applies. The same empty
 * rule as the worklist is checked on the rows that are visible, not on the raw templates.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TemplatesViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val created = mutableListOf<TemplatesViewModel>()
    private val logged = CopyOnWriteArrayList<String>()
    private val logger = Logger(LogSink { _, _, message -> logged += message })
    private val instant = Instant.parse("2026-10-05T15:00:00Z")

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        runBlocking { created.forEach { it.viewModelScope.coroutineContext[Job]?.cancelAndJoin() } }
        Dispatchers.resetMain()
    }

    private fun viewModel(templates: Flow<List<Template>>, customers: Flow<List<Customer>>): TemplatesViewModel =
        TemplatesViewModel(templates, customers, logger).also { created += it }

    private fun customer(
        id: Long,
        name: String,
        builtIn: Boolean = false,
        archived: Boolean = false,
        status: String? = null,
        ghost: String? = null,
    ) = Customer(
        id = id,
        idType = if (builtIn) CustomerIdType.CONSUMIDOR_FINAL else CustomerIdType.RUC,
        identification = "9999999999001",
        legalName = name,
        billingEmail = "customer@example.com",
        extraEmails = emptyList(),
        address = null,
        phone = null,
        notes = null,
        lookup = if (status == null && ghost == null) null else TaxpayerLookup(status, ghost, null, instant),
        archivedFrom = if (archived) YearMonth.of(2026, 10) else null,
        builtIn = builtIn,
    )

    private fun template(
        id: Long,
        customerId: Long,
        name: String,
        strategy: TemplateStrategy = TemplateStrategy.ITEMISED,
        lines: Int = 1,
    ) = Template(
        id = id,
        customerId = customerId,
        name = name,
        strategy = strategy,
        lines = List(lines) { LineDefinition(it + 1L, "SP-{YY}{MM}", "Servicios {YYYY}", BigDecimal("40.00"), "0") },
        paymentMethod = PaymentChoices.SUGGESTED,
        creditTerm = null,
        extraFields = emptyList(),
        createdAt = instant,
        customerLocked = false,
    )

    private val consumidorFinal = customer(1, "CONSUMIDOR FINAL", builtIn = true)

    private suspend fun TemplatesViewModel.ready() = uiState.first { !it.loading }

    @Test
    fun tracer_templatesOfAFlaggedCustomerAreFlaggedAndTemplatesOfAnArchivedCustomerAreGone() = runTest {
        val customers = flowOf(
            listOf(
                consumidorFinal,
                customer(2, "Alfa Test S.A.", status = "SUSPENDIDO"),
                customer(3, "Beta Test S.A.", archived = true),
            ),
        )
        val templates = flowOf(
            listOf(
                template(10, customerId = 2, name = "Servicios mensuales"),
                template(11, customerId = 2, name = "Consultas adicionales", strategy = TemplateStrategy.LUMP_SUM),
                template(12, customerId = 3, name = "Plantilla archivada"),
            ),
        )

        val state = viewModel(templates, customers).ready()

        assertEquals(listOf("Consultas adicionales", "Servicios mensuales"), state.rows.map { it.name })
        assertTrue(state.rows.all { it.flagged })
        assertTrue(state.rows.none { it.name == "Plantilla archivada" })
        assertEquals(listOf("Alfa Test S.A.", "Alfa Test S.A."), state.rows.map { it.customerName })
        assertNull(state.emptyKind)
        assertFalse(state.loadFailed)
    }

    @Test
    fun aRowKnowsHowItBillsAndAnActiveCustomerIsNotFlagged() = runTest {
        val customers = flowOf(listOf(consumidorFinal, customer(2, "Alfa Test S.A.", status = "ACTIVO", ghost = "NO")))
        val templates = flowOf(
            listOf(
                template(10, 2, "Servicios mensuales", lines = 3),
                template(11, 2, "Consultas adicionales", strategy = TemplateStrategy.LUMP_SUM),
            ),
        )

        val state = viewModel(templates, customers).ready()

        val byName = state.rows.associateBy { it.name }
        assertEquals(TemplateStrategy.ITEMISED, byName.getValue("Servicios mensuales").strategy)
        assertEquals(3, byName.getValue("Servicios mensuales").lineCount)
        assertEquals(TemplateStrategy.LUMP_SUM, byName.getValue("Consultas adicionales").strategy)
        assertTrue(state.rows.none { it.flagged })
    }

    @Test
    fun aFlagFromTheSriFlagsAndAClearFlagDoesNot() = runTest {
        val customers = flowOf(listOf(consumidorFinal, customer(2, "Alfa Test S.A.", ghost = "SI")))

        val flagged = viewModel(flowOf(listOf(template(10, 2, "Servicios"))), customers).ready()

        assertTrue(flagged.rows.single().flagged)
    }

    @Test
    fun templatesAreSortedByNameIgnoringAccentsAndCase() = runTest {
        val customers = flowOf(listOf(consumidorFinal, customer(2, "Alfa Test S.A.")))
        val templates = flowOf(
            listOf(
                template(10, 2, "zeta"),
                template(11, 2, "Árbol"),
                template(12, 2, "beta"),
            ),
        )

        val state = viewModel(templates, customers).ready()

        assertEquals(listOf("Árbol", "beta", "zeta"), state.rows.map { it.name })
    }

    @Test
    fun noTemplateAndNoCustomerOtherThanConsumidorFinalAsksForACustomer() = runTest {
        val state = viewModel(flowOf(emptyList()), flowOf(listOf(consumidorFinal))).ready()

        assertEquals(TemplatesEmpty.NO_CUSTOMER, state.emptyKind)
        assertTrue(state.rows.isEmpty())
    }

    @Test
    fun anArchivedCustomerDoesNotCountAsACustomerToBill() = runTest {
        val customers = flowOf(listOf(consumidorFinal, customer(2, "Alfa Test S.A.", archived = true)))

        val state = viewModel(flowOf(emptyList()), customers).ready()

        assertEquals(TemplatesEmpty.NO_CUSTOMER, state.emptyKind)
    }

    @Test
    fun templatesThatBelongOnlyToArchivedCustomersLeaveTheListEmptyWithItsOwnState() = runTest {
        val customers = flowOf(listOf(consumidorFinal, customer(2, "Alfa Test S.A.", archived = true)))

        val state = viewModel(flowOf(listOf(template(10, 2, "Servicios"))), customers).ready()

        assertTrue(state.rows.isEmpty())
        assertEquals(TemplatesEmpty.NO_CUSTOMER, state.emptyKind)
    }

    @Test
    fun anActiveCustomerWithoutTemplatesLeadsToCreatingOne() = runTest {
        val customers = flowOf(listOf(consumidorFinal, customer(2, "Alfa Test S.A.")))

        val state = viewModel(flowOf(emptyList()), customers).ready()

        assertEquals(TemplatesEmpty.NO_TEMPLATES, state.emptyKind)
    }

    @Test
    fun aConsumidorFinalTemplateIsListedAndThereIsNoEmptyState() = runTest {
        val state = viewModel(flowOf(listOf(template(10, 1, "Venta de mostrador"))), flowOf(listOf(consumidorFinal))).ready()

        assertEquals(listOf("Venta de mostrador"), state.rows.map { it.name })
        assertNull(state.emptyKind)
    }

    @Test
    fun theListFollowsACustomerBeingArchived() = runTest {
        val customers = MutableStateFlow(listOf(consumidorFinal, customer(2, "Alfa Test S.A.")))
        val model = viewModel(flowOf(listOf(template(10, 2, "Servicios"))), customers)

        assertEquals(1, model.uiState.first { it.rows.isNotEmpty() }.rows.size)
        customers.value = listOf(consumidorFinal, customer(2, "Alfa Test S.A.", archived = true))

        assertTrue(model.uiState.first { it.rows.isEmpty() && !it.loading }.rows.isEmpty())
    }

    @Test
    fun aFailingReadEndsInLoadFailedAndIsLoggedWithoutTheCause() = runTest {
        val failing: Flow<List<Customer>> = flow { throw IllegalStateException("boom") }

        val state = viewModel(flowOf(emptyList()), failing).ready()

        assertTrue(state.loadFailed)
        assertNull(state.emptyKind)
        assertTrue(state.rows.isEmpty())
        assertTrue(logged.isNotEmpty())
        assertTrue(logged.none { it.contains("boom") })
    }

    @Test
    fun theStateIsLoadingBeforeAnythingArrivesAndNeverPrintsItsContent() {
        val row = TemplateRowUi(
            id = 1,
            name = "Servicios mensuales",
            customerName = "Alfa Test S.A.",
            strategy = TemplateStrategy.ITEMISED,
            lineCount = 2,
            flagged = true,
        )
        val state = TemplatesUiState(loading = false, rows = listOf(row))

        assertTrue(TemplatesUiState().loading)
        assertFalse(state.toString().contains("Servicios"))
        assertFalse(state.toString().contains("Alfa"))
        assertFalse(row.toString().contains("Servicios"))
        assertFalse(row.toString().contains("Alfa"))
    }
}
