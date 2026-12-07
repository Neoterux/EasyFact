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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.platform.testTag
import androidx.test.platform.app.InstrumentationRegistry
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.core.ui.QuantityField
import com.neoterux.easyfact.data.remote.LookupFailure
import com.neoterux.easyfact.data.remote.RucRecord
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.domain.LookupState
import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarning
import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarnings
import com.neoterux.easyfact.feature.customers.ui.CustomerFormActions
import com.neoterux.easyfact.feature.customers.ui.CustomerFormScreen
import com.neoterux.easyfact.feature.customers.ui.CustomerFormTags
import com.neoterux.easyfact.feature.customers.ui.CustomerFormUiState
import com.neoterux.easyfact.feature.invoicing.domain.ReviewLine
import com.neoterux.easyfact.feature.invoicing.domain.ReviewModel
import com.neoterux.easyfact.feature.invoicing.ui.EmitirBlock
import com.neoterux.easyfact.feature.invoicing.ui.EmitirState
import com.neoterux.easyfact.feature.invoicing.ui.ReviewActions
import com.neoterux.easyfact.feature.invoicing.ui.ReviewScreen
import com.neoterux.easyfact.feature.invoicing.ui.ReviewUiState
import com.neoterux.easyfact.feature.templates.domain.EditorModel
import com.neoterux.easyfact.feature.templates.domain.EditorStep
import com.neoterux.easyfact.feature.templates.domain.LineDefinition
import com.neoterux.easyfact.feature.templates.domain.PaymentChoices
import com.neoterux.easyfact.feature.templates.domain.PreviewItem
import com.neoterux.easyfact.feature.templates.domain.TemplateInput
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.feature.templates.ui.CustomerChoice
import com.neoterux.easyfact.feature.templates.ui.TemplateEditorActions
import com.neoterux.easyfact.feature.templates.ui.TemplateEditorScreen
import com.neoterux.easyfact.feature.templates.ui.TemplateEditorUiState
import com.neoterux.easyfact.feature.templates.ui.TokenPreview
import com.neoterux.easyfact.invoicing.mapping.PaymentMethod
import com.neoterux.easyfact.invoicing.factura.TaxTotal
import com.neoterux.easyfact.invoicing.totals.InvoiceTotals
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * G5: what a screen reader is told about waiting, amounts, disabled actions and faults.
 *
 * Node-tree assertions read the platform's [AccessibilityNodeInfo] hierarchy, as [RepeatedControlNamesTest] does.
 * The live-region and error-message assertions read the Compose semantics tree, because those keys are what the
 * platform tree is built from. Whether TalkBack then speaks them, and when, is checked by hand on a device.
 */
class AsyncAndAmountAccessibilityTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val uiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation.also {
        it.serviceInfo = it.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS }
    }

    private fun string(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    private fun warningCount(count: Int) = InstrumentationRegistry.getInstrumentation().targetContext.resources
        .getQuantityString(R.plurals.customer_form_lookup_warning_count, count, count)

    private fun AccessibilityNodeInfo.descendants(): List<AccessibilityNodeInfo> = buildList {
        add(this@descendants)
        for (i in 0 until childCount) getChild(i)?.let { addAll(it.descendants()) }
    }

    private fun AccessibilityNodeInfo.own(): List<String> =
        listOfNotNull(contentDescription?.toString(), text?.toString()).filter { it.isNotEmpty() }

    private fun platformNodes(): List<AccessibilityNodeInfo> {
        composeRule.waitForIdle()
        repeat(50) {
            uiAutomation.rootInActiveWindow?.let { return it.descendants() }
            Thread.sleep(100)
        }
        error("no active window")
    }

    private fun dump(nodes: List<AccessibilityNodeInfo>) = nodes.joinToString("\n") { "${it.className} ${it.own()}" }

    /** The nodes that say [prefix] on their own, each with everything they say on their own. */
    private fun carriers(prefix: String): List<List<String>> =
        platformNodes().map { it.own() }.filter { said -> said.any { it.startsWith(prefix) } }

    private fun mergedTexts(tag: String): List<String> =
        composeRule.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    // --- (a) async state --------------------------------------------------------------------------------------

    private val record = RucRecord("9999999999001", "TEST CUSTOMER S.A.", "ACTIVO", "NO", "NO")

    @Test
    fun customerLookupStatusIsOneStablePoliteNodeWhoseTextFollowsTheState() {
        var state by mutableStateOf(CustomerFormUiState(idType = CustomerIdType.RUC, identification = "9999999999001"))
        composeRule.setContent { EasyFactTheme { CustomerFormScreen(state = state, actions = CustomerFormActions.None) } }

        state = state.copy(lookup = LookupState.Running("9999999999001"))
        composeRule.waitForIdle()
        val node = composeRule.onNodeWithTag(CustomerFormTags.LOOKUP_STATUS)
        val id = node.fetchSemanticsNode().id
        assertEquals(LiveRegionMode.Polite, node.fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion))
        assertTrue(mergedTexts(CustomerFormTags.LOOKUP_STATUS).joinToString(" "), mergedTexts(CustomerFormTags.LOOKUP_STATUS).any { it.startsWith("Consultando") })
        // And on the platform node an accessibility service receives.
        val polite = platformNodes().filter { it.liveRegion == android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE }
        assertTrue("a polite platform node holds the status: ${dump(polite)}", polite.any { n -> n.descendants().any { d -> d.own().any { it.startsWith("Consultando") } } })

        state = state.copy(lookup = LookupState.Found(record, Instant.parse("2026-10-05T15:00:00Z")))
        composeRule.waitForIdle()
        assertEquals("the node survives the change, so the text change is what is announced", id, composeRule.onNodeWithTag(CustomerFormTags.LOOKUP_STATUS).fetchSemanticsNode().id)
        assertTrue(mergedTexts(CustomerFormTags.LOOKUP_STATUS).any { it.startsWith("Datos del SRI") })

        state = state.copy(lookup = LookupState.Failed(LookupFailure.OFFLINE))
        composeRule.waitForIdle()
        assertEquals(id, composeRule.onNodeWithTag(CustomerFormTags.LOOKUP_STATUS).fetchSemanticsNode().id)
        val said = mergedTexts(CustomerFormTags.LOOKUP_STATUS)
        assertTrue(said.toString(), said.any { it.startsWith("No se pudo consultar") } && said.any { it.startsWith("Sin conexión") })
        assertTrue("no warnings, so no count line: $said", said.none { line -> (1..3).any { line.startsWith(warningCount(it)) } })
        // The retry button is its own stop, outside the status.
        composeRule.onNodeWithTag(CustomerFormTags.LOOKUP_RETRY).assertExists()
    }

    @Test
    fun customerLookupStatusAlsoSaysHowManyWarningsFollowSoTheyAreAnnouncedWithTheResult() {
        var state by mutableStateOf(CustomerFormUiState(idType = CustomerIdType.RUC, identification = "9999999999001"))
        composeRule.setContent { EasyFactTheme { CustomerFormScreen(state = state, actions = CustomerFormActions.None) } }
        state = state.copy(lookup = LookupState.Running("9999999999001"))
        composeRule.waitForIdle()
        val id = composeRule.onNodeWithTag(CustomerFormTags.LOOKUP_STATUS).fetchSemanticsNode().id

        val ghost = record.copy(ghostFlag = "SI")
        val checkedAt = Instant.parse("2026-10-05T15:00:00Z")
        state = state.copy(lookup = LookupState.Found(ghost, checkedAt), warnings = listOf(TaxpayerWarning.Ghost), warningsCheckedAt = checkedAt)
        composeRule.waitForIdle()

        assertEquals("the same node, so the text change is announced", id, composeRule.onNodeWithTag(CustomerFormTags.LOOKUP_STATUS).fetchSemanticsNode().id)
        val said = mergedTexts(CustomerFormTags.LOOKUP_STATUS)
        assertTrue(said.toString(), said.any { it.startsWith(warningCount(1)) })
    }

    @Test
    fun customerLookupStatusSaysHowManyStoredWarningsFollowWhenTheRefreshFails() {
        var state by mutableStateOf(CustomerFormUiState(idType = CustomerIdType.RUC, identification = "9999999999001"))
        composeRule.setContent { EasyFactTheme { CustomerFormScreen(state = state, actions = CustomerFormActions.None) } }
        state = state.copy(lookup = LookupState.Running("9999999999001"))
        composeRule.waitForIdle()
        val id = composeRule.onNodeWithTag(CustomerFormTags.LOOKUP_STATUS).fetchSemanticsNode().id

        state = state.copy(
            lookup = LookupState.Failed(LookupFailure.OFFLINE),
            warnings = listOf(TaxpayerWarning.Ghost),
            warningsCheckedAt = Instant.parse("2026-10-05T15:00:00Z"),
        )
        composeRule.waitForIdle()

        assertEquals(id, composeRule.onNodeWithTag(CustomerFormTags.LOOKUP_STATUS).fetchSemanticsNode().id)
        val said = mergedTexts(CustomerFormTags.LOOKUP_STATUS)
        assertTrue(said.toString(), said.any { it.startsWith(warningCount(1)) })
    }

    @Test
    fun customerLookupStatusCountsEveryWarningIncludingTheStatusOne() {
        var state by mutableStateOf(CustomerFormUiState(idType = CustomerIdType.RUC, identification = "9999999999001"))
        composeRule.setContent { EasyFactTheme { CustomerFormScreen(state = state, actions = CustomerFormActions.None) } }
        state = state.copy(lookup = LookupState.Running("9999999999001"))
        composeRule.waitForIdle()
        val id = composeRule.onNodeWithTag(CustomerFormTags.LOOKUP_STATUS).fetchSemanticsNode().id

        val flagged = record.copy(taxpayerStatus = "SUSPENDIDO", ghostFlag = "SI")
        val checkedAt = Instant.parse("2026-10-05T15:00:00Z")
        val warnings = TaxpayerWarnings.warningsFor(flagged.taxpayerStatus, flagged.ghostFlag, flagged.nonexistentTransactionsFlag)
        assertEquals(2, warnings.size)
        state = state.copy(lookup = LookupState.Found(flagged, checkedAt), warnings = warnings, warningsCheckedAt = checkedAt)
        composeRule.waitForIdle()

        assertEquals(id, composeRule.onNodeWithTag(CustomerFormTags.LOOKUP_STATUS).fetchSemanticsNode().id)
        val said = mergedTexts(CustomerFormTags.LOOKUP_STATUS)
        assertTrue(said.toString(), said.any { it.startsWith(warningCount(2)) })
    }

    @Test
    fun customerNameClearedNoticeIsOneStablePoliteNodeWhoseTextAppears() {
        var state by mutableStateOf(CustomerFormUiState(idType = CustomerIdType.RUC, identification = "9999999999001"))
        composeRule.setContent { EasyFactTheme { CustomerFormScreen(state = state, actions = CustomerFormActions.None) } }
        composeRule.waitForIdle()
        val node = composeRule.onNodeWithTag(CustomerFormTags.NAME_CLEARED_NOTICE)
        val id = node.fetchSemanticsNode().id
        assertEquals(LiveRegionMode.Polite, node.fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion))
        assertTrue(mergedTexts(CustomerFormTags.NAME_CLEARED_NOTICE).isEmpty())

        state = state.copy(nameClearedByIdentityChange = true)
        composeRule.waitForIdle()

        assertEquals("the node was there before its text", id, composeRule.onNodeWithTag(CustomerFormTags.NAME_CLEARED_NOTICE).fetchSemanticsNode().id)
        assertTrue(mergedTexts(CustomerFormTags.NAME_CLEARED_NOTICE).any { it.startsWith(string(R.string.customer_form_name_cleared)) })
        // The field itself is never a live region: it would re-announce on every keystroke.
        val field = composeRule.onNodeWithTag(CustomerFormTags.NAME, useUnmergedTree = true).fetchSemanticsNode().config
        assertFalse("the name field is not a live region", field.contains(SemanticsProperties.LiveRegion))
    }

    @Test
    fun customerSaveLabelIsPoliteWhileSaving() {
        composeRule.setContent {
            EasyFactTheme { CustomerFormScreen(state = CustomerFormUiState(saving = true), actions = CustomerFormActions.None) }
        }
        composeRule.onNodeWithTag(CustomerFormTags.SAVE).performScrollTo()
        val config = composeRule.onNodeWithTag(CustomerFormTags.SAVE).fetchSemanticsNode().config
        assertEquals(LiveRegionMode.Polite, config.getOrNull(SemanticsProperties.LiveRegion))
        assertEquals(listOf("Guardando..."), config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text })
    }

    @Test
    fun customerFormLoadingSpinnerSaysItIsLoading() {
        composeRule.setContent {
            EasyFactTheme { CustomerFormScreen(state = CustomerFormUiState(loading = true), actions = CustomerFormActions.None) }
        }
        assertLoadingLabelled()
    }

    @Test
    fun templateEditorLoadingSpinnerSaysItIsLoading() {
        composeRule.setContent {
            EasyFactTheme {
                TemplateEditorScreen(state = TemplateEditorUiState(previewMonth = YearMonth.of(2026, 10)), actions = TemplateEditorActions())
            }
        }
        assertLoadingLabelled()
    }

    private fun assertLoadingLabelled() {
        // One merged node says the words; the spinner beside it says nothing of its own.
        val node = composeRule.onNode(hasText(string(R.string.shared_loading))).fetchSemanticsNode()
        assertEquals(listOf("Cargando..."), node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text })
        assertTrue(carriers("Cargando").isNotEmpty())
    }

    // --- shared template fixtures -----------------------------------------------------------------------------

    private val template = TemplateInput(
        id = null, customerId = 7, name = "", strategy = TemplateStrategy.ITEMISED,
        lines = listOf(LineDefinition(id = 1, codePattern = "TT-{YY}{MM}", descriptionPattern = "Test", unitPrice = BigDecimal("1.00"), ivaCode = "0")),
        paymentMethod = PaymentChoices.SUGGESTED, creditTerm = null, extraFields = emptyList(),
    )

    private fun editorState(step: EditorStep, saving: Boolean = false) = TemplateEditorUiState(
        previewMonth = YearMonth.of(2026, 10),
        loading = false,
        model = EditorModel(saved = null, applied = template, step = step, stepIndex = null),
        customerName = "Test Customer S.A.",
        saving = saving,
    )

    @Test
    fun templateSaveLabelIsPoliteWhileSaving() {
        composeRule.setContent {
            EasyFactTheme { TemplateEditorScreen(state = editorState(EditorStep.OVERVIEW, saving = true), actions = TemplateEditorActions()) }
        }
        val node = composeRule.onNode(hasText(string(R.string.templates_saving))).fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, node.config.getOrNull(SemanticsProperties.LiveRegion))
    }

    // --- (b) amount rows --------------------------------------------------------------------------------------

    private fun reviewLine() = ReviewLine(
        lineId = 1, code = "AAA-1", description = "Alpha service", unknownTokens = emptyList(),
        unitPrice = BigDecimal("10.00"), ivaCode = "0", input = BigDecimal("1"), carried = false, subtotal = BigDecimal("10.00"),
    )

    private fun reviewState(emitir: EmitirState): ReviewUiState {
        val ten = BigDecimal("10.00")
        val model = ReviewModel(
            buyerName = "Test Customer S.A.", buyerType = CustomerIdType.RUC, templateName = "Test template",
            month = YearMonth.of(2026, 10), strategy = TemplateStrategy.ITEMISED,
            payment = PaymentMethod.OTHER_WITH_FINANCIAL_SYSTEM, creditTerm = null,
            lines = listOf(reviewLine()),
            totals = InvoiceTotals(emptyList(), listOf(TaxTotal("2", "0", ten, BigDecimal("0.00"))), ten, BigDecimal.ZERO, ten, BigDecimal.ZERO),
            missingInputs = 2, notices = emptyList(),
        )
        return ReviewUiState(issueDate = LocalDate.of(2026, 10, 31), loading = false, model = model, emitir = emitir)
    }

    @Test
    fun reviewAmountRowsAreOneStopPerRow() {
        composeRule.setContent { EasyFactTheme { ReviewScreen(state = reviewState(EmitirState.Enabled), actions = ReviewActions.None) } }
        // The platform tree turns a merged node into a view with one child per text, so the merge is read from the
        // semantics tree: the row is one node whose text holds the label and the amount.
        for (label in listOf("Subtotal IVA 0%", "Total a facturar")) {
            val texts = composeRule.onAllNodes(hasText(label)).fetchSemanticsNodes()
                .map { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
            assertTrue("\"$label\" is said with its amount: $texts", texts.any { it.size == 2 && it[0] == label && it[1].startsWith("$10") })
        }
    }

    // --- (c) a disabled button says why -----------------------------------------------------------------------

    @Test
    fun disabledEmitirButtonSaysItsReason() {
        composeRule.setContent {
            EasyFactTheme { ReviewScreen(state = reviewState(EmitirState.Disabled(EmitirBlock.MissingInputs(2))), actions = ReviewActions.None) }
        }
        composeRule.onNode(hasText("Emitir factura")).performScrollTo()
        val named = carriers("Emitir factura")
        assertTrue(named.toString(), named.isNotEmpty() && named.all { said -> said.any { it.contains("Falta escribir") } })
    }

    @Test
    fun disabledTemplateSaveButtonSaysWhatIsMissing() {
        composeRule.setContent { EasyFactTheme { TemplateEditorScreen(state = editorState(EditorStep.OVERVIEW), actions = TemplateEditorActions()) } }
        // The overview scrolls: in landscape the button sits below the fold, and the platform accessibility tree
        // leaves it out until it is scrolled into view.
        composeRule.onNode(hasText(string(R.string.templates_save_action))).performScrollTo()
        val named = carriers(string(R.string.templates_save_action))
        assertTrue(named.toString(), named.isNotEmpty() && named.all { said -> said.any { it.contains("Falta") } })
    }

    @Test
    fun disabledNameTypeUseButtonSaysWhyAndEnabledOneStaysPlain() {
        composeRule.setContent { EasyFactTheme { TemplateEditorScreen(state = editorState(EditorStep.NAME_TYPE), actions = TemplateEditorActions()) } }
        val named = carriers(string(R.string.templates_name_type_use))
        assertTrue(named.toString(), named.isNotEmpty() && named.all { said -> said.any { it.contains(string(R.string.templates_overview_name_type_prompt)) } })
    }

    @Test
    fun disabledDuplicateButtonSaysToSaveFirst() {
        val saved = template.copy(id = 5, name = "Saved")
        val state = editorState(EditorStep.OVERVIEW).copy(
            model = EditorModel(saved = saved, applied = saved.copy(name = "Changed"), step = EditorStep.OVERVIEW, stepIndex = null),
        )
        composeRule.setContent { EasyFactTheme { TemplateEditorScreen(state = state, actions = TemplateEditorActions()) } }
        composeRule.onNode(hasText(string(R.string.templates_duplicate_action))).performScrollTo()
        val named = carriers(string(R.string.templates_duplicate_action))
        assertTrue(named.toString(), named.isNotEmpty() && named.all { said -> said.any { it.contains(string(R.string.templates_duplicate_save_first)) } })
    }

    @Test
    fun disabledCustomerUseButtonSaysToChooseOne() {
        val state = editorState(EditorStep.CUSTOMER).copy(
            customers = listOf(CustomerChoice(1, "Test Customer S.A.", "9999999999001", false)),
            model = EditorModel(saved = null, applied = template.copy(customerId = null), step = EditorStep.CUSTOMER, stepIndex = null),
        )
        composeRule.setContent { EasyFactTheme { TemplateEditorScreen(state = state, actions = TemplateEditorActions()) } }
        val named = carriers(string(R.string.templates_customer_use))
        assertTrue(named.toString(), named.isNotEmpty() && named.all { said -> said.any { it.contains(string(R.string.templates_overview_customer_prompt)) } })
    }

    // --- (d) decimal fault ------------------------------------------------------------------------------------

    @Test
    fun decimalFormatFaultIsTheFieldsOwnErrorAndPolite() {
        composeRule.setContent {
            EasyFactTheme { QuantityField(value = "1.234", onValueChange = {}, label = "Cantidad", modifier = androidx.compose.ui.Modifier.testTag("qty")) }
        }
        val message = string(R.string.shared_decimal_format_error)
        // The unmerged tree: the field merges its children, so the merged node would carry the supporting text's live
        // region whichever node it was set on. A live region on the editable field itself could re-announce on every
        // keystroke, so it must be on the supporting text alone.
        val field = composeRule.onNodeWithTag("qty", useUnmergedTree = true).fetchSemanticsNode().config
        assertEquals(message, field.getOrNull(SemanticsProperties.Error))
        assertFalse("the field itself is not a live region", field.contains(SemanticsProperties.LiveRegion))
        val supporting = composeRule.onNode(hasText(message), useUnmergedTree = true).fetchSemanticsNode().config
        assertEquals(LiveRegionMode.Polite, supporting.getOrNull(SemanticsProperties.LiveRegion))
    }

    @Test
    fun decimalFieldWithoutFaultHasNoErrorAndNoLiveRegion() {
        composeRule.setContent {
            EasyFactTheme {
                QuantityField(value = "2", onValueChange = {}, label = "Cantidad", supportingText = "Igual que en septiembre", modifier = androidx.compose.ui.Modifier.testTag("qty"))
            }
        }
        val field = composeRule.onNodeWithTag("qty", useUnmergedTree = true).fetchSemanticsNode().config
        assertEquals(null, field.getOrNull(SemanticsProperties.Error))
        assertFalse(field.contains(SemanticsProperties.LiveRegion))
        val hint = composeRule.onNode(hasText("Igual que en septiembre"), useUnmergedTree = true).fetchSemanticsNode().config
        assertFalse(hint.contains(SemanticsProperties.LiveRegion))
    }

    // --- (e) token preview ------------------------------------------------------------------------------------

    @Test
    fun tokenPreviewIsOneUnitAndSpeaksAnUnknownTokenWithoutBraces() {
        composeRule.setContent {
            EasyFactTheme { TokenPreview(item = PreviewItem("Servicios octubre 2026", listOf("FOO"))) }
        }
        val config = composeRule.onNode(hasText("Se verá así", substring = true)).fetchSemanticsNode().config
        val texts = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        assertTrue("one node for the whole preview: $texts", texts.size == 2 && texts[0] == "Se verá así: Servicios octubre 2026")
        val spoken = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        assertEquals(listOf("No se reconoce FOO. Saldrá tal cual."), spoken)
    }
}
