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
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/** Result of comparing the SRI server clock with the device clock (SETUP-16). */
sealed interface ClockState {

    /** The signed difference, server minus device. */
    val skew: Duration

    /** The absolute difference is within [ClockSkew.THRESHOLD_SECONDS]. */
    data class Within(override val skew: Duration) : ClockState

    /** The absolute difference is above [ClockSkew.THRESHOLD_SECONDS]. */
    data class Skewed(override val skew: Duration) : ClockState
}

/**
 * Device clock against the SRI server's HTTP `Date` header (D-05, D-06, SETUP-16).
 *
 * The header is only a convenience reading: a missing or unparsable value yields `null` here and the
 * readiness row degrades to NOT_CHECKED; it can neither block nor unblock issuing (threat T-04-12).
 */
object ClockSkew {

    /** D-06: a difference strictly greater than two minutes, in either direction, is skewed. */
    const val THRESHOLD_SECONDS = 120L

    private val THRESHOLD: Duration = Duration.ofSeconds(THRESHOLD_SECONDS)

    /** Reads an RFC 1123 date such as `Thu, 29 Oct 2026 19:29:08 GMT`, or `null` when absent or unreadable. */
    fun parseHttpDate(value: String?): Instant? {
        if (value.isNullOrBlank()) return null
        return try {
            DateTimeFormatter.RFC_1123_DATE_TIME.parse(value.trim(), Instant::from)
        } catch (_: DateTimeParseException) {
            null
        }
    }

    /** Classifies the signed difference `server - device`; exactly [THRESHOLD_SECONDS] is still within. */
    fun classify(server: Instant, device: Instant): ClockState {
        val skew = Duration.between(device, server)
        // Duration.abs() is JDK 18+, absent from the portable subset.
        val magnitude = if (skew.isNegative) skew.negated() else skew
        return if (magnitude > THRESHOLD) ClockState.Skewed(skew) else ClockState.Within(skew)
    }
}
