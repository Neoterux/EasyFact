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

package com.neoterux.easyfact.feature.invoicing

import com.neoterux.easyfact.feature.customers.domain.Customer
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.invoicing.domain.DraftId
import com.neoterux.easyfact.feature.invoicing.domain.DraftSnapshot
import com.neoterux.easyfact.feature.invoicing.domain.PrefillSource
import com.neoterux.easyfact.feature.templates.domain.CreditTermSetting
import com.neoterux.easyfact.feature.templates.domain.ExtraField
import com.neoterux.easyfact.feature.templates.domain.LineDefinition
import com.neoterux.easyfact.feature.templates.domain.Template
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.invoicing.mapping.PaymentMethod
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import java.math.BigDecimal
import java.time.Instant
import java.time.YearMonth

/** Synthetic builders shared by the review tests. Nothing here names a real person, number or address. */
internal object ReviewFixtures {

    val MONTH: YearMonth = YearMonth.of(2026, 10)
    const val CUSTOMER_NAME = "Test Customer S.A."
    const val EMAIL = "customer@example.com"
    val NOW: Instant = Instant.parse("2026-10-20T12:00:00Z")

    /** An itemised line: [price] is the fixed unit price and [iva] the SRI code, both as the template stores them. */
    fun line(
        id: Long,
        code: String = "{YY}{MM}",
        description: String = "Servicios profesionales {Month_name} {YYYY}",
        price: String? = "40.00",
        iva: String? = "0",
    ) = LineDefinition(id, code, description, price?.let(::BigDecimal), iva)

    /** The single line of a lump-sum template: it stores no price. */
    fun lumpLine(id: Long, iva: String? = "4") =
        LineDefinition(id, "{YY}{MM}", "Servicios profesionales {Month_name} {YYYY}", null, iva)

    fun template(
        strategy: TemplateStrategy = TemplateStrategy.ITEMISED,
        lines: List<LineDefinition> = listOf(line(1), line(2, "{YY}{MM}-B", "Consulta adicional", "25.50", "4")),
        extraFields: List<ExtraField> = emptyList(),
        payment: PaymentMethod = PaymentMethod.OTHER_WITH_FINANCIAL_SYSTEM,
        creditTerm: CreditTermSetting? = null,
        customerId: Long = CUSTOMER_ID,
    ) = Template(
        id = TEMPLATE_ID,
        customerId = customerId,
        name = "Monthly plan",
        strategy = strategy,
        lines = lines,
        paymentMethod = payment,
        creditTerm = creditTerm,
        extraFields = extraFields,
        createdAt = NOW,
        customerLocked = false,
    )

    fun customer(
        idType: CustomerIdType = CustomerIdType.RUC,
        email: String = EMAIL,
        address: String? = null,
        phone: String? = null,
    ) = Customer(
        id = CUSTOMER_ID,
        idType = idType,
        identification = if (idType == CustomerIdType.CONSUMIDOR_FINAL) {
            SyntheticIdNumbers.consumidorFinal()
        } else {
            SyntheticIdNumbers.privateRuc(21)
        },
        legalName = CUSTOMER_NAME,
        billingEmail = email,
        extraEmails = emptyList(),
        address = address,
        phone = phone,
        notes = null,
        lookup = null,
        archivedFrom = null,
        builtIn = idType == CustomerIdType.CONSUMIDOR_FINAL,
    )

    fun consumidorFinal(email: String = EMAIL) = customer(CustomerIdType.CONSUMIDOR_FINAL, email)

    fun snapshot(
        quantities: Map<Long, String> = emptyMap(),
        lumpSum: String? = null,
        prefill: PrefillSource? = null,
        month: YearMonth = MONTH,
    ) = DraftSnapshot(
        id = DraftId(DRAFT_ID),
        templateId = TEMPLATE_ID,
        customerId = CUSTOMER_ID,
        month = month,
        quantities = quantities.mapValues { BigDecimal(it.value) },
        lumpSum = lumpSum?.let(::BigDecimal),
        prefill = prefill,
        updatedAt = NOW,
    )

    fun prefill(month: YearMonth, quantities: Map<Long, String> = emptyMap(), lumpSum: String? = null) =
        PrefillSource(
            invoiceId = 77L,
            month = month,
            quantities = quantities.mapValues { BigDecimal(it.value) },
            lumpSum = lumpSum?.let(::BigDecimal),
        )

    /** [count] extra fields with distinct synthetic names. */
    fun extraFields(count: Int): List<ExtraField> = (1..count).map { ExtraField("Field $it", "Value $it") }

    const val TEMPLATE_ID = 5L
    const val CUSTOMER_ID = 9L
    const val DRAFT_ID = 31L
}
