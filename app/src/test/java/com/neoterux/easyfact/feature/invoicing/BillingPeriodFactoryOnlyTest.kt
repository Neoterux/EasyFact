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
package com.neoterux.easyfact.feature.invoicing

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Source-scan gate for D-01: a billing period is always one calendar month, so app main code builds a `BillingPeriod`
 * only through `BillingPeriod.ofMonth` and never by calling the constructor with two arbitrary dates.
 *
 * [callsTheConstructor] is a pure function over text, proven on synthetic sources in both directions; the real tree is
 * then scanned and asserted to hold files, so a changed working directory fails loudly instead of passing vacuously.
 * Gradle runs `:app` unit tests with the module directory as the working directory. The engine module is not scanned:
 * `BillingPeriod.ofMonth` itself calls the constructor there, and engine tests build arbitrary spans on purpose.
 */
class BillingPeriodFactoryOnlyTest {

    @Test
    fun aDirectConstructorCallIsReported() {
        assertTrue(callsTheConstructor("val p = BillingPeriod(start, end)"))
        assertTrue(callsTheConstructor("fun f() = BillingPeriod(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31))"))
        assertTrue(callsTheConstructor("val p = BillingPeriod (a, b)"))
        assertTrue(callsTheConstructor("listOf(\n    BillingPeriod(a, b),\n)"))
    }

    @Test
    fun aNamedArgumentConstructorCallIsReported() {
        assertTrue(callsTheConstructor("val p = BillingPeriod(start = a, end = b)"))
    }

    @Test
    fun aQualifiedConstructorCallIsReported() {
        assertTrue(
            callsTheConstructor("val p = com.neoterux.easyfact.invoicing.placeholder.BillingPeriod(a, b)"),
        )
    }

    @Test
    fun theFactoryIsNotReported() {
        assertFalse(callsTheConstructor("val p = BillingPeriod.ofMonth(month)"))
        assertFalse(callsTheConstructor("val p = BillingPeriod.Companion.ofMonth(YearMonth.of(2026, 1))"))
    }

    @Test
    fun aTypeUseAndAnImportAreNotReported() {
        assertFalse(callsTheConstructor("import com.neoterux.easyfact.invoicing.placeholder.BillingPeriod"))
        assertFalse(callsTheConstructor("fun resolve(period: BillingPeriod): String = period.start.toString()"))
        assertFalse(callsTheConstructor("val periods: List<BillingPeriod> = emptyList()"))
    }

    @Test
    fun aNameThatMerelyEndsWithTheTypeNameIsNotReported() {
        assertFalse(callsTheConstructor("val p = NextBillingPeriod(a, b)"))
        assertFalse(callsTheConstructor("val p = PriorBillingPeriodOf(a, b)"))
    }

    @Test
    fun commentLinesAreNotScanned() {
        val source = "// BillingPeriod(a, b) is forbidden\n/* BillingPeriod(a, b) */\n/**\n * BillingPeriod(a, b)\n */\nclass A\n"

        assertFalse(callsTheConstructor(source))
    }

    @Test
    fun theViolationNamesTheFileAndLineButNeverTheSourceText() {
        val found = violations("a/B.kt", "package p\n\nval p = BillingPeriod(first, last)\n")

        assertEquals(listOf("a/B.kt:3"), found)
    }

    @Test
    fun theRealTreeHoldsFilesAndCallsNoConstructor() {
        val root = File("src/main")
        assertTrue(
            "src/main not found relative to the :app module directory (working directory: " +
                "${File(".").absoluteFile.normalize().path})",
            root.isDirectory,
        )
        val files = root.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }.toList()
        assertTrue("no source file under ${root.path}", files.isNotEmpty())

        val found = files.flatMap { violations(it.invariantSeparatorsPath, it.readText()) }

        assertEquals("app code must build a BillingPeriod only through BillingPeriod.ofMonth", emptyList<String>(), found)
    }

    private companion object {
        val COMMENT_MARKERS = listOf("//", "*", "/*")

        /**
         * A call of the type's constructor: the name followed by an opening parenthesis, not preceded by a character
         * that would make it part of a longer name. A preceding dot is allowed for the package-qualified form; the
         * factory is `BillingPeriod.ofMonth(`, where the parenthesis follows `ofMonth`, not the type name.
         */
        val CONSTRUCTOR_CALL = Regex("""(?<![A-Za-z0-9_])BillingPeriod\s*\(""")

        fun callsTheConstructor(source: String): Boolean = violations("synthetic.kt", source).isNotEmpty()

        /**
         * One `path:line` entry per line that calls the constructor. The matched text is never echoed. Lines that
         * start (after indentation) with a comment marker are skipped.
         */
        fun violations(path: String, source: String): List<String> {
            val found = mutableListOf<String>()
            source.lineSequence().forEachIndexed { index, line ->
                val trimmed = line.trimStart()
                if (COMMENT_MARKERS.any(trimmed::startsWith)) return@forEachIndexed
                if (CONSTRUCTOR_CALL.containsMatchIn(line)) found += "$path:${index + 1}"
            }
            return found
        }
    }
}
