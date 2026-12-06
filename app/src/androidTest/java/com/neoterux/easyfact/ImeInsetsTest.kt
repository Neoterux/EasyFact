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

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.feature.customers.ui.CustomerFormActions
import com.neoterux.easyfact.feature.customers.ui.CustomerFormScreen
import com.neoterux.easyfact.feature.customers.ui.CustomerFormTags
import com.neoterux.easyfact.feature.customers.ui.CustomerFormUiState
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * G15: with the on-screen keyboard up, the primary action of a form must not sit behind it. The activity runs
 * edge to edge, as `MainActivity` does, so the window is not resized and the shared frame has to apply the IME
 * inset itself. The keyboard is real, so the test needs a device or emulator with an input method.
 */
class ImeInsetsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun touchMode() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
    }

    private fun imeBottomInset(): Int {
        val root = composeRule.activity.window.decorView
        return ViewCompat.getRootWindowInsets(root)?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
    }

    private fun imeVisible(): Boolean {
        val root = composeRule.activity.window.decorView
        return ViewCompat.getRootWindowInsets(root)?.isVisible(WindowInsetsCompat.Type.ime()) == true
    }

    @Test
    fun theSaveButtonCanBeScrolledAboveTheKeyboardWhileAFieldIsBeingTypedIn() {
        composeRule.runOnUiThread { WindowCompat.setDecorFitsSystemWindows(composeRule.activity.window, false) }
        composeRule.setContent {
            EasyFactTheme { CustomerFormScreen(state = CustomerFormUiState(), actions = CustomerFormActions.None) }
        }
        composeRule.onNodeWithTag(CustomerFormTags.ADDRESS).performClick()
        try {
            composeRule.waitUntil(timeoutMillis = 10_000) { imeVisible() }
        } catch (@Suppress("SwallowedException") noKeyboard: ComposeTimeoutException) {
            fail("no on-screen keyboard appeared on this device; this test needs one (not a G15 failure)")
        }
        composeRule.waitUntil(timeoutMillis = 10_000) { imeBottomInset() > 0 }
        // Let the insets animation settle.
        composeRule.waitForIdle()
        Thread.sleep(1_000)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(CustomerFormTags.SAVE).performScrollTo()
        composeRule.waitForIdle()

        val windowHeight = composeRule.activity.window.decorView.height
        val imeTop = windowHeight - imeBottomInset()
        val saveBottom = composeRule.onNodeWithTag(CustomerFormTags.SAVE).fetchSemanticsNode().boundsInWindow.bottom
        assertTrue("save bottom $saveBottom must be above the keyboard top $imeTop", saveBottom <= imeTop)
    }
}
