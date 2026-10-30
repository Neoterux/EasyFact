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
import androidx.room3.RoomDatabase
import androidx.room3.useReaderConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.neoterux.easyfact.data.local.sequence.SequenceCounterEntity
import com.neoterux.easyfact.data.local.sequence.SequenceLedgerEntity
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.CounterKey
import com.neoterux.easyfact.invoicing.setup.SequentialRules
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** The sequential allocator: exactly once under concurrency, atomic under failure, and never past a discrepancy. */
class SequenceAllocatorTest {

    private val clock = Clock.fixed(Instant.parse("2026-01-15T12:00:00Z"), ZoneOffset.UTC)
    private val test = CounterKey(Environment.TEST, CounterKey.FACTURA, "001", "001")
    private val production = test.copy(environment = Environment.PRODUCTION)

    private val openDatabases = mutableListOf<AppDatabase>()
    private val tempFiles = mutableListOf<File>()

    private fun inMemory(): AppDatabase =
        Room.inMemoryDatabaseBuilder<AppDatabase>()
            .setDriver(BundledSQLiteDriver())
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .build()
            .also { openDatabases += it }

    private fun onFile(): AppDatabase {
        val file = File.createTempFile("allocator-test", ".db").also { tempFiles += it }
        return Room.databaseBuilder<AppDatabase>(file.absolutePath)
            .setDriver(BundledSQLiteDriver())
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .build()
            .also { openDatabases += it }
    }

    @After
    fun cleanUp() {
        openDatabases.forEach { it.close() }
        tempFiles.forEach { file ->
            file.delete()
            File(file.path + "-journal").delete()
        }
    }

    private suspend fun AppDatabase.configure(key: CounterKey, lastUsed: Long) {
        sequenceDao().insertCounter(
            SequenceCounterEntity(
                environmentCode = key.environment.code,
                documentType = key.documentType,
                establishment = key.establishment,
                emissionPoint = key.emissionPoint,
                lastUsed = lastUsed,
                updatedAt = 0,
            ),
        )
    }

    private suspend fun AppDatabase.issued(key: CounterKey, sequential: Long) {
        sequenceDao().insertLedger(
            SequenceLedgerEntity(
                environmentCode = key.environment.code,
                documentType = key.documentType,
                establishment = key.establishment,
                emissionPoint = key.emissionPoint,
                sequential = sequential,
                allocatedAt = 0,
            ),
        )
    }

    private suspend fun AppDatabase.lastUsed(key: CounterKey): Long? =
        sequenceDao().counter(key.environment.code, key.documentType, key.establishment, key.emissionPoint)?.lastUsed

    private suspend fun AppDatabase.ledgerCount(): Long =
        useReaderConnection { connection ->
            connection.usePrepared("SELECT COUNT(*) FROM sequence_ledger") { statement ->
                check(statement.step())
                statement.getLong(0)
            }
        }

    private suspend fun AppDatabase.ledgerSequentials(key: CounterKey): List<Long> =
        useReaderConnection { connection ->
            connection.usePrepared(
                "SELECT sequential FROM sequence_ledger WHERE environment_code = '${key.environment.code}' " +
                    "ORDER BY sequential",
            ) { statement ->
                buildList {
                    while (statement.step()) add(statement.getLong(0))
                }
            }
        }

    @Test
    fun twoAllocationsReturnOneThenTwoAndTheLedgerHoldsBoth() = runBlocking {
        val db = inMemory()
        db.configure(test, lastUsed = 0)
        val allocator = SequenceAllocator(db, clock)

        assertEquals(Outcome.Ok(1L), allocator.allocate(test))
        assertEquals(Outcome.Ok(2L), allocator.allocate(test))

        assertEquals(2L, db.lastUsed(test))
        assertEquals(listOf(1L, 2L), db.ledgerSequentials(test))
    }

    @Test
    fun theBlockReceivesTheAllocatedSequentialInsideTheTransaction() = runBlocking {
        val db = inMemory()
        db.configure(test, lastUsed = 41)
        val seen = mutableListOf<Long>()

        val result = SequenceAllocator(db, clock).allocate(test) { seen += it }

        assertEquals(Outcome.Ok(42L), result)
        assertEquals(listOf(42L), seen)
    }

    @Test
    fun twoHundredConcurrentAllocationsReturnExactlyOneToTwoHundred() = runBlocking {
        val db = onFile()
        db.configure(test, lastUsed = 0)
        val allocator = SequenceAllocator(db, clock)

        val results = (1..200).map { async(Dispatchers.IO) { allocator.allocate(test) } }.awaitAll()

        val numbers = results.map { (it as Outcome.Ok).value }.sorted()
        assertEquals((1L..200L).toList(), numbers)
        assertEquals(200L, db.ledgerCount())
        assertEquals(200L, db.lastUsed(test))
    }

