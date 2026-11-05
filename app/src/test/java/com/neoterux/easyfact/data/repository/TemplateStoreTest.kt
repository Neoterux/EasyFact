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

import com.neoterux.easyfact.feature.templates.domain.ExtraField
import com.neoterux.easyfact.feature.templates.domain.TemplateFieldError
import com.neoterux.easyfact.feature.templates.domain.TemplateInput
import com.neoterux.easyfact.feature.templates.domain.TemplateSaveError
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.feature.templates.domain.TemplateTextPart
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.text.SanitizerError
import java.math.BigDecimal
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Save and read back templates (TMPL-01, TMPL-02, TMPL-03): the tracer from input to Room to `get`, the
 * stable ordered line ids, the boundaries of the text and price rules, and the all-or-nothing write. Real
 * in-memory Room, a fixed clock.
 */
class TemplateStoreTest {

    private lateinit var rig: TemplateRig
    private val repository get() = rig.repository

    @Before
    fun open() {
        rig = TemplateRig()
    }

    @After
    fun close() = rig.close()

    private suspend fun saved(input: TemplateInput): Long =
        (repository.save(input) as Outcome.Ok).value

    private suspend fun refusedWith(input: TemplateInput): List<TemplateFieldError> {
        val result = repository.save(input)
        return ((result as Outcome.Err).error as TemplateSaveError.Fields).errors
    }

    @Test
    fun tracer_anItemisedTemplateIsSavedAndReadBackWithStableOrderedLineIds() = runTest {
        val customer = rig.customer()

        val id = saved(templateInput(customer))
        val template = repository.get(id)!!

        assertEquals("Servicios profesionales mensuales", template.name)
        assertEquals(TemplateStrategy.ITEMISED, template.strategy)
        assertEquals(customer, template.customerId)
        assertEquals(listOf("{YY}{MM}", "{YY}{MM}-B"), template.lines.map { it.codePattern })
        assertEquals(listOf("Servicios profesionales {Month_name} {YYYY}", "Consulta adicional"), template.lines.map { it.descriptionPattern })
        assertEquals(listOf("0", "4"), template.lines.map { it.ivaCode })
        assertTrue(template.lines.all { it.id != null })
        assertEquals(0, BigDecimal("40.00").compareTo(template.lines[0].unitPrice))
        assertEquals(0, BigDecimal("25.50").compareTo(template.lines[1].unitPrice))
        assertNull(template.creditTerm)
        assertTrue(template.extraFields.isEmpty())
    }

    @Test
    fun savingTheReturnedTemplateAgainKeepsTheTemplateIdAndTheLineIds() = runTest {
        val customer = rig.customer()
        val id = saved(templateInput(customer))
        val first = repository.get(id)!!

        val again = saved(first.toInput())
        val second = repository.get(again)!!

        assertEquals(id, again)
        assertEquals(first.lines.map { it.id }, second.lines.map { it.id })
        assertEquals(first, second)
        assertEquals(2, rig.db.templateDao().lines(id).size)
        assertEquals(0, rig.db.templateDao().fields(id).size)
    }

    @Test
    fun twoLinesWithIdenticalPatternsStayTwoRowsWithDistinctIds() = runTest {
        val customer = rig.customer()
        val twin = line(code = "A-{YY}", description = "Same description")

        val id = saved(templateInput(customer, lines = listOf(twin, twin)))
        val lines = repository.get(id)!!.lines

        assertEquals(2, lines.size)
        assertNotEquals(lines[0].id, lines[1].id)
    }

    @Test
    fun lineOrderSurvivesAReload() = runTest {
        val customer = rig.customer()
        val ordered = listOf("Z", "A", "M").map { line(code = it, description = "Line $it") }

        val id = saved(templateInput(customer, lines = ordered))

        assertEquals(listOf("Z", "A", "M"), repository.get(id)!!.lines.map { it.codePattern })
    }

    @Test
    fun aLumpSumTemplateWithOneLineAndNoPriceSaves() = runTest {
        val customer = rig.customer()

        val id = saved(templateInput(customer, strategy = TemplateStrategy.LUMP_SUM, lines = listOf(line(price = null))))

        val template = repository.get(id)!!
        assertEquals(TemplateStrategy.LUMP_SUM, template.strategy)
        assertNull(template.lines.single().unitPrice)
    }

    @Test
    fun aLumpSumTemplateWithTwoLinesIsRefused() = runTest {
        val customer = rig.customer()

        val errors = refusedWith(templateInput(customer, strategy = TemplateStrategy.LUMP_SUM, lines = listOf(line(price = null), line(price = null))))

        assertEquals(listOf<TemplateFieldError>(TemplateFieldError.LumpSumNeedsOneLine), errors)
    }

    @Test
    fun anItemisedTemplateWithNoLinesIsRefusedAndOneLineSaves() = runTest {
        val customer = rig.customer()

        assertEquals(listOf<TemplateFieldError>(TemplateFieldError.NoLines), refusedWith(templateInput(customer, lines = emptyList())))
        assertNotNull(repository.get(saved(templateInput(customer, lines = listOf(line())))))
    }

    @Test
    fun aBlankDescriptionOrCodeIsRefusedWithItsOwnFieldError() = runTest {
        val customer = rig.customer()

        val description = refusedWith(templateInput(customer, lines = listOf(line(), line(description = "  "))))
        val code = refusedWith(templateInput(customer, lines = listOf(line(code = ""))))

        assertEquals(listOf<TemplateFieldError>(TemplateFieldError.LineDescriptionRequired(1)), description)
        assertEquals(listOf<TemplateFieldError>(TemplateFieldError.LineCodeRequired(0)), code)
    }

