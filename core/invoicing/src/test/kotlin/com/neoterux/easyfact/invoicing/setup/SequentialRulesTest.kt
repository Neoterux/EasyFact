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

package com.neoterux.easyfact.invoicing.setup

import com.neoterux.easyfact.invoicing.result.Outcome
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The sequential counter rules (SETUP-13, SETUP-14, REC-06; D-20 to D-22; owner decision Q3). The stored
 * number is the last one used, so the next is always that plus one.
 */
class SequentialRulesTest {

    private fun edit(current: Long?, ledger: Boolean, maxIssued: Long, new: Long) =
        SequentialRules.validateEdit(current, ledger, maxIssued, new)

    @Test
    fun previewJoinsEstablishmentEmissionPointAndAPaddedSequential() {
        assertEquals("001-001-000000124", SequentialRules.preview("001", "001", 124))
        assertEquals("002-010-000000001", SequentialRules.preview("002", "010", 1))
    }

    @Test
    fun theNextAfterAZeroLastUsedIsOne() {
        assertEquals(Outcome.Ok(0L), SequentialRules.parseLastUsed("0"))
        assertEquals("001-001-000000001", SequentialRules.preview("001", "001", 0L + 1))
    }

    @Test
    fun parseLastUsedReadsAsciiDigitsWithinTheBound() {
        assertEquals(Outcome.Ok(124L), SequentialRules.parseLastUsed("124"))
        assertEquals(Outcome.Ok(124L), SequentialRules.parseLastUsed(" 124 "))
        assertEquals(Outcome.Ok(999_999_998L), SequentialRules.parseLastUsed("999999998"))
    }

    @Test
    fun parseLastUsedRefusesEmptyAndNonDigitText() {
        assertEquals(Outcome.Err(SequentialInputError.Empty), SequentialRules.parseLastUsed(""))
        assertEquals(Outcome.Err(SequentialInputError.Empty), SequentialRules.parseLastUsed("   "))
        assertEquals(Outcome.Err(SequentialInputError.NotDigits), SequentialRules.parseLastUsed("12a"))
        assertEquals(Outcome.Err(SequentialInputError.NotDigits), SequentialRules.parseLastUsed("-5"))
        assertEquals(Outcome.Err(SequentialInputError.NotDigits), SequentialRules.parseLastUsed("１２"))
    }

    @Test
    fun parseLastUsedRefusesMoreThanNineDigitsBeforeParsing() {
        assertEquals(Outcome.Err(SequentialInputError.TooManyDigits), SequentialRules.parseLastUsed("1".repeat(10)))
        // Far past Long.MAX_VALUE: it must be refused by length, never reach toLong().
        assertEquals(Outcome.Err(SequentialInputError.TooManyDigits), SequentialRules.parseLastUsed("9".repeat(40)))
    }

    @Test
    fun parseLastUsedRefusesALastUsedWhoseNextWouldExceedTheBound() {
        assertEquals(Outcome.Err(SequentialInputError.Exhausted), SequentialRules.parseLastUsed("999999999"))
    }

    @Test
    fun withoutLedgerRowsTheCounterMayBeLoweredRaisedOrLeftAlone() {
        assertEquals(Outcome.Ok(CounterEdit.Lower), edit(current = 50, ledger = false, maxIssued = 0, new = 10))
        assertEquals(Outcome.Ok(CounterEdit.Raise), edit(current = 50, ledger = false, maxIssued = 0, new = 60))
        assertEquals(Outcome.Ok(CounterEdit.Unchanged), edit(current = 50, ledger = false, maxIssued = 0, new = 50))
    }

    @Test
    fun anUnsetCounterTakesAnyValueInRange() {
        assertEquals(Outcome.Ok(CounterEdit.Initial), edit(current = null, ledger = false, maxIssued = 0, new = 0))
        assertEquals(Outcome.Ok(CounterEdit.Initial), edit(current = null, ledger = false, maxIssued = 0, new = 999_999_998))
    }

    @Test
    fun aValueOutsideTheRangeIsRefusedWhateverTheLedger() {
        assertEquals(Outcome.Err(CounterEditError.OutOfRange), edit(null, false, 0, -1))
        assertEquals(Outcome.Err(CounterEditError.OutOfRange), edit(50, false, 0, 999_999_999))
        assertEquals(Outcome.Err(CounterEditError.OutOfRange), edit(50, true, 10, 1_000_000_000))
    }

    @Test
    fun withLedgerRowsALastUsedBelowTheHighestIssuedIsRefused() {
        assertEquals(Outcome.Err(CounterEditError.BelowHighestIssued), edit(current = 10, ledger = true, maxIssued = 10, new = 9))
    }

    @Test
    fun withLedgerRowsTheHighestIssuedItselfIsAContiguousNoOp() {
        assertEquals(Outcome.Ok(CounterEdit.Unchanged), edit(current = 10, ledger = true, maxIssued = 10, new = 10))
    }

    @Test
    fun withLedgerRowsARaiseBeyondTheHighestIssuedNeedsAGapConfirmation() {
        assertEquals(Outcome.Ok(CounterEdit.RaiseWithGap(1)), edit(current = 10, ledger = true, maxIssued = 10, new = 11))
        assertEquals(Outcome.Ok(CounterEdit.RaiseWithGap(40)), edit(current = 10, ledger = true, maxIssued = 10, new = 50))
    }

    @Test
    fun anAcknowledgedGapCannotBeLoweredBackOnceIssued() {
        assertEquals(Outcome.Err(CounterEditError.LowerAfterIssue), edit(current = 12, ledger = true, maxIssued = 10, new = 11))
    }

    @Test
    fun aDiscrepancyIsCorrectedUpwardWithoutCountingAsLowering() {
        // The counter says 5 but 10 was issued: setting it to 10 is a raise that repairs the counter.
        assertEquals(Outcome.Ok(CounterEdit.Raise), edit(current = 5, ledger = true, maxIssued = 10, new = 10))
    }

    @Test
    fun classifyFlagsADiscrepancyWhenLastUsedIsBelowTheHighestIssued() {
        assertEquals(CounterHealth.DISCREPANCY, SequentialRules.classify(5, 10, null))
    }

    @Test
    fun classifyIsOkWhenLastUsedEqualsTheHighestIssued() {
        assertEquals(CounterHealth.OK, SequentialRules.classify(10, 10, null))
    }

    @Test
    fun classifyFlagsAGapUnlessTheLatestAdjustmentAcknowledgedIt() {
        assertEquals(CounterHealth.GAP, SequentialRules.classify(15, 10, null))
        assertEquals(CounterHealth.OK, SequentialRules.classify(15, 10, 15))
        assertEquals(CounterHealth.GAP, SequentialRules.classify(15, 10, 12))
    }

    @Test
    fun aFreshCounterConfiguredAheadOfAnEmptyLedgerIsOkWhenAcknowledged() {
        assertEquals(CounterHealth.OK, SequentialRules.classify(50, 0, 50))
    }

    @Test
    fun classifyReportsExhaustedAtTheLastSequentialWhateverElse() {
        assertEquals(CounterHealth.EXHAUSTED, SequentialRules.classify(999_999_999, 0, null))
        assertEquals(CounterHealth.EXHAUSTED, SequentialRules.classify(999_999_999, 999_999_999, 999_999_999))
    }
}
