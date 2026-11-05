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

import androidx.room3.Room
import androidx.room3.withWriteTransaction
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.neoterux.easyfact.data.local.settings.AppSettingsEntity
import com.neoterux.easyfact.data.repository.EnvironmentRepository
import com.neoterux.easyfact.invoicing.mapping.Environment
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** The environment writer and the cutoff writer are targeted updates, so neither resets the other (Pitfall 11). */
class AppSettingsWritersTest {

    private lateinit var db: AppDatabase
    private lateinit var repository: EnvironmentRepository

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
        repository = EnvironmentRepository(db.appSettingsDao())
    }

    @After
    fun close() = db.close()

    /** The cutoff writer: make sure the row exists, then set the day, in one write transaction. */
    private suspend fun setCutoffDay(day: Int) {
        val dao = db.appSettingsDao()
        db.withWriteTransaction {
            dao.insertDefault(AppSettingsEntity(environmentCode = Environment.TEST.code))
            dao.setCutoffDay(day)
        }
    }

    private suspend fun cutoff(): Int? = db.appSettingsDao().observeCutoffDay().first()

    private suspend fun code(): String? = db.appSettingsDao().observeEnvironmentCode().first()

    @Test
    fun aFreshDatabaseHasNoRow() = runBlocking {
        assertNull(cutoff())
        assertNull(code())
    }

    @Test
    fun theCutoffWriterCreatesTheRowAndTheEnvironmentWriterKeepsTheCutoff() = runBlocking {
        setCutoffDay(15)
        assertEquals("1", code())
        assertEquals(15, cutoff())

        repository.set(Environment.TEST)

        assertEquals(15, cutoff())
        assertEquals("1", code())
    }

    @Test
    fun theEnvironmentWriterCreatesTheDefaultCutoffAndTheCutoffWriterKeepsTheCode() = runBlocking {
        repository.set(Environment.TEST)
        assertEquals("1", code())
        assertEquals(AppSettingsEntity.DEFAULT_CUTOFF_DAY, cutoff())
        assertEquals(10, cutoff())

        setCutoffDay(5)

        assertEquals("1", code())
        assertEquals(5, cutoff())
    }

    @Test
    fun theTargetedWritersChangeOnlyTheirOwnColumn() = runBlocking {
        val dao = db.appSettingsDao()
        dao.insertDefault(AppSettingsEntity(environmentCode = "1"))

        assertEquals(1, dao.setCutoffDay(22))
        assertEquals("1", code())
        assertEquals(1, dao.setEnvironmentCode("9"))
        assertEquals(22, cutoff())
        assertEquals("9", code())
    }

    @Test
    fun insertDefaultNeverOverwritesAnExistingRow() = runBlocking {
        val dao = db.appSettingsDao()
        dao.insertDefault(AppSettingsEntity(environmentCode = "1", billingCutoffDay = 3))

        dao.insertDefault(AppSettingsEntity(environmentCode = "2", billingCutoffDay = 20))

        assertEquals("1", code())
        assertEquals(3, cutoff())
    }

    @Test
    fun aTargetedWriterWithNoRowChangesNothing() = runBlocking {
        val dao = db.appSettingsDao()

        assertEquals(0, dao.setCutoffDay(7))
        assertEquals(0, dao.setEnvironmentCode("1"))
        assertNull(cutoff())
    }
}