    @Test
    fun aPriceNeedsAtMostTwoDecimalsAndNotBeNegativeButZeroSaves() = runTest {
        val customer = rig.customer()

        assertEquals(
            listOf<TemplateFieldError>(TemplateFieldError.LinePriceTooPrecise(0)),
            refusedWith(templateInput(customer, lines = listOf(line(price = "12.345")))),
        )
        assertEquals(
            listOf<TemplateFieldError>(TemplateFieldError.LinePriceNegative(0)),
            refusedWith(templateInput(customer, lines = listOf(line(price = "-1")))),
        )
        assertEquals(
            listOf<TemplateFieldError>(TemplateFieldError.LinePriceRequired(0)),
            refusedWith(templateInput(customer, lines = listOf(line(price = null)))),
        )
        val id = saved(templateInput(customer, lines = listOf(line(price = "0"))))
        assertEquals(0, BigDecimal.ZERO.compareTo(repository.get(id)!!.lines.single().unitPrice))
        // Trailing zeros beyond two places are the same amount, not extra precision.
        val padded = saved(templateInput(customer, lines = listOf(line(price = "12.3400"))))
        assertEquals(0, BigDecimal("12.34").compareTo(repository.get(padded)!!.lines.single().unitPrice))
    }

    @Test
    fun aLumpSumLineNeverStoresAPrice() = runTest {
        val customer = rig.customer()

        val id = saved(templateInput(customer, strategy = TemplateStrategy.LUMP_SUM, lines = listOf(line(price = "99.00"))))

        assertNull(repository.get(id)!!.lines.single().unitPrice)
    }

    @Test
    fun theTemplateNameBoundaryIsOneHundredUnits() = runTest {
        val customer = rig.customer()

        assertNotNull(repository.get(saved(templateInput(customer, name = "N".repeat(100)))))
        assertEquals(
            listOf<TemplateFieldError>(TemplateFieldError.NameText(SanitizerError.TooLong("nombrePlantilla", 100, 101))),
            refusedWith(templateInput(customer, name = "N".repeat(101))),
        )
        assertEquals(listOf<TemplateFieldError>(TemplateFieldError.NameRequired), refusedWith(templateInput(customer, name = "   ")))
    }

    @Test
    fun aPatternIsBoundedAtThreeHundredUnitsAndRefusesControlCharacters() = runTest {
        val customer = rig.customer()

        assertNotNull(repository.get(saved(templateInput(customer, lines = listOf(line(description = "D".repeat(300)))))))
        val tooLong = refusedWith(templateInput(customer, lines = listOf(line(description = "D".repeat(301)))))
        val control = refusedWith(templateInput(customer, lines = listOf(line(code = "A\u0007B"))))
        val emoji = refusedWith(templateInput(customer, lines = listOf(line(code = "A😀"))))

        assertEquals(
            listOf<TemplateFieldError>(
                TemplateFieldError.LineText(0, TemplateTextPart.DESCRIPTION, SanitizerError.TooLong("descripcion", 300, 301)),
            ),
            tooLong,
        )
        assertEquals(
            listOf<TemplateFieldError>(
                TemplateFieldError.LineText(0, TemplateTextPart.CODE, SanitizerError.ControlCharacter("codigoPrincipal")),
            ),
            control,
        )
        assertEquals(
            listOf<TemplateFieldError>(
                TemplateFieldError.LineText(0, TemplateTextPart.CODE, SanitizerError.UnsupportedCharacter("codigoPrincipal")),
            ),
            emoji,
        )
    }

    @Test
    fun savedTextIsTheCleanedText() = runTest {
        val customer = rig.customer()

        val id = saved(templateInput(customer, name = "  Servicios   mensuales ", lines = listOf(line(code = " {YY}{MM} "))))

        val template = repository.get(id)!!
        assertEquals("Servicios mensuales", template.name)
        assertEquals("{YY}{MM}", template.lines.single().codePattern)
    }

    @Test
    fun aMissingCustomerOrStrategyIsRefusedByField() = runTest {
        val customer = rig.customer()

        assertEquals(listOf<TemplateFieldError>(TemplateFieldError.CustomerRequired), refusedWith(templateInput(null)))
        assertEquals(listOf<TemplateFieldError>(TemplateFieldError.StrategyRequired), refusedWith(templateInput(customer, strategy = null)))
        assertEquals(Outcome.Err(TemplateSaveError.CustomerNotAvailable), repository.save(templateInput(customer + 100)))
        val archived = rig.customer(archivedFrom = "2026-10")
        assertEquals(Outcome.Err(TemplateSaveError.CustomerNotAvailable), repository.save(templateInput(archived)))
    }

    @Test
    fun aRefusedSaveStoresNothing() = runTest {
        val customer = rig.customer()

        refusedWith(templateInput(customer, lines = emptyList()))

        assertTrue(rig.db.templateDao().observeAll().first().isEmpty())
    }

    @Test
    fun aFailureInsideTheTransactionLeavesThePreviousSaveUnchanged() = runTest {
        val customer = rig.customer()
        val id = saved(templateInput(customer))
        val before = repository.get(id)!!
        val changed = before.toInput().copy(
            name = "Another name",
            lines = listOf(line(code = "NEW", description = "Brand new line")),
            extraFields = listOf(ExtraField("Orden", "{YYYY}")),
        )
        repository.beforeCommit = { error("test hook") }

        val result = repository.save(changed)

        assertEquals(Outcome.Err(TemplateSaveError.RolledBack), result)
        assertEquals(before, repository.get(id))
        assertEquals(0, rig.db.templateDao().fields(id).size)
    }
}
