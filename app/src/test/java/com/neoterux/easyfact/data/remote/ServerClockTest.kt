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
import com.neoterux.easyfact.feature.setup.domain.ClockCheck
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.ClockReadiness
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every failure of the clock probe is a value, never an exception, and the request carries nothing but the
 * fixed bare HEAD (D-05, T-04-18). All traffic is on the loopback interface.
 */
class ServerClockTest {

    private val responders = mutableListOf<LoopbackResponder>()
    private val logged = CopyOnWriteArrayList<String>()
    private val deviceNow = Instant.parse("2026-10-29T19:30:00Z")
    private val dated = LoopbackResponder.response("200 OK", "Date: Thu, 29 Oct 2026 19:29:08 GMT")

    @After
    fun stop() = responders.forEach { it.close() }

    private fun responder(responder: LoopbackResponder) = responder.also { responders += it }

    private fun probe(readTimeoutMs: Int = 5_000) = HttpServerClock(
        Clock.fixed(deviceNow, ZoneOffset.UTC),
        Dispatchers.IO,
        Logger(LogSink { level, tag, message -> logged += "$level $tag $message" }),
    ).also { it.readTimeoutMs = readTimeoutMs }

    @Test
    fun aResponseWithoutADateHeaderIsUnavailableNoDateHeader() = runTest {
        val server = responder(LoopbackResponder.canned(LoopbackResponder.response("404 Not Found")))

        val result = probe().measure(server.url("/comprobantes-electronicos-ws/"))

        assertEquals(ServerTimeResult.Unavailable(ProbeFailure.NO_DATE_HEADER), result)
    }

    @Test
    fun aDateHeaderThatIsNotADateIsUnavailableUnparsableDate() = runTest {
        val server = responder(
            LoopbackResponder.canned(LoopbackResponder.response("200 OK", "Date: tomorrow")),
        )

        val result = probe().measure(server.url("/comprobantes-electronicos-ws/"))

        assertEquals(ServerTimeResult.Unavailable(ProbeFailure.UNPARSABLE_DATE), result)
    }

    @Test
    fun aRedirectIsNotFollowedAndItsDateHeaderIsStillRead() = runTest {
        val elsewhere = responder(LoopbackResponder.canned(dated))
        val target = elsewhere.url("/moved").toString()
        val server = responder(
            LoopbackResponder.canned(
                LoopbackResponder.response("302 Found", "Location: $target", "Date: Thu, 29 Oct 2026 19:29:08 GMT"),
            ),
        )

        val result = probe().measure(server.url("/comprobantes-electronicos-ws/"))

        assertTrue("expected a measurement, got $result", result is ServerTimeResult.Measured)
        assertEquals(Instant.parse("2026-10-29T19:29:08Z"), (result as ServerTimeResult.Measured).server)
        assertEquals(1, server.requests.size)
        assertEquals(0, elsewhere.requests.size)
    }

    @Test
    fun aServerThatAcceptsAndNeverAnswersIsUnavailableTimeout() = runTest {
        val server = responder(LoopbackResponder.silent())

        val result = probe(readTimeoutMs = 300).measure(server.url("/comprobantes-electronicos-ws/"))

        assertEquals(ServerTimeResult.Unavailable(ProbeFailure.TIMEOUT), result)
    }

    @Test
    fun aClosedPortIsUnavailableOffline() = runTest {
        val closedPort = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }

        val result = probe().measure(URL("http://127.0.0.1:$closedPort/comprobantes-electronicos-ws/"))

        assertEquals(ServerTimeResult.Unavailable(ProbeFailure.OFFLINE), result)
    }

    @Test
    fun aPlainServerAnsweringATlsHandshakeIsUnavailableTls() = runTest {
        val server = responder(LoopbackResponder.plainFirst(dated))

        val result = probe(readTimeoutMs = 2_000).measure(server.url("/comprobantes-electronicos-ws/", scheme = "https"))

        assertEquals(ServerTimeResult.Unavailable(ProbeFailure.TLS), result)
    }

    @Test
    fun theRequestIsABareHeadWithAFixedUserAgentAndNoBody() = runTest {
        val server = responder(LoopbackResponder.canned(dated))

        probe().measure(server.url("/comprobantes-electronicos-ws/"))

        val request = server.requests.single()
        assertEquals("HEAD /comprobantes-electronicos-ws/ HTTP/1.1", request.requestLine)
        assertEquals("EasyFact", request.header("User-Agent"))
        assertEquals("*/*", request.header("Accept"))
        assertTrue("a body length was declared", (request.header("Content-Length") ?: "0").toLong() == 0L)
        assertNull(request.header("Authorization"))
        assertNull(request.header("Cookie"))
        assertEquals(0, request.extraBytes)
    }

    @Test
    fun theDeviceInstantIsTheMidpointOfTheRequest() = runTest {
        val server = responder(LoopbackResponder.delayed(400, dated))

        val result = probe().measure(server.url("/comprobantes-electronicos-ws/"))

        val measured = result as ServerTimeResult.Measured
        val offset = Duration.between(deviceNow, measured.device)
        assertTrue("midpoint of a 400 ms request is at least 190 ms in, was $offset", offset >= Duration.ofMillis(190))
        assertTrue("midpoint was implausibly late: $offset", offset < Duration.ofSeconds(3))
    }

    @Test
    fun aFailureIsLoggedByKindWithoutTheAddress() = runTest {
        val server = responder(LoopbackResponder.canned(LoopbackResponder.response("404 Not Found")))

        probe().measure(server.url("/comprobantes-electronicos-ws/"))

        assertEquals(1, logged.size)
        assertTrue(logged.single(), logged.single().contains("NO_DATE_HEADER"))
        assertFalse(logged.single(), logged.single().contains("127.0.0.1"))
        assertFalse(logged.single(), logged.single().contains("comprobantes"))
    }

    @Test
    fun theTestEnvironmentHasTheMeasuredProbeAddress() {
        val url = SriProbeHosts.probeUrl(Environment.TEST)

        assertEquals("https", url?.protocol)
        assertEquals("celcer.sri.gob.ec", url?.host)
        assertEquals("/comprobantes-electronicos-ws/", url?.path)
    }

    @Test
    fun theProductionEnvironmentHasNoProbeAddress() {
        assertNull(SriProbeHosts.probeUrl(Environment.PRODUCTION))
    }

    @Test
    fun aProductionEnvironmentIsNotCheckedAndNeverCallsTheSource() = runTest {
        var calls = 0
        val check = ClockCheck(flowOf(Environment.PRODUCTION)) {
            calls++
            ServerTimeResult.Measured(deviceNow, deviceNow)
        }

        val reading = check.check()

        assertEquals(ClockReadiness.NotChecked, reading)
        assertEquals(0, calls)
        assertEquals(ClockReadiness.NotChecked, check.last.value)
    }

    @Test
    fun anUnavailableMeasurementIsNotCheckedAndReplacesAnEarlierReading() = runTest {
        var answer: ServerTimeResult = ServerTimeResult.Measured(deviceNow, deviceNow)
        val check = ClockCheck(flowOf(Environment.TEST)) { answer }

        assertEquals(ClockReadiness.Measured(deviceNow, deviceNow), check.check())
        answer = ServerTimeResult.Unavailable(ProbeFailure.OFFLINE)

        assertEquals(ClockReadiness.NotChecked, check.check())
        assertEquals(ClockReadiness.NotChecked, check.last.value)
    }
}
