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

package com.neoterux.easyfact.data.remote

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Source-scan gate for D-25 and threat T-04-20: the production SRI host appears nowhere in shipping source, so no
 * build before the production sign-off can reach it.
 *
 * The host is assembled at run time so that this file does not itself contain it. [violations] is a pure function
 * over text, proven red on a synthetic source; the real trees are then scanned and asserted to exist and to hold
 * files, so a changed working directory fails loudly instead of passing vacuously. Comment lines are scanned too:
 * the repository-wide text search for the host must also find nothing. Gradle runs `:app` unit tests with the module
 * directory as the working directory, the same assumption `NoDirectLogcatTest` makes.
 */
class ProductionHostAbsenceTest {

    private val productionHost = "cel" + ".sri.gob.ec"

    private fun lineNumbersOf(source: String): List<Int> = violations(productionHost, source)

    @Test
    fun theProductionHostInAnAddressIsReported() {
        assertEquals(listOf(2), lineNumbersOf("val a = 1\nval u = \"https://$productionHost/x\"\n"))
    }

    @Test
    fun theProductionHostAtTheStartOfALineOrInAComment() {
        assertEquals(listOf(1, 2), lineNumbersOf("$productionHost\n// see $productionHost for details\n"))
    }

    @Test
    fun theTestHostIsNeverTakenForTheProductionHost() {
        assertEquals(emptyList<Int>(), lineNumbersOf("val u = \"https://celcer.sri.gob.ec/comprobantes-electronicos-ws/\""))
    }

    @Test
    fun aLongerNameThatMerelyEndsTheSameWayIsNotTheProductionHost() {
        assertEquals(emptyList<Int>(), lineNumbersOf("val u = \"https://x$productionHost/x\""))
    }

    @Test
    fun theRealTreesExistHoldFilesAndNameNoProductionHost() {
        val app = sourceTree("src/main")
        val invoicing = sourceTree("../core/invoicing/src/main")

        assertTrue("no source file under ${app.root.path}", app.files.isNotEmpty())
        assertTrue("no source file under ${invoicing.root.path}", invoicing.files.isNotEmpty())
        val found = (app.files + invoicing.files).flatMap { file ->
            violations(productionHost, file.readText()).map { line -> "${file.invariantSeparatorsPath}:$line" }
        }
        assertEquals(emptyList<String>(), found)
    }

    private class Tree(val root: File, val files: List<File>)

    private fun sourceTree(relative: String): Tree {
        val root = File(relative)
        assertTrue(
            "$relative not found relative to the :app module directory (working directory: " +
                "${File(".").absoluteFile.normalize().path})",
            root.isDirectory,
        )
        return Tree(root, root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList())
    }

    private companion object {
        /**
         * The 1-based numbers of the lines of [source] that name [host] as a whole word: not preceded by a letter
         * and not followed by a letter or digit. The matched text is never echoed.
         */
        fun violations(host: String, source: String): List<Int> {
            val pattern = Regex("(?<![A-Za-z])" + Regex.escape(host) + "(?![A-Za-z0-9])")
            return source.lineSequence().withIndex().filter { pattern.containsMatchIn(it.value) }.map { it.index + 1 }.toList()
        }
    }
}
