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

package com.neoterux.easyfact.data.repository

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.data.local.invoice.InvoiceEntity
import com.neoterux.easyfact.data.local.invoice.InvoiceStatus
import com.neoterux.easyfact.data.local.settings.AppSettingsEntity
import com.neoterux.easyfact.data.local.template.InvoiceTemplateEntity
import com.neoterux.easyfact.data.local.template.TemplateFieldEntity
import com.neoterux.easyfact.data.remote.RucRecord
import com.neoterux.easyfact.feature.customers.domain.ArchiveError
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.domain.CustomerInput
import com.neoterux.easyfact.feature.customers.domain.CustomerSaveError
import com.neoterux.easyfact.feature.customers.domain.TaxpayerLookup
import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarnings
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Archive with refusal while work is unfinished, the stored lookup result, and the template field counts the
 * customer form reads (D-18, D-21, CUST-07, CUST-09; research Pitfall 5). Real in-memory Room, a fixed clock.
 */
class CustomerArchiveTest {

    private lateinit var db: AppDatabase
    private var nextIndex = 10

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
    }

    @After
    fun close() = db.close()

    private fun repositoryAt(instant: String) =
        CustomerRepository(db, Clock.fixed(Instant.parse(instant), ZoneOffset.UTC))

    private val october5 = "2026-10-05T15:00:00Z"
    private val october20 = "2026-10-20T15:00:00Z"

    private fun input(id: Long? = null, identification: String = SyntheticIdNumbers.privateRuc(nextIndex++)) = CustomerInput(
        id, CustomerIdType.RUC, identification, "Test Customer S.A.", "customer@example.com", emptyList(), null, null, null,
    )

    private suspend fun newCustomer(repository: CustomerRepository): Long =
        (repository.save(input()) as Outcome.Ok).value

    private suspend fun newTemplate(customerId: Long, name: String): Long = db.templateDao().insertTemplate(
        InvoiceTemplateEntity(
            customerId = customerId,
            name = name,
            strategy = "ITEMISED",
            paymentMethod = "20",
            createdAt = 1,
            updatedAt = 1,
        ),
    )

    private suspend fun invoiceWith(customerId: Long, templateId: Long, status: String, month: String = "2026-09") {
        db.invoiceDao().insertDraftOrIgnore(
            InvoiceEntity(
                templateId = templateId,
                customerId = customerId,
                yearMonth = month,
                status = status,
                draftKey = if (status == InvoiceStatus.DRAFT_NAME) InvoiceEntity.draftKeyOf(templateId, month) else null,
                createdAt = 5,
                updatedAt = 5,
                committedAt = if (status == InvoiceStatus.DRAFT_NAME) null else 9,
            ),
        )
    }

    private suspend fun invoiceRows(month: String = "2026-09") = db.invoiceDao().observeMonth(month).first()

    @Test
    fun archivingBeforeTheCutoffArchivesFromTheCurrentMonth() = runTest {
        val repository = repositoryAt(october5)
        val id = newCustomer(repository)

        assertEquals(Outcome.Ok(YearMonth.of(2026, 10)), repository.archive(id))
        assertEquals("2026-10", db.customerDao().get(id)!!.archivedFromPeriod)
        assertEquals(YearMonth.of(2026, 10), repository.observe(id).first()!!.archivedFrom)
    }

    @Test
    fun archivingAfterTheCutoffArchivesFromTheNextMonth() = runTest {
        val repository = repositoryAt(october20)
        val id = newCustomer(repository)

        assertEquals(Outcome.Ok(YearMonth.of(2026, 11)), repository.archive(id))
        assertEquals("2026-11", db.customerDao().get(id)!!.archivedFromPeriod)
    }

    @Test
    fun theStoredCutoffDayDecidesTheBoundary() = runTest {
        db.appSettingsDao().insertDefault(AppSettingsEntity(environmentCode = "1"))
        db.appSettingsDao().setCutoffDay(25)
        val repository = repositoryAt(october20)
        val id = newCustomer(repository)

        assertEquals(Outcome.Ok(YearMonth.of(2026, 10)), repository.archive(id))
    }

    @Test
    fun anyInvoiceThatIsNotAuthorizedRefusesTheArchive() = runTest {
        val repository = repositoryAt(october5)
        val unfinished = listOf(
            InvoiceStatus.DRAFT_NAME,
            InvoiceStatus.SIGNED.name,
            InvoiceStatus.SUBMITTED.name,
            InvoiceStatus.RECEIVED.name,
            InvoiceStatus.RETURNED.name,
            InvoiceStatus.NOT_AUTHORIZED.name,
            "A_STATUS_A_LATER_BUILD_ADDS",
        )
        for (status in unfinished) {
            val id = newCustomer(repository)
            invoiceWith(id, newTemplate(id, "Template $status"), status)

            assertEquals("status $status", Outcome.Err(ArchiveError.Unfinished(1)), repository.archive(id))
            assertNull("status $status", db.customerDao().get(id)!!.archivedFromPeriod)
        }
    }

    @Test
    fun onlyAuthorizedInvoicesAllowTheArchive() = runTest {
        val repository = repositoryAt(october5)
        val id = newCustomer(repository)
        val template = newTemplate(id, "Template")
        invoiceWith(id, template, InvoiceStatus.AUTHORIZED_NAME, "2026-08")
        invoiceWith(id, template, InvoiceStatus.AUTHORIZED_NAME, "2026-09")

        assertEquals(Outcome.Ok(YearMonth.of(2026, 10)), repository.archive(id))
    }

    @Test
    fun archivingAndEditingNeverTouchAnInvoiceRow() = runTest {
        val repository = repositoryAt(october5)
        val id = newCustomer(repository)
        val template = newTemplate(id, "Template")
        invoiceWith(id, template, InvoiceStatus.AUTHORIZED_NAME, "2026-09")
        invoiceWith(id, template, InvoiceStatus.AUTHORIZED_NAME, "2026-09")
        val before = invoiceRows()
        assertEquals(2, before.size)

        repository.save(input(id = id, identification = db.customerDao().get(id)!!.identification).copy(legalName = "Renamed Test S.A."))
        assertEquals(before, invoiceRows())
        repository.archive(id)
        assertEquals(before, invoiceRows())
        repository.unarchive(id)
        assertEquals(before, invoiceRows())
    }

    @Test
    fun unarchiveClearsThePeriodAndASecondArchiveWorksAgain() = runTest {
        val repository = repositoryAt(october5)
        val id = newCustomer(repository)
        repository.archive(id)

        assertEquals(Outcome.Ok(Unit), repository.unarchive(id))
        assertNull(db.customerDao().get(id)!!.archivedFromPeriod)
        assertEquals(Outcome.Ok(YearMonth.of(2026, 10)), repository.archive(id))
    }

    @Test
    fun anUnknownCustomerCannotBeArchivedOrRestored() = runTest {
        val repository = repositoryAt(october5)

        assertEquals(Outcome.Err(ArchiveError.NotFound), repository.archive(999))
        assertEquals(Outcome.Err(ArchiveError.NotFound), repository.unarchive(999))
    }

    @Test
    fun unfinishedCountIsTheNumberOfNonAuthorizedInvoices() = runTest {
        val repository = repositoryAt(october5)
        val id = newCustomer(repository)
        val other = newCustomer(repository)
        val template = newTemplate(id, "Template")
        invoiceWith(id, template, InvoiceStatus.AUTHORIZED_NAME, "2026-07")
        invoiceWith(id, template, InvoiceStatus.SUBMITTED.name, "2026-08")
        invoiceWith(id, template, InvoiceStatus.DRAFT_NAME, "2026-09")
        invoiceWith(id, template, "SOMETHING_NEW", "2026-10")

        assertEquals(3, repository.unfinishedCount(id))
        assertEquals(0, repository.unfinishedCount(other))
    }

    @Test
    fun recordLookupStoresStatusFlagsAndDateAndALaterLookupOverwritesThem() = runTest {
        val repository = repositoryAt(october5)
        val id = newCustomer(repository)
        val first = Instant.parse("2026-10-01T10:00:00Z")
        val second = Instant.parse("2026-10-04T10:00:00Z")

        assertEquals(Outcome.Ok(Unit), repository.recordLookup(id, RucRecord("ruc", "Name", " SUSPENDIDO ", "NO", "SI"), first))
        assertEquals(TaxpayerLookup("SUSPENDIDO", "NO", "SI", first), repository.observe(id).first()!!.lookup)

        repository.recordLookup(id, RucRecord("ruc", null, "ACTIVO", "NO", "NO"), second)
        assertEquals(TaxpayerLookup("ACTIVO", "NO", "NO", second), repository.observe(id).first()!!.lookup)
    }

    @Test
    fun recordLookupStoresCleanedStatusAndAnomalousFlags() = runTest {
        val repository = repositoryAt(october5)
        val id = newCustomer(repository)
        val at = Instant.parse("2026-10-01T10:00:00Z")

        repository.recordLookup(id, RucRecord("ruc", null, "SUS\u202EPENDIDO", "N\u0007O", "\uDB40\uDC01S\u200BI"), at)

        assertEquals(
            TaxpayerLookup("SUSPENDIDO", TaxpayerWarnings.ANOMALOUS_FLAG, TaxpayerWarnings.ANOMALOUS_FLAG, at),
            repository.observe(id).first()!!.lookup,
        )
    }

    @Test
    fun theLookupNeverStoresTheTaxpayerName() = runTest {
        val repository = repositoryAt(october5)
        val id = newCustomer(repository)

        repository.recordLookup(id, RucRecord("ruc", "Another Name S.A.", "ACTIVO", "NO", "NO"), Instant.parse("2026-10-01T10:00:00Z"))

        assertEquals("Test Customer S.A.", repository.observe(id).first()!!.legalName)
    }

    @Test
    fun aCustomerNeverLookedUpHasNoLookup() = runTest {
        val repository = repositoryAt(october5)
        assertNull(repository.observe(newCustomer(repository)).first()!!.lookup)
    }

    @Test
    fun editingTheCustomerKeepsTheStoredLookupUntilItsIdentificationChanges() = runTest {
        val repository = repositoryAt(october5)
        val id = newCustomer(repository)
        val at = Instant.parse("2026-10-01T10:00:00Z")
        repository.recordLookup(id, RucRecord("ruc", null, "SUSPENDIDO", "NO", "NO"), at)
        val stored = db.customerDao().get(id)!!

        repository.save(input(id = id, identification = stored.identification).copy(legalName = "Renamed Test S.A."))
        assertEquals(TaxpayerLookup("SUSPENDIDO", "NO", "NO", at), repository.observe(id).first()!!.lookup)

        repository.save(input(id = id, identification = SyntheticIdNumbers.privateRuc(2)))
        assertNull(repository.observe(id).first()!!.lookup)
    }

    @Test
    fun recordLookupOnAnUnknownCustomerIsNotFound() = runTest {
        val repository = repositoryAt(october5)

        assertEquals(
            Outcome.Err(CustomerSaveError.NotFound),
            repository.recordLookup(999, RucRecord("ruc", null, "ACTIVO", "NO", "NO"), Instant.parse("2026-10-01T10:00:00Z")),
        )
    }

    @Test
    fun templateFieldCountsListsEachTemplateInNameOrderWithItsExtraFieldCount() = runTest {
        val repository = repositoryAt(october5)
        val id = newCustomer(repository)
        val b = newTemplate(id, "Plantilla B")
        val a = newTemplate(id, "Plantilla A")
        db.templateDao().insertFields((0 until 12).map { TemplateFieldEntity(templateId = a, position = it, name = "Field $it", valuePattern = "Value") })
        db.templateDao().insertFields((0 until 2).map { TemplateFieldEntity(templateId = b, position = it, name = "Field $it", valuePattern = "Value") })

        val counts = repository.templateFieldCounts(id)

        assertEquals(listOf("Plantilla A" to 12, "Plantilla B" to 2), counts.map { it.templateName to it.fieldCount })
    }

    @Test
    fun aCustomerWithoutTemplatesHasNoFieldCounts() = runTest {
        val repository = repositoryAt(october5)

        assertTrue(repository.templateFieldCounts(newCustomer(repository)).isEmpty())
    }

    @Test
    fun templateFieldCountDoesNotPrintTheTemplateName() {
        assertFalse(TemplateFieldCount("Plantilla A", 3).toString().contains("Plantilla"))
    }
}
