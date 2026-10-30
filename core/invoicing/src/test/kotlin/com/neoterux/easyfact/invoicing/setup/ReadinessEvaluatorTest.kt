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
import java.time.LocalTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every D-02 readiness row: which ones block, which ones warn, the fixed order they come in, and the
 * adjacency of the hard certificate row and the soft expiry row (SETUP-15). Each test copies the ready
 * inputs and changes one fact, so a failure names one condition.
 */
class ReadinessEvaluatorTest {

    private val now: Instant = Instant.parse("2026-10-29T19:34:08Z")
    private val clock: Clock = Clock.fixed(now, ZoneOffset.UTC)

    private val fixedOrder: List<ReadinessItemId> =
        listOf(
            ReadinessItemId.ISSUER,
            ReadinessItemId.CERTIFICATE,
            ReadinessItemId.CERTIFICATE_RUC,
            ReadinessItemId.CERTIFICATE_EXPIRY,
            ReadinessItemId.SEQUENTIAL,
            ReadinessItemId.SEQUENTIAL_GAP,
            ReadinessItemId.ENVIRONMENT,
            ReadinessItemId.CLOCK,
        ) + SelfDeclaredItem.entries.map { ReadinessItemId.SELF_DECLARED }

    private fun certificate(daysLeft: Long = 200, rucMatches: Boolean? = true) =
        CertificateReadiness.Present(
            notBefore = now.minus(Duration.ofDays(10)),
            notAfter = now.plus(Duration.ofDays(daysLeft)),
            rucMatches = rucMatches,
        )

    private fun ready() = ReadinessInputs(
        issuer = IssuerReadiness.Valid,
        certificate = certificate(),
        activeCounter = CounterReadiness.Configured(CounterHealth.OK),
        environment = Environment.TEST,
        clock = ClockReadiness.Measured(now.plusSeconds(30), now),
        ticked = SelfDeclaredItem.entries.toSet(),
    )

    private fun evaluate(inputs: ReadinessInputs): ReadinessReport = ReadinessEvaluator.evaluate(inputs, clock)

    private fun ReadinessReport.row(id: ReadinessItemId): ReadinessItem = items.first { it.id == id }

    private fun assertBlocks(inputs: ReadinessInputs, id: ReadinessItemId, reason: ReadinessReason) {
        val report = evaluate(inputs)
        val row = report.row(id)
        assertFalse(report.canIssue)
        assertEquals(Severity.HARD, row.severity)
        assertEquals(reason, row.reason)
        assertTrue(row.state == ItemState.FAIL || row.state == ItemState.NOT_CHECKED)
    }

    private fun assertWarnsOnly(inputs: ReadinessInputs, id: ReadinessItemId, state: ItemState) {
        val report = evaluate(inputs)
        assertTrue(report.canIssue)
        assertEquals(Severity.SOFT, report.row(id).severity)
        assertEquals(state, report.row(id).state)
    }

    // HARD rows

    @Test
    fun anInvalidIssuerBlocks() {
        val invalid = IssuerReadiness.Invalid(listOf(IssuerFieldError.Required(IssuerField.RUC)))

        assertBlocks(ready().copy(issuer = invalid), ReadinessItemId.ISSUER, ReadinessReason.ISSUER_INVALID)
    }

    @Test
    fun anUnconfiguredIssuerBlocks() {
        assertBlocks(
            ready().copy(issuer = IssuerReadiness.NotConfigured),
            ReadinessItemId.ISSUER,
            ReadinessReason.ISSUER_NOT_CONFIGURED,
        )
    }

    @Test
    fun anAbsentCertificateBlocks() {
        assertBlocks(
            ready().copy(certificate = CertificateReadiness.Absent),
            ReadinessItemId.CERTIFICATE,
            ReadinessReason.CERTIFICATE_ABSENT,
        )
    }

    @Test
    fun aKeyNeedingPasswordReentryBlocks() {
        assertBlocks(
            ready().copy(certificate = CertificateReadiness.NeedsPasswordReentry),
            ReadinessItemId.CERTIFICATE,
            ReadinessReason.CERTIFICATE_NEEDS_PASSWORD,
        )
    }

    @Test
    fun anExpiredCertificateBlocks() {
        val expired = CertificateReadiness.Present(now.minus(Duration.ofDays(400)), now.minusSeconds(1), true)

        assertBlocks(
            ready().copy(certificate = expired),
            ReadinessItemId.CERTIFICATE,
            ReadinessReason.CERTIFICATE_EXPIRED,
        )
    }

    @Test
    fun aCertificateNotYetValidBlocks() {
        val future = CertificateReadiness.Present(now.plusSeconds(1), now.plus(Duration.ofDays(365)), true)

        assertBlocks(
            ready().copy(certificate = future),
            ReadinessItemId.CERTIFICATE,
            ReadinessReason.CERTIFICATE_NOT_YET_VALID,
        )
    }

