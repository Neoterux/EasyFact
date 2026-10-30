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

package com.neoterux.easyfact.feature.sequentials.domain

import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.CounterEdit
import com.neoterux.easyfact.invoicing.setup.CounterEditError
import com.neoterux.easyfact.invoicing.setup.CounterHealth
import com.neoterux.easyfact.invoicing.setup.CounterKey
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** What a counter holds right now: where it stands, what was issued, and whether the two agree. */
data class CounterSnapshot(
    val lastUsed: Long,
    val maxIssued: Long,
    val hasLedgerRows: Boolean,
    val health: CounterHealth,
)

/** Why a counter edit was not saved. */
sealed interface CounterSaveError {

    /** The rule refused the value; nothing was written. */
    data class Rule(val error: CounterEditError) : CounterSaveError

    /** The raise skips [gapSize] sequentials and the caller did not confirm it. */
    data class GapNeedsConfirmation(val gapSize: Long) : CounterSaveError

    /** The counter moved between the read and the write. */
    data object Conflict : CounterSaveError

    /** Something threw; the transaction rolled back and nothing changed. */
    data object RolledBack : CounterSaveError
}

/** Placeholder so the tests compile; replaced by the implementation. */
@Singleton
class CounterSetup @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
) {

    suspend fun snapshot(key: CounterKey): CounterSnapshot? = null

    fun observe(key: CounterKey): Flow<CounterSnapshot?> = emptyFlow()

    suspend fun save(key: CounterKey, newLastUsed: Long, gapConfirmed: Boolean): Outcome<CounterEdit, CounterSaveError> =
        Outcome.Err(CounterSaveError.Rule(CounterEditError.OutOfRange))
}
