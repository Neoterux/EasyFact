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

package com.neoterux.easyfact.feature.setup

import com.neoterux.easyfact.core.log.LogSink
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.data.remote.HttpServerClock
import com.neoterux.easyfact.data.remote.LoopbackResponder
import com.neoterux.easyfact.data.remote.ServerTimeSource
import com.neoterux.easyfact.data.remote.SriProbeHosts
import com.neoterux.easyfact.feature.setup.domain.ClockCheck
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.CertificateReadiness
import com.neoterux.easyfact.invoicing.setup.ClockReadiness
import com.neoterux.easyfact.invoicing.setup.CounterHealth
import com.neoterux.easyfact.invoicing.setup.CounterReadiness
import com.neoterux.easyfact.invoicing.setup.IssuerReadiness
import com.neoterux.easyfact.invoicing.setup.ItemState
import com.neoterux.easyfact.invoicing.setup.ReadinessInputs
import com.neoterux.easyfact.invoicing.setup.ReadinessItem
import com.neoterux.easyfact.invoicing.setup.ReadinessItemId
import com.neoterux.easyfact.invoicing.setup.ReadinessEvaluator
import com.neoterux.easyfact.invoicing.setup.ReadinessReason
import com.neoterux.easyfact.invoicing.setup.SelfDeclaredItem
import java.net.URL
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tracer: the active environment selects the probe address, a bare HEAD reads the `Date` header at the request
 * midpoint, and the reading is classified by the readiness evaluator (D-05, D-06).
 *
 * The HTTP leg is a local loopback responder. The source handed to [ClockCheck] records the address it was given
 * and then measures the loopback URL instead, so the real address is never opened.
 */
class ClockCheckTracerTest {

    private val responders = mutableListOf<LoopbackResponder>()

    @After
    fun stop() = responders.forEach { it.close() }

    private fun responder(raw: String) = LoopbackResponder.canned(raw).also { responders += it }

    private fun logger() = Logger(LogSink { _, _, _ -> })

    private fun clockCheckAt(deviceNow: String, responder: LoopbackResponder, offered: MutableList<URL>): ClockCheck {
        val device = Clock.fixed(Instant.parse(deviceNow), ZoneOffset.UTC)
        val real = HttpServerClock(device, Dispatchers.IO, logger())
        val source = ServerTimeSource { url ->
            offered += url
            real.measure(responder.url("/comprobantes-electronicos-ws/"))
        }
        return ClockCheck(flowOf(Environment.TEST), source)
    }

    private fun evaluate(clock: ClockReadiness, now: Instant): ReadinessItem {
        val inputs = ReadinessInputs(
            issuer = IssuerReadiness.Valid,
            certificate = CertificateReadiness.Present(
                notBefore = now.minusSeconds(86_400L * 365),
                notAfter = now.plusSeconds(86_400L * 365),
                rucMatches = true,
            ),
            activeCounter = CounterReadiness.Configured(CounterHealth.OK),
            environment = Environment.TEST,
            clock = clock,
            ticked = SelfDeclaredItem.entries.toSet(),
        )
        val report = ReadinessEvaluator.evaluate(inputs, Clock.fixed(now, ZoneOffset.UTC))
        return report.items.single { it.id == ReadinessItemId.CLOCK }
    }

    private val answer = LoopbackResponder.response("404 Not Found", "Date: Thu, 29 Oct 2026 19:29:08 GMT")

    @Test
    fun aDeviceTwoMinutesAndAHalfAheadIsAWarningWithTheMagnitudeOfTheSkew() = runTest {
        val server = responder(answer)
        val offered = mutableListOf<URL>()
        val check = clockCheckAt("2026-10-29T19:31:30Z", server, offered)

        val reading = check.check()

        assertTrue("expected a measurement, got $reading", reading is ClockReadiness.Measured)
        reading as ClockReadiness.Measured
        assertEquals(Instant.parse("2026-10-29T19:29:08Z"), reading.server)
        val item = evaluate(reading, Instant.parse("2026-10-29T19:31:30Z"))
        assertEquals(ItemState.WARN, item.state)
        assertEquals(ReadinessReason.CLOCK_SKEWED, item.reason)
        assertEquals(142L, item.skewSeconds)
        assertEquals(reading, check.last.value)
    }

    @Test
    fun aDeviceWithinTheThresholdPasses() = runTest {
        val server = responder(answer)
        val check = clockCheckAt("2026-10-29T19:30:00Z", server, mutableListOf())

        val item = evaluate(check.check(), Instant.parse("2026-10-29T19:30:00Z"))

        assertEquals(ItemState.PASS, item.state)
        assertEquals(ReadinessReason.OK, item.reason)
    }

    @Test
    fun theProbeIsOneBareHeadToTheTestAddressAndTheRealAddressIsNeverOpened() = runTest {
        val server = responder(answer)
        val offered = mutableListOf<URL>()

        clockCheckAt("2026-10-29T19:30:00Z", server, offered).check()

        assertEquals(listOf(URL(SriProbeHosts.TEST_PROBE_URL)), offered)
        val seen = server.requests.single()
        assertEquals("HEAD /comprobantes-electronicos-ws/ HTTP/1.1", seen.requestLine)
        assertEquals(0, seen.extraBytes)
        assertNull(seen.header("Authorization"))
    }
}
