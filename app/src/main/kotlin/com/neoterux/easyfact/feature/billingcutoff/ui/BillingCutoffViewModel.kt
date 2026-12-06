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

package com.neoterux.easyfact.feature.billingcutoff.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.data.repository.BillingCutoffRepository
import com.neoterux.easyfact.data.repository.CutoffError
import com.neoterux.easyfact.invoicing.billing.DefaultPeriod
import com.neoterux.easyfact.invoicing.result.Outcome
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Everything the cutoff screen (05-UI-SPEC S9) shows.
 *
 * [dayText] is what the user typed (digits only, at most two). [savedDay] is the cutoff in effect now; [today] is
 * the injected clock's date. [exampleMonth] is the month the worklist would open on today for the typed day, and is
 * `null` while the typed text is not a day from 1 to 28. [error] is raised by a save of a day outside that range;
 * [saveFailed] by a save that could not be stored, which leaves [dayText] as typed.
 */
data class BillingCutoffUiState(
    val loaded: Boolean = false,
    val dayText: String = "",
    val savedDay: Int = DefaultPeriod.DEFAULT_CUTOFF_DAY,
    val today: LocalDate,
    val exampleMonth: YearMonth? = null,
    val error: Boolean = false,
    val saving: Boolean = false,
    val saveFailed: Boolean = false,
) {
    /** The typed day when it is a valid cutoff, else `null`. */
    val typedDay: Int? get() = parseCutoffDay(dayText)

    /** The day the explanation names: the typed one while it is valid, otherwise the one in effect. */
    val explainedDay: Int get() = typedDay ?: savedDay
}

/** The day [text] names when it is whole digits within 1..28 (D-02), else `null`; never throws. */
internal fun parseCutoffDay(text: String): Int? =
    text.trim().toIntOrNull()?.takeIf { DefaultPeriod.isValidCutoffDay(it) }

/**
 * State holder of the cutoff screen (D-02). It opens with the stored day, shows the month the worklist would open on
 * today for the day being typed, and saves a valid day through [BillingCutoffRepository], the only writer of the
 * setting. The range is checked here too so the refusal shows before anything is written (T-05-56); the repository
 * checks it again. A failed save keeps the typed value and raises [BillingCutoffUiState.saveFailed].
 *
 * The primary constructor takes plain functions so a test needs no Hilt; Hilt uses the secondary one.
 */
@HiltViewModel
class BillingCutoffViewModel internal constructor(
    private val observeCutoffDay: () -> Flow<Int>,
    private val setCutoffDay: suspend (Int) -> Outcome<Unit, CutoffError>,
    private val clock: Clock,
    private val logger: Logger,
) : ViewModel() {

    @Inject
    constructor(
        cutoff: BillingCutoffRepository,
        clock: Clock,
        logger: Logger,
    ) : this(
        observeCutoffDay = cutoff::observeCutoffDay,
        setCutoffDay = cutoff::setCutoffDay,
        clock = clock,
        logger = logger,
    )

    private val mutableState = MutableStateFlow(BillingCutoffUiState(today = LocalDate.now(clock)))
    val uiState: StateFlow<BillingCutoffUiState> = mutableState.asStateFlow()

    private val savedEvents = Channel<Unit>(Channel.BUFFERED)

    /** Emits once each time a day was stored, so the route can leave the screen. */
    val saved: Flow<Unit> = savedEvents.receiveAsFlow()

    init {
        viewModelScope.launch {
            try {
                val stored = observeCutoffDay().first()
                mutableState.update { opened(it, stored) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
                // The default is a valid day, so the screen still opens and still saves.
                logger.error(TAG, "cutoff day unavailable", failure)
                mutableState.update { opened(it, DefaultPeriod.DEFAULT_CUTOFF_DAY) }
            }
        }
    }

    /** The user typed [text]: only digits are kept, at most two, and the example month follows the valid value. */
    fun onDayChange(text: String) {
        val cleaned = text.filter { it in '0'..'9' }.take(MAX_DIGITS)
        mutableState.update { state ->
            if (state.saving) return@update state
            refresh(state.copy(dayText = cleaned, error = false, saveFailed = false))
        }
    }

    /** Stores the typed day when it is from 1 to 28; otherwise raises [BillingCutoffUiState.error] and stores nothing. */
    fun save() {
        val state = mutableState.value
        if (!state.loaded || state.saving) return
        val day = state.typedDay
        if (day == null) {
            mutableState.update { it.copy(error = true, saveFailed = false) }
            return
        }
        mutableState.update { it.copy(saving = true, error = false, saveFailed = false) }
        viewModelScope.launch {
            try {
                when (val outcome = setCutoffDay(day)) {
                    is Outcome.Ok -> {
                        mutableState.update { refresh(it.copy(saving = false, savedDay = day)) }
                        savedEvents.send(Unit)
                    }
                    is Outcome.Err -> {
                        logger.warn(TAG, "cutoff day refused: ${outcome.error::class.simpleName}")
                        mutableState.update { it.copy(saving = false, error = true) }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
                logger.error(TAG, "cutoff day was not stored", failure)
                mutableState.update { it.copy(saving = false, saveFailed = true) }
            }
        }
    }

    /** Opens on the stored day, unless the user has already typed something. */
    private fun opened(state: BillingCutoffUiState, stored: Int): BillingCutoffUiState = refresh(
        state.copy(
            loaded = true,
            savedDay = stored,
            dayText = if (state.dayText.isEmpty()) stored.toString() else state.dayText,
        ),
    )

    /** The date is read from the clock each time, so an example left open across midnight is not a day stale. */
    private fun refresh(state: BillingCutoffUiState): BillingCutoffUiState {
        val today = LocalDate.now(clock)
        return state.copy(
            today = today,
            exampleMonth = state.typedDay?.let { DefaultPeriod.defaultFor(today, it) },
        )
    }

    private companion object {
        const val TAG = "BillingCutoff"
        const val MAX_DIGITS = 2
    }
}
