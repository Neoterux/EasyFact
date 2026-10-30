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

package com.neoterux.easyfact.invoicing.setup

import com.neoterux.easyfact.invoicing.result.Outcome

/** Why a confirmed next sequential was refused. */
sealed interface CorrectionError {

    /** The number is not above the highest sequential already known for this counter. */
    data object AtOrBelowHighestKnown : CorrectionError

    /** The number is beyond the last sequential an access key can hold. */
    data object OutOfRange : CorrectionError
}

/**
 * The SRI error-45 correction rule (SETUP-14, D-23).
 *
 * After the SRI says a sequential was already used, the counter changes only through [confirm], with a
 * number the user typed or explicitly accepted. [prefill] is a screen default and nothing more: no
 * function here computes a number and applies it, and [confirm] has no default for `confirmedNext`.
 */
object CounterCorrection {

    /** The suggestion a screen may show: one past [highestKnown]. It changes nothing by itself. */
    fun prefill(highestKnown: Long): Long = highestKnown + 1

    /**
     * Accepts [confirmedNext] only in `highestKnown + 1` to [SequentialRules.MAX_SEQUENTIAL] and returns the
     * last-used value to store, which is the user's number minus one.
     */
    fun confirm(highestKnown: Long, confirmedNext: Long): Outcome<Long, CorrectionError> = when {
        confirmedNext <= highestKnown -> Outcome.Err(CorrectionError.AtOrBelowHighestKnown)
        confirmedNext > SequentialRules.MAX_SEQUENTIAL -> Outcome.Err(CorrectionError.OutOfRange)
        else -> Outcome.Ok(confirmedNext - 1)
    }
}
