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

import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.result.Outcome
import java.util.Locale

/**
 * One sequential counter: the document type, establishment and emission point within an environment (D-21).
 *
 * The key is one-way: a counter is addressed by these four values and never derived from an issued number.
 * The four codes are not identity data, so [toString] renders them.
 */
data class CounterKey(
    val environment: Environment,
    val documentType: String,
    val establishment: String,
    val emissionPoint: String,
) {
    override fun toString(): String = "CounterKey(${environment.code}/$documentType/$establishment/$emissionPoint)"

    companion object {
        /** `codDoc` of a factura. */
        const val FACTURA = "01"
    }
}

/** Why typed counter text was refused before it was parsed (SETUP-14 precision edge). */
sealed interface SequentialInputError {

    /** Nothing was typed. */
    data object Empty : SequentialInputError

    /** The text holds something other than the ASCII digits `0` to `9`. */
    data object NotDigits : SequentialInputError

    /** More than nine digits, refused by length so no overflow or rounding can occur. */
    data object TooManyDigits : SequentialInputError

    /** The value leaves no sequential to issue next. */
    data object Exhausted : SequentialInputError
}

/** What an accepted counter edit does to the counter. */
sealed interface CounterEdit {

    /** The counter had no value yet. */
    data object Initial : CounterEdit

    /** The new value equals the current one. */
    data object Unchanged : CounterEdit

    /** The counter is lowered; only possible while it has no ledger rows (Q3). */
    data object Lower : CounterEdit

    /** The counter is raised without leaving a gap after the highest issued. */
    data object Raise : CounterEdit

    /** The counter is raised past the highest issued, skipping [gapSize] sequentials; needs confirmation. */
    data class RaiseWithGap(val gapSize: Long) : CounterEdit
}

/** Why a counter edit was refused. */
sealed interface CounterEditError {

    /** The value is outside `0` to [SequentialRules.MAX_LAST_USED]. */
    data object OutOfRange : CounterEditError

    /** The value is below the highest number already issued for this counter. */
    data object BelowHighestIssued : CounterEditError

    /** The value would lower a counter that has issued documents. */
    data object LowerAfterIssue : CounterEditError
}

/** The health of one counter against its ledger (REC-06, D-22). */
enum class CounterHealth {
    /** The counter and the ledger agree, or a gap was acknowledged. */
    OK,

    /** The counter is ahead of the ledger without an acknowledgement: a warning. */
    GAP,

    /** The counter is behind a number already issued: issuing from this counter is blocked. */
    DISCREPANCY,

    /** The last sequential has been used. */
    EXHAUSTED,
}

/**
 * Pure counter rules (SETUP-13, SETUP-14, REC-06).
 *
 * D-20: the stored number is the **last used**, so the next is always that plus one; a fresh counter
 * stores `0`. The next is never derived from the ledger by taking its highest row plus one (PITFALLS C6):
 * a counter configured ahead of the ledger, or after a correction, must stay where the user put it.
 *
 * D-22: a discrepancy blocks that counter only, a gap is a warning, and a gap the latest adjustment
 * acknowledged is healthy. Owner decision Q3: while a counter has no ledger rows it may be set freely,
 * lowering included; once it has rows it may only be raised.
 */
object SequentialRules {

    /** The first sequential a counter can issue. */
    const val MIN_SEQUENTIAL = 1L

    /** The largest sequential: the access key holds nine digits, so 999,999,999 is the last one. */
    const val MAX_SEQUENTIAL = 999_999_999L

    /** The largest stored last-used value: it still leaves [MAX_SEQUENTIAL] to issue. */
    const val MAX_LAST_USED = MAX_SEQUENTIAL - 1

    private const val SEQUENTIAL_DIGITS = 9

    /** `estab-ptoEmi-sequential`, the sequential zero-padded to nine digits (D-20). */
    fun preview(establishment: String, emissionPoint: String, next: Long): String =
        String.format(Locale.ROOT, "%s-%s-%09d", establishment, emissionPoint, next)

    /**
     * Reads typed text as a last-used value. Emptiness, non-digits and more than nine digits are refused
     * before any parsing, so nothing can overflow; a value that leaves no next sequential is [SequentialInputError.Exhausted].
     */
    fun parseLastUsed(text: String): Outcome<Long, SequentialInputError> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return Outcome.Err(SequentialInputError.Empty)
        // A character range, never Char.isDigit: that also accepts fullwidth and Arabic-Indic digits.
        if (trimmed.any { it !in '0'..'9' }) return Outcome.Err(SequentialInputError.NotDigits)
        if (trimmed.length > SEQUENTIAL_DIGITS) return Outcome.Err(SequentialInputError.TooManyDigits)
        val value = trimmed.toLong()
        if (value > MAX_LAST_USED) return Outcome.Err(SequentialInputError.Exhausted)
        return Outcome.Ok(value)
    }

    /**
     * Judges an edit of the counter to [newLastUsed] (D-21).
     *
     * [currentLastUsed] is `null` for a counter never set. [hasLedgerRows] says whether any document was
     * issued under this counter's key; [maxIssued] is the highest issued number, `0` with no rows.
     */
    fun validateEdit(
        currentLastUsed: Long?,
        hasLedgerRows: Boolean,
        maxIssued: Long,
        newLastUsed: Long,
    ): Outcome<CounterEdit, CounterEditError> {
        if (newLastUsed < 0 || newLastUsed > MAX_LAST_USED) return Outcome.Err(CounterEditError.OutOfRange)
        if (currentLastUsed == null) return Outcome.Ok(CounterEdit.Initial)
        if (!hasLedgerRows) {
            return Outcome.Ok(
                when {
                    newLastUsed < currentLastUsed -> CounterEdit.Lower
                    newLastUsed > currentLastUsed -> CounterEdit.Raise
                    else -> CounterEdit.Unchanged
                },
            )
        }
        // A discrepancy (current below maxIssued) is corrected upward, so it is not a lowering.
        return when {
            newLastUsed < maxIssued -> Outcome.Err(CounterEditError.BelowHighestIssued)
            newLastUsed < currentLastUsed -> Outcome.Err(CounterEditError.LowerAfterIssue)
            newLastUsed == currentLastUsed -> Outcome.Ok(CounterEdit.Unchanged)
            newLastUsed > maxIssued -> Outcome.Ok(CounterEdit.RaiseWithGap(newLastUsed - maxIssued))
            else -> Outcome.Ok(CounterEdit.Raise)
        }
    }

    /**
     * Classifies a counter against its ledger (REC-06). [acknowledgedLastUsed] is the value the latest
     * adjustment confirmed, or `null` when none did.
     */
    fun classify(lastUsed: Long, maxIssued: Long, acknowledgedLastUsed: Long?): CounterHealth = when {
        lastUsed >= MAX_SEQUENTIAL -> CounterHealth.EXHAUSTED
        lastUsed < maxIssued -> CounterHealth.DISCREPANCY
        lastUsed == maxIssued -> CounterHealth.OK
        acknowledgedLastUsed == lastUsed -> CounterHealth.OK
        else -> CounterHealth.GAP
    }
}
