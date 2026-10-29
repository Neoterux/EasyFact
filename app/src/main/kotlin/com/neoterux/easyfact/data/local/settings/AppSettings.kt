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

package com.neoterux.easyfact.data.local.settings

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * The single application-settings row. [environmentCode] is the SRI protocol code of the active
 * environment (`1` or `2`), stored as text so it is the exact `Environment.code` and never an ordinal.
 */
@Entity(tableName = "app_settings")
data class AppSettingsEntity(
    @PrimaryKey val id: Int = 1,
    @ColumnInfo(name = "environment_code") val environmentCode: String,
)

@Dao
interface AppSettingsDao {

    /** The stored environment code, or `null` while no row has been written yet. */
    @Query("SELECT environment_code FROM app_settings WHERE id = 1")
    fun observeEnvironmentCode(): Flow<String?>

    @Upsert
    suspend fun upsert(row: AppSettingsEntity)
}
