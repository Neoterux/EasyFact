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

package com.neoterux.easyfact.feature.sequentials

import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.feature.sequentials.domain.CounterConsistency
import com.neoterux.easyfact.feature.sequentials.domain.CounterStatus
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.CounterHealth
import com.neoterux.easyfact.invoicing.setup.CounterKey
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** REC-06: every stored counter is judged on its own against its ledger (D-22). */
class StartupConsistencyCheckTest {

    private fun key(emissionPoint: String) = CounterKey(Environment.TEST, CounterKey.FACTURA, "001", emissionPoint)

    private val a = key("001")
    private val b = key("002")
    private val c = key("003")
    private val d = key("004")
    private val e = key("005")

    private lateinit var db: AppDatabase
    private lateinit var consistency: CounterConsistency

    @Before
    fun open() {
        db = inMemoryDatabase()
        consistency = CounterConsistency(db)
    }

    @After
    fun close() {
        db.close()
    }

    private suspend fun seedFiveCounters() {
        db.configure(a, lastUsed = 10)
        db.issueUpTo(a, upTo = 10)
        db.configure(b, lastUsed = 5)
        db.issueUpTo(b, upTo = 10)
        db.configure(c, lastUsed = 50)
        db.adjust(c, "INITIAL", before = null, after = 50)
        db.configure(d, lastUsed = 20)
        db.issueUpTo(d, upTo = 10)
        db.adjust(d, "RAISED_WITH_GAP", before = 10, after = 20)
        db.configure(e, lastUsed = 20)
        db.issueUpTo(e, upTo = 10)
        db.adjust(e, "INITIAL", before = null, after = 10)
    }

    private fun List<CounterStatus>.health() =
        associate { it.key to it.health }

    @Test
    fun everyCounterIsClassifiedAgainstItsOwnLedgerAndAcknowledgement() = runBlocking {
        seedFiveCounters()

        val result = consistency.run()

        assertEquals(
            mapOf(
                a to CounterHealth.OK,
                b to CounterHealth.DISCREPANCY,
                c to CounterHealth.OK,
                d to CounterHealth.OK,
                e to CounterHealth.GAP,
            ),
            result.health(),
        )
    }

    @Test
    fun theStatusCarriesTheStoredAndHighestIssuedNumbers() = runBlocking {
        seedFiveCounters()

        val statusOfB = consistency.run().single { it.key == b }

        assertEquals(5L, statusOfB.lastUsed)
        assertEquals(10L, statusOfB.maxIssued)
    }

    @Test
    fun theReportFlowPublishesTheResultOfRun() = runBlocking {
        seedFiveCounters()
        assertTrue(consistency.report.value.isEmpty())

        val result = consistency.run()

        assertEquals(result, consistency.report.value)
        assertEquals(5, consistency.report.value.size)
    }

    @Test
    fun aDiscrepancyOnOneCounterNeverChangesAnotherCountersStatus() = runBlocking {
        db.configure(a, lastUsed = 10)
        db.issueUpTo(a, upTo = 10)
        val healthyAlone = consistency.run().health()

        db.configure(b, lastUsed = 5)
        db.issueUpTo(b, upTo = 10)
        val withDiscrepancy = consistency.run().health()

        assertEquals(CounterHealth.OK, healthyAlone.getValue(a))
        assertEquals(CounterHealth.OK, withDiscrepancy.getValue(a))
        assertEquals(CounterHealth.DISCREPANCY, withDiscrepancy.getValue(b))
    }

    @Test
    fun noCountersPublishAnEmptyReport() = runBlocking {
        assertTrue(consistency.run().isEmpty())
        assertTrue(consistency.report.value.isEmpty())
    }

    @Test
    fun aCounterAtTheLastSequentialIsReportedExhausted() = runBlocking {
        db.configure(a, lastUsed = 999_999_999)

        assertEquals(CounterHealth.EXHAUSTED, consistency.run().single().health)
    }

    @Test
    fun aRunAfterACorrectionPublishesTheNewHealth() = runBlocking {
        db.configure(b, lastUsed = 5)
        db.issueUpTo(b, upTo = 10)
        assertEquals(CounterHealth.DISCREPANCY, consistency.run().single().health)

        db.sequenceDao().advance("1", CounterKey.FACTURA, "001", "002", old = 5, new = 10, at = 1)

        assertEquals(CounterHealth.OK, consistency.run().single().health)
        assertEquals(CounterHealth.OK, consistency.report.value.single().health)
    }
}
