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

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The certificate expiry tiers and the expired and not-yet-valid blocks (SETUP-09, SETUP-10), pinned on
 * both sides of every boundary. All instants are built in `America/Guayaquil`; the clock itself is UTC.
 */
class ExpiryReminderTest {

    private val expiryDate: LocalDate = LocalDate.of(2027, 3, 15)
    private val notAfter: Instant = guayaquil(expiryDate, LocalTime.NOON)
    private val notBefore: Instant = guayaquil(LocalDate.of(2026, 1, 1), LocalTime.MIDNIGHT)

    private fun guayaquil(date: LocalDate, time: LocalTime): Instant =
        LocalDateTime.of(date, time).atZone(ExpiryReminder.ZONE).toInstant()

    private fun clockAt(instant: Instant): Clock = Clock.fixed(instant, ZoneOffset.UTC)

    private fun daysBefore(days: Long): ExpiryState =
        ExpiryReminder.evaluate(
            notBefore,
            notAfter,
            clockAt(guayaquil(expiryDate.minusDays(days), LocalTime.of(9, 0))),
        )

    @Test
    fun moreThanSixtyDaysLeftHasNoTier() {
        assertEquals(ExpiryState.Valid(61, null), daysBefore(61))
    }

    @Test
    fun sixtyAndThirtyOneDaysLeftAreTierSixty() {
        assertEquals(ExpiryState.Valid(60, 60), daysBefore(60))
        assertEquals(ExpiryState.Valid(31, 60), daysBefore(31))
    }

    @Test
    fun thirtyAndFifteenDaysLeftAreTierThirty() {
        assertEquals(ExpiryState.Valid(30, 30), daysBefore(30))
        assertEquals(ExpiryState.Valid(15, 30), daysBefore(15))
    }

    @Test
    fun fourteenAndEightDaysLeftAreTierFourteen() {
        assertEquals(ExpiryState.Valid(14, 14), daysBefore(14))
        assertEquals(ExpiryState.Valid(8, 14), daysBefore(8))
    }

    @Test
    fun sevenAndOneDaysLeftAreTierSeven() {
        assertEquals(ExpiryState.Valid(7, 7), daysBefore(7))
        assertEquals(ExpiryState.Valid(1, 7), daysBefore(1))
    }

    @Test
    fun theLastSecondBeforeNotAfterIsStillValidWithZeroDaysLeft() {
        val lastSecond = notAfter.minusSeconds(1)

        assertEquals(ExpiryState.Valid(0, 7), ExpiryReminder.evaluate(notBefore, notAfter, clockAt(lastSecond)))
    }

    @Test
    fun theNotAfterInstantItselfIsExpired() {
        assertEquals(ExpiryState.Expired, ExpiryReminder.evaluate(notBefore, notAfter, clockAt(notAfter)))
    }

    @Test
    fun oneSecondAfterNotAfterIsExpired() {
        assertEquals(
            ExpiryState.Expired,
            ExpiryReminder.evaluate(notBefore, notAfter, clockAt(notAfter.plusSeconds(1))),
        )
    }

    @Test
    fun notBeforeOneSecondAfterNowIsNotYetValid() {
        val now = notBefore.plus(java.time.Duration.ofDays(30))

        assertEquals(
            ExpiryState.NotYetValid,
            ExpiryReminder.evaluate(now.plusSeconds(1), notAfter, clockAt(now)),
        )
    }

    @Test
    fun notBeforeEqualToNowIsValid() {
        val now = notBefore.plus(java.time.Duration.ofDays(30))

        assertTrue(ExpiryReminder.evaluate(now, notAfter, clockAt(now)) is ExpiryState.Valid)
    }

    @Test
    fun daysAreCountedAgainstTheGuayaquilDateNotTheUtcDate() {
        // 03:00 UTC on 16 March is 22:00 on 15 March in Guayaquil (UTC-5), no daylight saving.
        val lateNotAfter = Instant.parse("2027-03-16T03:00:00Z")
        val morning = guayaquil(LocalDate.of(2027, 3, 14), LocalTime.of(9, 0))

        // Guayaquil dates: 14 March to 15 March is one day; the UTC dates (14 to 16 March) would say two.
        assertEquals(
            ExpiryState.Valid(1, 7),
            ExpiryReminder.evaluate(notBefore, lateNotAfter, clockAt(morning)),
        )
    }
}
