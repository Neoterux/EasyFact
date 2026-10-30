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

import com.neoterux.easyfact.invoicing.accesskey.AccessKey
import com.neoterux.easyfact.invoicing.accesskey.KeyDerivation
import com.neoterux.easyfact.invoicing.mapping.Buyer
import com.neoterux.easyfact.invoicing.mapping.BuyerIdType
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.mapping.InvoiceMapper
import com.neoterux.easyfact.invoicing.mapping.InvoiceRequest
import com.neoterux.easyfact.invoicing.mapping.IssuerProfile
import com.neoterux.easyfact.invoicing.mapping.PaymentMethod
import com.neoterux.easyfact.invoicing.mapping.PaymentTerms
import com.neoterux.easyfact.invoicing.mapping.ResolvedLine
import com.neoterux.easyfact.invoicing.mapping.RimpeLegend
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.verify.XsdGate
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import com.neoterux.easyfact.testing.SyntheticIdentifiers
import java.math.BigDecimal
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Phase 4 core tracer: a filled [IssuerForm] validates into an [IssuerProfile], the profile maps
 * through [InvoiceMapper] and the writer, and the octets pass the unmodified XSD gate. It proves that the
 * value the issuer form persists is the value the engine accepts (D-28).
 */
class IssuerProfileTracerTest {

    private val issueDate: LocalDate = LocalDate.of(2026, 10, 27)
    private val ruc = SyntheticIdNumbers.privateRuc(0)

    private fun form(legalName: String = "Test Emisor S.A."): IssuerForm = IssuerForm(
        ruc = ruc,
        legalName = legalName,
        tradeName = null,
        headOfficeAddress = "Calle Falsa 123",
        establishment = "001",
        emissionPoint = "002",
        accountingRequired = false,
        specialTaxpayerNumber = null,
        rimpeLegend = RimpeLegend.EMPRENDEDOR,
        withholdingAgentNumber = "00012345",
        providerRucEnabled = false,
        providerRuc = null,
    )

    private fun profile(form: IssuerForm = form()): IssuerProfile = when (val outcome = IssuerProfileValidator.validate(form)) {
        is Outcome.Ok -> outcome.value
        is Outcome.Err -> throw AssertionError("expected a profile, got ${outcome.error}")
    }

    private fun accessKey(): AccessKey = when (
        val outcome = KeyDerivation.accessKey(
            issuerRuc = ruc,
            environmentCode = Environment.TEST.code,
            establishment = "001",
            emissionPoint = "002",
            sequential = 123L,
            issueDate = issueDate,
        )
    ) {
        is Outcome.Ok -> outcome.value
        is Outcome.Err -> throw AssertionError("expected a key, got ${outcome.error}")
    }

    private fun request(issuer: IssuerProfile): InvoiceRequest = InvoiceRequest(
        issuer = issuer,
        buyer = Buyer(
            idType = BuyerIdType.CEDULA,
            identification = SyntheticIdNumbers.cedula(0),
            legalName = SyntheticIdentifiers.CUSTOMER_NAME,
            billingEmail = SyntheticIdentifiers.BILLING_EMAIL,
        ),
        lines = listOf(
            ResolvedLine(
                code = "SRV-01",
                description = "Servicio profesional de prueba",
                quantity = BigDecimal("1"),
                unitPrice = BigDecimal("100"),
                ivaRateCode = "4",
            ),
        ),
        payment = PaymentTerms(PaymentMethod.WITHOUT_FINANCIAL_SYSTEM),
        environment = Environment.TEST,
        issueDate = issueDate,
        sequential = 123L,
        accessKey = accessKey(),
    )

    @Test
    fun aFilledFormValidatesIntoTheProfileTheUserMeant() {
        val profile = profile()

        assertEquals(ruc, profile.ruc)
        assertEquals("12345", profile.withholdingAgent?.number)
        assertNull(profile.providerRuc)
        assertEquals(RimpeLegend.EMPRENDEDOR, profile.rimpeLegend)
        assertEquals("Test Emisor S.A.", profile.legalName)
        assertNull(profile.tradeName)
    }

    @Test
    fun theValidatedProfileMapsToOctetsThatPassTheUnmodifiedXsdGate() {
        val mapped = when (val outcome = InvoiceMapper.map(request(profile()))) {
            is Outcome.Ok -> outcome.value
            is Outcome.Err -> throw AssertionError("expected a mapped invoice, got ${outcome.error}")
        }
        val document = mapped.value.document

        XsdGate.validate(document.octets())

        val xml = String(document.root, Charsets.UTF_8)
        assertTrue(xml, xml.contains("<contribuyenteRimpe>CONTRIBUYENTE RÉGIMEN RIMPE</contribuyenteRimpe>"))
        assertTrue(xml, xml.contains("<agenteRetencion>12345</agenteRetencion>"))
    }

    @Test
    fun aNameTypedWithDoubledSpacesAndADecomposedAccentComesBackNormalised() {
        val typed = "Test  Café   S.A."
        val expected = "Test Café S.A."

        val profile = profile(form(legalName = typed))

        assertEquals(expected, profile.legalName)
    }
}
