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

package com.neoterux.easyfact.feature.templates

import com.neoterux.easyfact.data.repository.line
import com.neoterux.easyfact.data.repository.templateInput
import com.neoterux.easyfact.feature.templates.domain.EditorModel
import com.neoterux.easyfact.feature.templates.domain.EditorStep
import com.neoterux.easyfact.feature.templates.domain.ExtraField
import com.neoterux.easyfact.feature.templates.domain.LineGap
import com.neoterux.easyfact.feature.templates.domain.OverviewRow
import com.neoterux.easyfact.feature.templates.domain.TemplateInput
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The editor's step model with no screen and no database (UI-SPEC S8, TMPL-01..07): readiness, dirty, locks,
 * budget and the line and field edits.
 */
class TemplateEditorStateTest {

    private val complete = templateInput(
        customerId = 1,
        lines = listOf(line(id = 10), line(id = 11, code = "B", description = "Segunda", price = "25.50", iva = "4"), line(id = 12, code = "C")),
    )

    private fun fresh(input: TemplateInput = templateInput(customerId = 1, name = "", strategy = null, lines = emptyList())) =
        EditorModel(saved = null, applied = input)

    private fun saved(input: TemplateInput = complete.copy(id = 7)) =
        EditorModel(saved = input, applied = input, strategyLocked = true)

    // --- Readiness -----------------------------------------------------------------------------------------------

    @Test
    fun aNewTemplateForACustomerIsReadyOnlyForTheRowsThatDoNotNeedTyping() {
        val model = fresh()

        assertTrue(model.rowReady(OverviewRow.CUSTOMER))
        assertFalse(model.rowReady(OverviewRow.NAME_TYPE))
        assertFalse(model.rowReady(OverviewRow.LINES))
        assertTrue(model.rowReady(OverviewRow.PAYMENT))
        assertTrue(model.rowReady(OverviewRow.EXTRA_FIELDS))
        assertTrue(model.rowReady(OverviewRow.PREVIEW))
        assertEquals(listOf(OverviewRow.NAME_TYPE, OverviewRow.LINES), model.missingRows())
        assertFalse(model.canSave)
    }

    @Test
    fun withoutACustomerTheCustomerRowIsMissingToo() {
        val model = fresh(templateInput(customerId = null, name = "", strategy = null, lines = emptyList()))

        assertEquals(listOf(OverviewRow.CUSTOMER, OverviewRow.NAME_TYPE, OverviewRow.LINES), model.missingRows())
    }

    @Test
    fun theNameAndTheStrategyBothHaveToBeSet() {
        assertFalse(fresh(complete.copy(name = "   ")).rowReady(OverviewRow.NAME_TYPE))
        assertFalse(fresh(complete.copy(strategy = null)).rowReady(OverviewRow.NAME_TYPE))
        assertTrue(fresh(complete).rowReady(OverviewRow.NAME_TYPE))
    }

    @Test
    fun aCompleteTemplateCanBeSaved() {
        val model = fresh(complete)

        assertTrue(model.missingRows().isEmpty())
        assertTrue(model.canSave)
    }

    @Test
    fun aLineNamesWhatItLacks() {
        val input = templateInput(
            customerId = 1,
            lines = listOf(
                line(code = "", description = "x"),
                line(code = "x", description = " "),
                line(price = null),
                line(iva = null),
                line(iva = "8"),
                line(iva = "99"),
                line(),
            ),
        )
        val model = fresh(input)

        assertEquals(listOf(LineGap.CODE), model.lineGaps(0))
        assertEquals(listOf(LineGap.DESCRIPTION), model.lineGaps(1))
        assertEquals(listOf(LineGap.PRICE), model.lineGaps(2))
        assertEquals("no IVA chosen", listOf(LineGap.IVA), model.lineGaps(3))
        assertEquals("code 8 is not offered", listOf(LineGap.IVA), model.lineGaps(4))
        assertEquals("an unknown code is not offered", listOf(LineGap.IVA), model.lineGaps(5))
        assertTrue(model.lineGaps(6).isEmpty())
        assertFalse(model.rowReady(OverviewRow.LINES))
    }

