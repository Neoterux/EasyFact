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
 * Source-scan gate for D-12 and threat T-05-07: no shipping source implements or binds the commit contract, so
 * **Emitir factura** can only be enabled by a real implementation.
 *
 * Phase 6 replaces this assertion with "exactly one production binding". [implementsOrBinds] is a pure function
 * over text, proven on synthetic sources in both directions; the real tree is then scanned and asserted to hold
 * files, so a changed working directory fails loudly instead of passing vacuously. Only the two files that declare
 * the contract are exempt. Gradle runs `:app` unit tests with the module directory as the working directory.
 */
class NoCommitBindingInShippingSourceTest {

    @Test
    fun aClassImplementingTheContractIsReported() {
        assertTrue(implementsOrBinds("class Real @Inject constructor(private val dao: Dao) : CommitInvoice {}"))
        assertTrue(implementsOrBinds("class Real(val a: Int) : Other(), CommitInvoice {}"))
        assertTrue(implementsOrBinds("object Real : CommitInvoice {}"))
        assertTrue(implementsOrBinds("val c = object : CommitInvoice {}"))
    }

    @Test
    fun aLambdaImplementingTheContractIsReported() {
        assertTrue(implementsOrBinds("val c = CommitInvoice { Outcome.Err(CommitError.NotReady) }"))
    }

    @Test
    fun aProviderOrBindingReturningTheContractIsReported() {
        assertTrue(implementsOrBinds("@Provides\nfun commit(): CommitInvoice = fake()"))
        assertTrue(implementsOrBinds("@Binds\nabstract fun commit(impl: Real): CommitInvoice"))
    }

    @Test
    fun aConsumerOfTheContractIsNotReported() {
        assertFalse(implementsOrBinds("class Review(private val commit: CommitInvoice) {}"))
        assertFalse(implementsOrBinds("class Review @Inject constructor(val commit: Optional<CommitInvoice>) {}"))
        assertFalse(implementsOrBinds("@Provides\nfun other(): Optional<CommitInvoice> = Optional.empty()"))
        assertFalse(implementsOrBinds("import com.neoterux.easyfact.feature.invoicing.domain.CommitInvoice"))
    }

    @Test
    fun theRealTreeHoldsFilesAndBindsNoImplementation() {
        val root = File("src/main")
        assertTrue(
            "src/main not found relative to the :app module directory (working directory: " +
                "${File(".").absoluteFile.normalize().path})",
            root.isDirectory,
        )
        val files = root.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }.toList()
        assertTrue("no source file under ${root.path}", files.isNotEmpty())

        val offenders = files
            .filter { it.name !in EXEMPT }
            .filter { implementsOrBinds(it.readText()) }
            .map { it.invariantSeparatorsPath }
        assertEquals("shipping source must not implement or bind CommitInvoice", emptyList<String>(), offenders)
    }

    private companion object {
        /** The file that declares the contract and the one that declares its optional binding. */
        val EXEMPT = setOf("CommitInvoice.kt", "CommitContractModule.kt")

        /** A class or object that lists the contract as a supertype; the constructor parentheses are skipped. */
        val IMPLEMENTATION = Regex(
            """\b(?:class|object)\s+\w+(?:<[^>]*>)?(?:\s*(?:private\s+|internal\s+)?(?:@\w+\s+)*(?:constructor\s*)?""" +
                """\((?:[^()]|\((?:[^()]|\([^()]*\))*\))*\))?\s*:\s*[^{=]*?\bCommitInvoice\b""",
        )

        /** An anonymous object that lists the contract as a supertype. */
        val ANONYMOUS = Regex("""\bobject\s*:\s*[^{=]*?\bCommitInvoice\b""")

        /** A SAM-constructor lambda: `CommitInvoice { ... }`. */
        val LAMBDA = Regex("""\bCommitInvoice\s*\{""")

        /** A provider or binding method whose declared return type is exactly the contract. */
        val BINDING = Regex("""@(?:Provides|Binds)\b[^{=]*?\)\s*:\s*CommitInvoice\b(?!\s*[?<])""")

        fun implementsOrBinds(source: String): Boolean =
            listOf(IMPLEMENTATION, ANONYMOUS, LAMBDA, BINDING).any { it.containsMatchIn(source) }
    }
}
