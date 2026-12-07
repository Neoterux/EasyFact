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

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * The shared Scaffold pads its content with `WindowInsets.ime`, so the activity must resize for the keyboard
 * rather than pan, or the screen would both pan and pad and could push the top bar off screen.
 *
 * A plain JVM test in the style of `SetupStringsTest`: Robolectric would be a new dependency needing the owner's
 * approval, so the source manifest is parsed directly. Gradle runs `:app` unit tests with the module directory as
 * the working directory.
 */
class MainActivityManifestTest {

    private val file = File("src/main/AndroidManifest.xml")

    @Test
    fun mainActivityResizesForTheSoftKeyboard() {
        assertTrue("AndroidManifest.xml not found at ${file.path}", file.isFile)
        val document = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(file)
        val activities = document.getElementsByTagName("activity")
        val main = (0 until activities.length).map { activities.item(it) as Element }
            .firstOrNull { it.getAttributeNS(ANDROID_NS, "name") == ".MainActivity" }
        assertNotNull("MainActivity is not declared in the manifest", main)
        val mode = main!!.getAttributeNS(ANDROID_NS, "windowSoftInputMode")
        assertTrue(
            "MainActivity must declare adjustResize, found \"$mode\"",
            mode.split('|').map(String::trim).contains("adjustResize"),
        )
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    }
}
