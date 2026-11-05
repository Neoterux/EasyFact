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

import com.neoterux.easyfact.data.local.invoice.InvoiceStatus
import com.neoterux.easyfact.data.local.invoice.WorklistSkipEntity
import com.neoterux.easyfact.feature.templates.domain.ExtraField
import com.neoterux.easyfact.feature.templates.domain.TemplateSaveError
import com.neoterux.easyfact.invoicing.result.Outcome
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Duplicating a template (TMPL-07, D-27): an unsaved copy that, once saved, is a new template with new line ids
 * and none of the original's draft, skip or document. Real in-memory Room.
 */
class TemplateDuplicateTest {

    private lateinit var rig: TemplateRig
    private val repository get() = rig.repository

    @Before
    fun open() {
        rig = TemplateRig()
    }

    @After
    fun close() = rig.close()

    @Test
    fun aDuplicateIsAnUnsavedInputWithTheSuffixTheSameCustomerAndFreshLines() = runTest {
        val customer = rig.customer()
        val fields = listOf(ExtraField("Orden", "{YYYY}"), ExtraField("Centro", "{MM}"))
        val id = (repository.save(templateInput(customer, extraFields = fields)) as Outcome.Ok).value
        val original = repository.get(id)!!

        val copy = (repository.duplicate(id, " (copia)") as Outcome.Ok).value

        assertNull(copy.id)
        assertEquals("Servicios profesionales mensuales (copia)", copy.name)
        assertEquals(customer, copy.customerId)
        assertEquals(original.strategy, copy.strategy)
        assertEquals(original.paymentMethod, copy.paymentMethod)
        assertEquals(original.lines.map { it.codePattern to it.descriptionPattern }, copy.lines.map { it.codePattern to it.descriptionPattern })
        assertEquals(original.lines.map { it.unitPrice }, copy.lines.map { it.unitPrice })
        assertTrue(copy.lines.all { it.id == null })
        assertEquals(fields, copy.extraFields)
        assertEquals(1, rig.db.templateDao().observeAll().first().size)
    }

    @Test
    fun savingTheDuplicateCreatesANewTemplateWithNewLineIdsAndNoHistory() = runTest {
        val customer = rig.customer()
        val id = (repository.save(templateInput(customer)) as Outcome.Ok).value
        val draft = rig.invoice(id, customer, InvoiceStatus.DRAFT_NAME, month = "2026-10")
        rig.invoice(id, customer, InvoiceStatus.AUTHORIZED_NAME, month = "2026-09")
        rig.db.invoiceDao().insertSkip(WorklistSkipEntity(id, "2026-08", 1))
        rig.db.invoiceDao().putInput(draft, repository.get(id)!!.lines[0].id!!, "4")

        val copy = (repository.duplicate(id, " (copia)") as Outcome.Ok).value
        val copyId = (repository.save(copy) as Outcome.Ok).value

        assertNotEquals(id, copyId)
        val original = repository.get(id)!!
        val saved = repository.get(copyId)!!
        assertEquals(original.lines.size, saved.lines.size)
        assertTrue(saved.lines.map { it.id }.intersect(original.lines.map { it.id }.toSet()).isEmpty())
        assertEquals(original.lines.map { it.codePattern }, saved.lines.map { it.codePattern })
        assertFalse(saved.customerLocked)
        val invoices = rig.db.invoiceDao()
        assertTrue(invoices.forTemplateAndMonth(copyId, "2026-10").isEmpty())
        assertTrue(invoices.forTemplateAndMonth(copyId, "2026-09").isEmpty())
        assertNull(invoices.skip(copyId, "2026-08"))
        // The original keeps its own history.
        assertEquals(1, invoices.forTemplateAndMonth(id, "2026-09").size)
        assertEquals(mapOf(original.lines[0].id!! to "4"), invoices.inputs(draft).associate { it.templateLineId to it.quantity })
    }

    @Test
    fun duplicatingAMissingTemplateIsNotFound() = runTest {
        assertEquals(Outcome.Err(TemplateSaveError.NotFound), repository.duplicate(404, " (copia)"))
    }
}
