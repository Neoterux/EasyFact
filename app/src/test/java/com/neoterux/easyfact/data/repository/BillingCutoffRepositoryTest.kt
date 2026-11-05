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
import com.neoterux.easyfact.invoicing.billing.DefaultPeriod
import com.neoterux.easyfact.invoicing.result.Outcome
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** The cutoff setting's bounds and default, and the month it picks at the boundary day (D-02, T-05-25). */
class BillingCutoffRepositoryTest {

    private val zone = ZoneId.of("America/Guayaquil")
    private lateinit var db: AppDatabase

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
    }

    @After
    fun close() = db.close()

    private fun repositoryOn(isoLocalNoon: String): BillingCutoffRepository {
        val instant = java.time.LocalDateTime.parse(isoLocalNoon).atZone(zone).toInstant()
        return BillingCutoffRepository(db, Clock.fixed(instant, zone))
    }

    @Test
    fun theCoreAndStoredDefaultsAgree() {
        assertEquals(DefaultPeriod.DEFAULT_CUTOFF_DAY, AppSettingsEntity.DEFAULT_CUTOFF_DAY)
        assertEquals(10, DefaultPeriod.DEFAULT_CUTOFF_DAY)
    }

    @Test
    fun withNothingSavedTheCutoffIsTen() = runBlocking {
        assertEquals(10, repositoryOn("2026-10-05T12:00:00").observeCutoffDay().first())
    }

    @Test
    fun theBoundsAreOneToTwentyEight() = runBlocking {
        val repository = repositoryOn("2026-10-05T12:00:00")

        assertEquals(Outcome.Err(CutoffError.OutOfRange), repository.setCutoffDay(0))
        assertEquals(Outcome.Err(CutoffError.OutOfRange), repository.setCutoffDay(29))
        assertEquals(Outcome.Err(CutoffError.OutOfRange), repository.setCutoffDay(-3))
        assertEquals(10, repository.observeCutoffDay().first())

        assertEquals(Outcome.Ok(Unit), repository.setCutoffDay(1))
        assertEquals(1, repository.observeCutoffDay().first())
        assertEquals(Outcome.Ok(Unit), repository.setCutoffDay(28))
        assertEquals(28, repository.observeCutoffDay().first())
    }

    @Test
    fun aRefusedDayLeavesTheSavedDayUntouched() = runBlocking {
        val repository = repositoryOn("2026-10-05T12:00:00")
        repository.setCutoffDay(15)

        assertEquals(Outcome.Err(CutoffError.OutOfRange), repository.setCutoffDay(30))

        assertEquals(15, repository.observeCutoffDay().first())
    }

    @Test
    fun anOutOfRangeStoredValueReadsAsTheDefault() = runBlocking {
        val dao = db.appSettingsDao()
        dao.insertDefault(AppSettingsEntity(environmentCode = "1"))
        dao.setCutoffDay(31)

        assertEquals(10, repositoryOn("2026-10-05T12:00:00").observeCutoffDay().first())
    }

    @Test
    fun savingTheCutoffDoesNotResetTheEnvironmentCode() = runBlocking {
        val dao = db.appSettingsDao()
        dao.insertDefault(AppSettingsEntity(environmentCode = "1"))

        repositoryOn("2026-10-05T12:00:00").setCutoffDay(20)

        assertEquals("1", dao.observeEnvironmentCode().first())
    }

    @Test
    fun theDefaultPeriodAtTheCutoffBoundary() = runBlocking {
        assertEquals(YearMonth.of(2026, 9), repositoryOn("2026-10-10T12:00:00").defaultPeriodNow())
        assertEquals(YearMonth.of(2026, 10), repositoryOn("2026-10-11T12:00:00").defaultPeriodNow())
    }

    @Test
    fun theDefaultPeriodFollowsTheSavedCutoff() = runBlocking {
        val repository = repositoryOn("2026-10-20T12:00:00")
        assertEquals(YearMonth.of(2026, 10), repository.observeDefaultPeriod().first())

        repository.setCutoffDay(25)

        assertEquals(YearMonth.of(2026, 9), repository.observeDefaultPeriod().first())
        assertEquals(YearMonth.of(2026, 9), repository.defaultPeriodNow())
    }

    @Test
    fun theBusinessDayIsTheGuayaquilDayNotTheUtcDay() = runBlocking {
        // 2026-10-11 02:00 UTC is still 2026-10-10 in Guayaquil (UTC-5): the cutoff day itself, so September.
        val clock = Clock.fixed(Instant.parse("2026-10-11T02:00:00Z"), zone)

        assertEquals(YearMonth.of(2026, 9), BillingCutoffRepository(db, clock).defaultPeriodNow())
    }
}
