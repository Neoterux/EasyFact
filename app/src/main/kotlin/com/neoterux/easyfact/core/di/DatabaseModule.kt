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

package com.neoterux.easyfact.core.di

import android.content.Context
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.data.local.settings.AppSettingsDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

/**
 * Provides the Room database.
 *
 * The file lives at an absolute path inside the app's no-backup files directory, which the platform excludes from backup
 * regardless of the backup rule files. The journal is TRUNCATE (one writer, one connection: ample for a
 * few writes a month) and `synchronous` is FULL, so a committed counter survives power loss. There is
 * deliberately no destructive-migration fallback: it would silently erase the invoice counters.
 */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    private const val DATABASE_FILE = "easyfact.db"

    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder<AppDatabase>(
            context,
            File(context.noBackupFilesDir, DATABASE_FILE).absolutePath,
        )
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .addCallback(
                object : RoomDatabase.Callback() {
                    override suspend fun onOpen(connection: SQLiteConnection) {
                        connection.execSQL("PRAGMA synchronous = FULL")
                    }
                },
            )
            .build()

    @Provides
    fun appSettingsDao(database: AppDatabase): AppSettingsDao = database.appSettingsDao()
}
