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
import com.neoterux.easyfact.invoicing.identification.IdentificationValidator
import com.neoterux.easyfact.invoicing.identification.IdentificationVerdict
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.inject.Inject
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * The single implementation of [RucLookup]: one GET over the platform `HttpURLConnection` (D-16, D-28).
 *
 * It sends nothing unless the argument is exactly 13 ASCII digits that pass the local check digit, so the
 * query cannot be injected and a typo never leaves the device (T-05-13). Redirects are not followed and every
 * 3xx is a failure; a TLS failure is a failure and is never retried in clear text (T-05-12). No failure
 * escapes as an exception. The only log line is constant text plus the failure name: never the RUC, the body
 * or a value read from it (T-05-14).
 */
class HttpRucLookup @Inject constructor(
    @IoDispatcher private val io: CoroutineDispatcher,
    private val logger: Logger,
) : RucLookup {

    internal var endpoint: String = LOOKUP_ENDPOINT
    internal var connectTimeoutMs: Int = 5_000
    internal var readTimeoutMs: Int = 8_000

    override suspend fun lookup(ruc: String): LookupResult {
        if (!isSendable(ruc)) return LookupResult.NotSent
        val result = withContext(io) { fetch(ruc) }
        if (result is LookupResult.Failed) logger.info(TAG, "ruc lookup failed: ${result.reason}")
        return result
    }

    private fun isSendable(ruc: String): Boolean =
        ruc.length == RUC_LENGTH && ruc.all { it in '0'..'9' } &&
            IdentificationValidator.validate("04", ruc) == IdentificationVerdict.Valid

    private fun fetch(ruc: String): LookupResult {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(endpoint + ruc).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                useCaches = false
                doOutput = false
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                // Replaces the platform default, which names the device model.
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
            }
            when (connection.responseCode) {
                HttpURLConnection.HTTP_OK ->
                    RucLookupParser.parse(connection.inputStream.use(::readBounded), ruc)
                HttpURLConnection.HTTP_NOT_FOUND -> failed(LookupFailure.NOT_FOUND)
                in SERVER_ERRORS -> failed(LookupFailure.NO_ANSWER)
                else -> failed(LookupFailure.UNEXPECTED_BODY)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: UnknownHostException) {
            failed(LookupFailure.OFFLINE)
        } catch (_: ConnectException) {
            failed(LookupFailure.OFFLINE)
        } catch (_: SocketTimeoutException) {
            failed(LookupFailure.NO_ANSWER)
        } catch (_: SSLException) {
            failed(LookupFailure.UNEXPECTED_BODY)
        } catch (_: IOException) {
            failed(LookupFailure.NO_ANSWER)
        } catch (_: RuntimeException) {
            failed(LookupFailure.UNEXPECTED_BODY)
        } finally {
            connection?.disconnect()
        }
    }

    /** Reads at most one byte more than the cap, so the parser can tell "at the cap" from "over it". */
    private fun readBounded(stream: InputStream): ByteArray {
        val limit = RucLookupParser.MAX_BODY_BYTES + 1
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_BYTES)
        while (out.size() < limit) {
            val read = stream.read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (read < 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun failed(reason: LookupFailure): LookupResult = LookupResult.Failed(reason)

    companion object {
        /** One literal, so the release-dex host scan sees it. The `?&` is verbatim from the documented URL. */
        const val LOOKUP_ENDPOINT =
            "https://srienlinea.sri.gob.ec/sri-catastro-sujeto-servicio-internet/rest/ConsolidadoContribuyente/obtenerPorNumerosRuc?&ruc="

        private const val TAG = "RucLookup"
        private const val USER_AGENT = "EasyFact"
        private const val RUC_LENGTH = 13
        private const val BUFFER_BYTES = 8 * 1024
        private val SERVER_ERRORS = 500..599
    }
}
