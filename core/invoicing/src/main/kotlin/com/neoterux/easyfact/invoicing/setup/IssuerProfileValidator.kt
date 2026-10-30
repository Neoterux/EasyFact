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

import com.neoterux.easyfact.invoicing.identification.IdentificationValidator
import com.neoterux.easyfact.invoicing.identification.IdentificationVerdict
import com.neoterux.easyfact.invoicing.mapping.FieldLimits
import com.neoterux.easyfact.invoicing.mapping.IssuerProfile
import com.neoterux.easyfact.invoicing.mapping.RimpeLegend
import com.neoterux.easyfact.invoicing.mapping.WithholdingAgentError
import com.neoterux.easyfact.invoicing.mapping.WithholdingAgentResolution
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.text.SanitizerError
import com.neoterux.easyfact.invoicing.text.TextSanitizer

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

/**
 * Validates an [IssuerForm] into the engine's [IssuerProfile] (D-28, D-29, SETUP-01..04).
 *
 * This lives in core, not in `:app`, because the limits come from `FieldLimits`, which is `internal` and
 * reads the writer's own facet table: the form can therefore never accept what the writer would refuse.
 * The profile carries the **sanitised** text (NFC, spaces folded and collapsed), so the value that is
 * persisted equals the value the writer later accepts (SETUP-01 encoding edge).
 *
 * Every field is judged and every failure returned at once, in [IssuerField] order, so the form can show
 * each error under its own field. A field yields at most one error. No error carries the entered value.
 *
 * - RUC and the provider RUC go through `IdentificationValidator.validate("04", ...)`.
 * - Establishment and emission point are exactly three ASCII digits in `001` to `999`.
 * - Optional fields (trade name, special-taxpayer number, withholding-agent number) that are blank become
 *   `null`, never an empty element (SETUP-01 empty edge).
 * - The special-taxpayer number takes the writer facet's length range and ASCII letters and digits only.
 * - The withholding-agent resolution keeps its digits as text and is read by [WithholdingAgentResolution.of]
 *   (SETUP-02).
 * - The RIMPE legend is the [RimpeLegend] enum; free text is not accepted (SETUP-03, D-29).
 * - The provider RUC is `null` when [IssuerForm.providerRucEnabled] is off, whatever was typed, and a valid
 *   thirteen-digit RUC when on (SETUP-04, owner decision Q4).
 */
object IssuerProfileValidator {

    private const val EMISSION_CODE_LENGTH = 3
    private const val ZERO_CODE = "000"

    /** The `04` identification type code for a RUC. */
    private const val RUC_TYPE = "04"

    /** Judges [form]: the profile when every field is acceptable, otherwise every field error. */
    fun validate(form: IssuerForm): Outcome<IssuerProfile, List<IssuerFieldError>> {
        val errors = mutableListOf<IssuerFieldError>()

        val ruc = collect(errors, ruc(IssuerField.RUC, form.ruc))
        val legalName = collect(errors, requiredText(IssuerField.LEGAL_NAME, FieldLimits.ISSUER_LEGAL_NAME, form.legalName))
        val tradeName = collect(errors, optionalText(IssuerField.TRADE_NAME, FieldLimits.ISSUER_TRADE_NAME, form.tradeName))
        val address = collect(
            errors,
            requiredText(IssuerField.HEAD_OFFICE_ADDRESS, FieldLimits.HEAD_OFFICE_ADDRESS, form.headOfficeAddress),
        )
        val establishment = collect(errors, threeDigitCode(IssuerField.ESTABLISHMENT, form.establishment))
        val emissionPoint = collect(errors, threeDigitCode(IssuerField.EMISSION_POINT, form.emissionPoint))
        val specialTaxpayer = collect(errors, specialTaxpayer(form.specialTaxpayerNumber))
        val withholding = collect(errors, withholding(form.withholdingAgentNumber))
        val providerRuc = collect(errors, providerRuc(form))

        if (errors.isNotEmpty()) return Outcome.Err(errors)
        // Every required value is present once no error was collected; the checks keep the types honest
        // without a non-null assertion.
        if (ruc == null || legalName == null || address == null || establishment == null || emissionPoint == null) {
            return Outcome.Err(errors)
        }
        return Outcome.Ok(
            IssuerProfile(
                ruc = ruc,
                legalName = legalName,
                tradeName = tradeName,
                headOfficeAddress = address,
                establishment = establishment,
                emissionPoint = emissionPoint,
                accountingRequired = form.accountingRequired,
                specialTaxpayerNumber = specialTaxpayer,
                rimpeLegend = form.rimpeLegend,
                withholdingAgent = withholding,
                providerRuc = providerRuc,
            ),
        )
    }

