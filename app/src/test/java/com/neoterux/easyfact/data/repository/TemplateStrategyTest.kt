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

import com.neoterux.easyfact.data.local.invoice.InvoiceLineInputEntity
import com.neoterux.easyfact.data.local.invoice.InvoiceStatus
import com.neoterux.easyfact.feature.templates.domain.ExtraField
import com.neoterux.easyfact.feature.templates.domain.TemplateFieldError
import com.neoterux.easyfact.feature.templates.domain.TemplateInput
import com.neoterux.easyfact.feature.templates.domain.TemplateSaveError
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.invoicing.result.Outcome
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The repository's own rules for a saved template: the strategy lock (OD-4), the customer lock (D-30), draft-safe
 * line edits (research Pitfall 3), the extra-field budget and names (D-25). Real in-memory Room.
 */
class TemplateStrategyTest {

    private lateinit var rig: TemplateRig
    private val repository get() = rig.repository

    @Before
    fun open() {
        rig = TemplateRig()
    }

    @After
    fun close() = rig.close()

    private suspend fun saved(input: TemplateInput): Long = (repository.save(input) as Outcome.Ok).value

    private suspend fun refusedWith(input: TemplateInput): List<TemplateFieldError> =
        ((repository.save(input) as Outcome.Err).error as TemplateSaveError.Fields).errors

    private fun fields(count: Int) = List(count) { ExtraField("Field ${it + 1}", "{YYYY}-${it + 1}") }

    @Test
    fun changingTheStrategyOfASavedTemplateIsRefusedAndNothingChanges() = runTest {
        val customer = rig.customer()
        val id = saved(templateInput(customer))
        val before = repository.get(id)!!

        val lumpSum = before.toInput().copy(strategy = TemplateStrategy.LUMP_SUM, lines = listOf(before.lines[0].copy(unitPrice = null)))

        assertEquals(Outcome.Err(TemplateSaveError.StrategyLocked), repository.save(lumpSum))
        assertEquals(before, repository.get(id))
    }

    @Test
    fun theCustomerMayChangeBeforeTheFirstDocumentAndWithOnlyADraft() = runTest {
        val first = rig.customer()
        val second = rig.customer()
        val third = rig.customer()
        val id = saved(templateInput(first))

        saved(repository.get(id)!!.toInput().copy(customerId = second))
        assertEquals(second, repository.get(id)!!.customerId)
        assertFalse(repository.get(id)!!.customerLocked)

        rig.invoice(id, second, InvoiceStatus.DRAFT_NAME)
        saved(repository.get(id)!!.toInput().copy(customerId = third))
        assertEquals(third, repository.get(id)!!.customerId)
        assertFalse(repository.isCustomerLocked(id))
    }

    @Test
    fun aCommittedInvoiceLocksTheCustomerButNotTheRestOfTheTemplate() = runTest {
        listOf(InvoiceStatus.AUTHORIZED_NAME, InvoiceStatus.SUBMITTED.name).forEach { status ->
            val owner = rig.customer()
            val other = rig.customer()
            val id = saved(templateInput(owner))
            rig.invoice(id, owner, status)

            val template = repository.get(id)!!
            assertTrue(status, template.customerLocked)
            assertTrue(status, repository.isCustomerLocked(id))
            assertEquals(status, Outcome.Err(TemplateSaveError.CustomerLocked), repository.save(template.toInput().copy(customerId = other)))
            assertEquals(status, owner, repository.get(id)!!.customerId)
            // Renaming, with the customer unchanged, is still allowed on a locked template.
            saved(template.toInput().copy(name = "Renamed $status"))
            assertEquals("Renamed $status", repository.get(id)!!.name)
        }
    }

    @Test
    fun removingALineClearsItsDraftInputOnlyAndKeepsTheOthersAndTheCommittedOnes() = runTest {
        val customer = rig.customer()
        val id = saved(templateInput(customer, lines = listOf(line(code = "A", description = "Line A"), line(code = "B", description = "Line B"))))
        val original = repository.get(id)!!
        val lineA = original.lines[0].id!!
        val lineB = original.lines[1].id!!
        val draft = rig.invoice(id, customer, InvoiceStatus.DRAFT_NAME, month = "2026-10")
        val committed = rig.invoice(id, customer, InvoiceStatus.AUTHORIZED_NAME, month = "2026-09")
        val invoices = rig.db.invoiceDao()
        invoices.putInput(draft, lineA, "3")
        invoices.putInput(draft, lineB, "5")
        // putInput refuses a committed document, so the committed input is written with the batch insert.
        invoices.putInputs(listOf(InvoiceLineInputEntity(committed, lineB, "7")))

        val edited = original.toInput().copy(
            lines = listOf(
                original.lines[0].copy(descriptionPattern = "Line A, renamed"),
                line(code = "C", description = "Line C"),
            ),
        )
        saved(edited)

        val after = repository.get(id)!!
        assertEquals(lineA, after.lines[0].id)
        assertEquals("Line A, renamed", after.lines[0].descriptionPattern)
        val lineC = after.lines[1].id!!
        assertTrue(lineC != lineA && lineC != lineB)
        assertEquals(mapOf(lineA to "3"), invoices.inputs(draft).associate { it.templateLineId to it.quantity })
        assertEquals(mapOf(lineB to "7"), invoices.inputs(committed).associate { it.templateLineId to it.quantity })
    }