    @Test
    fun aLumpSumLineNeedsNoPriceButExactlyOneLineIsReady() {
        val one = templateInput(customerId = 1, strategy = TemplateStrategy.LUMP_SUM, lines = listOf(line(price = null)))
        val two = one.copy(lines = listOf(line(price = null), line(price = null)))
        val none = one.copy(lines = emptyList())

        assertTrue(fresh(one).rowReady(OverviewRow.LINES))
        assertFalse(fresh(two).rowReady(OverviewRow.LINES))
        assertFalse(fresh(none).rowReady(OverviewRow.LINES))
    }

    @Test
    fun anItemisedTemplateWithNoLineIsNotReady() {
        assertFalse(fresh(complete.copy(lines = emptyList())).rowReady(OverviewRow.LINES))
    }

    // --- Dirty and duplicate -------------------------------------------------------------------------------------

    @Test
    fun aNewTemplateAndAnUntouchedCopyAreNotDirty() {
        assertFalse(fresh().dirty)
        assertFalse(fresh(complete).dirty)
        assertFalse("never saved, so there is nothing to duplicate", fresh(complete).canDuplicate)
    }

    @Test
    fun aSavedTemplateIsDirtyExactlyWhenTheAppliedOneDiffers() {
        val clean = saved()
        assertFalse(clean.dirty)
        assertTrue(clean.canDuplicate)

        val edited = clean.openStep(EditorStep.NAME_TYPE).editInput { it.copy(name = "Otro nombre") }
        assertFalse("an unapplied step edit is not part of the template yet", edited.dirty)

        val applied = edited.applyStep()
        assertTrue(applied.dirty)
        assertFalse("unsaved changes block duplicating", applied.canDuplicate)

        val reverted = applied.openStep(EditorStep.NAME_TYPE).editInput { it.copy(name = complete.name) }.applyStep()
        assertFalse(reverted.dirty)
        assertTrue(reverted.canDuplicate)
    }

    @Test
    fun aPriceThatDiffersOnlyInScaleIsNotAChange() {
        val clean = saved()

        val retyped = clean.openStep(EditorStep.LINE_PRICE, 0)
            .editLine(0) { it.copy(unitPrice = BigDecimal("40")) }
            .applyStep()

        assertFalse(retyped.dirty)
    }

    // --- Steps ---------------------------------------------------------------------------------------------------

    @Test
    fun applyingTheNameStepCopiesTheEditIntoTheTemplateAndReturnsToTheOverview() {
        val model = fresh().openStep(EditorStep.NAME_TYPE)
            .editInput { it.copy(name = "Servicios profesionales mensuales") }
            .withStrategy(TemplateStrategy.ITEMISED)

        assertEquals("", model.applied.name)
        val applied = model.applyStep()

        assertEquals("Servicios profesionales mensuales", applied.applied.name)
        assertEquals(TemplateStrategy.ITEMISED, applied.applied.strategy)
        assertEquals(EditorStep.OVERVIEW, applied.step)
        assertTrue(applied.rowReady(OverviewRow.NAME_TYPE))
    }

    @Test
    fun discardingAStepLeavesTheTemplateUnchangedAndReturnsToTheOverview() {
        val model = fresh(complete).openStep(EditorStep.NAME_TYPE).editInput { it.copy(name = "Dropped") }

        val discarded = model.discardStep()

        assertEquals(complete, discarded.applied)
        assertEquals(complete, discarded.stepEdit)
        assertEquals(EditorStep.OVERVIEW, discarded.step)
    }

