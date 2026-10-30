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

package com.neoterux.easyfact.feature.setup.ui

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neoterux.easyfact.R
import com.neoterux.easyfact.data.repository.EnvironmentRepository
import com.neoterux.easyfact.data.repository.IssuerRepository
import com.neoterux.easyfact.feature.sequentials.domain.ActiveCounter
import com.neoterux.easyfact.feature.sequentials.domain.ActiveCounterState
import com.neoterux.easyfact.feature.sequentials.domain.CounterConsistency
import com.neoterux.easyfact.feature.sequentials.domain.CounterSetup
import com.neoterux.easyfact.feature.sequentials.domain.CounterStatus
import com.neoterux.easyfact.feature.vault.domain.CertificateVault
import com.neoterux.easyfact.feature.vault.domain.VaultState
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.CounterHealth
import com.neoterux.easyfact.invoicing.setup.CounterKey
import com.neoterux.easyfact.invoicing.setup.ExpiryReminder
import com.neoterux.easyfact.invoicing.setup.ExpiryState
import com.neoterux.easyfact.invoicing.setup.IssuerReadiness
import com.neoterux.easyfact.invoicing.setup.SequentialRules
import com.neoterux.easyfact.shared.environment.EnvironmentLabels
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

/** The rows of the setup hub (D-01). */
enum class SetupItem { ISSUER, CERTIFICATE, SEQUENTIALS, ENVIRONMENT }

/** The counter a row asks to be reviewed, and the highest number known for it (the largest in its ledger). */
data class CounterReview(val key: CounterKey, val highestKnown: Long)

/**
 * One row of the setup hub: what it is, its title, its status text and whether it passes.
 * [passed] is `null` while the row has nothing to judge. [statusArgs] fill the placeholders of [status], for a
 * status that names a value, such as the next sequential. [review] is set only on a row whose counter is in
 * discrepancy: tapping the row then opens the confirmation for that counter instead of the row's own screen.
 */
data class SetupRowUi(
    val item: SetupItem,
    @StringRes val title: Int,
    @StringRes val status: Int,
    val passed: Boolean?,
    val statusArgs: List<String> = emptyList(),
    val review: CounterReview? = null,
)

/** The setup hub's state. [environment] is `null` until the repository has answered. */
data class SetupHubUiState(
    val environment: Environment? = null,
    val rows: List<SetupRowUi> = emptyList(),
)

/**
 * State holder of the setup hub. The environment row follows the repository's flow, so a change emitted
 * there reaches the screen without recreating it.
 *
 * The primary constructor takes the flow itself so a test can drive it; Hilt uses the secondary one.
 */
