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

import com.neoterux.easyfact.data.local.vault.CertificateVaultEntity
import com.neoterux.easyfact.feature.vault.domain.AppPinProtection
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import com.neoterux.easyfact.feature.vault.domain.UnlockSecret
import com.neoterux.easyfact.feature.vault.domain.VaultError
import com.neoterux.easyfact.feature.vault.domain.VaultStage
import com.neoterux.easyfact.feature.vault.domain.VaultState
import com.neoterux.easyfact.invoicing.certificate.CertificateError
import com.neoterux.easyfact.invoicing.result.Outcome
import java.time.Duration
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * D-09 and D-10 on a phone without a lock screen: the attempt counter is written before a PIN is checked, the
 * delays escalate, the tenth failure discards the PIN-sealed copy, and ask-each-time keeps nothing. The clock is
 * moved by hand, so the delays are exact and the tests take no real time.
 */
class NoLockScreenVaultTest {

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

    private suspend fun commit(mode: ProtectionMode, pin: String? = null) {
        val candidate = (rig.vault.inspect(fixture.store, password) as Outcome.Ok).value.single()
        val committed = rig.vault.commit(fixture.store, password, candidate, mode, pin?.toCharArray())
        assertTrue("commit failed: $committed", committed is Outcome.Ok)
    }

    private suspend fun unlockWithPin(pin: String) = rig.vault.unlockForSigning(UnlockSecret.Pin(pin.toCharArray()))

    private suspend fun unlockWithPassword(typed: String) = rig.vault.unlockForSigning(UnlockSecret.Password(typed.toCharArray()))

    private suspend fun row() = rig.dao.get()!!

    /** The row with the given pin columns replaced; the entity has no `copy` on purpose. */
    private fun CertificateVaultEntity.with(pinIterations: Int? = this.pinIterations, pinFailedAttempts: Int = this.pinFailedAttempts) =
        CertificateVaultEntity(
            id = id,
            fileName = fileName,
            fileGeneration = fileGeneration,
            keyGeneration = keyGeneration,
            protectionMode = protectionMode,
            innerKeyAlias = innerKeyAlias,
            outerKeyAlias = outerKeyAlias,
            wrappedPassword = wrappedPassword,
            innerIv = innerIv,
            outerIv = outerIv,
            pinSalt = pinSalt,
            pinIterations = pinIterations,
            pinFailedAttempts = pinFailedAttempts,
            pinLastFailureAt = pinLastFailureAt,
            needsReentry = needsReentry,
            entryAlias = entryAlias,
            holderName = holderName,
            rucCandidates = rucCandidates,
            notBefore = notBefore,
            notAfter = notAfter,
            importedAt = importedAt,
        )

    @Test
    fun theFirstFourWrongPinsCostNoDelayAndCountDownTheAttemptsLeft() = runBlocking {
        commit(ProtectionMode.APP_PIN, RIGHT)

        for (failure in 1..4) {
            assertEquals(Outcome.Err(VaultError.WrongPin(10 - failure)), unlockWithPin(WRONG))
            assertEquals(failure, row().pinFailedAttempts)
        }

        assertTrue("the right PIN is accepted at once", unlockWithPin(RIGHT) is Outcome.Ok)
        assertEquals("a success resets the counter", 0, row().pinFailedAttempts)
        assertNull(row().pinLastFailureAt)
    }

