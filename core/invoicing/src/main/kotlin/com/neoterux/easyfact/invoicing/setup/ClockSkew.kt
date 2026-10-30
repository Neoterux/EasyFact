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

package com.neoterux.easyfact.invoicing.setup

import java.time.Duration
import java.time.Instant

/** Result of comparing the SRI server clock with the device clock (SETUP-16). */
sealed interface ClockState {

    /** The absolute difference is within the threshold. */
    data class Within(val skew: Duration) : ClockState

    /** The absolute difference is above the threshold. */
    data class Skewed(val skew: Duration) : ClockState
}

/** Placeholder for the red phase. */
object ClockSkew {

    const val THRESHOLD_SECONDS = 120L

    fun parseHttpDate(value: String?): Instant? = null

    fun classify(server: Instant, device: Instant): ClockState = ClockState.Within(Duration.ZERO)
}