@HiltViewModel
class SetupHubViewModel internal constructor(
    activeEnvironment: Flow<Environment>,
    issuerReadiness: Flow<IssuerReadiness>,
    vaultState: Flow<VaultState> = flowOf(VaultState.Empty),
    clock: Clock = Clock.systemUTC(),
    counter: Flow<ActiveCounterState> = flowOf(ActiveCounterState.NoIssuer),
    consistency: Flow<List<CounterStatus>> = flowOf(emptyList()),
) : ViewModel() {

    @Inject
    constructor(
        environmentRepository: EnvironmentRepository,
        issuerRepository: IssuerRepository,
        vault: CertificateVault,
        clock: Clock,
        activeCounter: ActiveCounter,
        counterSetup: CounterSetup,
        counterConsistency: CounterConsistency,
    ) : this(
        environmentRepository.activeEnvironment,
        issuerRepository.observeReadiness(),
        vault.state,
        clock,
        activeCounter.observe(counterSetup),
        counterConsistency.report,
    )

    val uiState: StateFlow<SetupHubUiState> = combine(
        activeEnvironment,
        issuerReadiness,
        vaultState,
        counter,
        consistency,
    ) { environment, issuer, stored, activeCounter, report ->
        val certificate = certificateRow(stored, clock)
        val sequentials = sequentialsRow(activeCounter, report)
        SetupHubUiState(
            environment = environment,
            rows = listOf(
                SetupRowUi(
                    item = SetupItem.ISSUER,
                    title = R.string.setup_row_issuer,
                    status = issuerStatus(issuer),
                    passed = issuer is IssuerReadiness.Valid,
                ),
                SetupRowUi(
                    item = SetupItem.CERTIFICATE,
                    title = R.string.setup_row_certificate,
                    status = certificate.status,
                    passed = certificate.passed,
                ),
                SetupRowUi(
                    item = SetupItem.SEQUENTIALS,
                    title = R.string.setup_row_sequentials,
                    status = sequentials.status,
                    passed = sequentials.passed,
                    statusArgs = sequentials.statusArgs,
                    review = sequentials.review,
                ),
                SetupRowUi(
                    item = SetupItem.ENVIRONMENT,
                    title = R.string.setup_row_environment,
                    status = EnvironmentLabels.name(environment),
                    passed = true,
                ),
            ),
        )
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SetupHubUiState())

    /** The certificate row's word and verdict, from the stored certificate judged against [clock] when the vault last changed. */
    private fun certificateRow(stored: VaultState, clock: Clock): CertificateRow = when (stored) {
        VaultState.Empty -> CertificateRow(R.string.certificate_status_none, passed = false)
        is VaultState.NeedsReentry -> CertificateRow(R.string.certificate_status_needs_password, passed = false)
        is VaultState.Ready -> when (ExpiryReminder.evaluate(stored.summary.notBefore, stored.summary.notAfter, clock)) {
            is ExpiryState.Valid -> CertificateRow(R.string.certificate_status_ready, passed = true)
            ExpiryState.Expired -> CertificateRow(R.string.certificate_status_expired, passed = false)
            ExpiryState.NotYetValid -> CertificateRow(R.string.certificate_status_not_yet_valid, passed = false)
        }
    }

    private class CertificateRow(@StringRes val status: Int, val passed: Boolean)

    /**
     * The sequentials row's word and verdict. It passes only for a configured counter in healthy state; a counter
     * that is ahead of its ledger without an acknowledgement, behind it, or used up asks to be reviewed instead of
     * showing a next number the user could not rely on.
     *
     * Only a counter behind its ledger (DISCREPANCY) carries a [CounterReview], so tapping the row opens the
     * confirmation for that counter with the highest number known for it (D-22, D-23). A gap or a used-up counter
     * keeps opening the sequentials screen, where the number can be set. The row speaks only for the active counter:
     * another counter's discrepancy never changes it.
     *
     * The startup check's [report] is read for the active counter, but only while it still describes what is stored:
     * the sequentials screen can raise a counter without running the check again, and a finding about an older value
     * must not keep a corrected counter blocked on the hub. Without a matching finding the live snapshot decides.
     */
    private fun sequentialsRow(state: ActiveCounterState, report: List<CounterStatus>): SequentialsRow = when (state) {
        ActiveCounterState.NoIssuer -> SequentialsRow(R.string.sequentials_status_needs_issuer, passed = false)
        is ActiveCounterState.NotConfigured -> SequentialsRow(R.string.sequentials_status_not_configured, passed = false)
        is ActiveCounterState.Configured -> {
            val snapshot = state.snapshot
            val finding = report.firstOrNull {
                it.key == state.key && it.lastUsed == snapshot.lastUsed && it.maxIssued == snapshot.maxIssued
            }
            when (finding?.health ?: snapshot.health) {
                CounterHealth.OK -> SequentialsRow(
                    status = R.string.sequentials_status_next,
                    passed = true,
                    statusArgs = listOf(
                        SequentialRules.preview(state.key.establishment, state.key.emissionPoint, snapshot.lastUsed + 1),
                    ),
                )
                CounterHealth.DISCREPANCY -> SequentialsRow(
                    status = R.string.sequentials_status_review,
                    passed = false,
                    review = CounterReview(state.key, highestKnown = snapshot.maxIssued),
                )
                CounterHealth.GAP, CounterHealth.EXHAUSTED -> SequentialsRow(R.string.sequentials_status_review, passed = false)
            }
        }
    }

    private class SequentialsRow(
        @StringRes val status: Int,
        val passed: Boolean,
        val statusArgs: List<String> = emptyList(),
        val review: CounterReview? = null,
    )

    @StringRes
    private fun issuerStatus(readiness: IssuerReadiness): Int = when (readiness) {
        IssuerReadiness.NotConfigured -> R.string.issuer_status_incomplete
        is IssuerReadiness.Invalid -> R.string.issuer_status_review
        IssuerReadiness.Valid -> R.string.issuer_status_complete
    }
}
