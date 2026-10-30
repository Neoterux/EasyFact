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

import com.neoterux.easyfact.feature.vault.domain.AuthPurpose
import com.neoterux.easyfact.feature.vault.domain.PasswordSealing
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import com.neoterux.easyfact.feature.vault.domain.UnlockSecret
import com.neoterux.easyfact.feature.vault.domain.VaultError
import com.neoterux.easyfact.feature.vault.domain.VaultState
import com.neoterux.easyfact.invoicing.certificate.CertificateError
import com.neoterux.easyfact.invoicing.result.Outcome
import java.time.Duration
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The certificate key lifecycle (SETUP-08, D-11, D-12): an invalidated key is found before signing and repaired by
 * typing the password again, without losing the certificate file. Every layer is real except the Keystore.
 */
class VaultLifecycleTest {

    private lateinit var rig: VaultRig
    private val password get() = VaultFixtures.PASSWORD.toCharArray()
    private val fixture = VaultFixtures.threeEntries

    @Before
    fun open() {
        rig = VaultRig(security = FakeDeviceSecurity(secure = true))
        runBlocking { rig.db.issuerProfileDao().upsert(VaultFixtures.issuerRow()) }
    }

    @After
    fun close() = rig.close()

    private suspend fun commit(mode: ProtectionMode = ProtectionMode.DEVICE_CREDENTIAL, pin: String? = null) {
        val candidate = (rig.vault.inspect(fixture.store, password) as Outcome.Ok).value.single()
        val committed = rig.vault.commit(fixture.store, password, candidate, mode, pin?.toCharArray())
        assertTrue("commit failed: $committed", committed is Outcome.Ok)
    }

    private suspend fun row() = rig.dao.get()!!

    private suspend fun unlockWithPin(pin: String) = rig.vault.unlockForSigning(UnlockSecret.Pin(pin.toCharArray()))

    /** Commits as ask-each-time or PIN on a phone that has no lock screen, then lets the phone gain one when [thenSecure]. */
    private suspend fun commitOnLocklessPhone(mode: ProtectionMode, pin: String? = null, thenSecure: Boolean = false) {
        rig.security.secure = false
        commit(mode, pin)
        rig.security.secure = thenSecure
    }

    /** Ten wrong PINs, with the clock moved past every delay, ending in the discard of the PIN-sealed copy. */
    private suspend fun lockOutThePin() {
        for (failure in 1..9) {
            assertEquals(Outcome.Err(VaultError.WrongPin(10 - failure)), unlockWithPin(WRONG_PIN))
            rig.clock.advance(Duration.ofMinutes(61))
        }
        assertEquals(Outcome.Err(VaultError.PinLockedOut), unlockWithPin(WRONG_PIN))
    }

    @Test
    fun anInvalidatedKeyIsFoundWithoutAPromptAndTheRowNeedsReentryWithItsFileKept() = runBlocking {
        commit()
        val before = row()
        rig.keys.invalidate(before.innerKeyAlias!!)
        rig.authenticator.purposes.clear()

        rig.vault.refreshKeyHealth()

        assertTrue("no prompt may be shown", rig.authenticator.purposes.isEmpty())
        assertTrue(row().needsReentry)
        val state = rig.vault.state.first()
        assertTrue("state was $state", state is VaultState.NeedsReentry)
        assertArrayEquals("the file is kept", fixture.store, rig.files.read(before.fileName))
        assertEquals(Outcome.Err(VaultError.NeedsPasswordReentry), rig.vault.unlockForSigning())
    }

    @Test
    fun reenteringThePasswordCreatesANewKeyGenerationKeepsTheFileAndUnlocksAgain() = runBlocking {
        commit()
        val before = row()
        rig.keys.invalidate(before.innerKeyAlias!!)
        rig.vault.refreshKeyHealth()
        rig.authenticator.purposes.clear()

        val reentered = rig.vault.reenterPassword(password, ProtectionMode.DEVICE_CREDENTIAL, null)

        assertTrue("re-entry failed: $reentered", reentered is Outcome.Ok)
        val after = row()
        assertEquals(before.keyGeneration + 1, after.keyGeneration)
        assertEquals(PasswordSealing.innerAlias(after.keyGeneration), after.innerKeyAlias)
        assertEquals(PasswordSealing.outerAlias(after.keyGeneration), after.outerKeyAlias)
        assertEquals("the file name is unchanged", before.fileName, after.fileName)
        assertEquals(before.fileGeneration, after.fileGeneration)
        assertFalse(after.needsReentry)
        assertEquals(
            "only the new generation's keys remain",
            setOf(after.innerKeyAlias, after.outerKeyAlias),
            rig.keys.aliases(),
        )
        assertEquals(setOf(before.fileName), rig.files.list())
        assertEquals("one device prompt, to seal", listOf(AuthPurpose.SEAL_PASSWORD), rig.authenticator.purposes.toList())

        val unlocked = rig.vault.unlockForSigning()
        assertTrue("unlock failed: $unlocked", unlocked is Outcome.Ok)
        assertEquals(fixture.second.certificate, (unlocked as Outcome.Ok).value.certificate)
        val state = rig.vault.state.first()
        assertTrue("state was $state", state is VaultState.Ready)
    }

