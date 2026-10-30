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

package com.neoterux.easyfact.core.log

import com.neoterux.easyfact.testing.SyntheticIdNumbers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins every DIAG-04 threshold on both sides: nine digits stay, ten are masked; 39 base64 characters stay,
 * 40 are a blob; 31 hex characters stay, 32 are a blob. Every identification number is built at run time
 * from [SyntheticIdNumbers], and the 49-digit run from arithmetic, so no number-shaped literal is tracked.
 */
class RedactorTest {

    private fun stars(count: Int) = "*".repeat(count)

    private fun digitsOf(length: Int): String = (0 until length).joinToString("") { ((it * 7 + 3) % 10).toString() }

    @Test
    fun aNineDigitRunIsLeftAsItIs() {
        assertEquals("sequential 000000124 issued", Redactor.redact("sequential 000000124 issued"))
    }

    @Test
    fun aTenDigitCedulaKeepsOnlyItsLastThreeDigits() {
        val cedula = SyntheticIdNumbers.cedula(2)

        assertEquals(stars(7) + cedula.takeLast(3), Redactor.redact(cedula))
    }

    @Test
    fun aThirteenDigitRucKeepsOnlyItsLastThreeDigits() {
        val ruc = SyntheticIdNumbers.privateRuc(2)

        assertEquals(stars(10) + ruc.takeLast(3), Redactor.redact(ruc))
    }

    @Test
    fun anAccessKeyShapedRunOfFortyNineDigitsKeepsOnlyItsLastThreeDigits() {
        val key = digitsOf(49)

        assertEquals(stars(46) + key.takeLast(3), Redactor.redact(key))
    }

    @Test
    fun aLongRunOfPureDigitsIsMaskedAsANumberNeverReplacedAsABlob() {
        val digits = digitsOf(64)

        assertEquals(stars(61) + digits.takeLast(3), Redactor.redact(digits))
    }

    @Test
    fun digitsTouchingLettersAreMaskedInPlaceAndTheLettersStay() {
        val ruc = SyntheticIdNumbers.privateRuc(2)

        assertEquals("RUC" + stars(10) + ruc.takeLast(3) + "abc", Redactor.redact("RUC" + ruc + "abc"))
    }

    @Test
    fun twoRunsInOneLineAreBothMasked() {
        val ruc = SyntheticIdNumbers.privateRuc(2)
        val cedula = SyntheticIdNumbers.cedula(3)

        val redacted = Redactor.redact("issuer $ruc customer $cedula")

        val expected = "issuer " + stars(10) + ruc.takeLast(3) + " customer " + stars(7) + cedula.takeLast(3)
        assertEquals(expected, redacted)
    }

    @Test
    fun maskingKeepsTheLengthOfTheInput() {
        val text = "a " + SyntheticIdNumbers.naturalRuc(4) + " b " + digitsOf(49) + " c " + digitsOf(9)

        assertEquals(text.length, Redactor.redact(text).length)
    }

    @Test
    fun aSixtyFourCharacterBase64RunBecomesABlob() {
        val blob = "QUJD".repeat(16)

        assertEquals(Redactor.BLOB, Redactor.redact(blob))
        assertEquals("key: " + Redactor.BLOB, Redactor.redact("key: $blob"))
    }

    @Test
    fun aFortyCharacterHexRunBecomesABlob() {
        assertEquals("digest " + Redactor.BLOB, Redactor.redact("digest " + "ab12".repeat(10)))
    }

    @Test
    fun theBlobBoundaryIsFortyBase64CharactersAndThirtyTwoHexCharacters() {
        val base64Thirty9 = "Q".repeat(39)
        val hexThirty1 = "ab1".repeat(10) + "c"
        val hexThirty2 = hexThirty1 + "d"

        assertEquals(base64Thirty9, Redactor.redact(base64Thirty9))
        assertEquals(hexThirty1, Redactor.redact(hexThirty1))
        assertEquals(Redactor.BLOB, Redactor.redact("Q".repeat(40)))
        assertEquals(Redactor.BLOB, Redactor.redact(hexThirty2))
    }

    @Test
    fun aBlobWithDigitsInsideIsReplacedWholeNotMaskedPartway() {
        val blob = "A" + digitsOf(30) + "B" + digitsOf(30)

        assertEquals(Redactor.BLOB, Redactor.redact(blob))
    }

    @Test
    fun anOrdinarySentenceIsUnchanged() {
        val sentence = "Import finished, 3 of 4 entries kept: the certificate is valid until the end of the year."

        assertEquals(sentence, Redactor.redact(sentence))
    }

    @Test
    fun anEmptyTextStaysEmpty() {
        assertEquals("", Redactor.redact(""))
    }

    @Test
    fun onlyAsciiDigitsCountTowardsARun() {
        val arabicIndicZeros = "٠".repeat(12)

        assertEquals(arabicIndicZeros, Redactor.redact(arabicIndicZeros))
    }

    @Test
    fun describeNamesTheClassesAndFramesButNeverTheMessages() {
        val ruc = SyntheticIdNumbers.privateRuc(2)
        val failure = IllegalStateException("outer $ruc", IllegalArgumentException("inner $ruc"))

        val described = Redactor.describe(failure)

        assertTrue(described.contains("IllegalStateException"))
        assertTrue(described.contains("IllegalArgumentException"))
        assertTrue(described.contains("at "))
        assertFalse("the RUC reached the description", described.contains(ruc))
        assertFalse("a throwable message reached the description", described.contains("outer"))
        assertFalse("a cause message reached the description", described.contains("inner"))
    }

    @Test
    fun describeStopsAfterEightCauses() {
        var chain: Throwable = IllegalStateException()
        repeat(11) { chain = RuntimeException(chain) }

        val described = Redactor.describe(chain)

        val rendered = Regex("RuntimeException|IllegalStateException").findAll(described).count()
        assertEquals("the throwable plus eight causes", 9, rendered)
    }

    @Test
    fun describeSurvivesACauseCycle() {
        val first = IllegalStateException()
        val second = IllegalArgumentException()
        first.initCause(second)
        second.initCause(first)

        val described = Redactor.describe(first)

        assertEquals(1, Regex("IllegalStateException").findAll(described).count())
        assertEquals(1, Regex("IllegalArgumentException").findAll(described).count())
    }

    @Test
    fun describeRendersAtMostTwentyFramesPerThrowable() {
        val failure = IllegalStateException()
        failure.stackTrace = Array(30) {
            StackTraceElement("com.example.Synthetic", "method$it", "Synthetic.kt", it + 1)
        }

        val described = Redactor.describe(failure)

        assertEquals(20, Regex("\n {4}at ").findAll(described).count())
        assertTrue(described.contains("... 10 more"))
    }
}
