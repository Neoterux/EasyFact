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

package com.neoterux.easyfact.feature.worklist.ui

import com.neoterux.easyfact.feature.worklist.domain.WorklistPage
import com.neoterux.easyfact.feature.worklist.domain.WorklistRow
import com.neoterux.easyfact.invoicing.setup.ReadinessItemId
import java.time.YearMonth

/** Why the month's list has nothing to show instead of rows (UI-SPEC S1, empty and edge states). */
enum class EmptyKind {
    /** No customer other than consumidor final exists. */
    NO_CUSTOMERS,

    /** There are customers and no template. */
    NO_TEMPLATES,

    /** A month before the default period lists no template: none existed then and none has a record. */
    PAST_MONTH_EMPTY,
}

/** The row actions that write, named so a failure can say which one did not work. */
enum class RowActionKind { OPEN, SKIP, RESTORE, DISCARD, ISSUE_ANOTHER }

/**
 * A row action that did not work (UI-SPEC S1 failure slot). The row is left as it was, so repeating the same tap or
 * menu item is the retry.
 */
data class RowFailure(val action: RowActionKind, val templateName: String) {
    override fun toString(): String = "RowFailure(redacted)"
}

/** A confirmation the screen shows before a row action writes. Every case carries the row it was asked about. */
sealed interface WorklistDialog {
    val row: WorklistRow

    /** "Issue another invoice this month?" after an authorized document (D-13). */
    data class DuplicateGuard(override val row: WorklistRow) : WorklistDialog

    /** "Bill this month again?" on a skipped row. */
    data class RestoreSkipped(override val row: WorklistRow) : WorklistDialog

    /** "Do not bill this month?" on a row that has a draft, which the skip discards. */
    data class SkipWithDraft(override val row: WorklistRow) : WorklistDialog

    /** "Discard the draft?" */
    data class DiscardDraft(override val row: WorklistRow) : WorklistDialog
}

/**
 * Everything the Facturas screen draws. While [loading] is `true` the screen draws nothing: neither the period nor
 * the rows are known yet; [loadFailed] replaces the list with the read-failure notice. [toString] is a fixed
 * string so a stray log line never prints a customer's name.
 */
data class WorklistUiState(
    val loading: Boolean = true,
    val month: YearMonth = YearMonth.of(1970, 1),
    val canGoNext: Boolean = false,
    val page: WorklistPage? = null,
    val missingSetup: List<ReadinessItemId> = emptyList(),
    val emptyKind: EmptyKind? = null,
    val failure: RowFailure? = null,
    val dialog: WorklistDialog? = null,
    val loadFailed: Boolean = false,
) {
    override fun toString(): String = "WorklistUiState(redacted)"
}

/** What the screen's route must navigate to, delivered once. */
sealed interface WorklistEvent {

    /** Open the review of the draft of [templateId] for [yearMonth] (`yyyy-MM`). */
    data class OpenReview(val templateId: Long, val yearMonth: String) : WorklistEvent

    /** Open the committed document [documentId]. */
    data class OpenDocument(val documentId: Long) : WorklistEvent
}
