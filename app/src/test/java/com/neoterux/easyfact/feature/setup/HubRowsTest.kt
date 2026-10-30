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

import com.neoterux.easyfact.R
import com.neoterux.easyfact.feature.sequentials.domain.ActiveCounterState
import com.neoterux.easyfact.feature.sequentials.domain.CounterSnapshot
import com.neoterux.easyfact.feature.setup.domain.CounterReview
import com.neoterux.easyfact.feature.setup.domain.ReadinessUseCase
import com.neoterux.easyfact.feature.setup.ui.HubRows
import com.neoterux.easyfact.feature.setup.ui.RowDetail
import com.neoterux.easyfact.feature.setup.ui.SetupHubUiState
import com.neoterux.easyfact.feature.setup.ui.SetupItem
import com.neoterux.easyfact.feature.setup.ui.SetupRowUi
import com.neoterux.easyfact.feature.vault.domain.CertificateSummary
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import com.neoterux.easyfact.feature.vault.domain.VaultState
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.ClockReadiness
import com.neoterux.easyfact.invoicing.setup.CounterHealth
import com.neoterux.easyfact.invoicing.setup.CounterKey
import com.neoterux.easyfact.invoicing.setup.IssuerReadiness
import com.neoterux.easyfact.invoicing.setup.ItemState
import com.neoterux.easyfact.invoicing.setup.SelfDeclaredItem
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How the readiness report becomes the five rows of the hub (04-UI-SPEC S1): one state per row, taken from the
 * report only, with the word and detail that say what is wrong and what to do. Synthetic facts throughout.
 */
class HubRowsTest {

    private val now: Instant = Instant.parse("2026-06-01T12:00:00Z")
    private val clock: Clock = Clock.fixed(now, ZoneOffset.UTC)
    private val ruc = SyntheticIdNumbers.privateRuc(13)
    private val key = CounterKey(Environment.TEST, CounterKey.FACTURA, "001", "002")

    private fun certificate(daysValid: Long, daysSinceStart: Long = 30) = VaultState.Ready(
        CertificateSummary("Test Holder", now.minusSeconds(86_400L * daysSinceStart), now.plusSeconds(86_400L * daysValid), setOf(ruc)),
        ProtectionMode.DEVICE_CREDENTIAL,
    )

    private fun counter(health: CounterHealth, lastUsed: Long = 9, maxIssued: Long = 9) =
        ActiveCounterState.Configured(key, CounterSnapshot(lastUsed, maxIssued, hasLedgerRows = maxIssued > 0, health = health))

    /** Everything in order unless a test overrides one fact. */
    private fun useCase(
        vault: VaultState = certificate(daysValid = 200),
        counter: ActiveCounterState = counter(CounterHealth.OK),
        clockReading: ClockReadiness = ClockReadiness.Measured(now, now),
        ticked: Set<SelfDeclaredItem> = SelfDeclaredItem.entries.toSet(),
    ): ReadinessUseCase = readinessOver(
        issuerReadiness = flowOf(IssuerReadiness.Valid),
        issuerRuc = flowOf(ruc),
        vaultState = flowOf(vault),
        counter = flowOf(counter),
        clockReading = flowOf(clockReading),
        ticked = flowOf(ticked),
        clock = clock,
    )

    private suspend fun hub(useCase: ReadinessUseCase, clockChecking: Boolean = false): SetupHubUiState =
        HubRows.build(useCase.snapshot.first(), clockChecking)

    private fun SetupHubUiState.row(item: SetupItem): SetupRowUi = rows.single { it.item == item }

    // --- Certificate -------------------------------------------------------------------------------------

    @Test
    fun aCertificateInItsLastSixtyDaysWarnsWithTheDaysLeftAndStillCanIssue() = runTest {
        val state = hub(useCase(vault = certificate(daysValid = 40)))

        val row = state.row(SetupItem.CERTIFICATE)
        assertEquals(ItemState.WARN, row.state)
        assertEquals(R.string.readiness_word_expiring, row.status)
        assertEquals(RowDetail.Count(R.plurals.readiness_detail_certificate_expiring, 40), row.detail)
        assertTrue(state.canIssue)
        assertTrue(state.missing.isEmpty())
    }

    @Test
    fun anExpiredCertificateFailsTheRowWithAPlainReasonAndBlocksIssuing() = runTest {
        val state = hub(useCase(vault = certificate(daysValid = -1)))

        val row = state.row(SetupItem.CERTIFICATE)
        assertEquals(ItemState.FAIL, row.state)
        assertEquals(R.string.certificate_status_expired, row.status)
        assertEquals(RowDetail.Text(R.string.readiness_detail_certificate_expired), row.detail)
        assertFalse(state.canIssue)
        assertEquals(listOf(R.string.setup_row_certificate), state.missing)
    }

    @Test
    fun aCertificateThatIsNotYetValidFailsTheRow() = runTest {
        val state = hub(useCase(vault = certificate(daysValid = 400, daysSinceStart = -5)))

        val row = state.row(SetupItem.CERTIFICATE)
        assertEquals(ItemState.FAIL, row.state)
        assertEquals(R.string.certificate_status_not_yet_valid, row.status)
        assertEquals(RowDetail.Text(R.string.readiness_detail_certificate_not_yet_valid), row.detail)
        assertFalse(state.canIssue)
    }