    /** Adds the error of [result] to [errors] and returns its value, or `null` when it failed. */
    private fun <T> collect(errors: MutableList<IssuerFieldError>, result: Outcome<T, IssuerFieldError>): T? = when (result) {
        is Outcome.Ok -> result.value
        is Outcome.Err -> {
            errors += result.error
            null
        }
    }

    private fun ruc(field: IssuerField, raw: String): Outcome<String, IssuerFieldError> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return Outcome.Err(IssuerFieldError.Required(field))
        return when (val verdict = IdentificationValidator.validate(RUC_TYPE, trimmed)) {
            IdentificationVerdict.Valid -> Outcome.Ok(trimmed)
            else -> Outcome.Err(IssuerFieldError.Identification(field, verdict))
        }
    }

    private fun elementName(path: String): String = path.substringAfterLast('/')

    private fun requiredText(field: IssuerField, path: String, raw: String): Outcome<String, IssuerFieldError> =
        when (val cleaned = TextSanitizer.required(elementName(path), raw, FieldLimits.maxLength(path))) {
            is Outcome.Ok -> Outcome.Ok(cleaned.value)
            is Outcome.Err -> Outcome.Err(textError(field, cleaned.error))
        }

    private fun optionalText(field: IssuerField, path: String, raw: String?): Outcome<String?, IssuerFieldError> =
        when (val cleaned = TextSanitizer.optional(elementName(path), raw, FieldLimits.maxLength(path))) {
            is Outcome.Ok -> Outcome.Ok(cleaned.value)
            is Outcome.Err -> Outcome.Err(textError(field, cleaned.error))
        }

    private fun textError(field: IssuerField, cause: SanitizerError): IssuerFieldError =
        if (cause is SanitizerError.Empty) IssuerFieldError.Required(field) else IssuerFieldError.Text(field, cause)

    private fun threeDigitCode(field: IssuerField, raw: String): Outcome<String, IssuerFieldError> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return Outcome.Err(IssuerFieldError.Required(field))
        // A character range, never Char.isDigit: that also accepts fullwidth and Arabic-Indic digits.
        if (trimmed.length != EMISSION_CODE_LENGTH || trimmed.any { it !in '0'..'9' }) {
            return Outcome.Err(IssuerFieldError.NotThreeDigits(field))
        }
        if (trimmed == ZERO_CODE) return Outcome.Err(IssuerFieldError.OutOfRange(field))
        return Outcome.Ok(trimmed)
    }

    private fun specialTaxpayer(raw: String?): Outcome<String?, IssuerFieldError> {
        val field = IssuerField.SPECIAL_TAXPAYER_NUMBER
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return Outcome.Ok(null)
        if (trimmed.any { it !in '0'..'9' && it !in 'A'..'Z' && it !in 'a'..'z' }) {
            return Outcome.Err(IssuerFieldError.NotAlphanumeric(field))
        }
        val facet = checkNotNull(FieldLimits.facet(FieldLimits.SPECIAL_TAXPAYER)) { "the writer has no facet for the special taxpayer" }
        val min = facet.minLength ?: 0
        val max = facet.maxLength ?: Int.MAX_VALUE
        if (trimmed.length < min || trimmed.length > max) {
            return Outcome.Err(IssuerFieldError.LengthOutOfRange(field, min, max, trimmed.length))
        }
        return Outcome.Ok(trimmed)
    }

    private fun withholding(raw: String?): Outcome<WithholdingAgentResolution?, IssuerFieldError> {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return Outcome.Ok(null)
        return when (val resolution = WithholdingAgentResolution.of(trimmed)) {
            is Outcome.Ok -> Outcome.Ok(resolution.value)
            is Outcome.Err -> Outcome.Err(IssuerFieldError.Withholding(IssuerField.WITHHOLDING_AGENT_NUMBER, resolution.error))
        }
    }

    private fun providerRuc(form: IssuerForm): Outcome<String?, IssuerFieldError> {
        if (!form.providerRucEnabled) return Outcome.Ok(null)
        return when (val result = ruc(IssuerField.PROVIDER_RUC, form.providerRuc.orEmpty())) {
            is Outcome.Ok -> Outcome.Ok(result.value)
            is Outcome.Err -> result
        }
    }
}
