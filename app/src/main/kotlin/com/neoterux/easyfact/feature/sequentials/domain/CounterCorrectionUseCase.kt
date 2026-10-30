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
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.CorrectionError
import com.neoterux.easyfact.invoicing.setup.CounterCorrection
import com.neoterux.easyfact.invoicing.setup.CounterKey
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

/** Why the counter is being corrected; it picks the audit row's kind. */
enum class CorrectionMode {
    /** The SRI rejected a sequential as already used (error 45); Phase 6 calls this with the rejected one. */
    CONFLICT,

    /** REC-06 found the counter behind a number already issued; Phase 4 reaches this from the confirmation screen. */
    DISCREPANCY,
}

/**
 * The confirm-only counter correction (SETUP-14, D-22, D-23).
 *
 * After an SRI error 45, or when the startup check finds a counter behind its ledger, the counter changes only
 * through [confirm], with a number the user typed or explicitly accepted. Nothing here computes a next
 * sequential and applies it: the suggestion a screen shows is a UI default only and is never used from this
 * class, and no parameter of [confirm] has a default.
 *
 * Everything runs in ONE write transaction: the ledger maximum is read, the caller's highest known number is
 * raised to it when lower (a conflict can never move a counter below an issued document), the core rule
 * `CounterCorrection.confirm` judges the number, and only on acceptance are `last_used` and an append-only
 * `counter_adjustment` row written, with before and after. A refusal writes nothing. If the counter was never
 * configured it is created at the confirmed value, because the user explicitly named the number.
 *
 * After a successful commit [CounterConsistency.run] republishes the per-counter report. This class does not
 * log. A failure of the storage itself (a full disk) propagates after Room rolled the transaction back.
 */
@Singleton
class CounterCorrectionUseCase @Inject constructor(
    private val db: AppDatabase,
    private val consistency: CounterConsistency,
    private val clock: Clock,
) {

    /**
     * Stores `confirmedNext - 1` as the last used number of [key] and returns it, when [confirmedNext] is above
     * the larger of [highestKnown] and the highest sequential in the ledger and within the nine-digit range.
     * Otherwise returns the refusal and changes nothing.
     */
    suspend fun confirm(
        key: CounterKey,
        mode: CorrectionMode,
        highestKnown: Long,
        confirmedNext: Long,
    ): Outcome<Long, CorrectionError> {
        // Captured before the lambda: inside it the receiver is a transaction scope, not the database.
        val dao = db.sequenceDao()
        val env = key.environment.code
        val now = clock.millis()
        val result = db.withWriteTransaction<Outcome<Long, CorrectionError>> {
            val ledgerMax = dao.maxIssued(env, key.documentType, key.establishment, key.emissionPoint) ?: 0L
            val lastUsed = when (val verdict = CounterCorrection.confirm(maxOf(highestKnown, ledgerMax), confirmedNext)) {
                is Outcome.Err -> return@withWriteTransaction verdict
                is Outcome.Ok -> verdict.value
            }
            val current = dao.counter(env, key.documentType, key.establishment, key.emissionPoint)
            if (current == null) {
                dao.insertCounter(
                    SequenceCounterEntity(
                        environmentCode = env,
                        documentType = key.documentType,
                        establishment = key.establishment,
                        emissionPoint = key.emissionPoint,
                        lastUsed = lastUsed,
                        updatedAt = now,
                    ),
                )
            } else {
                // Inside the write transaction nobody else can have moved the counter since the read above.
                check(
                    dao.advance(env, key.documentType, key.establishment, key.emissionPoint, current.lastUsed, lastUsed, now) == 1,
                ) { "counter moved inside its own write transaction" }
            }
            dao.insertAdjustment(
                CounterAdjustmentEntity(
                    environmentCode = env,
                    documentType = key.documentType,
                    establishment = key.establishment,
                    emissionPoint = key.emissionPoint,
                    kind = when (mode) {
                        CorrectionMode.CONFLICT -> KIND_CONFIRMED_CONFLICT
                        CorrectionMode.DISCREPANCY -> KIND_CONFIRMED_DISCREPANCY
                    },
                    beforeLastUsed = current?.lastUsed,
                    afterLastUsed = lastUsed,
                    at = now,
                ),
            )
            Outcome.Ok(lastUsed)
        }
        if (result is Outcome.Ok) consistency.run()
        return result
    }

    private companion object {
        const val KIND_CONFIRMED_CONFLICT = "CONFIRMED_CONFLICT"
        const val KIND_CONFIRMED_DISCREPANCY = "CONFIRMED_DISCREPANCY"
    }
}