    @Test
    fun theFifthWrongPinStartsAThirtySecondDelayThatEvenTheRightPinMustWaitOut() = runBlocking {
        commit(ProtectionMode.APP_PIN, RIGHT)
        repeat(4) { unlockWithPin(WRONG) }

        assertEquals(Outcome.Err(VaultError.WrongPin(5)), unlockWithPin(WRONG))
        assertEquals(rig.clock.millis(), row().pinLastFailureAt)
        val retryAt = rig.clock.current.plusSeconds(30)

        assertEquals(Outcome.Err(VaultError.PinThrottled(retryAt)), unlockWithPin(RIGHT))
        assertEquals("a refused attempt is not counted", 5, row().pinFailedAttempts)
        rig.clock.advance(Duration.ofMillis(29_999))
        assertEquals("the delay is not over a millisecond early", Outcome.Err(VaultError.PinThrottled(retryAt)), unlockWithPin(RIGHT))

        rig.clock.advance(Duration.ofMillis(1))
        val unlocked = unlockWithPin(RIGHT)
        assertTrue("unlock failed: $unlocked", unlocked is Outcome.Ok)
        assertEquals(fixture.second.certificate, (unlocked as Outcome.Ok).value.certificate)
        assertEquals(0, row().pinFailedAttempts)
        assertNull(row().pinLastFailureAt)
    }

    @Test
    fun theDelaysEscalateToAnHourAndATenthWrongPinDiscardsThePinSealedCopy() = runBlocking {
        commit(ProtectionMode.APP_PIN, RIGHT)
        val delays = mapOf(
            5 to Duration.ofSeconds(30),
            6 to Duration.ofMinutes(1),
            7 to Duration.ofMinutes(5),
            8 to Duration.ofMinutes(15),
            9 to Duration.ofMinutes(60),
        )

        for (failure in 1..9) {
            assertEquals(Outcome.Err(VaultError.WrongPin(10 - failure)), unlockWithPin(WRONG))
            val delay = delays[failure] ?: continue
            assertEquals(
                "after failure $failure",
                Outcome.Err(VaultError.PinThrottled(rig.clock.current.plus(delay))),
                unlockWithPin(RIGHT),
            )
            rig.clock.advance(delay)
        }
        assertEquals(Outcome.Err(VaultError.PinLockedOut), unlockWithPin(WRONG))

        val discarded = row()
        assertNull("the outer seal is gone", discarded.wrappedPassword)
        assertNull(discarded.innerIv)
        assertNull(discarded.outerIv)
        assertNull(discarded.pinSalt)
        assertNull(discarded.pinIterations)
        assertNull(discarded.pinLastFailureAt)
        assertEquals("the counter stays at the limit", 10, discarded.pinFailedAttempts)
        assertTrue(discarded.needsReentry)
        assertNotNull("the certificate file is kept", rig.files.read(discarded.fileName))
        val state = rig.vault.state.first()
        assertTrue("state was $state", state is VaultState.NeedsReentry)
        assertEquals(
            "even the right PIN has nothing left to open",
            Outcome.Err(VaultError.NeedsPasswordReentry),
            unlockWithPin(RIGHT),
        )
    }

    @Test
    fun theCounterIsWrittenBeforeTheKeyIsDerivedSoACrashedDerivationStillCosts() = runBlocking {
        commit(ProtectionMode.APP_PIN, RIGHT)
        // Zero rounds make the derivation throw, as an interrupted or failing derivation would.
        rig.dao.upsert(row().with(pinIterations = 0))

        val result = unlockWithPin(RIGHT)

        assertEquals(Outcome.Err(VaultError.StorageFailed(VaultStage.UNSEAL)), result)
        assertEquals("the attempt was counted before the derivation ran", 1, row().pinFailedAttempts)
        assertEquals(rig.clock.millis(), row().pinLastFailureAt)
    }

    @Test
    fun aRowAlreadyAtTheLimitIsLockedOutWithoutDerivingAKey() = runBlocking {
        commit(ProtectionMode.APP_PIN, RIGHT)
        rig.dao.upsert(row().with(pinFailedAttempts = 10))

        assertEquals(Outcome.Err(VaultError.PinLockedOut), unlockWithPin(RIGHT))

        assertNull(row().wrappedPassword)
        assertTrue(row().needsReentry)
    }

    @Test
    fun aMissingCertificateFileCostsNoAttempt() = runBlocking {
        commit(ProtectionMode.APP_PIN, RIGHT)
        rig.files.delete(row().fileName)

        assertEquals(Outcome.Err(VaultError.StorageFailed(VaultStage.FILE_READ)), unlockWithPin(WRONG))
        assertEquals(0, row().pinFailedAttempts)
    }

