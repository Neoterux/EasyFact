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
import com.neoterux.easyfact.invoicing.setup.ClockSkew
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.net.ssl.SSLException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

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

    override suspend fun measure(url: URL): ServerTimeResult = withContext(io) {
        val result = probe(url)
        if (result is ServerTimeResult.Unavailable) logger.info(TAG, "clock probe unavailable: ${result.reason}")
        result
    }

    private fun probe(url: URL): ServerTimeResult {
        var connection: HttpURLConnection? = null
        return try {
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                instanceFollowRedirects = false
                useCaches = false
                doOutput = false
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                // Replaces the platform default, which names the device model.
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "*/*")
            }
            val startInstant = clock.instant()
            val startNanos = System.nanoTime()
            // Reading the status line sends the request; any status is fine because only the Date header is used.
            connection.responseCode
            val elapsedNanos = System.nanoTime() - startNanos
            val device = startInstant.plusNanos(elapsedNanos / 2)
            val header = connection.getHeaderField("Date")
                ?: return ServerTimeResult.Unavailable(ProbeFailure.NO_DATE_HEADER)
            val server = ClockSkew.parseHttpDate(header)
                ?: return ServerTimeResult.Unavailable(ProbeFailure.UNPARSABLE_DATE)
            ServerTimeResult.Measured(server, device)
        } catch (_: UnknownHostException) {
            ServerTimeResult.Unavailable(ProbeFailure.OFFLINE)
        } catch (_: ConnectException) {
            ServerTimeResult.Unavailable(ProbeFailure.OFFLINE)
        } catch (_: SocketTimeoutException) {
            ServerTimeResult.Unavailable(ProbeFailure.TIMEOUT)
        } catch (_: SSLException) {
            ServerTimeResult.Unavailable(ProbeFailure.TLS)
        } catch (_: IOException) {
            ServerTimeResult.Unavailable(ProbeFailure.OTHER)
        } catch (_: RuntimeException) {
            ServerTimeResult.Unavailable(ProbeFailure.OTHER)
        } finally {
            connection?.disconnect()
        }
    }

    private companion object {
        const val TAG = "ClockProbe"
        const val USER_AGENT = "EasyFact"
    }
}
