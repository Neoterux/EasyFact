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

package com.neoterux.easyfact.data.local.setup

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import kotlinx.coroutines.flow.Flow

/**
 * One self-declared setup item the user ticked. [item] is the name of a `SelfDeclaredItem`. These rows are
 * the user's own statement and never compliance data, so unticking removes the row.
 */
@Entity(tableName = "setup_ack")
data class SetupAckEntity(
    @PrimaryKey val item: String,
    @ColumnInfo(name = "acknowledged_at") val acknowledgedAt: Long,
)

@Dao
interface SetupAckDao {

    @Query("SELECT * FROM setup_ack")
    fun observeAll(): Flow<List<SetupAckEntity>>

    /**
     * Writes the whole row, replacing any existing one. A conflict-replacing insert rather than an upsert
     * annotation: the upsert adapter recognises a key conflict by the driver's exception message, which the
     * host-JVM test stubs of the platform exception class discard, so a second write could not be tested off
     * a device. Every column is always written, so the two are equivalent for this table.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: SetupAckEntity)

    @Query("DELETE FROM setup_ack WHERE item = :item")
    suspend fun remove(item: String)
}
