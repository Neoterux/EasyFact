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

package com.neoterux.easyfact.feature.worklist

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.data.local.customer.CustomerEntity
import com.neoterux.easyfact.data.local.invoice.InvoiceEntity
import com.neoterux.easyfact.data.local.invoice.InvoiceStatus
import com.neoterux.easyfact.data.local.template.InvoiceTemplateEntity
import com.neoterux.easyfact.data.local.template.TemplateLineEntity
import com.neoterux.easyfact.data.repository.BillingCutoffRepository
import com.neoterux.easyfact.data.repository.WorklistRepository
import com.neoterux.easyfact.feature.worklist.domain.RowDetail
import com.neoterux.easyfact.feature.worklist.domain.WorklistState
import com.neoterux.easyfact.feature.worklist.domain.WorklistSummary
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Tracer for the worklist: a customer, a template and a draft in Room, the default period from the clock and the
 * cutoff, and one Draft row with the headline "0 of 1 issued, 1 pending" out of the pure derivation.
 */
class WorklistTracerTest {

    private val zone = ZoneId.of("America/Guayaquil")
    private val today = Instant.parse("2026-11-05T15:00:00Z")
    private val clock = Clock.fixed(today, zone)

    private lateinit var db: AppDatabase

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
    }

    @After
    fun close() = db.close()

    private suspend fun customerAndTemplate(): Pair<Long, Long> {
        val customerId = db.customerDao().insert(
            CustomerEntity(
                identificationType = "04",
                identification = SyntheticIdNumbers.privateRuc(1),
                legalName = "Test Customer S.A.",
                billingEmail = "billing@example.com",
                createdAt = 1,
                updatedAt = 1,
            ),
        )
        val templateId = db.templateDao().insertTemplate(
            InvoiceTemplateEntity(
                customerId = customerId,
                name = "Tracer Template",
                strategy = "ITEMISED",
                paymentMethod = "20",
                createdAt = today.toEpochMilli(),
                updatedAt = today.toEpochMilli(),
            ),
        )
        return customerId to templateId
    }

    @Test
    fun aStoredDraftAppearsAsOneDraftRowInTheMonthTheAppOpensOn() = runBlocking {
        val cutoff = BillingCutoffRepository(db, clock)
        val worklist = WorklistRepository(db, clock)
        val (customerId, templateId) = customerAndTemplate()
        val lineId = db.templateDao().insertLine(
            TemplateLineEntity(
                templateId = templateId,
                position = 0,
                codePattern = "{PREFIX}-{YY}{MM}-TRACER",
                descriptionPattern = "Service {MONTH_NAME} {YYYY}",
                unitPrice = "12.50",
                ivaCode = "0",
            ),
        )
        val draftId = db.invoiceDao().insertDraftOrIgnore(
            InvoiceEntity(
                templateId = templateId,
                customerId = customerId,
                yearMonth = "2026-10",
                status = InvoiceStatus.DRAFT_NAME,
                draftKey = InvoiceEntity.draftKeyOf(templateId, "2026-10"),
                createdAt = 3,
                updatedAt = 3,
            ),
        )
        db.invoiceDao().putInput(draftId, lineId, "3")

        val defaultPeriod = cutoff.observeDefaultPeriod().first()
        assertEquals(YearMonth.of(2026, 10), defaultPeriod)

        val page = worklist.observeMonth(defaultPeriod, defaultPeriod).first()
        assertEquals(1, page.rows.size)
        val row = page.rows.single()
        assertEquals(WorklistState.DRAFT, row.state)
        assertEquals(RowDetail.InputsSaved, row.detail)
        assertEquals(draftId, row.draftId)
        assertEquals(WorklistSummary(issued = 0, total = 1, pending = 1, skipped = 0), page.summary)
    }

    @Test
    fun aPastMonthBeforeTheTemplateExistedDoesNotListIt() = runBlocking {
        val worklist = WorklistRepository(db, clock)
        customerAndTemplate()

        val page = worklist.observeMonth(YearMonth.of(2026, 9), YearMonth.of(2026, 10)).first()

        assertTrue(page.rows.isEmpty())
        assertEquals(WorklistSummary(issued = 0, total = 0, pending = 0, skipped = 0), page.summary)
    }
}