    @Test
    fun openingAStepStartsFromTheAppliedTemplateAndDropsTheEditOfAnEarlierStep() {
        val model = fresh(complete).openStep(EditorStep.NAME_TYPE).editInput { it.copy(name = "Dropped") }

        val reopened = model.openStep(EditorStep.PAYMENT)

        assertEquals(complete, reopened.stepEdit)
    }

    @Test
    fun anEditOnTheOverviewChangesNothing() {
        val model = fresh(complete)

        assertEquals(model, model.editInput { it.copy(name = "Ignored") })
        assertEquals(model, model.withStrategy(TemplateStrategy.LUMP_SUM))
    }

    @Test
    fun aLineChainsItsTextStepItsPriceStepAndTheList() {
        val model = fresh(complete.copy(lines = emptyList())).openStep(EditorStep.LINES).addLine()
        assertEquals(EditorStep.LINE_TEXT, model.step)
        assertEquals(0, model.stepIndex)

        val priced = model.editLine(0) { it.copy(codePattern = "{YY}{MM}", descriptionPattern = "Servicio") }.applyStep()
        assertEquals(EditorStep.LINE_PRICE, priced.step)
        assertEquals(0, priced.stepIndex)

        val listed = priced.editLine(0) { it.copy(unitPrice = BigDecimal("40.00"), ivaCode = "0") }.applyStep()
        assertEquals(EditorStep.LINES, listed.step)
        assertTrue(listed.rowReady(OverviewRow.LINES))
        assertEquals(EditorStep.OVERVIEW, listed.applyStep().step)
    }

    @Test
    fun backFromANewLinesTextStepDropsTheLine() {
        val model = fresh(complete.copy(lines = emptyList())).openStep(EditorStep.LINES).addLine()

        val discarded = model.discardStep()

        assertTrue(discarded.applied.lines.isEmpty())
        assertEquals(EditorStep.OVERVIEW, discarded.step)
    }

    @Test
    fun aLineStepNeedsARealLine() {
        val model = fresh(complete)

        assertEquals(model, model.openStep(EditorStep.LINE_TEXT, 3))
        assertEquals(model, model.openStep(EditorStep.LINE_PRICE, null))
        assertEquals(1, model.openStep(EditorStep.LINE_TEXT, 1).stepIndex)
    }

    @Test
    fun aLumpSumTemplateGoesStraightToItsOneLineAndEndsAtTheOverview() {
        val input = templateInput(customerId = 1, strategy = TemplateStrategy.LUMP_SUM, lines = emptyList())

        val text = fresh(input).openStep(EditorStep.LINES)
        assertEquals(EditorStep.LINE_TEXT, text.step)
        assertEquals(0, text.stepIndex)
        assertEquals(1, text.stepEdit.lines.size)

        val price = text.editLine(0) { it.copy(codePattern = "x", descriptionPattern = "y") }.applyStep()
        assertEquals(EditorStep.LINE_PRICE, price.step)
        val done = price.editLine(0) { it.copy(ivaCode = "0") }.applyStep()
        assertEquals(EditorStep.OVERVIEW, done.step)
        assertTrue(done.rowReady(OverviewRow.LINES))
        assertEquals(done, done.openStep(EditorStep.LINES).discardStep())
        assertEquals("a second line is not offered", done.openStep(EditorStep.LINES), done.openStep(EditorStep.LINES).addLine())
    }

    // --- Locks ---------------------------------------------------------------------------------------------------

    @Test
    fun theStrategyOfASavedItemisedTemplateIsIgnoredWhenChanged() {
        val model = saved().openStep(EditorStep.NAME_TYPE)

        val changed = model.withStrategy(TemplateStrategy.LUMP_SUM)

        assertEquals(TemplateStrategy.ITEMISED, changed.stepEdit.strategy)
        assertEquals(model, changed)
    }

    @Test
    fun theCustomerIsIgnoredWhenLocked() {
        val locked = saved().copy(customerLocked = true).openStep(EditorStep.CUSTOMER)
        val open = saved().openStep(EditorStep.CUSTOMER)

        assertEquals(1L, locked.withCustomer(2).stepEdit.customerId)
        assertEquals(2L, open.withCustomer(2).stepEdit.customerId)
    }

