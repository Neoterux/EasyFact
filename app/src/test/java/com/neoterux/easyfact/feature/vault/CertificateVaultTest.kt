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

import com.neoterux.easyfact.data.local.sequence.CounterAdjustmentEntity
import com.neoterux.easyfact.data.local.sequence.SequenceCounterEntity
import com.neoterux.easyfact.data.local.sequence.SequenceLedgerEntity
import com.neoterux.easyfact.data.local.vault.CertificateVaultDao
import com.neoterux.easyfact.data.local.vault.CertificateVaultEntity
import com.neoterux.easyfact.feature.vault.domain.AuthPurpose
import com.neoterux.easyfact.feature.vault.domain.CertificateSummary
import com.neoterux.easyfact.feature.vault.domain.PasswordSealing
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import com.neoterux.easyfact.feature.vault.domain.VaultError
import com.neoterux.easyfact.feature.vault.domain.VaultStage
import com.neoterux.easyfact.feature.vault.domain.VaultState
import com.neoterux.easyfact.invoicing.certificate.CertificateError
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.testing.SyntheticIdentity
import java.security.GeneralSecurityException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The vault's lifecycle on the JVM: renewal is atomic at every failure point, removal is scoped to the
 * certificate, leftovers are swept, concurrent calls serialise, and an invalidated key is reported and recovered
 * from. Fakes stand in for the Keystore, the device prompt and the files; the database is real and in memory.
 */
class CertificateVaultTest {

    /** A vault DAO whose upsert can be made to throw, to exercise the failure at the pointer commit. */
    private class FailingVaultDao(private val inner: CertificateVaultDao) : CertificateVaultDao by inner {
        @Volatile var failUpsert = false

        override suspend fun upsert(row: CertificateVaultEntity) {
            if (failUpsert) throw IllegalStateException("injected failure")
            inner.upsert(row)
        }
    }

    private lateinit var rig: VaultRig
    private lateinit var failing: FailingVaultDao
    private val password get() = VaultFixtures.PASSWORD.toCharArray()

    private val firstGenerationKeys = setOf(PasswordSealing.innerAlias(1), PasswordSealing.outerAlias(1))
    private val firstGenerationFiles = setOf(PasswordSealing.fileName(1))

    @Before
    fun open() {
        rig = VaultRig { dao -> FailingVaultDao(dao).also { failing = it } }
        runBlocking { rig.db.issuerProfileDao().upsert(VaultFixtures.issuerRow()) }
    }

    @After
    fun close() = rig.close()

    private suspend fun import(store: ByteArray): Outcome<CertificateSummary, VaultError> {
        val candidates = (rig.vault.inspect(store, password) as Outcome.Ok).value
        return rig.vault.commit(store, password, candidates.first(), ProtectionMode.DEVICE_CREDENTIAL)
    }

    private suspend fun assertUnlocksTo(expected: SyntheticIdentity) {
        val unlocked = rig.vault.unlockForSigning()
        assertTrue("unlock failed: $unlocked", unlocked is Outcome.Ok)
        assertEquals(expected.certificate, (unlocked as Outcome.Ok).value.certificate)
    }

    private fun assertOnlyFirstGenerationRemains() {
        assertEquals("keys", firstGenerationKeys, rig.keys.aliases())
        assertEquals("files", firstGenerationFiles, rig.files.list())
    }

    @Test
    fun renewalMovesToTheNextGenerationAndDeletesTheFirst() = runBlocking {
        val (storeA, _) = VaultFixtures.singleEntry("Holder A")
        val (storeB, identityB) = VaultFixtures.singleEntry("Holder B")
        assertTrue(import(storeA) is Outcome.Ok)

        assertTrue(import(storeB) is Outcome.Ok)

        val row = rig.dao.get()!!
        assertEquals(2L, row.keyGeneration)
        assertEquals(2L, row.fileGeneration)
        assertEquals(setOf(PasswordSealing.fileName(2)), rig.files.list())
        assertEquals(setOf(PasswordSealing.innerAlias(2), PasswordSealing.outerAlias(2)), rig.keys.aliases())
        assertUnlocksTo(identityB)
    }

