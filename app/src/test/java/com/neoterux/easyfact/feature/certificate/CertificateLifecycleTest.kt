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

package com.neoterux.easyfact.feature.certificate

import com.neoterux.easyfact.R
import com.neoterux.easyfact.data.local.sequence.SequenceCounterEntity
import com.neoterux.easyfact.feature.certificate.ui.AccessMessage
import com.neoterux.easyfact.feature.certificate.ui.CertificateUiState
import com.neoterux.easyfact.feature.certificate.ui.FlowPurpose
import com.neoterux.easyfact.feature.certificate.ui.ImportStep
import com.neoterux.easyfact.feature.certificate.ui.SecretPurpose
import com.neoterux.easyfact.feature.issuer.awaitState
import com.neoterux.easyfact.feature.vault.PromptBehaviour
import com.neoterux.easyfact.feature.vault.VaultFixtures
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import com.neoterux.easyfact.feature.vault.domain.UnlockSecret
import com.neoterux.easyfact.invoicing.result.Outcome
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The certificate screen's lifecycle actions on the JVM (SETUP-08, SETUP-09, SETUP-10): the access check first (the
 * tracer), then expiry, renewal, removal, the screen-lock upgrade and password re-entry. The vault, its database
 * and its ports are the plan 04-09 fakes; the state holder under test is the real one.
 */
class CertificateLifecycleTest {

    private var rig: CertificateRig? = null
    private val password get() = VaultFixtures.PASSWORD.toCharArray()
    private val rightPin = "246813"
    private val wrongPin = "135790"

    /** The end of validity of the fixture certificate, from `VaultFixtures`. */
    private val notAfter = Instant.parse("2030-01-01T00:00:00Z")

    @Before
    fun installMainDispatcher() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    /** Joins the state holder's work first, so no Main resume outlives the test dispatcher it needs. */
    @After
    fun close() {
        rig?.close()
        Dispatchers.resetMain()
    }

    /** A rig whose vault already holds one certificate under [mode]; [secure] says whether the phone has a lock screen. */
    private fun stored(
        mode: ProtectionMode,
        secure: Boolean = mode == ProtectionMode.DEVICE_CREDENTIAL,
        source: FakeImportSource = FakeImportSource(ByteArray(0)),
        clockAt: Instant? = null,
    ): CertificateRig {
        val opened = CertificateRig(source, secure).also { rig = it }
        if (clockAt != null) opened.vaultRig.clock.current = clockAt
        runBlocking {
            val (store, _) = VaultFixtures.singleEntry()
            val candidate = (opened.vaultRig.vault.inspect(store, password) as Outcome.Ok).value.single()
            val pin = if (mode == ProtectionMode.APP_PIN) rightPin.toCharArray() else null
            val committed = opened.vaultRig.vault.commit(store, password, candidate, mode, pin)
            assertTrue("seeding the vault failed: $committed", committed is Outcome.Ok)
        }
        return opened
    }

    private suspend fun CertificateRig.state(predicate: (CertificateUiState) -> Boolean): CertificateUiState =
        viewModel.uiState.awaitState(predicate = predicate)

    private fun pin(digits: String) = UnlockSecret.Pin(digits.toCharArray())

    // --- Task 1: Comprobar acceso -------------------------------------------------------------------------------

    @Test
    fun theDeviceCredentialCheckSucceedsAndSaysSo() = runBlocking {
        val rig = stored(ProtectionMode.DEVICE_CREDENTIAL)
        val promptsBefore = rig.vaultRig.authenticator.purposes.size

        rig.viewModel.checkAccess(null)

        val done = rig.state { it.access != null }
        assertEquals(AccessMessage.Success(), done.access)
        assertEquals(false, done.checking)
        assertNull("no dialog is needed for the device credential", done.secretRequest)
        assertEquals("the device prompt was shown once", 1, rig.vaultRig.authenticator.purposes.size - promptsBefore)
    }

