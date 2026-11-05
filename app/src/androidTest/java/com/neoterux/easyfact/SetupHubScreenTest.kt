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

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.feature.setup.ui.EnvironmentOption
import com.neoterux.easyfact.feature.setup.ui.EnvironmentScreen
import com.neoterux.easyfact.feature.setup.ui.EnvironmentUiState
import com.neoterux.easyfact.feature.setup.ui.ExpiryBannerUi
import com.neoterux.easyfact.feature.setup.ui.RowDetail
import com.neoterux.easyfact.feature.setup.ui.SelfDeclaredRowUi
import com.neoterux.easyfact.feature.setup.ui.SetupHubScreen
import com.neoterux.easyfact.feature.setup.ui.SetupHubUiState
import com.neoterux.easyfact.feature.setup.ui.SetupItem
import com.neoterux.easyfact.feature.setup.ui.SetupRowUi
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.ItemState
import com.neoterux.easyfact.invoicing.setup.SelfDeclaredItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The setup hub and the environment screen as components, with hand-built states: a failing row says so in words,
 * the user's own confirmations toggle through the callback, the expiry banner names the days left, and on the
 * environment screen Pruebas is selected while Producción is disabled and shows its note. No skips: a measurement
 * that cannot be taken is a visible failure. It runs in the plan 04-15 device matrix; nothing here launches the
 * activity, so no network source is involved.
 */
class SetupHubScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val resources get() = InstrumentationRegistry.getInstrumentation().targetContext.resources

    private fun text(id: Int, vararg args: Any): String = resources.getString(id, *args)

    private fun certificateRow(state: ItemState, status: Int, detail: RowDetail?) =
        SetupRowUi(SetupItem.CERTIFICATE, R.string.setup_row_certificate, status, state, detail)

    private fun hub(
        rows: List<SetupRowUi> = emptyList(),
        selfDeclared: List<SelfDeclaredRowUi> = emptyList(),
        expiry: ExpiryBannerUi? = null,
        canIssue: Boolean = false,
    ) = SetupHubUiState(
        environment = Environment.TEST,
        canIssue = canIssue,
        missing = rows.filter { it.state == ItemState.FAIL }.map { it.title },
        rows = rows,
        selfDeclared = selfDeclared,
        expiry = expiry,
    )

    private fun showHub(
        state: SetupHubUiState,
        onBack: () -> Unit = {},
        onTick: (SelfDeclaredItem, Boolean) -> Unit = { _, _ -> },
    ) {
        composeRule.setContent {
            EasyFactTheme { SetupHubScreen(state = state, onOpen = {}, onReview = {}, onOpenBillingCutoff = {}, onBack = onBack, onTick = onTick) }
        }
    }

    private val environmentState = EnvironmentUiState(
        options = listOf(
            EnvironmentOption(Environment.TEST, R.string.environment_test, selected = true, enabled = true, note = null),
            EnvironmentOption(
                Environment.PRODUCTION,
                R.string.environment_production,
                selected = false,
                enabled = false,
                note = R.string.environment_production_unavailable,
            ),
        ),
        legalNote = R.string.environment_test_legal_note,
    )

    private fun showEnvironment(onSelect: (Environment) -> Unit = {}) {
        composeRule.setContent {
            EasyFactTheme { EnvironmentScreen(state = environmentState, onSelect = onSelect, onBack = {}) }
        }
    }

    @Test
    fun aFailingRowExposesItsStateAsWordsAndNotColourOnly() {
        showHub(
            hub(
                rows = listOf(
                    certificateRow(
                        ItemState.FAIL,
                        R.string.certificate_status_none,
                        RowDetail.Text(R.string.readiness_detail_certificate_absent),
                    ),
                ),
            ),
        )

        composeRule.onNodeWithText(text(R.string.certificate_status_none)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.readiness_detail_certificate_absent)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.readiness_summary_cannot_issue)).assertIsDisplayed()
    }

    @Test
    fun theSelfDeclaredSectionIsHeadedAsTheUsersOwnConfirmationAndItsRowsToggleThroughTheCallback() {
        val toggles = mutableListOf<Pair<SelfDeclaredItem, Boolean>>()
        showHub(
            hub(
                selfDeclared = listOf(
                    SelfDeclaredRowUi(SelfDeclaredItem.RUC_ACTIVE, R.string.readiness_self_declared_ruc_active, ticked = false),
                ),
            ),
            onTick = { item, ticked -> toggles += item to ticked },
        )

        composeRule.onNodeWithText(text(R.string.readiness_self_declared_heading)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.readiness_self_declared_intro)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.readiness_self_declared_ruc_active)).performScrollTo().performClick()

        assertEquals(listOf(SelfDeclaredItem.RUC_ACTIVE to true), toggles)
    }

    @Test
    fun theExpiryBannerNamesTheDaysLeftAndIsAbsentWithoutAnExpiry() {
        showHub(hub(canIssue = true, expiry = ExpiryBannerUi(daysLeft = 45, tier = 60)))

        val sentence = resources.getQuantityString(R.plurals.expiry_banner_early, 45, 45)
        assertTrue("the banner must name the days left: $sentence", sentence.contains("45"))
        composeRule.onNodeWithText(sentence).assertIsDisplayed()
    }

    @Test
    fun noBannerIsShownWhenTheHubStateHasNoExpiry() {
        showHub(hub(canIssue = true, expiry = null))

        // The title is the top bar's, since the hub is the pushed "Configuración" screen.
        composeRule.onNodeWithText(text(R.string.setup_hub_title)).assertIsDisplayed()
        composeRule.onNodeWithText(resources.getQuantityString(R.plurals.expiry_banner_early, 45, 45)).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.expiry_banner_today)).assertDoesNotExist()
    }

    @Test
    fun theBarTitleIsConfiguracionAndItsBackArrowGoesBack() {
        var backs = 0
        showHub(hub(canIssue = true), onBack = { backs++ })

        composeRule.onNodeWithText(text(R.string.setup_hub_title)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(text(R.string.common_back)).performClick()

        assertEquals(1, backs)
    }

    @Test
    fun onTheEnvironmentScreenPruebasIsSelectedAndProduccionIsDisabledWithItsNote() {
        showEnvironment()

        composeRule.onNodeWithText(text(R.string.environment_test)).assertIsSelected().assertIsEnabled()
        composeRule.onNodeWithText(text(R.string.environment_production)).assertIsNotEnabled()
        composeRule.onNodeWithText(text(R.string.environment_production_unavailable)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.environment_test_legal_note)).assertIsDisplayed()
    }

    @Test
    fun tappingTheDisabledProduccionRowSelectsNothing() {
        val chosen = mutableListOf<Environment>()
        showEnvironment(onSelect = { chosen += it })

        composeRule.onNodeWithText(text(R.string.environment_production)).performClick()

        assertTrue("a disabled option must not report a choice: $chosen", chosen.isEmpty())
        composeRule.onNodeWithText(text(R.string.environment_test)).assertIsSelected()
    }
}
