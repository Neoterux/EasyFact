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
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import kotlinx.coroutines.flow.Flow

/**
 * The single application-settings row. [environmentCode] is the SRI protocol code of the active
 * environment (`1` or `2`), stored as text so it is the exact `Environment.code` and never an ordinal.
 * [billingCutoffDay] is the day of the month on which the worklist moves on to the next billing month
 * (D-02), a whole number from 1 to 28 that defaults to [DEFAULT_CUTOFF_DAY].
 */
@Entity(tableName = "app_settings")
data class AppSettingsEntity(
    @PrimaryKey val id: Int = 1,
    @ColumnInfo(name = "environment_code") val environmentCode: String,
    @ColumnInfo(name = "billing_cutoff_day", defaultValue = "10") val billingCutoffDay: Int = DEFAULT_CUTOFF_DAY,
) {
    companion object {
        /** The cutoff day of a fresh install; plan 05-08 asserts it equals the core `DefaultPeriod` constant. */
        const val DEFAULT_CUTOFF_DAY = 10
    }
}

/**
 * Settings access. The row has several independent writers, so none of them writes the whole row: a writer
 * calls [insertDefault] to make sure the row exists and then its own targeted update, so it can never reset a
 * column another writer owns (research Pitfall 11). The two statements need no transaction: the only state
 * between them is the default row (environment test, cutoff 10), which is itself valid.
 */
@Dao
interface AppSettingsDao {

    /** The stored environment code, or `null` while no row has been written yet. */
    @Query("SELECT environment_code FROM app_settings WHERE id = 1")
    fun observeEnvironmentCode(): Flow<String?>

    /** The stored cutoff day, or `null` while no row has been written yet. */
    @Query("SELECT billing_cutoff_day FROM app_settings WHERE id = 1")
    fun observeCutoffDay(): Flow<Int?>

    /** Creates the row from [row] when it does not exist yet and leaves an existing row untouched. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertDefault(row: AppSettingsEntity)

    @Query("UPDATE app_settings SET environment_code = :code WHERE id = 1")
    suspend fun setEnvironmentCode(code: String): Int

    @Query("UPDATE app_settings SET billing_cutoff_day = :day WHERE id = 1")
    suspend fun setCutoffDay(day: Int): Int
}
