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

import com.neoterux.easyfact.core.log.LogSink
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The lookup client against a loopback server only: a synthetic RUC goes out, a record or a plain failure
 * comes back, and nothing but a locally valid 13-digit RUC is ever sent (CUST-03, CUST-04, T-05-13, T-05-14).
 * No test names or contacts the live SRI host.
 */
class HttpRucLookupTest {

    private val responders = mutableListOf<LoopbackResponder>()
    private val logged = CopyOnWriteArrayList<String>()
    private val ruc = SyntheticIdNumbers.privateRuc(3)

    @After
    fun stop() = responders.forEach { it.close() }

    private fun responder(responder: LoopbackResponder) = responder.also { responders += it }

    private fun lookup(server: LoopbackResponder, readTimeoutMs: Int = 8_000) = HttpRucLookup(
        Dispatchers.IO,
        Logger(LogSink { level, tag, message -> logged += "$level $tag $message" }),
    ).also {
        it.endpoint = "http://127.0.0.1:${server.port}/lookup?&ruc="
        it.readTimeoutMs = readTimeoutMs
    }

    private fun json(body: String, status: String = "200 OK"): String {
        val bytes = body.toByteArray(Charsets.UTF_8)
        return "HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n" + body
    }

    private fun record(number: String) =
        """[{"numeroRuc":"$number","razonSocial":"TEST TAXPAYER S.A.","estadoContribuyenteRuc":"ACTIVO",""" +
            """"contribuyenteFantasma":"NO","transaccionesInexistente":"NO","categoria":null,""" +
            """"informacionFechasContribuyente":{"fechaCese":""}}]"""

    @Test
    fun aKnownRucComesBackAsATaxpayerRecord() = runTest {
        val server = responder(LoopbackResponder.canned(json(record(ruc))))

        val result = lookup(server).lookup(ruc)

        assertEquals(
            LookupResult.Found(RucRecord(ruc, "TEST TAXPAYER S.A.", "ACTIVO", "NO", "NO")),
            result,
        )
    }

    @Test
    fun theRequestIsAGetWithTheRucAfterTheLiteralQuestionMarkAmpersand() = runTest {
        val server = responder(LoopbackResponder.canned(json(record(ruc))))

        lookup(server).lookup(ruc)

        val request = server.requests.single()
        assertTrue(request.requestLine, request.requestLine.startsWith("GET /lookup?&ruc=$ruc "))
        assertEquals("EasyFact", request.header("User-Agent"))
    }

    @Test
    fun aValueThatIsNotAThirteenDigitRucIsNeverSent() = runTest {
        val server = responder(LoopbackResponder.canned(json(record(ruc))))
        val client = lookup(server)

        val tooShort = client.lookup("123")
        val wrongCheckDigit = client.lookup(SyntheticIdNumbers.withWrongCheckDigit(ruc, 9))

        assertEquals(LookupResult.NotSent, tooShort)
        assertEquals(LookupResult.NotSent, wrongCheckDigit)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun theRecordNeverShowsItsValuesInToString() {
        val text = RucRecord(ruc, "TEST TAXPAYER S.A.", "ACTIVO", "NO", "NO").toString()

        assertFalse(text, text.contains(ruc))
        assertFalse(text, text.contains("TEST TAXPAYER"))
    }
}