    @Test
    fun noPinReachesTheLogOrAnyRenderedValue() = runBlocking {
        commit(ProtectionMode.APP_PIN, RIGHT)
        val results = listOf(unlockWithPin(WRONG), unlockWithPin(RIGHT), unlockWithPin("12"))

        val rendered = results.joinToString("\n") { it.toString() } + rig.log.lines.joinToString("\n") +
            UnlockSecret.Pin(RIGHT.toCharArray()) + UnlockSecret.Password(RIGHT.toCharArray())

        assertFalse(rendered.contains(RIGHT))
        assertFalse(rendered.contains(WRONG))
    }

    @Test
    fun askEachTimeKeepsNoPasswordNoKeyAndNoPinState() = runBlocking {
        commit(ProtectionMode.ASK_EACH_TIME)

        val stored = row()
        assertEquals("ASK_EACH_TIME", stored.protectionMode)
        assertNull(stored.wrappedPassword)
        assertNull(stored.innerIv)
        assertNull(stored.outerIv)
        assertNull(stored.innerKeyAlias)
        assertNull(stored.outerKeyAlias)
        assertNull(stored.pinSalt)
        assertNull(stored.pinIterations)
        assertEquals(0, stored.pinFailedAttempts)
        assertTrue("no key exists", rig.keys.aliases().isEmpty())
        assertEquals(setOf(stored.fileName), rig.files.list())
        assertTrue(rig.authenticator.purposes.isEmpty())
    }

    @Test
    fun askEachTimeUnlocksWithTheRightPasswordAndRefusesAWrongOneOrNone() = runBlocking {
        commit(ProtectionMode.ASK_EACH_TIME)

        val unlocked = unlockWithPassword(VaultFixtures.PASSWORD)
        assertTrue("unlock failed: $unlocked", unlocked is Outcome.Ok)
        assertEquals(fixture.second.certificate, (unlocked as Outcome.Ok).value.certificate)
        assertEquals(
            Outcome.Err(VaultError.Certificate(CertificateError.WrongPassword)),
            unlockWithPassword("not-the-password"),
        )
        assertEquals(Outcome.Err(VaultError.SecretRequired), rig.vault.unlockForSigning(null))
        assertEquals(Outcome.Err(VaultError.SecretRequired), unlockWithPin(RIGHT))
        assertTrue("the device prompt is never shown", rig.authenticator.purposes.isEmpty())
        val state = rig.vault.state.first()
        assertEquals(ProtectionMode.ASK_EACH_TIME, (state as VaultState.Ready).mode)
    }

    @Test
    fun aModeThePhoneDoesNotOfferWritesNothingWhicheverWayRound() = runBlocking {
        val candidate = (rig.vault.inspect(fixture.store, password) as Outcome.Ok).value.single()
        rig.security.secure = true

        val askEachTime = rig.vault.commit(fixture.store, password, candidate, ProtectionMode.ASK_EACH_TIME)

        assertEquals(Outcome.Err(VaultError.ModeUnavailable), askEachTime)
        assertNull(rig.dao.get())
        assertTrue(rig.files.list().isEmpty())
    }

    @Test
    fun theDelayCurveIsNoneForFourThenHalfAMinuteOneFiveFifteenAndSixtyMinutes() {
        for (failures in 0..4) assertEquals("failures $failures", Duration.ZERO, AppPinProtection.delayAfter(failures))
        assertEquals(Duration.ofSeconds(30), AppPinProtection.delayAfter(5))
        assertEquals(Duration.ofMinutes(1), AppPinProtection.delayAfter(6))
        assertEquals(Duration.ofMinutes(5), AppPinProtection.delayAfter(7))
        assertEquals(Duration.ofMinutes(15), AppPinProtection.delayAfter(8))
        assertEquals(Duration.ofMinutes(60), AppPinProtection.delayAfter(9))
    }

    private companion object {
        const val RIGHT = "246813"
        const val WRONG = "000000"
    }
}