    @Test
    fun aCancelledPromptDuringRenewalLeavesTheFirstCertificateUnlockable() = runBlocking {
        val (storeA, identityA) = VaultFixtures.singleEntry("Holder A")
        val (storeB, _) = VaultFixtures.singleEntry("Holder B")
        import(storeA)
        rig.authenticator.behaviour = PromptBehaviour.CANCEL

        val renewal = import(storeB)

        assertEquals(Outcome.Err(VaultError.AuthenticationCancelled), renewal)
        assertEquals(1L, rig.dao.get()!!.keyGeneration)
        assertOnlyFirstGenerationRemains()
        rig.authenticator.behaviour = PromptBehaviour.APPROVE
        assertUnlocksTo(identityA)
    }

    @Test
    fun aFailedInnerKeyGenerationDuringRenewalLeavesTheFirstCertificateUnlockable() = runBlocking {
        val (storeA, identityA) = VaultFixtures.singleEntry("Holder A")
        val (storeB, _) = VaultFixtures.singleEntry("Holder B")
        import(storeA)
        rig.keys.innerGenerationFailure = VaultError.NoSecureLockScreen

        val renewal = import(storeB)

        assertEquals(Outcome.Err(VaultError.NoSecureLockScreen), renewal)
        assertOnlyFirstGenerationRemains()
        rig.keys.innerGenerationFailure = null
        assertUnlocksTo(identityA)
    }

    @Test
    fun aFailedFileWriteDuringRenewalLeavesTheFirstCertificateUnlockable() = runBlocking {
        val (storeA, identityA) = VaultFixtures.singleEntry("Holder A")
        val (storeB, _) = VaultFixtures.singleEntry("Holder B")
        import(storeA)
        rig.files.failWrites = true

        val renewal = import(storeB)

        assertEquals(Outcome.Err(VaultError.StorageFailed(VaultStage.FILE_WRITE)), renewal)
        assertEquals(1L, rig.dao.get()!!.fileGeneration)
        assertOnlyFirstGenerationRemains()
        rig.files.failWrites = false
        assertUnlocksTo(identityA)
    }

    @Test
    fun aDatabaseFailureAtThePointerWriteLeavesTheFirstCertificateUnlockable() = runBlocking {
        val (storeA, identityA) = VaultFixtures.singleEntry("Holder A")
        val (storeB, _) = VaultFixtures.singleEntry("Holder B")
        import(storeA)
        failing.failUpsert = true

        val renewal = import(storeB)

        assertEquals(Outcome.Err(VaultError.StorageFailed(VaultStage.COMMIT)), renewal)
        assertEquals(1L, rig.dao.get()!!.keyGeneration)
        assertOnlyFirstGenerationRemains()
        failing.failUpsert = false
        assertUnlocksTo(identityA)
    }

    @Test
    fun aWrongPasswordIsRefusedAtImportAndNothingIsWritten() = runBlocking {
        val wrong = "not-the-password".toCharArray()
        val candidate = (rig.vault.inspect(VaultFixtures.threeEntries.store, password) as Outcome.Ok).value.single()

        val inspected = rig.vault.inspect(VaultFixtures.threeEntries.store, wrong)
        val committed = rig.vault.commit(VaultFixtures.threeEntries.store, wrong, candidate, ProtectionMode.DEVICE_CREDENTIAL)

        assertEquals(Outcome.Err(VaultError.Certificate(CertificateError.WrongPassword)), inspected)
        assertEquals(Outcome.Err(VaultError.Certificate(CertificateError.WrongPassword)), committed)
        assertNothingStored()
    }

    @Test
    fun anUnsupportedFileIsRefusedAtImportAndNothingIsWritten() = runBlocking {
        val candidate = (rig.vault.inspect(VaultFixtures.threeEntries.store, password) as Outcome.Ok).value.single()
        val garbage = ByteArray(64) { 7 }

        val inspected = rig.vault.inspect(garbage, password)
        val committed = rig.vault.commit(garbage, password, candidate, ProtectionMode.DEVICE_CREDENTIAL)

        assertEquals(Outcome.Err(VaultError.Certificate(CertificateError.UnsupportedFormat)), inspected)
        assertEquals(Outcome.Err(VaultError.Certificate(CertificateError.UnsupportedFormat)), committed)
        assertNothingStored()
    }

