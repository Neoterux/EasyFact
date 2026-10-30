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

/**
 * One sequential counter: the document type, establishment and emission point within an environment (D-21).
 *
 * The key is one-way. The four codes are not identity data, so [toString] renders them.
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

/** Why typed counter text was refused before it was parsed. */
sealed interface SequentialInputError {
    data object Empty : SequentialInputError
    data object NotDigits : SequentialInputError
    data object TooManyDigits : SequentialInputError
    data object Exhausted : SequentialInputError
}

/** What an accepted counter edit does. */
sealed interface CounterEdit {
    data object Initial : CounterEdit
    data object Unchanged : CounterEdit
    data object Lower : CounterEdit
    data object Raise : CounterEdit
    data class RaiseWithGap(val gapSize: Long) : CounterEdit
}

/** Why a counter edit was refused. */
sealed interface CounterEditError {
    data object OutOfRange : CounterEditError
    data object BelowHighestIssued : CounterEditError
    data object LowerAfterIssue : CounterEditError
}

/** The health of one counter against its ledger (REC-06). */
enum class CounterHealth { OK, GAP, DISCREPANCY, EXHAUSTED }

/** Pure counter rules. */
object SequentialRules {

    const val MIN_SEQUENTIAL = 1L
    const val MAX_SEQUENTIAL = 999_999_999L
    const val MAX_LAST_USED = MAX_SEQUENTIAL - 1

    fun preview(establishment: String, emissionPoint: String, next: Long): String = ""

    fun parseLastUsed(text: String): Outcome<Long, SequentialInputError> = Outcome.Err(SequentialInputError.Empty)

    fun validateEdit(
        currentLastUsed: Long?,
        hasLedgerRows: Boolean,
        maxIssued: Long,
        newLastUsed: Long,
    ): Outcome<CounterEdit, CounterEditError> = Outcome.Err(CounterEditError.OutOfRange)

    fun classify(lastUsed: Long, maxIssued: Long, acknowledgedLastUsed: Long?): CounterHealth = CounterHealth.OK
}
