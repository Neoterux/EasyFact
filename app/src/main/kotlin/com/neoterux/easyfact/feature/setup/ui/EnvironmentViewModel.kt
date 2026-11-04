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
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.data.repository.EnvironmentRepository
import com.neoterux.easyfact.invoicing.mapping.Environment
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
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

/** What the environment screen shows: the options in order, and the legal note of the test environment. */
data class EnvironmentUiState(
    val options: List<EnvironmentOption> = emptyList(),
    @StringRes val legalNote: Int? = null,
)

/** RED stub: the behaviour arrives in the next commit. */
@HiltViewModel
class EnvironmentViewModel @Inject constructor(
    private val repository: EnvironmentRepository,
    private val logger: Logger,
) : ViewModel() {

    val uiState: StateFlow<EnvironmentUiState> = repository.activeEnvironment
        .map { EnvironmentUiState() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EnvironmentUiState())

    fun select(environment: Environment): Job = viewModelScope.launch { }
}
