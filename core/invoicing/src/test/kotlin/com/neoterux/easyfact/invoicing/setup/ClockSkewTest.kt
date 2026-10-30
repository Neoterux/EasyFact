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

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The two-minute clock skew threshold and the HTTP `Date` reading (D-06, SETUP-16). */
class ClockSkewTest {

    private val device: Instant = Instant.parse("2026-10-29T19:34:08Z")

    private fun classify(offsetSeconds: Long): ClockState =
        ClockSkew.classify(device.plusSeconds(offsetSeconds), device)

    @Test
    fun aServerAheadByUpToTheThresholdIsWithin() {
        assertEquals(ClockState.Within(Duration.ofSeconds(119)), classify(119))
        assertEquals(ClockState.Within(Duration.ofSeconds(120)), classify(120))
    }

    @Test
    fun aServerAheadByMoreThanTheThresholdIsSkewed() {
        assertEquals(ClockState.Skewed(Duration.ofSeconds(121)), classify(121))
    }

    @Test
    fun aServerBehindByUpToTheThresholdIsWithin() {
        assertEquals(ClockState.Within(Duration.ofSeconds(-119)), classify(-119))
        assertEquals(ClockState.Within(Duration.ofSeconds(-120)), classify(-120))
    }

    @Test
    fun aServerBehindByMoreThanTheThresholdIsSkewed() {
        assertEquals(ClockState.Skewed(Duration.ofSeconds(-121)), classify(-121))
    }

    @Test
    fun aFractionOfASecondOverTheThresholdIsSkewedInBothDirections() {
        assertEquals(
            ClockState.Skewed(Duration.ofMillis(120_001)),
            ClockSkew.classify(device.plusMillis(120_001), device),
        )
        assertEquals(
            ClockState.Skewed(Duration.ofMillis(-120_001)),
            ClockSkew.classify(device.minusMillis(120_001), device),
        )
        assertEquals(
            ClockState.Within(Duration.ofMillis(-119_999)),
            ClockSkew.classify(device.minusMillis(119_999), device),
        )
    }

    @Test
    fun parsesAnRfc1123HttpDate() {
        assertEquals(
            Instant.parse("2026-10-29T19:29:08Z"),
            ClockSkew.parseHttpDate("Thu, 29 Oct 2026 19:29:08 GMT"),
        )
    }

    @Test
    fun anUnreadableHttpDateIsNull() {
        assertNull(ClockSkew.parseHttpDate(null))
        assertNull(ClockSkew.parseHttpDate(""))
        assertNull(ClockSkew.parseHttpDate("   "))
        assertNull(ClockSkew.parseHttpDate("yesterday"))
        assertNull(ClockSkew.parseHttpDate("29 Oct 2026"))
    }
}
