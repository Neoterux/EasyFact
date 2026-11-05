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

import com.neoterux.easyfact.core.log.LogSink
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.feature.sequentials.domain.ActiveCounterState
import com.neoterux.easyfact.feature.sequentials.domain.CounterStatus
import com.neoterux.easyfact.feature.setup.domain.ReadinessSnapshot
import com.neoterux.easyfact.feature.setup.domain.ReadinessUseCase
import com.neoterux.easyfact.feature.setup.ui.SetupHubViewModel
import com.neoterux.easyfact.feature.vault.domain.VaultState
import com.neoterux.easyfact.invoicing.billing.DefaultPeriod
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.ClockReadiness
import com.neoterux.easyfact.invoicing.setup.IssuerReadiness
import com.neoterux.easyfact.invoicing.setup.SelfDeclaredItem
import java.time.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * A [ReadinessUseCase] over plain flows, so a test states the facts it cares about and leaves the rest at a fresh
 * install's: no issuer, no certificate, no counter, the test environment, an unchecked clock, nothing ticked.
 */
fun readinessOver(
    issuerReadiness: Flow<IssuerReadiness> = flowOf(IssuerReadiness.NotConfigured),
    issuerRuc: Flow<String?> = flowOf(null),
    vaultState: Flow<VaultState> = flowOf(VaultState.Empty),
    counter: Flow<ActiveCounterState> = flowOf(ActiveCounterState.NoIssuer),
    consistency: Flow<List<CounterStatus>> = flowOf(emptyList()),
    environment: Flow<Environment> = flowOf(Environment.TEST),
    clockReading: Flow<ClockReadiness> = flowOf(ClockReadiness.NotChecked),
    ticked: Flow<Set<SelfDeclaredItem>> = flowOf(emptySet()),
    measureClock: suspend () -> Unit = {},
    clock: Clock = Clock.systemUTC(),
): ReadinessUseCase = ReadinessUseCase(
    issuerReadiness,
    issuerRuc,
    vaultState,
    counter,
    consistency,
    environment,
    clockReading,
    ticked,
    measureClock,
    clock,
)

/**
 * A hub state holder over [snapshots], whose actions do nothing unless a test passes its own. The cutoff day is the
 * default one unless [cutoffDays] says otherwise.
 */
fun hubViewModelOver(
    snapshots: Flow<ReadinessSnapshot>,
    cutoffDays: Flow<Int> = flowOf(DefaultPeriod.DEFAULT_CUTOFF_DAY),
    clockCheck: suspend () -> Unit = {},
    keyHealth: suspend () -> Unit = {},
    setTicked: suspend (SelfDeclaredItem, Boolean) -> Unit = { _, _ -> },
    io: CoroutineDispatcher = Dispatchers.Unconfined,
    logger: Logger = Logger(LogSink { _, _, _ -> }),
): SetupHubViewModel = SetupHubViewModel(snapshots, cutoffDays, clockCheck, keyHealth, setTicked, io, logger)
