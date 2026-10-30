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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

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

/**
 * The counter the app is working with: the active environment, a factura (`01`) and the saved issuer's
 * establishment and emission point (D-21).
 *
 * Changing the establishment or the emission point on the issuer form selects another counter; the one left behind
 * is kept untouched in storage. While no valid issuer is saved there is no counter, because its codes are unknown.
 */
@Singleton
class ActiveCounter @Inject constructor(
    environments: EnvironmentRepository,
    issuer: IssuerRepository,
) {

    /** The active counter's key as the environment or the issuer changes, or `null` without a valid issuer. */
    val key: Flow<CounterKey?> = combine(environments.activeEnvironment, issuer.observeProfile()) { environment, profile ->
        profile?.let { CounterKey(environment, CounterKey.FACTURA, it.establishment, it.emissionPoint) }
    }.distinctUntilChanged()

    /** The active counter together with what [setup] holds for it, re-emitted whenever either changes. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(setup: CounterSetup): Flow<ActiveCounterState> = key.flatMapLatest { active ->
        if (active == null) {
            flowOf(ActiveCounterState.NoIssuer)
        } else {
            setup.observe(active).map { snapshot ->
                if (snapshot == null) {
                    ActiveCounterState.NotConfigured(active)
                } else {
                    ActiveCounterState.Configured(active, snapshot)
                }
            }
        }
    }
}
