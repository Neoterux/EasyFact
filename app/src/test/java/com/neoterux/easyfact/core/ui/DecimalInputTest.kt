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

package com.neoterux.easyfact.core.ui

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tracer of the shared UI pieces: text typed into a money or quantity field is filtered, parsed into a
 * `BigDecimal` and shown back in the es-EC money format. All on the JVM, so every rule is checked in milliseconds.
 */
class DecimalInputTest {

    @Test
    fun filterKeepsAWellFormedAmountUntouched() {
        assertEquals("12,50", DecimalInput.filter("12,50"))
        assertEquals("12.5", DecimalInput.filter("12.5"))
        assertEquals("", DecimalInput.filter(""))
    }

    @Test
    fun filterDropsAMinusSignSoANegativeValueCannotBeTyped() {
        assertEquals("3", DecimalInput.filter("-3"))
        assertEquals("3,5", DecimalInput.filter("-3,5"))
    }

    @Test
    fun filterKeepsEveryDigitAndSeparatorInOrder() {
        assertEquals("1.234,50", DecimalInput.filter("\$1.234,50"))
        assertEquals("1.234,5", DecimalInput.filter("1.234,5"))
        assertEquals("1,2,3", DecimalInput.filter("1,2,3"))
    }

    @Test
    fun filterNeverCutsAThirdDecimal() {
        assertEquals("12,345", DecimalInput.filter("12,345"))
        assertEquals("0.999", DecimalInput.filter("0.999"))
    }

    @Test
    fun filterDropsLettersAndSymbols() {
        assertEquals("7", DecimalInput.filter("abc7"))
        assertEquals("1250", DecimalInput.filter("\$1 250 USD"))
    }

    @Test
    fun filterKeepsATrailingSeparatorSoTheUserCanKeepTyping() {
        assertEquals("12,", DecimalInput.filter("12,"))
    }

    @Test
    fun filterIsIdempotent() {
        for (raw in listOf("1.234,5", "1.234,50", "-3", "12,345", "1,2,3", "abc7", "", "12,")) {
            val once = DecimalInput.filter(raw)
            assertEquals(once, DecimalInput.filter(once))
        }
    }

    @Test
    fun parseAcceptsEitherSeparator() {
        assertEquals(0, BigDecimal("12.5").compareTo(DecimalInput.parse("12,5")))
        assertEquals(0, BigDecimal("12.5").compareTo(DecimalInput.parse("12.50")))
    }

    @Test
    fun parseKeepsTheTypedScale() {
        assertEquals(BigDecimal("12.50"), DecimalInput.parse("12,50"))
    }

    @Test
    fun parseReadsZeroAsZero() {
        assertEquals(0, BigDecimal.ZERO.compareTo(DecimalInput.parse("0")))
    }

    @Test
    fun parseTreatsEmptyAndABareSeparatorAsNoValue() {
        assertNull(DecimalInput.parse(""))
        assertNull(DecimalInput.parse(","))
        assertNull(DecimalInput.parse("."))
    }

    @Test
    fun parseReadsATrailingSeparatorAsTheWholeNumber() {
        assertEquals(0, BigDecimal("12").compareTo(DecimalInput.parse("12,")))
    }

    @Test
    fun parseNeverYieldsANegativeValueEvenFromUnfilteredText() {
        val parsed = DecimalInput.parse("-3")

        assertNotNull(parsed)
        assertEquals(0, BigDecimal("3").compareTo(parsed))
    }

    @Test
    fun parseReadsGroupedInputInEitherConvention() {
        val expected = BigDecimal("1234.50")

        assertEquals(expected, DecimalInput.parse("1.234,50"))
        assertEquals(expected, DecimalInput.parse("\$1.234,50"))
        assertEquals(expected, DecimalInput.parse("1,234.50"))
    }

    @Test
    fun parseReadsSeveralGroups() {
        assertEquals(0, BigDecimal("1234567.89").compareTo(DecimalInput.parse("1.234.567,89")))
        assertEquals(0, BigDecimal("1234567").compareTo(DecimalInput.parse("1.234.567")))
        assertEquals(0, BigDecimal("1234567").compareTo(DecimalInput.parse("1,234,567")))
    }

