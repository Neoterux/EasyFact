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

package com.neoterux.easyfact.feature.certificate

import androidx.lifecycle.viewModelScope
import com.neoterux.easyfact.feature.certificate.domain.ImportReadError
import com.neoterux.easyfact.feature.certificate.domain.ImportSource
import com.neoterux.easyfact.feature.certificate.ui.CertificateViewModel
import com.neoterux.easyfact.feature.vault.VaultRig
import com.neoterux.easyfact.invoicing.result.Outcome
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/** An import source that answers with the bytes it was given and remembers which addresses it was asked for. */
class FakeImportSource(var result: Outcome<ByteArray, ImportReadError>) : ImportSource {

    val asked: MutableList<String> = CopyOnWriteArrayList()

    constructor(bytes: ByteArray) : this(Outcome.Ok(bytes))

    override suspend fun read(uri: String): Outcome<ByteArray, ImportReadError> {
        asked.add(uri)
        return result
    }
}

/** The address every test passes to the view model; the fake source ignores it. */
const val FAKE_URI: String = "content://example.invalid/certificate"

/**
 * A real in-memory database and vault (the plan 04-09 fakes behind its ports) with the view model under test on
 * top. [open] points the main dispatcher at an unconfined test one, as the view model's scope needs it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CertificateRig(
    source: FakeImportSource,
    secure: Boolean = true,
) {
    val vaultRig: VaultRig = VaultRig(security = com.neoterux.easyfact.feature.vault.FakeDeviceSecurity(secure))

    init {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    val viewModel = CertificateViewModel(vaultRig.vault, source, vaultRig.clock, vaultRig.pinPolicy)

    /**
     * Stops the state holder and waits for its work to finish before the database it reads is closed, then restores
     * the main dispatcher. Joining matters: a cancelled `withContext(Dispatchers.IO)` still resumes onto the main
     * dispatcher, and resetting Main before it does throws on a worker thread, which the next `runTest` in the same
     * JVM then reports as `UncaughtExceptionsBeforeTest`.
     */
    fun close() {
        runBlocking { viewModel.viewModelScope.coroutineContext.job.cancelAndJoin() }
        vaultRig.close()
        Dispatchers.resetMain()
    }
}
