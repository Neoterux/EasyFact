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
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.core.ui.CounterConfirmationKey
import com.neoterux.easyfact.feature.sequentials.domain.CorrectionMode
import com.neoterux.easyfact.feature.sequentials.domain.CounterCorrectionUseCase
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.CorrectionError
import com.neoterux.easyfact.invoicing.setup.CounterKey
import com.neoterux.easyfact.invoicing.setup.SequentialInputError
import com.neoterux.easyfact.invoicing.setup.SequentialRules
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Everything the counter confirmation screen shows (04-UI-SPEC S7).
 *
 * [highestKnown] is displayed for information only; [input] starts empty and is never filled in for the user.
 * [preview] is the next invoice number the typed number would give, and exists only while the typed number is one
 * [canConfirm] may confirm. [message] is the one error under the field, with [messageArg] filling its number;
 * [failure] is a save that did not reach storage, shown as a notice. [done] is set once the correction was stored
 * and the screen can leave.
 */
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
    /** The highest known number as the nine-digit sequential it is printed as, for example `000000010`. */
    val highestKnownText: String get() = String.format(Locale.ROOT, "%09d", highestKnown)

    /** Confirmar is offered only for a typed number the correction rule can accept, and only once. */
    val canConfirm: Boolean get() = preview != null && !saving && !done
}

/**
 * State holder of the counter confirmation screen (SETUP-14, D-22, D-23, 04-UI-SPEC S7).
 *
 * One screen serves both reasons a counter is in doubt: [CorrectionMode.CONFLICT] (the SRI says the number was used,
 * Phase 6) and [CorrectionMode.DISCREPANCY] (the startup check found the counter behind its ledger, Phase 4).
 *
 * Nothing is written by opening the screen, typing, or leaving it: no timer, no automatic confirmation and no default
 * on back. The text field starts empty and the highest known number is shown but never offered as a value. The
 * only write is [confirm], which hands the typed number to [CounterCorrectionUseCase] and nothing else; the use case
 * is the authority on whether the number is acceptable, so even a call [canConfirm] would not have allowed is
 * refused there and writes nothing.
 *
 * The typed number is the NEXT invoice number, not the last used one: the live preview shows it as typed.
 */
@HiltViewModel(assistedFactory = CounterConfirmationViewModel.Factory::class)
class CounterConfirmationViewModel @AssistedInject constructor(
    @Assisted target: CounterConfirmationKey,
    private val correction: CounterCorrectionUseCase,
    private val logger: Logger,
) : ViewModel() {

    /** Creates the state holder for the counter a navigation entry carries. */
    @AssistedFactory
    interface Factory {
        fun create(target: CounterConfirmationKey): CounterConfirmationViewModel
    }

    private val counter: CounterKey? = target.toCounterKey()

    private val mutableState = MutableStateFlow(
        CounterConfirmationUiState(mode = target.mode, key = counter, highestKnown = target.highestKnown),
    )
    val uiState: StateFlow<CounterConfirmationUiState> = mutableState.asStateFlow()

    init {
        if (counter == null) {
            // A destination whose environment code is not known cannot name a counter; leave without changing anything.
            logger.error(TAG, "counter confirmation opened for an unknown environment")
            mutableState.update { it.copy(done = true) }
        }
    }

    /** Takes the text as typed and shows what it would mean; nothing is stored. */
    fun onInput(text: String) = mutableState.update { state ->
        if (state.saving || state.done) return@update state
        when (val parsed = parseNext(text)) {
            is Outcome.Err -> state.copy(
                input = text,
                preview = null,
                // Nothing typed yet is not a mistake.
                message = if (parsed.error == SequentialInputError.Empty) null else sequentialErrorText(parsed.error),
                messageArg = null,
                failure = null,
            )
            is Outcome.Ok -> if (parsed.value <= state.highestKnown) {
                state.copy(
                    input = text,
                    preview = null,
                    message = sequentialErrorText(CorrectionError.AtOrBelowHighestKnown),
                    messageArg = state.highestKnown,
                    failure = null,
                )
            } else {
                state.copy(
                    input = text,
                    preview = counter?.let { SequentialRules.preview(it.establishment, it.emissionPoint, parsed.value) },
                    message = null,
                    messageArg = null,
                    failure = null,
                )
            }
        }
    }

    /** Confirmar número: hands the typed number to the correction, the only write on this screen. */
    fun confirm() {
        val state = mutableState.value
        val key = counter ?: return
        if (state.saving || state.done) return
        val next = (parseNext(state.input) as? Outcome.Ok)?.value ?: return
        mutableState.update { it.copy(saving = true, message = null, messageArg = null, failure = null) }
        viewModelScope.launch {
            val outcome = try {
                correction.confirm(key, state.mode, state.highestKnown, next)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                logger.error(TAG, "counter correction failed", failure)
                mutableState.update { it.copy(saving = false, failure = R.string.sequentials_error_rolled_back) }
                return@launch
            }
            mutableState.update {
                when (outcome) {
                    is Outcome.Ok -> it.copy(saving = false, done = true)
                    is Outcome.Err -> it.copy(
                        saving = false,
                        message = sequentialErrorText(outcome.error),
                        messageArg = sequentialErrorArg(outcome.error, it.highestKnown),
                    )
                }
            }
        }
    }

    /**
     * Reads typed text as a next sequential: ASCII digits only and at most nine of them, so nothing can overflow. It is
     * not `SequentialRules.parseLastUsed`, which refuses 999999999 because that leaves nothing to issue after it; as a
     * next number 999999999 is the last valid one. The range itself is the correction rule's to judge.
     */
    private fun parseNext(text: String): Outcome<Long, SequentialInputError> {
        val trimmed = text.trim()
        return when {
            trimmed.isEmpty() -> Outcome.Err(SequentialInputError.Empty)
            // A character range, never Char.isDigit: that also accepts fullwidth and Arabic-Indic digits.
            trimmed.any { it !in '0'..'9' } -> Outcome.Err(SequentialInputError.NotDigits)
            trimmed.length > MAX_DIGITS -> Outcome.Err(SequentialInputError.TooManyDigits)
            else -> Outcome.Ok(trimmed.toLong())
        }
    }

    private companion object {
        const val TAG = "CounterConfirmation"
        const val MAX_DIGITS = 9
    }
}
