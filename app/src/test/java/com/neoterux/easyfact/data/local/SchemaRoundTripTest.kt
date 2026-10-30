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

package com.neoterux.easyfact.data.local

import androidx.room3.Room
import androidx.room3.useReaderConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.neoterux.easyfact.data.local.issuer.IssuerProfileEntity
import com.neoterux.easyfact.data.local.setup.SetupAckEntity
import com.neoterux.easyfact.data.local.vault.CertificateVaultEntity
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Every identity-bearing entity survives a round trip field by field, and none of them prints its contents. */
class SchemaRoundTripTest {

    private lateinit var db: AppDatabase

    private val ruc = SyntheticIdNumbers.privateRuc(7)
    private val holder = "Test Holder Synthetic S.A."
    private val candidates = "${SyntheticIdNumbers.privateRuc(8)},${SyntheticIdNumbers.privateRuc(9)}"

    private val issuer = IssuerProfileEntity(
        ruc = ruc,
        legalName = "Test Issuer S.A.",
        tradeName = "Test Trade",
        headOfficeAddress = "1 Example Street",
        establishment = "001",
        emissionPoint = "002",
        accountingRequired = true,
        specialTaxpayerNumber = "0000",
        rimpeLegend = "NEGOCIO_POPULAR",
        withholdingAgentNumber = "1",
        providerRuc = SyntheticIdNumbers.privateRuc(10),
        updatedAt = 1_700_000_000_000,
    )

