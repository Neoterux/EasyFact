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

package com.neoterux.easyfact.feature.invoicing.domain

import java.math.BigDecimal
import java.time.Instant
import java.time.YearMonth

/**
 * The document a draft was prefilled from (D-14): the last committed document of the same template at the time
 * the draft was created. [quantities] maps a template line id to the quantity that document held and [lumpSum] is
 * its total for a lump-sum template. The review screen marks a value as carried over when it still equals the
 * source's under `compareTo`, never `equals` (research Pitfall 12).
 *
 * The values are billing amounts, so [toString] is a fixed string.
 */
data class PrefillSource(
    val invoiceId: Long,
    val month: YearMonth,
    val quantities: Map<Long, BigDecimal>,
    val lumpSum: BigDecimal?,
) {
    override fun toString(): String = "PrefillSource(redacted)"
}

/**
 * A draft as the review screen reads it: only what the user typed (D-10). Everything else is resolved from the
 * current template and customer each time the draft is shown. [quantities] maps a template line id to the
 * quantity typed for it and has no entry for an empty field. [prefill] is `null` for the first draft of a template.
 *
 * The values are billing amounts, so [toString] is a fixed string.
 */
data class DraftSnapshot(
    val id: DraftId,
    val templateId: Long,
    val customerId: Long,
    val month: YearMonth,
    val quantities: Map<Long, BigDecimal>,
    val lumpSum: BigDecimal?,
    val prefill: PrefillSource?,
    val updatedAt: Instant,
) {
    override fun toString(): String = "DraftSnapshot(redacted)"
}

/** Why a draft could not be opened or created for a template and month (D-13). */
sealed interface OpenDraftError {

    /** No template has the given id. */
    data object TemplateNotFound : OpenDraftError

    /** The template's customer is archived from this month on (D-21), so nothing is billed to it. */
    data object CustomerArchived : OpenDraftError

    /**
     * A document of this template and month is in progress, needs attention, or has a status this build does not
     * know. The user is steered to document [documentId] and never to a new one.
     */
    data class UnfinishedDocument(val documentId: Long) : OpenDraftError

    /** An authorized document [documentId] exists; a second document needs the user's explicit confirmation. */
    data class AuthorizedExists(val documentId: Long) : OpenDraftError
}

/** Why an input could not be written to, or a draft discarded. */
sealed interface DraftWriteError {

    /** The document is not a draft, or does not exist: a committed document is never changed here. */
    data object NotADraft : DraftWriteError

    /** The amount is below zero. */
    data object Negative : DraftWriteError
}

/** Why a month could not be skipped for a template (D-05). */
sealed interface SkipError {

    /** A draft exists and the caller did not agree to discard it. */
    data object DraftExists : SkipError

    /** A committed document exists for the template and month, so there is nothing to skip. */
    data object HasDocument : SkipError
}

/**
 * The one place a quantity or a total becomes stored text and back (research Pitfall 12). Text is the canonical
 * plain decimal form (no exponent, no trailing zeros), so two equal amounts always store the same text and
 * comparisons elsewhere use `compareTo`.
 */
object DraftNumbers {

    /** The canonical plain text of [value]: `12.50` is `12.5`, `3.00` is `3` and zero is `0`. */
    fun toStored(value: BigDecimal): String =
        if (value.signum() == 0) "0" else value.stripTrailingZeros().toPlainString()

    /** The amount stored as [text], or `null` when [text] is not a decimal number. */
    fun fromStored(text: String): BigDecimal? =
        try {
            BigDecimal(text.trim())
        } catch (_: NumberFormatException) {
            null
        }
}
