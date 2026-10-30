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

package com.neoterux.easyfact.invoicing.setup

import com.neoterux.easyfact.invoicing.identification.IdentificationVerdict
import com.neoterux.easyfact.invoicing.mapping.IssuerProfile
import com.neoterux.easyfact.invoicing.mapping.RimpeLegend
import com.neoterux.easyfact.invoicing.mapping.WithholdingAgentError
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.text.SanitizerError

/**
 * What the issuer form holds as the user typed it (SETUP-01..04).
 *
 * Every field is raw text or a typed choice: nothing here is validated, which is the job of
 * [IssuerProfileValidator]. [providerRucEnabled] is the Annex 26 toggle; it lives on the form only and
 * never reaches the engine type, which models "off" as a null `providerRuc`.
 */
data class IssuerForm(
    val ruc: String,
    val legalName: String,
    val tradeName: String?,
    val headOfficeAddress: String,
    val establishment: String,
    val emissionPoint: String,
    val accountingRequired: Boolean,
    val specialTaxpayerNumber: String?,
    val rimpeLegend: RimpeLegend,
    val withholdingAgentNumber: String?,
    val providerRucEnabled: Boolean,
    val providerRuc: String?,
) {
    /** Renders no field: the form holds an identification number, a legal name and an address. */
    override fun toString(): String = "IssuerForm(redacted)"
}

/** The form fields an [IssuerFieldError] can point at, in the order the form shows them. */
enum class IssuerField {
    RUC,
    LEGAL_NAME,
    TRADE_NAME,
    HEAD_OFFICE_ADDRESS,
    ESTABLISHMENT,
    EMISSION_POINT,
    SPECIAL_TAXPAYER_NUMBER,
    WITHHOLDING_AGENT_NUMBER,
    PROVIDER_RUC,
}

/**
 * Why one issuer form field was refused. Each variant names its [field] and none carries the entered
 * value (D-28): errors reach diagnostics, and the value is the issuer's own identity data.
 */
sealed interface IssuerFieldError {

    /** The field the error belongs under. */
    val field: IssuerField

    /** A mandatory field is blank. */
    data class Required(override val field: IssuerField) : IssuerFieldError

    /** Free text refused by the sanitiser: too long, a control character or an unsupported character. */
    data class Text(override val field: IssuerField, val cause: SanitizerError) : IssuerFieldError

    /** An identification number the identification validator refused. */
    data class Identification(override val field: IssuerField, val verdict: IdentificationVerdict) : IssuerFieldError

    /** An establishment or emission point that is not exactly three ASCII digits. */
    data class NotThreeDigits(override val field: IssuerField) : IssuerFieldError

    /** An establishment or emission point of `000`, which the SRI does not issue. */
    data class OutOfRange(override val field: IssuerField) : IssuerFieldError

    /** A text of [actual] characters where only [min] to [max] are allowed. */
    data class LengthOutOfRange(override val field: IssuerField, val min: Int, val max: Int, val actual: Int) :
        IssuerFieldError

    /** A value that may hold only ASCII letters and digits holds something else. */
    data class NotAlphanumeric(override val field: IssuerField) : IssuerFieldError

    /** A withholding-agent resolution number the resolution rules refused. */
    data class Withholding(override val field: IssuerField, val cause: WithholdingAgentError) : IssuerFieldError
}

/** Validates an [IssuerForm] into the engine's [IssuerProfile]. */
object IssuerProfileValidator {

    fun validate(form: IssuerForm): Outcome<IssuerProfile, List<IssuerFieldError>> = Outcome.Err(emptyList())
}
