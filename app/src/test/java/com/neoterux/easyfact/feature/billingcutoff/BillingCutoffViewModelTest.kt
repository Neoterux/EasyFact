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

package com.neoterux.easyfact.feature.billingcutoff

import androidx.lifecycle.viewModelScope
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.neoterux.easyfact.core.log.LogSink
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.data.repository.BillingCutoffRepository
import com.neoterux.easyfact.data.repository.CutoffError
import com.neoterux.easyfact.feature.billingcutoff.ui.BillingCutoffUiState
import com.neoterux.easyfact.feature.billingcutoff.ui.BillingCutoffViewModel
import com.neoterux.easyfact.feature.issuer.awaitState
import com.neoterux.easyfact.feature.issuer.awaitValue
import com.neoterux.easyfact.invoicing.result.Outcome
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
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
 * The cutoff screen's state holder (D-02, T-05-56) over a real in-memory Room database and the real
 * [BillingCutoffRepository]: it opens with the stored day, shows the month the worklist would open on for the typed
 * day, refuses a day outside 1..28 without writing, and stores a valid one. The clock is fixed at 5 November 2026.
 * A storage failure is driven through the model's function seam, because Room does not fail on demand.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BillingCutoffViewModelTest {

    private val clock: Clock = Clock.fixed(Instant.parse("2026-11-05T15:00:00Z"), ZoneOffset.UTC)
    private val logged = CopyOnWriteArrayList<String>()
    private val logger = Logger(LogSink { _, _, message -> logged += message })
    private val created = mutableListOf<BillingCutoffViewModel>()

    private lateinit var db: AppDatabase
    private lateinit var repository: BillingCutoffRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        db = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
        repository = BillingCutoffRepository(db, clock)
    }

    @After
    fun tearDown() {
        // Cancel and wait for every scope: a Room write started by a model must not outlive the database.
        runBlocking { created.forEach { it.viewModelScope.coroutineContext[Job]?.cancelAndJoin() } }
        db.close()
        Dispatchers.resetMain()
    }

    private fun viewModel(): BillingCutoffViewModel =
        BillingCutoffViewModel(repository, clock, logger).also { created += it }

    private suspend fun BillingCutoffViewModel.opened(): BillingCutoffUiState = uiState.awaitState { it.loaded }

    @Test
    fun opensWithTheDefaultTenAndShowsOctoberOnFifthNovember() = runTest {
        val state = viewModel().opened()

        assertEquals("10", state.dayText)
        assertEquals(10, state.savedDay)
        assertEquals(LocalDate.of(2026, 11, 5), state.today)
        assertEquals(YearMonth.of(2026, 10), state.exampleMonth)
        assertFalse(state.error)
        assertFalse(state.saving)
        assertFalse(state.saveFailed)
    }

    @Test
    fun opensWithTheStoredDay() = runTest {
        repository.setCutoffDay(4)

        val state = viewModel().opened()

        assertEquals("4", state.dayText)
        assertEquals(YearMonth.of(2026, 11), state.exampleMonth)
    }

    @Test
    fun aTypedDayMovesTheExampleMonthWithoutSavingIt() = runTest {
        val vm = viewModel()
        vm.opened()

        vm.onDayChange("4")

        val state = vm.uiState.value
        assertEquals(YearMonth.of(2026, 11), state.exampleMonth)
        assertEquals(4, state.typedDay)
        assertEquals(10, state.savedDay)
        assertEquals(10, repository.observeCutoffDay().first())
    }

    @Test
    fun theExampleDisappearsWhileTheTypedTextIsNotAValidDay() = runTest {
        val vm = viewModel()
        vm.opened()

        for (text in listOf("", "0", "29", "x")) {
            vm.onDayChange(text)
            assertNull("example for '$text'", vm.uiState.value.exampleMonth)
        }
    }

    @Test
    fun onlyDigitsAreKeptAndAtMostTwoOfThem() = runTest {
        val vm = viewModel()
        vm.opened()

        vm.onDayChange("1a5")
        assertEquals("15", vm.uiState.value.dayText)

        vm.onDayChange("123")
        assertEquals("12", vm.uiState.value.dayText)
    }

    @Test
    fun aDayOutsideOneToTwentyEightIsRefusedAndNothingIsSaved() = runTest {
        val vm = viewModel()
        vm.opened()

        for (text in listOf("29", "0", "")) {
            vm.onDayChange(text)
            vm.save()

            val state = vm.uiState.value
            assertTrue("error for '$text'", state.error)
            assertFalse("saving for '$text'", state.saving)
            assertEquals(text, state.dayText)
            assertEquals("stored day after '$text'", 10, repository.observeCutoffDay().first())
        }
    }

    @Test
    fun typingAgainClearsTheRefusal() = runTest {
        val vm = viewModel()
        vm.opened()
        vm.onDayChange("29")
        vm.save()
        assertTrue(vm.uiState.value.error)

        vm.onDayChange("2")

        assertFalse(vm.uiState.value.error)
    }

    @Test
    fun aValidDayIsStoredAndASavedEventIsEmitted() = runTest {
        val vm = viewModel()
        vm.opened()
        vm.onDayChange("15")

        vm.save()

        vm.saved.awaitValue { true }
        val state = vm.uiState.awaitState { !it.saving && it.savedDay == 15 }
        assertEquals(15, repository.observeCutoffDay().first())
        assertFalse(state.error)
        assertFalse(state.saveFailed)
        assertEquals("15", state.dayText)
    }

    @Test
    fun theSavedDayIsWhatTheWorklistDefaultFollows() = runTest {
        val vm = viewModel()
        vm.opened()
        vm.onDayChange("4")

        vm.save()
        vm.saved.awaitValue { true }

        assertEquals(YearMonth.of(2026, 11), repository.defaultPeriodNow())
    }

    @Test
    fun aStorageFailureKeepsTheTypedValueAndRaisesTheFailureFlag() = runTest {
        val vm = BillingCutoffViewModel(
            observeCutoffDay = { flowOf(10) },
            setCutoffDay = { error("storage unavailable") },
            clock = clock,
            logger = logger,
        ).also { created += it }
        vm.opened()
        vm.onDayChange("15")

        vm.save()

        val state = vm.uiState.awaitState { !it.saving && it.saveFailed }
        assertEquals("15", state.dayText)
        assertFalse(state.error)
        assertEquals(10, state.savedDay)
        assertTrue(logged.any { it.startsWith("cutoff day was not stored") })
    }

    @Test
    fun aRefusalFromTheRepositoryShowsTheRangeError() = runTest {
        val vm = BillingCutoffViewModel(
            observeCutoffDay = { flowOf(10) },
            setCutoffDay = { Outcome.Err(CutoffError.OutOfRange) },
            clock = clock,
            logger = logger,
        ).also { created += it }
        vm.opened()
        vm.onDayChange("15")

        vm.save()

        val state = vm.uiState.awaitState { !it.saving && it.error }
        assertEquals("15", state.dayText)
        assertFalse(state.saveFailed)
    }
}
