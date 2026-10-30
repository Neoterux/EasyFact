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

import androidx.lifecycle.viewModelScope
import com.neoterux.easyfact.R
import com.neoterux.easyfact.feature.certificate.domain.ImportReadError
import com.neoterux.easyfact.feature.certificate.ui.ImportStep
import com.neoterux.easyfact.feature.issuer.awaitState
import com.neoterux.easyfact.feature.setup.hubViewModelOver
import com.neoterux.easyfact.feature.setup.readinessOver
import com.neoterux.easyfact.feature.setup.ui.SetupItem
import com.neoterux.easyfact.invoicing.setup.ItemState
import com.neoterux.easyfact.feature.vault.VaultFixtures
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import com.neoterux.easyfact.invoicing.certificate.CertificateInspector
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.IssuerReadiness
import java.time.Instant
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tracer for SETUP-05: from the hub's Certificate row to a stored certificate shown at a glance. The file picker
 * is replaced by a fake [com.neoterux.easyfact.feature.certificate.domain.ImportSource]; the vault, its database
 * and its Keystore, prompt and file ports are the plan 04-09 fakes, so the whole path runs on the JVM.
 */
class CertificateImportTracerTest {

    private var rig: CertificateRig? = null
    private val password get() = VaultFixtures.PASSWORD.toCharArray()

    @After
    fun close() {
        rig?.close()
    }

    private fun open(source: FakeImportSource): CertificateRig {
        val opened = CertificateRig(source).also { rig = it }
        runBlocking { opened.vaultRig.db.issuerProfileDao().upsert(VaultFixtures.issuerRow()) }
        return opened
    }

    @Test
    fun pickTypeThePasswordAndTheCertificateIsStoredAndShownAtAGlance() = runBlocking {
        val (store, _) = VaultFixtures.singleEntry()
        val source = FakeImportSource(store)
        val rig = open(source)
        val vm = rig.viewModel

        vm.startImport()
        vm.uiState.awaitState { it.import == ImportStep.PickFile }
        vm.onFilePicked(FAKE_URI)
        vm.uiState.awaitState { it.import == ImportStep.EnterPassword }
        assertEquals(listOf(FAKE_URI), source.asked)

        vm.onPasswordSubmitted(password)
        val done = vm.uiState.awaitState { it.import == ImportStep.Done && it.overview != null }

        val row = rig.vaultRig.dao.get()
        assertNotNull("the vault row was not written", row)
        assertEquals(ProtectionMode.DEVICE_CREDENTIAL.name, row!!.protectionMode)
        val overview = done.overview!!
        assertEquals(VaultFixtures.HOLDER, overview.holderName)
        assertEquals(Instant.parse("2030-01-01T00:00:00Z"), overview.notAfter)
        assertEquals(ProtectionMode.DEVICE_CREDENTIAL, overview.mode)
        assertNotNull(overview.daysLeft)
        assertFalse(overview.expired)
        assertFalse(overview.needsReentry)
        assertNull(done.message)
    }

    @Test
    fun theHubCertificateRowFollowsTheVault() = runBlocking {
        val (store, _) = VaultFixtures.singleEntry()
        val rig = open(FakeImportSource(store))
        val hub = hubViewModelOver(
            readinessOver(
                issuerReadiness = flowOf(IssuerReadiness.Valid),
                vaultState = rig.vaultRig.vault.state,
                clock = rig.vaultRig.clock,
            ).snapshot,
        )
        try {
            val before = hub.uiState.awaitState { it.rows.any { row -> row.item == SetupItem.CERTIFICATE } }
                .rows.first { it.item == SetupItem.CERTIFICATE }
            assertEquals(ItemState.FAIL, before.state)
            assertEquals(R.string.certificate_status_none, before.status)

            rig.viewModel.startImport()
            rig.viewModel.onFilePicked(FAKE_URI)
            rig.viewModel.onPasswordSubmitted(password)

            val after = hub.uiState.awaitState { state ->
                state.rows.any { it.item == SetupItem.CERTIFICATE && it.state == ItemState.PASS }
            }.rows.first { it.item == SetupItem.CERTIFICATE }
            assertEquals(R.string.certificate_status_ready, after.status)
            assertEquals(R.string.setup_row_certificate, after.title)
        } finally {
            hub.viewModelScope.cancel()
        }
    }

    @Test
    fun aFileOverTheCapIsRefusedAndNothingIsStored() = runBlocking {
        val rig = open(FakeImportSource(ByteArray(CertificateInspector.MAX_STORE_BYTES + 1)))
        val vm = rig.viewModel

        vm.startImport()
        vm.onFilePicked(FAKE_URI)

        val state = vm.uiState.awaitState { it.message != null }
        assertEquals(R.string.certificate_error_too_large, state.message)
        assertEquals(ImportStep.PickFile, state.import)
        assertNull(rig.vaultRig.dao.get())
    }

    @Test
    fun aSourceThatReportsTooLargeIsRefusedTheSameWay() = runBlocking {
        val rig = open(FakeImportSource(Outcome.Err(ImportReadError.TOO_LARGE)))

        rig.viewModel.startImport()
        rig.viewModel.onFilePicked(FAKE_URI)

        val state = rig.viewModel.uiState.awaitState { it.message != null }
        assertEquals(R.string.certificate_error_too_large, state.message)
        assertEquals(ImportStep.PickFile, state.import)
    }

    @Test
    fun anUnreadableFileSaysSoAndStaysOnTheFileStep() = runBlocking {
        val rig = open(FakeImportSource(Outcome.Err(ImportReadError.UNREADABLE)))

        rig.viewModel.startImport()
        rig.viewModel.onFilePicked(FAKE_URI)

        val state = rig.viewModel.uiState.awaitState { it.message != null }
        assertEquals(R.string.certificate_error_unreadable, state.message)
        assertTrue(state.import == ImportStep.PickFile)
    }
}
