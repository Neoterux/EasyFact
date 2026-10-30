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

import com.neoterux.easyfact.feature.vault.domain.AppPinProtection
import com.neoterux.easyfact.feature.vault.domain.PinPolicy
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import com.neoterux.easyfact.feature.vault.domain.UnlockSecret
import com.neoterux.easyfact.feature.vault.domain.VaultError
import com.neoterux.easyfact.feature.vault.domain.VaultState
import com.neoterux.easyfact.invoicing.certificate.CertificateCandidate
import com.neoterux.easyfact.invoicing.result.Outcome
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
 * Tracer for SETUP-08 on a phone without a lock screen (D-09, D-10): the vault offers the app PIN, a `.p12` is
 * committed under that PIN, and the PIN unlocks the identity of the chosen entry. Every layer is real except the
 * Keystore, so the PBKDF2 derivation, the inner seal and the outer seal all run on the JVM.
 */
class AppPinVaultTracerTest {

    private lateinit var rig: VaultRig
    private val password get() = VaultFixtures.PASSWORD.toCharArray()
    private val fixture = VaultFixtures.threeEntries

    @Before
    fun open() {
        rig = VaultRig(security = FakeDeviceSecurity(secure = false))
        runBlocking { rig.db.issuerProfileDao().upsert(VaultFixtures.issuerRow()) }
    }

    @After
    fun close() = rig.close()

    private suspend fun chosenCandidate(): CertificateCandidate =
        (rig.vault.inspect(fixture.store, password) as Outcome.Ok).value.single()

    @Test
    fun aPhoneWithoutALockScreenOffersTheAppPinAndAskEachTimeAndOneWithALockScreenOffersTheDeviceCredential() {
        assertEquals(listOf(ProtectionMode.APP_PIN, ProtectionMode.ASK_EACH_TIME), rig.vault.availableModes())

        rig.security.secure = true

        assertEquals(listOf(ProtectionMode.DEVICE_CREDENTIAL), rig.vault.availableModes())
    }

    @Test
    fun aCommittedPinStoresASaltTheIterationCountAndTwoSealsButNoInnerKeyAlias() = runBlocking {
        val committed = rig.vault.commit(fixture.store, password, chosenCandidate(), ProtectionMode.APP_PIN, "246813".toCharArray())
        assertTrue("commit failed: $committed", committed is Outcome.Ok)

        val row = rig.dao.get()
        assertNotNull(row)
        assertEquals("APP_PIN", row!!.protectionMode)
        assertEquals(16, row.pinSalt!!.size)
        assertEquals(rig.pinPolicy.iterations, row.pinIterations)
        assertEquals(0, row.pinFailedAttempts)
        assertNull(row.pinLastFailureAt)
        assertNotNull("the outer seal", row.wrappedPassword)
        assertNotNull(row.innerIv)
        assertNotNull(row.outerIv)
        assertNull("no auth-bound key exists in this mode", row.innerKeyAlias)
        assertNotNull(row.outerKeyAlias)
        assertEquals("only the outer key was created", setOf(row.outerKeyAlias), rig.keys.aliases())
        assertArrayEquals(fixture.store, rig.files.read(row.fileName))
        assertFalse(
            "the password is readable in wrapped_password",
            containsRun(row.wrappedPassword!!, VaultFixtures.PASSWORD.toByteArray(Charsets.UTF_8)),
        )
        assertTrue("the device prompt is never shown for a PIN", rig.authenticator.purposes.isEmpty())
    }

    @Test
    fun theCommittedPinUnlocksTheIdentityOfTheChosenEntryWithoutTheDevicePrompt() = runBlocking {
        rig.vault.commit(fixture.store, password, chosenCandidate(), ProtectionMode.APP_PIN, "246813".toCharArray())

        val unlocked = rig.vault.unlockForSigning(UnlockSecret.Pin("246813".toCharArray()))

        assertTrue("unlock failed: $unlocked", unlocked is Outcome.Ok)
        assertEquals(fixture.second.certificate, (unlocked as Outcome.Ok).value.certificate)
        assertTrue("the device prompt was shown", rig.authenticator.purposes.isEmpty())
        val state = rig.vault.state.first()
        assertTrue("state was $state", state is VaultState.Ready)
        assertEquals(ProtectionMode.APP_PIN, (state as VaultState.Ready).mode)
    }

    @Test
    fun aPinThatIsTooShortOrNotAsciiDigitsIsRefusedAndNothingIsWritten() = runBlocking {
        val candidate = chosenCandidate()
        // A 5-digit PIN, a letter, and the Arabic-Indic digits one to six (digits to Unicode, not to ASCII).
        val refused = listOf("12345", "12345a", "١٢٣٤٥٦", "")

        for (pin in refused) {
            val result = rig.vault.commit(fixture.store, password, candidate, ProtectionMode.APP_PIN, pin.toCharArray())

            assertEquals("pin '$pin'", Outcome.Err(VaultError.PinInvalid), result)
        }
        assertEquals(
            Outcome.Err(VaultError.PinInvalid),
            rig.vault.commit(fixture.store, password, candidate, ProtectionMode.APP_PIN, null),
        )
        assertNull("no row", rig.dao.get())
        assertTrue("no file", rig.files.list().isEmpty())
        assertTrue("no key", rig.keys.aliases().isEmpty())
    }

    @Test
    fun aModeThePhoneDoesNotOfferIsRefusedAndNothingIsWritten() = runBlocking {
        val candidate = chosenCandidate()

        val deviceCredential = rig.vault.commit(fixture.store, password, candidate, ProtectionMode.DEVICE_CREDENTIAL)
        rig.security.secure = true
        val appPin = rig.vault.commit(fixture.store, password, candidate, ProtectionMode.APP_PIN, "246813".toCharArray())

        assertEquals(Outcome.Err(VaultError.ModeUnavailable), deviceCredential)
        assertEquals(Outcome.Err(VaultError.ModeUnavailable), appPin)
        assertNull(rig.dao.get())
        assertTrue(rig.files.list().isEmpty())
        assertTrue(rig.keys.aliases().isEmpty())
    }

    @Test
    fun anAppPinRowAsksForAPinNotAPasswordOrNothing() = runBlocking {
        rig.vault.commit(fixture.store, password, chosenCandidate(), ProtectionMode.APP_PIN, "246813".toCharArray())

        assertEquals(Outcome.Err(VaultError.SecretRequired), rig.vault.unlockForSigning())
        assertEquals(Outcome.Err(VaultError.SecretRequired), rig.vault.unlockForSigning(UnlockSecret.Password(password)))
        assertEquals("a missing secret costs no attempt", 0, rig.dao.get()!!.pinFailedAttempts)
    }

    @Test
    fun theDerivationMatchesTheRfc7914Pbkdf2HmacSha256Vector() {
        val key = AppPinProtection.deriveKey("passwd".toCharArray(), "salt".toByteArray(Charsets.UTF_8), 1)

        assertEquals("AES", key.algorithm)
        assertEquals("55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc", key.encoded.toHex())
    }

    @Test
    fun theShippedPolicyIsSixDigitsSixteenSaltBytesAndSixHundredThousandRounds() {
        val policy = PinPolicy()

        assertEquals(600_000, policy.iterations)
        assertEquals(16, policy.saltBytes)
        assertEquals(6, policy.minDigits)
        assertEquals(10, policy.maxAttempts)
        assertTrue(AppPinProtection.validate("123456".toCharArray(), policy))
        assertFalse(AppPinProtection.validate("12345".toCharArray(), policy))
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
