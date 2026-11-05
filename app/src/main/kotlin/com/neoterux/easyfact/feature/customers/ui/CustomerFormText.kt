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

package com.neoterux.easyfact.feature.customers.ui

import androidx.annotation.StringRes
import com.neoterux.easyfact.R
import com.neoterux.easyfact.data.remote.LookupFailure
import com.neoterux.easyfact.feature.customers.domain.CustomerField
import com.neoterux.easyfact.feature.customers.domain.CustomerFieldError
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.domain.CustomerSaveError
import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarning
import com.neoterux.easyfact.invoicing.identification.EmailVerdict
import com.neoterux.easyfact.invoicing.identification.IdentificationVerdict
import com.neoterux.easyfact.invoicing.setup.ExpiryReminder
import com.neoterux.easyfact.invoicing.text.SanitizerError
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * The words of the customer form (S6): every message is its own string resource, chosen by an exhaustive `when`
 * with no fallback branch, so a variant added to a core error type fails compilation here instead of reaching the
 * user as a blank or a wrong message. The strings are judged for blankness by `SetupStringsTest`; the text test
 * checks that each variant reaches a real, distinct resource.
 */

/** The label of an identification type in the type picker and in consumidor final's read-only row. */
@StringRes
fun idTypeLabel(type: CustomerIdType): Int = when (type) {
    CustomerIdType.RUC -> R.string.customer_form_type_ruc
    CustomerIdType.CEDULA -> R.string.customer_form_type_cedula
    CustomerIdType.PASSPORT -> R.string.customer_form_type_passport
    CustomerIdType.FOREIGN -> R.string.customer_form_type_foreign
    CustomerIdType.CONSUMIDOR_FINAL -> R.string.customer_form_type_consumidor_final
}

/**
 * The message for [error], shown under its field. [idType] picks the RUC or cedula wording for a failed
 * identification check. A message with a number in it takes [customerFormErrorArg].
 */
@StringRes
fun customerFormErrorText(error: CustomerFieldError, idType: CustomerIdType): Int = when (error) {
    is CustomerFieldError.Required -> requiredText(error.field)
    is CustomerFieldError.Identification -> identificationText(error.verdict, idType)
    is CustomerFieldError.Text -> textErrorText(error.field, error.error)
    is CustomerFieldError.Email -> emailVerdictText(error.verdict)
    is CustomerFieldError.TooManyExtraEmails -> R.string.customer_form_error_too_many_extra_emails
}

/** The number a message of [customerFormErrorText] needs (`%1$d`), or `null` for a message that has none. */
fun customerFormErrorArg(error: CustomerFieldError): Int? = when (error) {
    is CustomerFieldError.Required -> null
    is CustomerFieldError.Identification -> (error.verdict as? IdentificationVerdict.TooLong)?.maxLength
    is CustomerFieldError.Text -> (error.error as? SanitizerError.TooLong)?.maxLength
    is CustomerFieldError.Email -> (error.verdict as? EmailVerdict.TooLong)?.maxLength
    is CustomerFieldError.TooManyExtraEmails -> error.max
}

/** The message for an identification another customer already has, active or archived (CUST-01). */
@StringRes
fun duplicateText(duplicate: CustomerSaveError.DuplicateIdentification): Int =
    if (duplicate.archived) R.string.customer_form_error_duplicate_archived else R.string.customer_form_error_duplicate

/** The one plain reason a lookup produced no record; the technical detail is never shown (OD-1, D-31). */
@StringRes
fun lookupFailureText(reason: LookupFailure): Int = when (reason) {
    LookupFailure.OFFLINE -> R.string.customer_form_lookup_offline
    LookupFailure.NO_ANSWER -> R.string.customer_form_lookup_no_answer
    LookupFailure.NOT_FOUND -> R.string.customer_form_lookup_not_found
    LookupFailure.UNEXPECTED_BODY -> R.string.customer_form_lookup_unexpected
}

/** The attention notice for [warning]; its arguments come from [taxpayerWarningArgs]. */
@StringRes
fun taxpayerWarningText(warning: TaxpayerWarning): Int = when (warning) {
    is TaxpayerWarning.Status -> R.string.customer_form_warning_status
    TaxpayerWarning.Ghost -> R.string.customer_form_warning_ghost
    TaxpayerWarning.NonexistentTransactions -> R.string.customer_form_warning_nonexistent
}