    @Test
    fun aCertificateRucMismatchBlocks() {
        assertBlocks(
            ready().copy(certificate = certificate(rucMatches = false)),
            ReadinessItemId.CERTIFICATE_RUC,
            ReadinessReason.CERTIFICATE_RUC_MISMATCH,
        )
    }

    @Test
    fun aCertificateRucNotYetComparableBlocksAsNotChecked() {
        val inputs = ready().copy(certificate = certificate(rucMatches = null))

        assertBlocks(inputs, ReadinessItemId.CERTIFICATE_RUC, ReadinessReason.CERTIFICATE_RUC_NEEDS_ISSUER)
        assertEquals(ItemState.NOT_CHECKED, evaluate(inputs).row(ReadinessItemId.CERTIFICATE_RUC).state)
    }

    @Test
    fun anUnconfiguredCounterBlocks() {
        assertBlocks(
            ready().copy(activeCounter = CounterReadiness.NotConfigured),
            ReadinessItemId.SEQUENTIAL,
            ReadinessReason.SEQUENTIAL_NOT_CONFIGURED,
        )
    }

    @Test
    fun aCounterInDiscrepancyBlocks() {
        assertBlocks(
            ready().copy(activeCounter = CounterReadiness.Configured(CounterHealth.DISCREPANCY)),
            ReadinessItemId.SEQUENTIAL,
            ReadinessReason.SEQUENTIAL_DISCREPANCY,
        )
    }

    @Test
    fun anExhaustedCounterBlocks() {
        assertBlocks(
            ready().copy(activeCounter = CounterReadiness.Configured(CounterHealth.EXHAUSTED)),
            ReadinessItemId.SEQUENTIAL,
            ReadinessReason.SEQUENTIAL_EXHAUSTED,
        )
    }

    // SOFT rows

    @Test
    fun anUncheckedClockOnlyWarns() {
        assertWarnsOnly(ready().copy(clock = ClockReadiness.NotChecked), ReadinessItemId.CLOCK, ItemState.NOT_CHECKED)
    }

    @Test
    fun aSkewedClockOnlyWarns() {
        val skewed = ClockReadiness.Measured(now.plusSeconds(121), now)

        assertWarnsOnly(ready().copy(clock = skewed), ReadinessItemId.CLOCK, ItemState.WARN)
        assertEquals(121L, evaluate(ready().copy(clock = skewed)).row(ReadinessItemId.CLOCK).skewSeconds)
    }

    @Test
    fun anUntickedSelfDeclaredItemOnlyWarns() {
        val inputs = ready().copy(ticked = SelfDeclaredItem.entries.toSet() - SelfDeclaredItem.RUC_ACTIVE)
        val report = evaluate(inputs)

        assertTrue(report.canIssue)
        val warned = report.items.filter { it.id == ReadinessItemId.SELF_DECLARED && it.state == ItemState.WARN }
        assertEquals(listOf(SelfDeclaredItem.RUC_ACTIVE), warned.map { it.selfDeclared })
        assertEquals(ReadinessReason.SELF_DECLARED_UNTICKED, warned.single().reason)
    }

    @Test
    fun aCertificateExpiringInFortyFiveDaysOnlyWarns() {
        val inputs = ready().copy(certificate = certificate(daysLeft = 45))

        assertWarnsOnly(inputs, ReadinessItemId.CERTIFICATE_EXPIRY, ItemState.WARN)
        val row = evaluate(inputs).row(ReadinessItemId.CERTIFICATE_EXPIRY)
        assertEquals(ReadinessReason.CERTIFICATE_EXPIRING, row.reason)
        assertEquals(60, row.reminderTier)
    }

    @Test
    fun anUnacknowledgedCounterGapOnlyWarns() {
        val inputs = ready().copy(activeCounter = CounterReadiness.Configured(CounterHealth.GAP))

        assertWarnsOnly(inputs, ReadinessItemId.SEQUENTIAL_GAP, ItemState.WARN)
        assertEquals(ReadinessReason.SEQUENTIAL_GAP, evaluate(inputs).row(ReadinessItemId.SEQUENTIAL_GAP).reason)
        assertEquals(ItemState.PASS, evaluate(inputs).row(ReadinessItemId.SEQUENTIAL).state)
    }

    @Test
    fun theProductionEnvironmentIsInformationalAndDoesNotBlock() {
        val report = evaluate(ready().copy(environment = Environment.PRODUCTION))

        assertTrue(report.canIssue)
        assertEquals(ReadinessReason.ENVIRONMENT_PRODUCTION, report.row(ReadinessItemId.ENVIRONMENT).reason)
        assertEquals(ItemState.PASS, report.row(ReadinessItemId.ENVIRONMENT).state)
    }

    // Order