    @Test
    fun aWrongPasswordOnReentryChangesNothing() = runBlocking {
        commit()
        rig.keys.invalidate(row().innerKeyAlias!!)
        rig.vault.refreshKeyHealth()
        val rowBefore = row()
        val aliasesBefore = rig.keys.aliases()
        val filesBefore = rig.files.list()
        rig.authenticator.purposes.clear()

        val result = rig.vault.reenterPassword("not-the-password".toCharArray(), ProtectionMode.DEVICE_CREDENTIAL, null)

        assertEquals(Outcome.Err(VaultError.Certificate(CertificateError.WrongPassword)), result)
        assertEquals("the row is byte-identical", rowBefore, row())
        assertEquals(aliasesBefore, rig.keys.aliases())
        assertEquals(filesBefore, rig.files.list())
        assertTrue("no key was made, so no prompt", rig.authenticator.purposes.isEmpty())
        assertNotNull(rig.files.read(rowBefore.fileName))
        assertNull(rowBefore.pinSalt)
    }

    @Test
    fun afterTenWrongPinsReenteringThePasswordWithANewPinRestoresAnUnlockableVaultAndResetsTheCounter() = runBlocking {
        commitOnLocklessPhone(ProtectionMode.APP_PIN, RIGHT_PIN)
        lockOutThePin()
        val locked = row()
        assertEquals(10, locked.pinFailedAttempts)
        assertTrue(locked.needsReentry)

        val reentered = rig.vault.reenterPassword(password, ProtectionMode.APP_PIN, NEW_PIN.toCharArray())

        assertTrue("re-entry failed: $reentered", reentered is Outcome.Ok)
        val after = row()
        assertEquals(locked.keyGeneration + 1, after.keyGeneration)
        assertEquals("the counter starts again", 0, after.pinFailedAttempts)
        assertNull(after.pinLastFailureAt)
        assertFalse(after.needsReentry)
        assertNotNull("a new salt", after.pinSalt)
        assertEquals("the left-over outer key of the locked generation is gone", setOf(after.outerKeyAlias), rig.keys.aliases())
        assertEquals(locked.fileName, after.fileName)
        assertArrayEquals(fixture.store, rig.files.read(after.fileName))
        val unlocked = unlockWithPin(NEW_PIN)
        assertTrue("unlock failed: $unlocked", unlocked is Outcome.Ok)
        assertEquals(fixture.second.certificate, (unlocked as Outcome.Ok).value.certificate)
        assertEquals("the old PIN opens nothing now", Outcome.Err(VaultError.WrongPin(9)), unlockWithPin(RIGHT_PIN))
    }

    @Test
    fun aWrongPasswordAfterAPinDiscardLeavesTheLockedOutRowAsItWas() = runBlocking {
        commitOnLocklessPhone(ProtectionMode.APP_PIN, RIGHT_PIN)
        lockOutThePin()
        val locked = row()
        val aliases = rig.keys.aliases()

        val result = rig.vault.reenterPassword("not-the-password".toCharArray(), ProtectionMode.APP_PIN, NEW_PIN.toCharArray())

        assertEquals(Outcome.Err(VaultError.Certificate(CertificateError.WrongPassword)), result)
        assertEquals(locked, row())
        assertEquals(aliases, rig.keys.aliases())
    }

