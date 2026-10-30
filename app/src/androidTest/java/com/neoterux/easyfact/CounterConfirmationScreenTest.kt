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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.platform.app.InstrumentationRegistry
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.feature.sequentials.domain.CorrectionMode
import com.neoterux.easyfact.feature.sequentials.ui.CounterConfirmationActions
import com.neoterux.easyfact.feature.sequentials.ui.CounterConfirmationScreen
import com.neoterux.easyfact.feature.sequentials.ui.CounterConfirmationTags
import com.neoterux.easyfact.feature.sequentials.ui.CounterConfirmationUiState
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.CounterKey
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * The counter confirmation screen as a component, with hand-built states (04-UI-SPEC S7): the field starts empty, the
 * highest known number is only shown, typing changes nothing until Confirmar número is clicked, and neither Dejar sin
 * cambios nor a refused number confirms anything. No skips: a measurement that cannot be taken is a visible failure.
 * It runs in the plan 04-15 device matrix.
 */
class CounterConfirmationScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val key = CounterKey(Environment.TEST, CounterKey.FACTURA, "001", "002")

    private val start = CounterConfirmationUiState(mode = CorrectionMode.DISCREPANCY, key = key, highestKnown = 10)

    private fun text(id: Int, vararg args: Any): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    private fun show(state: CounterConfirmationUiState, actions: CounterConfirmationActions = CounterConfirmationActions.None) {
        composeRule.setContent { EasyFactTheme { CounterConfirmationScreen(state = state, actions = actions) } }
    }

    private fun fieldText(): String =
        composeRule.onNodeWithTag(CounterConfirmationTags.FIELD).fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()

    @Test
    fun theFieldStartsEmptyTheHighestKnownNumberIsOnlyShownAndConfirmIsDisabled() {
        show(start)

        composeRule.onNodeWithText(text(R.string.counter_confirmation_known, "000000010")).assertIsDisplayed()
        assertEquals("the number field was filled in for the user", "", fieldText())
        composeRule.onNodeWithTag(CounterConfirmationTags.PREVIEW).assertDoesNotExist()
        composeRule.onNodeWithTag(CounterConfirmationTags.CONFIRM).performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithText(text(R.string.counter_confirmation_confirm)).assertExists()
    }

    @Test
    fun typingChangesNothingUntilConfirmarNumeroIsClicked() {
        var confirmed = 0
        composeRule.setContent {
            EasyFactTheme {
                var state by remember { mutableStateOf(start) }
                CounterConfirmationScreen(
                    state = state,
                    actions = CounterConfirmationActions(
                        onBack = {},
                        onInputChange = { typed ->
                            state = state.copy(
                                input = typed,
                                preview = typed.toLongOrNull()?.takeIf { it > state.highestKnown }
                                    ?.let { String.format(Locale.ROOT, "001-002-%09d", it) },
                            )
                        },
                        onConfirm = { confirmed += 1 },
                    ),
                )
            }
        }

        composeRule.onNodeWithTag(CounterConfirmationTags.FIELD).performTextInput("11")

        assertEquals("typing confirmed the number", 0, confirmed)
        composeRule.onNodeWithTag(CounterConfirmationTags.PREVIEW).performScrollTo()
        composeRule.onNodeWithText("001-002-000000011").assertIsDisplayed()
        composeRule.onNodeWithTag(CounterConfirmationTags.CONFIRM).performScrollTo().assertIsEnabled()
        assertEquals(0, confirmed)

        composeRule.onNodeWithTag(CounterConfirmationTags.CONFIRM).performClick()

        assertEquals(1, confirmed)
    }

    @Test
    fun aNumberAtOrBelowTheHighestKnownShowsItsErrorAndConfirmStaysDisabled() {
        show(
            start.copy(
                input = "10",
                message = R.string.counter_confirmation_error_at_or_below,
                messageArg = 10,
            ),
        )

        composeRule.onNodeWithText(text(R.string.counter_confirmation_error_at_or_below, 10L)).assertIsDisplayed()
        composeRule.onNodeWithTag(CounterConfirmationTags.CONFIRM).performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun theDiscrepancyModeExplainsThatTheSavedNumberIsBehindTheLastInvoice() {
        show(start)

        composeRule.onNodeWithText(text(R.string.counter_confirmation_discrepancy_title)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.counter_confirmation_discrepancy_body)).assertExists()
        composeRule.onNodeWithText(text(R.string.counter_confirmation_conflict_title)).assertDoesNotExist()
    }

    @Test
    fun theConflictModeExplainsThatTheSriAlreadyHasTheNumber() {
        show(start.copy(mode = CorrectionMode.CONFLICT))

        composeRule.onNodeWithText(text(R.string.counter_confirmation_conflict_title)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.counter_confirmation_conflict_body)).assertExists()
        composeRule.onNodeWithText(text(R.string.counter_confirmation_discrepancy_title)).assertDoesNotExist()
    }

    @Test
    fun dejarSinCambiosLeavesWithoutConfirming() {
        var confirmed = 0
        var left = 0
        show(
            start.copy(input = "11", preview = "001-002-000000011"),
            CounterConfirmationActions(onBack = { left += 1 }, onInputChange = {}, onConfirm = { confirmed += 1 }),
        )

        composeRule.onNodeWithTag(CounterConfirmationTags.LEAVE).performScrollTo().performClick()

        assertEquals(1, left)
        assertEquals("Dejar sin cambios confirmed the number", 0, confirmed)
    }

    @Test
    fun whileSavingTheConfirmButtonReadsSavingAndNeitherButtonCanBeClicked() {
        show(start.copy(input = "11", preview = "001-002-000000011", saving = true))

        composeRule.onNodeWithText(text(R.string.counter_confirmation_saving)).assertExists()
        composeRule.onNodeWithTag(CounterConfirmationTags.CONFIRM).performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag(CounterConfirmationTags.LEAVE).performScrollTo().assertIsNotEnabled()
    }
}
