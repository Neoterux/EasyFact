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

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.feature.templates.domain.EditorModel
import com.neoterux.easyfact.feature.templates.domain.EditorStep
import com.neoterux.easyfact.feature.templates.domain.LineDefinition
import com.neoterux.easyfact.feature.templates.domain.PaymentChoices
import com.neoterux.easyfact.feature.templates.domain.TemplateInput
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.feature.templates.ui.TemplateEditorActions
import com.neoterux.easyfact.feature.templates.ui.TemplateEditorScreen
import com.neoterux.easyfact.feature.templates.ui.TemplateEditorUiState
import java.math.BigDecimal
import java.time.YearMonth
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test

/**
 * G2: when the template editor moves to another step, focus lands on that step's heading, which names the step,
 * and on return to the overview it lands on the row of the step just left. `requestFocus()` moves input focus and
 * TalkBack follows that event to accessibility focus, so a focused node is the contract asserted here; that
 * TalkBack then reads it is checked on a device. The heading is a focus stop with no visible indicator for
 * keyboard or D-pad users, which is accepted.
 */
class TemplateEditorStepFocusTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val template = TemplateInput(
        id = null,
        customerId = 7,
        name = "Test template",
        strategy = TemplateStrategy.ITEMISED,
        lines = listOf(
            LineDefinition(id = 1, codePattern = "TT-{YY}{MM}", descriptionPattern = "Test {MONTH_NAME}", unitPrice = BigDecimal("1.00"), ivaCode = "0"),
        ),
        paymentMethod = PaymentChoices.SUGGESTED,
        creditTerm = null,
        extraFields = emptyList(),
    )

    private fun stateOn(
        step: EditorStep,
        index: Int? = null,
        input: TemplateInput = template,
    ) = TemplateEditorUiState(
        previewMonth = YearMonth.of(2026, 10),
        loading = false,
        model = EditorModel(saved = null, applied = input, step = step, stepIndex = index),
        customerName = "Test Customer S.A.",
    )

    private fun string(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    private fun heading(text: String) =
        composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and hasText(text))

    @Test
    fun openingAStepFromTheOverviewFocusesTheStepHeading() {
        var state by mutableStateOf(stateOn(EditorStep.OVERVIEW))
        composeRule.setContent {
            EasyFactTheme {
                TemplateEditorScreen(
                    state = state,
                    actions = TemplateEditorActions(onOpenStep = { state = stateOn(it) }),
                )
            }
        }

        composeRule.onNodeWithText(string(R.string.templates_row_name_type)).performClick()
        composeRule.waitForIdle()

        heading(string(R.string.templates_row_name_type)).assertIsFocused()
    }

    @Test
    fun eachStepGetsAFreshHeadingNodeSoTheFocusEventFires() {
        var state by mutableStateOf(stateOn(EditorStep.OVERVIEW))
        composeRule.setContent {
            EasyFactTheme {
                TemplateEditorScreen(
                    state = state,
                    actions = TemplateEditorActions(onOpenStep = { state = stateOn(it) }),
                )
            }
        }
        overviewRow(string(R.string.templates_row_name_type)).performClick()
        composeRule.waitForIdle()
        heading(string(R.string.templates_row_name_type)).assertIsFocused()
        val before = heading(string(R.string.templates_row_name_type)).fetchSemanticsNode().id

        state = stateOn(EditorStep.PAYMENT)
        composeRule.waitForIdle()

        // A reused node that already holds focus gets no focus event, and TalkBack would stay where it was.
        heading(string(R.string.templates_row_payment)).assertIsFocused()
        val after = heading(string(R.string.templates_row_payment)).fetchSemanticsNode().id
        assertNotEquals("the heading node must be recreated per step", before, after)
    }

    @Test
    fun aDisabledOverviewRowIsNotFocusable() {
        val lockedCustomer = stateOn(EditorStep.OVERVIEW, input = template.copy(strategy = null))
        composeRule.setContent {
            EasyFactTheme { TemplateEditorScreen(state = lockedCustomer, actions = TemplateEditorActions()) }
        }

        // With no strategy chosen the lines row is disabled; it must not be a keyboard or focus stop.
        composeRule.onNode(hasText(string(R.string.templates_row_lines)) and hasClickAction())
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Focused))
    }

    @Test
    fun movingFromOneStepToAnotherMovesFocusToTheNewHeading() {
        var state by mutableStateOf(stateOn(EditorStep.NAME_TYPE))
        composeRule.setContent {
            EasyFactTheme { TemplateEditorScreen(state = state, actions = TemplateEditorActions()) }
        }

        state = stateOn(EditorStep.PAYMENT)
        composeRule.waitForIdle()

        heading(string(R.string.templates_row_payment)).assertIsFocused()
    }

    private fun overviewRow(text: String) = composeRule.onNode(hasText(text) and hasClickAction())

    @Test
    fun returningToTheOverviewFocusesTheRowOfTheStepJustLeft() {
        var state by mutableStateOf(stateOn(EditorStep.NAME_TYPE))
        composeRule.setContent {
            EasyFactTheme { TemplateEditorScreen(state = state, actions = TemplateEditorActions()) }
        }

        state = stateOn(EditorStep.OVERVIEW)
        composeRule.waitForIdle()

        overviewRow(string(R.string.templates_row_name_type)).assertIsFocused()
    }

    @Test
    fun theFirstCompositionOnTheOverviewDoesNotStealFocus() {
        composeRule.setContent {
            EasyFactTheme { TemplateEditorScreen(state = stateOn(EditorStep.OVERVIEW), actions = TemplateEditorActions()) }
        }
        composeRule.waitForIdle()

        overviewRow(string(R.string.templates_row_name_type)).assertIsNotFocused()
    }

    @Test
    fun movingBetweenLineStepsOfTheSameLineMovesFocusToTheNewHeading() {
        var state by mutableStateOf(stateOn(EditorStep.LINE_TEXT, index = 0))
        composeRule.setContent {
            EasyFactTheme { TemplateEditorScreen(state = state, actions = TemplateEditorActions()) }
        }
        heading(string(R.string.templates_step_line_text).format(1)).assertIsNotFocused()

        state = stateOn(EditorStep.LINE_PRICE, index = 0)
        composeRule.waitForIdle()

        heading(string(R.string.templates_step_line_price).format(1)).assertIsFocused()
    }

    @Test
    fun aLumpSumTemplateNamesItsTwoLineStepsDifferently() {
        val lumpSum = template.copy(strategy = TemplateStrategy.LUMP_SUM)
        var state by mutableStateOf(stateOn(EditorStep.LINE_TEXT, index = 0, input = lumpSum))
        composeRule.setContent {
            EasyFactTheme { TemplateEditorScreen(state = state, actions = TemplateEditorActions()) }
        }
        heading(string(R.string.templates_step_lump_text)).assertExists()

        state = stateOn(EditorStep.LINE_PRICE, index = 0, input = lumpSum)
        composeRule.waitForIdle()

        heading(string(R.string.templates_step_lump_price)).assertIsFocused()
    }

    @Test
    fun theFirstCompositionDoesNotStealFocus() {
        composeRule.setContent {
            EasyFactTheme { TemplateEditorScreen(state = stateOn(EditorStep.NAME_TYPE), actions = TemplateEditorActions()) }
        }
        composeRule.waitForIdle()

        heading(string(R.string.templates_row_name_type)).assertIsNotFocused()
    }
}
