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
import com.neoterux.easyfact.invoicing.mapping.FieldLimits
import com.neoterux.easyfact.invoicing.mapping.IssuerProfile
import com.neoterux.easyfact.invoicing.mapping.RimpeLegend
import com.neoterux.easyfact.invoicing.mapping.WithholdingAgentError
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.text.SanitizerError
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every issuer form rule and edge (SETUP-01..04, D-28). Identification numbers come from the runtime
 * generator in `:core:testing`; assertion messages never print a form or a number.
 */
class IssuerProfileValidatorTest {

    private val ruc = SyntheticIdNumbers.privateRuc(0)
    private val legalName = "Test Emisor S.A."

    private fun valid(): IssuerForm = IssuerForm(
        ruc = ruc,
        legalName = legalName,
        tradeName = null,
        headOfficeAddress = "Calle Falsa 123",
        establishment = "001",
        emissionPoint = "001",
        accountingRequired = false,
        specialTaxpayerNumber = null,
        rimpeLegend = RimpeLegend.NONE,
        withholdingAgentNumber = null,
        providerRucEnabled = false,
        providerRuc = null,
    )

    private fun blank(): IssuerForm = IssuerForm(
        ruc = "",
        legalName = "",
        tradeName = null,
        headOfficeAddress = "",
        establishment = "",
        emissionPoint = "",
        accountingRequired = false,
        specialTaxpayerNumber = null,
        rimpeLegend = RimpeLegend.NONE,
        withholdingAgentNumber = null,
        providerRucEnabled = false,
        providerRuc = null,
    )

    private fun errors(form: IssuerForm): List<IssuerFieldError> = when (val outcome = IssuerProfileValidator.validate(form)) {
        is Outcome.Err -> outcome.error
        is Outcome.Ok -> throw AssertionError("expected errors but the form was accepted")
    }

    private fun profile(form: IssuerForm): IssuerProfile = when (val outcome = IssuerProfileValidator.validate(form)) {
        is Outcome.Ok -> outcome.value
        is Outcome.Err -> throw AssertionError("expected a profile, got ${outcome.error}")
    }

    private fun singleError(form: IssuerForm): IssuerFieldError {
        val all = errors(form)
        assertEquals("one error expected, got $all", 1, all.size)
        return all.single()
    }

    private fun maxLegalName(): Int = checkNotNull(FieldLimits.maxLength(FieldLimits.ISSUER_LEGAL_NAME))

    @Test
    fun anAllBlankFormYieldsExactlyTheFiveRequiredErrorsInFieldOrder() {
        val all = errors(blank())

        assertEquals(
            listOf(
                IssuerField.RUC,
                IssuerField.LEGAL_NAME,
                IssuerField.HEAD_OFFICE_ADDRESS,
                IssuerField.ESTABLISHMENT,
                IssuerField.EMISSION_POINT,
            ),
            all.map { it.field },
        )
        assertTrue(all.all { it is IssuerFieldError.Required })
    }

    @Test
    fun severalFailingFieldsAreAllReportedAtOnce() {
        val form = valid().copy(establishment = "1", emissionPoint = "000", specialTaxpayerNumber = "12-3")

        assertEquals(
            listOf(IssuerField.ESTABLISHMENT, IssuerField.EMISSION_POINT, IssuerField.SPECIAL_TAXPAYER_NUMBER),
            errors(form).map { it.field },
        )
    }

    @Test
    fun aRucWithAWrongCheckDigitIsRefusedAsBadCheckDigit() {
        val form = valid().copy(ruc = SyntheticIdNumbers.withWrongCheckDigit(ruc, 9))

        assertEquals(IssuerFieldError.Identification(IssuerField.RUC, IdentificationVerdict.BadCheckDigit), singleError(form))
    }

    @Test
    fun aRucOfTheWrongLengthReportsTheMeasuredLength() {
        val form = valid().copy(ruc = ruc.dropLast(1))

        assertEquals(
            IssuerFieldError.Identification(IssuerField.RUC, IdentificationVerdict.WrongLength(13, 12)),
            singleError(form),
        )
    }

    @Test
    fun aRucWithSurroundingSpacesIsTrimmedIntoTheProfile() {
        assertEquals(ruc, profile(valid().copy(ruc = "  $ruc ")).ruc)
    }

