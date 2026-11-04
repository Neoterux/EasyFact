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
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.data.repository.EnvironmentRepository
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.shared.environment.EnvironmentLabels
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** One choice on the environment screen: [selected] is the active one, [enabled] says it can be chosen, [note] explains why not. */
data class EnvironmentOption(
    val environment: Environment,
    @StringRes val name: Int,
    val selected: Boolean,
    val enabled: Boolean,
    @StringRes val note: Int?,
)

/**
 * What the environment screen shows: the options in order (empty until the repository has answered) and the legal
 * note of the test environment, which every option of this phase leads to.
 */
data class EnvironmentUiState(
    val options: List<EnvironmentOption> = emptyList(),
    @StringRes val legalNote: Int? = null,
)

/**
 * The screen state for [active], in declaration order: test first, production second. Production is listed so the
 * user can see it exists, but it is disabled with a note: it stays locked until the production sign-off (D-25), the
 * same rule `EnvironmentRepository.set` enforces, so a tap that somehow got through would still store nothing.
 * Names and the legal note come from [EnvironmentLabels], the one source of environment words (D-27).
 */
internal fun environmentUiState(active: Environment) = EnvironmentUiState(
    options = Environment.entries.map { optionFor(it, active) },
    legalNote = EnvironmentLabels.legalNote(Environment.TEST),
)

private fun optionFor(environment: Environment, active: Environment) = when (environment) {
    Environment.TEST -> EnvironmentOption(
        environment = environment,
        name = EnvironmentLabels.name(environment),
        selected = active == environment,
        enabled = true,
        note = null,
    )
    Environment.PRODUCTION -> EnvironmentOption(
        environment = environment,
        name = EnvironmentLabels.name(environment),
        selected = active == environment,
        enabled = false,
        note = R.string.environment_production_unavailable,
    )
}

/**
 * State holder of the environment screen (SETUP-11, D-25). The selection is whatever [EnvironmentRepository] says is
 * active; [select] asks the repository to store the choice and leaves the screen as it was when the repository
 * refuses, so choosing production changes nothing.
 */
@HiltViewModel
class EnvironmentViewModel @Inject constructor(
    private val repository: EnvironmentRepository,
    private val logger: Logger,
) : ViewModel() {

    val uiState: StateFlow<EnvironmentUiState> = repository.activeEnvironment
        .map(::environmentUiState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EnvironmentUiState())

    /**
     * The user chose [environment]. A refusal (production is locked) is not shown: the disabled option cannot
     * normally be tapped, and the selection simply stays where it was. A storage failure is logged by constant
     * message and never ends the process. Returns the launched job so a caller can wait for the write.
     */
    fun select(environment: Environment): Job = viewModelScope.launch {
        try {
            repository.set(environment)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            logger.error(TAG, SET_FAILED, failure)
        }
    }

    private companion object {
        const val TAG = "Environment"
        const val SET_FAILED = "environment choice was not stored"
    }
}
