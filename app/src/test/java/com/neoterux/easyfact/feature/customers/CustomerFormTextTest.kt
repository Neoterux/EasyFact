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

import com.neoterux.easyfact.R
import com.neoterux.easyfact.data.remote.LookupFailure
import com.neoterux.easyfact.feature.customers.domain.CustomerField
import com.neoterux.easyfact.feature.customers.domain.CustomerFieldError
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.domain.CustomerInput
import com.neoterux.easyfact.feature.customers.domain.CustomerSaveError
import com.neoterux.easyfact.feature.customers.domain.CustomerValidator
import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarning
import com.neoterux.easyfact.feature.customers.ui.customerFormErrorArg
import com.neoterux.easyfact.feature.customers.ui.customerFormErrorText
import com.neoterux.easyfact.feature.customers.ui.duplicateText
import com.neoterux.easyfact.feature.customers.ui.idTypeLabel
import com.neoterux.easyfact.feature.customers.ui.lookupCheckedDate
import com.neoterux.easyfact.feature.customers.ui.lookupFailureText
import com.neoterux.easyfact.feature.customers.ui.taxpayerWarningArgs
import com.neoterux.easyfact.feature.customers.ui.taxpayerWarningText
import com.neoterux.easyfact.invoicing.identification.EmailVerdict
import com.neoterux.easyfact.invoicing.identification.IdentificationVerdict
import com.neoterux.easyfact.invoicing.text.SanitizerError
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every message of the customer form reaches a real resource, and the messages that must differ do differ. The strings
 * themselves are judged for blankness and duplicates by `SetupStringsTest`; here the mapping from each error variant to
 * its resource is exercised, because a shared or missing string would otherwise only show on a screen.
 */
class CustomerFormTextTest {

    private val everyVerdict: List<IdentificationVerdict> = listOf(
        IdentificationVerdict.Valid,
        IdentificationVerdict.NoCheckDigit,
        IdentificationVerdict.Blank,
        IdentificationVerdict.TooLong(maxLength = 20, actualLength = 21),
        IdentificationVerdict.WrongLength(expected = 13, actual = 12),
        IdentificationVerdict.WrongLength(expected = 13, actual = 0),
        IdentificationVerdict.NotNumeric,
        IdentificationVerdict.BadProvince,
        IdentificationVerdict.BadThirdDigit,
        IdentificationVerdict.BadCheckDigit,
        IdentificationVerdict.BadEstablishmentSuffix,
        IdentificationVerdict.NotConsumidorFinal,
        IdentificationVerdict.UnknownType,
    )

    private val everySanitizerError: List<SanitizerError> = listOf(
        SanitizerError.ControlCharacter("f"),
        SanitizerError.UnsupportedCharacter("f"),
        SanitizerError.Empty("f"),
        SanitizerError.TooLong("f", maxLength = 300, actualLength = 301),
    )

    private val everyEmailVerdict: List<EmailVerdict> = listOf(
        EmailVerdict.Valid,
        EmailVerdict.Blank,
        EmailVerdict.TooLong(maxLength = 300, actualLength = 301),
        EmailVerdict.Malformed,
    )

    private fun everyError(): List<CustomerFieldError> = buildList {
        CustomerField.entries.forEach { add(CustomerFieldError.Required(it)) }
        everyVerdict.forEach { add(CustomerFieldError.Identification(it)) }
        for (field in CustomerField.entries) {
            everySanitizerError.forEach { add(CustomerFieldError.Text(field, it)) }
        }
        everyEmailVerdict.forEach {
            add(CustomerFieldError.Email(CustomerField.BILLING_EMAIL, null, it))
            add(CustomerFieldError.Email(CustomerField.EXTRA_EMAIL, 0, it))
        }
        add(CustomerFieldError.TooManyExtraEmails(max = 5))
    }

    @Test
    fun everyFieldErrorVariantForEveryIdentificationTypeMapsToARealString() {
        for (error in everyError()) {
            for (type in CustomerIdType.entries) {
                assertNotEquals("an error has no string for $type", 0, customerFormErrorText(error, type))
            }
        }
    }

    @Test
    fun theRucAndCedulaCheckDigitMessagesAreTheirOwn() {
        val bad = CustomerFieldError.Identification(IdentificationVerdict.BadCheckDigit)

        val ruc = customerFormErrorText(bad, CustomerIdType.RUC)
        val cedula = customerFormErrorText(bad, CustomerIdType.CEDULA)
        val passport = customerFormErrorText(bad, CustomerIdType.PASSPORT)

        assertEquals(R.string.customer_form_error_ruc_invalid, ruc)
        assertEquals(R.string.customer_form_error_cedula_invalid, cedula)
        assertEquals(3, setOf(ruc, cedula, passport).size)
    }

    @Test
    fun nothingTypedReadsAsAMissingNumberForEveryTypeAndAWrongLengthAsAnInvalidOne() {
        val empty = CustomerFieldError.Identification(IdentificationVerdict.WrongLength(13, 0))
        val short = CustomerFieldError.Identification(IdentificationVerdict.WrongLength(13, 12))

        assertEquals(R.string.customer_form_error_identification_required, customerFormErrorText(empty, CustomerIdType.RUC))
        assertEquals(R.string.customer_form_error_ruc_invalid, customerFormErrorText(short, CustomerIdType.RUC))
    }