    @Test
    fun aCancelledDevicePromptSaysSoAndStillOffersTheCheck() = runBlocking {
        val rig = stored(ProtectionMode.DEVICE_CREDENTIAL)
        rig.vaultRig.authenticator.behaviour = PromptBehaviour.CANCEL

        rig.viewModel.checkAccess(null)

        val done = rig.state { it.access != null }
        assertEquals(AccessMessage.Text(R.string.certificate_error_prompt_cancelled), done.access)
        assertEquals(false, done.checking)
        assertNotNull(done.overview)
    }

    @Test
    fun theRightPinChecksOutThroughTheEntryDialog() = runBlocking {
        val rig = stored(ProtectionMode.APP_PIN)

        rig.viewModel.checkAccess(null)
        val asked = rig.state { it.secretRequest != null }
        assertEquals(ProtectionMode.APP_PIN, asked.secretRequest)
        assertNull("nothing was unlocked while the dialog asks", asked.access)

        rig.viewModel.checkAccess(pin(rightPin))

        val done = rig.state { it.access != null }
        assertEquals(AccessMessage.Success(), done.access)
        assertNull("the dialog closes on success", done.secretRequest)
    }

    @Test
    fun aWrongPinShowsTheAttemptsLeftInsideTheDialogAndKeepsItOpen() = runBlocking {
        val rig = stored(ProtectionMode.APP_PIN)
        rig.viewModel.checkAccess(null)
        rig.state { it.secretRequest != null }

        rig.viewModel.checkAccess(pin(wrongPin))

        val state = rig.state { it.secretError != null }
        assertEquals(AccessMessage.WrongPin(9), state.secretError)
        assertEquals(ProtectionMode.APP_PIN, state.secretRequest)
        assertNull(state.access)
    }

    @Test
    fun aThrottledPinShowsTheTimeToWait() = runBlocking {
        val rig = stored(ProtectionMode.APP_PIN)
        rig.viewModel.checkAccess(null)
        rig.state { it.secretRequest != null }
        for (failure in 1..5) {
            rig.viewModel.checkAccess(pin(wrongPin))
            rig.state { it.secretError == AccessMessage.WrongPin(10 - failure) }
        }

        rig.viewModel.checkAccess(pin(rightPin))

        val state = rig.state { it.secretError is AccessMessage.Throttled }
        assertEquals("a 30 second delay reads as one minute, never zero", AccessMessage.Throttled(1), state.secretError)
    }

    @Test
    fun theTenthWrongPinDiscardsTheCopyClosesTheDialogAndShowsTheReentryPath() = runBlocking {
        val rig = stored(ProtectionMode.APP_PIN)
        rig.viewModel.checkAccess(null)
        rig.state { it.secretRequest != null }
        val delays = mapOf(
            5 to Duration.ofSeconds(30),
            6 to Duration.ofMinutes(1),
            7 to Duration.ofMinutes(5),
            8 to Duration.ofMinutes(15),
            9 to Duration.ofMinutes(60),
        )
        for (failure in 1..9) {
            rig.viewModel.checkAccess(pin(wrongPin))
            rig.state { it.secretError == AccessMessage.WrongPin(10 - failure) }
            delays[failure]?.let { rig.vaultRig.clock.advance(it) }
        }

        rig.viewModel.checkAccess(pin(wrongPin))

        // The vault row and the access result reach the state through two flows, so wait for both.
        val state = rig.state { it.access != null && it.overview?.needsReentry == true }
        assertEquals(AccessMessage.Text(R.string.certificate_error_pin_discarded), state.access)
        assertNull("the dialog closes", state.secretRequest)
    }

    @Test
    fun askEachTimeAsksForThePasswordAndAWrongOneKeepsTheDialogOpen() = runBlocking {
        val rig = stored(ProtectionMode.ASK_EACH_TIME, secure = false)

        rig.viewModel.checkAccess(null)
        val asked = rig.state { it.secretRequest != null }
        assertEquals(ProtectionMode.ASK_EACH_TIME, asked.secretRequest)
        assertNull("nothing was unlocked while the dialog asks", asked.access)

        rig.viewModel.checkAccess(UnlockSecret.Password("not-the-password".toCharArray()))
        val wrong = rig.state { it.secretError != null }
        assertEquals(AccessMessage.Text(R.string.certificate_error_wrong_password), wrong.secretError)
        assertEquals(ProtectionMode.ASK_EACH_TIME, wrong.secretRequest)

        rig.viewModel.checkAccess(UnlockSecret.Password(password))
        val done = rig.state { it.access != null }
        assertEquals(AccessMessage.Success(), done.access)
        assertNull(done.secretRequest)
    }

