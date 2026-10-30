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

package com.neoterux.easyfact.core.log

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Source-scan gate for DIAG-04: nothing in shipping source reaches the device log around [Logger].
 *
 * The rules, over the text of one file with comment lines excluded:
 * - the platform log class (an import, a fully qualified call, or a wildcard import of its package) appears
 *   only in `AndroidLogSink.kt` of the `core.log` package;
 * - `println(`, `printStackTrace(`, `System.out`, `System.err` and `Timber` appear nowhere, the sink included.
 *
 * [violations] is a pure function over text, so each rule is proven red on a synthetic source without touching
 * a real file. The real trees are then scanned and asserted to exist and to hold files, so a changed working
 * directory fails loudly instead of passing vacuously. Gradle runs `:app` unit tests with the module directory
 * as the working directory (research A8), the same assumption `CatalogueStringsTest` makes.
 */
class NoDirectLogcatTest {

    private val sinkPath = "app/src/main/kotlin/com/neoterux/easyfact/core/log/AndroidLogSink.kt"
    private val platformLogImport = "import android" + ".util." + "Log"

    private fun rulesOf(path: String, source: String): List<String> =
        violations(path, source).map { it.substringAfter(": ") }

    @Test
    fun aPlatformLogImportOutsideTheSinkIsReported() {
        val found = rulesOf("feature/Screen.kt", "package p\n$platformLogImport\nclass A\n")

        assertEquals(listOf("platform log class outside AndroidLogSink.kt"), found)
    }

    @Test
    fun aFullyQualifiedPlatformLogCallOutsideTheSinkIsReported() {
        val call = "android" + ".util." + "Log.d(\"T\", \"m\")"

        assertEquals(listOf("platform log class outside AndroidLogSink.kt"), rulesOf("A.kt", "fun f() { $call }"))
    }

    @Test
    fun aWildcardImportOfThePlatformUtilPackageOutsideTheSinkIsReported() {
        val found = rulesOf("A.kt", "import android" + ".util.*\n")

        assertEquals(listOf("platform log class outside AndroidLogSink.kt"), found)
    }

    @Test
    fun printlnIsReported() {
        assertEquals(listOf("println call"), rulesOf("A.kt", "fun f() { println(1) }"))
    }

    @Test
    fun printStackTraceIsReported() {
        assertEquals(listOf("printStackTrace call"), rulesOf("A.kt", "fun f(e: Throwable) { e.printStackTrace() }"))
    }

    @Test
    fun systemOutAndSystemErrAreReported() {
        assertEquals(listOf("System.out"), rulesOf("A.kt", "fun f() { System.out.print(1) }"))
        assertEquals(listOf("System.err"), rulesOf("A.kt", "fun f() { System.err.print(1) }"))
    }

    @Test
    fun timberIsReported() {
        assertEquals(listOf("Timber"), rulesOf("A.kt", "fun f() { Timber.d(\"m\") }"))
    }

    @Test
    fun theViolationNamesTheFileAndLineButNeverTheSourceText() {
        val found = violations("a/B.kt", "package p\n\nfun f() { println(\"secret\") }\n")

        assertEquals(listOf("a/B.kt:3: println call"), found)
    }

    @Test
    fun theSinkMayImportThePlatformLogButNothingElseIsExemptedThere() {
        val sink = "$platformLogImport\nclass S { fun w() { Log.d(\"T\", \"m\") } }"

        assertEquals(emptyList<String>(), violations(sinkPath, sink))
        assertEquals(listOf("println call"), rulesOf(sinkPath, "$platformLogImport\nfun f() { println(1) }"))
    }

    @Test
    fun aFileNamedLikeTheSinkInAnotherDirectoryIsNotExempt() {
        val found = rulesOf("feature/core/log/Other/AndroidLogSink.kt", platformLogImport)

        assertEquals(listOf("platform log class outside AndroidLogSink.kt"), found)
    }

    @Test
    fun aSourceThatOnlyCallsLoggerIsAccepted() {
        val source = "class Vault(private val logger: Logger) { fun run() { logger.warn(\"Vault\", \"failed\") } }"

        assertEquals(emptyList<String>(), violations("Vault.kt", source))
    }

    @Test
    fun commentLinesAreNotScanned() {
        val source = "// println(1) and Timber\n/* System.out */\n/**\n * e.printStackTrace()\n */\nclass A\n"

        assertEquals(emptyList<String>(), violations("A.kt", source))
    }

    @Test
    fun theRealTreesExistHoldFilesAndReportNothing() {
        val app = sourceTree("src/main")
        val invoicing = sourceTree("../core/invoicing/src/main")

        assertTrue("no source file under ${app.root.path}", app.files.isNotEmpty())
        assertTrue("no source file under ${invoicing.root.path}", invoicing.files.isNotEmpty())
        val scanned = app.files + invoicing.files
        val found = scanned.flatMap { file -> violations(file.invariantSeparatorsPath, file.readText()) }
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
        val files = root.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }.toList()
        return Tree(root, files)
    }

    private companion object {
        const val SINK_SUFFIX = "com/neoterux/easyfact/core/log/AndroidLogSink.kt"
        val COMMENT_MARKERS = listOf("//", "*", "/*")
        const val PLATFORM_LOG_RULE = "platform log class outside AndroidLogSink.kt"

        val PLATFORM_LOG = Regex("""\bandroid\.util\.Log\b|\bimport\s+android\.util\.\*""")
        val OTHER_RULES = listOf(
            "println call" to Regex("""\bprintln\s*\("""),
            "printStackTrace call" to Regex("""\bprintStackTrace\s*\("""),
            "System.out" to Regex("""\bSystem\s*\.\s*out\b"""),
            "System.err" to Regex("""\bSystem\s*\.\s*err\b"""),
            "Timber" to Regex("""\bTimber\b"""),
        )

        /**
         * Every rule [source] breaks, one entry per line and rule, as `path:line: rule`. The matched text is
         * never echoed, so a failure message cannot carry what the offending line printed. Lines that start
         * (after indentation) with a comment marker are skipped; [path] uses forward slashes.
         */
        fun violations(path: String, source: String): List<String> {
            val exempt = path.endsWith(SINK_SUFFIX)
            val found = mutableListOf<String>()
            source.lineSequence().forEachIndexed { index, line ->
                val trimmed = line.trimStart()
                if (COMMENT_MARKERS.any(trimmed::startsWith)) return@forEachIndexed
                if (!exempt && PLATFORM_LOG.containsMatchIn(line)) found += "$path:${index + 1}: $PLATFORM_LOG_RULE"
                for ((rule, pattern) in OTHER_RULES) {
                    if (pattern.containsMatchIn(line)) found += "$path:${index + 1}: $rule"
                }
            }
            return found
        }
    }
}
