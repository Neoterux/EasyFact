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

import android.view.WindowInsets
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.shared.environment.TEST_ENVIRONMENT_BAND_TAG
import com.neoterux.easyfact.shared.environment.TestEnvironmentBand
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The band as a component: shown for the test environment with the band text and no click action, and absent
 * for production. No skips: a measurement that cannot be taken is a visible failure.
 */
class SetupHubBandComponentTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun theTestEnvironmentShowsTheBandTextWithoutAnyClickAction() {
        composeRule.setContent { EasyFactTheme { TestEnvironmentBand(Environment.TEST) } }

        composeRule.onNodeWithTag(TEST_ENVIRONMENT_BAND_TAG)
            .assertIsDisplayed()
            .assertTextContains("MODO PRUEBAS", substring = true)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
    }

    @Test
    fun productionShowsNoBand() {
        composeRule.setContent { EasyFactTheme { TestEnvironmentBand(Environment.PRODUCTION) } }

        composeRule.onNodeWithTag(TEST_ENVIRONMENT_BAND_TAG).assertDoesNotExist()
    }
}

/**
 * The band in the real app: the real [MainActivity] on the Hilt test graph (the clock source is replaced by
 * [FakeNetworkModule], so nothing leaves the device), the worklist shows (home since plan 05-18), and the band
 * sits below the status-bar inset and above the worklist title.
 */
@HiltAndroidTest
class SetupHubBandAppTest {

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun theBandSitsBelowTheStatusBarAndAboveTheWorklistTitle() {
        // The environment arrives from Room asynchronously; nothing is drawn until it does.
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag(TEST_ENVIRONMENT_BAND_TAG).fetchSemanticsNodes().isNotEmpty()
        }
        val title = composeRule.activity.getString(R.string.worklist_title)

        composeRule.onNodeWithTag(TEST_ENVIRONMENT_BAND_TAG)
            .assertIsDisplayed()
            .assertTextContains("MODO PRUEBAS", substring = true)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        composeRule.waitUntil(timeoutMillis = 10_000) { composeRule.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText(title).assertIsDisplayed()

        val statusBarBottom = composeRule.activity.window.decorView.rootWindowInsets
            .getInsets(WindowInsets.Type.statusBars()).top
        val band = composeRule.onNodeWithTag(TEST_ENVIRONMENT_BAND_TAG).fetchSemanticsNode().boundsInWindow
        val worklistTitle = composeRule.onNodeWithText(title).fetchSemanticsNode().boundsInWindow

        assertTrue(
            "band top ${band.top} must be at or below the status-bar inset $statusBarBottom",
            band.top >= statusBarBottom,
        )
        assertTrue(
            "worklist title top ${worklistTitle.top} must be at or below the band bottom ${band.bottom}",
            worklistTitle.top >= band.bottom,
        )
    }
}