    private suspend fun assertNothingStored() {
        assertNull(rig.dao.get())
        assertTrue(rig.files.list().isEmpty())
        assertTrue(rig.keys.aliases().isEmpty())
        assertTrue("the prompt must not be shown for a refused file", rig.authenticator.purposes.isEmpty())
    }

    @Test
    fun removeDeletesTheCertificateAndLeavesIssuerAndCountersUntouched() = runBlocking {
        val sequence = rig.db.sequenceDao()
        sequence.insertCounter(SequenceCounterEntity("1", "01", "001", "001", lastUsed = 41, updatedAt = 5))
        sequence.insertLedger(SequenceLedgerEntity(environmentCode = "1", documentType = "01", establishment = "001", emissionPoint = "001", sequential = 41, allocatedAt = 6))
        sequence.insertAdjustment(CounterAdjustmentEntity(environmentCode = "1", documentType = "01", establishment = "001", emissionPoint = "001", kind = "INITIAL", beforeLastUsed = null, afterLastUsed = 40, at = 4))
        import(VaultFixtures.singleEntry().first)
        val issuerBefore = rig.db.issuerProfileDao().get()
        val countersBefore = sequence.allCounters()
        val maxBefore = sequence.maxIssued("1", "01", "001", "001")
        val adjustmentBefore = sequence.latestAdjustment("1", "01", "001", "001")

        val removed = rig.vault.remove()

        assertEquals(Outcome.Ok(Unit), removed)
        assertNull(rig.dao.get())
        assertTrue(rig.files.list().isEmpty())
        assertTrue(rig.keys.aliases().isEmpty())
        assertEquals(VaultState.Empty, rig.vault.state.first())
        assertEquals(issuerBefore, rig.db.issuerProfileDao().get())
        assertEquals(countersBefore, sequence.allCounters())
        assertEquals(maxBefore, sequence.maxIssued("1", "01", "001", "001"))
        assertEquals(adjustmentBefore, sequence.latestAdjustment("1", "01", "001", "001"))
        assertEquals(Outcome.Err(VaultError.NoCertificate), rig.vault.unlockForSigning())
    }

    @Test
    fun sweepOrphansDeletesEverythingTheRowDoesNotReference() = runBlocking {
        val (store, identity) = VaultFixtures.singleEntry()
        import(store)
        rig.files.plant("certificate-7.p12")
        rig.files.plant("certificate-8.p12.tmp")
        rig.keys.plant(PasswordSealing.outerAlias(7))
        rig.keys.plant("unrelated.alias")

        rig.vault.sweepOrphans()

        assertEquals(firstGenerationFiles, rig.files.list())
        assertEquals(firstGenerationKeys + "unrelated.alias", rig.keys.aliases())
        assertUnlocksTo(identity)
    }

    @Test
    fun sweepOrphansWithNoCertificateClearsLeftoversFromAnInterruptedFirstImport() = runBlocking {
        rig.files.plant("certificate-1.p12")
        rig.keys.plant(PasswordSealing.innerAlias(1))
        rig.keys.plant(PasswordSealing.outerAlias(1))

        rig.vault.sweepOrphans()

        assertTrue(rig.files.list().isEmpty())
        assertTrue(rig.keys.aliases().isEmpty())
    }

    @Test
    fun aGenerationNeverReusesAnOrphanLeftByACrash() = runBlocking {
        rig.files.plant("certificate-5.p12")
        rig.keys.plant(PasswordSealing.innerAlias(3))

        import(VaultFixtures.singleEntry().first)

        assertEquals(6L, rig.dao.get()!!.keyGeneration)
    }

