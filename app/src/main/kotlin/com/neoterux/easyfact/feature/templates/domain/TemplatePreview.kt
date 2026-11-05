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

package com.neoterux.easyfact.feature.templates.domain

import com.neoterux.easyfact.invoicing.limits.DocumentLimits
import com.neoterux.easyfact.invoicing.placeholder.BillingPeriod
import com.neoterux.easyfact.invoicing.placeholder.PlaceholderContext
import com.neoterux.easyfact.invoicing.placeholder.PlaceholderResolver
import com.neoterux.easyfact.invoicing.result.EngineWarning
import java.time.YearMonth

/**
 * One resolved pattern, as the editor shows it. [text] is what the document would carry for the month, with the
 * pending-sequence marker shown as an ellipsis. [unknownTokens] are the names the resolver did not recognise,
 * without braces (the screen writes them as `{NAME}`), deduplicated and in first-occurrence order; an unclosed
 * fragment loses only its opening brace, so a lone `{` is the empty name.
 *
 * [toString] is a fixed string: the text can hold a customer's name.
 */
data class PreviewItem(val text: String, val unknownTokens: List<String>) {
    override fun toString(): String = "PreviewItem(redacted)"
}

/** The part of a template a [LengthWarning] names. */
enum class PreviewPart { CODE, DESCRIPTION, FIELD_NAME, FIELD_VALUE }

/**
 * A resolved text longer than the document allows: [part] of line or field [index] (zero-based) is [actual] UTF-16
 * units against a [limit]. A warning is live and never blocks saving; the mapper's refusal at commit stays the
 * authority (research Pitfall 1). It carries lengths only, never the text.
 */
data class LengthWarning(val part: PreviewPart, val index: Int, val limit: Int, val actual: Int)

/**
 * A whole template resolved for one month: per line the code and the description, per extra field its name as
 * typed and its resolved value, and the length warnings in line order then field order.
 *
 * [toString] is a fixed string: the items hold the user's patterns and a customer's name.
 */
data class TemplatePreviewResult(
    val lines: List<Pair<PreviewItem, PreviewItem>>,
    val fields: List<Pair<String, PreviewItem>>,
    val lengthWarnings: List<LengthWarning>,
) {
    override fun toString(): String = "TemplatePreviewResult(redacted)"
}

/**
 * What a template will write for a month (D-26, D-38), by the core's [PlaceholderResolver] and nothing else: the
 * editor never owns a second resolver, so what it shows is exactly what the commit path resolves, token for token.
 * A preview is display only and is never stored (T-05-38).
 *
 * `{SEQ}` shows as an ellipsis, because the sequential is assigned at issue; for the length check each marker counts
 * at the width it takes in the document, `EEE-PPP-NNNNNNNNN`. Lengths are UTF-16 units against [DocumentLimits].
 * An extra field's name takes no token, so it is shown and measured as typed.
 */
object TemplatePreview {

    /** What a screen shows where the sequential will be. */
    const val SEQUENCE_DISPLAY = "…"

    /** Width of a committed sequential: three digits, a dash, three digits, a dash, nine digits. */
    private const val COMMITTED_SEQUENCE_WIDTH = 17

    /** Resolves every pattern of [input] for [month] with [customerName] and [customerId] as the customer. */
    fun resolve(input: TemplateInput, customerName: String, customerId: String, month: YearMonth): TemplatePreviewResult {
        val context = PlaceholderContext(BillingPeriod.ofMonth(month), customerName, customerId)
        val warnings = mutableListOf<LengthWarning>()

        val lines = input.lines.mapIndexed { index, line ->
            val code = resolveOne(line.codePattern, context)
            val description = resolveOne(line.descriptionPattern, context)
            warnIfTooLong(code, PreviewPart.CODE, index, DocumentLimits.LINE_CODE, warnings)
            warnIfTooLong(description, PreviewPart.DESCRIPTION, index, DocumentLimits.LINE_DESCRIPTION, warnings)
            code.item to description.item
        }
        val fields = input.extraFields.mapIndexed { index, field ->
            val value = resolveOne(field.valuePattern, context)
            if (field.name.length > DocumentLimits.ADDITIONAL_FIELD_NAME) {
                warnings += LengthWarning(PreviewPart.FIELD_NAME, index, DocumentLimits.ADDITIONAL_FIELD_NAME, field.name.length)
            }
            warnIfTooLong(value, PreviewPart.FIELD_VALUE, index, DocumentLimits.ADDITIONAL_FIELD_VALUE, warnings)
            field.name to value.item
        }
        return TemplatePreviewResult(lines, fields, warnings.toList())
    }

    /** A resolved pattern and the length it will have in the document. */
    private class Resolved(val item: PreviewItem, val committedLength: Int)

    private fun resolveOne(pattern: String, context: PlaceholderContext): Resolved {
        val computed = PlaceholderResolver.preview(pattern, context)
        val raw = computed.value.text
        val markers = raw.count { it == MARKER }
        return Resolved(
            item = PreviewItem(
                text = raw.replace(PlaceholderResolver.PENDING_SEQUENCE_MARKER, SEQUENCE_DISPLAY),
                unknownTokens = computed.warnings
                    .filterIsInstance<EngineWarning.UnrecognisedToken>()
                    .map { it.token.removePrefix("{").removeSuffix("}") }
                    .distinct(),
            ),
            committedLength = raw.length - markers + markers * COMMITTED_SEQUENCE_WIDTH,
        )
    }

    private fun warnIfTooLong(resolved: Resolved, part: PreviewPart, index: Int, limit: Int, into: MutableList<LengthWarning>) {
        if (resolved.committedLength > limit) into += LengthWarning(part, index, limit, resolved.committedLength)
    }

    private val MARKER: Char = PlaceholderResolver.PENDING_SEQUENCE_MARKER[0]
}
