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

package com.neoterux.easyfact.invoicing.billing

import java.time.LocalDate
import java.time.YearMonth

/**
 * The calendar month the monthly worklist opens on (D-01, D-02).
 *
 * Until the cutoff day of a month (inclusive) the previous month is still being billed; from the day after
 * it, the current month is. With cutoff 10, 10 October gives September and 11 October gives October.
 *
 * "Today" is the caller's injected `Clock` date in America/Guayaquil; this object reads no clock, so every
 * rule here is a pure function of its arguments.
 */
object DefaultPeriod {

    /** The earliest cutoff the settings accept. */
    const val MIN_CUTOFF_DAY = 1

    /**
     * The latest cutoff the settings accept. Days 29 to 31 are refused because they do not exist in every
     * month.
     */
    const val MAX_CUTOFF_DAY = 28

    /** The cutoff used until the user chooses one, and whenever a stored one is out of range. */
    const val DEFAULT_CUTOFF_DAY = 10

    /** Whether [day] is a cutoff the settings may store: exactly 1 to 28. */
    fun isValidCutoffDay(day: Int): Boolean = day in MIN_CUTOFF_DAY..MAX_CUTOFF_DAY

    /**
     * The month to bill on [today]. A [cutoffDay] outside 1..28 is read as [DEFAULT_CUTOFF_DAY], never
     * thrown on: a stored value is data, and a corrupt one must not stop the worklist from opening.
     */
    fun defaultFor(today: LocalDate, cutoffDay: Int): YearMonth {
        val cutoff = if (isValidCutoffDay(cutoffDay)) cutoffDay else DEFAULT_CUTOFF_DAY
        val current = YearMonth.from(today)
        return if (today.dayOfMonth <= cutoff) current.minusMonths(1) else current
    }

    /**
     * The month after the default one: the boundary between the worklist's open period and the archive
     * (D-21).
     */
    fun nextPeriodAfterDefault(today: LocalDate, cutoffDay: Int): YearMonth =
        defaultFor(today, cutoffDay).plusMonths(1)
}
