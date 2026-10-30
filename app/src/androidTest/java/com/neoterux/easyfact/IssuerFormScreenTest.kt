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

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.feature.issuer.ui.IssuerFormActions
import com.neoterux.easyfact.feature.issuer.ui.IssuerFormFields
import com.neoterux.easyfact.feature.issuer.ui.IssuerFormScreen
import com.neoterux.easyfact.feature.issuer.ui.IssuerFormTags
import com.neoterux.easyfact.feature.issuer.ui.IssuerFormUiState
import com.neoterux.easyfact.invoicing.mapping.RimpeLegend
import com.neoterux.easyfact.invoicing.setup.IssuerField
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * The issuer form as a component, with a hand-built state: what shows under a field, what appears with a
 * toggle, and that the Guardar button stays reachable and large. No skips: a measurement that cannot be taken
 * is a visible failure. It runs in the plan 04-15 device matrix.
 */
class IssuerFormScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun text(id: Int, vararg args: Any): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    private fun show(
        state: IssuerFormUiState,
        actions: IssuerFormActions = IssuerFormActions.None,
        fontScale: Float? = null,
    ) {
        composeRule.setContent {
            EasyFactTheme {
                if (fontScale == null) {
                    IssuerFormScreen(state = state, actions = actions)
                } else {
                    val base = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                        IssuerFormScreen(state = state, actions = actions)
                    }
                }
            }
        }
    }

    @Test
    fun anErrorShowsUnderItsFieldOnlyWhenTheStateCarriesIt() {
        val message = text(R.string.issuer_error_ruc_check_digit)

        show(IssuerFormUiState(loaded = true))
        composeRule.onNodeWithText(message).assertDoesNotExist()
    }

    @Test
    fun aCarriedErrorIsShownInsteadOfTheHelpOfItsOwnFieldOnly() {
        val message = text(R.string.issuer_error_ruc_check_digit)
        val rucHelp = text(R.string.issuer_help_ruc)
        val addressHelp = text(R.string.issuer_help_address)

        show(IssuerFormUiState(errors = mapOf(IssuerField.RUC to R.string.issuer_error_ruc_check_digit), loaded = true))

        composeRule.onNodeWithText(message).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(rucHelp).assertDoesNotExist()
        composeRule.onNodeWithText(addressHelp).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun theProviderFieldIsAbsentWhileTheToggleIsOffAndPresentWhenItIsOn() {
        val tag = IssuerFormTags.field(IssuerField.PROVIDER_RUC)

        show(IssuerFormUiState(loaded = true))
        composeRule.onNodeWithTag(tag).assertDoesNotExist()
    }

    @Test
    fun theProviderFieldAppearsWhenTheToggleIsOn() {
        val fields = IssuerFormFields(providerRucEnabled = true)

        show(IssuerFormUiState(fields = fields, loaded = true))

        composeRule.onNodeWithTag(IssuerFormTags.field(IssuerField.PROVIDER_RUC)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun theChosenRimpeOptionShowsTheExactLegendTheInvoiceWillCarry() {
        val fields = IssuerFormFields(rimpeLegend = RimpeLegend.EMPRENDEDOR)

        show(IssuerFormUiState(fields = fields, loaded = true))

        composeRule.onNodeWithText("CONTRIBUYENTE RÉGIMEN RIMPE", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("CONTRIBUYENTE NEGOCIO POPULAR", substring = true).assertDoesNotExist()
    }

    @Test
    fun theSaveButtonIsAtLeast56DpHighAndReportsTheTap() {
        var taps = 0
        val actions = IssuerFormActions(
            onFieldChange = { _, _ -> },
            onAccountingChange = {},
            onRimpeChange = {},
            onProviderToggle = {},
            onAcceptPrefill = {},
            onDismissPrefill = {},
            onSave = { taps += 1 },
        )

        show(IssuerFormUiState(loaded = true), actions)

        composeRule.onNodeWithTag(IssuerFormTags.SAVE).performScrollTo().assertHeightIsAtLeast(56.dp).performClick()
        assertEquals(1, taps)
    }

    @Test
    fun atTheLargestFontTheSaveButtonTextIsStillDisplayed() {
        show(IssuerFormUiState(loaded = true), fontScale = 2f)

        composeRule.onNodeWithTag(IssuerFormTags.SAVE)
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(text(R.string.issuer_save))
    }
}