    @Test
    fun anEmptyRucTypedIntoTheRealValidatorEndsAsTheMissingNumberMessage() {
        val input = CustomerInput(null, CustomerIdType.RUC, "", "Test Customer S.A.", "customer@example.com", emptyList(), null, null, null)

        val fault = CustomerValidator.validate(input).second.single { it.field == CustomerField.IDENTIFICATION }

        assertEquals(R.string.customer_form_error_identification_required, customerFormErrorText(fault, CustomerIdType.RUC))
    }

    @Test
    fun theThreeTooLongVariantsCarryTheirNumberAndNothingElseDoes() {
        assertEquals(20, customerFormErrorArg(CustomerFieldError.Identification(IdentificationVerdict.TooLong(20, 21))))
        assertEquals(300, customerFormErrorArg(CustomerFieldError.Text(CustomerField.ADDRESS, SanitizerError.TooLong("f", 300, 301))))
        assertEquals(300, customerFormErrorArg(CustomerFieldError.Email(CustomerField.BILLING_EMAIL, null, EmailVerdict.TooLong(300, 301))))
        assertEquals(5, customerFormErrorArg(CustomerFieldError.TooManyExtraEmails(5)))
        assertNull(customerFormErrorArg(CustomerFieldError.Required(CustomerField.LEGAL_NAME)))
        assertNull(customerFormErrorArg(CustomerFieldError.Identification(IdentificationVerdict.BadCheckDigit)))
        assertNull(customerFormErrorArg(CustomerFieldError.Email(CustomerField.BILLING_EMAIL, null, EmailVerdict.Malformed)))
    }

    @Test
    fun theRequiredMessagesOfTheThreeMandatoryFieldsAreTheirOwn() {
        val ids = listOf(CustomerField.IDENTIFICATION, CustomerField.LEGAL_NAME, CustomerField.BILLING_EMAIL)
            .map { customerFormErrorText(CustomerFieldError.Required(it), CustomerIdType.RUC) }

        assertEquals(3, ids.toSet().size)
    }

    @Test
    fun controlAndUnsupportedCharactersShareTheSymbolsMessage() {
        val control = customerFormErrorText(CustomerFieldError.Text(CustomerField.NOTES, SanitizerError.ControlCharacter("f")), CustomerIdType.RUC)
        val unsupported = customerFormErrorText(CustomerFieldError.Text(CustomerField.NOTES, SanitizerError.UnsupportedCharacter("f")), CustomerIdType.RUC)

        assertEquals(R.string.customer_form_error_unsupported_characters, control)
        assertEquals(control, unsupported)
    }

    @Test
    fun theTwoDuplicateMessagesDiffer() {
        val active = duplicateText(CustomerSaveError.DuplicateIdentification(archived = false))
        val archived = duplicateText(CustomerSaveError.DuplicateIdentification(archived = true))

        assertEquals(R.string.customer_form_error_duplicate, active)
        assertEquals(R.string.customer_form_error_duplicate_archived, archived)
        assertNotEquals(active, archived)
    }

    @Test
    fun theFourLookupFailuresHaveFourDistinctMessagesAndNotFoundHasItsOwn() {
        val ids = LookupFailure.entries.associateWith(::lookupFailureText)

        assertTrue(ids.values.all { it != 0 })
        assertEquals("two failures share a message: $ids", LookupFailure.entries.size, ids.values.toSet().size)
        assertEquals(R.string.customer_form_lookup_not_found, ids[LookupFailure.NOT_FOUND])
    }

    @Test
    fun theThreeTaxpayerWarningsHaveThreeDistinctMessagesAndTheirArguments() {
        val status = TaxpayerWarning.Status("SUSPENDIDO")
        val ids = listOf(status, TaxpayerWarning.Ghost, TaxpayerWarning.NonexistentTransactions).map(::taxpayerWarningText)

        assertTrue(ids.all { it != 0 })
        assertEquals(3, ids.toSet().size)
        assertEquals(listOf<Any>("SUSPENDIDO", "5 de octubre de 2026"), taxpayerWarningArgs(status, "5 de octubre de 2026"))
        assertEquals(listOf<Any>("5 de octubre de 2026"), taxpayerWarningArgs(TaxpayerWarning.Ghost, "5 de octubre de 2026"))
        assertEquals(listOf<Any>("5 de octubre de 2026"), taxpayerWarningArgs(TaxpayerWarning.NonexistentTransactions, "5 de octubre de 2026"))
    }

    @Test
    fun everyIdentificationTypeHasItsOwnLabel() {
        val ids = CustomerIdType.entries.map(::idTypeLabel)

        assertTrue(ids.all { it != 0 })
        assertEquals(CustomerIdType.entries.size, ids.toSet().size)
    }

    @Test
    fun theCheckedDateIsTheGuayaquilDayInSpanish() {
        assertEquals("5 de octubre de 2026", lookupCheckedDate(Instant.parse("2026-10-05T15:00:00Z")))
        // 03:00 UTC on the 6th is still the evening of the 5th in Guayaquil (UTC-5).
        assertEquals("5 de octubre de 2026", lookupCheckedDate(Instant.parse("2026-10-06T03:00:00Z")))
    }
}
