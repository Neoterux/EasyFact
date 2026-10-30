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

package com.neoterux.easyfact.feature.sequentials

import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.data.local.sequence.CounterAdjustmentEntity
import com.neoterux.easyfact.data.local.sequence.SequenceCounterEntity
import com.neoterux.easyfact.data.local.sequence.SequenceLedgerEntity
import com.neoterux.easyfact.invoicing.setup.CounterKey

/** Synthetic in-memory database helpers shared by the counter use case tests. */
internal fun inMemoryDatabase(): AppDatabase =
    Room.inMemoryDatabaseBuilder<AppDatabase>()
        .setDriver(BundledSQLiteDriver())
        .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
        .build()

internal suspend fun AppDatabase.configure(key: CounterKey, lastUsed: Long) {
    sequenceDao().insertCounter(
        SequenceCounterEntity(
            environmentCode = key.environment.code,
            documentType = key.documentType,
            establishment = key.establishment,
            emissionPoint = key.emissionPoint,
            lastUsed = lastUsed,
            updatedAt = 0,
        ),
    )
}

/** Appends ledger rows `1..upTo` for [key], as if that many documents had been issued. */
internal suspend fun AppDatabase.issueUpTo(key: CounterKey, upTo: Long) {
    for (sequential in 1..upTo) {
        sequenceDao().insertLedger(
            SequenceLedgerEntity(
                environmentCode = key.environment.code,
                documentType = key.documentType,
                establishment = key.establishment,
                emissionPoint = key.emissionPoint,
                sequential = sequential,
                allocatedAt = 0,
            ),
        )
    }
}

internal suspend fun AppDatabase.adjust(key: CounterKey, kind: String, before: Long?, after: Long) {
    sequenceDao().insertAdjustment(
        CounterAdjustmentEntity(
            environmentCode = key.environment.code,
            documentType = key.documentType,
            establishment = key.establishment,
            emissionPoint = key.emissionPoint,
            kind = kind,
            beforeLastUsed = before,
            afterLastUsed = after,
            at = 0,
        ),
    )
}

internal suspend fun AppDatabase.lastUsed(key: CounterKey): Long? =
    sequenceDao().counter(key.environment.code, key.documentType, key.establishment, key.emissionPoint)?.lastUsed

internal suspend fun AppDatabase.latestAdjustment(key: CounterKey): CounterAdjustmentEntity? =
    sequenceDao().latestAdjustment(key.environment.code, key.documentType, key.establishment, key.emissionPoint)

/** The value, or a test failure naming that it was missing. */
internal fun <T : Any> required(value: T?): T = checkNotNull(value) { "expected a value but found none" }
