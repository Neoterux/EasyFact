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
import com.neoterux.easyfact.feature.worklist.domain.WorklistState
import com.neoterux.easyfact.feature.worklist.domain.stateOf
import java.time.YearMonth
import java.time.format.DateTimeParseException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

/**
 * What the document screen shows about one stored document (UI-SPEC S3): whose it is, which template and month, and
 * its [state] on the worklist's scale, read through the same `stateOf` mapping the worklist uses so the two screens
 * never disagree about a status.
 *
 * The record names a customer, so [toString] is a fixed string.
 */
data class DocumentSummary(
    val id: Long,
    val templateId: Long,
    val templateName: String,
    val customerName: String,
    val month: YearMonth,
    val state: WorklistState,
) {
    override fun toString(): String = "DocumentSummary(redacted)"
}

/**
 * The document screen's read side (D-13). It only reads: nothing here writes a row, so the screen cannot change a
 * committed document. Phase 6 and 7 grow this into the full document view and keep the entry point.
 */
@Singleton
class DocumentRepository @Inject constructor(
    private val db: AppDatabase,
) {

    /**
     * The summary of document [documentId], re-emitted when the document, its template or its customer changes.
     * `null` when there is no such document, or its template, customer or month cannot be read. A document that is
     * still a draft is summarised like any other; the screen then shows its state and no notice.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeSummary(documentId: Long): Flow<DocumentSummary?> {
        val invoices = db.invoiceDao()
        val templates = db.templateDao()
        val customers = db.customerDao()
        return invoices.observe(documentId).flatMapLatest { row ->
            val month = row?.let { parseMonthOrNull(it.yearMonth) }
            if (row == null || month == null) {
                flowOf(null)
            } else {
                combine(templates.observe(row.templateId), customers.observe(row.customerId)) { template, customer ->
                    if (template == null || customer == null) {
                        null
                    } else {
                        DocumentSummary(
                            id = row.id,
                            templateId = row.templateId,
                            templateName = template.name,
                            customerName = customer.legalName,
                            month = month,
                            state = stateOf(row.status),
                        )
                    }
                }
            }
        }
    }

    /** An unreadable stored period reads as none, so a corrupt value shows as a missing document and never crashes. */
    private fun parseMonthOrNull(text: String): YearMonth? =
        try {
            YearMonth.parse(text)
        } catch (_: DateTimeParseException) {
            null
        }
}