    @Test
    fun cancellingTheEntryDialogClosesItAndChecksNothing() = runBlocking {
        val rig = stored(ProtectionMode.APP_PIN)
        rig.viewModel.checkAccess(null)
        rig.state { it.secretRequest != null }

        rig.viewModel.cancelSecretEntry()

        val state = rig.state { it.secretRequest == null }
        assertNull(state.access)
        assertNull(state.secretError)
    }

    @Test
    fun everySecretHandedToTheViewModelIsOverwrittenWithZeros() = runBlocking {
        val rig = stored(ProtectionMode.APP_PIN)
        rig.viewModel.checkAccess(null)
        rig.state { it.secretRequest != null }
        val wrong = wrongPin.toCharArray()
        val right = rightPin.toCharArray()

        rig.viewModel.checkAccess(UnlockSecret.Pin(wrong))
        rig.state { it.secretError != null }
        assertTrue("a wrong PIN was left readable", wrong.all { it == '\u0000' })

        rig.viewModel.checkAccess(UnlockSecret.Pin(right))
        rig.state { it.access != null }
        assertTrue("the right PIN was left readable", right.all { it == '\u0000' })
    }

    // --- Task 2: expiry at a glance, renew, remove, upgrade, re-entry -------------------------------------------------

    @Test
    fun aCertificateFortyFiveDaysFromExpiryCarriesTheSixtyDayReminder() = runBlocking {
        val rig = stored(ProtectionMode.DEVICE_CREDENTIAL, clockAt = notAfter.minus(Duration.ofDays(45)))

        val overview = rig.state { it.overview != null }.overview!!

        assertEquals(45L, overview.daysLeft)
        assertEquals(60, overview.reminderTier)
        assertFalse(overview.expired)
    }

    @Test
    fun sevenDaysLeftIsTheSevenDayTierAndSixtyOneDaysHasNone() = runBlocking {
        val seven = stored(ProtectionMode.DEVICE_CREDENTIAL, clockAt = notAfter.minus(Duration.ofDays(7)))
        val overview = seven.state { it.overview != null }.overview!!
        assertEquals(7, overview.reminderTier)
        seven.close()

        val sixtyOne = stored(ProtectionMode.DEVICE_CREDENTIAL, clockAt = notAfter.minus(Duration.ofDays(61)))
        val none = sixtyOne.state { it.overview != null }.overview!!
        assertEquals(61L, none.daysLeft)
        assertNull(none.reminderTier)
    }

    @Test
    fun anExpiredCertificateIsMarkedWhenTheScreenComesBack() = runBlocking {
        val rig = stored(ProtectionMode.DEVICE_CREDENTIAL)
        rig.state { it.overview != null }

        rig.vaultRig.clock.current = notAfter.plus(Duration.ofDays(1))
        rig.viewModel.onResume()

        val overview = rig.state { it.overview?.expired == true }.overview!!
        assertNull(overview.daysLeft)
        assertNull(overview.reminderTier)
    }

    @Test
    fun aCertificateNotValidYetIsMarkedWhenTheScreenComesBack() = runBlocking {
        val rig = stored(ProtectionMode.DEVICE_CREDENTIAL)
        rig.state { it.overview != null }

        rig.vaultRig.clock.current = Instant.parse("2024-06-01T12:00:00Z")
        rig.viewModel.onResume()

        assertTrue(rig.state { it.overview?.notYetValid == true }.overview!!.notYetValid)
    }

