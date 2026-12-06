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
import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.data.repository.EnvironmentRepository
import com.neoterux.easyfact.feature.joinViewModelScopes
import com.neoterux.easyfact.feature.setup.ui.SetupHubViewModel
import com.neoterux.easyfact.feature.setup.ui.SetupItem
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.ItemState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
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
 * Tracer: a real Room database (host JVM, bundled driver) behind a real [EnvironmentRepository] feeds the readiness
 * use case and a real [SetupHubViewModel], and the hub state follows the flow it is given.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SetupHubTracerTest {

    private lateinit var database: AppDatabase
    private var viewModel: SetupHubViewModel? = null

    @Before
    fun open() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        database = Room.inMemoryDatabaseBuilder<AppDatabase>()
            .setDriver(BundledSQLiteDriver())
            .build()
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

    @Test
    fun aFreshInstallShowsTheTestEnvironmentRowReadFromRoom() = runTest {
        val environments = EnvironmentRepository(database.appSettingsDao())
        val vm = hubViewModelOver(readinessOver(environment = environments.activeEnvironment).snapshot).also { viewModel = it }

        val state = vm.uiState.first { it.environment != null }

        assertEquals(Environment.TEST, state.environment)
        assertEquals(
            listOf(SetupItem.ISSUER, SetupItem.CERTIFICATE, SetupItem.SEQUENTIALS, SetupItem.ENVIRONMENT, SetupItem.CLOCK),
            state.rows.map { it.item },
        )
        val row = state.rows.single { it.item == SetupItem.ENVIRONMENT }
        assertEquals(R.string.setup_row_environment, row.title)
        assertEquals(R.string.environment_test, row.status)
        assertEquals(ItemState.PASS, row.state)
    }

    @Test
    fun theStateBeforeTheRepositoryAnswersHasNoEnvironment() {
        val vm = hubViewModelOver(readinessOver(environment = emptyFlow()).snapshot).also { viewModel = it }

        assertNull(vm.uiState.value.environment)
        assertTrue(vm.uiState.value.rows.isEmpty())
    }

    @Test
    fun theStateFollowsTheFlowFromTestToProduction() = runTest {
        val source = MutableStateFlow(Environment.TEST)
        val vm = hubViewModelOver(readinessOver(environment = source).snapshot).also { viewModel = it }

        val first = vm.uiState.first { it.environment != null }
        assertEquals(Environment.TEST, first.environment)
        assertEquals(R.string.environment_test, first.rows.single { it.item == SetupItem.ENVIRONMENT }.status)

        source.value = Environment.PRODUCTION

        val second = vm.uiState.first { it.environment == Environment.PRODUCTION }
        assertEquals(R.string.environment_production, second.rows.single { it.item == SetupItem.ENVIRONMENT }.status)
    }
}