    @Test
    fun twoConcurrentImportsLeaveOneCompleteGeneration() = runBlocking {
        val (storeA, identityA) = VaultFixtures.singleEntry("Holder A")
        val (storeB, identityB) = VaultFixtures.singleEntry("Holder B")

        val results = listOf(
            async(Dispatchers.Default) { import(storeA) },
            async(Dispatchers.Default) { import(storeB) },
        ).awaitAll()

        assertTrue(results.all { it is Outcome.Ok })
        val row = rig.dao.get()!!
        assertEquals(2L, row.keyGeneration)
        assertEquals(setOf(PasswordSealing.fileName(2)), rig.files.list())
        assertEquals(setOf(PasswordSealing.innerAlias(2), PasswordSealing.outerAlias(2)), rig.keys.aliases())
        assertUnlocksTo(if (row.holderName == "Holder A") identityA else identityB)
    }

    @Test
    fun aKeyInvalidatedByTheLockScreenIsReportedAndKeepsTheFile() = runBlocking {
        import(VaultFixtures.singleEntry().first)
        rig.keys.invalidate(PasswordSealing.innerAlias(1))
        val promptsBefore = rig.authenticator.purposes.size

        val unlocked = rig.vault.unlockForSigning()

        assertEquals(Outcome.Err(VaultError.KeyInvalidated), unlocked)
        assertTrue(rig.dao.get()!!.needsReentry)
        assertEquals(firstGenerationFiles, rig.files.list())
        assertTrue("state was ${rig.vault.state.first()}", rig.vault.state.first() is VaultState.NeedsReentry)
        assertEquals("no prompt is shown for a dead key", promptsBefore, rig.authenticator.purposes.size)
        assertEquals(Outcome.Err(VaultError.NeedsPasswordReentry), rig.vault.unlockForSigning())
    }

    @Test
    fun importingAgainAfterInvalidationReplacesTheDeadGeneration() = runBlocking {
        val (store, identity) = VaultFixtures.singleEntry()
        import(store)
        rig.keys.invalidate(PasswordSealing.innerAlias(1))
        rig.vault.unlockForSigning()

        assertTrue(import(store) is Outcome.Ok)

        assertFalse(rig.dao.get()!!.needsReentry)
        assertEquals(2L, rig.dao.get()!!.keyGeneration)
        assertTrue(rig.vault.state.first() is VaultState.Ready)
        assertUnlocksTo(identity)
    }

    @Test
    fun unlockingWithNothingStoredReportsNoCertificate() = runBlocking {
        assertEquals(Outcome.Err(VaultError.NoCertificate), rig.vault.unlockForSigning())
        assertTrue(rig.authenticator.purposes.isEmpty())
    }

    @Test
    fun aCancelledOrLockedOutPromptAtSigningIsReportedAndKeepsTheCertificate() = runBlocking {
        val (store, identity) = VaultFixtures.singleEntry()
        import(store)

        rig.authenticator.behaviour = PromptBehaviour.CANCEL
        assertEquals(Outcome.Err(VaultError.AuthenticationCancelled), rig.vault.unlockForSigning())
        rig.authenticator.behaviour = PromptBehaviour.LOCK_OUT
        assertEquals(Outcome.Err(VaultError.AuthenticationLockedOut), rig.vault.unlockForSigning())
        rig.authenticator.behaviour = PromptBehaviour.UNAVAILABLE
        assertEquals(Outcome.Err(VaultError.AuthenticatorUnavailable), rig.vault.unlockForSigning())

        assertFalse(rig.dao.get()!!.needsReentry)
        rig.authenticator.behaviour = PromptBehaviour.APPROVE
        assertUnlocksTo(identity)
        assertEquals(AuthPurpose.UNLOCK_FOR_SIGNING, rig.authenticator.purposes.last())
    }