    @Test
    fun askingToRemoveOnlyAsksAndKeepingTheCertificateChangesNothing() = runBlocking {
        val rig = stored(ProtectionMode.DEVICE_CREDENTIAL)
        rig.state { it.overview != null }

        rig.viewModel.requestRemove()
        val asked = rig.state { it.confirmingRemove }
        assertNotNull("nothing is removed before the confirmation", asked.overview)
        assertNotNull(rig.vaultRig.dao.get())

        rig.viewModel.cancelRemove()
        val kept = rig.state { !it.confirmingRemove }
        assertNotNull(kept.overview)
        assertNotNull(rig.vaultRig.dao.get())
    }

    @Test
    fun confirmingTheRemovalEmptiesTheVaultAndKeepsTheIssuerAndTheCounters() = runBlocking {
        val rig = stored(ProtectionMode.DEVICE_CREDENTIAL)
        val db = rig.vaultRig.db
        db.issuerProfileDao().upsert(VaultFixtures.issuerRow())
        db.sequenceDao().insertCounter(SequenceCounterEntity("1", "01", "001", "001", lastUsed = 41, updatedAt = 5))
        val issuerBefore = db.issuerProfileDao().get()
        val countersBefore = db.sequenceDao().allCounters()
        rig.state { it.overview != null }

        rig.viewModel.requestRemove()
        rig.viewModel.confirmRemove()

        val state = rig.state { it.overview == null && !it.confirmingRemove }
        assertNull(rig.vaultRig.dao.get())
        assertTrue(rig.vaultRig.files.list().isEmpty())
        assertEquals(issuerBefore, db.issuerProfileDao().get())
        assertEquals(countersBefore, db.sequenceDao().allCounters())
        assertNull("removal is not a failure", state.access)
    }

    @Test
    fun renewingKeepsTheOldCertificateUsableUntilTheNewOneIsStored() = runBlocking {
        val source = FakeImportSource(ByteArray(0))
        val rig = stored(ProtectionMode.APP_PIN, source = source)
        source.result = Outcome.Ok(VaultFixtures.singleEntry(holder = "Renewed Holder").first)
        rig.state { it.overview?.holderName == VaultFixtures.HOLDER }

        rig.viewModel.renew()
        val picking = rig.state { it.import == ImportStep.PickFile }
        assertEquals(FlowPurpose.RENEW, picking.purpose)
        rig.viewModel.onFilePicked(FAKE_URI)
        rig.state { it.import == ImportStep.EnterPassword }
        rig.viewModel.onPasswordSubmitted(password)
        val choosing = rig.state { it.import is ImportStep.ChooseProtection }
        assertEquals("the stored certificate is still the old one", VaultFixtures.HOLDER, choosing.overview!!.holderName)
        val before = rig.vaultRig.vault.unlockForSigning(UnlockSecret.Pin(rightPin.toCharArray()))
        assertTrue("the old certificate must still unlock before the commit: $before", before is Outcome.Ok)

        rig.viewModel.onProtectionChosen(ProtectionMode.APP_PIN)
        rig.state { it.import == ImportStep.SetPin }
        rig.viewModel.onPinSubmitted(rightPin.toCharArray(), rightPin.toCharArray())

        val done = rig.state { it.import == ImportStep.Done && it.overview?.holderName == "Renewed Holder" }
        assertEquals(FlowPurpose.RENEW, done.purpose)
        assertTrue(rig.vaultRig.vault.unlockForSigning(UnlockSecret.Pin(rightPin.toCharArray())) is Outcome.Ok)
    }

    @Test
    fun cancellingARenewalLeavesTheStoredCertificateAlone() = runBlocking {
        val rig = stored(ProtectionMode.DEVICE_CREDENTIAL)
        rig.state { it.overview != null }

        rig.viewModel.renew()
        rig.state { it.import == ImportStep.PickFile }
        rig.viewModel.cancelImport()

        val state = rig.state { it.import == ImportStep.Idle }
        assertEquals(VaultFixtures.HOLDER, state.overview!!.holderName)
        assertEquals(FlowPurpose.IMPORT, state.purpose)
    }

