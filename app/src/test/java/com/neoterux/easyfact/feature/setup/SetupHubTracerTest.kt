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

import androidx.lifecycle.viewModelScope
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.neoterux.easyfact.R
import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.data.repository.EnvironmentRepository
import com.neoterux.easyfact.data.repository.IssuerRepository
import com.neoterux.easyfact.feature.sequentials.domain.ActiveCounter
import com.neoterux.easyfact.feature.sequentials.domain.CounterConsistency
import com.neoterux.easyfact.feature.sequentials.domain.CounterSetup
import com.neoterux.easyfact.feature.setup.ui.SetupHubViewModel
import com.neoterux.easyfact.feature.setup.ui.SetupItem
import com.neoterux.easyfact.feature.vault.VaultRig
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.IssuerReadiness
import java.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Tracer: a real Room database (host JVM, bundled driver) behind a real [EnvironmentRepository] feeds a real
 * [SetupHubViewModel], and the hub state follows the flow it is given.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SetupHubTracerTest {

    private lateinit var database: AppDatabase
    private var viewModel: SetupHubViewModel? = null
    private var rig: VaultRig? = null

    @Before
    fun open() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        database = Room.inMemoryDatabaseBuilder<AppDatabase>()
            .setDriver(BundledSQLiteDriver())
            .build()
    }

    @After
    fun close() {
        // Stop the state holder's collection before the database it reads is closed.
        viewModel?.viewModelScope?.cancel()
        rig?.close()
        database.close()
        Dispatchers.resetMain()
    }

    @Test
    fun aFreshInstallShowsTheTestEnvironmentRowReadFromRoom() = runTest {
        val issuers = IssuerRepository(database.issuerProfileDao(), Clock.systemUTC())
        val vault = VaultRig().also { rig = it }.vault
        val counters = CounterSetup(database, Clock.systemUTC())
        val active = ActiveCounter(EnvironmentRepository(database.appSettingsDao()), issuers)
        val vm = SetupHubViewModel(EnvironmentRepository(database.appSettingsDao()), issuers, vault, Clock.systemUTC(), active, counters, CounterConsistency(database))
            .also { viewModel = it }

        val state = vm.uiState.first { it.environment != null }

        assertEquals(Environment.TEST, state.environment)
        assertEquals(listOf(SetupItem.ISSUER, SetupItem.CERTIFICATE, SetupItem.SEQUENTIALS, SetupItem.ENVIRONMENT), state.rows.map { it.item })
        val row = state.rows.last()
        assertEquals(SetupItem.ENVIRONMENT, row.item)
        assertEquals(R.string.setup_row_environment, row.title)
        assertEquals(R.string.environment_test, row.status)
        assertEquals(true, row.passed)
    }

    @Test
    fun theStateBeforeTheRepositoryAnswersHasNoEnvironment() {
        val vm = SetupHubViewModel(MutableStateFlow(Environment.TEST), flowOf(IssuerReadiness.NotConfigured)).also { viewModel = it }

        assertNull(vm.uiState.value.environment)
        assertTrue(vm.uiState.value.rows.isEmpty())
    }

    @Test
    fun theStateFollowsTheFlowFromTestToProduction() = runTest {
        val source = MutableStateFlow(Environment.TEST)
        val vm = SetupHubViewModel(source, flowOf(IssuerReadiness.NotConfigured)).also { viewModel = it }

        val first = vm.uiState.first { it.environment != null }
        assertEquals(Environment.TEST, first.environment)
        assertEquals(R.string.environment_test, first.rows.last().status)

        source.value = Environment.PRODUCTION

        val second = vm.uiState.first { it.environment == Environment.PRODUCTION }
        assertEquals(R.string.environment_production, second.rows.last().status)
    }
}
