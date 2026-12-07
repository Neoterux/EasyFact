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

package com.neoterux.easyfact.feature.invoicing

import androidx.lifecycle.viewModelScope
import com.neoterux.easyfact.core.log.LogSink
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.core.ui.DecimalInput
import com.neoterux.easyfact.feature.customers.domain.Customer
import com.neoterux.easyfact.feature.invoicing.ReviewFixtures.consumidorFinal
import com.neoterux.easyfact.feature.invoicing.ReviewFixtures.customer
import com.neoterux.easyfact.feature.invoicing.ReviewFixtures.lumpLine
import com.neoterux.easyfact.feature.invoicing.ReviewFixtures.snapshot
import com.neoterux.easyfact.feature.invoicing.ReviewFixtures.template
import com.neoterux.easyfact.feature.invoicing.domain.CommitError
import com.neoterux.easyfact.feature.invoicing.domain.CommitOutcome
import com.neoterux.easyfact.feature.invoicing.domain.DraftId
import com.neoterux.easyfact.feature.invoicing.domain.DraftSnapshot
import com.neoterux.easyfact.feature.invoicing.domain.DraftWriteError
import com.neoterux.easyfact.feature.invoicing.ui.EmitirBlock
import com.neoterux.easyfact.feature.invoicing.ui.EmitirState
import com.neoterux.easyfact.feature.invoicing.ui.ReviewEvent
import com.neoterux.easyfact.feature.invoicing.ui.ReviewTarget
import com.neoterux.easyfact.feature.invoicing.ui.ReviewViewModel
import com.neoterux.easyfact.feature.templates.domain.Template
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.invoicing.result.Outcome
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The review screen's state holder (ISSUE-02, D-09, D-12): autosave, the Emitir decision and the commit call, over
 * in-memory fakes of the three repositories. Everything runs on one unconfined test dispatcher, so each call has
 * finished when it returns; a write that has to be "in flight" is held by a gate the test releases.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReviewViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val appScope = CoroutineScope(SupervisorJob() + dispatcher)
    private val collectors = CoroutineScope(Job() + Dispatchers.Unconfined)
    private val created = mutableListOf<ReviewViewModel>()

    @Before
    fun setMain() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        created.forEach { it.viewModelScope.cancel() }
        collectors.cancel()
        appScope.cancel()
        Dispatchers.resetMain()
    }

    /** The three repositories as the state holder sees them, with switches the tests flip. */
    private inner class Rig(
        initial: DraftSnapshot? = snapshot(quantities = mapOf(1L to "1", 2L to "2")),
        template: Template = template(),
        customer: Customer = customer(),
        val bound: Boolean = true,
    ) {
        val draft = MutableStateFlow(initial)
        val templateFlow = MutableStateFlow<Template?>(template)
        val customerFlow = MutableStateFlow<Customer?>(customer)

        /** What happened, in order, so a test can prove a write came before the commit. */
        val order = CopyOnWriteArrayList<String>()
        val quantityWrites = CopyOnWriteArrayList<Pair<Long, BigDecimal?>>()
        val lumpWrites = CopyOnWriteArrayList<BigDecimal?>()
        val commitCalls = CopyOnWriteArrayList<DraftId>()
        val logged = CopyOnWriteArrayList<String>()
        val events = CopyOnWriteArrayList<ReviewEvent>()

        @Volatile var failWrites = false

        /** While set, every value the observed template flow emits is replaced by a read failure. */
        @Volatile var failReads = false

        /** While set, looking the draft up fails. */
        @Volatile var failFind = false

        /** While set, looking the draft up waits, so a retry can be observed while it is in flight. */
        @Volatile var findGate: CompletableDeferred<Unit>? = null

        val findCalls = AtomicInteger()
        val templateObservations = AtomicInteger()

        @Volatile var writeGate: CompletableDeferred<Unit>? = null

        @Volatile var commitGate: CompletableDeferred<Unit>? = null

        @Volatile var commitResult: Outcome<CommitOutcome, CommitError> = Outcome.Ok(CommitOutcome.Committed(9L))

        @Volatile var discardResult: Outcome<Unit, DraftWriteError> = Outcome.Ok(Unit)

        @Volatile var beforeCommitReturns: () -> Unit = {}

        @Volatile var beforeDiscardReturns: () -> Unit = {}

        private val commitFunction: suspend (DraftId) -> Outcome<CommitOutcome, CommitError> = { id ->
            commitCalls += id
            order += "commit"
            commitGate?.await()
            beforeCommitReturns()
            commitResult
        }

        fun viewModel(): ReviewViewModel {
            val model = ReviewViewModel(
                target = ReviewTarget(ReviewFixtures.TEMPLATE_ID, "2026-10"),
                findDraft = { _, _ ->
                    findCalls.incrementAndGet()
                    findGate?.await()
                    if (failFind) throw IllegalStateException("synthetic storage failure")
                    draft.value?.id
                },
                observeDraft = { draft },
                observeTemplate = {
                    templateObservations.incrementAndGet()
                    templateFlow.onEach { if (failReads) throw IllegalStateException("synthetic storage failure") }
                },
                observeCustomer = { customerFlow },
                saveQuantity = { _, lineId, quantity ->
                    writeGate?.await()
                    if (failWrites) {
                        Outcome.Err(DraftWriteError.NotADraft)
                    } else {
                        quantityWrites += lineId to quantity
                        order += "write"
                        draft.update { current ->
                            current?.copy(
                                quantities = if (quantity == null) {
                                    current.quantities - lineId
                                } else {
                                    current.quantities + (lineId to quantity)
                                },
                            )
                        }
                        Outcome.Ok(Unit)
                    }
                },
                saveLumpSum = { _, amount ->
                    writeGate?.await()
                    if (failWrites) {
                        Outcome.Err(DraftWriteError.NotADraft)
                    } else {
                        lumpWrites += amount
                        order += "write"
                        draft.update { it?.copy(lumpSum = amount) }
                        Outcome.Ok(Unit)
                    }
                },
                discardDraft = { _ ->
                    beforeDiscardReturns()
                    discardResult
                },
                commit = if (bound) commitFunction else null,
                clock = Clock.fixed(ReviewFixtures.NOW, ZoneOffset.UTC),
                appScope = appScope,
                io = dispatcher,
                logger = Logger(LogSink { _, tag, message -> logged.add("$tag $message") }),
            )
            created += model
            collectors.launch { model.events.collect { events += it } }
            return model
        }
    }

    private fun lumpSumRig(amount: String?, buyer: Customer = customer(), bound: Boolean = true) = Rig(
        initial = snapshot(lumpSum = amount),
        template = template(TemplateStrategy.LUMP_SUM, listOf(lumpLine(3))),
        customer = buyer,
        bound = bound,
    )

    // --- Resolving the draft -------------------------------------------------------------------------------------

    @Test
    fun tracer_aStoredDraftShowsItsResolvedModelAndTheStoredQuantities() {
        val rig = Rig(initial = snapshot(quantities = mapOf(1L to "3", 2L to "2.5")))
        val state = rig.viewModel().uiState.value

        assertFalse(state.loading)
        assertFalse(state.gone)
        assertEquals(listOf("2610", "2610-B"), state.model?.lines?.map { it.code })
        assertEquals(mapOf(1L to "3", 2L to "2,5"), state.fieldText)
        assertEquals(LocalDate.of(2026, 10, 20), state.issueDate)
        // 3 x 40.00 and 2.5 x 25.50.
        assertEquals(0, BigDecimal("183.75").compareTo(state.model?.totals?.totalWithoutTaxes))
    }

    @Test
    fun aDraftWhoseTemplateIsMissingIsGone() {
        val rig = Rig()
        rig.templateFlow.value = null
        val state = rig.viewModel().uiState.value

        // A draft whose template is missing resolves to nothing: the screen leaves rather than showing half a draft.
        assertTrue(state.gone)
        assertEquals(listOf<ReviewEvent>(ReviewEvent.Back), rig.events.toList())
    }

    @Test
    fun aDraftMissingForTheTargetIsGoneAndLeavesOnce() {
        val rig = Rig(initial = null)
        val model = rig.viewModel()

        assertTrue(model.uiState.value.gone)
        assertTrue(model.uiState.value.model == null)
        assertEquals(listOf<ReviewEvent>(ReviewEvent.Back), rig.events.toList())
    }

    @Test
    fun aDraftDiscardedElsewhereWhileOpenLeavesOnce() {
        val rig = Rig()
        rig.viewModel()

        rig.draft.value = null
        rig.draft.value = null

        assertEquals(listOf<ReviewEvent>(ReviewEvent.Back), rig.events.toList())
    }

    // --- Read failures -------------------------------------------------------------------------------------------

    @Test
    fun tracer_aDraftReadThatThrowsShowsTheFailureAndTheRetryReloadsIt() {
        val rig = Rig(initial = snapshot(quantities = mapOf(1L to "3", 2L to "2.5")))
        rig.failReads = true
        val model = rig.viewModel()
        val failed = model.uiState.value

        assertFalse(failed.loading)
        assertTrue(failed.loadFailed)
        assertFalse(failed.gone)
        assertEquals(null, failed.model)
        assertFalse(failed.emitir == EmitirState.Enabled)
        assertEquals(emptyList<ReviewEvent>(), rig.events.toList())
        assertTrue(rig.logged.any { it.contains("review draft observation failed") })
        assertTrue(rig.logged.none { it.contains(ReviewFixtures.CUSTOMER_NAME) })

        rig.failReads = false
        model.onRetryLoad()
        val recovered = model.uiState.value

        assertFalse(recovered.loading)
        assertFalse(recovered.loadFailed)
        assertEquals(listOf("2610", "2610-B"), recovered.model?.lines?.map { it.code })
        assertEquals(mapOf(1L to "3", 2L to "2,5"), recovered.fieldText)
        assertEquals(emptyList<ReviewEvent>(), rig.events.toList())
    }

    @Test
    fun aDraftLookupThatThrowsShowsTheFailureAndTheRetryShowsTheDraft() {
        val rig = Rig()
        rig.failFind = true
        val model = rig.viewModel()

        assertTrue(model.uiState.value.loadFailed)
        assertFalse(model.uiState.value.loading)
        assertFalse(model.uiState.value.gone)
        assertEquals(emptyList<ReviewEvent>(), rig.events.toList())
        assertTrue(rig.logged.any { it.contains("review draft observation failed") })
        assertTrue(rig.logged.none { it.contains(ReviewFixtures.CUSTOMER_NAME) })

        rig.failFind = false
        model.onRetryLoad()

        assertFalse(model.uiState.value.loadFailed)
        assertEquals(listOf("2610", "2610-B"), model.uiState.value.model?.lines?.map { it.code })
        assertEquals(emptyList<ReviewEvent>(), rig.events.toList())
    }

    @Test
    fun aFailureAfterTheDraftWasShownKeepsWhatWasTypedAndTheRetryShowsItAgain() {
        val rig = Rig()
        val model = rig.viewModel()
        model.onQuantityChange(1L, "3")
        assertEquals(1, rig.quantityWrites.size)

        rig.failReads = true
        rig.templateFlow.value = template().copy(name = "Renamed plan")

        assertTrue(model.uiState.value.loadFailed)
        assertEquals(null, model.uiState.value.model)
        assertEquals(emptyList<ReviewEvent>(), rig.events.toList())

        rig.failReads = false
        model.onRetryLoad()

        val state = model.uiState.value
        assertFalse(state.loadFailed)
        assertEquals("3", state.fieldText[1L])
        assertEquals(1L, rig.quantityWrites.last().first)
        assertEquals(0, BigDecimal("3").compareTo(rig.quantityWrites.last().second))
        assertTrue(rig.logged.none { it.contains(ReviewFixtures.CUSTOMER_NAME) })
        assertEquals(emptyList<ReviewEvent>(), rig.events.toList())
    }

    @Test
    fun inputWhileTheReadHasFailedStoresNothing() {
        val rig = Rig()
        rig.failReads = true
        val model = rig.viewModel()

        model.onQuantityChange(1L, "4")
        model.onIssue()

        assertTrue(model.uiState.value.loadFailed)
        assertEquals(emptyList<Pair<Long, BigDecimal?>>(), rig.quantityWrites.toList())
        assertEquals(emptyList<DraftId>(), rig.commitCalls.toList())
        assertEquals(emptyMap<Long, String>(), model.uiState.value.fieldText)
    }

    @Test
    fun aRetryOutsideTheFailedStateOrRepeatedWhileLoadingStartsNoExtraObservation() {
        val rig = Rig()
        val model = rig.viewModel()

        // Ready: a tap does nothing.
        model.onRetryLoad()
        assertEquals(1, rig.findCalls.get())
        assertEquals(1, rig.templateObservations.get())

        // Failed, then two quick taps while the new lookup is still in flight: one new lookup only.
        val failing = Rig()
        failing.failFind = true
        val failed = failing.viewModel()
        assertTrue(failed.uiState.value.loadFailed)
        failing.failFind = false
        failing.findGate = CompletableDeferred()
        failed.onRetryLoad()
        failed.onRetryLoad()

        assertTrue(failed.uiState.value.loading)
        assertFalse(failed.uiState.value.loadFailed)
        assertEquals(2, failing.findCalls.get())

        failing.findGate?.complete(Unit)

        assertFalse(failed.uiState.value.loading)
        assertEquals(2, failing.findCalls.get())
        assertEquals(1, failing.templateObservations.get())

        // Ready again: a further tap does nothing.
        failed.onRetryLoad()
        assertEquals(2, failing.findCalls.get())
    }

    // --- Typing and autosave -------------------------------------------------------------------------------------

    @Test
    fun aTypedQuantityShowsAtOnceAsTypedAndIsStoredAsANumber() {
        val rig = Rig()
        val model = rig.viewModel()

        model.onQuantityChange(1L, "3,5")

        assertEquals("3,5", model.uiState.value.fieldText[1L])
        assertEquals(1, rig.quantityWrites.size)
        assertEquals(1L, rig.quantityWrites.single().first)
        assertEquals(0, BigDecimal("3.5").compareTo(rig.quantityWrites.single().second))
    }

    @Test
    fun aMinusSignIsDroppedAndAThirdDecimalIsShownButNeverStoredAsANumber() {
        val rig = Rig()
        val model = rig.viewModel()

        model.onQuantityChange(1L, "-2")
        assertEquals("2", model.uiState.value.fieldText[1L])

        model.onQuantityChange(1L, "1,234")
        assertEquals("1,234", model.uiState.value.fieldText[1L])
        assertEquals(1L to null, rig.quantityWrites.last())
        assertEquals(1, model.uiState.value.model?.missingInputs)
    }

    @Test
    fun aGroupedAmountTypedOneKeystrokeAtATimeEndsAsTheWholeAmount() {
        val rig = Rig()
        val model = rig.viewModel()
        val typed = "1.234,50"

        for (length in 1..typed.length) {
            model.onQuantityChange(1L, typed.substring(0, length))
            assertEquals(typed.substring(0, length), model.uiState.value.fieldText[1L])
        }

        assertEquals("1.234,50", model.uiState.value.fieldText[1L])
        val last = rig.quantityWrites.last { it.first == 1L }.second
        assertEquals(0, BigDecimal("1234.50").compareTo(last))
    }

    // --- Values read back from storage ----------------------------------------------------------------------------

    @Test
    fun aStoredQuantityNeedingAThirdDecimalShowsFlaggedAndCountsAsMissingWithoutAWrite() {
        val rig = Rig(initial = snapshot(quantities = mapOf(1L to "0.333", 2L to "2")))
        val model = rig.viewModel()
        val state = model.uiState.value

        assertEquals("0,333", state.fieldText[1L])
        assertTrue(DecimalInput.isFlagged(state.fieldText.getValue(1L)))
        assertEquals(1, state.model?.missingInputs)
        assertEquals(EmitirState.Disabled(EmitirBlock.MissingInputs(1)), state.emitir)
        assertTrue(rig.quantityWrites.isEmpty())
    }

    @Test
    fun aStoredQuantityWithOnlyTrailingZerosPastTwoDecimalsShowsUnflaggedAndCounts() {
        val rig = Rig(initial = snapshot(quantities = mapOf(1L to "2.500", 2L to "1")))
        val state = rig.viewModel().uiState.value

        assertEquals("2,5", state.fieldText[1L])
        assertFalse(DecimalInput.isFlagged(state.fieldText.getValue(1L)))
        assertEquals(0, state.model?.missingInputs)
    }

    @Test
    fun typingOverAFlaggedStoredQuantityMakesTheLineCountAgain() {
        val rig = Rig(initial = snapshot(quantities = mapOf(1L to "0.333", 2L to "2")))
        val model = rig.viewModel()

        model.onQuantityChange(1L, "1")

        assertEquals(0, model.uiState.value.model?.missingInputs)
        assertEquals(1, rig.quantityWrites.size)
        assertEquals(0, BigDecimal("1").compareTo(rig.quantityWrites.single().second))
    }

    @Test
    fun aStoredLumpSumNeedingAThirdDecimalShowsFlaggedAndCountsAsMissingWithoutAWrite() {
        val rig = lumpSumRig("12.345")
        val state = rig.viewModel().uiState.value

        assertEquals("12,345", state.lumpSumText)
        assertTrue(DecimalInput.isFlagged(state.lumpSumText))
        assertEquals(1, state.model?.missingInputs)
        assertTrue(rig.lumpWrites.isEmpty())
    }

    @Test
    fun anEmptiedFieldClearsTheStoredInputAndCountsAsMissing() {
        val rig = Rig()
        val model = rig.viewModel()

        model.onQuantityChange(1L, "")

        assertEquals("", model.uiState.value.fieldText[1L])
        assertEquals(listOf<Pair<Long, BigDecimal?>>(1L to null), rig.quantityWrites.toList())
        assertEquals(1, model.uiState.value.model?.missingInputs)
    }

    @Test
    fun totalsFollowTheKeyboardEvenWhenTheWriteFails() {
        val rig = Rig(initial = snapshot(quantities = mapOf(1L to "1", 2L to "1")))
        rig.failWrites = true
        val model = rig.viewModel()

        model.onQuantityChange(1L, "5")

        val totals = model.uiState.value.model?.totals
        // 5 x 40.00 at IVA 0 plus 1 x 25.50 at IVA 4 (15%): 200.00 + 25.50 + 3.83.
        assertEquals(0, BigDecimal("229.33").compareTo(totals?.grandTotal))
    }

    @Test
    fun aFailedWriteSetsTheFlagAndTheNextSuccessfulWriteClearsIt() {
        val rig = Rig()
        val model = rig.viewModel()
        rig.failWrites = true

        model.onQuantityChange(1L, "1")
        assertTrue(model.uiState.value.autosaveFailed)
        assertTrue(rig.quantityWrites.isEmpty())

        rig.failWrites = false
        model.onQuantityChange(1L, "2")

        assertFalse(model.uiState.value.autosaveFailed)
        // The failed value was replaced by the newer one for the same field, not stored after it.
        assertEquals(1, rig.quantityWrites.size)
        assertEquals(0, BigDecimal("2").compareTo(rig.quantityWrites.single().second))
    }

    @Test
    fun aFailedValueForAnotherFieldIsTriedAgainWithTheNextEdit() {
        val rig = Rig()
        val model = rig.viewModel()
        rig.failWrites = true
        model.onQuantityChange(1L, "7")

        rig.failWrites = false
        model.onQuantityChange(2L, "8")

        assertFalse(model.uiState.value.autosaveFailed)
        assertEquals(setOf(1L, 2L), rig.quantityWrites.map { it.first }.toSet())
    }

    @Test
    fun aWriteThatThrowsIsLoggedAsAConstantAndFlagged() {
        val rig = Rig()
        val model = ReviewViewModel(
            target = ReviewTarget(ReviewFixtures.TEMPLATE_ID, "2026-10"),
            findDraft = { _, _ -> rig.draft.value?.id },
            observeDraft = { rig.draft },
            observeTemplate = { rig.templateFlow },
            observeCustomer = { rig.customerFlow },
            saveQuantity = { _, _, _ -> error("disk is full for ${ReviewFixtures.CUSTOMER_NAME}") },
            saveLumpSum = { _, _ -> Outcome.Ok(Unit) },
            discardDraft = { Outcome.Ok(Unit) },
            commit = null,
            clock = Clock.fixed(ReviewFixtures.NOW, ZoneOffset.UTC),
            appScope = appScope,
            io = dispatcher,
            logger = Logger(LogSink { _, tag, message -> rig.logged.add("$tag $message") }),
        )
        created += model

        model.onQuantityChange(1L, "3")

        assertTrue(model.uiState.value.autosaveFailed)
        assertTrue(rig.logged.any { it.contains("review draft write failed") })
        assertTrue(rig.logged.none { it.contains(ReviewFixtures.CUSTOMER_NAME) })
    }

    @Test
    fun aRepublishedSnapshotNeverRewritesWhatTheUserIsTyping() {
        val rig = Rig()
        val model = rig.viewModel()

        model.onQuantityChange(1L, "3,")
        rig.draft.update { it?.copy(updatedAt = it.updatedAt.plusSeconds(5)) }

        assertEquals("3,", model.uiState.value.fieldText[1L])
    }

    @Test
    fun latestValuePerFieldWinsAndWritesAreSerialised() {
        val rig = Rig()
        val gate = CompletableDeferred<Unit>()
        rig.writeGate = gate
        val model = rig.viewModel()

        model.onQuantityChange(1L, "1") // in flight, held at the gate
        model.onQuantityChange(1L, "2")
        model.onQuantityChange(1L, "3")
        gate.complete(Unit)

        assertEquals(listOf(1, 3), rig.quantityWrites.map { it.second?.toInt() })
    }

    @Test
    fun aPendingWriteStillCompletesWhenTheViewModelIsCleared() {
        val rig = Rig()
        val gate = CompletableDeferred<Unit>()
        rig.writeGate = gate
        val model = rig.viewModel()

        model.onQuantityChange(1L, "3")
        model.viewModelScope.cancel() // what clearing the view model does
        assertTrue(rig.quantityWrites.isEmpty())
        gate.complete(Unit)

        assertEquals(1, rig.quantityWrites.size)
        assertEquals(0, BigDecimal("3").compareTo(rig.quantityWrites.single().second))
    }

    @Test
    fun aChangeForALineTheTemplateDoesNotHaveIsIgnored() {
        val rig = Rig()
        val model = rig.viewModel()

        model.onQuantityChange(99L, "4")

        assertTrue(rig.quantityWrites.isEmpty())
        assertFalse(model.uiState.value.fieldText.containsKey(99L))
    }

    @Test
    fun aLumpSumTemplateTakesTheTotalAndIgnoresQuantityChanges() {
        val rig = lumpSumRig(amount = null)
        val model = rig.viewModel()

        model.onQuantityChange(3L, "5")
        assertTrue(rig.quantityWrites.isEmpty())

        model.onLumpSumChange("450,50")
        assertEquals("450,50", model.uiState.value.lumpSumText)
        assertEquals(0, BigDecimal("450.50").compareTo(rig.lumpWrites.single()))
        assertEquals(0, model.uiState.value.model?.missingInputs)
    }

    // --- Emitir factura ------------------------------------------------------------------------------------------

    @Test
    fun emitirIsVisibleButUnavailableWhileNoCommitIsBound() {
        val rig = Rig(initial = snapshot(quantities = mapOf(1L to "1", 2L to "1")), bound = false)
        val model = rig.viewModel()

        assertEquals(EmitirState.Unavailable, model.uiState.value.emitir)
        model.onIssue()
        model.onConfirmZero()
        assertTrue(rig.commitCalls.isEmpty())
    }

    @Test
    fun emitirIsEnabledOnlyWhenAnInputIsTypedForEveryLineAndNothingBlocks() {
        val ready = Rig(initial = snapshot(quantities = mapOf(1L to "1", 2L to "1"))).viewModel()
        assertEquals(EmitirState.Enabled, ready.uiState.value.emitir)

        val missing = Rig(initial = snapshot(quantities = mapOf(2L to "1"))).viewModel()
        assertEquals(EmitirState.Disabled(EmitirBlock.MissingInputs(1)), missing.uiState.value.emitir)

        val blocked = lumpSumRig("43.49", consumidorFinal()).viewModel()
        assertEquals(EmitirState.Disabled(EmitirBlock.Blocking), blocked.uiState.value.emitir)

        val atCap = lumpSumRig("43.48", consumidorFinal()).viewModel()
        assertEquals(EmitirState.Enabled, atCap.uiState.value.emitir)
    }

    @Test
    fun aDisabledEmitirNeverCommits() {
        val rig = Rig(initial = snapshot(quantities = mapOf(2L to "1")))
        val model = rig.viewModel()

        model.onIssue()
        model.onConfirmZero()

        assertTrue(rig.commitCalls.isEmpty())
    }

    @Test
    fun aTypedZeroOpensTheDialogFirstAndOnlyItsConfirmationCommits() {
        val rig = Rig(initial = snapshot(quantities = mapOf(1L to "0", 2L to "2")))
        val model = rig.viewModel()

        model.onIssue()
        assertTrue(model.uiState.value.showZeroDialog)
        assertTrue(rig.commitCalls.isEmpty())

        model.onDismissZero()
        assertFalse(model.uiState.value.showZeroDialog)
        assertTrue(rig.commitCalls.isEmpty())

        model.onIssue()
        model.onConfirmZero()

        assertFalse(model.uiState.value.showZeroDialog)
        assertEquals(listOf(DraftId(ReviewFixtures.DRAFT_ID)), rig.commitCalls.toList())
    }

    @Test
    fun aDraftWithoutZerosCommitsOnTheFirstPress() {
        val rig = Rig(initial = snapshot(quantities = mapOf(1L to "1", 2L to "1")))
        val model = rig.viewModel()

        model.onIssue()

        assertEquals(listOf(DraftId(ReviewFixtures.DRAFT_ID)), rig.commitCalls.toList())
    }

    @Test
    fun aCommittedDraftOpensItsDocumentAndTheVanishedDraftDoesNotAlsoGoBack() {
        val rig = Rig(initial = snapshot(quantities = mapOf(1L to "1", 2L to "1")))
        // The real commit moves the row out of the draft status before it answers.
        rig.beforeCommitReturns = { rig.draft.value = null }
        val model = rig.viewModel()

        model.onIssue()

        assertEquals(listOf<ReviewEvent>(ReviewEvent.OpenDocument(9L)), rig.events.toList())
        // Stays set after a success: the screen is being replaced and must not take keystrokes meanwhile.
        assertTrue(model.uiState.value.committing)
    }

    @Test
    fun aCommitRefusedAsNotReadyShowsTheErrorAndKeepsEmitirAvailableForARetry() {
        val rig = Rig(initial = snapshot(quantities = mapOf(1L to "1", 2L to "1")))
        rig.commitResult = Outcome.Err(CommitError.NotReady)
        val model = rig.viewModel()

        model.onIssue()

        assertEquals(CommitError.NotReady, model.uiState.value.commitError)
        assertEquals(EmitirState.Enabled, model.uiState.value.emitir)
        assertFalse(model.uiState.value.committing)
        assertTrue(rig.events.isEmpty())

        // The next edit clears the error, and the button can be pressed again.
        model.onQuantityChange(1L, "2")
        assertEquals(null, model.uiState.value.commitError)
        rig.commitResult = Outcome.Ok(CommitOutcome.Committed(12L))
        model.onIssue()
        assertEquals(listOf<ReviewEvent>(ReviewEvent.OpenDocument(12L)), rig.events.toList())
    }

    @Test
    fun aSecondPressWhileACommitIsInFlightDoesNothing() {
        val rig = Rig(initial = snapshot(quantities = mapOf(1L to "1", 2L to "1")))
        val gate = CompletableDeferred<Unit>()
        rig.commitGate = gate
        val model = rig.viewModel()

        model.onIssue()
        assertTrue(model.uiState.value.committing)
        model.onIssue()
        gate.complete(Unit)

        assertEquals(1, rig.commitCalls.size)
    }

    @Test
    fun whileCommittingAQuantityKeystrokeChangesNeitherTheScreenNorTheWrites() {
        val rig = Rig(initial = snapshot(quantities = mapOf(1L to "1", 2L to "1")))
        val gate = CompletableDeferred<Unit>()
        rig.commitGate = gate
        val model = rig.viewModel()
        model.onIssue()
        assertTrue(model.uiState.value.committing)
        val before = model.uiState.value

        model.onQuantityChange(1L, "9")
        gate.complete(Unit)

        assertEquals(before.fieldText, model.uiState.value.fieldText)
        assertTrue(rig.quantityWrites.isEmpty())
    }

    @Test
    fun whileCommittingALumpSumKeystrokeChangesNeitherTheScreenNorTheWrites() {
        val rig = lumpSumRig("100")
        val gate = CompletableDeferred<Unit>()
        rig.commitGate = gate
        val model = rig.viewModel()
        model.onIssue()
        assertTrue(model.uiState.value.committing)
        val before = model.uiState.value

        model.onLumpSumChange("999")
        gate.complete(Unit)

        assertEquals(before.lumpSumText, model.uiState.value.lumpSumText)
        assertTrue(rig.lumpWrites.isEmpty())
    }

    @Test
    fun whenNotCommittingQuantityAndLumpSumKeystrokesAreShownAndStored() {
        val rig = Rig(initial = snapshot(quantities = mapOf(1L to "1", 2L to "1")))
        val model = rig.viewModel()
        model.onQuantityChange(1L, "4")
        assertEquals("4", model.uiState.value.fieldText[1L])
        assertEquals(listOf(1L to BigDecimal("4")), rig.quantityWrites.toList())

        val lump = lumpSumRig("100")
        val lumpModel = lump.viewModel()
        lumpModel.onLumpSumChange("55")
        assertEquals("55", lumpModel.uiState.value.lumpSumText)
        assertEquals(listOf<BigDecimal?>(BigDecimal("55")), lump.lumpWrites.toList())
    }

    @Test
    fun theCommitWaitsForEveryQueuedWriteSoItNeverIssuesAStaleDraft() {
        val rig = Rig(initial = snapshot(quantities = mapOf(1L to "1", 2L to "1")))
        val gate = CompletableDeferred<Unit>()
        rig.writeGate = gate
        val model = rig.viewModel()

        model.onQuantityChange(1L, "3") // held at the gate
        model.onIssue()
        assertTrue(rig.commitCalls.isEmpty())

        gate.complete(Unit)

        assertEquals(listOf("write", "commit"), rig.order.toList())
    }

    @Test
    fun theCommitIsNotCalledWhenAWriteCouldNotBeStored() {
        val rig = Rig(initial = snapshot(quantities = mapOf(1L to "1", 2L to "1")))
        val model = rig.viewModel()
        rig.failWrites = true

        model.onQuantityChange(1L, "3")
        model.onIssue()

        assertTrue(rig.commitCalls.isEmpty())
        assertTrue(model.uiState.value.autosaveFailed)
        assertFalse(model.uiState.value.committing)

        // Pressing again once storage works retries the write first, then commits.
        rig.failWrites = false
        model.onIssue()
        assertEquals(listOf("write", "commit"), rig.order.toList())
        assertFalse(model.uiState.value.autosaveFailed)
    }

    // --- Discarding ----------------------------------------------------------------------------------------------

    @Test
    fun aConfirmedDiscardDeletesTheDraftAndLeavesOnce() {
        val rig = Rig()
        rig.beforeDiscardReturns = { rig.draft.value = null }
        val model = rig.viewModel()

        model.onDiscard()
        assertTrue(model.uiState.value.showDiscardDialog)
        model.onDiscardConfirmed()

        assertFalse(model.uiState.value.showDiscardDialog)
        assertEquals(listOf<ReviewEvent>(ReviewEvent.Back), rig.events.toList())
    }

    @Test
    fun aFailedDiscardKeepsTheScreenAndShowsTheNotice() {
        val rig = Rig()
        rig.discardResult = Outcome.Err(DraftWriteError.NotADraft)
        val model = rig.viewModel()

        model.onDiscardConfirmed()

        assertTrue(model.uiState.value.discardFailed)
        assertTrue(rig.events.isEmpty())

        // Asking again clears the notice before trying.
        model.onDiscard()
        assertFalse(model.uiState.value.discardFailed)
    }

    @Test
    fun keepingTheDraftClosesTheDiscardDialogAndChangesNothing() {
        val rig = Rig()
        val model = rig.viewModel()

        model.onDiscard()
        model.onDiscardDismissed()

        assertFalse(model.uiState.value.showDiscardDialog)
        assertTrue(rig.events.isEmpty())
    }

    @Test
    fun aDiscardDropsWhatWasStillQueuedForTheDeletedDraft() {
        val rig = Rig()
        val gate = CompletableDeferred<Unit>()
        rig.writeGate = gate
        val model = rig.viewModel()

        model.onQuantityChange(1L, "1") // in flight
        model.onQuantityChange(1L, "2") // queued behind it
        model.onDiscardConfirmed()
        gate.complete(Unit)

        // Only the write already in flight finished; the queued one died with the draft.
        assertEquals(1, rig.quantityWrites.size)
        assertEquals(listOf<ReviewEvent>(ReviewEvent.Back), rig.events.toList())
    }

    @Test
    fun aDiscardThatReturnsAnErrorKeepsTheTypedValuesInTheWriteQueue() {
        val rig = Rig()
        rig.discardResult = Outcome.Err(DraftWriteError.NotADraft)
        val gate = CompletableDeferred<Unit>()
        rig.writeGate = gate
        val model = rig.viewModel()

        model.onQuantityChange(1L, "1") // in flight
        model.onQuantityChange(1L, "2") // queued behind it
        model.onDiscardConfirmed()
        gate.complete(Unit)

        assertTrue(model.uiState.value.discardFailed)
        assertEquals("2", model.uiState.value.fieldText[1L])
        assertEquals(listOf(BigDecimal("1"), BigDecimal("2")), rig.quantityWrites.map { it.second })
        assertTrue(rig.events.isEmpty())
    }

    @Test
    fun aDiscardThatThrowsKeepsTheTypedValuesInTheWriteQueue() {
        val rig = Rig()
        rig.beforeDiscardReturns = { throw IllegalStateException("synthetic storage failure") }
        val gate = CompletableDeferred<Unit>()
        rig.writeGate = gate
        val model = rig.viewModel()

        model.onQuantityChange(1L, "1") // in flight
        model.onQuantityChange(1L, "2") // queued behind it
        model.onDiscardConfirmed()
        gate.complete(Unit)

        assertTrue(model.uiState.value.discardFailed)
        assertEquals(listOf(BigDecimal("1"), BigDecimal("2")), rig.quantityWrites.map { it.second })
        assertTrue(rig.events.isEmpty())
    }

    @Test
    fun aKeystrokeWhileADiscardIsInFlightIsIgnored() {
        val rig = Rig()
        rig.discardResult = Outcome.Err(DraftWriteError.NotADraft)
        val model = rig.viewModel()
        rig.beforeDiscardReturns = { model.onQuantityChange(1L, "9") }

        model.onDiscardConfirmed()

        // The discard failed, so the screen stays: the ignored keystroke must be neither shown nor stored.
        assertTrue(rig.quantityWrites.isEmpty())
        assertTrue(model.uiState.value.fieldText[1L] != "9")
    }

    @Test
    fun aDiscardThatFailsAfterTheDraftVanishedLeavesWithoutStoringAnything() {
        val rig = Rig()
        rig.discardResult = Outcome.Err(DraftWriteError.NotADraft)
        val gate = CompletableDeferred<Unit>()
        rig.writeGate = gate
        val model = rig.viewModel()
        model.onQuantityChange(1L, "1") // in flight
        model.onQuantityChange(1L, "2") // queued behind it
        model.onDiscardConfirmed() // waits for the writer held at the gate
        rig.draft.value = null // the draft vanishes while the discard is pending: announced only when it ends
        assertTrue(rig.events.isEmpty())
        gate.complete(Unit)

        assertEquals(listOf<ReviewEvent>(ReviewEvent.Back), rig.events.toList())
        assertEquals(listOf(BigDecimal("1")), rig.quantityWrites.map { it.second })
        assertFalse(model.uiState.value.autosaveFailed)
        assertTrue(rig.logged.none { it.contains("write") })
    }

    @Test
    fun aKeystrokeAfterASuccessfulCommitBeforeNavigationIsIgnored() {
        val rig = Rig(initial = snapshot(quantities = mapOf(1L to "1", 2L to "1")))
        val model = rig.viewModel()

        model.onIssue()
        assertEquals(listOf<ReviewEvent>(ReviewEvent.OpenDocument(9L)), rig.events.toList())
        model.onQuantityChange(1L, "9")

        assertTrue(rig.quantityWrites.isEmpty())
        assertFalse(model.uiState.value.autosaveFailed)
        assertEquals("1", model.uiState.value.fieldText[1L])
    }

    @Test
    fun aFailedDiscardMakesTheFieldsEditableAgain() {
        val rig = Rig()
        rig.discardResult = Outcome.Err(DraftWriteError.NotADraft)
        val model = rig.viewModel()

        model.onDiscardConfirmed()
        model.onQuantityChange(1L, "7")

        assertEquals(BigDecimal("7"), rig.quantityWrites.last().second)
    }

    // --- Privacy -------------------------------------------------------------------------------------------------

    @Test
    fun theStateAndItsLogRenderNoCustomerNameOrIdentification() {
        val rig = Rig()
        val model = rig.viewModel()
        model.onQuantityChange(1L, "3")

        val text = model.uiState.value.toString()

        assertEquals("ReviewUiState(redacted)", text)
        assertFalse(text.contains(ReviewFixtures.CUSTOMER_NAME))
        assertTrue(rig.logged.none { it.contains(ReviewFixtures.CUSTOMER_NAME) })
    }
}
