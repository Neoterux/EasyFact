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

import android.content.Context
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import java.io.File

/**
 * Builds the one shipped database configuration. The application module and the device test both call
 * this, so what the device matrix exercises is what ships.
 *
 * The file is at an absolute path ([file]), which the application keeps inside its no-backup files directory;
 * the platform excludes that directory from backup regardless of the backup rule files. The journal is
 * TRUNCATE (one writer, one connection: ample for a few writes a month) and `synchronous` is FULL, so a
 * committed counter survives power loss. The driver is the default framework one. There is deliberately no
 * destructive-migration fallback: it would silently erase the invoice counters.
 */
fun buildAppDatabase(context: Context, file: File): AppDatabase =
    Room.databaseBuilder<AppDatabase>(context, file.absolutePath)
        .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
        .addCallback(
            object : RoomDatabase.Callback() {
                override suspend fun onOpen(connection: SQLiteConnection) {
                    connection.execSQL("PRAGMA synchronous = FULL")
                }
            },
        )
        .build()
