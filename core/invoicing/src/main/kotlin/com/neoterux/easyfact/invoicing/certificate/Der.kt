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
package com.neoterux.easyfact.invoicing.certificate

/**
 * A bounded reader that collects every text string held anywhere inside a DER structure.
 *
 * It exists for one purpose: to let [RucInCertificate] look for an identification number in a
 * certificate without knowing where a certificate authority put it (research A1). That needs a
 * reader that descends through whatever structure it meets, so it cannot use a typed X.509 model.
 *
 * The input is a user-supplied file, so the reader is written to be unable to run away. Depth is
 * capped at [MAX_DEPTH] and the number of elements at [MAX_NODES], counted across every nested
 * level and across speculative descent alike (T-04-06). Only definite lengths are accepted, a
 * length never reaches past the input, and no failure is signalled by an exception: a structure
 * that cannot be read yields `null`.
 *
 * Two kinds of failure differ. A cap hit or a malformed outer layer makes the whole result `null`.
 * The contents of an OCTET STRING or BIT STRING are different: they are bytes that may or may not
 * be DER (a key identifier is not), so a parse failure there leaves them opaque and reading
 * carries on.
 */
internal object Der {

    /** The deepest nesting accepted, counting the top-level element as depth one. */
    const val MAX_DEPTH: Int = 16

    /** The most elements read from one input, including those read while probing nested contents. */
    const val MAX_NODES: Int = 10_000

    private const val CLASS_MASK = 0xC0
    private const val CLASS_UNIVERSAL = 0x00
    private const val CLASS_CONTEXT = 0x80
    private const val CONSTRUCTED_BIT = 0x20
    private const val TAG_NUMBER_MASK = 0x1F
    private const val HIGH_TAG_NUMBER = 0x1F

    private const val TAG_BIT_STRING = 3
    private const val TAG_OCTET_STRING = 4
    private const val TAG_NUMERIC_STRING = 18
    private const val TAG_PRINTABLE_STRING = 19
    private const val TAG_TELETEX_STRING = 20
    private const val TAG_IA5_STRING = 22
    private const val TAG_VISIBLE_STRING = 26
    private const val TAG_BMP_STRING = 30
    private const val TAG_UTF8_STRING = 12

    private const val INDEFINITE_LENGTH = 0x80
    private const val LONG_FORM_BIT = 0x80
    private const val MAX_LENGTH_BYTES = 4
    private const val BYTE_MASK = 0xFF
    private const val BITS_PER_BYTE = 8
    private const val PRINTABLE_FIRST = 0x20
    private const val PRINTABLE_LAST = 0x7E

    private enum class Status { OK, MALFORMED, CAP }

    /**
     * Every text string in [bytes], in the order the elements appear, or `null` when the structure
     * is malformed or exceeds a cap. An empty list means a well-formed structure with no text.
     */
    fun stringLeaves(bytes: ByteArray): List<String>? = try {
        val reader = Reader(bytes)
        if (reader.readRange(0, bytes.size, 1) == Status.OK) reader.leaves else null
    } catch (_: RuntimeException) {
        null
    }

    private class Reader(private val bytes: ByteArray) {
        val leaves = ArrayList<String>()
        private var nodes = 0

        /** Reads consecutive elements from [start] up to [end]; every element must end exactly in range. */
        fun readRange(start: Int, end: Int, depth: Int): Status {
            var position = start
            while (position < end) {
                if (depth > MAX_DEPTH) return Status.CAP
                nodes += 1
                if (nodes > MAX_NODES) return Status.CAP
                val tag = bytes[position].toInt() and BYTE_MASK
                if (tag and TAG_NUMBER_MASK == HIGH_TAG_NUMBER) return Status.MALFORMED
                val lengthStart = position + 1
                if (lengthStart >= end) return Status.MALFORMED
                val first = bytes[lengthStart].toInt() and BYTE_MASK
                var contentStart = lengthStart + 1
                val length: Long
                if (first and LONG_FORM_BIT == 0) {
                    length = first.toLong()
                } else {
                    if (first == INDEFINITE_LENGTH) return Status.MALFORMED
                    val count = first and LONG_FORM_BIT.inv()
                    if (count > MAX_LENGTH_BYTES || contentStart + count > end) return Status.MALFORMED
                    var value = 0L
                    for (i in 0 until count) value = (value shl BITS_PER_BYTE) or (bytes[contentStart + i].toLong() and BYTE_MASK.toLong())
                    length = value
                    contentStart += count
                }
                if (length > (end - contentStart).toLong()) return Status.MALFORMED
                val contentEnd = contentStart + length.toInt()
                val status = readElement(tag, contentStart, contentEnd, depth)
                if (status != Status.OK) return status
                position = contentEnd
            }
            return Status.OK
        }

        private fun readElement(tag: Int, start: Int, end: Int, depth: Int): Status {
            val constructed = tag and CONSTRUCTED_BIT != 0
            val tagClass = tag and CLASS_MASK
            val number = tag and TAG_NUMBER_MASK
            if (constructed) return readRange(start, end, depth + 1)
            if (tagClass == CLASS_UNIVERSAL) {
                when (number) {
                    TAG_OCTET_STRING -> return probe(start, end, depth)
                    TAG_BIT_STRING -> return if (end > start) probe(start + 1, end, depth) else Status.OK
                    TAG_UTF8_STRING -> leaves.add(String(bytes, start, end - start, Charsets.UTF_8))
                    TAG_NUMERIC_STRING, TAG_PRINTABLE_STRING, TAG_TELETEX_STRING, TAG_IA5_STRING, TAG_VISIBLE_STRING ->
                        leaves.add(String(bytes, start, end - start, Charsets.ISO_8859_1))
                    TAG_BMP_STRING ->
                        if ((end - start) % 2 == 0) leaves.add(String(bytes, start, end - start, Charsets.UTF_16BE))
                }
            } else if (tagClass == CLASS_CONTEXT && end > start && isPrintableAscii(start, end)) {
                leaves.add(String(bytes, start, end - start, Charsets.ISO_8859_1))
            }
            return Status.OK
        }

        /**
         * Reads the contents of an OCTET STRING or BIT STRING as DER. If they are not DER they are
         * opaque bytes: whatever the failed attempt collected is discarded and reading continues.
         * Only a cap hit is passed on.
         */
        private fun probe(start: Int, end: Int, depth: Int): Status {
            if (start >= end) return Status.OK
            val mark = leaves.size
            return when (readRange(start, end, depth + 1)) {
                Status.CAP -> Status.CAP
                Status.MALFORMED -> {
                    while (leaves.size > mark) leaves.removeAt(leaves.size - 1)
                    Status.OK
                }
                Status.OK -> Status.OK
            }
        }

        private fun isPrintableAscii(start: Int, end: Int): Boolean {
            for (i in start until end) {
                val value = bytes[i].toInt() and BYTE_MASK
                if (value < PRINTABLE_FIRST || value > PRINTABLE_LAST) return false
            }
            return true
        }
    }
}
