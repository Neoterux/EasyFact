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
 * The error-45 correction rule (SETUP-14, D-23): the only way to change a counter after a conflict is to
 * confirm a number the user supplied.
 */
class CounterCorrectionTest {

    @Test
    fun prefillSuggestsOnePastTheHighestKnown() {
        assertEquals(11L, CounterCorrection.prefill(10))
    }

    @Test
    fun confirmingTheNextAboveTheHighestKnownStoresItMinusOne() {
        assertEquals(Outcome.Ok(10L), CounterCorrection.confirm(highestKnown = 10, confirmedNext = 11))
    }

    @Test
    fun theStoredValueIsTheUsersNumberMinusOneNotThePrefill() {
        // Mutation check: a confirm that stored prefill(highestKnown) - 1 would return 10 here.
        assertEquals(Outcome.Ok(24L), CounterCorrection.confirm(highestKnown = 10, confirmedNext = 25))
    }

    @Test
    fun aConfirmedNextAtOrBelowTheHighestKnownIsRefused() {
        assertEquals(Outcome.Err(CorrectionError.AtOrBelowHighestKnown), CounterCorrection.confirm(10, 10))
        assertEquals(Outcome.Err(CorrectionError.AtOrBelowHighestKnown), CounterCorrection.confirm(10, 3))
        assertEquals(Outcome.Err(CorrectionError.AtOrBelowHighestKnown), CounterCorrection.confirm(0, 0))
    }

    @Test
    fun theLastSequentialIsAcceptedAndOnePastItIsOutOfRange() {
        assertEquals(Outcome.Ok(999_999_998L), CounterCorrection.confirm(10, 999_999_999))
        assertEquals(Outcome.Err(CorrectionError.OutOfRange), CounterCorrection.confirm(10, 1_000_000_000))
    }

    @Test
    fun aFreshCounterAcceptsOneAsTheNext() {
        assertEquals(Outcome.Ok(0L), CounterCorrection.confirm(highestKnown = 0, confirmedNext = 1))
    }
}
