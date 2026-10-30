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
import com.neoterux.easyfact.R
import com.neoterux.easyfact.feature.sequentials.domain.CounterSaveError
import com.neoterux.easyfact.feature.sequentials.domain.CounterSnapshot
import com.neoterux.easyfact.invoicing.setup.CorrectionError
import com.neoterux.easyfact.invoicing.setup.CounterEditError
import com.neoterux.easyfact.invoicing.setup.SequentialInputError

/*
 * One plain Spanish string per failure on the sequentials screen. Every map is an exhaustive `when` with no
 * fallback branch, so a new failure kind cannot compile until it has a text of its own. A text never shows a code
 * or an exception.
 */

/** The text for typed counter text the rules refused. */
@StringRes
fun sequentialErrorText(error: SequentialInputError): Int = when (error) {
    SequentialInputError.Empty -> R.string.sequentials_error_empty
    SequentialInputError.NotDigits -> R.string.sequentials_error_not_digits
    SequentialInputError.TooManyDigits -> R.string.sequentials_error_too_many_digits
    SequentialInputError.Exhausted -> R.string.sequentials_error_exhausted
}

/** The text for a counter edit the rules refused. */
@StringRes
fun sequentialErrorText(error: CounterEditError): Int = when (error) {
    CounterEditError.OutOfRange -> R.string.sequentials_error_out_of_range
    CounterEditError.BelowHighestIssued -> R.string.sequentials_error_below_issued
    CounterEditError.LowerAfterIssue -> R.string.sequentials_error_lower_after_issue
}

/**
 * The text for a save that did not happen. [CounterSaveError.GapNeedsConfirmation] normally opens the confirmation
 * dialog instead of showing this text; it has one so the map stays exhaustive.
 */
@StringRes
fun sequentialErrorText(error: CounterSaveError): Int = when (error) {
    is CounterSaveError.Rule -> sequentialErrorText(error.error)
    is CounterSaveError.GapNeedsConfirmation -> R.string.sequentials_error_gap_unconfirmed
    CounterSaveError.Conflict -> R.string.sequentials_error_conflict
    CounterSaveError.RolledBack -> R.string.sequentials_error_rolled_back
}

/** The text for a confirmed number the correction rule refused. */
@StringRes
fun sequentialErrorText(error: CorrectionError): Int = when (error) {
    CorrectionError.AtOrBelowHighestKnown -> R.string.counter_confirmation_error_at_or_below
    CorrectionError.OutOfRange -> R.string.counter_confirmation_error_out_of_range
}

/** The number the text of [error] names: the highest number known, or `null` when the text names none. */
fun sequentialErrorArg(error: CorrectionError, highestKnown: Long): Long? = when (error) {
    CorrectionError.AtOrBelowHighestKnown -> highestKnown
    CorrectionError.OutOfRange -> null
}

/**
 * The number the text of [error] names, taken from what the counter holds, or `null` when the text names none.
 * A text that names a number is never shown without it: when the counter was not read, it falls back to `0`.
 */
fun sequentialErrorArg(error: CounterEditError, snapshot: CounterSnapshot?): Long? = when (error) {
    CounterEditError.OutOfRange -> null
    CounterEditError.BelowHighestIssued -> snapshot?.maxIssued ?: 0L
    CounterEditError.LowerAfterIssue -> snapshot?.lastUsed ?: 0L
}
