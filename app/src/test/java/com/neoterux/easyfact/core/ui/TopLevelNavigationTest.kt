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

package com.neoterux.easyfact.core.ui

import androidx.navigation3.runtime.NavKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The back-stack rules of the three tabs (05-UI-SPEC Navigation), without a composition. */
class TopLevelNavigationTest {

    private fun stacks() = TopLevelBackStacks()

    @Test
    fun itStartsOnFacturasWithTheWorklistAlone() {
        val stacks = stacks()

        assertEquals(TopLevelTab.INVOICES, stacks.selected)
        assertEquals(listOf<NavKey>(WorklistKey), stacks.visible())
    }

    @Test
    fun aTabShowsFacturasRootBelowItsOwnStack() {
        val stacks = stacks()

        stacks.select(TopLevelTab.CUSTOMERS)

        assertEquals(listOf<NavKey>(WorklistKey, CustomersKey), stacks.visible())
    }

    @Test
    fun eachTabKeepsItsOwnStackWhenYouComeBack() {
        val stacks = stacks()
        stacks.select(TopLevelTab.CUSTOMERS)
        stacks.push(CustomerDetailKey(1))
        assertEquals(listOf<NavKey>(WorklistKey, CustomersKey, CustomerDetailKey(1)), stacks.visible())

        stacks.select(TopLevelTab.INVOICES)
        assertEquals(listOf<NavKey>(WorklistKey), stacks.visible())

        stacks.select(TopLevelTab.CUSTOMERS)
        assertEquals(CustomerDetailKey(1), stacks.visible().last())
    }

    @Test
    fun aPushOnFacturasStaysOnFacturas() {
        val stacks = stacks()
        stacks.push(ReviewKey(templateId = 3, yearMonth = "2026-10"))
        stacks.select(TopLevelTab.TEMPLATES)
        stacks.push(TemplateEditorKey(templateId = 5, customerId = null, copyOfTemplateId = null))
        stacks.select(TopLevelTab.INVOICES)

        assertEquals(listOf<NavKey>(WorklistKey, ReviewKey(3, "2026-10")), stacks.visible())
    }

    @Test
    fun backPopsThePushedScreenThenGoesToFacturasThenLeaves() {
        val stacks = stacks()
        stacks.select(TopLevelTab.CUSTOMERS)
        stacks.push(CustomerDetailKey(1))

        assertTrue(stacks.pop())
        assertEquals(listOf<NavKey>(WorklistKey, CustomersKey), stacks.visible())

        assertTrue(stacks.pop())
        assertEquals(TopLevelTab.INVOICES, stacks.selected)
        assertEquals(listOf<NavKey>(WorklistKey), stacks.visible())

        assertFalse("back from the Facturas root leaves the app", stacks.pop())
        assertEquals(listOf<NavKey>(WorklistKey), stacks.visible())
    }

    @Test
    fun backFromAPlantillasRootGoesToFacturas() {
        val stacks = stacks()
        stacks.select(TopLevelTab.TEMPLATES)

        assertTrue(stacks.pop())

        assertEquals(TopLevelTab.INVOICES, stacks.selected)
    }

    @Test
    fun replaceTopSwapsTheReviewForTheDocumentWithoutKeepingTheReview() {
        val stacks = stacks()
        stacks.push(ReviewKey(templateId = 3, yearMonth = "2026-10"))

        stacks.replaceTop(DocumentKey(9))

        assertEquals(listOf<NavKey>(WorklistKey, DocumentKey(9)), stacks.visible())
        assertTrue(stacks.pop())
        assertEquals(listOf<NavKey>(WorklistKey), stacks.visible())
    }

    @Test
    fun pushSingleTopIgnoresASecondIdenticalPushButNotADifferentOne() {
        val stacks = stacks()
        val review = ReviewKey(templateId = 3, yearMonth = "2026-10")

        stacks.pushSingleTop(review)
        stacks.pushSingleTop(review)
        assertEquals(listOf<NavKey>(WorklistKey, review), stacks.visible())

        stacks.pushSingleTop(ReviewKey(templateId = 4, yearMonth = "2026-10"))
        assertEquals(3, stacks.visible().size)
    }

    @Test
    fun theSettingsScreenOpenedFromATabReturnsToThatTab() {
        val stacks = stacks()
        stacks.select(TopLevelTab.TEMPLATES)
        stacks.push(SetupHubKey)
        stacks.push(BillingCutoffKey)

        assertTrue(stacks.pop())
        assertEquals(SetupHubKey, stacks.visible().last())
        assertTrue(stacks.pop())

        assertEquals(TopLevelTab.TEMPLATES, stacks.selected)
        assertEquals(listOf<NavKey>(WorklistKey, TemplatesKey), stacks.visible())
    }
}
