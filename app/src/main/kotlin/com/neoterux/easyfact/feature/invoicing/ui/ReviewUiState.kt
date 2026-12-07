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

package com.neoterux.easyfact.feature.invoicing.ui

import com.neoterux.easyfact.feature.invoicing.domain.CommitError
import com.neoterux.easyfact.feature.invoicing.domain.ReviewModel
import java.time.LocalDate

/**
 * Which draft the review screen shows: a template and a month as the stored `yyyy-MM` text (D-09). The draft's own
 * identity is looked up from it, so the screen can be opened from a worklist row before any draft exists in memory.
 */
data class ReviewTarget(val templateId: Long, val yearMonth: String)

/** Why **Emitir factura** is disabled while a commit is available. */
sealed interface EmitirBlock {

    /** [count] quantities, or the lump-sum total, are still empty. */
    data class MissingInputs(val count: Int) : EmitirBlock

    /** A blocking notice of the review is the reason; the notice itself says which. */
    data object Blocking : EmitirBlock
}

/** What **Emitir factura** looks like and does (D-12). */
sealed interface EmitirState {

    /** No commit implementation is bound (Phase 5): the button is visible and disabled with "available soon". */
    data object Unavailable : EmitirState

    /** A commit is bound, every input is typed and nothing blocks. */
    data object Enabled : EmitirState

    /** A commit is bound but the draft is not ready, for [reason]. */
    data class Disabled(val reason: EmitirBlock) : EmitirState
}

/**
 * Everything the review screen shows (UI-SPEC S2).
 *
 * [fieldText] is the text of each quantity field by template line id, as typed or, for a field the user has not
 * touched, as stored; [lumpSumText] is the same for a lump-sum total. [model] is `null` while [loading], after a read
 * failure ([loadFailed]) and once the draft is [gone]. [issueDate] is shown as text only: the real date is taken at issue (ISSUE-04).
 * [autosaveFailed] and [discardFailed] drive the two inline notices of the autosave slot. [committing] is `true`
 * while a commit is in flight, so the screen can disable the button and a second press cannot start another;
 * [discarding] is the same for a discard.
 *
 * [toString] is a fixed string: the model holds the customer's name and every amount.
 */
data class ReviewUiState(
    val issueDate: LocalDate,
    val loading: Boolean = true,
    val model: ReviewModel? = null,
    val fieldText: Map<Long, String> = emptyMap(),
    val lumpSumText: String = "",
    val autosaveFailed: Boolean = false,
    val discardFailed: Boolean = false,
    val emitir: EmitirState = EmitirState.Unavailable,
    val showZeroDialog: Boolean = false,
    val showDiscardDialog: Boolean = false,
    val commitError: CommitError? = null,
    val committing: Boolean = false,
    val discarding: Boolean = false,
    val gone: Boolean = false,
    val loadFailed: Boolean = false,
) {
    /** `true` while a commit or a discard runs or has succeeded: the fields and actions are disabled. */
    val inFlight: Boolean get() = committing || discarding

    override fun toString(): String = "ReviewUiState(redacted)"
}

/** One-shot navigation requests of the review screen. */
sealed interface ReviewEvent {

    /** The draft was committed as document [documentId]; show it. */
    data class OpenDocument(val documentId: Long) : ReviewEvent

    /** Leave the screen: the draft was discarded, or it no longer exists. */
    data object Back : ReviewEvent
}
