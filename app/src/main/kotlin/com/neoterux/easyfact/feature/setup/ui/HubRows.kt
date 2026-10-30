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

package com.neoterux.easyfact.feature.setup.ui

import com.neoterux.easyfact.feature.setup.domain.ReadinessSnapshot

/** Placeholder; the real mapping follows in the GREEN commit. */
internal object HubRows {

    /** The hub state for [snapshot]; [clockChecking] is true while the clock probe is running. */
    fun build(snapshot: ReadinessSnapshot, clockChecking: Boolean): SetupHubUiState =
        SetupHubUiState(environment = snapshot.environment)

    /** The skew in whole minutes, rounded to the nearest. */
    fun skewMinutes(seconds: Long): Long = 0L
}
