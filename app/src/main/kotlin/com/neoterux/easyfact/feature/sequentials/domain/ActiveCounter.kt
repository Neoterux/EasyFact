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

package com.neoterux.easyfact.feature.sequentials.domain

import com.neoterux.easyfact.data.repository.EnvironmentRepository
import com.neoterux.easyfact.data.repository.IssuerRepository
import com.neoterux.easyfact.invoicing.setup.CounterKey
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** The counter the user edits and the hub reports on, and what is known about it. */
sealed interface ActiveCounterState {

    /** The counter that applies, or `null` while no valid issuer is saved. */
    val key: CounterKey?

    /** What the counter holds, or `null` when it was never configured or there is no issuer. */
    val snapshot: CounterSnapshot?

    /** No valid issuer is saved, so no establishment or emission point is known. */
    data object NoIssuer : ActiveCounterState {
        override val key: CounterKey? = null
        override val snapshot: CounterSnapshot? = null
    }

    /** The counter for [key] was never configured. */
    data class NotConfigured(override val key: CounterKey) : ActiveCounterState {
        override val snapshot: CounterSnapshot? = null
    }

    /** The counter for [key] is configured and holds [snapshot]. */
    data class Configured(override val key: CounterKey, override val snapshot: CounterSnapshot) : ActiveCounterState
}

/** Placeholder; the real derivation lands with the green commit. */
@Singleton
class ActiveCounter @Inject constructor(
    @Suppress("unused") private val environments: EnvironmentRepository,
    @Suppress("unused") private val issuer: IssuerRepository,
) {
    val key: Flow<CounterKey?> = flowOf(null)

    fun observe(@Suppress("UNUSED_PARAMETER") setup: CounterSetup): Flow<ActiveCounterState> =
        flowOf(ActiveCounterState.NoIssuer)
}
