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

package com.neoterux.easyfact.data.repository

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.result.Outcome
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** Tracer: a real Room database (host JVM, bundled driver) behind a real [EnvironmentRepository]. */
class EnvironmentRepositoryTracerTest {

    private lateinit var database: AppDatabase
    private lateinit var repository: EnvironmentRepository

    @Before
    fun open() {
        database = Room.inMemoryDatabaseBuilder<AppDatabase>()
            .setDriver(BundledSQLiteDriver())
            .build()
        repository = EnvironmentRepository(database.appSettingsDao())
    }

    @After
    fun close() = database.close()

    @Test
    fun freshInstallReadsTestAndStoresNothing() = runTest {
        assertEquals(Environment.TEST, repository.activeEnvironment.first())
        assertNull(database.appSettingsDao().observeEnvironmentCode().first())
    }

    @Test
    fun settingTestIsOkAndStoresTheProtocolCode() = runTest {
        assertEquals(Outcome.Ok(Unit), repository.set(Environment.TEST))
        assertEquals("1", database.appSettingsDao().observeEnvironmentCode().first())
    }
}
