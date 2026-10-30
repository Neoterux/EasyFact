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
import com.neoterux.easyfact.feature.certificate.ui.ImportStep
import com.neoterux.easyfact.feature.issuer.awaitState
import com.neoterux.easyfact.feature.vault.VaultFixtures
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.testing.Pkcs12Encoding
import com.neoterux.easyfact.testing.Pkcs12Entry
import com.neoterux.easyfact.testing.RucPlacement
import com.neoterux.easyfact.testing.SyntheticCertificates
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The import flow's decisions (SETUP-06, SETUP-07, D-09, D-14): choosing between entries, choosing a protection on
 * a phone without a lock screen, typing a PIN twice, and wiping what was typed.
 */
class CertificateViewModelTest {

    private var rig: CertificateRig? = null
    private val password get() = VaultFixtures.PASSWORD.toCharArray()

    @After
    fun close() {
        rig?.close()
    }

    private fun open(store: ByteArray, secure: Boolean = true): CertificateRig {
        val opened = CertificateRig(FakeImportSource(store), secure).also { rig = it }
        runBlocking { opened.vaultRig.db.issuerProfileDao().upsert(VaultFixtures.issuerRow()) }
        return opened
    }

    /** A store with two usable key entries, both carrying the issuer's number, under different holders. */
    private fun twoEntryStore(): ByteArray {
        val notBefore = Instant.parse("2025-01-01T00:00:00Z")
        val notAfter = Instant.parse("2030-01-01T00:00:00Z")
        fun identity(holder: String) =
            SyntheticCertificates.signingIdentity(holder, VaultFixtures.issuerRuc, RucPlacement.SUBJECT_SERIAL_NUMBER, notBefore, notAfter)
        return SyntheticCertificates.pkcs12(
            listOf(Pkcs12Entry.Key("first", identity("Holder One")), Pkcs12Entry.Key("second", identity("Holder Two"))),
            password,
            Pkcs12Encoding.LEGACY_PBE,
        )
    }

    private suspend fun CertificateRig.toPasswordStep() {
        viewModel.startImport()
        viewModel.onFilePicked(FAKE_URI)
        viewModel.uiState.awaitState { it.import == ImportStep.EnterPassword }
    }

    // --- Entry choice ------------------------------------------------------------------------------

    @Test
    fun severalUsableEntriesAreListedByHolderAndExpiryInTheInspectorsOrder() = runBlocking<Unit> {
        val rig = open(twoEntryStore())
        val expected = (rig.vaultRig.vault.inspect(twoEntryStore(), password) as Outcome.Ok).value

        rig.toPasswordStep()
        rig.viewModel.onPasswordSubmitted(password)

        val step = rig.viewModel.uiState.awaitState { it.import is ImportStep.ChooseEntry }.import as ImportStep.ChooseEntry
        assertEquals(2, step.options.size)
        assertEquals(expected.map { it.holderName }, step.options.map { it.holderName })
        assertEquals(expected.map { it.notAfter }, step.options.map { it.notAfter })
        assertNull("nothing is stored before the user chooses", rig.vaultRig.dao.get())
    }

    @Test
    fun choosingTheSecondOptionStoresTheSecondEntry() = runBlocking<Unit> {
        val store = twoEntryStore()
        val rig = open(store)
        val expected = (rig.vaultRig.vault.inspect(store, password) as Outcome.Ok).value
        rig.toPasswordStep()
        rig.viewModel.onPasswordSubmitted(password)
        val step = rig.viewModel.uiState.awaitState { it.import is ImportStep.ChooseEntry }.import as ImportStep.ChooseEntry

        rig.viewModel.onEntryChosen(step.options[1].id)

        rig.viewModel.uiState.awaitState { it.import == ImportStep.Done }
        assertEquals(expected[1].entryAlias, rig.vaultRig.dao.get()!!.entryAlias)
        assertEquals(expected[1].holderName, rig.viewModel.uiState.awaitState { it.overview != null }.overview!!.holderName)
    }

    // --- Protection and PIN on a phone without a lock screen ----------------------------------------

    private suspend fun CertificateRig.toProtectionStep() {
        toPasswordStep()
        viewModel.onPasswordSubmitted(password)
        viewModel.uiState.awaitState { it.import is ImportStep.ChooseProtection }
    }

    @Test
    fun aPhoneWithoutALockScreenOffersThePinAndTheAskEachTimeChoice() = runBlocking<Unit> {
        val rig = open(VaultFixtures.singleEntry().first, secure = false)

        rig.toProtectionStep()

        val step = rig.viewModel.uiState.value.import as ImportStep.ChooseProtection
        assertEquals(listOf(ProtectionMode.APP_PIN, ProtectionMode.ASK_EACH_TIME), step.modes)
        assertNull(rig.vaultRig.dao.get())
    }

    @Test
    fun choosingThePinAsksForItTwiceAndStoresItWhenTheyMatch() = runBlocking<Unit> {
        val rig = open(VaultFixtures.singleEntry().first, secure = false)
        rig.toProtectionStep()

        rig.viewModel.onProtectionChosen(ProtectionMode.APP_PIN)
        rig.viewModel.uiState.awaitState { it.import == ImportStep.SetPin }
        rig.viewModel.onPinSubmitted("246810".toCharArray(), "246810".toCharArray())

        rig.viewModel.uiState.awaitState { it.import == ImportStep.Done }
        assertEquals(ProtectionMode.APP_PIN.name, rig.vaultRig.dao.get()!!.protectionMode)
    }

