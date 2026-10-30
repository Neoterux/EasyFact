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

package com.neoterux.easyfact.feature.certificate

import com.neoterux.easyfact.feature.certificate.domain.ImportReadError
import com.neoterux.easyfact.feature.certificate.platform.readCapped
import com.neoterux.easyfact.invoicing.result.Outcome
import java.io.ByteArrayInputStream
import java.io.InputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The size cap of the content-resolver import (T-04-31): one byte over is refused, and never more is read. */
class ReadCappedTest {

    private val cap = 1000

    @Test
    fun aFileAtTheCapIsReadWhole() {
        val bytes = ByteArray(cap) { it.toByte() }

        val result = readCapped(ByteArrayInputStream(bytes), cap)

        assertTrue(result is Outcome.Ok)
        assertArrayEquals(bytes, (result as Outcome.Ok).value)
    }

    @Test
    fun aFileOneByteOverTheCapIsTooLarge() {
        val result = readCapped(ByteArrayInputStream(ByteArray(cap + 1)), cap)

        assertEquals(Outcome.Err(ImportReadError.TOO_LARGE), result)
    }

    @Test
    fun anEmptyFileIsAnEmptyArray() {
        val result = readCapped(ByteArrayInputStream(ByteArray(0)), cap)

        assertEquals(0, (result as Outcome.Ok).value.size)
    }

    @Test
    fun neverMoreThanOneByteOverTheCapIsRead() {
        val counting = object : InputStream() {
            var served = 0
            override fun read(): Int = if (served < 1_000_000) { served++; 1 } else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (served >= 1_000_000) return -1
                val count = minOf(len, 1_000_000 - served)
                served += count
                return count
            }
        }

        val result = readCapped(counting, cap)

        assertEquals(Outcome.Err(ImportReadError.TOO_LARGE), result)
        assertEquals(cap + 1, counting.served)
    }
}
