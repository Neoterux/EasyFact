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
import com.neoterux.easyfact.feature.setup.domain.ClockCheck
import com.neoterux.easyfact.feature.setup.domain.ReadinessSnapshot
import com.neoterux.easyfact.feature.setup.domain.ReadinessUseCase
import com.neoterux.easyfact.data.repository.SetupAckRepository
import com.neoterux.easyfact.feature.vault.domain.CertificateVault
import com.neoterux.easyfact.invoicing.setup.SelfDeclaredItem
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * State holder of the setup hub, which is the readiness check (D-01). It renders the readiness report and nothing
 * else decides a row's state.
 *
 * The primary constructor takes the snapshot flow and the three actions as functions so a test can drive them;
 * Hilt uses the secondary one.
 */
@HiltViewModel
class SetupHubViewModel internal constructor(
    snapshots: Flow<ReadinessSnapshot>,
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
        @IoDispatcher io: CoroutineDispatcher,
        logger: Logger,
    ) : this(
        snapshots = readiness.snapshot,
        clockCheck = { clockCheck.check() },
        keyHealth = { vault.refreshKeyHealth() },
        setTicked = setupAck::setTicked,
        io = io,
        logger = logger,
    )

    private val clockChecking = MutableStateFlow(false)

    val uiState: StateFlow<SetupHubUiState> = combine(snapshots, clockChecking) { snapshot, checking ->
        HubRows.build(snapshot, checking)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SetupHubUiState())

    /** The hub came to the front: measure the clock and look for a lost key (Task 2). */
    fun onStart() = Unit

    /** The user ticked or unticked a self-declared item (Task 2). */
    fun onTick(item: SelfDeclaredItem, ticked: Boolean) = Unit
}
