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
import com.neoterux.easyfact.core.log.LogSink
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.data.remote.ProbeFailure
import com.neoterux.easyfact.data.remote.ServerTimeResult
import com.neoterux.easyfact.data.remote.ServerTimeSource
import com.neoterux.easyfact.data.repository.BillingCutoffRepository
import com.neoterux.easyfact.data.repository.SetupAckRepository
import com.neoterux.easyfact.feature.issuer.awaitState
import com.neoterux.easyfact.feature.sequentials.domain.ActiveCounterState
import com.neoterux.easyfact.feature.sequentials.domain.CounterSnapshot
import com.neoterux.easyfact.feature.setup.domain.ClockCheck
import com.neoterux.easyfact.feature.setup.ui.ExpiryBannerUi
import com.neoterux.easyfact.feature.setup.ui.RowDetail
import com.neoterux.easyfact.feature.setup.ui.SetupHubUiState
import com.neoterux.easyfact.feature.setup.ui.SetupHubViewModel
import com.neoterux.easyfact.feature.setup.ui.SetupItem
import com.neoterux.easyfact.feature.vault.domain.CertificateSummary
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import com.neoterux.easyfact.feature.vault.domain.VaultState
import com.neoterux.easyfact.invoicing.billing.DefaultPeriod
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.CounterHealth
import com.neoterux.easyfact.invoicing.setup.CounterKey
import com.neoterux.easyfact.invoicing.setup.IssuerReadiness
import com.neoterux.easyfact.invoicing.setup.ItemState
import com.neoterux.easyfact.invoicing.setup.SelfDeclaredItem
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * What happens when the hub opens and when the user ticks a self-declared item (SETUP-15, SETUP-16, D-03, D-05):
 * the clock is measured and lost keys are looked for once per start, off the caller's thread; an offline phone
 * shows the clock as not checked and nothing more; ticks persist and never change whether invoices can be issued.
 * Synthetic facts throughout; the clock source is a fake, so no network is opened.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SetupHubViewModelTest {

    private val now: Instant = Instant.parse("2026-06-01T12:00:00Z")
    private val clock: Clock = Clock.fixed(now, ZoneOffset.UTC)
    private val ruc = SyntheticIdNumbers.privateRuc(15)
    private val key = CounterKey(Environment.TEST, CounterKey.FACTURA, "001", "001")

    private val created = mutableListOf<SetupHubViewModel>()
    private var database: AppDatabase? = null

    @Before
    fun setMain() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        created.forEach { it.viewModelScope.cancel() }
        database?.close()
        Dispatchers.resetMain()
    }

    /** Every required fact in order, so a test can tell what the clock or the ticks change. */
    private fun inOrder(
        clockCheck: ClockCheck? = null,
        ticked: kotlinx.coroutines.flow.Flow<Set<SelfDeclaredItem>> = flowOf(emptySet()),
        secondsValid: Long = 86_400L * 200,
    ) = readinessOver(
        issuerReadiness = flowOf(IssuerReadiness.Valid),
        issuerRuc = flowOf(ruc),
        vaultState = flowOf(
            VaultState.Ready(
                CertificateSummary("Test Holder", now.minusSeconds(86_400L * 30), now.plusSeconds(secondsValid), setOf(ruc)),
                ProtectionMode.DEVICE_CREDENTIAL,
            ),
        ),
        counter = flowOf(
            ActiveCounterState.Configured(key, CounterSnapshot(lastUsed = 9, maxIssued = 9, hasLedgerRows = true, health = CounterHealth.OK)),
        ),
        clockReading = clockCheck?.last ?: flowOf(com.neoterux.easyfact.invoicing.setup.ClockReadiness.NotChecked),
        ticked = ticked,
        clock = clock,
    )

    private fun source(result: ServerTimeResult, calls: AtomicInteger = AtomicInteger()) = ServerTimeSource {
        calls.incrementAndGet()
        result
    }

    private fun check(source: ServerTimeSource) = ClockCheck(flowOf(Environment.TEST), source)

    /** The thread's name without the suffix the coroutine debugger appends. */
    private fun threadName(): String = Thread.currentThread().name.substringBefore(" @")

    private fun SetupHubUiState.clockRow() = rows.single { it.item == SetupItem.CLOCK }

    // --- Opening the hub ----------------------------------------------------------------------------------

    @Test
    fun openingTheHubMeasuresTheClockAndLooksForALostKeyOncePerStartOffTheCallersThread() = runTest {
        val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "hub-io-test") }
        val io = executor.asCoroutineDispatcher()
        try {
            val clockThread = CompletableDeferred<String>()
            val keyThread = CompletableDeferred<String>()
            val clockCalls = AtomicInteger()
            val keyCalls = AtomicInteger()
            val vm = hubViewModelOver(
                inOrder().snapshot,
                clockCheck = { clockCalls.incrementAndGet(); clockThread.complete(threadName()) },
                keyHealth = { keyCalls.incrementAndGet(); keyThread.complete(threadName()) },
                io = io,
            ).also { created += it }
            val caller = threadName()

            vm.onStart()

            val seen = withContext(Dispatchers.Default) { withTimeout(5_000) { clockThread.await() to keyThread.await() } }
            assertEquals("hub-io-test", seen.first)
            assertEquals("hub-io-test", seen.second)
            assertNotEquals(caller, seen.first)
            assertEquals(1, clockCalls.get())
            assertEquals(1, keyCalls.get())
        } finally {
            io.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun eachStartMeasuresAgainAndNothingRunsBeforeTheInjectedDispatcherIsGivenTime() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        val clockCalls = AtomicInteger()
        val keyCalls = AtomicInteger()
        val vm = hubViewModelOver(
            inOrder().snapshot,
            clockCheck = { clockCalls.incrementAndGet() },
            keyHealth = { keyCalls.incrementAndGet() },
            io = io,
        ).also { created += it }

        vm.onStart()
        assertEquals("nothing may run on the caller before the dispatcher is given time", 0, clockCalls.get() + keyCalls.get())
        advanceUntilIdle()
        assertEquals(1, clockCalls.get())
        assertEquals(1, keyCalls.get())

        vm.onStart()
        advanceUntilIdle()
        assertEquals(2, clockCalls.get())
        assertEquals(2, keyCalls.get())
    }

    @Test
    fun aFailingKeySweepNeitherCrashesTheHubNorStopsTheClockCheckAndLogsNoCause() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        val logged = CopyOnWriteArrayList<String>()
        val clockCalls = AtomicInteger()
        val vm = hubViewModelOver(
            inOrder().snapshot,
            clockCheck = { clockCalls.incrementAndGet() },
            keyHealth = { error("secret-looking cause text") },
            io = io,
            logger = Logger(LogSink { _, tag, message -> logged += "$tag $message" }),
        ).also { created += it }

        vm.onStart()
        advanceUntilIdle()

        assertEquals(1, clockCalls.get())
        assertTrue("the failure was not logged: $logged", logged.isNotEmpty())
        assertTrue("the cause text reached the log: $logged", logged.none { it.contains("secret-looking") })
    }

    // --- The clock row ------------------------------------------------------------------------------------

    @Test
    fun anOfflinePhoneShowsTheClockAsNotCheckedAndIssuingIsUnaffected() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        val probe = check(source(ServerTimeResult.Unavailable(ProbeFailure.OFFLINE)))
        val vm = hubViewModelOver(inOrder(probe).snapshot, clockCheck = { probe.check() }, io = io).also { created += it }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        vm.onStart()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(ItemState.NOT_CHECKED, state.clockRow().state)
        assertEquals(R.string.readiness_word_unchecked, state.clockRow().status)
        assertTrue(state.canIssue)
        assertTrue(state.missing.isEmpty())
    }

    @Test
    fun aMeasuredClockWithinTwoMinutesShowsAsCorrect() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        val probe = check(source(ServerTimeResult.Measured(server = now, device = now.plusSeconds(60))))
        val vm = hubViewModelOver(inOrder(probe).snapshot, clockCheck = { probe.check() }, io = io).also { created += it }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        vm.onStart()
        advanceUntilIdle()

        assertEquals(ItemState.PASS, vm.uiState.value.clockRow().state)
        assertEquals(R.string.readiness_word_clock_ok, vm.uiState.value.clockRow().status)
    }

    @Test
    fun whileTheProbeRunsTheClockRowSaysSoAndThenShowsTheAnswer() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        val gate = CompletableDeferred<Unit>()
        val vm = hubViewModelOver(inOrder().snapshot, clockCheck = { gate.await() }, io = io).also { created += it }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        vm.onStart()
        advanceUntilIdle()
        assertEquals(R.string.readiness_word_clock_checking, vm.uiState.value.clockRow().status)

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(R.string.readiness_word_unchecked, vm.uiState.value.clockRow().status)
    }

    // --- Self-declared ticks ------------------------------------------------------------------------------

    private fun ackRepository(): SetupAckRepository {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build().also { database = it }
        return SetupAckRepository(db.setupAckDao(), clock)
    }

    private fun hubOver(acks: SetupAckRepository) = hubViewModelOver(
        inOrder(ticked = acks.observeTicked()).snapshot,
        setTicked = acks::setTicked,
    ).also { created += it }

    @Test
    fun aTickPersistsAcrossANewStateHolderAndLeavesIssuingUnchanged() = runTest {
        val acks = ackRepository()
        val first = hubOver(acks)
        val before = first.uiState.awaitState { it.environment != null }

        first.onTick(SelfDeclaredItem.RUC_ACTIVE, true)
        val after = first.uiState.awaitState { state -> state.selfDeclared.any { it.item == SelfDeclaredItem.RUC_ACTIVE && it.ticked } }
        val reopened = hubOver(acks).uiState.awaitState { state -> state.selfDeclared.any { it.ticked } }

        assertTrue(before.canIssue)
        assertEquals(before.canIssue, after.canIssue)
        assertEquals(before.rows, after.rows)
        assertEquals(listOf(SelfDeclaredItem.RUC_ACTIVE), reopened.selfDeclared.filter { it.ticked }.map { it.item })
    }

    @Test
    fun untickingRemovesTheTick() = runTest {
        val acks = ackRepository()
        val vm = hubOver(acks)
        vm.uiState.awaitState { it.environment != null }
        vm.onTick(SelfDeclaredItem.CERTIFICATE_IS_FILE, true)
        vm.uiState.awaitState { state -> state.selfDeclared.any { it.ticked } }

        vm.onTick(SelfDeclaredItem.CERTIFICATE_IS_FILE, false)
        val state = vm.uiState.awaitState { state -> state.selfDeclared.none { it.ticked } }

        assertFalse(state.selfDeclared.any { it.ticked })
        assertTrue(state.canIssue)
    }

    @Test
    fun everySelfDeclaredRowHasItsOwnLabelAndTheSectionSaysTheyAreTheUsersOwnConfirmation() = runTest {
        val vm = hubViewModelOver(inOrder().snapshot).also { created += it }
        val state = vm.uiState.awaitState { it.environment != null }

        assertEquals(SelfDeclaredItem.entries, state.selfDeclared.map { it.item })
        assertEquals(6, state.selfDeclared.map { it.label }.toSet().size)
        val strings = File("src/main/res/values/strings_readiness.xml").readText()
        val intro = Regex("""<string name="readiness_self_declared_intro">([^<]*)</string>""").find(strings)?.groupValues?.get(1).orEmpty()
        assertTrue("the intro must say the marks are the user's own: $intro", intro.contains("suyas"))
        assertTrue("the intro must say the app does not verify them: $intro", intro.contains("no las comprueba"))
        assertTrue("the intro must say they do not change issuing: $intro", intro.contains("no cambian si puede emitir"))
    }

    // --- The Preferencias row's cutoff day (D-02, PC-16) --------------------------------------------------------

    private fun cutoffRepository(): BillingCutoffRepository {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build().also { database = it }
        return BillingCutoffRepository(db, clock)
    }

    @Test
    fun theCutoffDayIsTenByDefaultAndTheSavedDayAfterItIsSaved() = runTest {
        val cutoff = cutoffRepository()
        val vm = hubViewModelOver(inOrder().snapshot, cutoffDays = cutoff.observeCutoffDay()).also { created += it }

        val before = vm.uiState.awaitState { it.environment != null }
        cutoff.setCutoffDay(15)
        val after = vm.uiState.awaitState { it.cutoffDay == 15 }

        assertEquals(DefaultPeriod.DEFAULT_CUTOFF_DAY, before.cutoffDay)
        assertEquals(15, after.cutoffDay)
    }

    @Test
    fun theCutoffDayNeverChangesTheReadinessVerdictOrTheRows() = runTest {
        val cutoff = cutoffRepository()
        val vm = hubViewModelOver(inOrder().snapshot, cutoffDays = cutoff.observeCutoffDay()).also { created += it }
        val before = vm.uiState.awaitState { it.environment != null }

        cutoff.setCutoffDay(28)
        val after = vm.uiState.awaitState { it.cutoffDay == 28 }

        assertTrue(before.canIssue)
        assertEquals(before.canIssue, after.canIssue)
        assertEquals(before.missing, after.missing)
        assertEquals(before.rows, after.rows)
        assertEquals(before.selfDeclared, after.selfDeclared)
        assertEquals(before.expiry, after.expiry)
    }

    @Test
    fun aFailingCutoffReadShowsTheDefaultAndKeepsTheReadinessReport() = runTest {
        val vm = hubViewModelOver(inOrder().snapshot, cutoffDays = kotlinx.coroutines.flow.flow { error("storage unavailable") })
            .also { created += it }

        val state = vm.uiState.awaitState { it.environment != null }

        assertEquals(DefaultPeriod.DEFAULT_CUTOFF_DAY, state.cutoffDay)
        assertTrue(state.canIssue)
    }

    // --- The in-app expiry banner (SETUP-09, D-16) ------------------------------------------------------------

    private suspend fun hubWithCertificateValidFor(secondsValid: Long): SetupHubUiState =
        hubViewModelOver(inOrder(secondsValid = secondsValid).snapshot).also { created += it }.uiState.awaitState { it.environment != null }

    private fun days(count: Long): Long = 86_400L * count

    @Test
    fun aCertificateFortyFiveDaysFromExpiryShowsTheBannerAtTier60WithItsDaysLeftAndStillCanIssue() = runTest {
        val state = hubWithCertificateValidFor(days(45))

        assertEquals(ExpiryBannerUi(daysLeft = 45, tier = 60), state.expiry)
        assertTrue(state.canIssue)
    }

    @Test
    fun aCertificateSixtyOneDaysFromExpiryShowsNoBanner() = runTest {
        assertNull(hubWithCertificateValidFor(days(61)).expiry)
        assertNull(hubWithCertificateValidFor(days(200)).expiry)
    }

    @Test
    fun aCertificateSevenDaysFromExpiryShowsTier7() = runTest {
        assertEquals(ExpiryBannerUi(daysLeft = 7, tier = 7), hubWithCertificateValidFor(days(7)).expiry)
    }

    @Test
    fun eachTierStartsAtItsOwnDayAndTheLastDayStillReadsTier7() = runTest {
        // Tiers are 60, 30, 14 and 7 days; a certificate that ends later today has 0 days left and is still valid.
        val expectedTiers = mapOf(60L to 60, 31L to 60, 30L to 30, 15L to 30, 14L to 14, 8L to 14, 7L to 7, 1L to 7)
        for ((daysLeft, tier) in expectedTiers) {
            assertEquals("$daysLeft days left", ExpiryBannerUi(daysLeft, tier), hubWithCertificateValidFor(days(daysLeft)).expiry)
        }
        assertEquals(ExpiryBannerUi(daysLeft = 0, tier = 7), hubWithCertificateValidFor(12 * 3_600L).expiry)
    }

    @Test
    fun anExpiredCertificateShowsNoBannerButTheCertificateRowFailsWithTheExpiredReason() = runTest {
        val state = hubWithCertificateValidFor(-days(1))

        assertNull(state.expiry)
        val row = state.rows.single { it.item == SetupItem.CERTIFICATE }
        assertEquals(ItemState.FAIL, row.state)
        assertEquals(R.string.certificate_status_expired, row.status)
        assertEquals(RowDetail.Text(R.string.readiness_detail_certificate_expired), row.detail)
        assertFalse(state.canIssue)
    }
}
