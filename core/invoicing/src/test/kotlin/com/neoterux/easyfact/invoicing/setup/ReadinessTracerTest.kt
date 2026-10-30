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

import com.neoterux.easyfact.invoicing.mapping.Environment
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Phase 4 readiness tracer: raw setup facts (certificate window, counter health, an HTTP `Date` value,
 * ticks) go through [ExpiryReminder] and [ClockSkew] into [ReadinessEvaluator] and out as a report whose
 * [ReadinessReport.canIssue] is what Phase 6 reads (D-02).
 */
class ReadinessTracerTest {

    private val now: Instant = Instant.parse("2026-10-29T19:34:08Z")
    private val clock: Clock = Clock.fixed(now, ZoneOffset.UTC)

    private fun ready(clockReadiness: ClockReadiness = ClockReadiness.Measured(now.plusSeconds(30), now)) =
        ReadinessInputs(
            issuer = IssuerReadiness.Valid,
            certificate = CertificateReadiness.Present(
                notBefore = now.minus(Duration.ofDays(10)),
                notAfter = now.plus(Duration.ofDays(200)),
                rucMatches = true,
            ),
            activeCounter = CounterReadiness.Configured(CounterHealth.OK),
            environment = Environment.TEST,
            clock = clockReadiness,
            ticked = SelfDeclaredItem.entries.toSet(),
        )

    private fun fresh() = ReadinessInputs(
        issuer = IssuerReadiness.NotConfigured,
        certificate = CertificateReadiness.Absent,
        activeCounter = CounterReadiness.IssuerRequired,
        environment = Environment.TEST,
        clock = ClockReadiness.NotChecked,
        ticked = emptySet(),
    )

    private fun ReadinessReport.item(id: ReadinessItemId): ReadinessItem = items.first { it.id == id }

    @Test
    fun freshInstallCannotIssueAndFailsEveryHardRow() {
        val report = ReadinessEvaluator.evaluate(fresh(), clock)

        assertFalse(report.canIssue)
        assertEquals(ItemState.FAIL, report.item(ReadinessItemId.ISSUER).state)
        assertEquals(ItemState.FAIL, report.item(ReadinessItemId.CERTIFICATE).state)
        assertEquals(ItemState.FAIL, report.item(ReadinessItemId.SEQUENTIAL).state)
        assertEquals(ReadinessReason.SEQUENTIAL_NEEDS_ISSUER, report.item(ReadinessItemId.SEQUENTIAL).reason)
        assertEquals(ItemState.NOT_CHECKED, report.item(ReadinessItemId.CLOCK).state)
        val declared = report.items.filter { it.id == ReadinessItemId.SELF_DECLARED }
        assertEquals(SelfDeclaredItem.entries.size, declared.size)
        assertTrue(declared.all { it.state == ItemState.WARN })
    }

    @Test
    fun readyInputsCanIssueAndEveryRowPasses() {
        val report = ReadinessEvaluator.evaluate(ready(), clock)

        assertTrue(report.canIssue)
        assertTrue(report.items.joinToString { "${it.id}:${it.state}" }, report.items.all { it.state == ItemState.PASS })
        assertEquals(ReadinessItemId.entries.toSet(), report.items.map { it.id }.toSet())
    }

    @Test
    fun skewedServerDateWarnsWithoutBlocking() {
        val server = ClockSkew.parseHttpDate("Thu, 29 Oct 2026 19:29:08 GMT")
        assertNotNull(server)

        val report = ReadinessEvaluator.evaluate(ready(ClockReadiness.Measured(server!!, now)), clock)

        val clockRow = report.item(ReadinessItemId.CLOCK)
        assertEquals(ItemState.WARN, clockRow.state)
        assertEquals(ReadinessReason.CLOCK_SKEWED, clockRow.reason)
        assertEquals(300L, clockRow.skewSeconds)
        assertTrue(report.canIssue)
    }
}
