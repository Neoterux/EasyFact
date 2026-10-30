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
import com.neoterux.easyfact.data.remote.ProbeFailure
import com.neoterux.easyfact.data.remote.ServerTimeResult
import com.neoterux.easyfact.data.repository.EnvironmentRepository
import com.neoterux.easyfact.data.repository.IssuerRepository
import com.neoterux.easyfact.data.repository.SetupAckRepository
import com.neoterux.easyfact.feature.sequentials.domain.ActiveCounter
import com.neoterux.easyfact.feature.sequentials.domain.ActiveCounterState
import com.neoterux.easyfact.feature.sequentials.domain.CounterConsistency
import com.neoterux.easyfact.feature.sequentials.domain.CounterSetup
import com.neoterux.easyfact.feature.sequentials.domain.CounterSnapshot
import com.neoterux.easyfact.feature.setup.domain.ClockCheck
import com.neoterux.easyfact.feature.setup.domain.ReadinessUseCase
import com.neoterux.easyfact.feature.setup.ui.RowDetail
import com.neoterux.easyfact.feature.setup.ui.SetupHubUiState
import com.neoterux.easyfact.feature.setup.ui.SetupItem
import com.neoterux.easyfact.feature.setup.ui.SetupRowUi
import com.neoterux.easyfact.feature.vault.VaultRig
import com.neoterux.easyfact.feature.vault.domain.CertificateSummary
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import com.neoterux.easyfact.feature.vault.domain.VaultState
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.ClockReadiness
import com.neoterux.easyfact.invoicing.setup.CounterHealth
import com.neoterux.easyfact.invoicing.setup.CounterKey
import com.neoterux.easyfact.invoicing.setup.IssuerReadiness
import com.neoterux.easyfact.invoicing.setup.ItemState
import com.neoterux.easyfact.invoicing.setup.ReadinessItemId
import com.neoterux.easyfact.invoicing.setup.ReadinessReason
import com.neoterux.easyfact.invoicing.setup.SelfDeclaredItem
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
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
 * Tracer (SETUP-15, D-01, D-02): stored setup facts reach one readiness report, and the hub renders exactly that
 * report. The facts are driven as flows, except the first test, which runs the real repositories over a real
 * in-memory Room database. Everything is synthetic: the RUCs are minted at run time from a placeholder base.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReadinessUseCaseTracerTest {

    private val now: Instant = Instant.parse("2026-06-01T12:00:00Z")
    private val clock: Clock = Clock.fixed(now, ZoneOffset.UTC)
    private val ruc = SyntheticIdNumbers.privateRuc(13)
    private val otherRuc = SyntheticIdNumbers.privateRuc(14)
    private val key = CounterKey(Environment.TEST, CounterKey.FACTURA, "001", "001")

    private val created = mutableListOf<com.neoterux.easyfact.feature.setup.ui.SetupHubViewModel>()
    private var rig: VaultRig? = null
    private var database: AppDatabase? = null

    @Before
    fun setMain() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        created.forEach { it.viewModelScope.cancel() }
        rig?.close()
        database?.close()
        Dispatchers.resetMain()
    }

    private fun summary(rucs: Set<String>, daysValid: Long = 200) = CertificateSummary(
        holderName = "Test Holder",
        notBefore = now.minusSeconds(86_400L * 30),
        notAfter = now.plusSeconds(86_400L * daysValid),
        rucCandidates = rucs,
    )

    private fun configured(health: CounterHealth = CounterHealth.OK) = ActiveCounterState.Configured(
        key,
        CounterSnapshot(lastUsed = 123, maxIssued = 123, hasLedgerRows = true, health = health),
    )

    private fun everythingInOrder(certificateRucs: Set<String>): ReadinessUseCase = readinessOver(
        issuerReadiness = flowOf(IssuerReadiness.Valid),
        issuerRuc = flowOf(ruc),
        vaultState = flowOf(VaultState.Ready(summary(certificateRucs), ProtectionMode.DEVICE_CREDENTIAL)),
        counter = flowOf(configured()),
        clockReading = flowOf(ClockReadiness.Measured(server = now, device = now.plusSeconds(90))),
        ticked = flowOf(SelfDeclaredItem.entries.toSet()),
        clock = clock,
    )

    private suspend fun hubOf(useCase: ReadinessUseCase): SetupHubUiState {
        val viewModel = hubViewModelOver(useCase.snapshot).also { created += it }
        return viewModel.uiState.first { it.environment != null }
    }

    private fun SetupHubUiState.row(item: SetupItem): SetupRowUi = rows.single { it.item == item }

    @Test
    fun aFreshInstallCannotIssueAndTheHubShowsWhatIsMissing() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build().also { database = it }
        val issuers = IssuerRepository(db.issuerProfileDao(), clock)
        val environments = EnvironmentRepository(db.appSettingsDao())
        val counters = CounterSetup(db, clock)
        val useCase = ReadinessUseCase(
            issuers,
            VaultRig().also { rig = it }.vault,
            ActiveCounter(environments, issuers),
            counters,
            CounterConsistency(db),
            environments,
            ClockCheck(flowOf(Environment.TEST)) { ServerTimeResult.Unavailable(ProbeFailure.OFFLINE) },
            SetupAckRepository(db.setupAckDao(), clock),
            clock,
        )

        val snapshot = useCase.snapshot.first()
        val hub = hubOf(useCase)

        assertFalse(snapshot.report.canIssue)
        assertFalse(hub.canIssue)
        assertEquals(listOf(SetupItem.ISSUER, SetupItem.CERTIFICATE, SetupItem.SEQUENTIALS, SetupItem.ENVIRONMENT, SetupItem.CLOCK), hub.rows.map { it.item })
        assertEquals(listOf(ItemState.FAIL, ItemState.FAIL, ItemState.FAIL, ItemState.PASS, ItemState.NOT_CHECKED), hub.rows.map { it.state })
        assertEquals(R.string.issuer_status_incomplete, hub.row(SetupItem.ISSUER).status)
        assertEquals(R.string.certificate_status_none, hub.row(SetupItem.CERTIFICATE).status)
        assertEquals(R.string.sequentials_status_needs_issuer, hub.row(SetupItem.SEQUENTIALS).status)
        assertEquals(SetupItem.ISSUER, hub.row(SetupItem.SEQUENTIALS).destination)
        assertEquals(R.string.environment_test, hub.row(SetupItem.ENVIRONMENT).status)
        assertNull(hub.row(SetupItem.CLOCK).destination)
        assertEquals(listOf(R.string.setup_row_issuer, R.string.setup_row_certificate, R.string.setup_row_sequentials), hub.missing)
        assertEquals(SelfDeclaredItem.entries, hub.selfDeclared.map { it.item })
        assertTrue(hub.selfDeclared.none { it.ticked })
    }

    @Test
    fun withEverythingInOrderTheReportCanIssueAndEveryRowPasses() = runTest {
        val useCase = everythingInOrder(certificateRucs = setOf(ruc))

        val snapshot = useCase.snapshot.first()
        val hub = hubOf(useCase)

        assertTrue(snapshot.report.canIssue)
        assertTrue(hub.canIssue)
        assertTrue(hub.missing.isEmpty())
        assertEquals(List(5) { ItemState.PASS }, hub.rows.map { it.state })
        assertEquals(RowDetail.Text(R.string.sequentials_status_next, listOf("001-001-000000124")), hub.row(SetupItem.SEQUENTIALS).detail)
        assertEquals(RowDetail.Dated(R.string.readiness_detail_certificate_valid, now.plusSeconds(86_400L * 200)), hub.row(SetupItem.CERTIFICATE).detail)
        assertTrue(hub.selfDeclared.all { it.ticked })
    }

    @Test
    fun aCertificateForAnotherRucFailsTheCertificateRowAndBlocksIssuing() = runTest {
        val useCase = everythingInOrder(certificateRucs = setOf(otherRuc))

        val snapshot = useCase.snapshot.first()
        val hub = hubOf(useCase)

        val rucItem = snapshot.report.items.single { it.id == ReadinessItemId.CERTIFICATE_RUC }
        assertEquals(ItemState.FAIL, rucItem.state)
        assertEquals(ReadinessReason.CERTIFICATE_RUC_MISMATCH, rucItem.reason)
        assertFalse(snapshot.report.canIssue)
        assertFalse(hub.canIssue)
        assertEquals(ItemState.FAIL, hub.row(SetupItem.CERTIFICATE).state)
        assertEquals(R.string.readiness_word_ruc_mismatch, hub.row(SetupItem.CERTIFICATE).status)
        assertEquals(listOf(R.string.setup_row_certificate), hub.missing)
    }
}