    @Test
    fun theUpgradeIsOfferedOnlyWhenThePhoneHasALockScreenAndTheProtectionIsAPinOrAskEachTime() = runBlocking {
        val rig = stored(ProtectionMode.APP_PIN)
        assertFalse(rig.state { it.overview != null }.canUpgrade)

        rig.vaultRig.security.secure = true
        rig.viewModel.onResume()

        assertTrue(rig.state { it.canUpgrade }.canUpgrade)
    }

    @Test
    fun aDeviceCredentialCertificateIsNeverOfferedTheUpgrade() = runBlocking {
        val rig = stored(ProtectionMode.DEVICE_CREDENTIAL)
        rig.state { it.overview != null }

        rig.viewModel.onResume()

        assertFalse(rig.state { it.overview != null }.canUpgrade)
    }

    @Test
    fun upgradingWithTheRightPinLeavesTheDeviceCredentialMode() = runBlocking {
        val rig = stored(ProtectionMode.APP_PIN)
        rig.vaultRig.security.secure = true
        rig.viewModel.onResume()
        rig.state { it.canUpgrade }

        rig.viewModel.upgradeToScreenLock(null)
        val asked = rig.state { it.secretRequest != null }
        assertEquals(ProtectionMode.APP_PIN, asked.secretRequest)
        assertEquals(SecretPurpose.UPGRADE, asked.secretPurpose)

        rig.viewModel.submitSecret(rightPin.toCharArray())

        val done = rig.state { it.access != null && it.overview?.mode == ProtectionMode.DEVICE_CREDENTIAL }
        assertEquals(AccessMessage.Success(R.string.certificate_upgrade_done), done.access)
        assertNull(done.secretRequest)
        assertEquals(ProtectionMode.DEVICE_CREDENTIAL.name, rig.vaultRig.dao.get()!!.protectionMode)
        assertFalse(rig.state { !it.canUpgrade }.canUpgrade)
    }

    @Test
    fun aWrongPinWhileUpgradingKeepsTheDialogAndTheMode() = runBlocking {
        val rig = stored(ProtectionMode.APP_PIN)
        rig.vaultRig.security.secure = true
        rig.viewModel.onResume()
        rig.state { it.canUpgrade }
        rig.viewModel.upgradeToScreenLock(null)
        rig.state { it.secretRequest != null }

        rig.viewModel.submitSecret(wrongPin.toCharArray())

        val state = rig.state { it.secretError != null }
        assertEquals(AccessMessage.WrongPin(9), state.secretError)
        assertEquals(SecretPurpose.UPGRADE, state.secretPurpose)
        assertEquals(ProtectionMode.APP_PIN.name, rig.vaultRig.dao.get()!!.protectionMode)
    }

    @Test
    fun aLostKeyIsFoundWhenTheScreenComesBack() = runBlocking {
        val rig = stored(ProtectionMode.DEVICE_CREDENTIAL)
        rig.state { it.overview != null }
        rig.vaultRig.keys.invalidate(rig.vaultRig.dao.get()!!.innerKeyAlias!!)

        rig.viewModel.onResume()

        assertTrue(rig.state { it.overview?.needsReentry == true }.overview!!.needsReentry)
    }

    @Test
    fun typingThePasswordAgainRestoresACertificateWhoseKeyWasLost() = runBlocking {
        val rig = stored(ProtectionMode.DEVICE_CREDENTIAL)
        rig.state { it.overview != null }
        rig.vaultRig.keys.invalidate(rig.vaultRig.dao.get()!!.innerKeyAlias!!)
        rig.viewModel.onResume()
        rig.state { it.overview?.needsReentry == true }

        rig.viewModel.startReentry()
        val asking = rig.state { it.import == ImportStep.EnterPassword }
        assertEquals(FlowPurpose.REENTER, asking.purpose)
        rig.viewModel.onPasswordSubmitted(password)

        val done = rig.state { it.import == ImportStep.Done && it.overview?.needsReentry == false }
        assertEquals(ProtectionMode.DEVICE_CREDENTIAL, done.overview!!.mode)
        rig.viewModel.checkAccess(null)
        assertEquals(AccessMessage.Success(), rig.state { it.access != null }.access)
    }

