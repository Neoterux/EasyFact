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

package com.neoterux.easyfact.feature.sequentials.ui

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.core.ui.CounterConfirmationKey
import com.neoterux.easyfact.feature.sequentials.domain.CorrectionMode
import com.neoterux.easyfact.feature.sequentials.domain.CounterCorrectionUseCase
import com.neoterux.easyfact.invoicing.setup.CounterKey
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Everything the counter confirmation screen shows. */
data class CounterConfirmationUiState(
    val mode: CorrectionMode,
    val key: CounterKey?,
    val highestKnown: Long,
    val input: String = "",
    val preview: String? = null,
    @StringRes val message: Int? = null,
    val messageArg: Long? = null,
    @StringRes val failure: Int? = null,
    val saving: Boolean = false,
    val done: Boolean = false,
) {
    val canConfirm: Boolean get() = preview != null && !saving && !done
}

/** Placeholder: compiles and changes nothing. */
@HiltViewModel(assistedFactory = CounterConfirmationViewModel.Factory::class)
class CounterConfirmationViewModel @AssistedInject constructor(
    @Assisted private val target: CounterConfirmationKey,
    private val correction: CounterCorrectionUseCase,
    private val logger: Logger,
) : ViewModel() {

    @AssistedFactory
    interface Factory {
        fun create(target: CounterConfirmationKey): CounterConfirmationViewModel
    }

    private val mutableState = MutableStateFlow(
        CounterConfirmationUiState(target.mode, target.toCounterKey(), target.highestKnown),
    )
    val uiState: StateFlow<CounterConfirmationUiState> = mutableState.asStateFlow()

    fun onInput(text: String) = Unit

    fun confirm() = Unit
}
