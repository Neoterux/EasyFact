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

import com.neoterux.easyfact.data.local.invoice.InvoiceEntity
import com.neoterux.easyfact.data.local.invoice.InvoiceLineInputEntity
import com.neoterux.easyfact.data.local.invoice.InvoiceStatus
import com.neoterux.easyfact.feature.invoicing.domain.DraftId
import com.neoterux.easyfact.invoicing.result.Outcome
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * A [TemplateRig] with a [DraftRepository] on the same in-memory database and a fixed clock, and the builders
 * the draft tests share. Every identification comes from the synthetic generator.
 */
internal class DraftRig {
    val templates = TemplateRig()
    val db get() = templates.db
    val clock: Clock = Clock.fixed(Instant.parse("2026-10-05T15:00:00Z"), ZoneOffset.UTC)
    val drafts = DraftRepository(templates.db, clock)

    fun close() = templates.close()

    /**
     * Saves an itemised template of a new customer with two lines; returns the ids. A template is only saved for
     * an active customer, so [customerArchivedFrom] archives the customer afterwards.
     */
    suspend fun template(customerArchivedFrom: String? = null): TemplateIds {
        val customer = templates.customer()
        val id = (templates.repository.save(templateInput(customer)) as Outcome.Ok).value
        if (customerArchivedFrom != null) db.customerDao().setArchivedFrom(customer, customerArchivedFrom, 1)
        return TemplateIds(id, customer, templates.repository.get(id)!!.lines.map { it.id!! })
    }

    /** A committed document of [template] for [month], with the given inputs and an optional lump sum. */
    suspend fun committed(
        template: TemplateIds,
        status: String,
        month: String,
        inputs: Map<Long, String> = emptyMap(),
        lumpSum: String? = null,
        committedAt: Long = 9,
    ): Long {
        require(status != InvoiceStatus.DRAFT_NAME) { "use openOrCreate for a draft" }
        val invoices = db.invoiceDao()
        val id = invoices.insertDraftOrIgnore(
            InvoiceEntity(
                templateId = template.id,
                customerId = template.customerId,
                yearMonth = month,
                status = status,
                draftKey = null,
                lumpSumAmount = lumpSum,
                createdAt = 5,
                updatedAt = 5,
                committedAt = committedAt,
            ),
        )
        if (inputs.isNotEmpty()) {
            invoices.putInputs(inputs.map { (line, quantity) -> InvoiceLineInputEntity(id, line, quantity) })
        }
        return id
    }
}

internal class TemplateIds(val id: Long, val customerId: Long, val lineIds: List<Long>) {
    val first get() = lineIds[0]
    val second get() = lineIds[1]
}

internal fun Outcome<DraftId, *>.draftId(): DraftId = (this as Outcome.Ok).value