    @Test
    fun aBlockThatThrowsRollsBackTheCounterAndTheLedger() = runBlocking {
        val db = inMemory()
        db.configure(test, lastUsed = 0)

        val result = SequenceAllocator(db, clock).allocate(test) { throw IllegalStateException("simulated crash") }

        assertEquals(Outcome.Err(AllocationError.RolledBack), result)
        assertEquals(0L, db.lastUsed(test))
        assertEquals(0L, db.ledgerCount())
    }

    @Test
    fun anAllocationAfterARolledBackOneStillStartsAtOne() = runBlocking {
        val db = inMemory()
        db.configure(test, lastUsed = 0)
        val allocator = SequenceAllocator(db, clock)
        allocator.allocate(test) { error("simulated crash") }

        assertEquals(Outcome.Ok(1L), allocator.allocate(test))
    }

    @Test
    fun cancellationIsRethrownAndNeverBecomesARolledBackResult() = runBlocking {
        val db = inMemory()
        db.configure(test, lastUsed = 0)

        assertThrows(CancellationException::class.java) {
            runBlocking { SequenceAllocator(db, clock).allocate(test) { throw CancellationException("cancelled") } }
        }

        assertEquals(0L, db.lastUsed(test))
        assertEquals(0L, db.ledgerCount())
    }

    @Test
    fun aCounterThatWasNeverConfiguredIsRefused() = runBlocking {
        val db = inMemory()

        assertEquals(Outcome.Err(AllocationError.NotConfigured), SequenceAllocator(db, clock).allocate(test))
        assertEquals(0L, db.ledgerCount())
    }

    @Test
    fun aCounterBehindALedgerRowIsADiscrepancyAndNothingIsWritten() = runBlocking {
        val db = inMemory()
        db.configure(test, lastUsed = 5)
        db.issued(test, 10)

        val result = SequenceAllocator(db, clock).allocate(test)

        assertEquals(Outcome.Err(AllocationError.Discrepancy), result)
        assertEquals(5L, db.lastUsed(test))
        assertEquals(1L, db.ledgerCount())
    }

    @Test
    fun aCounterLevelWithItsLedgerAllocatesTheNextNumber() = runBlocking {
        val db = inMemory()
        db.configure(test, lastUsed = 10)
        db.issued(test, 10)

        assertEquals(Outcome.Ok(11L), SequenceAllocator(db, clock).allocate(test))
    }

    @Test
    fun aCounterAheadOfItsLedgerKeepsWhereTheUserPutIt() = runBlocking {
        val db = inMemory()
        db.configure(test, lastUsed = 50)
        db.issued(test, 3)

        assertEquals(Outcome.Ok(51L), SequenceAllocator(db, clock).allocate(test))
    }

    @Test
    fun theLastSequentialIsIssuedAndTheOneAfterItIsRefused() = runBlocking {
        val db = inMemory()
        db.configure(test, lastUsed = SequentialRules.MAX_SEQUENTIAL - 1)
        val allocator = SequenceAllocator(db, clock)

        assertEquals(Outcome.Ok(SequentialRules.MAX_SEQUENTIAL), allocator.allocate(test))
        assertEquals(Outcome.Err(AllocationError.Exhausted), allocator.allocate(test))
        assertEquals(SequentialRules.MAX_SEQUENTIAL, db.lastUsed(test))
        assertEquals(1L, db.ledgerCount())
    }

    @Test
    fun testAndProductionCountersAreDistinctAndNeverMoveEachOther() = runBlocking {
        val db = inMemory()
        db.configure(test, lastUsed = 0)
        db.configure(production, lastUsed = 7)
        val allocator = SequenceAllocator(db, clock)

        assertEquals(Outcome.Ok(1L), allocator.allocate(test))
        assertEquals(Outcome.Ok(2L), allocator.allocate(test))

        assertEquals(7L, db.lastUsed(production))
        assertEquals(emptyList<Long>(), db.ledgerSequentials(production))
        assertEquals(Outcome.Ok(8L), allocator.allocate(production))
        assertEquals(2L, db.lastUsed(test))
    }

    @Test
    fun aDiscrepancyOnOneCounterDoesNotBlockAnother() = runBlocking {
        val db = inMemory()
        db.configure(test, lastUsed = 5)
        db.issued(test, 10)
        db.configure(production, lastUsed = 0)
        val allocator = SequenceAllocator(db, clock)

        assertEquals(Outcome.Err(AllocationError.Discrepancy), allocator.allocate(test))
        assertEquals(Outcome.Ok(1L), allocator.allocate(production))
    }

    @Test
    fun theLedgerRefusesASecondRowForTheSameNumber() = runBlocking {
        val db = inMemory()
        db.issued(test, 1)

        try {
            db.issued(test, 1)
            fail("a duplicate ledger row must be refused by the unique index")
        } catch (expected: Exception) {
            assertNotNull(expected)
        }
        assertEquals(1L, db.ledgerCount())
        assertFalse(db.ledgerSequentials(test).size > 1)
    }
}
