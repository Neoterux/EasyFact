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

package com.neoterux.easyfact.feature.customers

import com.neoterux.easyfact.data.remote.LookupFailure
import com.neoterux.easyfact.data.remote.LookupResult
import com.neoterux.easyfact.data.remote.RucRecord
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.domain.LookupState
import com.neoterux.easyfact.feature.customers.domain.LookupStateMachine
import com.neoterux.easyfact.feature.customers.domain.NameSource
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pure rules of the customer form's lookup (CUST-03, CUST-04, D-16, research Pitfall 9): when to ask, when an
 * answer still counts, and when the taxpayer's name may be written into the form.
 */
class LookupStateMachineTest {

    private val ruc = SyntheticIdNumbers.privateRuc(6)
    private val at = Instant.parse("2026-10-05T15:00:00Z")

    private fun record(name: String? = "TEST TAXPAYER S.A.", queried: String = ruc) =
        RucRecord(queried, name, "ACTIVO", "NO", "NO")

    // --- shouldLookup --------------------------------------------------------------------------------

    @Test
    fun aRucOfThirteenDigitsWithAValidCheckDigitIsLookedUp() {
        assertTrue(LookupStateMachine.shouldLookup(CustomerIdType.RUC, ruc))
    }

    @Test
    fun aRucOfTwelveDigitsIsNotLookedUp() {
        assertFalse(LookupStateMachine.shouldLookup(CustomerIdType.RUC, ruc.dropLast(1)))
    }

    @Test
    fun aRucWithAWrongCheckDigitIsNotLookedUp() {
        assertFalse(LookupStateMachine.shouldLookup(CustomerIdType.RUC, SyntheticIdNumbers.withWrongCheckDigit(ruc, 9)))
    }

    @Test
    fun noOtherTypeIsEverLookedUpEvenWithAValidRucInTheField() {
        for (type in listOf(CustomerIdType.CEDULA, CustomerIdType.PASSPORT, CustomerIdType.FOREIGN, CustomerIdType.CONSUMIDOR_FINAL)) {
            assertFalse("type $type must not be looked up", LookupStateMachine.shouldLookup(type, ruc))
        }
    }

    // --- prefillName ---------------------------------------------------------------------------------

    @Test
    fun anEmptyFieldTakesTheTaxpayersName() {
        val (name, source) = LookupStateMachine.prefillName("", NameSource.Empty, record())

        assertEquals("TEST TAXPAYER S.A.", name)
        assertEquals(NameSource.Prefilled("TEST TAXPAYER S.A."), source)
    }

    @Test
    fun aFieldStillHoldingThePreviousPrefillIsReplacedByTheNewName() {
        val (name, source) = LookupStateMachine.prefillName(
            "TEST TAXPAYER S.A.",
            NameSource.Prefilled("TEST TAXPAYER S.A."),
            record(name = "OTHER TEST TAXPAYER S.A."),
        )

        assertEquals("OTHER TEST TAXPAYER S.A.", name)
        assertEquals(NameSource.Prefilled("OTHER TEST TAXPAYER S.A."), source)
    }

    @Test
    fun aNameTheUserTypedIsNeverOverwritten() {
        val (name, source) = LookupStateMachine.prefillName("My own name", NameSource.Typed, record())

        assertEquals("My own name", name)
        assertEquals(NameSource.Typed, source)
    }

    @Test
    fun aPrefillTheUserEditedAfterwardsIsTypedTextAndStays() {
        val (name, source) = LookupStateMachine.prefillName(
            "TEST TAXPAYER S.A. (branch)",
            NameSource.Typed,
            record(name = "OTHER TEST TAXPAYER S.A."),
        )

        assertEquals("TEST TAXPAYER S.A. (branch)", name)
        assertEquals(NameSource.Typed, source)
    }

    @Test
    fun aPrefillSourceWhoseTextNoLongerMatchesTheFieldDoesNotOverwrite() {
        val (name, source) = LookupStateMachine.prefillName(
            "Something else",
            NameSource.Prefilled("TEST TAXPAYER S.A."),
            record(name = "OTHER TEST TAXPAYER S.A."),
        )

        assertEquals("Something else", name)
        assertEquals(NameSource.Prefilled("TEST TAXPAYER S.A."), source)
    }

    @Test
    fun aNameWithAControlCharacterPrefillsNothing() {
        val (name, source) = LookupStateMachine.prefillName("", NameSource.Empty, record(name = "BAD\u0007NAME"))

        assertEquals("", name)
        assertEquals(NameSource.Empty, source)
    }

    @Test
    fun aNameWithAnEmojiOrOverTheBuyerLimitPrefillsNothing() {
        val emoji = LookupStateMachine.prefillName("", NameSource.Empty, record(name = "TEST 😀"))
        val tooLong = LookupStateMachine.prefillName("", NameSource.Empty, record(name = "A".repeat(400)))

        assertEquals("" to NameSource.Empty, emoji)
        assertEquals("" to NameSource.Empty, tooLong)
    }

    @Test
    fun aRecordWithoutANamePrefillsNothing() {
        assertEquals("" to NameSource.Empty, LookupStateMachine.prefillName("", NameSource.Empty, record(name = null)))
    }

    // --- onResult ------------------------------------------------------------------------------------

    @Test
    fun aResultForAnotherRucThanTheFieldHoldsIsDiscarded() {
        val other = SyntheticIdNumbers.privateRuc(7)

        assertNull(LookupStateMachine.onResult(ruc, other, LookupResult.Found(record()), at))
        assertNull(LookupStateMachine.onResult(ruc, ruc.dropLast(1), LookupResult.Failed(LookupFailure.OFFLINE), at))
    }

    @Test
    fun aResultForTheRucInTheFieldBecomesItsState() {
        val found = LookupStateMachine.onResult(ruc, ruc, LookupResult.Found(record()), at)
        val failed = LookupStateMachine.onResult(ruc, ruc, LookupResult.Failed(LookupFailure.NOT_FOUND), at)

        assertEquals(LookupState.Found(record(), at), found)
        assertEquals(LookupState.Failed(LookupFailure.NOT_FOUND), failed)
    }

    @Test
    fun nothingSentReturnsTheBlockToWaiting() {
        assertEquals(LookupState.Waiting, LookupStateMachine.onResult(ruc, ruc, LookupResult.NotSent, at))
    }

    // --- onNameTyped and redaction -------------------------------------------------------------------

    @Test
    fun typingAnEmptyNameLeavesTheFieldEmptyAndAnyTextIsTyped() {
        assertEquals(NameSource.Empty, LookupStateMachine.onNameTyped(""))
        assertEquals(NameSource.Typed, LookupStateMachine.onNameTyped("a"))
    }

    @Test
    fun statesHoldingAnIdentificationOrANameNeverPrintThem() {
        val texts = listOf(
            LookupState.Running(ruc).toString(),
            LookupState.Found(record(), at).toString(),
            NameSource.Prefilled("TEST TAXPAYER S.A.").toString(),
        )

        for (text in texts) {
            assertFalse("a state printed its content: $text", text.contains(ruc) || text.contains("TAXPAYER"))
        }
    }
}
