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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.feature.sequentials.domain.CounterSnapshot
import com.neoterux.easyfact.feature.sequentials.ui.SequentialsActions
import com.neoterux.easyfact.feature.sequentials.ui.SequentialsScreen
import com.neoterux.easyfact.feature.sequentials.ui.SequentialsTags
import com.neoterux.easyfact.feature.sequentials.ui.SequentialsUiState
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.CounterHealth
import com.neoterux.easyfact.invoicing.setup.CounterKey
import com.neoterux.easyfact.invoicing.setup.SequentialRules
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * The sequentials screen as a component, with hand-built states: the live preview for a typed number, the gap
 * dialog's count, the stock touch target of the save button and the no-issuer state. No skips: a measurement that
 * cannot be taken is a visible failure. It runs in the plan 04-15 device matrix.
 */
class SequentialsScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val key = CounterKey(Environment.TEST, CounterKey.FACTURA, "001", "001")

    private fun text(id: Int, vararg args: Any): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    private fun handlers(
        onInputChange: (String) -> Unit = {},
        onSave: () -> Unit = {},
        onConfirmGap: () -> Unit = {},
        onCancelGap: () -> Unit = {},
        onOpenIssuer: () -> Unit = {},
    ) = SequentialsActions(
        onBack = {},
        onInputChange = onInputChange,
        onSave = onSave,
        onConfirmGap = onConfirmGap,
        onCancelGap = onCancelGap,
        onOpenIssuer = onOpenIssuer,
    )

    private fun show(state: SequentialsUiState, actions: SequentialsActions = SequentialsActions.None) {
        composeRule.setContent { EasyFactTheme { SequentialsScreen(state = state, actions = actions) } }
    }

    @Test
    fun typingANumberShowsTheNextInvoiceNumberUnderTheField() {
        composeRule.setContent {
            EasyFactTheme {
                var state by remember { mutableStateOf(SequentialsUiState(loaded = true, key = key)) }
                SequentialsScreen(
                    state = state,
                    actions = handlers(
                        onInputChange = { typed ->
                            val parsed = SequentialRules.parseLastUsed(typed)
                            state = state.copy(
                                input = typed,
                                preview = (parsed as? Outcome.Ok)?.let {
                                    SequentialRules.preview(key.establishment, key.emissionPoint, it.value + 1)
                                },
                            )
                        },
                    ),
                )
            }
        }
        composeRule.onNodeWithTag(SequentialsTags.PREVIEW).assertDoesNotExist()

        composeRule.onNodeWithTag(SequentialsTags.FIELD).performTextInput("123")

        composeRule.onNodeWithTag(SequentialsTags.PREVIEW).assertIsDisplayed()
        composeRule.onNodeWithText("001-001-000000124").assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.sequentials_preview_label)).assertIsDisplayed()
    }

    @Test
    fun theGapDialogStatesHowManyNumbersStayUnusedAndOffersBothActions() {
        var changed = 0
        var confirmed = 0
        val actions = handlers(onConfirmGap = { confirmed += 1 }, onCancelGap = { changed += 1 })
        val snapshot = CounterSnapshot(lastUsed = 10, maxIssued = 10, hasLedgerRows = true, health = CounterHealth.OK)

        show(SequentialsUiState(loaded = true, key = key, snapshot = snapshot, input = "15", gapConfirmation = 5), actions)

        composeRule.onNodeWithText(text(R.string.sequentials_gap_title)).assertIsDisplayed()
        val body = InstrumentationRegistry.getInstrumentation().targetContext.resources
            .getQuantityString(R.plurals.sequentials_gap_body, 5, 5)
        composeRule.onNodeWithText(body).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.sequentials_gap_change)).assertIsDisplayed().performClick()
        assertEquals(1, changed)
        composeRule.onNodeWithText(text(R.string.sequentials_gap_confirm, 5)).assertIsDisplayed().performClick()
        assertEquals(1, confirmed)
    }

    @Test
    fun theSaveButtonHasTheStockTouchTargetAndReportsTheTap() {
        var taps = 0

        show(SequentialsUiState(loaded = true, key = key), handlers(onSave = { taps += 1 }))

        composeRule.onNodeWithTag(SequentialsTags.SAVE).assertTouchHeightIsEqualTo(48.dp).performClick()
        assertEquals(1, taps)
    }

    @Test
    fun theSaveButtonIsDisabledWhileSaving() {
        show(SequentialsUiState(loaded = true, key = key, saving = true))

        composeRule.onNodeWithTag(SequentialsTags.SAVE).assertIsNotEnabled()
    }

    @Test
    fun withNoIssuerTheScreenAsksForTheIssuerFirstAndOffersTheButton() {
        var opened = 0

        show(SequentialsUiState(loaded = true), handlers(onOpenIssuer = { opened += 1 }))

        composeRule.onNodeWithText(text(R.string.sequentials_no_issuer)).assertIsDisplayed()
        composeRule.onNodeWithTag(SequentialsTags.FIELD).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.sequentials_open_issuer)).assertIsDisplayed().performClick()
        assertEquals(1, opened)
    }

    @Test
    fun aRefusedNumberShowsItsMessageWithTheNumberItNames() {
        show(
            SequentialsUiState(
                loaded = true,
                key = key,
                input = "9",
                message = R.string.sequentials_error_below_issued,
                messageArg = 10,
            ),
        )

        composeRule.onNodeWithText(text(R.string.sequentials_error_below_issued, 10)).assertIsDisplayed()
    }
}
