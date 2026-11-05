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

package com.neoterux.easyfact.data.remote

/**
 * Why a taxpayer lookup produced no record.
 *
 * Four plain categories, because the person using the app can act on exactly four things: wait for the
 * connection, retry later, type the data by hand, or report a strange answer (CUST-04).
 */
enum class LookupFailure {
    /** No connection: unknown host or refused connection. */
    OFFLINE,

    /** The service did not answer in time, or answered with a server error. */
    NO_ANSWER,

    /** The service answered and has no taxpayer with that RUC (D-31); distinct from a failure to ask. */
    NOT_FOUND,

    /** The answer was not the shape the lookup understands, or the exchange was refused (redirect, TLS, size). */
    UNEXPECTED_BODY,
}

/**
 * The fields the customer form can use from one taxpayer record.
 *
 * Every value is returned trimmed and otherwise verbatim: sanitising for display or storage is the
 * caller's job. An absent, `null` or blank field is `null`. [toString] is fixed text, because the record
 * holds an identification number and a name and must never reach a log (CUST-03, T-05-14).
 */
data class RucRecord(
    val ruc: String,
    val legalName: String?,
    val taxpayerStatus: String?,
    val ghostFlag: String?,
    val nonexistentTransactionsFlag: String?,
) {
    override fun toString(): String = "RucRecord(redacted)"
}

/** The outcome of one lookup. */
sealed interface LookupResult {

    /** The service returned a record for the queried RUC. */
    data class Found(val record: RucRecord) : LookupResult

    /** Nothing usable came back; [reason] is only for the form's plain message and the diagnostics log. */
    data class Failed(val reason: LookupFailure) : LookupResult

    /** The argument was not a 13-digit RUC that passes the local check digit, so nothing was sent. */
    data object NotSent : LookupResult
}

/**
 * The single port to the SRI public taxpayer lookup.
 *
 * The endpoint is not officially documented or guaranteed stable (AGENTS.md section 6.1), so the lookup is
 * a convenience and never a precondition: manual entry always works. One port with one implementation
 * ([HttpRucLookup]) keeps an endpoint change a one-file fix (D-16). An unknown RUC is [LookupFailure.NOT_FOUND]
 * (D-31). No failure escapes as an exception.
 */
fun interface RucLookup {
    suspend fun lookup(ruc: String): LookupResult
}
