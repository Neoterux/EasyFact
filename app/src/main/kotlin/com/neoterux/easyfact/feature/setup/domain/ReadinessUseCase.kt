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

package com.neoterux.easyfact.feature.setup.domain

import com.neoterux.easyfact.data.repository.EnvironmentRepository
import com.neoterux.easyfact.data.repository.IssuerRepository
import com.neoterux.easyfact.data.repository.SetupAckRepository
import com.neoterux.easyfact.feature.sequentials.domain.ActiveCounter
import com.neoterux.easyfact.feature.sequentials.domain.ActiveCounterState
import com.neoterux.easyfact.feature.sequentials.domain.CounterConsistency
import com.neoterux.easyfact.feature.sequentials.domain.CounterSetup
import com.neoterux.easyfact.feature.sequentials.domain.CounterStatus
import com.neoterux.easyfact.feature.vault.domain.CertificateVault
import com.neoterux.easyfact.feature.vault.domain.VaultState
import com.neoterux.easyfact.invoicing.certificate.RucInCertificate
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.CertificateReadiness
import com.neoterux.easyfact.invoicing.setup.ClockReadiness
import com.neoterux.easyfact.invoicing.setup.CounterHealth
import com.neoterux.easyfact.invoicing.setup.CounterKey
import com.neoterux.easyfact.invoicing.setup.CounterReadiness
import com.neoterux.easyfact.invoicing.setup.IssuerReadiness
import com.neoterux.easyfact.invoicing.setup.ReadinessEvaluator
import com.neoterux.easyfact.invoicing.setup.ReadinessInputs
import com.neoterux.easyfact.invoicing.setup.ReadinessReport
import com.neoterux.easyfact.invoicing.setup.SelfDeclaredItem
import com.neoterux.easyfact.invoicing.setup.SequentialRules
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** The counter a hub row asks to be reviewed, and the highest number known for it (the largest in its ledger). */
data class CounterReview(val key: CounterKey, val highestKnown: Long)

/**
 * The readiness [report] together with the few facts a row's detail line names but the report does not carry: the
 * certificate's last day, the next sequential, and the counter to review. The report alone decides every row's
 * state; these facts only fill in words.
 */
data class ReadinessSnapshot(
    val report: ReadinessReport,
    val environment: Environment,
    val certificateNotAfter: Instant? = null,
    val nextSequential: String? = null,
    val counterReview: CounterReview? = null,
)

/**
 * The readiness check as one use case (D-01, D-02, SETUP-15, SETUP-16).
 *
 * It only gathers facts: the saved issuer, the vault and whether its certificate carries the issuer's RUC, the
 * active counter's health, the environment, the last clock reading and the items the user ticked. Which of those
 * block issuing and which only warn is decided in one place, by [ReadinessEvaluator]; nothing here judges.
 *
 * The Setup hub renders [snapshot] (its [ReadinessSnapshot.report]) and Phase 6's issue flow calls [evaluateNow]
 * headless: it reads [ReadinessReport.canIssue] and the HARD rows before signing, so both see the same verdict.
 * No notification and no background job is used (D-16); the only network call is the clock check, and only when
 * asked for.
 *
 * The primary constructor takes the facts as flows so a test can state them; Hilt uses the secondary one.
 */
