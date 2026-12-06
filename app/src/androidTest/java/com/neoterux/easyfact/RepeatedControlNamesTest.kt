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

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.feature.customers.domain.CustomerField
import com.neoterux.easyfact.feature.customers.domain.CustomerFieldError
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.ui.CustomerFormActions
import com.neoterux.easyfact.feature.customers.ui.CustomerFormScreen
import com.neoterux.easyfact.feature.customers.ui.CustomerFormTags
import com.neoterux.easyfact.feature.customers.ui.CustomerFormUiState
import com.neoterux.easyfact.feature.invoicing.domain.ReviewLine
import com.neoterux.easyfact.feature.invoicing.domain.ReviewModel
import com.neoterux.easyfact.feature.invoicing.ui.ReviewActions
import com.neoterux.easyfact.feature.invoicing.ui.ReviewScreen
import com.neoterux.easyfact.feature.invoicing.ui.ReviewUiState
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.feature.templates.ui.ExtraFieldUi
import com.neoterux.easyfact.feature.templates.ui.ExtraFieldsStep
import com.neoterux.easyfact.invoicing.identification.EmailVerdict
import com.neoterux.easyfact.invoicing.mapping.PaymentMethod
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * G4: controls that repeat once per row must not share one accessible name, and a visible label must not be read
 * next to the row's own name.
 *
 * What is tested is the platform's own node tree: the [AccessibilityNodeInfo] hierarchy an accessibility service
 * receives, fetched through UiAutomation with not-important views included (the same tree a uiautomator dump
 * shows). Compose hands a merging node's content description to a separate child view, so the compose semantics
 * tree would say nothing about it. Each control's utterances are its description-or-text and those of everything
 * below it, which is what a service has to choose its spoken name from. This is not TalkBack itself: how TalkBack
 * orders and joins them is checked by hand on a device.
 */
class RepeatedControlNamesTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val uiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation.also {
        it.serviceInfo = it.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS }
    }

    /**
     * A clickable node that merges its children reaches the platform as a plain view: Compose puts the Button role on
     * a fake child instead. Only the text fields get a widget class of their own. If a Compose upgrade changes this,
     * the tests find no buttons and fail loudly rather than pass.
     */
    private val BUTTON = "android.view.View"
    private val EDIT_TEXT = "android.widget.EditText"

    private fun AccessibilityNodeInfo.utterances(): List<String> = buildList {
        val own = contentDescription?.toString()?.takeIf { it.isNotEmpty() } ?: text?.toString()?.takeIf { it.isNotEmpty() }
        own?.let(::add)
        for (i in 0 until childCount) getChild(i)?.let { addAll(it.utterances()) }
    }

    private fun AccessibilityNodeInfo.descendants(): List<AccessibilityNodeInfo> = buildList {
        add(this@descendants)
        for (i in 0 until childCount) getChild(i)?.let { addAll(it.descendants()) }
    }

    private fun platformRoot(): AccessibilityNodeInfo {
        composeRule.waitForIdle()
        repeat(50) {
            uiAutomation.rootInActiveWindow?.let { return it }
            Thread.sleep(100)
        }
        error("no active window")
    }

    /** The controls of [className] with an utterance that starts with [prefix], each with its utterances. */
    private fun controls(className: String, prefix: String): List<Pair<AccessibilityNodeInfo, List<String>>> =
        platformRoot().descendants()
            .filter { it.className == className && (className != BUTTON || it.isClickable) }
            .map { it to it.utterances() }
            .filter { (_, said) -> said.any { it.startsWith(prefix) } }

    /**
     * Every control named by [prefix] says exactly its own [expected] name among the utterances that start with
     * [prefix]: the visible label is replaced, not repeated beside it.
     */
    private fun assertNamed(className: String, prefix: String, expected: List<String>) {
        val found = controls(className, prefix)
        assertEquals("one $className per row for \"$prefix\": $found", expected.size, found.size)
        found.forEachIndexed { i, (_, said) ->
            assertEquals("$className ${i + 1}: $said", listOf(expected[i]), said.filter { it.startsWith(prefix) })
        }
    }

    private fun line(id: Long, code: String, description: String) = ReviewLine(
        lineId = id, code = code, description = description, unknownTokens = emptyList(),
        unitPrice = BigDecimal("10.00"), ivaCode = "0", input = null, carried = false, subtotal = null,
    )

    @Test
    fun reviewQuantityFieldsAreNamedByTheirLineNumber() {
        val model = ReviewModel(
            buyerName = "Test Customer S.A.", buyerType = CustomerIdType.RUC, templateName = "Test template",
            month = YearMonth.of(2026, 10), strategy = TemplateStrategy.ITEMISED,
            payment = PaymentMethod.OTHER_WITH_FINANCIAL_SYSTEM, creditTerm = null,
            lines = listOf(line(1, "AAA-1", "Alpha service"), line(2, "BBB-2", "Beta service")),
            totals = null, missingInputs = 2, notices = emptyList(),
        )
        composeRule.setContent {
            EasyFactTheme {
                ReviewScreen(
                    state = ReviewUiState(issueDate = LocalDate.of(2026, 10, 31), loading = false, model = model),
                    actions = ReviewActions.None,
                )
            }
        }
        assertNamed(EDIT_TEXT, "Cantidad", listOf("Cantidad de la línea 1", "Cantidad de la línea 2"))
    }

    private val faulted = CustomerFormUiState(
        extraEmails = listOf("first@example.com", "second@example.com"),
        extraEmailErrors = mapOf(1 to CustomerFieldError.Email(CustomerField.EXTRA_EMAIL, 1, EmailVerdict.Malformed)),
    )

    private fun showCustomerForm() {
        composeRule.setContent { EasyFactTheme { CustomerFormScreen(state = faulted, actions = CustomerFormActions.None) } }
        composeRule.onNodeWithTag(CustomerFormTags.extraRemove(1)).performScrollTo()
    }

    @Test
    fun customerExtraEmailFieldsAndRemoveButtonsAreNamedByTheirRowNumber() {
        showCustomerForm()
        assertNamed(EDIT_TEXT, "Otro correo", listOf("Otro correo 1", "Otro correo 2"))
        assertNamed(BUTTON, "Quitar correo", listOf("Quitar correo 1", "Quitar correo 2"))
    }

    @Test
    fun customerExtraEmailFieldsKeepTheirValueAndTheirFault() {
        showCustomerForm()
        val values = controls(EDIT_TEXT, "Otro correo").map { (node, _) -> node.text?.toString() }
        assertEquals(listOf("first@example.com", "second@example.com"), values)
        val first = composeRule.onNodeWithTag(CustomerFormTags.extra(0)).fetchSemanticsNode().config
        val second = composeRule.onNodeWithTag(CustomerFormTags.extra(1)).fetchSemanticsNode().config
        assertEquals("first@example.com", first.getOrNull(SemanticsProperties.EditableText)?.text)
        assertEquals("second@example.com", second.getOrNull(SemanticsProperties.EditableText)?.text)
        // Material alone sets a generic "invalid input"; the row's own message is what G3 put there.
        val error = second.getOrNull(SemanticsProperties.Error).orEmpty()
        assertTrue("the faulted row keeps its own message: $error", error.startsWith("Escriba un correo"))
        assertEquals("the other row has none", null, first.getOrNull(SemanticsProperties.Error))
    }

    @Test
    fun templateExtraFieldsAreNamedByTheirRowNumber() {
        composeRule.setContent {
            EasyFactTheme {
                ExtraFieldsStep(
                    fields = listOf(ExtraFieldUi("Reference", "A"), ExtraFieldUi("", "B")),
                    remaining = 9, previews = emptyList(), lengthWarnings = emptyList(), errors = emptyList(),
                    exampleMonth = YearMonth.of(2026, 10), onAdd = {}, onNameChange = { _, _ -> },
                    onValueChange = { _, _ -> }, onRemove = {}, onApply = {},
                )
            }
        }
        assertNamed(EDIT_TEXT, "Nombre del dato", listOf("Nombre del dato 1", "Nombre del dato 2"))
        assertNamed(EDIT_TEXT, "Valor", listOf("Valor del dato 1", "Valor del dato 2"))
        assertNamed(BUTTON, "Quitar dato", listOf("Quitar dato 1", "Quitar dato 2"))
        assertNotNull(controls(EDIT_TEXT, "Nombre del dato").first().first.text)
    }
}
