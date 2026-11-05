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

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neoterux.easyfact.core.di.IoDispatcher
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.data.repository.BillingCutoffRepository
import com.neoterux.easyfact.data.repository.SetupAckRepository
import com.neoterux.easyfact.feature.setup.domain.ClockCheck
import com.neoterux.easyfact.feature.setup.domain.ReadinessSnapshot
import com.neoterux.easyfact.feature.setup.domain.ReadinessUseCase
import com.neoterux.easyfact.feature.vault.domain.CertificateVault
import com.neoterux.easyfact.invoicing.billing.DefaultPeriod
import com.neoterux.easyfact.invoicing.setup.SelfDeclaredItem
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * State holder of the setup hub, which is the readiness check (D-01). It renders the readiness report and nothing
 * else decides a row's state.
 *
 * The primary constructor takes the snapshot flow, the cutoff-day flow and the three actions as functions so a test
 * can drive them; Hilt uses the secondary one. The cutoff day is shown on the Preferencias row and nothing else
 * reads it: it never reaches the readiness verdict (D-02).
 */
@HiltViewModel
class SetupHubViewModel internal constructor(
    snapshots: Flow<ReadinessSnapshot>,
    cutoffDays: Flow<Int>,
    private val clockCheck: suspend () -> Unit,
    private val keyHealth: suspend () -> Unit,
    private val setTicked: suspend (SelfDeclaredItem, Boolean) -> Unit,
    private val io: CoroutineDispatcher,
    private val logger: Logger,
) : ViewModel() {

    @Inject
    constructor(
        readiness: ReadinessUseCase,
        clockCheck: ClockCheck,
        vault: CertificateVault,
        setupAck: SetupAckRepository,
        cutoff: BillingCutoffRepository,
        @IoDispatcher io: CoroutineDispatcher,
        logger: Logger,
    ) : this(
        snapshots = readiness.snapshot,
        cutoffDays = cutoff.observeCutoffDay(),
        clockCheck = { clockCheck.check() },
        keyHealth = { vault.refreshKeyHealth() },
        setTicked = setupAck::setTicked,
        io = io,
        logger = logger,
    )

    /** How many clock probes are running; the clock row says so while any is. */
    private val clockChecking = MutableStateFlow(0)

    val uiState: StateFlow<SetupHubUiState> = combine(snapshots, clockChecking, cutoffDays.safely()) { snapshot, checking, cutoffDay ->
        HubRows.build(snapshot, clockChecking = checking > 0).copy(cutoffDay = cutoffDay)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SetupHubUiState())

    /** A cutoff day that cannot be read shows the default on its row; it must never blank the readiness report. */
    private fun Flow<Int>.safely(): Flow<Int> = catch { cause ->
        if (cause is CancellationException) throw cause
        logger.error(TAG, CUTOFF_FAILED, cause)
        emit(DefaultPeriod.DEFAULT_CUTOFF_DAY)
    }

    /**
     * The hub came to the front (D-05, SETUP-16): measure the clock against the SRI's and look for a key the phone
     * invalidated, each once per call and each on the injected dispatcher, never on the caller's thread.
     *
     * The two run apart, and each is caught on its own, so a failing key sweep never stops the clock check and
     * neither can end the process. The log line is a constant for the kind: the failure's own text is never in it.
     * While the probe runs the clock row says so; a probe that cannot be taken ends as "not checked", a warning
     * that never blocks issuing.
     */
    fun onStart() {
        viewModelScope.launch(io) { guarded(KEY_SWEEP_FAILED, keyHealth) }
        viewModelScope.launch(io) {
            clockChecking.update { it + 1 }
            try {
                guarded(CLOCK_CHECK_FAILED, clockCheck)
            } finally {
                clockChecking.update { it - 1 }
            }
        }
    }

    /**
     * The user ticked or unticked a self-declared item. It is stored as the user's own statement and nothing else
     * changes: the readiness report decides what blocks issuing, and a tick is never an input to that verdict
     * (D-03, SETUP-15).
     */
    fun onTick(item: SelfDeclaredItem, ticked: Boolean) {
        viewModelScope.launch(io) { guarded(TICK_FAILED) { setTicked(item, ticked) } }
    }

    private suspend fun guarded(failureMessage: String, task: suspend () -> Unit) {
        try {
            task()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            logger.error(TAG, failureMessage, failure)
        }
    }

    private companion object {
        const val TAG = "SetupHub"
        const val KEY_SWEEP_FAILED = "hub key health check failed"
        const val CLOCK_CHECK_FAILED = "hub clock check failed"
        const val CUTOFF_FAILED = "hub cutoff day unavailable"
        const val TICK_FAILED = "hub self-declared tick was not stored"
    }
}
