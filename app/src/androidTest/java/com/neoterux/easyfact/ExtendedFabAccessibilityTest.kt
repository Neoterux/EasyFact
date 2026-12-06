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

package com.neoterux.easyfact

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.feature.customers.ui.CustomersActions
import com.neoterux.easyfact.feature.customers.ui.CustomersScreen
import com.neoterux.easyfact.feature.customers.ui.CustomersUiState
import com.neoterux.easyfact.feature.templates.ui.TemplatesActions
import com.neoterux.easyfact.feature.templates.ui.TemplatesScreen
import com.neoterux.easyfact.feature.templates.ui.TemplatesUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * The floating action of the Plantillas and Clientes tabs, as an accessibility service sees it. Material 3 1.4.0
 * wraps the text slot of an `ExtendedFloatingActionButton` in `clearAndSetSemantics {}`, so the visible label never
 * reaches the semantics tree; a screen reader, Switch Access or Voice Access would meet a clickable node with no
 * name. The contract pinned here: exactly one clickable node carries the label, as its text or its description,
 * and clicking it runs the action. It is also read once, as a button: the node is a Button whose only name is
 * the description. If a later Material 3 stops clearing the text slot, the text assertion fails, and the icon
 * description in `LabelledFab` should then be removed.
 */
class ExtendedFabAccessibilityTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun string(id: Int): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    private fun clickableNamed(label: String): SemanticsMatcher =
        hasClickAction() and (hasText(label) or hasContentDescription(label))

    private fun namedOnceAsButton(label: String): SemanticsMatcher =
        SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button) and
            SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(label)) and
            SemanticsMatcher.keyNotDefined(SemanticsProperties.Text)

    @Test
    fun templatesFabExposesItsLabelAsOneClickableNode() {
        var created = 0
        composeRule.setContent {
            EasyFactTheme {
                TemplatesScreen(
                    state = TemplatesUiState(loading = false),
                    actions = TemplatesActions(onCreateTemplate = { created++ }),
                )
            }
        }
        val label = string(R.string.templates_create_action)

        composeRule.onAllNodes(clickableNamed(label)).assertCountEquals(1)
        composeRule.onAllNodes(clickableNamed(label))[0].assert(namedOnceAsButton(label)).performClick()
        assertEquals(1, created)
    }

    @Test
    fun customersFabExposesItsLabelAsOneClickableNode() {
        var added = 0
        composeRule.setContent {
            EasyFactTheme {
                CustomersScreen(
                    state = CustomersUiState(loading = false),
                    actions = CustomersActions.None.copy(onAddCustomer = { added++ }),
                )
            }
        }
        val label = string(R.string.customers_add_action)

        composeRule.onAllNodes(clickableNamed(label)).assertCountEquals(1)
        composeRule.onAllNodes(clickableNamed(label))[0].assert(namedOnceAsButton(label)).performClick()
        assertEquals(1, added)
    }
}
