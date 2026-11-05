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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    fun filterKeepsTheFirstSeparatorAndDropsLaterOnes() {
        assertEquals("1.23", DecimalInput.filter("1.234,5"))
        assertEquals("1,23", DecimalInput.filter("1,2,3"))
    }

    @Test
    fun filterCapsTheDecimalsAtTwo() {
        assertEquals("12,34", DecimalInput.filter("12,345"))
        assertEquals("0.99", DecimalInput.filter("0.999"))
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
        for (raw in listOf("1.234,5", "-3", "12,345", "1,2,3", "abc7", "", "12,")) {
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
