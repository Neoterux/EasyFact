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

package com.neoterux.easyfact.core.log

import com.neoterux.easyfact.testing.SyntheticIdNumbers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tracer for DIAG-04: app code logs through [Logger], the text is redacted, and only then does it reach the sink.
 * A capturing fake stands in for the device log, so the whole path runs on the JVM.
 */
class LoggerTracerTest {

    private class CapturingSink : LogSink {
        val records = mutableListOf<Triple<LogLevel, String, String>>()

        override fun write(level: LogLevel, tag: String, message: String) {
            records += Triple(level, tag, message)
        }
    }

    @Test
    fun aRucAndAThrowableMessageNeverReachTheSinkButTheirShapeDoes() {
        val ruc = SyntheticIdNumbers.privateRuc(1)
        val secret = "sec" + "ret"
        val sink = CapturingSink()

        Logger(sink).warn("Vault", "import failed for RUC $ruc", IllegalStateException("password was $secret"))

        assertEquals("exactly one record per call", 1, sink.records.size)
        val (level, tag, text) = sink.records.single()
        assertEquals(LogLevel.WARN, level)
        assertEquals("Vault", tag)
        assertTrue(
            "the RUC must be masked to its last three digits, preceded by ten asterisks",
            text.contains("*".repeat(10) + ruc.takeLast(3)),
        )
        assertFalse("the full RUC reached the sink", text.contains(ruc))
        assertTrue("the throwable's class name is missing", text.contains("IllegalStateException"))
        assertTrue("no stack frame was rendered", text.contains("at "))
        assertFalse("the throwable's message reached the sink", text.contains(secret))
    }

    @Test
    fun aCauseChainRendersEveryClassNameAndNoMessage() {
        val first = "first" + "Message"
        val second = "second" + "Message"
        val failure = IllegalStateException(first, IllegalArgumentException(second, UnsupportedOperationException()))
        val sink = CapturingSink()

        Logger(sink).error("Vault", "chain", failure)

        val text = sink.records.single().third
        assertTrue(text.contains("IllegalStateException"))
        assertTrue(text.contains("IllegalArgumentException"))
        assertTrue(text.contains("UnsupportedOperationException"))
        assertFalse(text.contains(first))
        assertFalse(text.contains(second))
    }

    @Test
    fun aCallWithoutAThrowableWritesJustTheMessage() {
        val sink = CapturingSink()

        Logger(sink).info("Setup", "ready")

        assertEquals(Triple(LogLevel.INFO, "Setup", "ready"), sink.records.single())
    }
}