    @Test
    fun choosingLumpSumKeepsOnlyTheFirstLineWithoutAPrice() {
        val model = fresh(complete).openStep(EditorStep.NAME_TYPE)

        val lump = model.withStrategy(TemplateStrategy.LUMP_SUM).stepEdit

        assertEquals(TemplateStrategy.LUMP_SUM, lump.strategy)
        assertEquals(listOf(10L), lump.lines.map { it.id })
        assertEquals(null, lump.lines.single().unitPrice)
    }

    // --- Budget and fields ---------------------------------------------------------------------------------------

    @Test
    fun theBudgetIsElevenMinusTheFieldsForACustomerWithAddressAndPhone() {
        val fields = List(3) { ExtraField("Dato $it", "valor") }
        val model = fresh(complete.copy(extraFields = fields)).withCustomerFacts(hasAddress = true, hasPhone = true)

        assertEquals(8, model.remainingSlots())
        assertEquals("no address and no phone adds two slots", 10, model.withCustomerFacts(false, false).remainingSlots())
    }

    @Test
    fun aFieldCannotBeAddedAtZeroSlots() {
        val fields = List(11) { ExtraField("Dato $it", "valor") }
        val model = fresh(complete.copy(extraFields = fields))
            .withCustomerFacts(hasAddress = true, hasPhone = true)
            .openStep(EditorStep.EXTRA_FIELDS)

        assertEquals(0, model.remainingSlots())
        assertEquals(model, model.addField())
        assertEquals(12, model.withCustomerFacts(false, true).addField().stepEdit.extraFields.size)
    }

    @Test
    fun aFieldIsAddedAndRemovedOnlyInTheExtraFieldsStep() {
        val model = fresh(complete)

        assertEquals(model, model.addField())
        val open = model.openStep(EditorStep.EXTRA_FIELDS)
        val added = open.addField().addField()
        assertEquals(2, added.stepEdit.extraFields.size)
        val named = added.editField(0) { it.copy(name = "A") }.editField(1) { it.copy(name = "B") }
        assertEquals(listOf("B"), named.removeField(0).stepEdit.extraFields.map { it.name })
        assertEquals(named, named.removeField(5))
        assertEquals("nothing is applied until the step's primary action", 0, named.applied.extraFields.size)
    }

    // --- Lines ---------------------------------------------------------------------------------------------------

    @Test
    fun removingTheMiddleLineKeepsTheOthersInOrderWithTheirIds() {
        val model = fresh(complete.copy(id = 7)).openStep(EditorStep.LINES)

        val removed = model.removeLine(1)

        assertEquals(listOf(10L, 12L), removed.applied.lines.map { it.id })
        assertEquals(listOf("{YY}{MM}", "C"), removed.applied.lines.map { it.codePattern })
        assertEquals(removed.applied, removed.stepEdit)
        assertEquals(EditorStep.LINES, removed.step)
    }

    @Test
    fun theOneLineOfALumpSumTemplateCannotBeRemoved() {
        val input = templateInput(customerId = 1, strategy = TemplateStrategy.LUMP_SUM, lines = listOf(line(price = null, id = 3)))
        val model = fresh(input).openStep(EditorStep.LINE_TEXT, 0)

        assertEquals(model, model.removeLine(0))
    }

    @Test
    fun anEditOfALineThatDoesNotExistChangesNothing() {
        val model = fresh(complete).openStep(EditorStep.LINES)

        assertEquals(model, model.editLine(9) { it.copy(codePattern = "x") })
        assertEquals(model, model.removeLine(9))
    }

    @Test
    fun theModelNeverPrintsThePatternsItHolds() {
        assertFalse(fresh(complete).toString().contains("Servicios"))
    }
}
