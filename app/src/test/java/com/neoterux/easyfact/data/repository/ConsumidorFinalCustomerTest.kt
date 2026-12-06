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
import com.neoterux.easyfact.feature.customers.domain.ArchiveError
import com.neoterux.easyfact.feature.customers.domain.CustomerField
import com.neoterux.easyfact.feature.customers.domain.CustomerFieldError
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.domain.CustomerInput
import com.neoterux.easyfact.feature.customers.domain.CustomerSaveError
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The built-in consumidor final: always present, identity locked, never archived, email still required (D-20, OD-6). */
class ConsumidorFinalCustomerTest {

    private lateinit var db: AppDatabase
    private lateinit var repository: CustomerRepository
    private val nines = SyntheticIdNumbers.consumidorFinal()

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
        repository = CustomerRepository(db, Clock.fixed(Instant.parse("2026-10-05T15:00:00Z"), ZoneOffset.UTC))
    }

    @After
    fun close() = db.close()

    private suspend fun builtIn() = checkNotNull(repository.observeAll().first().singleOrNull { it.builtIn }) {
        "the built-in consumidor final row is missing"
    }

    private fun editOf(
        id: Long,
        type: CustomerIdType = CustomerIdType.CONSUMIDOR_FINAL,
        identification: String = nines,
        name: String = "CONSUMIDOR FINAL",
        email: String = "buyer@example.com",
        address: String? = null,
        phone: String? = null,
    ) = CustomerInput(id, type, identification, name, email, emptyList(), address, phone, null)

    @Test
    fun ensureBuiltInTwiceLeavesExactlyOneRowWithTheFixedIdentity() = runTest {
        repository.ensureBuiltIn()
        repository.ensureBuiltIn()

        val rows = db.customerDao().observeAll().first().filter { it.identificationType == "07" }
        assertEquals(1, rows.size)
        val row = rows.single()
        assertEquals(nines, row.identification)
        assertEquals("CONSUMIDOR FINAL", row.legalName)
        assertTrue(row.builtIn)
        assertEquals("", row.billingEmail)
    }

    @Test
    fun observingTheDirectorySeedsTheRowAndListsItFirst() = runTest {
        val own = repository.save(
            CustomerInput(null, CustomerIdType.RUC, SyntheticIdNumbers.privateRuc(3), "Aardvark Test S.A.", "a@example.com", emptyList(), null, null, null),
        )
        assertTrue(own is Outcome.Ok)

        val all = repository.observeAll().first()

        assertEquals(2, all.size)
        assertTrue(all.first().builtIn)
        assertEquals(CustomerIdType.CONSUMIDOR_FINAL, all.first().idType)
    }

    @Test
    fun ensureBuiltInNeverOverwritesWhatTheUserSetOnTheRow() = runTest {
        repository.ensureBuiltIn()
        val id = builtIn().id
        assertTrue(repository.save(editOf(id, email = "buyer@example.com", phone = "020000000")) is Outcome.Ok)

        repository.ensureBuiltIn()

        assertEquals("buyer@example.com", builtIn().billingEmail)
        assertEquals("020000000", builtIn().phone)
    }

    @Test
    fun changingTheNameOrTheIdentificationOrTheTypeIsLocked() = runTest {
        repository.ensureBuiltIn()
        val id = builtIn().id
        val locked = Outcome.Err(CustomerSaveError.BuiltInIdentityLocked)

        assertEquals(locked, repository.save(editOf(id, name = "Another Name")))
        assertEquals(locked, repository.save(editOf(id, identification = SyntheticIdNumbers.privateRuc(2))))
        assertEquals(locked, repository.save(editOf(id, type = CustomerIdType.RUC, identification = SyntheticIdNumbers.privateRuc(2))))
        assertEquals("CONSUMIDOR FINAL", builtIn().legalName)
        assertEquals(nines, builtIn().identification)
    }

    @Test
    fun emailAddressAndPhoneStayEditable() = runTest {
        repository.ensureBuiltIn()
        val id = builtIn().id

        val result = repository.save(editOf(id, email = "buyer@example.com", address = "Av. Example 1", phone = "020000000"))

        assertEquals(Outcome.Ok(id), result)
        val stored = builtIn()
        assertEquals("buyer@example.com", stored.billingEmail)
        assertEquals("Av. Example 1", stored.address)
        assertEquals("020000000", stored.phone)
        assertTrue(stored.builtIn)
        assertEquals(CustomerIdType.CONSUMIDOR_FINAL, stored.idType)
    }

    @Test
    fun theEmailStaysRequiredForConsumidorFinal() = runTest {
        repository.ensureBuiltIn()
        val id = builtIn().id

        assertEquals(
            Outcome.Err(CustomerSaveError.Fields(listOf(CustomerFieldError.Required(CustomerField.BILLING_EMAIL)))),
            repository.save(editOf(id, email = "")),
        )
    }

    @Test
    fun aMalformedEmailOnTheBuiltInRowIsRefusedLikeAnyOther() = runTest {
        repository.ensureBuiltIn()
        val id = builtIn().id

        val result = repository.save(editOf(id, email = "buyer@")) as Outcome.Err

        assertTrue((result.error as CustomerSaveError.Fields).errors.single() is CustomerFieldError.Email)
    }

    @Test
    fun aNewCustomerOfTypeConsumidorFinalIsRefusedFromTheForm() = runTest {
        val result = repository.save(editOf(id = 0).copy(id = null))

        assertEquals(
            Outcome.Err(
                CustomerSaveError.Fields(listOf(CustomerFieldError.Identification(IdentificationVerdict.UnknownType))),
            ),
            result,
        )
    }

    @Test
    fun theBuiltInRowCannotBeArchived() = runTest {
        repository.ensureBuiltIn()
        val id = builtIn().id

        assertEquals(Outcome.Err(ArchiveError.BuiltIn), repository.archive(id))
        assertNull(builtIn().archivedFrom)
    }
}