    private fun vault(
        wrapped: ByteArray? = byteArrayOf(11, 12, 13, 14),
        salt: ByteArray? = byteArrayOf(21, 22, 23),
    ) = CertificateVaultEntity(
        fileName = "certificate-1.p12",
        fileGeneration = 3,
        keyGeneration = 2,
        protectionMode = "APP_PIN",
        innerKeyAlias = "inner-alias",
        outerKeyAlias = "outer-alias",
        wrappedPassword = wrapped,
        innerIv = byteArrayOf(31, 32, 33),
        outerIv = byteArrayOf(41, 42, 43),
        pinSalt = salt,
        pinIterations = 600_000,
        pinFailedAttempts = 2,
        pinLastFailureAt = 1_700_000_001_000,
        needsReentry = true,
        entryAlias = "entry-alias",
        holderName = holder,
        rucCandidates = candidates,
        notBefore = 1_600_000_000_000,
        notAfter = 1_800_000_000_000,
        importedAt = 1_700_000_002_000,
    )

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
    }

    @After
    fun close() = db.close()

    @Test
    fun theIssuerProfileRoundTripsAndNullableFieldsStayNull() = runBlocking {
        val dao = db.issuerProfileDao()
        assertNull(dao.get())

        dao.upsert(issuer)
        assertEquals(issuer, dao.get())
        assertEquals(issuer, dao.observe().first())

        val bare = issuer.copy(tradeName = null, specialTaxpayerNumber = null, withholdingAgentNumber = null, providerRuc = null)
        dao.upsert(bare)
        assertEquals(bare, dao.get())
    }

    @Test
    fun theIssuerTableHasNoProviderRucColumn() = runBlocking {
        val columns = db.useReaderConnection { connection ->
            connection.usePrepared("PRAGMA table_info(issuer_profile)") { statement ->
                buildList {
                    while (statement.step()) add(statement.getText(1))
                }
            }
        }

        assertTrue("issuer_profile has no columns: $columns", columns.contains("ruc"))
        assertFalse("provider_ruc column still present: $columns", columns.contains("provider_ruc"))
    }

    @Test
    fun theIssuerRowIsASingletonSoASecondUpsertReplacesIt() = runBlocking {
        val dao = db.issuerProfileDao()
        dao.upsert(issuer)
        dao.upsert(issuer.copy(legalName = "Test Renamed S.A."))

        assertEquals("Test Renamed S.A.", dao.get()?.legalName)
    }

    @Test
    fun theVaultRoundTripsWithEveryByteColumnIntact() = runBlocking {
        val dao = db.certificateVaultDao()
        assertNull(dao.get())
        val original = vault()

        dao.upsert(original)
        val read = dao.get()!!

        assertEquals(original, read)
        assertTrue(original.wrappedPassword!!.contentEquals(read.wrappedPassword))
        assertTrue(original.innerIv!!.contentEquals(read.innerIv))
        assertTrue(original.outerIv!!.contentEquals(read.outerIv))
        assertTrue(original.pinSalt!!.contentEquals(read.pinSalt))
        assertEquals(2, read.pinFailedAttempts)
        assertTrue(read.needsReentry)
    }

    @Test
    fun theVaultKeepsNullByteColumnsNullAndClearRemovesTheRow() = runBlocking {
        val dao = db.certificateVaultDao()
        val askEachTime = vault(wrapped = null, salt = null).let {
            CertificateVaultEntity(
                fileName = it.fileName, fileGeneration = it.fileGeneration, keyGeneration = it.keyGeneration,
                protectionMode = "ASK_EACH_TIME", innerKeyAlias = null, outerKeyAlias = null, wrappedPassword = null,
                innerIv = null, outerIv = null, pinSalt = null, pinIterations = null, pinLastFailureAt = null,
                entryAlias = it.entryAlias, holderName = it.holderName, rucCandidates = it.rucCandidates,
                notBefore = it.notBefore, notAfter = it.notAfter, importedAt = it.importedAt,
            )
        }

        dao.upsert(askEachTime)
        val read = dao.get()!!

        assertNull(read.wrappedPassword)
        assertNull(read.pinSalt)
        assertEquals(0, read.pinFailedAttempts)
        assertFalse(read.needsReentry)
        assertEquals(askEachTime, read)

        dao.clear()
        assertNull(dao.get())
        assertNull(dao.observe().first())
    }

    @Test
    fun vaultEqualityIsByByteContentOnBothSides() {
        assertEquals(vault(), vault())
        assertEquals(vault().hashCode(), vault().hashCode())
        assertNotEquals(vault(), vault(wrapped = byteArrayOf(11, 12, 13, 15)))
        assertNotEquals(vault(), vault(salt = null))
    }

    @Test
    fun setupAcknowledgementsAreTickedAndUntickedByName() = runBlocking {
        val dao = db.setupAckDao()
        assertEquals(emptyList<SetupAckEntity>(), dao.observeAll().first())

        dao.upsert(SetupAckEntity("RUC_ACTIVE", 100))
        dao.upsert(SetupAckEntity("CERTIFICATE_IS_FILE", 200))
        dao.upsert(SetupAckEntity("RUC_ACTIVE", 300))

        assertEquals(
            setOf(SetupAckEntity("RUC_ACTIVE", 300), SetupAckEntity("CERTIFICATE_IS_FILE", 200)),
            dao.observeAll().first().toSet(),
        )

        dao.remove("RUC_ACTIVE")
        assertEquals(listOf(SetupAckEntity("CERTIFICATE_IS_FILE", 200)), dao.observeAll().first())
    }

    @Test
    fun theIssuerRendersAFixedRedactedStringWithNoField() {
        val text = issuer.toString()

        assertEquals("IssuerProfileEntity(redacted)", text)
        assertFalse(text.contains(ruc))
        assertFalse(text.contains("Test Issuer"))
        assertFalse(text.contains("Example Street"))
    }

    @Test
    fun theVaultRendersAFixedRedactedStringWithNoHolderCandidateOrByte() {
        val text = vault().toString()

        assertEquals("CertificateVaultEntity(redacted)", text)
        assertFalse(text.contains(holder))
        assertFalse(text.contains(SyntheticIdNumbers.privateRuc(8)))
        assertFalse(text.contains("entry-alias"))
        assertFalse(text.contains("11, 12"))
        assertFalse(text.contains("[B@"))
    }
}
