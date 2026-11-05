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

import com.neoterux.easyfact.feature.customers.domain.CustomerField
import com.neoterux.easyfact.feature.customers.domain.CustomerFieldError
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.domain.CustomerInput
import com.neoterux.easyfact.feature.customers.domain.CustomerValidator
import com.neoterux.easyfact.invoicing.identification.EmailVerdict
import com.neoterux.easyfact.invoicing.identification.IdentificationVerdict
import com.neoterux.easyfact.invoicing.text.SanitizerError
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every customer field rule as a typed verdict (D-15, CUST-02, CUST-05, CUST-06), on the JVM. */
class CustomerValidationTest {

    private val ruc = SyntheticIdNumbers.privateRuc(1)

    private fun input(
        type: CustomerIdType = CustomerIdType.RUC,
        identification: String = ruc,
        name: String = "Test Customer S.A.",
        email: String = "customer@example.com",
        extras: List<String> = emptyList(),
        address: String? = null,
        phone: String? = null,
        notes: String? = null,
    ) = CustomerInput(null, type, identification, name, email, extras, address, phone, notes)

    private fun errorsOf(input: CustomerInput, builtIn: Boolean = false) = CustomerValidator.validate(input, builtIn).second

    @Test
    fun aFullyValidInputHasNoErrorAndTheCleanedTextIsNfcWithFoldedSpaces() {
        val (cleaned, errors) = CustomerValidator.validate(
            input(
                name = "  Café   Test S.A. ",
                address = "Av.  Example 123",
                phone = " 022 345 678 ",
                notes = "Line one\nline two",
                email = " customer@example.com ",
                extras = listOf(" billing@example.com "),
            ),
        )

        assertTrue(errors.isEmpty())
        assertEquals("Café Test S.A.", cleaned.legalName)
        assertEquals("Av. Example 123", cleaned.address)
        assertEquals("022 345 678", cleaned.phone)
        assertEquals("Line one line two", cleaned.notes)
        assertEquals("customer@example.com", cleaned.billingEmail)
        assertEquals(listOf("billing@example.com"), cleaned.extraEmails)
    }

    @Test
    fun aRucWithAWrongCheckDigitIsBadCheckDigit() {
        assertEquals(
            listOf(CustomerFieldError.Identification(IdentificationVerdict.BadCheckDigit)),
            errorsOf(input(identification = SyntheticIdNumbers.withWrongCheckDigit(ruc, 9))),
        )
    }

    @Test
    fun aCedulaOfNineDigitsIsWrongLength() {
        val nine = SyntheticIdNumbers.cedula(1).dropLast(1)

        assertEquals(
            listOf(CustomerFieldError.Identification(IdentificationVerdict.WrongLength(expected = 10, actual = 9))),
            errorsOf(input(type = CustomerIdType.CEDULA, identification = nine)),
        )
    }

    @Test
    fun aBlankRucIsBlank() {
        assertEquals(
            listOf(CustomerFieldError.Identification(IdentificationVerdict.Blank)),
            errorsOf(input(identification = "")),
        )
    }

    @Test
    fun aRucAndACedulaAreTrimmedBeforeTheCheckAndStoredTrimmed() {
        val (cleaned, errors) = CustomerValidator.validate(input(identification = " $ruc "))

        assertTrue(errors.isEmpty())
        assertEquals(ruc, cleaned.identification)
    }

    @Test
    fun aPassportIsOnlySanitisedAndKeepsItsInnerSpace() {
        val (cleaned, errors) = CustomerValidator.validate(input(type = CustomerIdType.PASSPORT, identification = "AB 123"))

        assertTrue(errors.isEmpty())
        assertEquals("AB 123", cleaned.identification)
    }

    @Test
    fun aForeignIdentificationIsOnlySanitisedToo() {
        assertTrue(errorsOf(input(type = CustomerIdType.FOREIGN, identification = "X-1234567")).isEmpty())
    }

    @Test
    fun aPassportOfTwentyOneCharactersIsTooLong() {
        val errors = errorsOf(input(type = CustomerIdType.PASSPORT, identification = "A".repeat(21)))

        val error = errors.single() as CustomerFieldError.Text
        assertEquals(CustomerField.IDENTIFICATION, error.field)
        val tooLong = error.error as SanitizerError.TooLong
        assertEquals(20, tooLong.maxLength)
        assertEquals(21, tooLong.actualLength)
    }

    @Test
    fun aBlankPassportIsBlankLikeAnyOtherIdentification() {
        assertEquals(
            listOf(CustomerFieldError.Identification(IdentificationVerdict.Blank)),
            errorsOf(input(type = CustomerIdType.PASSPORT, identification = "  ")),
        )
    }

    @Test
    fun consumidorFinalIsNeverAcceptedFromTheForm() {
        assertEquals(
            listOf(CustomerFieldError.Identification(IdentificationVerdict.UnknownType)),
            errorsOf(input(type = CustomerIdType.CONSUMIDOR_FINAL, identification = SyntheticIdNumbers.consumidorFinal())),
        )
    }

