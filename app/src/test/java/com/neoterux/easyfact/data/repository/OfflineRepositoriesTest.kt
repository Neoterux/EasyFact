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

package com.neoterux.easyfact.data.repository

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Source-scan gate for the offline guarantee (UI-C): the repositories behind drafts, review, templates, customers,
 * the worklist and the cutoff touch Room only. Of everything under the remote package, one plain data class is
 * allowed (the record the customer repository stores after a lookup); the lookup client, the HTTP stack and the
 * clock of the remote package are not, and neither is OkHttp.
 *
 * [violations] is a pure function over text, proven on synthetic sources in both directions; the real files are
 * then scanned and the draft repository is asserted to exist, so a moved file or a changed working directory
 * fails loudly instead of passing vacuously. Files in [repositories] that are not present yet are skipped. Gradle
 * runs `:app` unit tests with the module directory as the working directory, the same assumption
 * `ProductionHostAbsenceTest` makes.
 */
class OfflineRepositoriesTest {

    private val repositories = listOf(
        "DraftRepository.kt",
        "TemplateRepository.kt",
        "CustomerRepository.kt",
        "WorklistRepository.kt",
        "BillingCutoffRepository.kt",
    )

    @Test
    fun anImportFromTheRemotePackageIsReported() {
        val source = "package a\nimport com.neoterux.easyfact.data.remote.RucLookup\nimport java.time.Clock\n"
        assertEquals(listOf(2), violations(source))
    }

    @Test
    fun aWildcardOrAliasedRemoteImportIsReported() {
        val source = "import com.neoterux.easyfact.data.remote.*\n" +
            "import com.neoterux.easyfact.data.remote.HttpRucLookup as Client\n"
        assertEquals(listOf(1, 2), violations(source))
    }

    @Test
    fun aFullyQualifiedUseInCodeIsReported() {
        val source = "val a = 1\nval b = com.neoterux.easyfact.data.remote.ServerClock()\n"
        assertEquals(listOf(2), violations(source))
    }

    @Test
    fun anOkHttpImportIsReported() {
        assertEquals(listOf(1), violations("import okhttp3.OkHttpClient\n"))
    }

    @Test
    fun theAllowedDataRecordAndUnrelatedImportsAreNotReported() {
        val source = "import com.neoterux.easyfact.data.remote.RucRecord\n" +
            "import com.neoterux.easyfact.data.local.AppDatabase\n" +
            "import com.neoterux.easyfact.data.remoteness.Other\n"
        assertEquals(emptyList<Int>(), violations(source))
    }

    @Test
    fun theRealRepositoriesImportNothingThatReachesTheNetwork() {
        val root = File("src/main/kotlin/com/neoterux/easyfact/data/repository")
        assertTrue("not found relative to the :app module directory: ${root.path}", root.isDirectory)

        val present = repositories.map { File(root, it) }.filter { it.isFile }
        assertTrue("DraftRepository.kt must exist", present.any { it.name == "DraftRepository.kt" })
        val found = present.flatMap { file -> violations(file.readText()).map { "${file.name}:$it" } }

        assertEquals(emptyList<String>(), found)
    }

    private companion object {
        /** The only remote type a repository may name: a plain record with no behaviour. */
        val allowed = setOf("RucRecord")

        val remote = Regex("com\\.neoterux\\.easyfact\\.data\\.remote\\.([A-Za-z0-9_*]+)")
        val okhttp = Regex("\\bokhttp3\\b")

        /** The 1-based numbers of the lines of [source] that name the remote package or OkHttp. */
        fun violations(source: String): List<Int> = source.lineSequence().withIndex().filter { (_, line) ->
            okhttp.containsMatchIn(line) || remote.findAll(line).any { it.groupValues[1] !in allowed }
        }.map { it.index + 1 }.toList()
    }
}
