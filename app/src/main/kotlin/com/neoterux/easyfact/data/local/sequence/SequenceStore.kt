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

package com.neoterux.easyfact.data.local.sequence

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import kotlinx.coroutines.flow.Flow

/**
 * One counter, addressed by the four values of a `CounterKey` (D-21). [lastUsed] is the last sequential
 * issued, so the next is always one more and a fresh counter stores `0` (D-20). [environmentCode] is the
 * protocol code of the environment (`1` or `2`), never an ordinal.
 */
@Entity(
    tableName = "sequence_counter",
    primaryKeys = ["environment_code", "document_type", "establishment", "emission_point"],
)
data class SequenceCounterEntity(
    @ColumnInfo(name = "environment_code") val environmentCode: String,
    @ColumnInfo(name = "document_type") val documentType: String,
    val establishment: String,
    @ColumnInfo(name = "emission_point") val emissionPoint: String,
    @ColumnInfo(name = "last_used") val lastUsed: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/**
 * One allocation, appended in the same transaction that advanced the counter. The unique index over the key
 * and [sequential] makes a second row for the same number impossible, and the rows are the record of the
 * highest number issued (REC-06).
 */
@Entity(
    tableName = "sequence_ledger",
    indices = [
        Index(
            value = ["environment_code", "document_type", "establishment", "emission_point", "sequential"],
            unique = true,
        ),
    ],
)
data class SequenceLedgerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "environment_code") val environmentCode: String,
    @ColumnInfo(name = "document_type") val documentType: String,
    val establishment: String,
    @ColumnInfo(name = "emission_point") val emissionPoint: String,
    val sequential: Long,
    @ColumnInfo(name = "allocated_at") val allocatedAt: Long,
)

/**
 * The audit trail of every user edit to a counter. [kind] is one of INITIAL, LOWERED, RAISED,
 * RAISED_WITH_GAP, CONFIRMED_CONFLICT or CONFIRMED_DISCREPANCY.
 */
@Entity(tableName = "counter_adjustment")
data class CounterAdjustmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "environment_code") val environmentCode: String,
    @ColumnInfo(name = "document_type") val documentType: String,
    val establishment: String,
    @ColumnInfo(name = "emission_point") val emissionPoint: String,
    val kind: String,
    @ColumnInfo(name = "before_last_used") val beforeLastUsed: Long?,
    @ColumnInfo(name = "after_last_used") val afterLastUsed: Long,
    val at: Long,
)

/**
 * Counter, ledger and adjustment access. There is deliberately no row removal here: a counter and the
 * ledger behind it are compliance records and only ever grow (D-18).
 */
@Dao
interface SequenceDao {

    @Query(
        "SELECT * FROM sequence_counter WHERE environment_code = :env AND document_type = :doc " +
            "AND establishment = :estab AND emission_point = :pto",
    )
    suspend fun counter(env: String, doc: String, estab: String, pto: String): SequenceCounterEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCounter(counter: SequenceCounterEntity)

    /**
     * Compare-and-set: moves the counter from [old] to [new] only while it still holds [old]. Returns the
     * number of rows changed, so anything but `1` means another writer got there first.
     */
    @Query(
        "UPDATE sequence_counter SET last_used = :new, updated_at = :at WHERE environment_code = :env " +
            "AND document_type = :doc AND establishment = :estab AND emission_point = :pto AND last_used = :old",
    )
    suspend fun advance(
        env: String,
        doc: String,
        estab: String,
        pto: String,
        old: Long,
        new: Long,
        at: Long,
    ): Int

    /** The highest sequential in the ledger for the counter, or `null` while nothing was issued. */
    @Query(
        "SELECT MAX(sequential) FROM sequence_ledger WHERE environment_code = :env " +
            "AND document_type = :doc AND establishment = :estab AND emission_point = :pto",
    )
    suspend fun maxIssued(env: String, doc: String, estab: String, pto: String): Long?

    @Query(
        "SELECT COUNT(*) > 0 FROM sequence_ledger WHERE environment_code = :env " +
            "AND document_type = :doc AND establishment = :estab AND emission_point = :pto",
    )
    suspend fun hasLedgerRows(env: String, doc: String, estab: String, pto: String): Boolean

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLedger(row: SequenceLedgerEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAdjustment(row: CounterAdjustmentEntity)

    @Query(
        "SELECT * FROM counter_adjustment WHERE environment_code = :env AND document_type = :doc " +
            "AND establishment = :estab AND emission_point = :pto ORDER BY id DESC LIMIT 1",
    )
    suspend fun latestAdjustment(env: String, doc: String, estab: String, pto: String): CounterAdjustmentEntity?

    @Query("SELECT * FROM sequence_counter")
    suspend fun allCounters(): List<SequenceCounterEntity>

    @Query(
        "SELECT * FROM sequence_counter WHERE environment_code = :env AND document_type = :doc " +
            "AND establishment = :estab AND emission_point = :pto",
    )
    fun observeCounter(env: String, doc: String, estab: String, pto: String): Flow<SequenceCounterEntity?>
}
