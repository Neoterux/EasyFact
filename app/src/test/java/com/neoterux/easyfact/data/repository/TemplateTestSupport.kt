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

package com.neoterux.easyfact.data.repository

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.data.local.customer.CustomerEntity
import com.neoterux.easyfact.data.local.invoice.InvoiceEntity
import com.neoterux.easyfact.data.local.invoice.InvoiceStatus
import com.neoterux.easyfact.feature.templates.domain.ExtraField
import com.neoterux.easyfact.feature.templates.domain.LineDefinition
import com.neoterux.easyfact.feature.templates.domain.TemplateInput
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.invoicing.mapping.PaymentMethod
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * An in-memory Room database with a [TemplateRepository] on a fixed clock, and the builders the template tests
 * share. Every identification comes from the synthetic generator and every name is a placeholder.
 */
internal class TemplateRig {
    val db: AppDatabase = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
    val repository = TemplateRepository(db, Clock.fixed(Instant.parse("2026-10-05T15:00:00Z"), ZoneOffset.UTC))
    private var nextIndex = 20

    fun close() = db.close()

    suspend fun customer(address: String? = null, phone: String? = null, archivedFrom: String? = null): Long =
        db.customerDao().insert(
            CustomerEntity(
                identificationType = "04",
                identification = SyntheticIdNumbers.privateRuc(nextIndex++),
                legalName = "Test Customer S.A.",
                billingEmail = "customer@example.com",
                address = address,
                phone = phone,
                archivedFromPeriod = archivedFrom,
                createdAt = 1,
                updatedAt = 1,
            ),
        )

    /** Inserts a document of [templateId] in [status]; a draft gets its draft key, every other status none. */
    suspend fun invoice(templateId: Long, customerId: Long, status: String, month: String = "2026-09"): Long =
        db.invoiceDao().insertDraftOrIgnore(
            InvoiceEntity(
                templateId = templateId,
                customerId = customerId,
                yearMonth = month,
                status = status,
                draftKey = if (status == InvoiceStatus.DRAFT_NAME) InvoiceEntity.draftKeyOf(templateId, month) else null,
                createdAt = 5,
                updatedAt = 5,
                committedAt = if (status == InvoiceStatus.DRAFT_NAME) null else 9,
            ),
        )
}

internal fun line(
    code: String = "{YY}{MM}",
    description: String = "Servicios profesionales {Month_name} {YYYY}",
    price: String? = "40.00",
    iva: String? = "0",
    id: Long? = null,
) = LineDefinition(id, code, description, price?.let(::BigDecimal), iva)

internal fun templateInput(
    customerId: Long?,
    id: Long? = null,
    name: String = "Servicios profesionales mensuales",
    strategy: TemplateStrategy? = TemplateStrategy.ITEMISED,
    lines: List<LineDefinition> = listOf(line(), line(code = "{YY}{MM}-B", description = "Consulta adicional", price = "25.50", iva = "4")),
    payment: PaymentMethod = PaymentMethod.OTHER_WITH_FINANCIAL_SYSTEM,
    extraFields: List<ExtraField> = emptyList(),
) = TemplateInput(id, customerId, name, strategy, lines, payment, null, extraFields)
