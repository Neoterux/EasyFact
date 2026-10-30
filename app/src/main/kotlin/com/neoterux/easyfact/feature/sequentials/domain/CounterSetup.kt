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

import androidx.room3.withWriteTransaction
import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.data.local.sequence.CounterAdjustmentEntity
import com.neoterux.easyfact.data.local.sequence.SequenceCounterEntity
import com.neoterux.easyfact.data.local.sequence.SequenceDao
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.CounterEdit
import com.neoterux.easyfact.invoicing.setup.CounterEditError
import com.neoterux.easyfact.invoicing.setup.CounterHealth
import com.neoterux.easyfact.invoicing.setup.CounterKey
import com.neoterux.easyfact.invoicing.setup.SequentialRules
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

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

    /** The raise skips [gapSize] sequentials and the caller did not confirm it; nothing was written. */
    data class GapNeedsConfirmation(val gapSize: Long) : CounterSaveError

    /** The counter moved between the read and the write; nothing was written. */
    data object Conflict : CounterSaveError

    /** Something threw; the transaction rolled back and nothing changed. */
    data object RolledBack : CounterSaveError
}

/**
 * Configures a counter (SETUP-13, D-20, D-21, owner decision Q3).
 *
 * The stored number is the **last used**, so the next sequential is always that plus one (D-20). A counter
 * with no ledger rows may be set freely, lowering included; once a document was issued under its key it may
 * only be raised, and a raise that skips sequentials needs the caller's explicit confirmation (D-21, Q3). The
 * rule itself is `SequentialRules.validateEdit`; this class only reads its inputs, applies the verdict and
 * writes the audit row.
 *
 * Every edit runs in ONE write transaction: the counter and ledger reads, the verdict, the counter write and
 * the append-only `counter_adjustment` row (before and after) either all happen or none do. Nothing here
 * deletes a counter, ledger or adjustment row. This class does not log; the typed result carries every outcome.
 */
@Singleton
class CounterSetup @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
) {

    /**
     * The counter for [key], or `null` while it was never configured. Read in one transaction so a concurrent
     * allocation can never show the counter and the ledger at two different moments.
     */
    suspend fun snapshot(key: CounterKey): CounterSnapshot? {
        val dao = db.sequenceDao()
        return db.withWriteTransaction<CounterSnapshot?> { dao.snapshotOf(key) }
    }

    /** The counter for [key] as it changes: each allocation or edit moves the counter row and re-emits. */
    fun observe(key: CounterKey): Flow<CounterSnapshot?> {
        val dao = db.sequenceDao()
        return dao.observeCounter(key.environment.code, key.documentType, key.establishment, key.emissionPoint)
            .map { counter -> counter?.let { dao.snapshotOf(key, it) } }
    }

    /**
     * Sets the counter for [key] so that its last used number is [newLastUsed].
     *
     * A raise past the highest issued number leaves [CounterEdit.RaiseWithGap] sequentials unused for good, so
     * it is applied only when [gapConfirmed] is `true`; otherwise it returns [CounterSaveError.GapNeedsConfirmation]
     * and writes nothing. Saving the current value changes nothing and adds no audit row.
     */
    suspend fun save(
        key: CounterKey,
        newLastUsed: Long,
        gapConfirmed: Boolean,
    ): Outcome<CounterEdit, CounterSaveError> {
        // Captured before the lambda: inside it the receiver is a transaction scope, not the database.
        val dao = db.sequenceDao()
        val now = clock.millis()
        return try {
            db.withWriteTransaction<Outcome<CounterEdit, CounterSaveError>> {
                val current = dao.counter(key.environment.code, key.documentType, key.establishment, key.emissionPoint)
                val maxIssued = dao.maxIssued(key.environment.code, key.documentType, key.establishment, key.emissionPoint) ?: 0L
                val hasRows = dao.hasLedgerRows(key.environment.code, key.documentType, key.establishment, key.emissionPoint)
                val edit = when (
                    val verdict = SequentialRules.validateEdit(current?.lastUsed, hasRows, maxIssued, newLastUsed)
                ) {
                    is Outcome.Err -> return@withWriteTransaction Outcome.Err(CounterSaveError.Rule(verdict.error))
                    is Outcome.Ok -> verdict.value
                }
                if (edit is CounterEdit.RaiseWithGap && !gapConfirmed) {
                    return@withWriteTransaction Outcome.Err(CounterSaveError.GapNeedsConfirmation(edit.gapSize))
                }
                val kind = when (edit) {
                    CounterEdit.Unchanged -> return@withWriteTransaction Outcome.Ok(edit)
                    CounterEdit.Initial -> KIND_INITIAL
                    CounterEdit.Lower -> KIND_LOWERED
                    CounterEdit.Raise -> KIND_RAISED
                    is CounterEdit.RaiseWithGap -> KIND_RAISED_WITH_GAP
                }
                if (current == null) {
                    dao.insertCounter(
                        SequenceCounterEntity(
                            environmentCode = key.environment.code,
                            documentType = key.documentType,
                            establishment = key.establishment,
                            emissionPoint = key.emissionPoint,
                            lastUsed = newLastUsed,
                            updatedAt = now,
                        ),
                    )
                } else if (
                    dao.advance(
                        key.environment.code,
                        key.documentType,
                        key.establishment,
                        key.emissionPoint,
                        current.lastUsed,
                        newLastUsed,
                        now,
                    ) != 1
                ) {
                    return@withWriteTransaction Outcome.Err(CounterSaveError.Conflict)
                }
                dao.insertAdjustment(
                    CounterAdjustmentEntity(
                        environmentCode = key.environment.code,
                        documentType = key.documentType,
                        establishment = key.establishment,
                        emissionPoint = key.emissionPoint,
                        kind = kind,
                        beforeLastUsed = current?.lastUsed,
                        afterLastUsed = newLastUsed,
                        at = now,
                    ),
                )
                Outcome.Ok(edit)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            // Caught outside the transaction, after Room rolled it back: nothing was written.
            Outcome.Err(CounterSaveError.RolledBack)
        }
    }

    internal companion object {
        const val KIND_INITIAL = "INITIAL"
        const val KIND_LOWERED = "LOWERED"
        const val KIND_RAISED = "RAISED"
        const val KIND_RAISED_WITH_GAP = "RAISED_WITH_GAP"
    }
}

/**
 * Reads the counter for [key], its ledger maximum and its latest acknowledgement, and judges them with
 * `SequentialRules.classify`. Callers run it inside one transaction when the three reads must agree.
 */
internal suspend fun SequenceDao.snapshotOf(key: CounterKey, counter: SequenceCounterEntity? = null): CounterSnapshot? {
    val env = key.environment.code
    val stored = counter ?: counter(env, key.documentType, key.establishment, key.emissionPoint) ?: return null
    val maxIssued = maxIssued(env, key.documentType, key.establishment, key.emissionPoint) ?: 0L
    val acknowledged = latestAdjustment(env, key.documentType, key.establishment, key.emissionPoint)?.afterLastUsed
    return CounterSnapshot(
        lastUsed = stored.lastUsed,
        maxIssued = maxIssued,
        hasLedgerRows = hasLedgerRows(env, key.documentType, key.establishment, key.emissionPoint),
        health = SequentialRules.classify(stored.lastUsed, maxIssued, acknowledged),
    )
}
