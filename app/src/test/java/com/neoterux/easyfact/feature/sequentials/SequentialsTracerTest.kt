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

package com.neoterux.easyfact.feature.sequentials

import androidx.lifecycle.viewModelScope
import com.neoterux.easyfact.R
import com.neoterux.easyfact.feature.setup.hubViewModelOver
import com.neoterux.easyfact.feature.setup.readinessOver
import com.neoterux.easyfact.feature.setup.ui.RowDetail
import com.neoterux.easyfact.feature.setup.ui.SetupHubViewModel
import com.neoterux.easyfact.feature.setup.ui.SetupItem
import com.neoterux.easyfact.invoicing.setup.ItemState
import com.neoterux.easyfact.feature.vault.VaultRig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/**
 * Tracer: the real repositories, [com.neoterux.easyfact.feature.sequentials.domain.CounterSetup] and a real in-memory
 * Room database carry a typed starting sequential from the screen's state holder to the hub row that shows the
 * next number (SETUP-13, D-20, D-21).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SequentialsTracerTest {

    private lateinit var rig: SequentialsRig
    private var vaultRig: VaultRig? = null
    private var hub: SetupHubViewModel? = null

    @Before
    fun open() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        rig = SequentialsRig()
    }

    @After
    fun close() {
        hub?.viewModelScope?.cancel()
        rig.close()
        vaultRig?.close()
        Dispatchers.resetMain()
    }

    @Test
    fun withNoIssuerSavedThereIsNoActiveCounter() = runTest {
        assertNull(rig.activeCounter.key.settleOrNull { true })
    }

    @Test
    fun theActiveCounterIsTheTestEnvironmentFacturaCounterOfTheSavedIssuer() = runTest {
        rig.saveIssuer(establishment = "001", emissionPoint = "001")

        assertEquals(rig.keyOf("001", "001"), rig.activeCounter.key.settleOrNull { it != null })
    }

    @Test
    fun typingTheLastUsedNumberShowsThePreviewAndSavingStoresItWithAnInitialAdjustment() = runTest {
        rig.saveIssuer()
        val vm = rig.viewModel()
        vm.uiState.settle { it.loaded && it.key != null }

        vm.onInput("123")

        assertEquals("001-001-000000124", vm.uiState.value.preview)
        assertNull(vm.uiState.value.message)

        vm.save()
        vm.uiState.settle { it.saved && it.snapshot?.lastUsed == 123L }

        val key = rig.keyOf()
        assertEquals(123L, rig.database.lastUsed(key))
        assertEquals("INITIAL", required(rig.database.latestAdjustment(key)).kind)
        assertEquals(123L, vm.uiState.value.snapshot?.lastUsed)
    }

    @Test
    fun theHubSequentialsRowShowsTheNextNumberAndPassesOnceTheCounterIsSaved() = runTest {
        rig.saveIssuer()
        val vault = VaultRig().also { vaultRig = it }.vault
        val hubViewModel = hubViewModelOver(
            readinessOver(
                issuerReadiness = rig.issuers.observeReadiness(),
                issuerRuc = rig.issuers.observeProfile().map { it?.ruc },
                vaultState = vault.state,
                counter = rig.activeCounter.observe(rig.setup),
                consistency = rig.consistency.report,
                environment = rig.environments.activeEnvironment,
            ).snapshot,
        ).also { hub = it }

        val before = hubViewModel.uiState.settle { state -> state.rows.any { it.item == SetupItem.SEQUENTIALS } }
            .rows.singleOrNull { it.item == SetupItem.SEQUENTIALS }
        assertNotNull("the hub has no sequentials row", before)
        assertEquals(R.string.setup_row_sequentials, before?.title)
        assertEquals(ItemState.FAIL, before?.state)

        val vm = rig.viewModel()
        vm.uiState.settle { it.loaded && it.key != null }
        vm.onInput("123")
        vm.save()
        vm.uiState.settle { it.saved }

        val after = hubViewModel.uiState
            .settle { state -> state.rows.any { it.item == SetupItem.SEQUENTIALS && it.state == ItemState.PASS } }
            .rows.singleOrNull { it.item == SetupItem.SEQUENTIALS && it.state == ItemState.PASS }
        assertNotNull("the sequentials row never passed", after)
        assertEquals(R.string.readiness_word_ready, after?.status)
        assertEquals(RowDetail.Text(R.string.sequentials_status_next, listOf("001-001-000000124")), after?.detail)
    }

    @Test
    fun textThatIsNotDigitsShowsNoPreviewAnInputMessageAndStoresNothing() = runTest {
        rig.saveIssuer()
        val vm = rig.viewModel()
        vm.uiState.settle { it.loaded && it.key != null }

        vm.onInput("12a")

        assertNull(vm.uiState.value.preview)
        assertEquals(R.string.sequentials_error_not_digits, vm.uiState.value.message)

        vm.save()
        vm.uiState.settle { !it.saving }

        assertNull(rig.database.lastUsed(rig.keyOf()))
        assertNull(rig.setup.snapshot(rig.keyOf()))
    }

    @Test
    fun tenDigitsShowTheTooManyDigitsMessageAndStoreNothing() = runTest {
        rig.saveIssuer()
        val vm = rig.viewModel()
        vm.uiState.settle { it.loaded && it.key != null }

        // Ten digits, built at run time so no ten-digit run sits in a tracked file.
        vm.onInput("7".repeat(10))

        assertNull(vm.uiState.value.preview)
        assertEquals(R.string.sequentials_error_too_many_digits, vm.uiState.value.message)

        vm.save()
        vm.uiState.settle { !it.saving }

        assertNull(rig.database.lastUsed(rig.keyOf()))
    }
}