    @Test
    fun establishmentAndEmissionPointAcceptTheThreeDigitRange() {
        val low = profile(valid().copy(establishment = "001", emissionPoint = "001"))
        val high = profile(valid().copy(establishment = "999", emissionPoint = "999"))

        assertEquals("001", low.establishment)
        assertEquals("999", high.emissionPoint)
    }

    @Test
    fun aCodeThatIsNotThreeAsciiDigitsIsRefused() {
        val fullwidth = "００１"

        for (typed in listOf("1", "0001", "01A", fullwidth)) {
            assertEquals(
                IssuerFieldError.NotThreeDigits(IssuerField.ESTABLISHMENT),
                singleError(valid().copy(establishment = typed)),
            )
            assertEquals(
                IssuerFieldError.NotThreeDigits(IssuerField.EMISSION_POINT),
                singleError(valid().copy(emissionPoint = typed)),
            )
        }
    }

    @Test
    fun aCodeOfThreeZerosIsOutOfRange() {
        assertEquals(IssuerFieldError.OutOfRange(IssuerField.ESTABLISHMENT), singleError(valid().copy(establishment = "000")))
        assertEquals(IssuerFieldError.OutOfRange(IssuerField.EMISSION_POINT), singleError(valid().copy(emissionPoint = "000")))
    }

    @Test
    fun aLegalNameAtTheFacetMaximumIsAcceptedAndOneUnitMoreIsTooLong() {
        val max = maxLegalName()

        assertEquals(max, profile(valid().copy(legalName = "A".repeat(max))).legalName.length)

        val error = singleError(valid().copy(legalName = "A".repeat(max + 1)))
        val text = error as IssuerFieldError.Text
        assertEquals(IssuerField.LEGAL_NAME, text.field)
        val cause = text.cause as SanitizerError.TooLong
        assertEquals(max, cause.maxLength)
        assertEquals(max + 1, cause.actualLength)
    }

    @Test
    fun lengthIsCountedOnTheNfcValueInUtf16Units() {
        val max = maxLegalName()
        // Each decomposed accent is two units as typed and one after NFC, so the raw text is twice the limit.
        val decomposed = "é".repeat(max)

        val accepted = profile(valid().copy(legalName = decomposed)).legalName

        assertEquals(max, accepted.length)
        assertEquals("é".repeat(max), accepted)
        val error = singleError(valid().copy(legalName = decomposed + "e")) as IssuerFieldError.Text
        assertEquals(max + 1, (error.cause as SanitizerError.TooLong).actualLength)
    }

    @Test
    fun aSupplementaryCharacterIsRefusedAsUnsupportedNotCountedAsTwoUnits() {
        val emoji = "😀"

        val error = singleError(valid().copy(legalName = "Test $emoji")) as IssuerFieldError.Text

        assertEquals(IssuerField.LEGAL_NAME, error.field)
        assertTrue(error.cause is SanitizerError.UnsupportedCharacter)
    }

    @Test
    fun theProfileCarriesTheSanitisedTextNotTheTypedText() {
        val form = valid().copy(legalName = "  Test   Emisor\tS.A. ", headOfficeAddress = "Calle Falsa   123", tradeName = "  Mi   Marca ")

        val profile = profile(form)

        assertEquals("Test Emisor S.A.", profile.legalName)
        assertEquals("Calle Falsa 123", profile.headOfficeAddress)
        assertEquals("Mi Marca", profile.tradeName)
    }

    @Test
    fun blankOptionalFieldsBecomeNullNeverEmpty() {
        val form = valid().copy(tradeName = "   ", specialTaxpayerNumber = "  ", withholdingAgentNumber = " ")

        val profile = profile(form)

        assertNull(profile.tradeName)
        assertNull(profile.specialTaxpayerNumber)
        assertNull(profile.withholdingAgent)
    }

    @Test
    fun theSpecialTaxpayerNumberAcceptsThreeToThirteenAsciiLettersOrDigits() {
        for (typed in listOf("123", "a1B2c3", "A".repeat(13))) {
            assertEquals(typed, profile(valid().copy(specialTaxpayerNumber = typed)).specialTaxpayerNumber)
        }
    }

    @Test
    fun theSpecialTaxpayerNumberIsRefusedBelowThreeAndAboveThirteen() {
        assertEquals(
            IssuerFieldError.LengthOutOfRange(IssuerField.SPECIAL_TAXPAYER_NUMBER, 3, 13, 2),
            singleError(valid().copy(specialTaxpayerNumber = "12")),
        )
        assertEquals(
            IssuerFieldError.LengthOutOfRange(IssuerField.SPECIAL_TAXPAYER_NUMBER, 3, 13, 14),
            singleError(valid().copy(specialTaxpayerNumber = "A".repeat(14))),
        )
    }

