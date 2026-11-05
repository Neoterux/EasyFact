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

import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import org.junit.Rule
import org.junit.Test

/**
 * Phase 5 navigation in the real app (05-18): the app opens on the worklist, the settings action opens
 * "Configuración" and back returns, and selecting Clientes then pressing back returns to Facturas.
 *
 * The real activity runs on the Hilt test graph ([FakeNetworkModule], [FakeDatabaseModule]): nothing leaves the
 * device and no installed data is touched. No skips: a measurement that cannot be taken is a visible failure.
 */
@HiltAndroidTest
class Phase5NavigationDeviceTest {

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun waitForText(text: String, atLeast: Int = 1) {
        composeRule.waitUntil(WAIT_MILLIS) { composeRule.onAllNodesWithText(text).fetchSemanticsNodes().size >= atLeast }
    }

    private fun waitUntilGone(text: String) {
        composeRule.waitUntil(WAIT_MILLIS) { composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun theAppOpensOnTheWorklistAndTheSettingsActionOpensConfiguracionAndBackReturns() {
        val worklistTitle = context.getString(R.string.worklist_title)
        val settingsTitle = context.getString(R.string.setup_hub_title)

        waitForText(worklistTitle)
        composeRule.onNodeWithContentDescription(context.getString(R.string.shared_settings)).performClick()
        waitForText(settingsTitle)
        waitUntilGone(worklistTitle)

        Espresso.pressBack()
        waitForText(worklistTitle)
        waitUntilGone(settingsTitle)
    }

    @Test
    fun selectingClientesThenBackReturnsToFacturas() {
        val worklistTitle = context.getString(R.string.worklist_title)
        val customers = context.getString(R.string.shared_tab_customers)

        waitForText(worklistTitle)
        composeRule.onNodeWithText(customers).performClick()
        // The tab's label and the screen's bar title both read "Clientes".
        waitForText(customers, atLeast = 2)
        waitUntilGone(worklistTitle)

        Espresso.pressBack()
        waitForText(worklistTitle)
    }

    private companion object {
        const val WAIT_MILLIS = 15_000L
    }
}
