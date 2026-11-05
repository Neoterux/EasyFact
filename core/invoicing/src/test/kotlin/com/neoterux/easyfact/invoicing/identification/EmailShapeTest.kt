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

package com.neoterux.easyfact.invoicing.identification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** The lenient email shape check (CUST-06). Addresses are synthetic and at example.com. */
class EmailShapeTest {

    @Test
    fun valid_plainAndDecoratedAddresses() {
        for (address in listOf("customer@example.com", "a.b+c@sub.example.com", " customer@example.com ")) {
            assertEquals("valid: $address", EmailVerdict.Valid, EmailShape.check(address))
        }
    }

    @Test
    fun blank_emptyAndWhitespaceOnly() {
        assertEquals(EmailVerdict.Blank, EmailShape.check(""))
        assertEquals(EmailVerdict.Blank, EmailShape.check("   "))
        assertEquals(EmailVerdict.Blank, EmailShape.check("\t\n"))
    }

    @Test
    fun malformed_shapesNoMailSystemAccepts() {
        for (address in listOf(
            "customer", "@example.com", "customer@", "customer@example", "customer@@example.com",
            "a@b@example.com", "customer@.example.com", "customer@example..com", "customer@example.com.",
            "cus tomer@example.com", "customer@exam\tple.com", "customer@exam\u0000ple.com",
        )) {
            assertEquals("malformed: ${address.replace('\t', ' ')}", EmailVerdict.Malformed, EmailShape.check(address))
        }
    }

    @Test
    fun tooLong_reportsLimitAndActualLength() {
        val suffix = "@example.com"
        val over = "a".repeat(301 - suffix.length) + suffix
        assertEquals(301, over.length)
        assertEquals(EmailVerdict.TooLong(300, 301), EmailShape.check(over))

        val atLimit = "a".repeat(300 - suffix.length) + suffix
        assertEquals(EmailVerdict.Valid, EmailShape.check(atLimit))
    }

    @Test
    fun verdicts_neverEchoTheAddress() {
        val address = "secret.name@example.com"
        for (verdict in listOf(EmailShape.check(address), EmailShape.check("secret.name@"), EmailShape.check("s".repeat(400)))) {
            assertFalse(verdict.toString(), verdict.toString().contains("secret"))
        }
    }
}
