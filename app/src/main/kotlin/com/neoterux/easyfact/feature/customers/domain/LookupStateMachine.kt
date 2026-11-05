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

package com.neoterux.easyfact.feature.customers.domain

import com.neoterux.easyfact.data.remote.LookupFailure
import com.neoterux.easyfact.data.remote.LookupResult
import com.neoterux.easyfact.data.remote.RucRecord
import com.neoterux.easyfact.invoicing.identification.IdentificationValidator
import com.neoterux.easyfact.invoicing.identification.IdentificationVerdict
import com.neoterux.easyfact.invoicing.limits.DocumentLimits
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.text.TextSanitizer
import java.time.Instant

/**
 * Where the RUC lookup of the customer form stands (UI-SPEC S6, five states with the two failures folded into
 * [Failed]). Never an exception and never a dialog: it is only what the lookup block draws.
 *
 * [Running] and [Found] hold an identification number and a taxpayer record, so their [toString] is fixed text.
 */
sealed interface LookupState {

    /** Nothing is running and nothing was found; the lookup block draws nothing. */
    data object Waiting : LookupState

    /** A lookup for [ruc] is in flight. */
    data class Running(val ruc: String) : LookupState {
        override fun toString(): String = "Running(redacted)"
    }

    /** The service answered with [record] at [checkedAt] (D-18). */
    data class Found(val record: RucRecord, val checkedAt: Instant) : LookupState {
        override fun toString(): String = "Found(redacted)"
    }

    /** The lookup produced no record for [reason]; saving is unaffected (CUST-04). */
    data class Failed(val reason: LookupFailure) : LookupState
}

/**
 * Where the text of the name field came from, so a prefill can tell typing from its own earlier prefill (D-16).
 * [Prefilled] holds the taxpayer's name, so its [toString] is fixed text.
 */
sealed interface NameSource {

    /** The field is empty. */
    data object Empty : NameSource

    /** The user typed (or the stored customer already had) the text; the lookup must never replace it. */
    data object Typed : NameSource

    /** The lookup wrote [value] and the user has not touched it since. */
    data class Prefilled(val value: String) : NameSource {
        override fun toString(): String = "Prefilled(redacted)"
    }
}

/**
 * The pure rules of the lookup in the customer form (CUST-03, CUST-04, D-16, research Pattern 5 and Pitfall 9).
 *
 * The ViewModel owns the single in-flight job and cancels it on every edit of the number or type; these rules are
 * the second line of defence: a result is applied only if it still describes what is in the field, and a name is
 * written only into a field the user has not typed in.
 */
object LookupStateMachine {

    private const val RUC_CODE = "04"
    private const val RUC_LENGTH = 13
    private const val BUYER_NAME_FIELD = "razonSocialComprador"

    /**
     * Whether the form should ask the SRI about [number]: only for a RUC (never a cedula, passport or foreign
     * identification, which would otherwise leave the device) and only for thirteen characters that pass the
     * local check digit, so the lookup never fires per keystroke (T-05-34).
     */
    fun shouldLookup(type: CustomerIdType, number: String): Boolean {
        if (type != CustomerIdType.RUC) return false
        val trimmed = number.trim()
        return trimmed.length == RUC_LENGTH && IdentificationValidator.validate(RUC_CODE, trimmed) == IdentificationVerdict.Valid
    }

    /**
     * The state a finished lookup of [queriedRuc] leads to, or `null` when the result is stale and must be
     * discarded: the field no longer holds the RUC that was asked about (Pitfall 9). [NotSent] means nothing was
     * asked, so the block returns to [LookupState.Waiting].
     */
    fun onResult(queriedRuc: String, currentNumber: String, result: LookupResult, at: Instant): LookupState? {
        if (queriedRuc != currentNumber.trim()) return null
        return when (result) {
            is LookupResult.Found -> LookupState.Found(result.record, at)
            is LookupResult.Failed -> LookupState.Failed(result.reason)
            LookupResult.NotSent -> LookupState.Waiting
        }
    }

    /**
     * The name field and its source after a lookup found [record]. The taxpayer's name is cleaned like any buyer
     * name; one the sanitiser refuses prefills nothing. It is written only when the field is empty or still holds
     * the previous prefill, never over what the user typed (D-16, T-05-33).
     */
    fun prefillName(currentName: String, source: NameSource, record: RucRecord): Pair<String, NameSource> {
        val unchanged = currentName to source
        val offered = record.legalName ?: return unchanged
        val cleaned = when (val result = TextSanitizer.required(BUYER_NAME_FIELD, offered, DocumentLimits.BUYER_NAME)) {
            is Outcome.Ok -> result.value
            is Outcome.Err -> return unchanged
        }
        val replaceable = currentName.isBlank() || (source is NameSource.Prefilled && currentName == source.value)
        return if (replaceable) cleaned to NameSource.Prefilled(cleaned) else unchanged
    }

    /** The source after the user edited the name field to [text]. */
    fun onNameTyped(text: String): NameSource = if (text.isEmpty()) NameSource.Empty else NameSource.Typed
}
