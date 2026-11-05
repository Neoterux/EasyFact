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

package com.neoterux.easyfact.data.local

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.neoterux.easyfact.data.local.customer.CustomerEmailEntity
import com.neoterux.easyfact.data.local.customer.CustomerEntity
import com.neoterux.easyfact.data.local.invoice.InvoiceEntity
import com.neoterux.easyfact.data.local.invoice.InvoiceLineInputEntity
import com.neoterux.easyfact.data.local.invoice.InvoiceMonthRow
import com.neoterux.easyfact.data.local.invoice.InvoiceStatus
import com.neoterux.easyfact.data.local.invoice.WorklistSkipEntity
import com.neoterux.easyfact.data.local.template.InvoiceTemplateEntity
import com.neoterux.easyfact.data.local.template.TemplateFieldEntity
import com.neoterux.easyfact.data.local.template.TemplateLineEntity
import com.neoterux.easyfact.data.local.template.TemplateWithCustomer
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Tracer for the phase 5 schema: a customer, a template and a line, then one draft found again for its
 * template and month, with its line input, all through Room on the host JVM and the bundled driver.
 */
class Phase5SchemaTracerTest {

    private lateinit var db: AppDatabase

    private val ruc = SyntheticIdNumbers.privateRuc(1)
    private val legalName = "Test Customer S.A."
    private val email = "billing@example.com"
    private val codePattern = "{PREFIX}-{YY}{MM}-TRACER"
    private val descriptionPattern = "Service {MONTH_NAME} {YYYY} tracer"
    private val fieldName = "Tracer Field"
    private val fieldPattern = "Tracer value {YYYY}"

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
    }

    @After
    fun close() = db.close()

    private fun customer() = CustomerEntity(
        identificationType = "04",
        identification = ruc,
        legalName = legalName,
        billingEmail = email,
        address = "1 Example Street",
        phone = "0000000",
        notes = "tracer note",
        lookupStatus = "ACTIVO",
        createdAt = 1,
        updatedAt = 1,
    )

    private fun template(customerId: Long) = InvoiceTemplateEntity(
        customerId = customerId,
        name = "Tracer Template",
        strategy = "ITEMISED",
        paymentMethod = "20",
        createdAt = 2,
        updatedAt = 2,
    )

    private fun draft(templateId: Long, customerId: Long, month: String) = InvoiceEntity(
        templateId = templateId,
        customerId = customerId,
        yearMonth = month,
        status = InvoiceStatus.DRAFT_NAME,
        draftKey = InvoiceEntity.draftKeyOf(templateId, month),
        createdAt = 3,
        updatedAt = 3,
    )

    @Test
    fun oneDraftIsFoundAgainForItsTemplateAndMonthWithItsInput() = runBlocking {
        val customerId = db.customerDao().insert(customer())
        val templateId = db.templateDao().insertTemplate(template(customerId))
        val lineId = db.templateDao().insertLine(
            TemplateLineEntity(
                templateId = templateId,
                position = 0,
                codePattern = codePattern,
                descriptionPattern = descriptionPattern,
                unitPrice = "12.50",
                ivaCode = "0",
            ),
        )
        val dao = db.invoiceDao()
        val key = InvoiceEntity.draftKeyOf(templateId, "2026-10")

        val firstId = dao.insertDraftOrIgnore(draft(templateId, customerId, "2026-10"))
        assertTrue("first draft id: $firstId", firstId > 0)
        assertEquals(firstId, dao.draftByKey(key)?.id)

        assertEquals(-1L, dao.insertDraftOrIgnore(draft(templateId, customerId, "2026-10")))
        assertEquals(firstId, dao.draftByKey(key)?.id)

        dao.putInput(firstId, lineId, "3")
        assertEquals(listOf(InvoiceLineInputEntity(firstId, lineId, "3")), dao.inputs(firstId))
        assertEquals(listOf(InvoiceMonthRow(firstId, templateId, InvoiceStatus.DRAFT_NAME, true)), monthRows("2026-10"))
    }

    private suspend fun monthRows(month: String): List<InvoiceMonthRow> =
        db.invoiceDao().observeMonthRows(month).first()

    @Test
    fun noPhase5EntityPrintsItsContents() {
        val printed = listOf(
            customer(),
            CustomerEmailEntity(customerId = 1, position = 0, email = email),
            template(1),
            TemplateLineEntity(
                templateId = 1,
                position = 0,
                codePattern = codePattern,
                descriptionPattern = descriptionPattern,
                unitPrice = "12.50",
                ivaCode = "0",
            ),
            TemplateFieldEntity(templateId = 1, position = 0, name = fieldName, valuePattern = fieldPattern),
            TemplateWithCustomer(1, "Tracer Template", "ITEMISED", 2, 1, legalName, false, null, null, null, null, 1),
            draft(1, 1, "2026-10").copy(lumpSumAmount = "99.99"),
            InvoiceLineInputEntity(1, 1, "3"),
            WorklistSkipEntity(1, "2026-10", 4),
            InvoiceMonthRow(1, 1, InvoiceStatus.DRAFT_NAME, true),
        ).map { it.toString() }

        val secrets = listOf(ruc, legalName, email, codePattern, descriptionPattern, fieldName, fieldPattern, "99.99")
        for (text in printed) {
            for (secret in secrets) assertFalse("'$text' leaks '$secret'", text.contains(secret))
            assertTrue("'$text' is not a fixed redacted string", text.endsWith("(redacted)"))
        }
        assertNotNull(printed.firstOrNull())
    }
}
