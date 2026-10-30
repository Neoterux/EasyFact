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

import java.util.Collections
import java.util.IdentityHashMap

/**
 * Pure redaction of log text (DIAG-04, AGENTS.md section 7: mask identification numbers to their last
 * three digits, never log key or certificate bytes).
 *
 * [redact] applies two rules, blobs first:
 *
 * 1. A run of 40 or more base64-alphabet characters, or of 32 or more hexadecimal characters, that
 *    contains at least one letter becomes [BLOB]. The letter test keeps a long run of pure digits out
 *    of this rule so the number rule below sees it: a 49-digit access key is a number, not a blob.
 * 2. Every maximal run of 10 or more ASCII digits keeps its last three digits and has every earlier
 *    digit replaced by an asterisk. Ten is the shortest identification number (a cedula); the
 *    nine-digit sequential and the three-digit establishment and emission-point codes stay readable
 *    so a log line can still say which document it is about. The mask preserves length, and because
 *    the run is maximal, digits touching letters are masked just the same.
 *
 * [describe] renders a throwable as class names and stack frames only. A throwable's message, and a
 * cause's message, are never rendered: JDK and provider messages can echo the input that failed
 * (a password, a path, a number), and there is no way to tell afterwards which ones did.
 */
object Redactor {

    /** What a key- or certificate-sized run is replaced with. */
    const val BLOB = "[redacted-blob]"

    private const val MIN_MASKED_DIGITS = 10
    private const val KEPT_DIGITS = 3
    private const val MASK = '*'
    private const val MAX_CAUSES = 8
    private const val MAX_FRAMES = 20

    private val BASE64_RUN = Regex("[A-Za-z0-9+/=_-]{40,}")
    private val HEX_RUN = Regex("[0-9A-Fa-f]{32,}")
    private val DIGIT_RUN = Regex("[0-9]{$MIN_MASKED_DIGITS,}")

    /** [text] with key-sized blobs replaced and every run of 10 or more digits masked to its last three. */
    fun redact(text: String): String {
        val withoutBlobs = replaceBlobs(replaceBlobs(text, BASE64_RUN), HEX_RUN)
        return DIGIT_RUN.replace(withoutBlobs) { run ->
            MASK.toString().repeat(run.value.length - KEPT_DIGITS) + run.value.takeLast(KEPT_DIGITS)
        }
    }

    /**
     * [throwable] and its causes (at most [MAX_CAUSES], cycle-safe) as class names, each followed by at most
     * [MAX_FRAMES] frames written `at class.method(file:line)`. No message of any kind is rendered.
     */
    fun describe(throwable: Throwable): String {
        val out = StringBuilder()
        val seen: MutableSet<Throwable> = Collections.newSetFromMap(IdentityHashMap())
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth <= MAX_CAUSES && seen.add(current)) {
            if (depth > 0) out.append('\n').append("Caused by: ")
            out.append(current.javaClass.name)
            val frames = current.stackTrace
            for (frame in frames.take(MAX_FRAMES)) {
                out.append("\n    at ").append(frame.className).append('.').append(frame.methodName)
                out.append('(').append(frame.fileName ?: "Unknown Source")
                if (frame.lineNumber >= 0) out.append(':').append(frame.lineNumber)
                out.append(')')
            }
            if (frames.size > MAX_FRAMES) out.append("\n    ... ").append(frames.size - MAX_FRAMES).append(" more")
            current = current.cause
            depth++
        }
        return out.toString()
    }

    private fun replaceBlobs(text: String, pattern: Regex): String =
        pattern.replace(text) { run -> if (run.value.any(::isAsciiLetter)) BLOB else run.value }

    private fun isAsciiLetter(c: Char): Boolean = c in 'A'..'Z' || c in 'a'..'z'
}