@Singleton
class ReadinessUseCase internal constructor(
    private val issuerReadiness: Flow<IssuerReadiness>,
    private val issuerRuc: Flow<String?>,
    private val vaultState: Flow<VaultState>,
    private val counter: Flow<ActiveCounterState>,
    private val consistency: Flow<List<CounterStatus>>,
    private val environment: Flow<Environment>,
    private val clockReading: Flow<ClockReadiness>,
    private val ticked: Flow<Set<SelfDeclaredItem>>,
    private val measureClock: suspend () -> Unit,
    private val clock: Clock,
) {

    @Inject
    constructor(
        issuers: IssuerRepository,
        vault: CertificateVault,
        activeCounter: ActiveCounter,
        counterSetup: CounterSetup,
        counterConsistency: CounterConsistency,
        environments: EnvironmentRepository,
        clockCheck: ClockCheck,
        setupAck: SetupAckRepository,
        clock: Clock,
    ) : this(
        issuerReadiness = issuers.observeReadiness(),
        issuerRuc = issuers.observeProfile().map { it?.ruc },
        vaultState = vault.state,
        counter = activeCounter.observe(counterSetup),
        consistency = counterConsistency.report,
        environment = environments.activeEnvironment,
        clockReading = clockCheck.last,
        ticked = setupAck.observeTicked(),
        measureClock = { clockCheck.check() },
        clock = clock,
    )

    /** The facts of the installed app, grouped so they combine in two steps. */
    private class Stored(
        val issuer: IssuerReadiness,
        val ruc: String?,
        val vault: VaultState,
        val counter: ActiveCounterState,
        val findings: List<CounterStatus>,
    )

    private class Live(val environment: Environment, val clockReading: ClockReadiness, val ticked: Set<SelfDeclaredItem>)

    /** The report and the facts its rows name, re-emitted whenever any input changes. */
    val snapshot: Flow<ReadinessSnapshot> = combine(
        combine(issuerReadiness, issuerRuc, vaultState, counter, consistency) { issuer, ruc, vault, active, findings ->
            Stored(issuer, ruc, vault, active, findings)
        },
        combine(environment, clockReading, ticked) { env, reading, ticks -> Live(env, reading, ticks) },
    ) { stored, live -> snapshotOf(stored, live) }

    /** What [snapshot] carries as the verdict: the readiness report. */
    val report: Flow<ReadinessReport> = snapshot.map { it.report }

    /**
     * The report right now, for the issue flow of Phase 6. With [runClockCheck] the clock is measured first, so the
     * verdict reflects the phone's clock at this moment; a measurement that cannot be taken is a soft warning in
     * the report and never an error here.
     */
    suspend fun evaluateNow(runClockCheck: Boolean = true): ReadinessReport {
        if (runClockCheck) measureClock()
        return report.first()
    }

    private fun snapshotOf(stored: Stored, live: Live): ReadinessSnapshot {
        val effective = effectiveCounter(stored.counter, stored.findings)
        val certificate = certificateReadiness(stored.vault, stored.ruc)
        val inputs = ReadinessInputs(
            issuer = stored.issuer,
            certificate = certificate,
            activeCounter = effective.readiness,
            environment = live.environment,
            clock = live.clockReading,
            ticked = live.ticked,
        )
        return ReadinessSnapshot(
            report = ReadinessEvaluator.evaluate(inputs, clock),
            environment = live.environment,
            certificateNotAfter = (stored.vault as? VaultState.Ready)?.summary?.notAfter,
            nextSequential = effective.next,
            counterReview = effective.review,
        )
    }

    /**
     * The certificate as the evaluator reads it. The RUC comparison is made only against a valid saved issuer; with
     * none, [CertificateReadiness.Present.rucMatches] is `null` and the issuer row carries the problem (D-04).
     */
    private fun certificateReadiness(state: VaultState, issuerRuc: String?): CertificateReadiness = when (state) {
        VaultState.Empty -> CertificateReadiness.Absent
        is VaultState.NeedsReentry -> CertificateReadiness.NeedsPasswordReentry
        is VaultState.Ready -> CertificateReadiness.Present(
            notBefore = state.summary.notBefore,
            notAfter = state.summary.notAfter,
            rucMatches = issuerRuc?.let { RucInCertificate.matches(state.summary.rucCandidates, it) },
        )
    }

    private class EffectiveCounter(
        val readiness: CounterReadiness,
        val next: String? = null,
        val review: CounterReview? = null,
    )

    /**
     * The active counter's health. The startup check's finding is used only while it still describes what is
     * stored: the sequentials screen can raise a counter without running the check again, and a finding about an
     * older value must not keep a corrected counter blocked. Without a matching finding the live snapshot decides.
     *
     * Only a counter behind its ledger (DISCREPANCY) carries a [CounterReview], so tapping the row opens the
     * confirmation for that counter with the highest number known for it (D-22, D-23). The row speaks only for the
     * active counter: another counter's discrepancy never changes it.
     */
    private fun effectiveCounter(state: ActiveCounterState, findings: List<CounterStatus>): EffectiveCounter = when (state) {
        ActiveCounterState.NoIssuer -> EffectiveCounter(CounterReadiness.IssuerRequired)
        is ActiveCounterState.NotConfigured -> EffectiveCounter(CounterReadiness.NotConfigured)
        is ActiveCounterState.Configured -> {
            val snapshot = state.snapshot
            val finding = findings.firstOrNull {
                it.key == state.key && it.lastUsed == snapshot.lastUsed && it.maxIssued == snapshot.maxIssued
            }
            val health = finding?.health ?: snapshot.health
            EffectiveCounter(
                readiness = CounterReadiness.Configured(health),
                next = if (health == CounterHealth.OK) {
                    SequentialRules.preview(state.key.establishment, state.key.emissionPoint, snapshot.lastUsed + 1)
                } else {
                    null
                },
                review = if (health == CounterHealth.DISCREPANCY) CounterReview(state.key, snapshot.maxIssued) else null,
            )
        }
    }
}
