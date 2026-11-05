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
import com.neoterux.easyfact.data.local.settings.AppSettingsEntity
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.result.Outcome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** The production lock and the stored-code edges of the environment setting (D-25, T-04-44). */
class EnvironmentRepositoryTest {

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

    /** Plants a stored code the way a past build or a hand edit could have: the default row, then the code. */
    private suspend fun plantStoredCode(code: String) {
        val dao = database.appSettingsDao()
        dao.insertDefault(AppSettingsEntity(environmentCode = code))
        dao.setEnvironmentCode(code)
    }

    private suspend fun storedCode(): String? = database.appSettingsDao().observeEnvironmentCode().first()

    @Test
    fun settingProductionOnAFreshInstallIsRefusedAndWritesNothing() = runTest {
        assertEquals(Outcome.Err(EnvironmentError.ProductionLocked), repository.set(Environment.PRODUCTION))

        assertNull(storedCode())
        assertEquals(Environment.TEST, repository.activeEnvironment.first())
    }

    @Test
    fun settingProductionAfterTestLeavesTheStoredCodeUnchanged() = runTest {
        repository.set(Environment.TEST)

        assertEquals(Outcome.Err(EnvironmentError.ProductionLocked), repository.set(Environment.PRODUCTION))

        assertEquals("1", storedCode())
    }

    @Test
    fun aStoredProductionCodeIsReadAsTest() = runTest {
        plantStoredCode("2")

        assertEquals(Environment.TEST, repository.activeEnvironment.first())
    }

    @Test
    fun aStoredUnknownCodeIsReadAsTest() = runTest {
        plantStoredCode("9")

        assertEquals(Environment.TEST, repository.activeEnvironment.first())
    }

    @Test
    fun theWrittenValueIsTheProtocolCodeStringNotAnOrdinal() = runTest {
        repository.set(Environment.TEST)

        assertEquals(Environment.TEST.code, storedCode())
        assertNotEquals(Environment.TEST.ordinal.toString(), storedCode())
    }

    @Test
    fun activeEnvironmentEmitsAgainWhenTheStoredRowChanges() = runBlocking {
        val firstSeen = CompletableDeferred<Unit>()
        val emissions = async {
            repository.activeEnvironment.onEach { firstSeen.complete(Unit) }.take(2).toList()
        }
        withTimeout(TIMEOUT_MS) { firstSeen.await() }

        plantStoredCode("9")

        assertEquals(listOf(Environment.TEST, Environment.TEST), withTimeout(TIMEOUT_MS) { emissions.await() })
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
