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
import com.neoterux.easyfact.data.local.invoice.InvoiceStatus
import com.neoterux.easyfact.data.remote.RucRecord
import com.neoterux.easyfact.data.repository.BillingCutoffRepository
import com.neoterux.easyfact.data.repository.CustomerRepository
import com.neoterux.easyfact.data.repository.TemplateRig
import com.neoterux.easyfact.data.repository.line
import com.neoterux.easyfact.data.repository.templateInput
import com.neoterux.easyfact.feature.customers.domain.ArchiveError
import com.neoterux.easyfact.feature.customers.domain.Customer
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.domain.CustomerInput
import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarning
import com.neoterux.easyfact.feature.customers.ui.ArchiveDialogUi
import com.neoterux.easyfact.feature.customers.ui.CustomerDataField
import com.neoterux.easyfact.feature.customers.ui.CustomerDetailTarget
import com.neoterux.easyfact.feature.customers.ui.CustomerDetailUiState
import com.neoterux.easyfact.feature.customers.ui.CustomerDetailViewModel
import com.neoterux.easyfact.feature.customers.ui.customerDataRows
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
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
 * The customer detail's state holder (CUST-07..09, D-17, D-18, D-20, D-21) over a real in-memory Room database and
 * the real repositories. Room runs on its own executor, so a test waits for the state it expects. Archive and
 * restore failures that Room would not produce on demand are driven through the model's function seam.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CustomerDetailViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val created = mutableListOf<CustomerDetailViewModel>()
    private val logged = CopyOnWriteArrayList<String>()
    private val logger = Logger(LogSink { _, _, message -> logged += message })
    private val october5 = Instant.parse("2026-10-05T15:00:00Z")
    private val october20 = Instant.parse("2026-10-20T15:00:00Z")

    private lateinit var rig: TemplateRig
    private var nextIndex = 40

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        rig = TemplateRig()
    }

    @After
    fun tearDown() {
        // Cancel and wait for every scope: a Room write started by a model must not outlive the database.
        runBlocking { created.forEach { it.viewModelScope.coroutineContext[Job]?.cancelAndJoin() } }
        rig.close()
        Dispatchers.resetMain()
    }

    private fun clockAt(instant: Instant): Clock = Clock.fixed(instant, ZoneOffset.UTC)

    private fun customersAt(instant: Instant) = CustomerRepository(rig.db, clockAt(instant))

    private suspend fun CustomerRepository.add(
        name: String = "Test Customer S.A.",
        address: String? = null,
        notes: String? = null,
    ): Long = (
        save(
            CustomerInput(
                null, CustomerIdType.RUC, SyntheticIdNumbers.privateRuc(nextIndex++), name,
                "customer@example.com", emptyList(), address, null, notes,
            ),
        ) as Outcome.Ok
        ).value

    private suspend fun addTemplate(customerId: Long, name: String, strategy: TemplateStrategy = TemplateStrategy.ITEMISED): Long {
        val lines = if (strategy == TemplateStrategy.ITEMISED) {
            listOf(line(), line(code = "{YY}{MM}-B", description = "Consulta adicional", price = "25.50", iva = "4"))
        } else {
            listOf(line(price = null))
        }
        return (rig.repository.save(templateInput(customerId, name = name, strategy = strategy, lines = lines)) as Outcome.Ok).value
    }

    /** A model over the real repositories, all on a clock fixed at [now], so the dialog and the stored period agree. */
    private fun realModel(customerId: Long, now: Instant = october5): CustomerDetailViewModel {
        val customers = customersAt(now)
        val cutoff = BillingCutoffRepository(rig.db, clockAt(now))
        return CustomerDetailViewModel(
            target = CustomerDetailTarget(customerId),
            observeCustomer = customers::observe,
            observeTemplates = rig.repository::observeAll,
            unfinishedCount = customers::unfinishedCount,
            archiveCustomer = customers::archive,
            unarchiveCustomer = customers::unarchive,
            defaultPeriodNow = cutoff::defaultPeriodNow,
            logger = logger,
        ).also { created += it }
    }

    /** A model over a customer the test serves itself, with every action scripted. */
    private fun scriptedModel(
        customer: Customer,
        unfinished: suspend (Long) -> Int = { 0 },
        archive: suspend (Long) -> Outcome<YearMonth, ArchiveError> = { Outcome.Ok(YearMonth.of(2026, 10)) },
        unarchive: suspend (Long) -> Outcome<Unit, ArchiveError> = { Outcome.Ok(Unit) },
        observe: (Long) -> Flow<Customer?> = { flowOf(customer) },
    ): CustomerDetailViewModel = CustomerDetailViewModel(
        target = CustomerDetailTarget(customer.id),
        observeCustomer = observe,
        observeTemplates = { flowOf(emptyList()) },
        unfinishedCount = unfinished,
        archiveCustomer = archive,
        unarchiveCustomer = unarchive,
        defaultPeriodNow = { YearMonth.of(2026, 9) },
        logger = logger,
    ).also { created += it }

    private suspend fun CustomerDetailViewModel.ready(condition: (CustomerDetailUiState) -> Boolean = { true }) =
        uiState.first { !it.loading && condition(it) }

    private fun storedLike(builtIn: Boolean = false, archivedFrom: YearMonth? = null) = Customer(
        id = 7,
        idType = if (builtIn) CustomerIdType.CONSUMIDOR_FINAL else CustomerIdType.RUC,
        identification = if (builtIn) "9".repeat(13) else SyntheticIdNumbers.privateRuc(3),
        legalName = if (builtIn) "CONSUMIDOR FINAL" else "Test Customer S.A.",
        billingEmail = "customer@example.com",
        extraEmails = emptyList(),
        address = null,
        phone = null,
        notes = null,
        lookup = null,
        archivedFrom = archivedFrom,
        builtIn = builtIn,
    )

    @Test
    fun tracer_aCustomerWithAPassiveStatusAndAGhostFlagCarriesBothWarningsAndTheirDate() = runTest {
        val customers = customersAt(october5)
        val id = customers.add()
        val checked = Instant.parse("2026-10-01T15:00:00Z")
        customers.recordLookup(id, RucRecord("0", "TEST", "PASIVO", "SI", "NO"), checked)

        val state = realModel(id).ready { it.customer?.lookup != null }

        assertEquals(listOf(TaxpayerWarning.Status("PASIVO"), TaxpayerWarning.Ghost), state.warnings)
        assertEquals(checked, state.warningsCheckedAt)
        assertEquals(listOf(CustomerDataField.BILLING_EMAIL), state.dataRows.map { it.field })
    }

    @Test
    fun theDataCardOmitsAbsentAndBlankValuesAndKeepsTheOthersInOrder() {
        val partial = storedLike()
        assertEquals(listOf(CustomerDataField.BILLING_EMAIL), customerDataRows(partial).map { it.field })

        val full = partial.copy(
            extraEmails = listOf("second@example.com", " ", "third@example.com"),
            address = "Av. Example 123",
            phone = "  ",
            notes = "Test note",
        )
        val rows = customerDataRows(full)
        assertEquals(
            listOf(
                CustomerDataField.BILLING_EMAIL,
                CustomerDataField.EXTRA_EMAILS,
                CustomerDataField.ADDRESS,
                CustomerDataField.NOTES,
            ),
            rows.map { it.field },
        )
        assertEquals("second@example.com\nthird@example.com", rows[1].value)
        assertTrue(customerDataRows(partial.copy(billingEmail = "")).isEmpty())
    }

    @Test
    fun theCustomersTemplatesAreListedWithStrategyAndLineCountsAndNoneMeansNoTemplates() = runTest {
        val customers = customersAt(october5)
        val withTemplates = customers.add()
        val without = customers.add("Other Test S.A.")
        val other = customers.add("Third Test S.A.")
        addTemplate(withTemplates, "Servicios mensuales")
        addTemplate(withTemplates, "Consulta unica", TemplateStrategy.LUMP_SUM)
        addTemplate(other, "Not this one")

        val listed = realModel(withTemplates).ready { it.templates.size == 2 }
        assertEquals(listOf("Consulta unica", "Servicios mensuales"), listed.templates.map { it.name })
        assertEquals(listOf(TemplateStrategy.LUMP_SUM, TemplateStrategy.ITEMISED), listed.templates.map { it.strategy })
        assertEquals(listOf(1, 2), listed.templates.map { it.lineCount })
        assertFalse(listed.noTemplates)

        assertTrue(realModel(without).ready().noTemplates)
    }

    @Test
    fun unfinishedWorkBlocksTheArchiveActionWithItsCountAndNoneEnablesIt() = runTest {
        val customers = customersAt(october5)
        val busy = customers.add()
        val idle = customers.add("Idle Test S.A.")
        val template = addTemplate(busy, "Servicios mensuales")
        rig.invoice(template, busy, InvoiceStatus.DRAFT_NAME, "2026-08")
        rig.invoice(template, busy, "SUBMITTED", "2026-09")

        val blocked = realModel(busy).ready { it.unfinished == 2 }
        assertEquals(2, blocked.archiveBlocked)
        assertFalse(blocked.archiveEnabled)

        val free = realModel(idle).ready()
        assertNull(free.archiveBlocked)
        assertTrue(free.archiveEnabled)
    }

    @Test
    fun theDialogMonthsAreTheOnesTheRepositoryStoresBeforeAndAfterTheCutoff() = runTest {
        for ((now, stays, leaves) in listOf(
            Triple(october5, YearMonth.of(2026, 9), YearMonth.of(2026, 10)),
            Triple(october20, YearMonth.of(2026, 10), YearMonth.of(2026, 11)),
        )) {
            val id = customersAt(now).add("Customer for $now")
            val model = realModel(id, now)
            model.ready { it.archiveEnabled }

            model.onArchiveRequested()
            val asked = model.ready { it.dialog != null }
            assertEquals(ArchiveDialogUi(stays, leaves), asked.dialog)

            model.onArchiveConfirmed()
            val done = model.ready { it.archived }
            assertNull("the dialog closed", done.dialog)
            assertEquals(
                "the stored period is the one the dialog named",
                leaves,
                customersAt(now).observe(id).first()?.archivedFrom,
            )
            assertFalse(done.canAddTemplate)
            assertFalse(done.archiveFailed)
        }
    }

    @Test
    fun aDismissedDialogArchivesNothing() = runTest {
        val id = customersAt(october5).add()
        val model = realModel(id)
        model.ready { it.archiveEnabled }
        model.onArchiveRequested()
        model.ready { it.dialog != null }

        model.onArchiveDismissed()

        assertNull(model.uiState.value.dialog)
        assertFalse(model.ready().archived)
        model.onArchiveConfirmed()
        assertFalse("no dialog, so no archive", model.uiState.value.archived)
    }

    @Test
    fun aRefusedOrFailedArchiveShowsTheNoticeAndALaterSuccessClearsIt() = runTest {
        var result: suspend (Long) -> Outcome<YearMonth, ArchiveError> = { Outcome.Err(ArchiveError.Unfinished(1)) }
        val model = scriptedModel(storedLike(), archive = { result(it) })
        model.ready()

        model.onArchiveRequested()
        model.onArchiveConfirmed()
        val refused = model.uiState.value
        assertTrue(refused.archiveFailed)
        assertEquals("the refusal's count is shown too", 1, refused.unfinished)
        assertNull(refused.dialog)

        result = { throw IllegalStateException("storage unavailable") }
        // The scripted count reads zero, so the action is offered again and the next failure is an exception.
        model.onArchiveRequested()
        model.onArchiveConfirmed()
        assertTrue(model.uiState.value.archiveFailed)
        assertTrue("the failure is logged", logged.any { it.contains("customer archive failed") })

        result = { Outcome.Ok(YearMonth.of(2026, 10)) }
        model.onArchiveRequested()
        model.onArchiveConfirmed()
        assertFalse("a success clears the notice", model.uiState.value.archiveFailed)
        assertEquals(0, model.uiState.value.unfinished)
    }

    @Test
    fun restoringClearsTheArchivedStateAndAFailureRaisesItsOwnNotice() = runTest {
        val customers = customersAt(october5)
        val id = customers.add()
        check(customers.archive(id) is Outcome.Ok)
        val model = realModel(id)
        val archived = model.ready { it.archived }
        assertTrue(archived.archived)
        assertFalse(archived.canAddTemplate)

        model.onRestore()
        val restored = model.ready { !it.archived }
        assertTrue(restored.canAddTemplate)
        assertFalse(restored.restoreFailed)

        var failing = true
        val scripted = scriptedModel(storedLike(archivedFrom = YearMonth.of(2026, 10)), unarchive = {
            if (failing) throw IllegalStateException("storage unavailable") else Outcome.Ok(Unit)
        })
        scripted.ready()
        scripted.onRestore()
        assertTrue(scripted.uiState.value.restoreFailed)
        failing = false
        scripted.onRestore()
        assertFalse(scripted.uiState.value.restoreFailed)
    }

    @Test
    fun aRefusedRestoreIsAFailureToo() = runTest {
        val model = scriptedModel(
            storedLike(archivedFrom = YearMonth.of(2026, 10)),
            unarchive = { Outcome.Err(ArchiveError.NotFound) },
        )
        model.ready()

        model.onRestore()

        assertTrue(model.uiState.value.restoreFailed)
        assertFalse(model.uiState.value.archiveFailed)
    }

    @Test
    fun consumidorFinalHasNoArchiveActionAndNoIdentityEditAndNoDialogOpens() = runTest {
        val model = scriptedModel(storedLike(builtIn = true))
        val state = model.ready()

        assertFalse(state.canArchive)
        assertFalse(state.canEditIdentity)
        assertFalse(state.archiveEnabled)
        assertTrue(state.canAddTemplate)

        model.onArchiveRequested()
        assertNull(model.uiState.value.dialog)
    }

    @Test
    fun anOrdinaryCustomerCanBeArchivedAndItsIdentityEdited() = runTest {
        val state = scriptedModel(storedLike()).ready()

        assertTrue(state.canArchive)
        assertTrue(state.canEditIdentity)
    }

    @Test
    fun resumingReadsTheUnfinishedCountAgain() = runTest {
        var count = 0
        val model = scriptedModel(storedLike(), unfinished = { count })
        assertEquals(0, model.ready().unfinished)

        count = 3
        model.onResume()

        assertEquals(3, model.uiState.value.unfinished)
        assertEquals(3, model.uiState.value.archiveBlocked)
    }

    @Test
    fun anUnreadableCountLeavesTheActionToTheRepositoryToRefuse() = runTest {
        val model = scriptedModel(storedLike(), unfinished = { throw IllegalStateException("storage unavailable") })

        val state = model.ready()

        assertEquals(0, state.unfinished)
        assertTrue(logged.any { it.contains("unfinished count unavailable") })
    }

    @Test
    fun aCustomerThatIsGoneOrAFlowThatFailsIsLoadFailed() = runTest {
        val gone = scriptedModel(storedLike(), observe = { flowOf(null) }).ready()
        assertTrue(gone.loadFailed)
        assertNull(gone.customer)

        val broken = scriptedModel(
            storedLike(),
            observe = { flow { throw IllegalStateException("storage unavailable") } },
        ).ready()
        assertTrue(broken.loadFailed)
        assertTrue(logged.any { it.contains("customer detail read failed") })
    }

    @Test
    fun theStateAndTheRowsAreRedactedWhenPrinted() {
        val state = CustomerDetailUiState(customer = storedLike())

        assertEquals("CustomerDetailUiState(redacted)", state.toString())
        assertEquals("CustomerDataRow(redacted)", customerDataRows(storedLike()).first().toString())
    }
}