    @Test
    fun aThirdDecimalIsFlaggedAndHasNoAmountEvenWhenItIsAZero() {
        for (text in listOf("12,345", "0.999", "1.234", "12,500")) {
            assertEquals(text, DecimalReading.TooPrecise, DecimalInput.read(text))
            assertNull(text, DecimalInput.parse(text))
            assertTrue(text, DecimalInput.isFlagged(text))
        }
    }

    @Test
    fun separatorsThatAreNeitherADecimalPointNorGroupingAreFlaggedNeverGuessed() {
        for (text in listOf("1,2,3", "12.34,5", "1.234,5,6")) {
            assertEquals(text, DecimalReading.Malformed, DecimalInput.read(text))
            assertNull(text, DecimalInput.parse(text))
            assertTrue(text, DecimalInput.isFlagged(text))
        }
    }

    @Test
    fun emptyAndATrailingSeparatorAreTypingStatesNotFlags() {
        assertEquals(DecimalReading.Empty, DecimalInput.read(""))
        assertEquals(DecimalReading.Empty, DecimalInput.read(","))
        assertFalse(DecimalInput.isFlagged(""))
        assertEquals(0, BigDecimal("12").compareTo(DecimalInput.parse("12,")))
        assertEquals(0, BigDecimal("1234").compareTo(DecimalInput.parse("1.234,")))
        assertEquals(0, BigDecimal("0.5").compareTo(DecimalInput.parse(",5")))
        assertFalse(DecimalInput.isFlagged("1.234,"))
    }

    @Test
    fun everyKeystrokePrefixOfAGroupedAmountSurvivesTheFilterAndTheLastIsTheWholeAmount() {
        val typed = "1.234,50"

        for (length in 1..typed.length) {
            val prefix = typed.substring(0, length)
            assertEquals(prefix, DecimalInput.filter(prefix))
        }
        assertEquals(BigDecimal("1234.50"), DecimalInput.parse(typed))
    }

    @Test
    fun anAmountCopiedFromTheScreenReadsBackAsTheSameAmount() {
        for (amount in listOf("0.5", "12.5", "1234.5", "1234567.89").map(::BigDecimal)) {
            val shown = MoneyFormatter.format(amount)
            val parsed = DecimalInput.parse(shown)

            assertNotNull(shown, parsed)
            assertEquals(shown, 0, amount.compareTo(parsed))
        }
    }

    @Test
    fun aStoredValueIsTooPreciseOnlyWhenItNeedsMoreThanTwoDecimals() {
        assertTrue(DecimalInput.isTooPrecise(BigDecimal("0.333")))
        assertTrue(DecimalInput.isTooPrecise(BigDecimal("12.555")))
        assertFalse(DecimalInput.isTooPrecise(BigDecimal("12.500")))
        assertFalse(DecimalInput.isTooPrecise(BigDecimal("40.00")))
        assertFalse(DecimalInput.isTooPrecise(BigDecimal("12.5")))
        assertFalse(DecimalInput.isTooPrecise(BigDecimal("3")))
    }

    @Test
    fun moneyIsShownWithTheEsEcSeparators() {
        assertEquals("\$1.234,50", MoneyFormatter.format(BigDecimal("1234.5")))
        assertEquals("\$0,00", MoneyFormatter.format(BigDecimal.ZERO))
        assertEquals("\$50,00", MoneyFormatter.format(BigDecimal("50")))
    }

    @Test
    fun moneyRoundsHalfUpToTwoDecimals() {
        assertEquals("\$0,01", MoneyFormatter.format(BigDecimal("0.005")))
        assertEquals("\$0,00", MoneyFormatter.format(BigDecimal("0.004")))
        assertEquals("\$1,01", MoneyFormatter.format(BigDecimal("1.005")))
    }

    @Test
    fun aTypedAmountRoundTripsToTheScreen() {
        val typed = DecimalInput.filter("1234,5")
        val parsed = DecimalInput.parse(typed)

        assertNotNull(parsed)
        assertEquals("\$1.234,50", MoneyFormatter.format(parsed!!))
    }
}
