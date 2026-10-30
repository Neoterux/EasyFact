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

package com.neoterux.easyfact.feature.issuer.ui

import androidx.annotation.StringRes
import com.neoterux.easyfact.R
import com.neoterux.easyfact.invoicing.identification.IdentificationVerdict
import com.neoterux.easyfact.invoicing.mapping.WithholdingAgentError
import com.neoterux.easyfact.invoicing.setup.IssuerField
import com.neoterux.easyfact.invoicing.setup.IssuerFieldError
import com.neoterux.easyfact.invoicing.text.SanitizerError

/**
 * The plain-Spanish message for [error], shown under its field (D-28).
 *
 * Every `when` here is exhaustive with no `else` branch, so a variant added to the core error types fails
 * compilation in this file instead of reaching the user as a blank or a wrong message. Several core variants can
 * never occur for an issuer field (the validator turns an empty text into `Required` and only asks for a RUC);
 * they share one message each rather than being left out.
 */
@StringRes
fun issuerErrorText(error: IssuerFieldError): Int = when (error) {
    is IssuerFieldError.Required -> requiredText(error.field)
    is IssuerFieldError.Text -> textText(error.cause)
    is IssuerFieldError.Identification -> identificationText(error.verdict)
    is IssuerFieldError.NotThreeDigits -> R.string.issuer_error_not_three_digits
    is IssuerFieldError.OutOfRange -> R.string.issuer_error_out_of_range
    is IssuerFieldError.LengthOutOfRange -> R.string.issuer_error_length_range
    is IssuerFieldError.NotAlphanumeric -> R.string.issuer_error_not_alphanumeric
    is IssuerFieldError.Withholding -> withholdingText(error.cause)
}

@StringRes
private fun requiredText(field: IssuerField): Int = when (field) {
    IssuerField.RUC -> R.string.issuer_error_required_ruc
    IssuerField.LEGAL_NAME -> R.string.issuer_error_required_legal_name
    IssuerField.HEAD_OFFICE_ADDRESS -> R.string.issuer_error_required_address
    IssuerField.ESTABLISHMENT -> R.string.issuer_error_required_establishment
    IssuerField.EMISSION_POINT -> R.string.issuer_error_required_emission_point
    IssuerField.PROVIDER_RUC -> R.string.issuer_error_required_provider_ruc
    // Optional fields are never required; the message exists so the mapping stays total.
    IssuerField.TRADE_NAME,
    IssuerField.SPECIAL_TAXPAYER_NUMBER,
    IssuerField.WITHHOLDING_AGENT_NUMBER,
    -> R.string.issuer_error_required_other
}

@StringRes
private fun textText(cause: SanitizerError): Int = when (cause) {
    is SanitizerError.ControlCharacter -> R.string.issuer_error_text_control
    is SanitizerError.UnsupportedCharacter -> R.string.issuer_error_text_unsupported
    is SanitizerError.TooLong -> R.string.issuer_error_text_too_long
    is SanitizerError.Empty -> R.string.issuer_error_required_other
}

@StringRes
private fun identificationText(verdict: IdentificationVerdict): Int = when (verdict) {
    is IdentificationVerdict.WrongLength -> R.string.issuer_error_ruc_wrong_length
    IdentificationVerdict.NotNumeric -> R.string.issuer_error_ruc_not_numeric
    IdentificationVerdict.BadProvince -> R.string.issuer_error_ruc_province
    IdentificationVerdict.BadThirdDigit -> R.string.issuer_error_ruc_third_digit
    IdentificationVerdict.BadCheckDigit -> R.string.issuer_error_ruc_check_digit
    IdentificationVerdict.BadEstablishmentSuffix -> R.string.issuer_error_ruc_suffix
    // The validator is only asked for a RUC, so these cannot occur; one message keeps the mapping total.
    IdentificationVerdict.Valid,
    IdentificationVerdict.NoCheckDigit,
    IdentificationVerdict.Blank,
    is IdentificationVerdict.TooLong,
    IdentificationVerdict.NotConsumidorFinal,
    IdentificationVerdict.UnknownType,
    -> R.string.issuer_error_ruc_invalid
}

@StringRes
private fun withholdingText(cause: WithholdingAgentError): Int = when (cause) {
    WithholdingAgentError.Empty -> R.string.issuer_error_withholding_empty
    WithholdingAgentError.NotNumeric -> R.string.issuer_error_withholding_not_numeric
    is WithholdingAgentError.TooLong -> R.string.issuer_error_withholding_too_long
}
