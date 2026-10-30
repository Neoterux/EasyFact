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

import javax.inject.Inject
import javax.inject.Singleton

/** Severity of a log record, in the order the platform log uses. */
enum class LogLevel { DEBUG, INFO, WARN, ERROR }

/** Where a redacted record finally goes: the device log on a phone, a capturing fake in a test. */
fun interface LogSink {
    fun write(level: LogLevel, tag: String, message: String)
}

/**
 * The only logging entry point in `:app` (DIAG-04, AGENTS.md section 7).
 *
 * Every message passes [Redactor.redact] and every throwable is reduced by [Redactor.describe]
 * before the single [LogSink.write] call, so nothing a caller formats can reach the device log
 * unmasked. Callers pass a short constant tag, never data. A source-scan test keeps every other
 * logging route out of shipping source.
 */
@Singleton
class Logger @Inject constructor(private val sink: LogSink) {

    fun debug(tag: String, message: String, throwable: Throwable? = null) = log(LogLevel.DEBUG, tag, message, throwable)

    fun info(tag: String, message: String, throwable: Throwable? = null) = log(LogLevel.INFO, tag, message, throwable)

    fun warn(tag: String, message: String, throwable: Throwable? = null) = log(LogLevel.WARN, tag, message, throwable)

    fun error(tag: String, message: String, throwable: Throwable? = null) = log(LogLevel.ERROR, tag, message, throwable)

    private fun log(level: LogLevel, tag: String, message: String, throwable: Throwable?) {
        val redacted = Redactor.redact(message)
        val text = if (throwable == null) redacted else redacted + "\n" + Redactor.describe(throwable)
        sink.write(level, tag, text)
    }
}
