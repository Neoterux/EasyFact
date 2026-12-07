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
import com.neoterux.easyfact.feature.customers.domain.Customer
import com.neoterux.easyfact.feature.customers.domain.CustomerField
import com.neoterux.easyfact.feature.customers.domain.CustomerFieldError
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.domain.CustomerInput
import com.neoterux.easyfact.feature.customers.domain.CustomerSaveError
import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarning
import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarnings
import com.neoterux.easyfact.data.remote.RucRecord
import com.neoterux.easyfact.invoicing.identification.IdentificationVerdict
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import java.time.Clock
import java.time.Instant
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
 * Tracer for the customer directory: a typed-in customer is validated, stored with its extra email and read
 * back, and a second customer with the same identification is refused with a typed error (CUST-01, CUST-05,
 * CUST-06). Real in-memory Room on the bundled driver, a fixed clock.
 */
class CustomerStoreTest {

    private lateinit var db: AppDatabase
    private lateinit var repository: CustomerRepository
    private val ruc = SyntheticIdNumbers.privateRuc(4)

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
        repository = CustomerRepository(db, Clock.fixed(Instant.parse("2026-10-05T15:00:00Z"), ZoneOffset.UTC))
    }

    @After
    fun close() = db.close()

    private fun input(
        id: Long? = null,
        type: CustomerIdType = CustomerIdType.RUC,
        identification: String = ruc,
        address: String? = "Av. Example 123",
        phone: String? = null,
        notes: String? = null,
        extras: List<String> = listOf("billing@example.com"),
    ) = CustomerInput(
        id = id,
        idType = type,
        identification = identification,
        legalName = "Test Customer S.A.",
        billingEmail = "customer@example.com",
        extraEmails = extras,
        address = address,
        phone = phone,
        notes = notes,
    )

    private suspend fun saved(input: CustomerInput): Long {
        val result = repository.save(input)
        assertTrue("the save was refused: $result", result is Outcome.Ok)
        return (result as Outcome.Ok).value
    }

    @Test
    fun aTypedInCustomerIsStoredWithItsExtraEmailAndReadBack() = runTest {
        val id = saved(input())

        assertEquals(
            Customer(
                id = id,
                idType = CustomerIdType.RUC,
                identification = ruc,
                legalName = "Test Customer S.A.",
                billingEmail = "customer@example.com",
                extraEmails = listOf("billing@example.com"),
                address = "Av. Example 123",
                phone = null,
                notes = null,
                lookup = null,
                archivedFrom = null,
                builtIn = false,
            ),
            repository.observe(id).first(),
        )
    }

    @Test
    fun savingAgainWithTheSameIdUpdatesTheRowAndReplacesTheExtraEmails() = runTest {
        val id = saved(input())

        val again = repository.save(input(id = id, address = "Calle Example 9", extras = listOf("a@example.com", "b@example.com")))

        assertEquals(Outcome.Ok(id), again)
        val customer = repository.observe(id).first()!!
        assertEquals("Calle Example 9", customer.address)
        assertEquals(listOf("a@example.com", "b@example.com"), customer.extraEmails)
        assertEquals(1, db.customerDao().observeAll().first().count { it.identification == ruc })
    }

    @Test
    fun aSecondCustomerWithTheSameTypeAndNumberIsRefusedAsDuplicate() = runTest {
        saved(input())

        assertEquals(
            Outcome.Err(CustomerSaveError.DuplicateIdentification(archived = false)),
            repository.save(input()),
        )
    }

    @Test
    fun aDuplicateOfAnArchivedCustomerSaysSo() = runTest {
        val id = saved(input())
        db.customerDao().setArchivedFrom(id, "2026-11", 1)

        assertEquals(
            Outcome.Err(CustomerSaveError.DuplicateIdentification(archived = true)),
            repository.save(input()),
        )
    }

    @Test
    fun theSameNumberUnderAnotherTypeIsJudgedByThatTypesOwnCheck() = runTest {
        saved(input())

        val result = repository.save(input(type = CustomerIdType.CEDULA))

        assertEquals(
            Outcome.Err(
                CustomerSaveError.Fields(
                    listOf(CustomerFieldError.Identification(IdentificationVerdict.WrongLength(expected = 10, actual = 13))),
                ),
            ),
            result,
        )
    }

    @Test
    fun editingACustomerKeepsItsOwnIdentificationWithoutADuplicateRefusal() = runTest {
        val id = saved(input())

        assertTrue(repository.save(input(id = id, phone = "020000000")) is Outcome.Ok)
        assertEquals("020000000", repository.observe(id).first()!!.phone)
    }

    @Test
    fun savingAnUnknownIdIsNotFound() = runTest {
        assertEquals(Outcome.Err(CustomerSaveError.NotFound), repository.save(input(id = 999)))
    }

    @Test
    fun absentAndBlankOptionalTextRoundTripAsNull() = runTest {
        val id = saved(input(address = null, phone = "  ", notes = ""))

        val customer = repository.observe(id).first()!!
        assertNull(customer.address)
        assertNull(customer.phone)
        assertNull(customer.notes)
    }

    @Test
    fun addressPhoneAndNotesRoundTripExactlyAsTyped() = runTest {
        val id = saved(input(address = "Av. Example 123, piso 4", phone = "+593 99 000 0000", notes = "Pays on the 5th"))

        val customer = repository.observe(id).first()!!
        assertEquals("Av. Example 123, piso 4", customer.address)
        assertEquals("+593 99 000 0000", customer.phone)
        assertEquals("Pays on the 5th", customer.notes)
    }

    @Test
    fun aRefusedSaveStoresNothing() = runTest {
        val result = repository.save(input(identification = SyntheticIdNumbers.withWrongCheckDigit(ruc, 9)))

        assertEquals(
            Outcome.Err(
                CustomerSaveError.Fields(
                    listOf(CustomerFieldError.Identification(IdentificationVerdict.BadCheckDigit)),
                ),
            ),
            result,
        )
        assertTrue(db.customerDao().observeAll().first().isEmpty())
    }

    @Test
    fun observeAllListsTheStoredCustomerWithItsExtraEmail() = runTest {
        val id = saved(input())

        val all = repository.observeAll().first().filter { it.id == id }

        assertEquals(listOf(listOf("billing@example.com")), all.map { it.extraEmails })
        assertFalse(all.single().builtIn)
    }

    @Test
    fun anAnomalousFlagIsStoredAsTheAnomalousConstantAndStillWarns() = runTest {
        val id = saved(input())

        repository.recordLookup(id, RucRecord(ruc, null, "ACTIVO", "N\u0007O", "\u200B"), Instant.parse("2026-01-10T12:00:00Z"))

        val lookup = repository.observe(id).first()!!.lookup!!
        assertEquals(TaxpayerWarnings.ANOMALOUS_FLAG, lookup.ghostFlag)
        assertEquals(TaxpayerWarnings.ANOMALOUS_FLAG, lookup.nonexistentFlag)
        assertEquals(
            listOf(TaxpayerWarning.Ghost, TaxpayerWarning.NonexistentTransactions),
            TaxpayerWarnings.warningsFor(lookup.status, lookup.ghostFlag, lookup.nonexistentFlag),
        )
    }

    @Test
    fun customerTypesNeverPrintTheirContents() {
        val customer = Customer(
            1, CustomerIdType.RUC, ruc, "Test Customer S.A.", "customer@example.com", emptyList(),
            null, null, null, null, null, false,
        )

        assertEquals("Customer(redacted)", customer.toString())
        assertEquals("CustomerInput(redacted)", input().toString())
        assertFalse(CustomerField.entries.isEmpty())
    }
}
