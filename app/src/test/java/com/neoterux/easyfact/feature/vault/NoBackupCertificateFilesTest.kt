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

package com.neoterux.easyfact.feature.vault

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.feature.vault.domain.CertificateVault
import com.neoterux.easyfact.feature.vault.domain.PinPolicy
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import com.neoterux.easyfact.feature.vault.platform.NoBackupCertificateFiles
import com.neoterux.easyfact.invoicing.certificate.CertificateCandidate
import com.neoterux.easyfact.invoicing.result.Outcome
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Tracer for D-17, D-19 and SETUP-08: the vault stores its certificate through the real file store on a real file
 * system, with the Keystore and the prompt as software fakes. The directory does not exist when the test starts,
 * so creating it is part of what is proven.
 */
class NoBackupCertificateFilesTest {

    @get:Rule
    val temporary = TemporaryFolder()

    private lateinit var directory: File
    private lateinit var files: NoBackupCertificateFiles
    private lateinit var db: AppDatabase
    private lateinit var keys: SoftwareVaultKeys
    private lateinit var vault: CertificateVault

    private val password get() = VaultFixtures.PASSWORD.toCharArray()
    private val fixture = VaultFixtures.threeEntries

    @Before
    fun open() {
        directory = File(temporary.root, "certificate")
        files = NoBackupCertificateFiles(directory)
        db = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
        keys = SoftwareVaultKeys()
        vault = CertificateVault(
            db.certificateVaultDao(),
            db.issuerProfileDao(),
            keys,
            ApprovingAuthenticator(),
            files,
            FakeDeviceSecurity(secure = true),
            PinPolicy(iterations = FAST_PIN_ITERATIONS),
            VaultFixtures.clock,
            Logger(CapturingLogSink()),
        )
        runBlocking { db.issuerProfileDao().upsert(VaultFixtures.issuerRow()) }
    }

    @After
    fun close() = db.close()

    private suspend fun candidate(): CertificateCandidate =
        (vault.inspect(fixture.store, password) as Outcome.Ok).value.single()

    private fun onDisk(): Set<String> = directory.list().orEmpty().toSet()

    @Test
    fun aCommittedCertificateIsOnDiskUnderItsGenerationNameWithNoTemporaryFileLeft() = runBlocking {
        val committed = vault.commit(fixture.store, password, candidate(), ProtectionMode.DEVICE_CREDENTIAL)

        assertTrue("commit failed: $committed", committed is Outcome.Ok)
        assertEquals(setOf("certificate-1.p12"), onDisk())
        assertArrayEquals(fixture.store, File(directory, "certificate-1.p12").readBytes())
        val unlocked = vault.unlockForSigning()
        assertTrue("unlock failed: $unlocked", unlocked is Outcome.Ok)
        assertEquals(fixture.second.certificate, (unlocked as Outcome.Ok).value.certificate)
    }

    @Test
    fun renewalReplacesTheFileAndRemoveLeavesNoCertificateFile() = runBlocking {
        vault.commit(fixture.store, password, candidate(), ProtectionMode.DEVICE_CREDENTIAL)
        vault.commit(fixture.store, password, candidate(), ProtectionMode.DEVICE_CREDENTIAL)

        assertEquals(setOf("certificate-2.p12"), onDisk())

        val removed = vault.remove()
        assertTrue("remove failed: $removed", removed is Outcome.Ok)
        assertEquals(emptySet<String>(), onDisk())
    }

    @Test
    fun sweepOrphansDeletesAStrayTemporaryFileAndAnUnreferencedCertificateButKeepsTheReferencedOne() = runBlocking {
        vault.commit(fixture.store, password, candidate(), ProtectionMode.DEVICE_CREDENTIAL)
        directory.mkdirs()
        File(directory, "certificate-7.p12.tmp").writeBytes(byteArrayOf(1, 2, 3))
        File(directory, "certificate-7.p12").writeBytes(byteArrayOf(4, 5, 6))
        assertEquals(setOf("certificate-1.p12", "certificate-7.p12.tmp", "certificate-7.p12"), onDisk())

        vault.sweepOrphans()

        assertEquals(setOf("certificate-1.p12"), onDisk())
        assertArrayEquals(fixture.store, File(directory, "certificate-1.p12").readBytes())
    }

    @Test
    fun writingOverAnExistingNameReplacesItInOneStepAndNeverLeavesATemporaryFile() {
        assertTrue(files.writeAtomically("certificate-3.p12", ByteArray(4096) { 1 }))

        val replacement = ByteArray(16) { 2 }
        assertTrue(files.writeAtomically("certificate-3.p12", replacement))

        assertArrayEquals(replacement, files.read("certificate-3.p12"))
        assertEquals(setOf("certificate-3.p12"), onDisk())
        assertEquals(setOf("certificate-3.p12"), files.list())
    }

    @Test
    fun aMissingFileReadsAsNullAndDeletingItIsHarmless() {
        assertNull(files.read("certificate-9.p12"))
        files.delete("certificate-9.p12")

        assertFalse(directory.exists() && directory.list().orEmpty().isNotEmpty())
        assertEquals(emptySet<String>(), files.list())
    }
}
