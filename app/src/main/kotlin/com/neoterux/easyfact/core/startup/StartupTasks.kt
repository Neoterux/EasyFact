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
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.CompletableJob

/** Placeholder: compiles and starts nothing. */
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
    ) : this({ consistency.run() }, { vault.sweepOrphans() }, scope, io, logger)

    fun launch(): Job = kotlinx.coroutines.Job().also { (it as CompletableJob).complete() }
}
