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
import com.neoterux.easyfact.core.log.LogSink
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.core.ui.CounterConfirmationKey
import com.neoterux.easyfact.feature.sequentials.domain.CorrectionMode
import com.neoterux.easyfact.feature.sequentials.domain.CounterCorrectionUseCase
import com.neoterux.easyfact.feature.sequentials.ui.CounterConfirmationUiState
import com.neoterux.easyfact.feature.sequentials.ui.CounterConfirmationViewModel
import com.neoterux.easyfact.feature.sequentials.ui.counterConfirmationExplanation
import com.neoterux.easyfact.feature.sequentials.ui.counterConfirmationTitle
import com.neoterux.easyfact.feature.sequentials.ui.sequentialErrorText
import com.neoterux.easyfact.feature.setup.domain.CounterReview
import com.neoterux.easyfact.feature.setup.ui.RowDetail
import com.neoterux.easyfact.feature.setup.ui.SetupItem
import com.neoterux.easyfact.feature.setup.ui.SetupRowUi
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.CorrectionError
import com.neoterux.easyfact.invoicing.setup.CounterKey
import com.neoterux.easyfact.invoicing.setup.ItemState
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The counter confirmation (SETUP-14, D-22, D-23, 04-UI-SPEC S7): a counter in discrepancy is reviewed from the hub and
 * changes only when the user taps Confirmar on a number they typed. The screen's number field starts empty: the
 * highest known number is shown for information and is never a default. A real in-memory Room database sits behind
 * the real [CounterCorrectionUseCase] and the real consistency check.
 *
 * Counter B (`001-002`) holds 3 while its ledger reaches 10, so it is in DISCREPANCY and the highest known is 10.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CounterConfirmationViewModelTest {

    private lateinit var rig: SequentialsRig

    private val counterB = CounterKey(
        com.neoterux.easyfact.invoicing.mapping.Environment.TEST,
        CounterKey.FACTURA,
        "001",
        "002",
    )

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

    private suspend fun seedDiscrepancy() {
        rig.database.configure(counterB, lastUsed = 3)
        rig.database.issueUpTo(counterB, upTo = 10)
        rig.consistency.run()
    }

    private fun confirmation(
        mode: CorrectionMode = CorrectionMode.DISCREPANCY,
        correction: CounterCorrectionUseCase = rig.correction,
    ): CounterConfirmationViewModel = rig.track(
        CounterConfirmationViewModel(
            CounterConfirmationKey.of(counterB, mode, highestKnown = 10),
            correction,
            Logger(LogSink { _, _, _ -> }),
        ),
    )

    private suspend fun CounterConfirmationViewModel.finished(): CounterConfirmationUiState =
        uiState.settle { !it.saving }

    private suspend fun assertNothingWritten() {
        assertEquals(3L, rig.database.lastUsed(counterB))
        assertNull(rig.database.latestAdjustment(counterB))
    }

    // --- The confirmation screen's state holder ----------------------------------------------------------

    @Test
    fun theScreenStartsEmptyAndNothingIsWritten() = runTest {
        seedDiscrepancy()

        val state = confirmation().uiState.value

        assertEquals("", state.input)
        assertNull(state.preview)
        assertNull(state.message)
        assertFalse(state.canConfirm)
        assertEquals(10L, state.highestKnown)
        assertEquals(counterB, state.key)
        assertNothingWritten()
    }

    @Test
    fun confirmingTheTypedNextNumberStoresItMinusOneAndAudits() = runTest {
        seedDiscrepancy()
        val vm = confirmation()

        vm.onInput("11")
        assertEquals("001-002-000000011", vm.uiState.value.preview)
        assertTrue(vm.uiState.value.canConfirm)
        vm.confirm()
        val state = vm.finished()

        assertTrue(state.done)
        assertEquals(10L, rig.database.lastUsed(counterB))
        val adjustment = required(rig.database.latestAdjustment(counterB))
        assertEquals("CONFIRMED_DISCREPANCY", adjustment.kind)
        assertEquals(3L, adjustment.beforeLastUsed)
        assertEquals(10L, adjustment.afterLastUsed)
    }

    @Test
    fun aHigherNumberIsStoredAsTypedMinusOne() = runTest {
        seedDiscrepancy()
        val vm = confirmation()

        vm.onInput("25")
        vm.confirm()
        vm.finished()

        assertEquals(24L, rig.database.lastUsed(counterB))
        assertEquals(24L, required(rig.database.latestAdjustment(counterB)).afterLastUsed)
    }

    @Test
    fun aNumberAtOrBelowTheHighestKnownIsRefusedLiveAndWhenConfirmIsCalledAnyway() = runTest {
        seedDiscrepancy()
        val vm = confirmation()

        vm.onInput("10")

        val typed = vm.uiState.value
        assertEquals(sequentialErrorText(CorrectionError.AtOrBelowHighestKnown), typed.message)
        assertEquals(10L, typed.messageArg)
        assertNull(typed.preview)
        assertFalse(typed.canConfirm)

        vm.confirm()
        val state = vm.finished()

        assertFalse(state.done)
        assertEquals(sequentialErrorText(CorrectionError.AtOrBelowHighestKnown), state.message)
        assertNothingWritten()
    }

    @Test
    fun anEmptyOrMalformedNumberCanNeverBeConfirmed() = runTest {
        seedDiscrepancy()
        val vm = confirmation()

        vm.onInput("")
        assertFalse(vm.uiState.value.canConfirm)
        assertNull(vm.uiState.value.message)

        vm.onInput("12a")
        assertEquals(R.string.sequentials_error_not_digits, vm.uiState.value.message)
        assertFalse(vm.uiState.value.canConfirm)

        // Ten digits, built at run time so no long number literal sits in the source.
        vm.onInput("1".repeat(10))
        assertEquals(R.string.sequentials_error_too_many_digits, vm.uiState.value.message)
        assertFalse(vm.uiState.value.canConfirm)

        vm.confirm()
        assertFalse(vm.finished().done)
        assertNothingWritten()
    }

    @Test
    fun theLastSequentialIsAValidNumberToContinueFrom() = runTest {
        seedDiscrepancy()
        val vm = confirmation()

        vm.onInput("999999999")
        assertEquals("001-002-999999999", vm.uiState.value.preview)
        vm.confirm()
        vm.finished()

        assertEquals(999_999_998L, rig.database.lastUsed(counterB))
    }

    @Test
    fun typingAndLeavingWithoutConfirmingWritesNothing() = runTest {
        seedDiscrepancy()
        val vm = confirmation()

        vm.onInput("11")
        vm.onInput("25")

        assertFalse(vm.uiState.value.done)
        assertNothingWritten()
        assertEquals(com.neoterux.easyfact.invoicing.setup.CounterHealth.DISCREPANCY, rig.consistency.run().single().health)
    }

    @Test
    fun aSecondConfirmWhileSavingOrAfterItIsIgnored() = runTest {
        seedDiscrepancy()
        val vm = confirmation()
        vm.onInput("11")

        vm.confirm()
        vm.confirm()
        vm.finished()
        vm.confirm()

        // The seed writes no audit row, so the first adjustment has id 1; a second write would have taken id 2.
        assertEquals(10L, rig.database.lastUsed(counterB))
        assertEquals(1L, required(rig.database.latestAdjustment(counterB)).id)
    }

    @Test
    fun theModeChoosesTheTitleAndTheExplanation() = runTest {
        seedDiscrepancy()

        assertEquals(CorrectionMode.CONFLICT, confirmation(CorrectionMode.CONFLICT).uiState.value.mode)
        assertEquals(CorrectionMode.DISCREPANCY, confirmation(CorrectionMode.DISCREPANCY).uiState.value.mode)
        assertEquals(R.string.counter_confirmation_conflict_title, counterConfirmationTitle(CorrectionMode.CONFLICT))
        assertEquals(R.string.counter_confirmation_discrepancy_title, counterConfirmationTitle(CorrectionMode.DISCREPANCY))
        assertEquals(R.string.counter_confirmation_conflict_body, counterConfirmationExplanation(CorrectionMode.CONFLICT))
        assertEquals(R.string.counter_confirmation_discrepancy_body, counterConfirmationExplanation(CorrectionMode.DISCREPANCY))
    }

    @Test
    fun aConflictConfirmationAuditsAsAConfirmedConflict() = runTest {
        seedDiscrepancy()
        val vm = confirmation(CorrectionMode.CONFLICT)

        vm.onInput("12")
        vm.confirm()
        vm.finished()

        assertEquals("CONFIRMED_CONFLICT", required(rig.database.latestAdjustment(counterB)).kind)
        assertEquals(11L, rig.database.lastUsed(counterB))
    }

    @Test
    fun everyRefusalOfTheCorrectionRuleHasATextOfItsOwn() {
        val texts = listOf(CorrectionError.AtOrBelowHighestKnown, CorrectionError.OutOfRange).map { sequentialErrorText(it) }

        assertEquals(texts.size, texts.toSet().size)
    }

    @Test
    fun aStorageFailureIsShownAsANoticeAndWritesNothing() = runTest {
        seedDiscrepancy()
        val failing = CounterCorrectionUseCase(rig.database, rig.consistency, BrokenClock)
        val vm = confirmation(correction = failing)

        vm.onInput("11")
        vm.confirm()
        val state = vm.finished()

        assertEquals(R.string.sequentials_error_rolled_back, state.failure)
        assertFalse(state.done)
        assertNothingWritten()
    }

    // --- The hub row that opens the confirmation ---------------------------------------------------------

    private fun List<SetupRowUi>.sequentials(): SetupRowUi = single { it.item == SetupItem.SEQUENTIALS }

    /** For a wait predicate: the hub shows no rows until its flows have answered. */
    private fun List<SetupRowUi>.sequentialsOrNull(): SetupRowUi? = singleOrNull { it.item == SetupItem.SEQUENTIALS }

    @Test
    fun aCounterInDiscrepancyBlocksItsHubRowAndOpensTheConfirmationWithItsLedgerMaximum() = runTest {
        rig.saveIssuer(establishment = "001", emissionPoint = "002")
        seedDiscrepancy()

        val row = rig.hubViewModel().uiState.settle { state -> state.rows.any { it.item == SetupItem.SEQUENTIALS } }
            .rows.sequentials()

        assertEquals(R.string.sequentials_status_review, row.status)
        assertEquals(ItemState.FAIL, row.state)
        assertEquals(CounterReview(counterB, highestKnown = 10), row.review)
    }

    @Test
    fun aCounterInOrderElsewhereIsUnaffectedByAnotherCountersDiscrepancy() = runTest {
        val counterA = CounterKey(counterB.environment, CounterKey.FACTURA, "001", "001")
        rig.saveIssuer(establishment = "001", emissionPoint = "001")
        rig.database.configure(counterA, lastUsed = 5)
        rig.database.issueUpTo(counterA, upTo = 5)
        seedDiscrepancy()

        val row = rig.hubViewModel().uiState.settle { state -> state.rows.any { it.item == SetupItem.SEQUENTIALS } }
            .rows.sequentials()

        assertEquals(R.string.readiness_word_ready, row.status)
        assertEquals(RowDetail.Text(R.string.sequentials_status_next, listOf("001-001-000000006")), row.detail)
        assertEquals(ItemState.PASS, row.state)
        assertNull(row.review)
    }

    @Test
    fun afterTheConfirmationTheHubRowIsOkAndShowsTheConfirmedNumber() = runTest {
        rig.saveIssuer(establishment = "001", emissionPoint = "002")
        seedDiscrepancy()
        val hub = rig.hubViewModel()
        hub.uiState.settle { state -> state.rows.sequentialsOrNull()?.review != null }

        val vm = confirmation()
        vm.onInput("11")
        vm.confirm()
        vm.finished()
        val row = hub.uiState.settle { state -> state.rows.sequentialsOrNull()?.state == ItemState.PASS }.rows.sequentials()

        assertEquals(R.string.readiness_word_ready, row.status)
        assertEquals(RowDetail.Text(R.string.sequentials_status_next, listOf("001-002-000000011")), row.detail)
        assertNull(row.review)
    }

    @Test
    fun aGapAsksForReviewAsAWarningWithoutOpeningTheConfirmation() = runTest {
        rig.saveIssuer(establishment = "001", emissionPoint = "002")
        rig.database.configure(counterB, lastUsed = 8)
        rig.database.issueUpTo(counterB, upTo = 5)
        rig.consistency.run()

        val row = rig.hubViewModel().uiState.settle { state -> state.rows.any { it.item == SetupItem.SEQUENTIALS } }
            .rows.sequentials()

        assertEquals(R.string.sequentials_status_review, row.status)
        // The readiness evaluator treats an unacknowledged gap as a soft warning (D-22), no longer as a failure.
        assertEquals(ItemState.WARN, row.state)
        assertNull(row.review)
    }

    @Test
    fun aReportThatDescribesAnOlderStoredValueIsIgnored() = runTest {
        rig.saveIssuer(establishment = "001", emissionPoint = "002")
        seedDiscrepancy()
        // The sequentials screen raises the counter to the ledger maximum; the startup report is not re-run.
        assertTrue(rig.setup.save(counterB, newLastUsed = 10, gapConfirmed = false) is Outcome.Ok)

        val row = rig.hubViewModel().uiState.settle { state -> state.rows.sequentialsOrNull()?.state == ItemState.PASS }.rows.sequentials()

        assertEquals(ItemState.PASS, row.state)
        assertNull(row.review)
        assertNotEquals(R.string.sequentials_status_review, row.status)
    }
}

/** A clock that fails, so the correction throws before it opens its transaction: a storage failure stand-in. */
private object BrokenClock : Clock() {
    override fun getZone(): ZoneId = ZoneId.of("UTC")

    override fun withZone(zone: ZoneId?): Clock = this

    override fun instant(): Instant = throw IllegalStateException("clock unavailable")

    override fun millis(): Long = throw IllegalStateException("clock unavailable")
}