    @Test
    fun aKeyNeedingThePasswordAgainFailsTheRowAndBlocksIssuing() = runTest {
        val needsReentry = VaultState.NeedsReentry(CertificateSummary("Test Holder", now.minusSeconds(1_000), now.plusSeconds(1_000_000), setOf(ruc)))

        val state = hub(useCase(vault = needsReentry))

        val row = state.row(SetupItem.CERTIFICATE)
        assertEquals(ItemState.FAIL, row.state)
        assertEquals(R.string.certificate_status_needs_password, row.status)
        assertEquals(RowDetail.Text(R.string.readiness_detail_certificate_needs_password), row.detail)
        assertFalse(state.canIssue)
    }

    // --- Numbering ---------------------------------------------------------------------------------------

    @Test
    fun aCounterInDiscrepancyFailsItsRowAndCarriesTheReview() = runTest {
        val state = hub(useCase(counter = counter(CounterHealth.DISCREPANCY, lastUsed = 5, maxIssued = 10)))

        val row = state.row(SetupItem.SEQUENTIALS)
        assertEquals(ItemState.FAIL, row.state)
        assertEquals(R.string.sequentials_status_review, row.status)
        assertEquals(RowDetail.Text(R.string.readiness_detail_sequential_discrepancy), row.detail)
        assertEquals(CounterReview(key, highestKnown = 10), row.review)
        assertFalse(state.canIssue)
        assertEquals(listOf(R.string.setup_row_sequentials), state.missing)
    }

    @Test
    fun aGapOnlyWarnsAndDoesNotBlockIssuing() = runTest {
        val state = hub(useCase(counter = counter(CounterHealth.GAP, lastUsed = 8, maxIssued = 5)))

        val row = state.row(SetupItem.SEQUENTIALS)
        assertEquals(ItemState.WARN, row.state)
        assertEquals(R.string.sequentials_status_review, row.status)
        assertEquals(RowDetail.Text(R.string.readiness_detail_sequential_gap), row.detail)
        assertNull(row.review)
        assertTrue(state.canIssue)
    }

    @Test
    fun aUsedUpCounterFailsItsRowWithoutAReview() = runTest {
        val state = hub(useCase(counter = counter(CounterHealth.EXHAUSTED, lastUsed = 999_999_999, maxIssued = 999_999_999)))

        val row = state.row(SetupItem.SEQUENTIALS)
        assertEquals(ItemState.FAIL, row.state)
        assertEquals(RowDetail.Text(R.string.readiness_detail_sequential_exhausted), row.detail)
        assertNull(row.review)
        assertFalse(state.canIssue)
    }

    @Test
    fun aCounterNeverConfiguredFailsItsRowAndOpensTheSequentialsScreen() = runTest {
        val state = hub(useCase(counter = ActiveCounterState.NotConfigured(key)))

        val row = state.row(SetupItem.SEQUENTIALS)
        assertEquals(ItemState.FAIL, row.state)
        assertEquals(R.string.sequentials_status_not_configured, row.status)
        assertEquals(RowDetail.Text(R.string.readiness_detail_sequential_not_configured), row.detail)
        assertEquals(SetupItem.SEQUENTIALS, row.destination)
    }

    // --- Clock -------------------------------------------------------------------------------------------

    @Test
    fun aSkewedClockWarnsWithTheMinutesAndNeverBlocks() = runTest {
        val state = hub(useCase(clockReading = ClockReadiness.Measured(server = now, device = now.plusSeconds(142))))

        val row = state.row(SetupItem.CLOCK)
        assertEquals(ItemState.WARN, row.state)
        assertEquals(R.string.readiness_word_clock_review, row.status)
        assertEquals(RowDetail.Text(R.string.readiness_detail_clock_skewed, listOf("2")), row.detail)
        assertNull(row.destination)
        assertTrue(state.canIssue)
    }

    @Test
    fun aClockThatWasNotCheckedIsAWarningWordAndNeverABlock() = runTest {
        val state = hub(useCase(clockReading = ClockReadiness.NotChecked))

        val row = state.row(SetupItem.CLOCK)
        assertEquals(ItemState.NOT_CHECKED, row.state)
        assertEquals(R.string.readiness_word_unchecked, row.status)
        assertEquals(RowDetail.Text(R.string.readiness_detail_clock_not_checked), row.detail)
        assertTrue(state.canIssue)
        assertTrue(state.missing.isEmpty())
    }

    @Test
    fun whileTheClockIsBeingCheckedTheRowSaysSoWithNoDetail() = runTest {
        val state = hub(useCase(clockReading = ClockReadiness.NotChecked), clockChecking = true)

        val row = state.row(SetupItem.CLOCK)
        assertEquals(ItemState.NOT_CHECKED, row.state)
        assertEquals(R.string.readiness_word_clock_checking, row.status)
        assertNull(row.detail)
    }

    @Test
    fun theSkewIsShownInWholeMinutesRoundedToTheNearest() {
        assertEquals(2L, HubRows.skewMinutes(121))
        assertEquals(2L, HubRows.skewMinutes(149))
        assertEquals(3L, HubRows.skewMinutes(150))
        assertEquals(3L, HubRows.skewMinutes(180))
        assertEquals(60L, HubRows.skewMinutes(3_600))
    }

    // --- Self-declared ----------------------------------------------------------------------------------

    @Test
    fun tickingEveryItemOrNoneNeverChangesWhetherInvoicesCanBeIssued() = runTest {
        val allTicked = hub(useCase(ticked = SelfDeclaredItem.entries.toSet()))
        val noneTicked = hub(useCase(ticked = emptySet()))

        assertTrue(allTicked.canIssue)
        assertTrue(noneTicked.canIssue)
        assertTrue(allTicked.selfDeclared.all { it.ticked })
        assertTrue(noneTicked.selfDeclared.none { it.ticked })
        assertEquals(allTicked.rows, noneTicked.rows)
    }
}
