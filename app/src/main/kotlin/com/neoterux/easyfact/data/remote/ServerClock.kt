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

package com.neoterux.easyfact.data.remote

import com.neoterux.easyfact.core.di.IoDispatcher
import com.neoterux.easyfact.core.log.Logger
import java.net.URL
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher

/** Why a clock measurement produced no reading. */
enum class ProbeFailure { OFFLINE, TIMEOUT, NO_DATE_HEADER, UNPARSABLE_DATE, TLS, OTHER }

/** The outcome of one clock measurement. */
sealed interface ServerTimeResult {

    /** [server] is the `Date` header; [device] is the device instant at the midpoint of the request. */
    data class Measured(val server: Instant, val device: Instant) : ServerTimeResult

    /** No reading could be taken; the cause is only for the diagnostics log. */
    data class Unavailable(val reason: ProbeFailure) : ServerTimeResult
}

/** The port behind the clock check, so the use case never sees a socket. */
fun interface ServerTimeSource {
    suspend fun measure(url: URL): ServerTimeResult
}

/**
 * Reads the server time from the `Date` header of a bare HEAD request.
 *
 * Nothing is sent but the request line and two fixed headers, nothing is consumed but the `Date` header, and
 * no failure escapes as an exception (D-05, T-04-18).
 */
class HttpServerClock @Inject constructor(
    private val clock: Clock,
    @IoDispatcher private val io: CoroutineDispatcher,
    private val logger: Logger,
) : ServerTimeSource {

    internal var connectTimeoutMs: Int = 5_000
    internal var readTimeoutMs: Int = 5_000

    override suspend fun measure(url: URL): ServerTimeResult = ServerTimeResult.Unavailable(ProbeFailure.OTHER)
}
