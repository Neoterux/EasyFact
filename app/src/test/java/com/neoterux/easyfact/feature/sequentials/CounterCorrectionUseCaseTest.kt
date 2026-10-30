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
import com.neoterux.easyfact.feature.sequentials.domain.CorrectionMode
import com.neoterux.easyfact.feature.sequentials.domain.CounterConsistency
import com.neoterux.easyfact.feature.sequentials.domain.CounterCorrectionUseCase
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.CorrectionError
import com.neoterux.easyfact.invoicing.setup.CounterHealth
import com.neoterux.easyfact.invoicing.setup.CounterKey
import java.lang.reflect.Modifier
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** The confirm-only correction after an SRI error 45 or a REC-06 discrepancy (SETUP-14, D-23). */
class CounterCorrectionUseCaseTest {

    private val clock = Clock.fixed(Instant.parse("2026-01-15T12:00:00Z"), ZoneOffset.UTC)
    private val a = CounterKey(Environment.TEST, CounterKey.FACTURA, "001", "001")
    private val b = CounterKey(Environment.TEST, CounterKey.FACTURA, "001", "002")
    private lateinit var db: AppDatabase
    private lateinit var consistency: CounterConsistency
    private lateinit var useCase: CounterCorrectionUseCase

    @Before
    fun open() {
        db = inMemoryDatabase()
        consistency = CounterConsistency(db)
        useCase = CounterCorrectionUseCase(db, consistency, clock)
    }

    @After
    fun close() {
        db.close()
    }

    @Test
    fun aConfirmedDiscrepancyCorrectionStoresTheNumberMinusOneAndAudits() = runBlocking {
        db.configure(b, lastUsed = 5)
        db.issueUpTo(b, upTo = 10)

        val result = useCase.confirm(b, CorrectionMode.DISCREPANCY, highestKnown = 10, confirmedNext = 11)

        assertEquals(Outcome.Ok(10L), result)
        assertEquals(10L, db.lastUsed(b))
        val adjustment = required(db.latestAdjustment(b))
        assertEquals("CONFIRMED_DISCREPANCY", adjustment.kind)
        assertEquals(5L, adjustment.beforeLastUsed)
        assertEquals(10L, adjustment.afterLastUsed)
    }

    @Test
    fun aNumberAtOrBelowTheHighestKnownIsRefusedAndNothingIsWritten() = runBlocking {
        db.configure(b, lastUsed = 5)
        db.issueUpTo(b, upTo = 10)

        val result = useCase.confirm(b, CorrectionMode.DISCREPANCY, highestKnown = 10, confirmedNext = 10)

        assertEquals(Outcome.Err(CorrectionError.AtOrBelowHighestKnown), result)
        assertEquals(5L, db.lastUsed(b))
        assertNull(db.latestAdjustment(b))
    }

    @Test
    fun aConflictCorrectionStoresExactlyTheConfirmedNumberMinusOne() = runBlocking {
        db.configure(a, lastUsed = 37)

        val result = useCase.confirm(a, CorrectionMode.CONFLICT, highestKnown = 37, confirmedNext = 40)

        assertEquals(Outcome.Ok(39L), result)
        assertEquals(39L, db.lastUsed(a))
        val adjustment = required(db.latestAdjustment(a))
        assertEquals("CONFIRMED_CONFLICT", adjustment.kind)
        assertEquals(37L, adjustment.beforeLastUsed)
        assertEquals(39L, adjustment.afterLastUsed)
    }

    @Test
    fun aHighestKnownBelowTheLedgerMaximumIsRaisedToItBeforeValidation() = runBlocking {
        db.configure(a, lastUsed = 10)
        db.issueUpTo(a, upTo = 10)

        val refused = useCase.confirm(a, CorrectionMode.CONFLICT, highestKnown = 3, confirmedNext = 8)

        assertEquals(Outcome.Err(CorrectionError.AtOrBelowHighestKnown), refused)
        assertEquals(10L, db.lastUsed(a))
        assertNull(db.latestAdjustment(a))

        val accepted = useCase.confirm(a, CorrectionMode.CONFLICT, highestKnown = 3, confirmedNext = 11)

        assertEquals(Outcome.Ok(10L), accepted)
        assertEquals(10L, db.lastUsed(a))
    }

    @Test
    fun aNumberBeyondTheLastSequentialIsRefused() = runBlocking {
        db.configure(a, lastUsed = 5)

        val result = useCase.confirm(a, CorrectionMode.CONFLICT, highestKnown = 5, confirmedNext = 1_000_000_000)

        assertEquals(Outcome.Err(CorrectionError.OutOfRange), result)
        assertEquals(5L, db.lastUsed(a))
    }

    @Test
    fun afterAConfirmedCorrectionTheConsistencyReportNoLongerListsTheDiscrepancy() = runBlocking {
        db.configure(b, lastUsed = 5)
        db.issueUpTo(b, upTo = 10)
        assertEquals(CounterHealth.DISCREPANCY, consistency.run().single().health)

        useCase.confirm(b, CorrectionMode.DISCREPANCY, highestKnown = 10, confirmedNext = 11)

        assertEquals(CounterHealth.OK, consistency.report.value.single().health)
    }

    @Test
    fun aCorrectionLeavesEveryOtherCounterUntouched() = runBlocking {
        db.configure(a, lastUsed = 20)
        db.configure(b, lastUsed = 5)
        db.issueUpTo(b, upTo = 10)

        useCase.confirm(b, CorrectionMode.DISCREPANCY, highestKnown = 10, confirmedNext = 11)

        assertEquals(20L, db.lastUsed(a))
        assertNull(db.latestAdjustment(a))
    }

    @Test
    fun aCounterNeverConfiguredIsCreatedAtTheConfirmedNumberMinusOneWithAnAuditRow() = runBlocking {
        val result = useCase.confirm(a, CorrectionMode.CONFLICT, highestKnown = 0, confirmedNext = 12)

        assertEquals(Outcome.Ok(11L), result)
        assertEquals(11L, db.lastUsed(a))
        assertNull(required(db.latestAdjustment(a)).beforeLastUsed)
    }

    @Test
    fun confirmIsTheOnlyPublicWriteEntryPoint() {
        val publicMethods = CounterCorrectionUseCase::class.java.declaredMethods
            .filter { Modifier.isPublic(it.modifiers) && !it.isSynthetic }
            .map { it.name }
            .toSet()

        assertEquals(setOf("confirm"), publicMethods)
    }
}
