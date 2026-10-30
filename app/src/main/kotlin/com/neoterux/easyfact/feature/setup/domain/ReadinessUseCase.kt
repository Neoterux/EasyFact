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
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.ClockReadiness
import com.neoterux.easyfact.invoicing.setup.CounterKey
import com.neoterux.easyfact.invoicing.setup.IssuerReadiness
import com.neoterux.easyfact.invoicing.setup.ReadinessReport
import com.neoterux.easyfact.invoicing.setup.SelfDeclaredItem
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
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

/** Placeholder; the real use case follows in the GREEN commit. */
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

    val snapshot: Flow<ReadinessSnapshot> = environment.map { ReadinessSnapshot(ReadinessReport(emptyList()), it) }

    val report: Flow<ReadinessReport> = snapshot.map { it.report }

    suspend fun evaluateNow(runClockCheck: Boolean = true): ReadinessReport {
        if (runClockCheck) measureClock()
        return report.first()
    }
}
