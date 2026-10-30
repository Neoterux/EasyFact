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

import com.neoterux.easyfact.R
import com.neoterux.easyfact.feature.sequentials.domain.CounterSaveError
import com.neoterux.easyfact.feature.sequentials.ui.SequentialsViewModel
import com.neoterux.easyfact.feature.sequentials.ui.sequentialErrorText
import com.neoterux.easyfact.invoicing.setup.CounterEditError
import com.neoterux.easyfact.invoicing.setup.SequentialInputError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
 * The counter rules a user meets on the sequentials screen (D-20, D-21, owner decision Q3): lowering before anything
 * is issued, the refusals after it, the gap confirmation, and the counter a change of issuer codes selects. A real
 * in-memory Room database sits behind the real [com.neoterux.easyfact.feature.sequentials.domain.CounterSetup]; the
 * rules themselves are proven in the core and in `CounterSetupTest`, so these tests pin what the state holder does
 * with each verdict.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SequentialsViewModelTest {

    private lateinit var rig: SequentialsRig

    @Before
    fun open() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        rig = SequentialsRig()
    }

    @After
    fun close() {
        rig.close()
        Dispatchers.resetMain()
    }

    /** A state holder for the saved issuer, waited until it knows its counter and, when set, the counter's value. */
    private suspend fun loaded(expectedLastUsed: Long? = null): SequentialsViewModel {
        rig.saveIssuer()
        val vm = rig.viewModel()
        vm.uiState.settle { it.loaded && it.key != null && (expectedLastUsed == null || it.snapshot?.lastUsed == expectedLastUsed) }
        return vm
    }

    private suspend fun SequentialsViewModel.typeAndSave(text: String) {
        onInput(text)
        save()
    }

    @Test
    fun withNothingIssuedAnyValueIsAcceptedUpAndDown() = runTest {
        val vm = loaded()

        vm.typeAndSave("123")
        vm.uiState.settle { it.saved && it.snapshot?.lastUsed == 123L }
        assertEquals(123L, rig.database.lastUsed(rig.keyOf()))

        vm.typeAndSave("50")
        val state = vm.uiState.settle { it.saved && it.snapshot?.lastUsed == 50L }

        assertEquals(50L, rig.database.lastUsed(rig.keyOf()))
        assertNull(state.gapConfirmation)
        assertNull(state.message)
        assertEquals("LOWERED", required(rig.database.latestAdjustment(rig.keyOf())).kind)
    }

    @Test
    fun aNumberBelowTheHighestIssuedIsRefusedWithThatNumberAndStoresNothing() = runTest {
        rig.database.configure(rig.keyOf(), lastUsed = 10)
        rig.database.issueUpTo(rig.keyOf(), upTo = 10)
        val vm = loaded(expectedLastUsed = 10)

        vm.typeAndSave("9")
        val state = vm.uiState.settle { !it.saving && it.message != null }

        assertEquals(R.string.sequentials_error_below_issued, state.message)
        assertEquals(10L, state.messageArg)
        assertFalse(state.saved)
        assertNull(state.gapConfirmation)
        assertEquals(10L, rig.database.lastUsed(rig.keyOf()))
    }

    @Test
    fun aNumberBelowTheCurrentOneIsRefusedOnceDocumentsWereIssued() = runTest {
        rig.database.configure(rig.keyOf(), lastUsed = 15)
        rig.database.issueUpTo(rig.keyOf(), upTo = 10)
        rig.database.adjust(rig.keyOf(), kind = "RAISED_WITH_GAP", before = 10, after = 15)
        val vm = loaded(expectedLastUsed = 15)

        vm.typeAndSave("12")
        val state = vm.uiState.settle { !it.saving && it.message != null }

        assertEquals(R.string.sequentials_error_lower_after_issue, state.message)
        assertEquals(15L, state.messageArg)
        assertEquals(15L, rig.database.lastUsed(rig.keyOf()))
    }

    @Test
    fun aRaiseThatLeavesAGapAsksFirstAndWritesNothingUntilConfirmed() = runTest {
        rig.database.configure(rig.keyOf(), lastUsed = 10)
        rig.database.issueUpTo(rig.keyOf(), upTo = 10)
        val vm = loaded(expectedLastUsed = 10)

        vm.typeAndSave("15")
        val asked = vm.uiState.settle { it.gapConfirmation != null }

        assertEquals(5L, asked.gapConfirmation)
        assertEquals(10L, rig.database.lastUsed(rig.keyOf()))
        assertNull(rig.database.latestAdjustment(rig.keyOf()))

        vm.cancelGap()

        assertNull(vm.uiState.value.gapConfirmation)
        assertEquals(10L, rig.database.lastUsed(rig.keyOf()))
        assertNull(rig.database.latestAdjustment(rig.keyOf()))

        vm.save()
        vm.uiState.settle { it.gapConfirmation != null }
        vm.confirmGap()
        val done = vm.uiState.settle { it.saved && it.snapshot?.lastUsed == 15L }

        assertTrue(done.saved)
        assertNull(done.gapConfirmation)
        assertEquals(15L, rig.database.lastUsed(rig.keyOf()))
        assertEquals("RAISED_WITH_GAP", required(rig.database.latestAdjustment(rig.keyOf())).kind)
    }

    @Test
    fun confirmingWithNoQuestionOpenWritesNothing() = runTest {
        rig.database.configure(rig.keyOf(), lastUsed = 10)
        rig.database.issueUpTo(rig.keyOf(), upTo = 10)
        val vm = loaded(expectedLastUsed = 10)
        vm.onInput("15")

        vm.confirmGap()

        assertEquals(10L, rig.database.lastUsed(rig.keyOf()))
        assertFalse(vm.uiState.value.saving)
    }

    @Test
    fun savingTheCurrentValueAgainIsAHarmlessNoOpWithoutANewAuditRow() = runTest {
        rig.database.configure(rig.keyOf(), lastUsed = 10)
        rig.database.issueUpTo(rig.keyOf(), upTo = 10)
        val vm = loaded(expectedLastUsed = 10)

        vm.typeAndSave("10")
        val state = vm.uiState.settle { it.saved }

        assertTrue(state.saved)
        assertNull(state.message)
        assertEquals(10L, rig.database.lastUsed(rig.keyOf()))
        assertNull(rig.database.latestAdjustment(rig.keyOf()))
    }

    @Test
    fun savingWithNothingTypedAsksForTheNumberAndStoresNothing() = runTest {
        val vm = loaded()

        vm.save()
        val state = vm.uiState.settle { it.message != null }

        assertEquals(R.string.sequentials_error_empty, state.message)
        assertNull(rig.database.lastUsed(rig.keyOf()))
        assertFalse(state.saving)
    }

    @Test
    fun changingTheIssuerCodesSelectsAnotherCounterAndKeepsTheOldOne() = runTest {
        rig.database.configure(rig.keyOf("001", "001"), lastUsed = 10)
        val vm = loaded(expectedLastUsed = 10)
        vm.onInput("11")
        assertEquals(rig.keyOf("001", "001"), vm.uiState.value.key)

        rig.saveIssuer(establishment = "002", emissionPoint = "001")
        val switched = vm.uiState.settle { it.key == rig.keyOf("002", "001") }

        assertEquals(rig.keyOf("002", "001"), switched.key)
        assertNull(switched.snapshot)
        assertEquals("", switched.input)
        assertNull(switched.preview)

        vm.typeAndSave("5")
        vm.uiState.settle { it.saved && it.snapshot?.lastUsed == 5L }

        assertEquals(5L, rig.database.lastUsed(rig.keyOf("002", "001")))
        assertEquals(10L, rig.database.lastUsed(rig.keyOf("001", "001")))
    }

    @Test
    fun everyFailureHasATextOfItsOwn() {
        val inputs = listOf(
            SequentialInputError.Empty,
            SequentialInputError.NotDigits,
            SequentialInputError.TooManyDigits,
            SequentialInputError.Exhausted,
        ).map(::sequentialErrorText)
        val edits = listOf(
            CounterEditError.OutOfRange,
            CounterEditError.BelowHighestIssued,
            CounterEditError.LowerAfterIssue,
        ).map(::sequentialErrorText)
        val saves = listOf(
            CounterSaveError.GapNeedsConfirmation(gapSize = 5),
            CounterSaveError.Conflict,
            CounterSaveError.RolledBack,
        ).map(::sequentialErrorText)

        val all = inputs + edits + saves
        assertEquals("two failures share a text: $all", all.size, all.toSet().size)
        assertEquals(edits[1], sequentialErrorText(CounterSaveError.Rule(CounterEditError.BelowHighestIssued)))
        assertEquals(R.string.sequentials_error_conflict, sequentialErrorText(CounterSaveError.Conflict))
        assertEquals(R.string.sequentials_error_rolled_back, sequentialErrorText(CounterSaveError.RolledBack))
    }
}
