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

import androidx.room3.withWriteTransaction
import com.neoterux.easyfact.data.local.sequence.SequenceLedgerEntity
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.CounterKey
import com.neoterux.easyfact.invoicing.setup.SequentialRules
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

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

/**
 * Allocates the next sequential of a counter exactly once (D-24).
 *
 * One write transaction reads the counter, compare-and-sets `last_used` to `last_used + 1` and appends a
 * ledger row, so the counter and the ledger can never disagree and a crash between the steps leaves neither
 * changed. The unique ledger index is the structural second guard against a duplicate number.
 *
 * The next number is the counter's own `last_used` plus one, never the highest issued plus one (PITFALLS C6):
 * a counter configured ahead of the ledger, or corrected after a rejection, must stay where the user put it.
 * A counter behind a number already issued is refused for that counter only (D-22).
 *
 * The transaction is opened with the database's own write-transaction function, not a wrapper function on a
 * DAO: wrappers deadlocked or failed on the framework driver in Room 3.0.2 and 3.0.3.
 *
 * Phase 6 inserts the invoice inside [allocate]'s `block`, so the invoice row and the sequential commit or roll
 * back together. This class does not log: the typed result carries every outcome and the caller decides.
 */
@Singleton
class SequenceAllocator @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
) {

    /**
     * Allocates the next sequential for [key].
     *
     * [block] runs inside the same transaction with the allocated number. If it throws, everything rolls back
     * and the result is [AllocationError.RolledBack]; a [CancellationException] is rethrown instead.
     */
    suspend fun allocate(key: CounterKey, block: suspend (Long) -> Unit = {}): Outcome<Long, AllocationError> {
        // Captured before the lambda: inside it the receiver is a transaction scope, not the database.
        val dao = db.sequenceDao()
        val env = key.environment.code
        val doc = key.documentType
        val estab = key.establishment
        val pto = key.emissionPoint
        val now = clock.millis()
        return try {
            db.withWriteTransaction<Outcome<Long, AllocationError>> {
                val counter = dao.counter(env, doc, estab, pto)
                    ?: return@withWriteTransaction Outcome.Err(AllocationError.NotConfigured)
                val lastUsed = counter.lastUsed
                if ((dao.maxIssued(env, doc, estab, pto) ?: 0L) > lastUsed) {
                    return@withWriteTransaction Outcome.Err(AllocationError.Discrepancy)
                }
                val next = lastUsed + 1
                if (next > SequentialRules.MAX_SEQUENTIAL) {
                    return@withWriteTransaction Outcome.Err(AllocationError.Exhausted)
                }
                if (dao.advance(env, doc, estab, pto, lastUsed, next, now) != 1) {
                    return@withWriteTransaction Outcome.Err(AllocationError.Conflict)
                }
                dao.insertLedger(
                    SequenceLedgerEntity(
                        environmentCode = env,
                        documentType = doc,
                        establishment = estab,
                        emissionPoint = pto,
                        sequential = next,
                        allocatedAt = now,
                    ),
                )
                block(next)
                Outcome.Ok(next)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            // Caught outside the transaction, after Room rolled it back: nothing was written.
            Outcome.Err(AllocationError.RolledBack)
        }
    }
}
