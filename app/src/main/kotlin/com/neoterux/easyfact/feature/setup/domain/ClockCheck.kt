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

package com.neoterux.easyfact.feature.setup.domain

import com.neoterux.easyfact.data.remote.ServerTimeResult
import com.neoterux.easyfact.data.remote.ServerTimeSource
import com.neoterux.easyfact.data.remote.SriProbeHosts
import com.neoterux.easyfact.data.repository.EnvironmentRepository
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.ClockReadiness
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/**
 * The device-clock check against SRI time (SETUP-16, D-05, D-06).
 *
 * A headless use case: the setup hub shows [last] and Phase 6 calls [check] before signing, so both read the
 * same verdict. A reading that cannot be taken is [ClockReadiness.NotChecked], a soft warning that never
 * blocks issuing.
 *
 * The primary constructor takes the environment flow itself so a test can drive it; Hilt uses the secondary one.
 */
@Singleton
class ClockCheck internal constructor(
    private val activeEnvironment: Flow<Environment>,
    private val source: ServerTimeSource,
) {

    @Inject
    constructor(environments: EnvironmentRepository, source: ServerTimeSource) : this(
        environments.activeEnvironment,
        source,
    )

    private val lastReading = MutableStateFlow<ClockReadiness>(ClockReadiness.NotChecked)

    /** The most recent reading; [ClockReadiness.NotChecked] until [check] has produced one. */
    val last: StateFlow<ClockReadiness> = lastReading

    /** Measures now and publishes the reading. */
    suspend fun check(): ClockReadiness {
        val url = SriProbeHosts.probeUrl(activeEnvironment.first())
        val reading = if (url == null) {
            ClockReadiness.NotChecked
        } else {
            when (val result = source.measure(url)) {
                is ServerTimeResult.Measured -> ClockReadiness.Measured(result.server, result.device)
                is ServerTimeResult.Unavailable -> ClockReadiness.NotChecked
            }
        }
        lastReading.value = reading
        return reading
    }
}