    @Test
    fun aLockScreenRemovedUnderADeviceCredentialRowOffersExactlyThePinAndAskEachTime() = runBlocking {
        commit()
        rig.keys.invalidate(row().innerKeyAlias!!)
        rig.security.secure = false
        rig.vault.refreshKeyHealth()
        val state = rig.vault.state.first()
        assertTrue("state was $state", state is VaultState.NeedsReentry)
        assertEquals(listOf(ProtectionMode.APP_PIN, ProtectionMode.ASK_EACH_TIME), rig.vault.availableModes())
        val stuck = row()
        val aliases = rig.keys.aliases()

        val refused = rig.vault.reenterPassword(password, ProtectionMode.DEVICE_CREDENTIAL, null)

        assertEquals("the device credential is not offered without a lock screen", Outcome.Err(VaultError.ModeUnavailable), refused)
        assertEquals(stuck, row())
        assertEquals(aliases, rig.keys.aliases())

        val chosen = rig.vault.reenterPassword(password, ProtectionMode.APP_PIN, NEW_PIN.toCharArray())

        assertTrue("re-entry failed: $chosen", chosen is Outcome.Ok)
        assertEquals("APP_PIN", row().protectionMode)
        assertTrue(unlockWithPin(NEW_PIN) is Outcome.Ok)
        assertTrue("no device prompt without a lock screen", rig.authenticator.purposes.none { it == AuthPurpose.UNLOCK_FOR_SIGNING })
    }

    @Test
    fun reenteringAsAskEachTimeKeepsNothingAndTheTypedPasswordUnlocks() = runBlocking {
        commit()
        rig.keys.invalidate(row().innerKeyAlias!!)
        rig.security.secure = false
        rig.vault.refreshKeyHealth()

        val chosen = rig.vault.reenterPassword(password, ProtectionMode.ASK_EACH_TIME, null)

        assertTrue("re-entry failed: $chosen", chosen is Outcome.Ok)
        val after = row()
        assertEquals("ASK_EACH_TIME", after.protectionMode)
        assertNull(after.wrappedPassword)
        assertNull(after.innerKeyAlias)
        assertNull(after.outerKeyAlias)
        assertEquals("every old key is gone", emptySet<String>(), rig.keys.aliases())
        val unlocked = rig.vault.unlockForSigning(UnlockSecret.Password(password))
        assertTrue("unlock failed: $unlocked", unlocked is Outcome.Ok)
    }

    @Test
    fun reenteringWithAnInvalidPinOrWithNothingStoredFailsAndWritesNothing() = runBlocking {
        assertEquals(Outcome.Err(VaultError.NoCertificate), rig.vault.reenterPassword(password, ProtectionMode.DEVICE_CREDENTIAL, null))
        commitOnLocklessPhone(ProtectionMode.ASK_EACH_TIME)
        val stored = row()

        assertEquals(Outcome.Err(VaultError.PinInvalid), rig.vault.reenterPassword(password, ProtectionMode.APP_PIN, "123".toCharArray()))
        assertEquals(Outcome.Err(VaultError.PinInvalid), rig.vault.reenterPassword(password, ProtectionMode.APP_PIN, null))

        assertEquals(stored, row())
    }

    @Test
    fun aCancelledPromptDuringReentryChangesNothingAndLeaksNoKey() = runBlocking {
        commit()
        rig.keys.invalidate(row().innerKeyAlias!!)
        rig.vault.refreshKeyHealth()
        val stuck = row()
        val aliases = rig.keys.aliases()
        rig.authenticator.behaviour = PromptBehaviour.CANCEL

        val result = rig.vault.reenterPassword(password, ProtectionMode.DEVICE_CREDENTIAL, null)

        assertEquals(Outcome.Err(VaultError.AuthenticationCancelled), result)
        assertEquals(stuck, row())
        assertEquals("the keys made for the failed attempt were removed", aliases, rig.keys.aliases())
        assertArrayEquals("the file is untouched", fixture.store, rig.files.read(stuck.fileName))
    }

    @Test
    fun switchingAPinCertificateToTheDeviceCredentialSealsItAgainWithOnePromptAndDeletesThePinState() = runBlocking {
        commitOnLocklessPhone(ProtectionMode.APP_PIN, RIGHT_PIN, thenSecure = true)
        val before = row()
        assertTrue(rig.vault.canUpgradeToDeviceCredential())
        rig.authenticator.purposes.clear()

        val switched = rig.vault.switchToDeviceCredential(UnlockSecret.Pin(RIGHT_PIN.toCharArray()))

        assertEquals(Outcome.Ok(Unit), switched)
        val after = row()
        assertEquals("DEVICE_CREDENTIAL", after.protectionMode)
        assertEquals(before.keyGeneration + 1, after.keyGeneration)
        assertEquals(PasswordSealing.innerAlias(after.keyGeneration), after.innerKeyAlias)
        assertEquals(PasswordSealing.outerAlias(after.keyGeneration), after.outerKeyAlias)
        assertNull(after.pinSalt)
        assertNull(after.pinIterations)
        assertNull(after.pinLastFailureAt)
        assertEquals(0, after.pinFailedAttempts)
        assertFalse(after.needsReentry)
        assertEquals("the previous outer key is deleted", setOf(after.innerKeyAlias, after.outerKeyAlias), rig.keys.aliases())
        assertEquals(before.fileName, after.fileName)
        assertArrayEquals(fixture.store, rig.files.read(after.fileName))
        assertEquals("one device prompt, to seal", listOf(AuthPurpose.SEAL_PASSWORD), rig.authenticator.purposes.toList())
        assertFalse("nothing to upgrade any more", rig.vault.canUpgradeToDeviceCredential())

        val unlocked = rig.vault.unlockForSigning()
        assertTrue("unlock failed: $unlocked", unlocked is Outcome.Ok)
        assertEquals(fixture.second.certificate, (unlocked as Outcome.Ok).value.certificate)
        val state = rig.vault.state.first()
        assertTrue("state was $state", state is VaultState.Ready && state.mode == ProtectionMode.DEVICE_CREDENTIAL)
    }