    @Test
    fun aWrongPasswordOnReentryShowsTheMessageAndChangesNothing() = runBlocking {
        val rig = stored(ProtectionMode.DEVICE_CREDENTIAL)
        rig.state { it.overview != null }
        rig.vaultRig.keys.invalidate(rig.vaultRig.dao.get()!!.innerKeyAlias!!)
        rig.viewModel.onResume()
        rig.state { it.overview?.needsReentry == true }
        val rowBefore = rig.vaultRig.dao.get()!!

        rig.viewModel.startReentry()
        rig.state { it.import == ImportStep.EnterPassword }
        rig.viewModel.onPasswordSubmitted("not-the-password".toCharArray())

        val state = rig.state { it.message != null }
        assertEquals(R.string.certificate_error_wrong_password, state.message)
        assertEquals(ImportStep.EnterPassword, state.import)
        assertEquals(FlowPurpose.REENTER, state.purpose)
        assertEquals(rowBefore.keyGeneration, rig.vaultRig.dao.get()!!.keyGeneration)
    }

    @Test
    fun whenThePhoneLostItsLockScreenTheProtectionChoiceIsOfferedAgain() = runBlocking {
        val rig = stored(ProtectionMode.DEVICE_CREDENTIAL)
        rig.state { it.overview != null }
        rig.vaultRig.keys.invalidate(rig.vaultRig.dao.get()!!.innerKeyAlias!!)
        rig.vaultRig.security.secure = false
        rig.viewModel.onResume()
        rig.state { it.overview?.needsReentry == true }

        rig.viewModel.startReentry()
        rig.state { it.import == ImportStep.EnterPassword }
        rig.viewModel.onPasswordSubmitted(password)

        val choosing = rig.state { it.import is ImportStep.ChooseProtection }
        assertEquals(
            listOf(ProtectionMode.APP_PIN, ProtectionMode.ASK_EACH_TIME),
            (choosing.import as ImportStep.ChooseProtection).modes,
        )
        rig.viewModel.onProtectionChosen(ProtectionMode.ASK_EACH_TIME)

        val done = rig.state { it.import == ImportStep.Done && it.overview?.needsReentry == false }
        assertEquals(ProtectionMode.ASK_EACH_TIME, done.overview!!.mode)
    }

    @Test
    fun reenteringThePasswordWithANewPinRestoresAPinCertificate() = runBlocking {
        val rig = stored(ProtectionMode.APP_PIN)
        rig.state { it.overview != null }
        for (failure in 1..9) {
            rig.vaultRig.vault.unlockForSigning(pin(wrongPin))
            rig.vaultRig.clock.advance(Duration.ofMinutes(61))
        }
        rig.vaultRig.vault.unlockForSigning(pin(wrongPin))
        rig.state { it.overview?.needsReentry == true }

        rig.viewModel.reenterPassword(password, ProtectionMode.APP_PIN, "864209".toCharArray())

        val done = rig.state { it.overview?.needsReentry == false }
        assertEquals(ProtectionMode.APP_PIN, done.overview!!.mode)
        assertTrue(rig.vaultRig.vault.unlockForSigning(pin("864209")) is Outcome.Ok)
    }

    @Test
    fun theSecretsOfTheReentryAreOverwrittenWithZeros() = runBlocking {
        val rig = stored(ProtectionMode.DEVICE_CREDENTIAL)
        rig.state { it.overview != null }
        rig.vaultRig.keys.invalidate(rig.vaultRig.dao.get()!!.innerKeyAlias!!)
        rig.viewModel.onResume()
        rig.state { it.overview?.needsReentry == true }
        val typed = password

        rig.viewModel.reenterPassword(typed, ProtectionMode.DEVICE_CREDENTIAL, null)

        rig.state { it.overview?.needsReentry == false }
        assertTrue("the typed password was left readable", typed.all { it == '\u0000' })
    }
}