    @Test
    fun theSpecialTaxpayerNumberRefusesAnythingButAsciiLettersAndDigits() {
        for (typed in listOf("12-3", "ab c", "ééé", "１２３")) {
            assertEquals(
                IssuerFieldError.NotAlphanumeric(IssuerField.SPECIAL_TAXPAYER_NUMBER),
                singleError(valid().copy(specialTaxpayerNumber = typed)),
            )
        }
    }

    @Test
    fun aWithholdingNumberOfOnlyZerosIsEmpty() {
        assertEquals(
            IssuerFieldError.Withholding(IssuerField.WITHHOLDING_AGENT_NUMBER, WithholdingAgentError.Empty),
            singleError(valid().copy(withholdingAgentNumber = "00000000")),
        )
    }

    @Test
    fun aWithholdingNumberKeepsEightDigitsAsText() {
        val eight = "12345678"

        assertEquals(eight, profile(valid().copy(withholdingAgentNumber = eight)).withholdingAgent?.number)
    }

    @Test
    fun aWithholdingNumberOfNineDigitsIsTooLongAfterStrippingZeros() {
        assertEquals(
            IssuerFieldError.Withholding(IssuerField.WITHHOLDING_AGENT_NUMBER, WithholdingAgentError.TooLong(8, 9)),
            singleError(valid().copy(withholdingAgentNumber = "123456789")),
        )
    }

    @Test
    fun leadingZerosAreStrippedBeforeTheLengthIsCounted() {
        val typed = "00" + "12345678"

        assertEquals("12345678", profile(valid().copy(withholdingAgentNumber = typed)).withholdingAgent?.number)
    }

    @Test
    fun aWithholdingNumberThatIsNotNumericIsRefused() {
        assertEquals(
            IssuerFieldError.Withholding(IssuerField.WITHHOLDING_AGENT_NUMBER, WithholdingAgentError.NotNumeric),
            singleError(valid().copy(withholdingAgentNumber = "12a")),
        )
    }

    @Test
    fun theRimpeLegendTravelsAsTheEnum() {
        for (legend in RimpeLegend.entries) {
            assertEquals(legend, profile(valid().copy(rimpeLegend = legend)).rimpeLegend)
        }
    }

    @Test
    fun theProviderRucIsRequiredWhenTheToggleIsOn() {
        val form = valid().copy(providerRucEnabled = true, providerRuc = "  ")

        assertEquals(IssuerFieldError.Required(IssuerField.PROVIDER_RUC), singleError(form))
    }

    @Test
    fun aValidProviderRucIsKeptWhenTheToggleIsOn() {
        val provider = SyntheticIdNumbers.privateRuc(1)

        val profile = profile(valid().copy(providerRucEnabled = true, providerRuc = provider))

        assertEquals(provider, profile.providerRuc)
    }

    @Test
    fun anInvalidProviderRucIsRefusedWhenTheToggleIsOn() {
        val bad = SyntheticIdNumbers.withWrongCheckDigit(SyntheticIdNumbers.privateRuc(1), 9)

        assertEquals(
            IssuerFieldError.Identification(IssuerField.PROVIDER_RUC, IdentificationVerdict.BadCheckDigit),
            singleError(valid().copy(providerRucEnabled = true, providerRuc = bad)),
        )
    }

    @Test
    fun theProviderRucIsNullWhenTheToggleIsOffWhateverWasTyped() {
        val profile = profile(valid().copy(providerRucEnabled = false, providerRuc = "not a ruc"))

        assertNull(profile.providerRuc)
    }

    @Test
    fun noRenderedFormOrErrorHoldsTheEnteredValues() {
        val badRuc = SyntheticIdNumbers.withWrongCheckDigit(ruc, 9)
        val form = valid().copy(ruc = badRuc, establishment = "1", withholdingAgentNumber = "123456789")

        assertEquals("IssuerForm(redacted)", form.toString())
        val rendered = errors(form).joinToString { it.toString() }
        assertFalse(rendered, rendered.contains(badRuc))
        assertFalse(rendered, rendered.contains(legalName))
        assertFalse(rendered, rendered.contains("123456789"))
    }
}