    @Test
    fun aLineIdOfAnotherTemplateOrAnUnknownTemplateIsNotFound() = runTest {
        val customer = rig.customer()
        val first = saved(templateInput(customer))
        val second = saved(templateInput(customer, name = "Second template"))
        val foreignLine = repository.get(first)!!.lines[0].id!!
        val secondInput = repository.get(second)!!.toInput()

        assertEquals(
            Outcome.Err(TemplateSaveError.NotFound),
            repository.save(secondInput.copy(lines = listOf(line(id = foreignLine)))),
        )
        assertEquals(Outcome.Err(TemplateSaveError.NotFound), repository.save(secondInput.copy(id = second + 100)))
        assertEquals(Outcome.Err(TemplateSaveError.NotFound), repository.save(templateInput(customer, lines = listOf(line(id = foreignLine)))))
        assertEquals(2, repository.get(first)!!.lines.size)
        assertEquals(2, repository.get(second)!!.lines.size)
    }

    @Test
    fun theFieldBudgetIsElevenWhenTheCustomerHasAddressAndPhone() = runTest {
        val customer = rig.customer(address = "Test Street 1", phone = "0000000")

        val id = saved(templateInput(customer, extraFields = fields(11)))

        assertEquals(11, repository.get(id)!!.extraFields.size)
        assertEquals(
            listOf<TemplateFieldError>(TemplateFieldError.TooManyFields(-1)),
            refusedWith(templateInput(customer, extraFields = fields(12))),
        )
    }

    @Test
    fun theSameTwelveFieldsFitACustomerWithNeitherAddressNorPhone() = runTest {
        val customer = rig.customer()

        val id = saved(templateInput(customer, extraFields = fields(12)))

        assertEquals(12, repository.get(id)!!.extraFields.size)
        assertEquals(
            listOf<TemplateFieldError>(TemplateFieldError.TooManyFields(-1)),
            refusedWith(templateInput(customer, extraFields = fields(14))),
        )
    }

    @Test
    fun anExistingTemplateIsRefusedWhenItsCustomerGainsAnAddressAndOverflows() = runTest {
        val bare = rig.customer()
        val full = rig.customer(address = "Test Street 1", phone = "0000000")
        val id = saved(templateInput(bare, extraFields = fields(12)))

        assertEquals(
            listOf<TemplateFieldError>(TemplateFieldError.TooManyFields(-1)),
            refusedWith(repository.get(id)!!.toInput().copy(customerId = full)),
        )
        assertEquals(bare, repository.get(id)!!.customerId)
    }

    @Test
    fun extraFieldNamesAreUniqueIgnoringCaseAndSpacesAndNotReserved() = runTest {
        val customer = rig.customer()

        assertEquals(
            listOf<TemplateFieldError>(TemplateFieldError.FieldNameDuplicate(1)),
            refusedWith(templateInput(customer, extraFields = listOf(ExtraField("Orden", "{YYYY}"), ExtraField("orden ", "{MM}")))),
        )
        assertEquals(
            listOf<TemplateFieldError>(TemplateFieldError.FieldNameDuplicate(1)),
            refusedWith(templateInput(customer, extraFields = listOf(ExtraField("Código", "1"), ExtraField("CODIGO", "2")))),
        )
        listOf("Dirección", "direccion", " EMAIL ", "Teléfono", "ruc proveedor").forEach { reserved ->
            assertEquals(
                reserved,
                listOf<TemplateFieldError>(TemplateFieldError.FieldNameReserved(0)),
                refusedWith(templateInput(customer, extraFields = listOf(ExtraField(reserved, "x")))),
            )
        }
        assertEquals(
            listOf<TemplateFieldError>(TemplateFieldError.FieldNameRequired(0)),
            refusedWith(templateInput(customer, extraFields = listOf(ExtraField("  ", "x")))),
        )
    }

    @Test
    fun extraFieldsKeepTheOrderTheUserGaveAcrossSaveAndReload() = runTest {
        val customer = rig.customer()
        val given = listOf(ExtraField("Zeta", "{YYYY}"), ExtraField("Alfa", "{MM}"), ExtraField("Medio", "x"))

        val id = saved(templateInput(customer, extraFields = given))
        saved(repository.get(id)!!.toInput())

        assertEquals(given, repository.get(id)!!.extraFields)
        assertNotNull(repository.get(id))
    }
}