/** The format arguments of [taxpayerWarningText]: the status the SRI wrote (status warning only), then the date. */
fun taxpayerWarningArgs(warning: TaxpayerWarning, checkedOn: String): List<Any> = when (warning) {
    is TaxpayerWarning.Status -> listOf(warning.value, checkedOn)
    TaxpayerWarning.Ghost -> listOf(checkedOn)
    TaxpayerWarning.NonexistentTransactions -> listOf(checkedOn)
}

private val checkedDateFormat: DateTimeFormatter =
    DateTimeFormatter.ofPattern("d 'de' MMMM 'de' yyyy", Locale.forLanguageTag("es-EC")).withZone(ExpiryReminder.ZONE)

/** The day a lookup was received, as in "5 de octubre de 2026", in the Guayaquil day. */
fun lookupCheckedDate(checkedAt: Instant): String = checkedDateFormat.format(checkedAt)

@StringRes
private fun requiredText(field: CustomerField): Int = when (field) {
    CustomerField.IDENTIFICATION -> R.string.customer_form_error_identification_required
    CustomerField.LEGAL_NAME -> R.string.customer_form_error_name_required
    CustomerField.BILLING_EMAIL -> R.string.customer_form_error_email_required
    // Optional fields are never required; one message keeps the mapping total.
    CustomerField.EXTRA_EMAIL,
    CustomerField.ADDRESS,
    CustomerField.PHONE,
    CustomerField.NOTES,
    -> R.string.customer_form_error_required_other
}

@StringRes
private fun identificationText(verdict: IdentificationVerdict, idType: CustomerIdType): Int = when (verdict) {
    IdentificationVerdict.Blank -> R.string.customer_form_error_identification_required
    is IdentificationVerdict.TooLong -> R.string.customer_form_error_too_long
    is IdentificationVerdict.WrongLength ->
        // Nothing typed reads as a missing number, not as a wrong one.
        if (verdict.actual == 0) R.string.customer_form_error_identification_required else invalidIdentificationText(idType)
    IdentificationVerdict.NotNumeric,
    IdentificationVerdict.BadProvince,
    IdentificationVerdict.BadThirdDigit,
    IdentificationVerdict.BadCheckDigit,
    IdentificationVerdict.BadEstablishmentSuffix,
    -> invalidIdentificationText(idType)
    // Only a consumidor final row or an unknown code can reach these; one message keeps the mapping total.
    IdentificationVerdict.Valid,
    IdentificationVerdict.NoCheckDigit,
    IdentificationVerdict.NotConsumidorFinal,
    IdentificationVerdict.UnknownType,
    -> R.string.customer_form_error_identification_invalid
}

@StringRes
private fun invalidIdentificationText(idType: CustomerIdType): Int = when (idType) {
    CustomerIdType.RUC -> R.string.customer_form_error_ruc_invalid
    CustomerIdType.CEDULA -> R.string.customer_form_error_cedula_invalid
    CustomerIdType.PASSPORT,
    CustomerIdType.FOREIGN,
    CustomerIdType.CONSUMIDOR_FINAL,
    -> R.string.customer_form_error_identification_invalid
}

@StringRes
private fun textErrorText(field: CustomerField, cause: SanitizerError): Int = when (cause) {
    is SanitizerError.ControlCharacter -> R.string.customer_form_error_unsupported_characters
    is SanitizerError.UnsupportedCharacter -> R.string.customer_form_error_unsupported_characters
    is SanitizerError.TooLong -> R.string.customer_form_error_too_long
    is SanitizerError.Empty -> requiredText(field)
}

@StringRes
private fun emailVerdictText(verdict: EmailVerdict): Int = when (verdict) {
    EmailVerdict.Blank -> R.string.customer_form_error_email_required
    is EmailVerdict.TooLong -> R.string.customer_form_error_too_long
    EmailVerdict.Malformed -> R.string.customer_form_error_email_invalid
    // A valid address has no error; one message keeps the mapping total.
    EmailVerdict.Valid -> R.string.customer_form_error_email_invalid
}