    @Test
    fun pinsThatDifferStoreNothingAndSayWhy() = runBlocking<Unit> {
        val rig = open(VaultFixtures.singleEntry().first, secure = false)
        rig.toProtectionStep()
        rig.viewModel.onProtectionChosen(ProtectionMode.APP_PIN)
        rig.viewModel.uiState.awaitState { it.import == ImportStep.SetPin }
        val first = "246810".toCharArray()
        val second = "246811".toCharArray()

        rig.viewModel.onPinSubmitted(first, second)

        val state = rig.viewModel.uiState.awaitState { it.message != null }
        assertEquals(R.string.certificate_error_pin_mismatch, state.message)
        assertEquals(ImportStep.SetPin, state.import)
        assertNull(rig.vaultRig.dao.get())
        assertTrue("the typed PINs were not wiped", first.all { it == '\u0000' } && second.all { it == '\u0000' })
    }

    @Test
    fun aPinOfFiveDigitsIsTooShort() = runBlocking<Unit> {
        val rig = open(VaultFixtures.singleEntry().first, secure = false)
        rig.toProtectionStep()
        rig.viewModel.onProtectionChosen(ProtectionMode.APP_PIN)
        rig.viewModel.uiState.awaitState { it.import == ImportStep.SetPin }

        rig.viewModel.onPinSubmitted("24681".toCharArray(), "24681".toCharArray())

        val state = rig.viewModel.uiState.awaitState { it.message != null }
        assertEquals(R.string.certificate_error_pin_too_short, state.message)
        assertEquals(ImportStep.SetPin, state.import)
        assertNull(rig.vaultRig.dao.get())
    }

    @Test
    fun choosingToTypeThePasswordEveryTimeStoresThatMode() = runBlocking<Unit> {
        val rig = open(VaultFixtures.singleEntry().first, secure = false)
        rig.toProtectionStep()

        rig.viewModel.onProtectionChosen(ProtectionMode.ASK_EACH_TIME)

        rig.viewModel.uiState.awaitState { it.import == ImportStep.Done }
        assertEquals(ProtectionMode.ASK_EACH_TIME.name, rig.vaultRig.dao.get()!!.protectionMode)
    }

    // --- Failures and wiping ------------------------------------------------------------------------

    @Test
    fun aWrongPasswordIsWipedAndTheUserCanTypeItAgain() = runBlocking<Unit> {
        val rig = open(VaultFixtures.singleEntry().first)
        rig.toPasswordStep()
        val wrong = "not-the-password".toCharArray()

        rig.viewModel.onPasswordSubmitted(wrong)

        val state = rig.viewModel.uiState.awaitState { it.message != null }
        assertEquals(R.string.certificate_error_wrong_password, state.message)
        assertEquals(ImportStep.EnterPassword, state.import)
        assertTrue("the wrong password was not wiped", wrong.all { it == '\u0000' })

        rig.viewModel.onPasswordSubmitted(password)
        rig.viewModel.uiState.awaitState { it.import == ImportStep.Done }
        assertNotNull(rig.vaultRig.dao.get())
        assertNull(rig.viewModel.uiState.value.message)
    }

    @Test
    fun theTypedPasswordIsWipedOnceTheCertificateIsStored() = runBlocking<Unit> {
        val rig = open(VaultFixtures.singleEntry().first)
        rig.toPasswordStep()
        val typed = password

        rig.viewModel.onPasswordSubmitted(typed)

        rig.viewModel.uiState.awaitState { it.import == ImportStep.Done }
        assertTrue("the password was not wiped", typed.all { it == '\u0000' })
    }

    @Test
    fun anExpiredCertificateNamesItsDate() = runBlocking<Unit> {
        val expired = SyntheticCertificates.signingIdentity(
            "Expired Holder",
            VaultFixtures.issuerRuc,
            RucPlacement.SUBJECT_SERIAL_NUMBER,
            Instant.parse("2020-01-01T00:00:00Z"),
            Instant.parse("2021-01-01T00:00:00Z"),
        )
        val store = SyntheticCertificates.pkcs12(listOf(Pkcs12Entry.Key("old", expired)), password, Pkcs12Encoding.LEGACY_PBE)
        val rig = open(store)
        rig.toPasswordStep()

        rig.viewModel.onPasswordSubmitted(password)

        val state = rig.viewModel.uiState.awaitState { it.message != null }
        assertEquals(R.string.certificate_error_expired, state.message)
        assertEquals(Instant.parse("2021-01-01T00:00:00Z"), state.messageDate)
    }

    // --- Stepping back -------------------------------------------------------------------------------

    @Test
    fun backFromTheFileStepReturnsToTheOverview() = runBlocking<Unit> {
        val rig = open(VaultFixtures.singleEntry().first)
        rig.viewModel.startImport()
        rig.viewModel.uiState.awaitState { it.import == ImportStep.PickFile }

        rig.viewModel.stepBack()

        rig.viewModel.uiState.awaitState { it.import == ImportStep.Idle }
    }

    @Test
    fun backFromThePasswordStepReturnsToTheFileStep() = runBlocking<Unit> {
        val rig = open(VaultFixtures.singleEntry().first)
        rig.toPasswordStep()

        rig.viewModel.stepBack()

        rig.viewModel.uiState.awaitState { it.import == ImportStep.PickFile }
    }

    @Test
    fun backFromTheProtectionStepReturnsToThePasswordStepWithNothingStored() = runBlocking<Unit> {
        val rig = open(VaultFixtures.singleEntry().first, secure = false)
        rig.toProtectionStep()

        rig.viewModel.stepBack()

        rig.viewModel.uiState.awaitState { it.import == ImportStep.EnterPassword }
        assertNull(rig.vaultRig.dao.get())
    }
}
