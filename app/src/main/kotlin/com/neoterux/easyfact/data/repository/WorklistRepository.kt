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

import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.data.local.invoice.InvoiceMonthRow
import com.neoterux.easyfact.data.local.template.TemplateWithCustomer
import com.neoterux.easyfact.feature.worklist.domain.WorklistPage
import com.neoterux.easyfact.feature.worklist.domain.WorklistRecord
import com.neoterux.easyfact.feature.worklist.domain.WorklistTemplate
import com.neoterux.easyfact.feature.worklist.domain.derive
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.format.DateTimeParseException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * The monthly worklist (ISSUE-01): the templates, the month's documents and the month's skips read from Room and
 * turned into rows by the pure [derive] function. This class holds no rule of its own.
 */
@Singleton
class WorklistRepository @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
) {

    /**
     * The page for [month], re-emitted when a template, a document, an input or a skip changes. [defaultPeriod] is
     * the month the app opens on (see [BillingCutoffRepository.observeDefaultPeriod]); it decides which past
     * months list a template. The authorized total is not stored yet (Phase 6, D-08), so every record carries `null`.
     */
    fun observeMonth(month: YearMonth, defaultPeriod: YearMonth): Flow<WorklistPage> {
        val key = month.toString()
        val invoices = db.invoiceDao()
        return combine(
            db.templateDao().observeWithCustomer(),
            invoices.observeMonthRows(key),
            invoices.observeSkips(key),
        ) { templates, rows, skips ->
            derive(
                month = month,
                defaultPeriod = defaultPeriod,
                templates = templates.map(::toWorklistTemplate),
                records = rows.map(::toWorklistRecord),
                skippedTemplateIds = skips.mapTo(HashSet()) { it.templateId },
            )
        }
    }

    private fun toWorklistTemplate(row: TemplateWithCustomer) = WorklistTemplate(
        templateId = row.templateId,
        templateName = row.templateName,
        customerId = row.customerId,
        customerName = row.customerLegalName,
        createdIn = YearMonth.from(Instant.ofEpochMilli(row.createdAt).atZone(clock.zone)),
        customerArchivedFrom = row.archivedFromPeriod?.let(::parseMonthOrNull),
    )

    private fun toWorklistRecord(row: InvoiceMonthRow) = WorklistRecord(
        invoiceId = row.invoiceId,
        templateId = row.templateId,
        status = row.status,
        hasInputs = row.hasInputs,
        authorizedTotal = null,
    )

    /** An unreadable stored period reads as no archive, so a corrupt value never hides a template. */
    private fun parseMonthOrNull(text: String): YearMonth? =
        try {
            YearMonth.parse(text)
        } catch (_: DateTimeParseException) {
            null
        }
}
