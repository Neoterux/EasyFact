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

package com.neoterux.easyfact.feature.setup

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.log.LogSink
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.core.ui.CertificateKey
import com.neoterux.easyfact.core.ui.EnvironmentKey
import com.neoterux.easyfact.core.ui.IssuerFormKey
import com.neoterux.easyfact.core.ui.SequentialsKey
import com.neoterux.easyfact.core.ui.hubDestination
import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.data.repository.EnvironmentRepository
import com.neoterux.easyfact.feature.issuer.awaitState
import com.neoterux.easyfact.feature.joinViewModelScopes
import com.neoterux.easyfact.feature.setup.ui.EnvironmentOption
import com.neoterux.easyfact.feature.setup.ui.EnvironmentViewModel
import com.neoterux.easyfact.feature.setup.ui.SetupItem
import com.neoterux.easyfact.invoicing.mapping.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The environment screen's state holder over the real [EnvironmentRepository] on an in-memory database (D-25,
 * D-27, SETUP-11): the options are test then production, production is visible but cannot be chosen and choosing
 * it stores nothing, and the legal note comes from the one source of environment labels.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EnvironmentSettingsTest {

    private lateinit var database: AppDatabase
    private lateinit var repository: EnvironmentRepository
    private var viewModel: EnvironmentViewModel? = null

    @Before
    fun open() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        database = Room.inMemoryDatabaseBuilder<AppDatabase>()
            .setDriver(BundledSQLiteDriver())
            .build()
        repository = EnvironmentRepository(database.appSettingsDao())
    }

    @After
    fun close() {
        // Cancel AND join the state holder's scope before the database closes and Main is reset: a Room query that finishes
        // after resetMain resumes onto a missing Main on a worker thread, which the next runTest reports as
        // UncaughtExceptionsBeforeTest.
        joinViewModelScopes(listOf(viewModel))
        database.close()
        Dispatchers.resetMain()
    }

    private fun holder(): EnvironmentViewModel =
        EnvironmentViewModel(repository, Logger(LogSink { _, _, _ -> })).also { viewModel = it }

    private suspend fun storedCode(): String? = database.appSettingsDao().observeEnvironmentCode().first()

    private suspend fun EnvironmentViewModel.loaded() = uiState.awaitState { it.options.isNotEmpty() }

    @Test
    fun theOptionsAreTestFirstAndProductionSecondWithProductionDisabledAndNoted() = runTest {
        val state = holder().loaded()

        assertEquals(
            listOf(
                EnvironmentOption(Environment.TEST, R.string.environment_test, selected = true, enabled = true, note = null),
                EnvironmentOption(
                    Environment.PRODUCTION,
                    R.string.environment_production,
                    selected = false,
                    enabled = false,
                    note = R.string.environment_production_unavailable,
                ),
            ),
            state.options,
        )
    }

    @Test
    fun choosingProductionStoresNothingAndTestStaysSelected() = runTest {
        val vm = holder()
        vm.loaded()

        vm.select(Environment.PRODUCTION).join()

        assertNull("production must not be written", storedCode())
        val state = vm.loaded()
        assertEquals(listOf(Environment.TEST), state.options.filter { it.selected }.map { it.environment })
        assertFalse(state.options.single { it.environment == Environment.PRODUCTION }.selected)
    }

    @Test
    fun choosingProductionAfterTestLeavesTheStoredCodeAsItWas() = runTest {
        val vm = holder()
        vm.loaded()
        vm.select(Environment.TEST).join()
        assertEquals("1", storedCode())

        vm.select(Environment.PRODUCTION).join()

        assertEquals("1", storedCode())
        assertTrue(vm.loaded().options.single { it.environment == Environment.TEST }.selected)
    }

    @Test
    fun theLegalNoteComesFromTheEnvironmentLabels() = runTest {
        val state = holder().loaded()

        assertEquals(R.string.environment_test_legal_note, state.legalNote)
    }

    // --- The hub row that opens the screen -----------------------------------------------------------------------

    @Test
    fun theHubEnvironmentRowOpensTheEnvironmentScreen() {
        assertEquals(EnvironmentKey, hubDestination(SetupItem.ENVIRONMENT))
    }

    @Test
    fun theOtherHubRowsStillOpenTheirOwnScreensAndTheClockOpensNothing() {
        assertEquals(IssuerFormKey, hubDestination(SetupItem.ISSUER))
        assertEquals(CertificateKey, hubDestination(SetupItem.CERTIFICATE))
        assertEquals(SequentialsKey, hubDestination(SetupItem.SEQUENTIALS))
        assertNull(hubDestination(SetupItem.CLOCK))
    }
}
