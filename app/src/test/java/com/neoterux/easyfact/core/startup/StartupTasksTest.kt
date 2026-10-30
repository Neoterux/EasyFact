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

package com.neoterux.easyfact.core.startup

import com.neoterux.easyfact.core.log.LogLevel
import com.neoterux.easyfact.core.log.LogSink
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.feature.sequentials.configure
import com.neoterux.easyfact.feature.sequentials.domain.CounterConsistency
import com.neoterux.easyfact.feature.sequentials.inMemoryDatabase
import com.neoterux.easyfact.feature.sequentials.issueUpTo
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.CounterHealth
import com.neoterux.easyfact.invoicing.setup.CounterKey
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The work done at every app start (REC-06, T-04-36, T-04-37): the counter consistency check and the vault's orphan
 * sweep run on the injected background dispatcher, never on the caller's thread, and one failing cannot stop the
 * other. The two jobs are fakes except where a real [CounterConsistency] is the point of the test.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StartupTasksTest {

    private class Logged(val level: LogLevel, val tag: String, val message: String)

    private val logged = mutableListOf<Logged>()
    private val logger = Logger(LogSink { level, tag, message -> synchronized(logged) { logged += Logged(level, tag, message) } })

    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private fun tasks(counterCheck: suspend () -> Unit, vaultSweep: suspend () -> Unit) =
        StartupTasks(counterCheck, vaultSweep, scope, dispatcher, logger)

    @Test
    fun launchReturnsBeforeAnyTaskRunsAndThenEachRunsOnceOnTheInjectedDispatcher() {
        val counterRuns = AtomicInteger()
        val sweepRuns = AtomicInteger()
        val startup = tasks({ counterRuns.incrementAndGet() }, { sweepRuns.incrementAndGet() })

        startup.launch()

        assertEquals("the check ran on the caller", 0, counterRuns.get())
        assertEquals("the sweep ran on the caller", 0, sweepRuns.get())

        scheduler.advanceUntilIdle()

        assertEquals(1, counterRuns.get())
        assertEquals(1, sweepRuns.get())
    }

    @Test
    fun theTasksRunOnTheThreadOfTheInjectedDispatcherNotTheCallers() {
        val executor = Executors.newSingleThreadExecutor { Thread(it, "startup-test-io") }
        val io = executor.asCoroutineDispatcher()
        try {
            // With assertions on, the coroutine debugger appends " @coroutine#N" to the thread's name while it runs.
            fun threadName() = Thread.currentThread().name.substringBefore(" @")
            val counterThread = mutableListOf<String>()
            val sweepThread = mutableListOf<String>()
            val startup = StartupTasks(
                counterCheck = { synchronized(counterThread) { counterThread += threadName() } },
                vaultSweep = { synchronized(sweepThread) { sweepThread += threadName() } },
                scope = CoroutineScope(SupervisorJob()),
                io = io,
                logger = logger,
            )

            runBlocking { startup.launch().join() }

            assertEquals(listOf("startup-test-io"), counterThread)
            assertEquals(listOf("startup-test-io"), sweepThread)
            assertNotEquals(Thread.currentThread().name, counterThread.single())
        } finally {
            io.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun aFailingCounterCheckIsLoggedByKindAndTheSweepStillRuns() {
        val sweepRuns = AtomicInteger()
        val startup = tasks({ throw IllegalStateException("counter check exploded") }, { sweepRuns.incrementAndGet() })

        startup.launch()
        scheduler.advanceUntilIdle()

        assertEquals(1, sweepRuns.get())
        val entry = logged.single()
        assertEquals(LogLevel.ERROR, entry.level)
        assertTrue(entry.message, entry.message.contains("counter consistency check"))
    }

    @Test
    fun aFailingSweepIsLoggedByKindAndTheCounterCheckStillRuns() {
        val counterRuns = AtomicInteger()
        val startup = tasks({ counterRuns.incrementAndGet() }, { throw IllegalStateException("sweep exploded") })

        startup.launch()
        scheduler.advanceUntilIdle()

        assertEquals(1, counterRuns.get())
        val entry = logged.single()
        assertEquals(LogLevel.ERROR, entry.level)
        assertTrue(entry.message, entry.message.contains("certificate orphan sweep"))
    }

    @Test
    fun aFailureMessageNeverCarriesTheFailuresOwnText() {
        val startup = tasks({ throw IllegalStateException("secret-looking text 001-002-000000011") }, {})

        startup.launch()
        scheduler.advanceUntilIdle()

        assertTrue(logged.none { it.message.contains("secret-looking") })
    }

    @Test
    fun aCancelledTaskIsNotLoggedAsAFailure() {
        val sweepRuns = AtomicInteger()
        val startup = tasks({ throw CancellationException("stopped") }, { sweepRuns.incrementAndGet() })

        startup.launch()
        scheduler.advanceUntilIdle()

        assertEquals(1, sweepRuns.get())
        assertTrue(logged.isEmpty())
    }

    @Test
    fun afterTheRunTheReportListsTheCounterInDiscrepancy() {
        val database = inMemoryDatabase()
        try {
            val counter = CounterKey(Environment.TEST, CounterKey.FACTURA, "001", "002")
            runBlocking {
                database.configure(counter, lastUsed = 3)
                database.issueUpTo(counter, upTo = 10)
            }
            val consistency = CounterConsistency(database)
            val startup = tasks({ consistency.run() }, {})

            startup.launch()
            // The check reads the database on Room's own threads and resumes on the test dispatcher: keep advancing
            // it until the report is published.
            val deadline = System.nanoTime() + 5_000_000_000L
            do {
                scheduler.advanceUntilIdle()
                if (consistency.report.value.isNotEmpty()) break
                Thread.sleep(10)
            } while (System.nanoTime() < deadline)

            val status = consistency.report.value.single()
            assertEquals(counter, status.key)
            assertEquals(CounterHealth.DISCREPANCY, status.health)
        } finally {
            database.close()
        }
    }
}