    @Test
    fun switchingWithoutALockScreenIsRefusedAndNothingChanges() = runBlocking {
        commitOnLocklessPhone(ProtectionMode.APP_PIN, RIGHT_PIN)
        val before = row()
        val aliases = rig.keys.aliases()

        val switched = rig.vault.switchToDeviceCredential(UnlockSecret.Pin(RIGHT_PIN.toCharArray()))

        assertEquals(Outcome.Err(VaultError.ModeUnavailable), switched)
        assertEquals(before, row())
        assertEquals(aliases, rig.keys.aliases())
        assertTrue(rig.authenticator.purposes.isEmpty())
    }

    @Test
    fun aWrongPinWhenSwitchingCostsAnAttemptAndKeepsThePinVault() = runBlocking {
        commitOnLocklessPhone(ProtectionMode.APP_PIN, RIGHT_PIN, thenSecure = true)
        val aliases = rig.keys.aliases()

        val switched = rig.vault.switchToDeviceCredential(UnlockSecret.Pin(WRONG_PIN.toCharArray()))

        assertEquals(Outcome.Err(VaultError.WrongPin(9)), switched)
        val after = row()
        assertEquals("APP_PIN", after.protectionMode)
        assertEquals("the same limit applies as for an unlock", 1, after.pinFailedAttempts)
        assertEquals(aliases, rig.keys.aliases())
        assertTrue(rig.authenticator.purposes.isEmpty())
    }

    @Test
    fun switchingFromAskEachTimeNeedsTheRightPasswordAndRefusesTheWrongKindOfSecret() = runBlocking {
        commitOnLocklessPhone(ProtectionMode.ASK_EACH_TIME, thenSecure = true)
        val before = row()
        assertTrue(rig.vault.canUpgradeToDeviceCredential())

        assertEquals(Outcome.Err(VaultError.SecretRequired), rig.vault.switchToDeviceCredential(UnlockSecret.Pin(RIGHT_PIN.toCharArray())))
        assertEquals(
            Outcome.Err(VaultError.Certificate(CertificateError.WrongPassword)),
            rig.vault.switchToDeviceCredential(UnlockSecret.Password("not-the-password".toCharArray())),
        )
        assertEquals(before, row())
        assertEquals(emptySet<String>(), rig.keys.aliases())

        assertEquals(Outcome.Ok(Unit), rig.vault.switchToDeviceCredential(UnlockSecret.Password(password)))

        val after = row()
        assertEquals("DEVICE_CREDENTIAL", after.protectionMode)
        assertEquals(setOf(after.innerKeyAlias, after.outerKeyAlias), rig.keys.aliases())
        assertTrue(rig.vault.unlockForSigning() is Outcome.Ok)
    }

    @Test
    fun theUpgradeIsOfferedOnlyForAPinOrAskEachTimeRowOnAPhoneWithALockScreen() = runBlocking {
        assertFalse("nothing stored", rig.vault.canUpgradeToDeviceCredential())
        commit()
        assertFalse("already the device credential", rig.vault.canUpgradeToDeviceCredential())
        assertEquals(
            Outcome.Err(VaultError.ModeUnavailable),
            rig.vault.switchToDeviceCredential(UnlockSecret.Pin(RIGHT_PIN.toCharArray())),
        )

        commitOnLocklessPhone(ProtectionMode.APP_PIN, RIGHT_PIN)
        assertFalse("no lock screen yet", rig.vault.canUpgradeToDeviceCredential())
        rig.security.secure = true
        assertTrue(rig.vault.canUpgradeToDeviceCredential())

        commitOnLocklessPhone(ProtectionMode.ASK_EACH_TIME)
        assertFalse(rig.vault.canUpgradeToDeviceCredential())
        rig.security.secure = true
        assertTrue(rig.vault.canUpgradeToDeviceCredential())

        commitOnLocklessPhone(ProtectionMode.APP_PIN, RIGHT_PIN, thenSecure = true)
        lockOutThePinWithoutAssertions()
        assertFalse("a row that needs the password again is repaired, not upgraded", rig.vault.canUpgradeToDeviceCredential())
    }

