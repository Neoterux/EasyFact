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
import com.neoterux.easyfact.feature.sequentials.domain.CounterSaveError
import com.neoterux.easyfact.feature.sequentials.domain.CounterSetup
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.CounterEdit
import com.neoterux.easyfact.invoicing.setup.CounterEditError
import com.neoterux.easyfact.invoicing.setup.CounterHealth
import com.neoterux.easyfact.invoicing.setup.CounterKey
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** Counter configuration under D-20, D-21 and owner decision Q3. */
class CounterSetupTest {

    private val clock = Clock.fixed(Instant.parse("2026-01-15T12:00:00Z"), ZoneOffset.UTC)
    private val key = CounterKey(Environment.TEST, CounterKey.FACTURA, "001", "001")
    private lateinit var db: AppDatabase
    private lateinit var setup: CounterSetup

    @Before
    fun open() {
        db = inMemoryDatabase()
        setup = CounterSetup(db, clock)
    }

    @After
    fun close() {
        db.close()
    }

    @Test
    fun aNewCounterIsStoredWithAnInitialAdjustmentAndReadsBack() = runBlocking {
        assertEquals(Outcome.Ok(CounterEdit.Initial), setup.save(key, 123, gapConfirmed = false))

        assertEquals(123L, db.lastUsed(key))
        val adjustment = required(db.latestAdjustment(key))
        assertEquals("INITIAL", adjustment.kind)
        assertNull(adjustment.beforeLastUsed)
        assertEquals(123L, adjustment.afterLastUsed)
        val snapshot = required(setup.snapshot(key))
        assertEquals(123L, snapshot.lastUsed)
        assertEquals(0L, snapshot.maxIssued)
        assertFalse(snapshot.hasLedgerRows)
        assertEquals(CounterHealth.OK, snapshot.health)
    }

    @Test
    fun aCounterWithoutLedgerRowsMayBeLowered() = runBlocking {
        setup.save(key, 123, gapConfirmed = false)

        assertEquals(Outcome.Ok(CounterEdit.Lower), setup.save(key, 50, gapConfirmed = false))

        assertEquals(50L, db.lastUsed(key))
        val adjustment = required(db.latestAdjustment(key))
        assertEquals("LOWERED", adjustment.kind)
        assertEquals(123L, adjustment.beforeLastUsed)
        assertEquals(50L, adjustment.afterLastUsed)
    }

    @Test
    fun aCounterWithIssuedRowsRefusesAValueBelowTheHighestIssuedAndWritesNothing() = runBlocking {
        db.configure(key, lastUsed = 10)
        db.issueUpTo(key, upTo = 10)

        val result = setup.save(key, 9, gapConfirmed = false)

        assertEquals(Outcome.Err(CounterSaveError.Rule(CounterEditError.BelowHighestIssued)), result)
        assertEquals(10L, db.lastUsed(key))
        assertNull(db.latestAdjustment(key))
    }

    @Test
    fun aRaiseThatLeavesAGapNeedsConfirmationAndWritesNothingWithout() = runBlocking {
        db.configure(key, lastUsed = 10)
        db.issueUpTo(key, upTo = 10)

        val result = setup.save(key, 15, gapConfirmed = false)

        assertEquals(Outcome.Err(CounterSaveError.GapNeedsConfirmation(5)), result)
        assertEquals(10L, db.lastUsed(key))
        assertNull(db.latestAdjustment(key))
    }

    @Test
    fun aConfirmedRaiseWithAGapIsAppliedAndAudited() = runBlocking {
        db.configure(key, lastUsed = 10)
        db.issueUpTo(key, upTo = 10)

        assertEquals(Outcome.Ok(CounterEdit.RaiseWithGap(5)), setup.save(key, 15, gapConfirmed = true))

        assertEquals(15L, db.lastUsed(key))
        val adjustment = required(db.latestAdjustment(key))
        assertEquals("RAISED_WITH_GAP", adjustment.kind)
        assertEquals(10L, adjustment.beforeLastUsed)
        assertEquals(15L, adjustment.afterLastUsed)
        assertEquals(CounterHealth.OK, required(setup.snapshot(key)).health)
    }

    @Test
    fun aRaiseWithoutAGapIsAppliedAsRaised() = runBlocking {
        setup.save(key, 10, gapConfirmed = false)

        assertEquals(Outcome.Ok(CounterEdit.Raise), setup.save(key, 20, gapConfirmed = false))

        assertEquals(20L, db.lastUsed(key))
        assertEquals("RAISED", required(db.latestAdjustment(key)).kind)
    }

    @Test
    fun savingTheSameValueIsUnchangedAndAddsNoAdjustment() = runBlocking {
        setup.save(key, 7, gapConfirmed = false)
        val before = required(db.latestAdjustment(key))

        assertEquals(Outcome.Ok(CounterEdit.Unchanged), setup.save(key, 7, gapConfirmed = false))

        assertEquals(before, db.latestAdjustment(key))
    }

    @Test
    fun aValueOutsideTheRangeIsRefusedAndNothingIsCreated() = runBlocking {
        val result = setup.save(key, 999_999_999, gapConfirmed = false)

        assertEquals(Outcome.Err(CounterSaveError.Rule(CounterEditError.OutOfRange)), result)
        assertNull(db.lastUsed(key))
    }

    @Test
    fun anUnconfiguredCounterHasNoSnapshotAndObserveFollowsSaves() = runBlocking {
        assertNull(setup.snapshot(key))
        assertNull(setup.observe(key).first())

        setup.save(key, 4, gapConfirmed = false)

        assertEquals(4L, required(setup.observe(key).first()).lastUsed)
    }
}