    @Test
    fun theStoredPasswordIsSealedTwiceAndBoundToItsGenerationAndMode() = runBlocking {
        import(VaultFixtures.singleEntry().first)
        val row = rig.dao.get()!!
        val passwordBytes = VaultFixtures.PASSWORD.toByteArray(Charsets.UTF_8)
        val aad = PasswordSealing.aad(1, ProtectionMode.DEVICE_CREDENTIAL)
        assertEquals("easyfact.vault.v1|1|DEVICE_CREDENTIAL", String(aad, Charsets.UTF_8))

        val outerKey = rig.keys.key(row.outerKeyAlias!!)!!
        val joined = PasswordSealing.open(
            PasswordSealing.decryptCipher(outerKey, row.outerIv!!),
            PasswordSealing.Sealed(row.outerIv!!, row.wrappedPassword!!),
            aad,
        )
        assertTrue("the outer layer opens to iv then ciphertext", joined.copyOfRange(0, row.innerIv!!.size).contentEquals(row.innerIv!!))
        assertFalse("the outer layer still hides the password", containsRun(joined, passwordBytes))

        val otherGeneration = PasswordSealing.aad(2, ProtectionMode.DEVICE_CREDENTIAL)
        assertThrows(GeneralSecurityException::class.java) {
            PasswordSealing.open(
                PasswordSealing.decryptCipher(outerKey, row.outerIv!!),
                PasswordSealing.Sealed(row.outerIv!!, row.wrappedPassword!!),
                otherGeneration,
            )
        }

        val innerKey = rig.keys.key(row.innerKeyAlias!!)!!
        val innerCiphertext = joined.copyOfRange(row.innerIv!!.size, joined.size)
        val opened = PasswordSealing.open(
            PasswordSealing.decryptCipher(innerKey, row.innerIv!!),
            PasswordSealing.Sealed(row.innerIv!!, innerCiphertext),
            aad,
        )
        assertTrue("the inner layer opens to the password", opened.contentEquals(passwordBytes))
    }

    @Test
    fun noDatabaseColumnLogLineOrOtherFileHoldsThePasswordBytes() = runBlocking {
        val (store, _) = VaultFixtures.singleEntry()
        import(store)
        rig.vault.unlockForSigning()
        rig.vault.sweepOrphans()
        val passwordBytes = VaultFixtures.PASSWORD.toByteArray(Charsets.UTF_8)
        val row = rig.dao.get()!!

        val columns: List<ByteArray?> = listOf(
            row.wrappedPassword, row.innerIv, row.outerIv, row.pinSalt,
            row.fileName.toByteArray(), row.innerKeyAlias?.toByteArray(), row.outerKeyAlias?.toByteArray(),
            row.entryAlias.toByteArray(), row.holderName.toByteArray(), row.rucCandidates.toByteArray(),
            row.protectionMode.toByteArray(),
        )
        columns.forEach { if (it != null) assertFalse("a vault column holds the password", containsRun(it, passwordBytes)) }
        rig.files.list().filter { it != row.fileName }.forEach {
            assertFalse("file $it holds the password", containsRun(rig.files.read(it)!!, passwordBytes))
        }
        rig.log.lines.forEach { assertFalse("a log line holds the password: $it", it.contains(VaultFixtures.PASSWORD)) }
        assertFalse("the certificate file stores the password in the clear", containsRun(rig.files.read(row.fileName)!!, passwordBytes))
    }

    @Test
    fun noRenderedStateOrErrorNamesTheHolderTheRucOrThePassword() = runBlocking {
        import(VaultFixtures.singleEntry().first)
        val state = rig.vault.state.first() as VaultState.Ready
        val errors: List<VaultError> = listOf(
            VaultError.Certificate(CertificateError.WrongPassword),
            VaultError.NoCertificate,
            VaultError.NoSecureLockScreen,
            VaultError.AuthenticationCancelled,
            VaultError.AuthenticationLockedOut,
            VaultError.AuthenticatorUnavailable,
            VaultError.KeyInvalidated,
            VaultError.NeedsPasswordReentry,
            VaultError.StorageFailed(VaultStage.SEAL),
        )

        val rendered = listOf(state.summary.toString(), state.toString(), VaultState.NeedsReentry(state.summary).toString()) + errors.map { it.toString() }

        for (text in rendered) {
            assertFalse("holder in: $text", text.contains(VaultFixtures.HOLDER))
            assertFalse("RUC in: $text", text.contains(VaultFixtures.issuerRuc))
            assertFalse("password in: $text", text.contains(VaultFixtures.PASSWORD))
        }
        assertNotNull(state.summary.rucCandidates.firstOrNull { it == VaultFixtures.issuerRuc })
    }
}
