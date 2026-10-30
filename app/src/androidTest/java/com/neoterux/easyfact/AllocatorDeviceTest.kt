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

package com.neoterux.easyfact

import android.content.Context
import android.os.Build
import androidx.room3.useWriterConnection
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.neoterux.easyfact.data.local.AllocationError
import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.data.local.SequenceAllocator
import com.neoterux.easyfact.data.local.buildAppDatabase
import com.neoterux.easyfact.data.local.sequence.SequenceCounterEntity
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.CounterKey
import java.io.File
import java.time.Clock
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The allocator on the production driver (research Pitfalls 5 and 6): the host tests prove the allocation
 * logic on the bundled SQLite, this proves it on the framework SQLite of the device under test.
 *
 * The database comes from [buildAppDatabase], the same function the application module calls, so the journal
 * mode and `synchronous` pragma checked here are the shipped ones. There are no skips: a mismatch is a failure
 * whose message names the API level, which is the measurement the device matrix exists to take.
 */
@RunWith(AndroidJUnit4::class)
class AllocatorDeviceTest {

    private val key = CounterKey(Environment.TEST, CounterKey.FACTURA, "001", "001")
    private lateinit var context: Context
    private lateinit var file: File
    private lateinit var db: AppDatabase

    @Before
    fun open() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        file = File(context.noBackupFilesDir, "allocator-test-${UUID.randomUUID()}.db")
        db = buildAppDatabase(context, file)
    }

    @After
    fun close() {
        db.close()
        file.delete()
        File(file.path + "-journal").delete()
        File(file.path + "-wal").delete()
        File(file.path + "-shm").delete()
    }

    private suspend fun configure(lastUsed: Long) {
        db.sequenceDao().insertCounter(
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

    private suspend fun lastUsed(): Long? =
        db.sequenceDao().counter(key.environment.code, key.documentType, key.establishment, key.emissionPoint)?.lastUsed

    private suspend fun ledgerCount(): Long =
        db.useWriterConnection { connection ->
            connection.usePrepared("SELECT COUNT(*) FROM sequence_ledger") { statement ->
                check(statement.step())
                statement.getLong(0)
            }
        }

    @Test
    fun fiftyConcurrentAllocationsReturnExactlyOneToFifty() = runBlocking {
        configure(lastUsed = 0)
        val allocator = SequenceAllocator(db, Clock.systemUTC())

        val results = (1..50).map { async(Dispatchers.IO) { allocator.allocate(key) } }.awaitAll()

        val numbers = results.map { (it as Outcome.Ok).value }.sorted()
        assertEquals("API ${Build.VERSION.SDK_INT}", (1L..50L).toList(), numbers)
        assertEquals("API ${Build.VERSION.SDK_INT}", 50L, ledgerCount())
        assertEquals("API ${Build.VERSION.SDK_INT}", 50L, lastUsed())
    }

    @Test
    fun aThrowingBlockRollsBackTheCounterAndTheLedger() = runBlocking {
        configure(lastUsed = 0)
        val allocator = SequenceAllocator(db, Clock.systemUTC())

        val result = allocator.allocate(key) { error("simulated crash") }

        assertEquals("API ${Build.VERSION.SDK_INT}", Outcome.Err(AllocationError.RolledBack), result)
        assertEquals("API ${Build.VERSION.SDK_INT}", 0L, lastUsed())
        assertEquals("API ${Build.VERSION.SDK_INT}", 0L, ledgerCount())
        assertEquals("API ${Build.VERSION.SDK_INT}", Outcome.Ok(1L), allocator.allocate(key))
    }

    @Test
    fun theShippedConfigurationRunsWithFullSynchronousAndATruncateJournal() = runBlocking {
        val synchronous = db.useWriterConnection { connection ->
            connection.usePrepared("PRAGMA synchronous") { statement ->
                check(statement.step())
                statement.getLong(0)
            }
        }
        val journalMode = db.useWriterConnection { connection ->
            connection.usePrepared("PRAGMA journal_mode") { statement ->
                check(statement.step())
                statement.getText(0)
            }
        }

        // 2 is FULL in SQLite's numbering.
        assertEquals("PRAGMA synchronous on API ${Build.VERSION.SDK_INT}", 2L, synchronous)
        assertEquals("PRAGMA journal_mode on API ${Build.VERSION.SDK_INT}", "truncate", journalMode)
    }
}
