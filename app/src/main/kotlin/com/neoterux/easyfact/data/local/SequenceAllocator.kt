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

package com.neoterux.easyfact.data.local

import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.CounterKey
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

/** Why a sequential could not be allocated. Every one is decided before or around the write, never guessed. */
sealed interface AllocationError {

    /** The counter has not been configured: there is no row for the key. */
    data object NotConfigured : AllocationError

    /** The counter is behind a number already issued; issuing from it is blocked (D-22). */
    data object Discrepancy : AllocationError

    /** The last sequential has been used. */
    data object Exhausted : AllocationError

    /** Another writer moved the counter between the read and the update. */
    data object Conflict : AllocationError

    /** Something threw inside the allocation; the transaction rolled back and nothing changed. */
    data object RolledBack : AllocationError
}

/** Allocates the next sequential of a counter. Stub for the failing tracer. */
@Singleton
class SequenceAllocator @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
) {

    suspend fun allocate(key: CounterKey, block: suspend (Long) -> Unit = {}): Outcome<Long, AllocationError> =
        Outcome.Err(AllocationError.NotConfigured)
}
