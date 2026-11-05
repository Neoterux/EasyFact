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

package com.neoterux.easyfact.feature.templates

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.neoterux.easyfact.feature.templates.ui.TokenChip
import com.neoterux.easyfact.feature.templates.ui.TokenInsertion
import com.neoterux.easyfact.feature.templates.ui.withToken
import com.neoterux.easyfact.invoicing.placeholder.BillingPeriod
import com.neoterux.easyfact.invoicing.placeholder.PlaceholderContext
import com.neoterux.easyfact.invoicing.placeholder.PlaceholderResolver
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The token chips write a member of the resolver's closed token set at the cursor, and the example each chip shows
 * comes from that same resolver (UI-SPEC S8.3, T-05-46).
 */
class TokenInsertionTest {

    private val october = YearMonth.of(2026, 10)

    // --- Insertion ---------------------------------------------------------------------------------

    @Test
    fun aTokenIsWrittenAtTheCursorAndTheCursorMovesAfterIt() {
        assertEquals("Servicios {MM}" to 14, TokenInsertion.insert("Servicios ", 10, 10, "{MM}"))
    }

    @Test
    fun aTokenInTheMiddleKeepsTheTextOnBothSides() {
        assertEquals("Servicios {MM} 2026" to 14, TokenInsertion.insert("Servicios  2026", 10, 10, "{MM}"))
    }

    @Test
    fun aSelectionIsReplacedByTheToken() {
        assertEquals("{YY}" to 4, TokenInsertion.insert("ab", 0, 2, "{YY}"))
    }

    @Test
    fun aBackwardSelectionIsReplacedToo() {
        assertEquals("a{YY}" to 5, TokenInsertion.insert("abc", 3, 1, "{YY}"))
    }

    @Test
    fun anEmptyTextTakesTheTokenWhole() {
        assertEquals("{YYYY}" to 6, TokenInsertion.insert("", 0, 0, "{YYYY}"))
    }

    @Test
    fun aSelectionOutsideTheTextIsClampedToIt() {
        assertEquals("ab{MM}" to 6, TokenInsertion.insert("ab", 9, 12, "{MM}"))
        assertEquals("{MM}ab" to 4, TokenInsertion.insert("ab", -3, -1, "{MM}"))
    }

    @Test
    fun theFieldValueKeepsTheNewCursorAfterTheToken() {
        val inserted = TextFieldValue("Servicios ", TextRange(10)).withToken("{MM}")

        assertEquals("Servicios {MM}", inserted.text)
        assertEquals(TextRange(14), inserted.selection)
    }

    // --- The chip definitions ----------------------------------------------------------------------

    @Test
    fun theChipsAreTheEightTokensOfTheSpecInOrder() {
        assertEquals(
            listOf(
                "{YYYY}", "{YY}", "{MM}", "{Month_name}",
                "{PERIOD_START}", "{PERIOD_END}", "{CUSTOMER_NAME}", "{CUSTOMER_ID}",
            ),
            TokenChip.entries.map { it.token },
        )
    }

    @Test
    fun everyChipTokenIsOneTheResolverRecognises() {
        val context = PlaceholderContext(BillingPeriod.ofMonth(october), customerName = "Test Customer S.A.", customerId = "9999999999001")
        for (chip in TokenChip.entries) {
            val computed = PlaceholderResolver.preview(chip.token, context)

            assertEquals("${chip.name} must raise no warning", emptyList<Any>(), computed.warnings)
            assertFalse("${chip.name} must resolve, not stay literal", computed.value.text == chip.token)
        }
    }

    @Test
    fun theSequenceTokenIsNotOffered() {
        assertFalse(TokenChip.entries.any { it.token == "{SEQ}" })
    }

    @Test
    fun theExamplesComeFromTheResolverForTheGivenMonth() {
        assertEquals("2026", TokenChip.YEAR.example(october))
        assertEquals("26", TokenChip.YEAR_SHORT.example(october))
        assertEquals("10", TokenChip.MONTH.example(october))
        assertEquals("Octubre", TokenChip.MONTH_NAME.example(october))
        assertEquals("01", TokenChip.MONTH.example(YearMonth.of(2027, 1)))
        assertEquals("27", TokenChip.YEAR_SHORT.example(YearMonth.of(2027, 1)))
    }

    @Test
    fun theChipsWithoutAnExampleShowNoneAndNeverShowCustomerData() {
        val without = TokenChip.entries.filterNot { it.hasExample }

        assertEquals(
            listOf(TokenChip.PERIOD_START, TokenChip.PERIOD_END, TokenChip.CUSTOMER_NAME, TokenChip.CUSTOMER_ID),
            without,
        )
        assertTrue(without.all { it.example(october) == null })
        assertNull(TokenChip.CUSTOMER_NAME.example(october))
    }
}