    @Test
    fun rowsComeInOneFixedOrderForVeryDifferentInputs() {
        val fresh = ReadinessInputs(
            issuer = IssuerReadiness.NotConfigured,
            certificate = CertificateReadiness.Absent,
            activeCounter = CounterReadiness.IssuerRequired,
            environment = Environment.PRODUCTION,
            clock = ClockReadiness.NotChecked,
            ticked = emptySet(),
        )
        val broken = ready().copy(
            issuer = IssuerReadiness.Invalid(listOf(IssuerFieldError.Required(IssuerField.LEGAL_NAME))),
            certificate = CertificateReadiness.NeedsPasswordReentry,
            activeCounter = CounterReadiness.Configured(CounterHealth.DISCREPANCY),
            clock = ClockReadiness.Measured(now.minusSeconds(900), now),
            ticked = setOf(SelfDeclaredItem.RUC_ACTIVE),
        )

        for (inputs in listOf(ready(), fresh, broken)) {
            assertEquals(fixedOrder, evaluate(inputs).items.map { it.id })
        }
    }

    @Test
    fun selfDeclaredRowsFollowTheEnumOrder() {
        val rows = evaluate(ready()).items.filter { it.id == ReadinessItemId.SELF_DECLARED }

        assertEquals(SelfDeclaredItem.entries.toList(), rows.map { it.selfDeclared })
    }

    // Adjacency of the hard certificate row and the soft expiry row

    @Test
    fun atTheNotAfterInstantTheCertificateFailsAndTheExpiryRowNoLongerApplies() {
        val atInstant = CertificateReadiness.Present(now.minus(Duration.ofDays(400)), now, true)
        val report = evaluate(ready().copy(certificate = atInstant))

        assertEquals(ItemState.FAIL, report.row(ReadinessItemId.CERTIFICATE).state)
        assertEquals(ReadinessReason.CERTIFICATE_EXPIRED, report.row(ReadinessItemId.CERTIFICATE).reason)
        assertEquals(ItemState.PASS, report.row(ReadinessItemId.CERTIFICATE_EXPIRY).state)
        assertFalse(report.canIssue)
    }

    @Test
    fun atSixtyCalendarDaysLeftTheCertificatePassesAndTheExpiryRowWarnsWithTierSixty() {
        val sixtyDays = now.atZone(ExpiryReminder.ZONE).toLocalDate().plusDays(60)
        val notAfter = sixtyDays.atTime(LocalTime.of(20, 0)).atZone(ExpiryReminder.ZONE).toInstant()
        val cert = CertificateReadiness.Present(now.minus(Duration.ofDays(10)), notAfter, true)
        val report = evaluate(ready().copy(certificate = cert))

        assertEquals(ItemState.PASS, report.row(ReadinessItemId.CERTIFICATE).state)
        val expiry = report.row(ReadinessItemId.CERTIFICATE_EXPIRY)
        assertEquals(ItemState.WARN, expiry.state)
        assertEquals(60, expiry.reminderTier)
        assertEquals(60L, expiry.daysLeft)
        assertTrue(report.canIssue)
    }

    @Test
    fun atSixtyOneCalendarDaysLeftTheExpiryRowPasses() {
        val day = now.atZone(ExpiryReminder.ZONE).toLocalDate().plusDays(61)
        val notAfter = day.atTime(LocalTime.of(20, 0)).atZone(ExpiryReminder.ZONE).toInstant()
        val cert = CertificateReadiness.Present(now.minus(Duration.ofDays(10)), notAfter, true)

        assertEquals(
            ItemState.PASS,
            evaluate(ready().copy(certificate = cert)).row(ReadinessItemId.CERTIFICATE_EXPIRY).state,
        )
    }

    // Self-declared items never decide

    @Test
    fun tickingEverySelfDeclaredItemOnFreshInputsStillCannotIssue() {
        val fresh = ReadinessInputs(
            issuer = IssuerReadiness.NotConfigured,
            certificate = CertificateReadiness.Absent,
            activeCounter = CounterReadiness.IssuerRequired,
            environment = Environment.TEST,
            clock = ClockReadiness.NotChecked,
            ticked = SelfDeclaredItem.entries.toSet(),
        )

        assertFalse(evaluate(fresh).canIssue)
    }

    @Test
    fun untickingEverySelfDeclaredItemOnReadyInputsCanStillIssue() {
        assertTrue(evaluate(ready().copy(ticked = emptySet())).canIssue)
    }

    @Test
    fun aFreshInstallFailsEveryHardRow() {
        val fresh = ReadinessInputs(
            issuer = IssuerReadiness.NotConfigured,
            certificate = CertificateReadiness.Absent,
            activeCounter = CounterReadiness.IssuerRequired,
            environment = Environment.TEST,
            clock = ClockReadiness.NotChecked,
            ticked = emptySet(),
        )
        val hard = evaluate(fresh).items.filter { it.severity == Severity.HARD }

        assertEquals(4, hard.size)
        assertTrue(hard.none { it.state == ItemState.PASS })
        assertEquals(
            ReadinessReason.SEQUENTIAL_NEEDS_ISSUER,
            evaluate(fresh).row(ReadinessItemId.SEQUENTIAL).reason,
        )
    }
}
