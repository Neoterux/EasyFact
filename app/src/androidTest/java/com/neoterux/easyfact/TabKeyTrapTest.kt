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

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.test.platform.app.InstrumentationRegistry
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.feature.customers.ui.CustomerFormActions
import com.neoterux.easyfact.feature.customers.ui.CustomerFormScreen
import com.neoterux.easyfact.feature.customers.ui.CustomerFormTags
import com.neoterux.easyfact.feature.customers.ui.CustomerFormUiState
import com.neoterux.easyfact.feature.templates.ui.ExtraFieldUi
import com.neoterux.easyfact.feature.templates.ui.ExtraFieldsStep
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
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * G23: TAB in a multi-line text field inserted a tab character and kept focus (a keyboard trap, WCAG 2.1.2).
 * TAB must move focus to the next control and SHIFT+TAB to the previous one, and no tab may reach the text.
 */
class TabKeyTrapTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** Pinned to touch mode like the other focus tests, so a click focuses the field and key events then move focus. */
    @Before
    fun touchMode() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
    }

    private fun string(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    private fun SemanticsNodeInteraction.pressTab() = performKeyInput { pressKey(Key.Tab) }

    private fun SemanticsNodeInteraction.pressShiftTab() = performKeyInput {
        keyDown(Key.ShiftLeft)
        pressKey(Key.Tab)
        keyUp(Key.ShiftLeft)
    }

    private fun SemanticsNodeInteraction.typedText(): String =
        fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()

    private fun field(label: String) = composeRule.onNode(hasSetTextAction() and hasText(label))

    private val template = TemplateInput(
        id = null,
        customerId = 7,
        name = "Test template",
        strategy = TemplateStrategy.ITEMISED,
        lines = listOf(
            LineDefinition(id = 1, codePattern = "TC01", descriptionPattern = "Test {MONTH_NAME}", unitPrice = BigDecimal("1.00"), ivaCode = "0"),
        ),
        paymentMethod = PaymentChoices.SUGGESTED,
        creditTerm = null,
        extraFields = emptyList(),
    )

    private fun showTextStep() {
        composeRule.setContent {
            EasyFactTheme {
                TemplateEditorScreen(
                    state = TemplateEditorUiState(
                        previewMonth = YearMonth.of(2026, 10),
                        loading = false,
                        model = EditorModel(saved = null, applied = template, step = EditorStep.LINE_TEXT, stepIndex = 0),
                        customerName = "Test Customer S.A.",
                    ),
                    actions = TemplateEditorActions(),
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun showCustomerForm() {
        composeRule.setContent {
            EasyFactTheme { CustomerFormScreen(state = CustomerFormUiState(), actions = CustomerFormActions.None) }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun tabInTheCustomerNotesFieldMovesFocusAndInsertsNoTab() {
        // A hardware keyboard takes the device out of touch mode, which is what makes the save button focusable; in
        // touch mode the button cannot take focus and TAB would wrap to the first field instead.
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        showCustomerForm()
        val notes = composeRule.onNodeWithTag(CustomerFormTags.NOTES)
        notes.requestFocus() // a click would put the device back in touch mode
        notes.assertIsFocused()

        notes.pressTab()
        composeRule.waitForIdle()

        notes.assertIsNotFocused()
        composeRule.onNodeWithTag(CustomerFormTags.SAVE).assertIsFocused()
        assertEquals("", notes.typedText())
    }

    @Test
    fun shiftTabInTheCustomerNotesFieldMovesFocusBackToThePhone() {
        showCustomerForm()
        val notes = composeRule.onNodeWithTag(CustomerFormTags.NOTES)
        notes.performClick()
        notes.assertIsFocused()

        notes.pressShiftTab()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(CustomerFormTags.PHONE).assertIsFocused()
        assertEquals("", notes.typedText())
    }

    @Test
    fun tabInTheTemplateCodeFieldMovesFocusToTheDescriptionAndInsertsNoTab() {
        showTextStep()
        val code = field(string(R.string.template_steps_field_code))
        code.performClick()
        code.assertIsFocused()

        code.pressTab()
        composeRule.waitForIdle()

        field(string(R.string.template_steps_field_description)).assertIsFocused()
        assertEquals("TC01", code.typedText())
    }

    @Test
    fun tabInTheTemplateDescriptionFieldLeavesItAndInsertsNoTab() {
        showTextStep()
        val description = field(string(R.string.template_steps_field_description))
        description.performClick()
        description.assertIsFocused()

        description.pressTab()
        composeRule.waitForIdle()

        description.assertIsNotFocused()
        assertEquals("Test {MONTH_NAME}", description.typedText())
    }

    @Test
    fun shiftTabInTheTemplateDescriptionFieldMovesFocusBackToTheCode() {
        showTextStep()
        val description = field(string(R.string.template_steps_field_description))
        description.performClick()
        description.assertIsFocused()

        description.pressShiftTab()
        composeRule.waitForIdle()

        field(string(R.string.template_steps_field_code)).assertIsFocused()
        assertEquals("Test {MONTH_NAME}", description.typedText())
    }

    @Test
    fun tabInTheExtraFieldValueLeavesItAndInsertsNoTab() {
        composeRule.setContent {
            EasyFactTheme {
                ExtraFieldsStep(
                    fields = listOf(ExtraFieldUi(name = "Test field", value = "Test value")),
                    remaining = 3,
                    previews = emptyList(),
                    lengthWarnings = emptyList(),
                    errors = emptyList(),
                    exampleMonth = YearMonth.of(2026, 10),
                    onAdd = {},
                    onNameChange = { _, _ -> },
                    onValueChange = { _, _ -> },
                    onRemove = {},
                    onApply = {},
                )
            }
        }
        composeRule.waitForIdle()
        val value = field(string(R.string.template_steps_field_value_label))
        value.performClick()
        value.assertIsFocused()

        value.pressTab()
        composeRule.waitForIdle()

        value.assertIsNotFocused()
        assertEquals("Test value", value.typedText())
    }

    @Test
    fun tabInTheCustomerIdTypePickerMovesFocusAndKeepsItsText() {
        showCustomerForm()
        val type = composeRule.onNodeWithTag(CustomerFormTags.TYPE)
        // Focus without a click: a click would open the dropdown menu.
        type.requestFocus()
        type.assertIsFocused()
        val before = type.typedText()

        type.pressTab()
        composeRule.waitForIdle()

        type.assertIsNotFocused()
        assertEquals(before, type.typedText())
    }
}