    @Test
    fun theBuiltInRowsOwnEditPassesTheConsumidorFinalCheck() {
        assertTrue(
            errorsOf(input(type = CustomerIdType.CONSUMIDOR_FINAL, identification = SyntheticIdNumbers.consumidorFinal()), builtIn = true)
                .isEmpty(),
        )
        assertEquals(
            listOf(CustomerFieldError.Identification(IdentificationVerdict.NotConsumidorFinal)),
            errorsOf(input(type = CustomerIdType.CONSUMIDOR_FINAL, identification = ruc), builtIn = true),
        )
    }

    @Test
    fun aBlankLegalNameIsRequired() {
        assertEquals(listOf(CustomerFieldError.Required(CustomerField.LEGAL_NAME)), errorsOf(input(name = "")))
        assertEquals(listOf(CustomerFieldError.Required(CustomerField.LEGAL_NAME)), errorsOf(input(name = "   ")))
    }

    @Test
    fun aLegalNameWithAnEmojiIsAnUnsupportedCharacter() {
        val error = errorsOf(input(name = "Test 😀 S.A.")).single() as CustomerFieldError.Text

        assertEquals(CustomerField.LEGAL_NAME, error.field)
        assertTrue(error.error is SanitizerError.UnsupportedCharacter)
    }

    @Test
    fun aLegalNameOverTheDocumentLimitIsTooLong() {
        val error = errorsOf(input(name = "N".repeat(301))).single() as CustomerFieldError.Text

        assertEquals(CustomerField.LEGAL_NAME, error.field)
        assertTrue(error.error is SanitizerError.TooLong)
    }

    @Test
    fun aBlankBillingEmailIsRequired() {
        assertEquals(listOf(CustomerFieldError.Required(CustomerField.BILLING_EMAIL)), errorsOf(input(email = "")))
    }

    @Test
    fun aMalformedBillingEmailIsMalformed() {
        assertEquals(
            listOf(CustomerFieldError.Email(CustomerField.BILLING_EMAIL, null, EmailVerdict.Malformed)),
            errorsOf(input(email = "customer@")),
        )
    }

    @Test
    fun sixExtraEmailsAreTooMany() {
        val extras = (1..6).map { "extra$it@example.com" }

        assertEquals(listOf(CustomerFieldError.TooManyExtraEmails(5)), errorsOf(input(extras = extras)))
        assertTrue(errorsOf(input(extras = extras.take(5))).isEmpty())
    }

    @Test
    fun aMalformedExtraEmailNamesItsRow() {
        assertEquals(
            listOf(CustomerFieldError.Email(CustomerField.EXTRA_EMAIL, 1, EmailVerdict.Malformed)),
            errorsOf(input(extras = listOf("a@example.com", "not-an-address", "c@example.com"))),
        )
    }

    @Test
    fun aBlankExtraRowIsDroppedNotRefused() {
        val (cleaned, errors) = CustomerValidator.validate(input(extras = listOf("", "a@example.com", "  ")))

        assertTrue(errors.isEmpty())
        assertEquals(listOf("a@example.com"), cleaned.extraEmails)
    }

    @Test
    fun anAddressOfThreeHundredAndOneUnitsIsTooLong() {
        val error = errorsOf(input(address = "A".repeat(301))).single() as CustomerFieldError.Text

        assertEquals(CustomerField.ADDRESS, error.field)
        val tooLong = error.error as SanitizerError.TooLong
        assertEquals(300, tooLong.maxLength)
        assertEquals(301, tooLong.actualLength)
        assertTrue(errorsOf(input(address = "A".repeat(300))).isEmpty())
    }

    @Test
    fun aPhoneOverTheValueLimitIsTooLong() {
        val error = errorsOf(input(phone = "1".repeat(301))).single() as CustomerFieldError.Text

        assertEquals(CustomerField.PHONE, error.field)
    }

    @Test
    fun notesAreBoundedAtFiveHundredAndNotByTheDocumentLimit() {
        assertTrue(errorsOf(input(notes = "n".repeat(500))).isEmpty())
        val error = errorsOf(input(notes = "n".repeat(501))).single() as CustomerFieldError.Text
        assertEquals(CustomerField.NOTES, error.field)
        assertEquals(500, (error.error as SanitizerError.TooLong).maxLength)
    }

    @Test
    fun everyFaultOfEveryFieldIsReturnedAtOnce() {
        val errors = errorsOf(input(identification = "", name = "", email = "", address = "A".repeat(301)))

        assertEquals(
            listOf(CustomerField.IDENTIFICATION, CustomerField.LEGAL_NAME, CustomerField.BILLING_EMAIL, CustomerField.ADDRESS),
            errors.map { it.field },
        )
    }
}
