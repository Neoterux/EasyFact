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

package com.neoterux.easyfact.feature.customers.domain

import com.neoterux.easyfact.invoicing.identification.EmailShape
import com.neoterux.easyfact.invoicing.identification.EmailVerdict
import com.neoterux.easyfact.invoicing.identification.IdentificationValidator
import com.neoterux.easyfact.invoicing.identification.IdentificationVerdict
import com.neoterux.easyfact.invoicing.limits.DocumentLimits
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.text.SanitizerError
import com.neoterux.easyfact.invoicing.text.TextSanitizer

/**
 * Validates and cleans a submitted customer (D-15, CUST-02, CUST-05, CUST-06). Pure: no clock, no storage, no
 * platform class, so every rule runs on the JVM.
 *
 * Identification follows the type: a RUC (04) and a cedula (05) go through [IdentificationValidator] with the
 * verdict kept typed for the field message; a passport (06) and a foreign identification (08) are free-form
 * and only sanitised within the buyer identification limit (no check exists for them). Consumidor final (07)
 * is the one built-in row and is never accepted from the form, except for the built-in row's own edit
 * ([validate]'s `builtIn` flag).
 *
 * Every field is checked and every fault is returned, the first fault of each field (each extra email is its
 * own row and keeps its own fault). The returned input carries the cleaned text of every field that passed
 * (NFC, folded spaces, optional text blank to `null`) so a save stores exactly what was validated.
 */
object CustomerValidator {

    /** The most extra billing emails a customer may carry (D-19). */
    const val MAX_EXTRA_EMAILS = 5

    /** The longest notes text. Notes are never written to a document, so this is the app's own bound. */
    const val MAX_NOTES = 500

    private const val IDENTIFICATION_NAME = "identificacionComprador"
    private const val LEGAL_NAME_NAME = "razonSocialComprador"
    private const val ADDRESS_NAME = "direccion"
    private const val PHONE_NAME = "telefono"
    private const val NOTES_NAME = "notas"

    /**
     * Validates [input]. [builtIn] is `true` only for an edit of the built-in consumidor final row, whose
     * identification must then be the consumidor final value (the repository has already proven the identity
     * unchanged); every other caller leaves it `false`, which refuses type 07.
     */
    fun validate(input: CustomerInput, builtIn: Boolean = false): Pair<CustomerInput, List<CustomerFieldError>> {
        val errors = mutableListOf<CustomerFieldError>()
        val identification = identificationOf(input, builtIn, errors)
        val legalName = when (val result = TextSanitizer.required(LEGAL_NAME_NAME, input.legalName, DocumentLimits.BUYER_NAME)) {
            is Outcome.Ok -> result.value
            is Outcome.Err -> {
                errors += if (result.error is SanitizerError.Empty) {
                    CustomerFieldError.Required(CustomerField.LEGAL_NAME)
                } else {
                    CustomerFieldError.Text(CustomerField.LEGAL_NAME, result.error)
                }
                input.legalName
            }
        }
        val billingEmail = billingEmailOf(input.billingEmail, errors)
        val extraEmails = extraEmailsOf(input.extraEmails, errors)
        val address = optionalOf(CustomerField.ADDRESS, ADDRESS_NAME, input.address, DocumentLimits.ADDITIONAL_FIELD_VALUE, errors)
        val phone = optionalOf(CustomerField.PHONE, PHONE_NAME, input.phone, DocumentLimits.ADDITIONAL_FIELD_VALUE, errors)
        val notes = optionalOf(CustomerField.NOTES, NOTES_NAME, input.notes, MAX_NOTES, errors)
        val cleaned = input.copy(
            identification = identification,
            legalName = legalName,
            billingEmail = billingEmail,
            extraEmails = extraEmails,
            address = address,
            phone = phone,
            notes = notes,
        )
        return cleaned to errors
    }

    private fun identificationOf(
        input: CustomerInput,
        builtIn: Boolean,
        errors: MutableList<CustomerFieldError>,
    ): String {
        val raw = input.identification
        return when (input.idType) {
            CustomerIdType.CONSUMIDOR_FINAL -> {
                val verdict = if (builtIn) {
                    IdentificationValidator.validate(input.idType.code, raw)
                } else {
                    IdentificationVerdict.UnknownType
                }
                if (verdict != IdentificationVerdict.Valid) errors += CustomerFieldError.Identification(verdict)
                raw
            }
            CustomerIdType.RUC, CustomerIdType.CEDULA -> {
                val trimmed = raw.trim()
                val verdict = IdentificationValidator.validate(input.idType.code, trimmed)
                if (verdict != IdentificationVerdict.Valid) errors += CustomerFieldError.Identification(verdict)
                trimmed
            }
            CustomerIdType.PASSPORT, CustomerIdType.FOREIGN ->
                when (val result = TextSanitizer.required(IDENTIFICATION_NAME, raw, DocumentLimits.BUYER_IDENTIFICATION)) {
                    is Outcome.Ok -> result.value
                    is Outcome.Err -> {
                        errors += if (result.error is SanitizerError.Empty) {
                            CustomerFieldError.Identification(IdentificationVerdict.Blank)
                        } else {
                            CustomerFieldError.Text(CustomerField.IDENTIFICATION, result.error)
                        }
                        raw
                    }
                }
        }
    }

    private fun billingEmailOf(raw: String, errors: MutableList<CustomerFieldError>): String =
        when (val verdict = EmailShape.check(raw)) {
            EmailVerdict.Valid -> raw.trim()
            EmailVerdict.Blank -> {
                errors += CustomerFieldError.Required(CustomerField.BILLING_EMAIL)
                raw
            }
            else -> {
                errors += CustomerFieldError.Email(CustomerField.BILLING_EMAIL, null, verdict)
                raw
            }
        }

    /**
     * Blank rows are dropped (an empty row of the form is not an address); every other row is checked with its
     * position in [raw] so the form can mark that row. More than [MAX_EXTRA_EMAILS] filled rows adds one
     * [CustomerFieldError.TooManyExtraEmails].
     */
    private fun extraEmailsOf(raw: List<String>, errors: MutableList<CustomerFieldError>): List<String> {
        val kept = mutableListOf<String>()
        raw.forEachIndexed { index, value ->
            when (val verdict = EmailShape.check(value)) {
                EmailVerdict.Blank -> Unit
                EmailVerdict.Valid -> kept += value.trim()
                else -> {
                    errors += CustomerFieldError.Email(CustomerField.EXTRA_EMAIL, index, verdict)
                    kept += value
                }
            }
        }
        if (kept.size > MAX_EXTRA_EMAILS) errors += CustomerFieldError.TooManyExtraEmails(MAX_EXTRA_EMAILS)
        return kept
    }

    private fun optionalOf(
        field: CustomerField,
        name: String,
        raw: String?,
        maxLength: Int,
        errors: MutableList<CustomerFieldError>,
    ): String? = when (val result = TextSanitizer.optional(name, raw, maxLength)) {
        is Outcome.Ok -> result.value
        is Outcome.Err -> {
            errors += CustomerFieldError.Text(field, result.error)
            raw
        }
    }
}
