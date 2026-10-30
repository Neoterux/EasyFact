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

package com.neoterux.easyfact.core.startup

import com.neoterux.easyfact.core.di.ApplicationScope
import com.neoterux.easyfact.core.di.IoDispatcher
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.feature.sequentials.domain.CounterConsistency
import com.neoterux.easyfact.feature.vault.domain.CertificateVault
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The work the app does once at every start, in the background (REC-06, D-22, T-04-36, T-04-37).
 *
 * Two independent jobs run on the injected IO dispatcher and application scope, so [launch] returns at once and
 * nothing here touches the main thread:
 *
 * - the counter consistency check, which classifies every stored counter against its ledger and publishes the result
 *   for the setup hub (a counter behind its ledger blocks that counter only);
 * - the certificate vault's orphan sweep, which removes the files and Keystore aliases a crash left behind.
 *
 * Each job is caught on its own, so a failure in one is logged by kind and the other still runs; nothing escapes as
 * an uncaught exception that would end the process. The log line is a constant for the kind: the failure's own text
 * is never put in it, and the throwable is reduced by the logger to class names and frames.
 *
 * The primary constructor takes the two jobs as functions so the behaviour is proven without a real Keystore; Hilt
 * uses the secondary one.
 */
@Singleton
class StartupTasks internal constructor(
    private val counterCheck: suspend () -> Unit,
    private val vaultSweep: suspend () -> Unit,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val logger: Logger,
) {

    @Inject
    constructor(
        consistency: CounterConsistency,
        vault: CertificateVault,
        @ApplicationScope scope: CoroutineScope,
        @IoDispatcher io: CoroutineDispatcher,
        logger: Logger,
    ) : this(
        counterCheck = { consistency.run() },
        vaultSweep = { vault.sweepOrphans() },
        scope = scope,
        io = io,
        logger = logger,
    )

    /** Starts both jobs and returns at once; the returned job completes when both have finished. */
    fun launch(): Job = scope.launch(io) {
        launch { guarded(COUNTER_CHECK_FAILED, counterCheck) }
        launch { guarded(VAULT_SWEEP_FAILED, vaultSweep) }
    }

    private suspend fun guarded(failureMessage: String, task: suspend () -> Unit) {
        try {
            task()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            logger.error(TAG, failureMessage, failure)
        }
    }

    private companion object {
        const val TAG = "Startup"
        const val COUNTER_CHECK_FAILED = "startup counter consistency check failed"
        const val VAULT_SWEEP_FAILED = "startup certificate orphan sweep failed"
    }
}
