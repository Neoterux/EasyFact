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
import androidx.lifecycle.viewModelScope
import com.neoterux.easyfact.feature.sequentials.domain.ActiveCounter
import com.neoterux.easyfact.feature.sequentials.domain.ActiveCounterState
import com.neoterux.easyfact.feature.sequentials.domain.CounterSaveError
import com.neoterux.easyfact.feature.sequentials.domain.CounterSetup
import com.neoterux.easyfact.feature.sequentials.domain.CounterSnapshot
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.CounterEdit
import com.neoterux.easyfact.invoicing.setup.CounterKey
import com.neoterux.easyfact.invoicing.setup.SequentialInputError
import com.neoterux.easyfact.invoicing.setup.SequentialRules
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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

/**
 * State holder of the sequentials screen (SETUP-13, D-20, D-21, owner decision Q3).
 *
 * The counter it edits is the active one: the active environment, a factura and the saved issuer's establishment and
 * emission point. Only `SequentialRules.parseLastUsed` decides whether typed text is a number, and every write goes
 * through [CounterSetup], which applies the edit rules and appends the audit row. A raise that skips numbers writes
 * nothing until [confirmGap]; [cancelGap] leaves the counter as it was.
 */
@HiltViewModel
class SequentialsViewModel @Inject constructor(
    activeCounter: ActiveCounter,
    private val setup: CounterSetup,
) : ViewModel() {

    private val mutableState = MutableStateFlow(SequentialsUiState())
    val uiState: StateFlow<SequentialsUiState> = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            activeCounter.observe(setup).collect { active -> mutableState.update { it.withActive(active) } }
        }
    }

    /** Takes the text as typed; nothing is stored. A valid number shows the next sequential, anything else a message. */
    fun onInput(text: String) = mutableState.update { state ->
        if (state.gapConfirmation != null) return@update state
        when (val parsed = SequentialRules.parseLastUsed(text)) {
            is Outcome.Ok -> state.copy(
                input = text,
                preview = state.key?.let { previewOf(it, parsed.value) },
                message = null,
                messageArg = null,
                failure = null,
                saved = false,
            )
            is Outcome.Err -> state.copy(
                input = text,
                preview = null,
                // Nothing typed yet is not a mistake; it is only reported when the user tries to save.
                message = if (parsed.error == SequentialInputError.Empty) null else sequentialErrorText(parsed.error),
                messageArg = null,
                failure = null,
                saved = false,
            )
        }
    }

    /** Saves the typed number; a raise that leaves a gap opens the confirmation instead of writing. */
    fun save() = submit(gapConfirmed = false)

    /** Saves the typed number after the user accepted the gap the confirmation named. */
    fun confirmGap() = submit(gapConfirmed = true)

    /** Closes the confirmation; nothing was written. */
    fun cancelGap() = mutableState.update { it.copy(gapConfirmation = null) }

    private fun submit(gapConfirmed: Boolean) {
        val state = mutableState.value
        val key = state.key ?: return
        if (state.saving || (gapConfirmed && state.gapConfirmation == null)) return
        val value = when (val parsed = SequentialRules.parseLastUsed(state.input)) {
            is Outcome.Ok -> parsed.value
            is Outcome.Err -> {
                mutableState.update {
                    it.copy(preview = null, message = sequentialErrorText(parsed.error), messageArg = null, saved = false)
                }
                return
            }
        }
        mutableState.update {
            it.copy(saving = true, saved = false, message = null, messageArg = null, failure = null, gapConfirmation = null)
        }
        viewModelScope.launch {
            val result = setup.save(key, value, gapConfirmed)
            mutableState.update { it.afterSave(result) }
        }
    }

    private fun SequentialsUiState.afterSave(result: Outcome<CounterEdit, CounterSaveError>): SequentialsUiState = when (result) {
        is Outcome.Ok -> copy(saving = false, saved = true)
        is Outcome.Err -> when (val error = result.error) {
            is CounterSaveError.Rule -> copy(
                saving = false,
                message = sequentialErrorText(error.error),
                messageArg = sequentialErrorArg(error.error, snapshot),
            )
            is CounterSaveError.GapNeedsConfirmation -> copy(saving = false, gapConfirmation = error.gapSize)
            CounterSaveError.Conflict, CounterSaveError.RolledBack -> copy(saving = false, failure = sequentialErrorText(error))
        }
    }

    /** Follows the active counter; a different counter (the issuer's codes changed) starts a clean form. */
    private fun SequentialsUiState.withActive(active: ActiveCounterState): SequentialsUiState =
        if (active.key == key) {
            copy(loaded = true, snapshot = active.snapshot)
        } else {
            SequentialsUiState(loaded = true, key = active.key, snapshot = active.snapshot)
        }

    private fun previewOf(key: CounterKey, lastUsed: Long): String =
        SequentialRules.preview(key.establishment, key.emissionPoint, lastUsed + 1)
}
