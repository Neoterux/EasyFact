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
import com.neoterux.easyfact.feature.certificate.ui.AccessMessage
import com.neoterux.easyfact.feature.certificate.ui.CertificateUiState
import com.neoterux.easyfact.feature.issuer.awaitState
import com.neoterux.easyfact.feature.vault.PromptBehaviour
import com.neoterux.easyfact.feature.vault.VaultFixtures
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import com.neoterux.easyfact.feature.vault.domain.UnlockSecret
import com.neoterux.easyfact.invoicing.result.Outcome
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @After
    fun close() {
        rig?.close()
    }

    /** A rig whose vault already holds one certificate under [mode]; [secure] says whether the phone has a lock screen. */
    private fun stored(mode: ProtectionMode, secure: Boolean = mode == ProtectionMode.DEVICE_CREDENTIAL): CertificateRig {
        val opened = CertificateRig(FakeImportSource(ByteArray(0)), secure).also { rig = it }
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
}
