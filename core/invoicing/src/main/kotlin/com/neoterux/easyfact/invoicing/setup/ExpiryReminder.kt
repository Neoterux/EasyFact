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
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** Expiry state of the signing certificate (SETUP-09, SETUP-10). */
sealed interface ExpiryState {

    /** The device instant is before the certificate's `notBefore`: the certificate cannot be used yet. */
    data object NotYetValid : ExpiryState

    /** The device instant is at or after `notAfter`: the certificate can no longer sign. */
    data object Expired : ExpiryState

    /**
     * The certificate is usable. [daysLeft] counts calendar days in Guayaquil; [reminderTier] is the
     * reminder band reached (60, 30, 14 or 7), `null` while more than 60 days remain.
     */
    data class Valid(val daysLeft: Long, val reminderTier: Int?) : ExpiryState
}

/**
 * Certificate expiry judged against an injected [Clock] (SETUP-09, SETUP-10).
 *
 * D-16: reminders are an in-app banner only; nothing here schedules a notification.
 *
 * "Days left" are calendar days in `America/Guayaquil` between today's local date and the local date of
 * `notAfter`, so a certificate expiring at 12:00 reads 0 days left all morning and is expired from the
 * instant itself (flagged assumption of SETUP-09/10: the certificate stops at the `notAfter` instant, not
 * at the end of that day). Ecuador's mainland observes no daylight saving (research A8); the zone is used
 * anyway so the date arithmetic never depends on the device's own zone.
 */
object ExpiryReminder {

    /** The zone calendar days are counted in. */
    val ZONE: ZoneId = ZoneId.of("America/Guayaquil")

    /** Reminder tiers in days, widest first. */
    val TIERS: List<Int> = listOf(60, 30, 14, 7)

    /**
     * Judges the certificate window against `clock.instant()`. The reminder tier is the smallest of
     * [TIERS] that is not below the days left: 61 days is none, 60 and 31 are tier 60, 30 is tier 30.
     */
    fun evaluate(notBefore: Instant, notAfter: Instant, clock: Clock): ExpiryState {
        val now = clock.instant()
        if (now.isBefore(notBefore)) return ExpiryState.NotYetValid
        if (!now.isBefore(notAfter)) return ExpiryState.Expired
        // ZonedDateTime rather than LocalDate.ofInstant: the latter is JDK 9+ and absent from API 31.
        val today = ZonedDateTime.ofInstant(now, ZONE).toLocalDate()
        val expiryDay = ZonedDateTime.ofInstant(notAfter, ZONE).toLocalDate()
        val daysLeft = ChronoUnit.DAYS.between(today, expiryDay)
        val tier = TIERS.filter { it >= daysLeft }.minOrNull()
        return ExpiryState.Valid(daysLeft, tier)
    }
}
