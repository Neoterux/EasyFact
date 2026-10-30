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
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.CounterHealth
import com.neoterux.easyfact.invoicing.setup.CounterKey
import com.neoterux.easyfact.invoicing.setup.SequentialRules
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** One counter judged against its ledger. */
data class CounterStatus(
    val key: CounterKey,
    val lastUsed: Long,
    val maxIssued: Long,
    val health: CounterHealth,
)

/**
 * The startup consistency check over every stored counter (REC-06, D-22).
 *
 * Each counter is judged on its own by `SequentialRules.classify`, from its stored last used, the highest
 * number in its own ledger (`0` with no rows) and the number its latest adjustment acknowledged. A counter in
 * discrepancy blocks issuing from that counter only (the allocator enforces it); it never changes another
 * counter's status, and a gap is a warning, not a block. The classification lives in core: this class only
 * reads and publishes.
 *
 * The three reads of all counters happen in one transaction so a concurrent allocation cannot show a counter
 * and its ledger at two different moments. Plan 04-22 runs [run] at app start on a background dispatcher;
 * this class only provides it. It does not log and never writes.
 */
@Singleton
class CounterConsistency @Inject constructor(
    private val db: AppDatabase,
) {

    private val published = MutableStateFlow<List<CounterStatus>>(emptyList())

    /** The result of the latest [run], empty until the first one finishes. */
    val report: StateFlow<List<CounterStatus>> = published

    /** Classifies every stored counter, publishes the result on [report] and returns it. */
    suspend fun run(): List<CounterStatus> {
        val dao = db.sequenceDao()
        val statuses = db.withWriteTransaction<List<CounterStatus>> {
            dao.allCounters().mapNotNull { counter ->
                // Only CounterKey values are ever written, so an unknown code cannot be stored by this app.
                val environment = Environment.entries.firstOrNull { it.code == counter.environmentCode }
                    ?: return@mapNotNull null
                val key = CounterKey(environment, counter.documentType, counter.establishment, counter.emissionPoint)
                val maxIssued = dao.maxIssued(
                    counter.environmentCode,
                    counter.documentType,
                    counter.establishment,
                    counter.emissionPoint,
                ) ?: 0L
                val acknowledged = dao.latestAdjustment(
                    counter.environmentCode,
                    counter.documentType,
                    counter.establishment,
                    counter.emissionPoint,
                )?.afterLastUsed
                CounterStatus(
                    key = key,
                    lastUsed = counter.lastUsed,
                    maxIssued = maxIssued,
                    health = SequentialRules.classify(counter.lastUsed, maxIssued, acknowledged),
                )
            }
        }.sortedWith(
            compareBy({ it.key.environment.code }, { it.key.documentType }, { it.key.establishment }, { it.key.emissionPoint }),
        )
        published.value = statuses
        return statuses
    }
}