    @Test
    fun aKeyTheKeystoreNoLongerHoldsTakesTheReentryPathWithoutAPromptOrAnAttempt() = runBlocking {
        commit()
        val stored = row()
        rig.keys.delete(stored.outerKeyAlias!!)
        rig.authenticator.purposes.clear()

        assertEquals(Outcome.Err(VaultError.KeyInvalidated), rig.vault.unlockForSigning())

        assertTrue("no prompt was shown", rig.authenticator.purposes.isEmpty())
        assertTrue(row().needsReentry)
        assertArrayEquals("the file is kept", fixture.store, rig.files.read(stored.fileName))
        val state = rig.vault.state.first()
        assertTrue("state was $state", state is VaultState.NeedsReentry)
        assertEquals(Outcome.Err(VaultError.NeedsPasswordReentry), rig.vault.unlockForSigning())
        assertTrue(rig.vault.reenterPassword(password, ProtectionMode.DEVICE_CREDENTIAL, null) is Outcome.Ok)
        assertTrue(rig.vault.unlockForSigning() is Outcome.Ok)
    }

    @Test
    fun refreshKeyHealthAlsoFindsAnInnerKeyThatIsGone() = runBlocking {
        commit()
        rig.keys.delete(row().innerKeyAlias!!)
        rig.authenticator.purposes.clear()

        rig.vault.refreshKeyHealth()

        assertTrue(row().needsReentry)
        assertTrue(rig.authenticator.purposes.isEmpty())
    }

    @Test
    fun aPinVaultWhoseOuterKeyIsGoneIsRepairedByReentryAndNeverCostsAnAttempt() = runBlocking {
        commitOnLocklessPhone(ProtectionMode.APP_PIN, RIGHT_PIN)
        rig.keys.delete(row().outerKeyAlias!!)

        assertEquals(Outcome.Err(VaultError.KeyInvalidated), unlockWithPin(RIGHT_PIN))

        val marked = row()
        assertTrue(marked.needsReentry)
        assertEquals("the lost key is not the user's wrong PIN", 0, marked.pinFailedAttempts)
        assertEquals(Outcome.Err(VaultError.NeedsPasswordReentry), unlockWithPin(RIGHT_PIN))
        assertTrue(rig.vault.reenterPassword(password, ProtectionMode.APP_PIN, NEW_PIN.toCharArray()) is Outcome.Ok)
        assertTrue(unlockWithPin(NEW_PIN) is Outcome.Ok)
    }

    @Test
    fun refreshKeyHealthLeavesAHealthyRowAnAskEachTimeRowAndAnEmptyVaultAlone() = runBlocking {
        rig.vault.refreshKeyHealth()
        assertNull(rig.dao.get())

        commit()
        val healthy = row()
        rig.vault.refreshKeyHealth()
        assertEquals(healthy, row())

        commitOnLocklessPhone(ProtectionMode.ASK_EACH_TIME)
        val askEachTime = row()
        rig.vault.refreshKeyHealth()
        assertEquals(askEachTime, row())
        assertFalse(row().needsReentry)
    }

    @Test
    fun noPasswordOrPinReachesTheLogDuringTheLifecycle() = runBlocking {
        commitOnLocklessPhone(ProtectionMode.APP_PIN, RIGHT_PIN, thenSecure = true)
        rig.vault.switchToDeviceCredential(UnlockSecret.Pin(RIGHT_PIN.toCharArray()))
        rig.keys.invalidate(row().innerKeyAlias!!)
        rig.vault.refreshKeyHealth()
        rig.vault.reenterPassword(password, ProtectionMode.DEVICE_CREDENTIAL, null)

        val joined = rig.log.lines.joinToString("\n")
        assertFalse(joined.contains(VaultFixtures.PASSWORD))
        assertFalse(joined.contains(RIGHT_PIN))
        assertTrue("the lifecycle should have logged something", rig.log.lines.isNotEmpty())
    }

    private suspend fun lockOutThePinWithoutAssertions() {
        repeat(10) {
            unlockWithPin(WRONG_PIN)
            rig.clock.advance(Duration.ofMinutes(61))
        }
        assertTrue(row().needsReentry)
    }

    private companion object {
        const val RIGHT_PIN = "246813"
        const val WRONG_PIN = "111111"
        const val NEW_PIN = "135790"
    }
}
