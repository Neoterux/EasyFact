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
import com.neoterux.easyfact.feature.sequentials.domain.ActiveCounter
import com.neoterux.easyfact.feature.sequentials.domain.CounterSetup
import com.neoterux.easyfact.feature.sequentials.domain.CounterSnapshot
import com.neoterux.easyfact.invoicing.setup.CounterKey
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Everything the sequentials screen shows.
 *
 * [message] is the one error under the field, with [messageArg] filling its number when it names one; [failure] is a
 * save that did not reach storage, shown as a notice. [gapConfirmation] is the count of numbers a raise would leave
 * unused while the confirmation dialog is open, and nothing is written until it is answered.
 */
data class SequentialsUiState(
    /** `false` until the first answer from storage, so the screen never flashes "no issuer". */
    val loaded: Boolean = false,
    val key: CounterKey? = null,
    val input: String = "",
    val preview: String? = null,
    val snapshot: CounterSnapshot? = null,
    @StringRes val message: Int? = null,
    val messageArg: Long? = null,
    @StringRes val failure: Int? = null,
    val gapConfirmation: Long? = null,
    val saving: Boolean = false,
    val saved: Boolean = false,
)

/** Placeholder; the real state holder lands with the green commit. */
@HiltViewModel
class SequentialsViewModel @Inject constructor(
    @Suppress("unused") private val activeCounter: ActiveCounter,
    @Suppress("unused") private val setup: CounterSetup,
) : ViewModel() {

    private val mutableState = MutableStateFlow(SequentialsUiState())
    val uiState: StateFlow<SequentialsUiState> = mutableState.asStateFlow()

    fun onInput(text: String) = Unit

    fun save() = Unit

    fun confirmGap() = Unit

    fun cancelGap() = Unit
}
