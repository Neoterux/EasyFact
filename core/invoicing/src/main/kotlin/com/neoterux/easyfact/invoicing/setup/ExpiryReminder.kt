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

/**
 * Expiry state of the signing certificate (SETUP-09, SETUP-10).
 */
sealed interface ExpiryState {

    /** The device instant is before the certificate's `notBefore`: the certificate cannot be used yet. */
    data object NotYetValid : ExpiryState

    /** The device instant is at or after `notAfter`: the certificate can no longer sign. */
    data object Expired : ExpiryState

    /** The certificate is usable; [reminderTier] is the reminder band reached, `null` when none. */
    data class Valid(val daysLeft: Long, val reminderTier: Int?) : ExpiryState
}

/** Placeholder for the red phase. */
object ExpiryReminder {

    val ZONE: ZoneId = ZoneId.of("America/Guayaquil")

    val TIERS: List<Int> = listOf(60, 30, 14, 7)

    fun evaluate(notBefore: Instant, notAfter: Instant, clock: Clock): ExpiryState = ExpiryState.Expired
}
