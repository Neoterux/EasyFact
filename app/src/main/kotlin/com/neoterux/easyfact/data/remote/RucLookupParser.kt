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

import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarnings
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Reads the body of the taxpayer lookup into a [LookupResult], refusing anything unbounded or unexpected.
 *
 * The body comes from an undocumented endpoint and is untrusted (T-05-11). Three limits apply before any
 * value is read: a byte cap, strict UTF-8, and a linear scan that refuses nesting deeper than [MAX_DEPTH]
 * before the recursive parser runs, since a deep document would otherwise overflow the stack. The parse is
 * `parseToJsonElement` only: no generated serializers (D-28). It never throws and never logs.
 *
 * A record is selected by exact equality of its `numeroRuc` with the queried RUC (D-31). A field that is
 * absent, JSON `null` or blank after trimming is read as absent, which collapses the three "no value" shapes
 * the endpoint is known to use into one. The two flags are the exception: they are read untrimmed and only
 * [TaxpayerWarnings.normaliseFlag] decides whether they are absent. At this trust boundary the status is cleaned and capped with
 * [TaxpayerWarnings.cleanLookupText], and both flags are read untrimmed and normalised with
 * [TaxpayerWarnings.normaliseFlag], so an anomalous flag warns; other values are verbatim.
 */
object RucLookupParser {

    const val MAX_BODY_BYTES = 256 * 1024
    const val MAX_DEPTH = 16

    private const val KEY_RUC = "numeroRuc"
    private const val KEY_LEGAL_NAME = "razonSocial"
    private const val KEY_STATUS = "estadoContribuyenteRuc"
    private const val KEY_GHOST = "contribuyenteFantasma"
    private const val KEY_NONEXISTENT = "transaccionesInexistente"

    fun parse(body: ByteArray, queriedRuc: String): LookupResult {
        if (body.size > MAX_BODY_BYTES) return unexpected()
        val text = decodeStrict(body) ?: return unexpected()
        if (exceedsDepth(text)) return unexpected()
        val root = try {
            Json.parseToJsonElement(text)
        } catch (_: IllegalArgumentException) {
            // SerializationException is an IllegalArgumentException; both mean a malformed document.
            return unexpected()
        }
        if (root !is JsonArray) return unexpected()
        val match = root.firstOrNull { it is JsonObject && it.text(KEY_RUC, trim = false) == queriedRuc }
            ?: return LookupResult.Failed(LookupFailure.NOT_FOUND)
        val record = match as JsonObject
        return LookupResult.Found(
            RucRecord(
                ruc = queriedRuc,
                legalName = record.text(KEY_LEGAL_NAME),
                taxpayerStatus = TaxpayerWarnings.cleanLookupText(record.text(KEY_STATUS)),
                ghostFlag = TaxpayerWarnings.normaliseFlag(record.text(KEY_GHOST, trim = false)),
                nonexistentTransactionsFlag = TaxpayerWarnings.normaliseFlag(record.text(KEY_NONEXISTENT, trim = false)),
            ),
        )
    }

    private fun unexpected(): LookupResult = LookupResult.Failed(LookupFailure.UNEXPECTED_BODY)

    private fun decodeStrict(body: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(body))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }

    /** `true` when brackets or braces outside strings nest deeper than [MAX_DEPTH]; escapes inside strings are honoured. */
    private fun exceedsDepth(text: String): Boolean {
        var depth = 0
        var inString = false
        var escaped = false
        for (char in text) {
            if (inString) {
                when {
                    escaped -> escaped = false
                    char == '\\' -> escaped = true
                    char == '"' -> inString = false
                }
                continue
            }
            when (char) {
                '"' -> inString = true
                '[', '{' -> if (++depth > MAX_DEPTH) return true
                ']', '}' -> if (depth > 0) depth--
            }
        }
        return false
    }

    /** The primitive [key] as text, or `null` when absent, JSON null, not a primitive, or empty (blank after trimming when [trim] is true). */
    private fun JsonObject.text(key: String, trim: Boolean = true): String? {
        val element: JsonElement = this[key] ?: return null
        if (element is JsonNull || element !is JsonPrimitive) return null
        val content = if (trim) element.content.trim() else element.content
        return content.ifEmpty { null }
    }
}
