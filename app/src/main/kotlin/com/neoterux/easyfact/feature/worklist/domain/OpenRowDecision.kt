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

package com.neoterux.easyfact.feature.worklist.domain

import java.time.YearMonth

/** What a worklist row does when it is tapped or when "issue another" is chosen. */
sealed interface RowAction {

    /**
     * Opens the review of the template's draft for [month], creating the draft on first open (D-09) or resuming the
     * existing one. [confirmedSecond] is `true` only after the user confirmed the duplicate-guard dialog; the
     * repository that creates a second document refuses without it (plan 05-09).
     */
    data class OpenDraft(val templateId: Long, val month: YearMonth, val confirmedSecond: Boolean) : RowAction

    /** Opens the existing committed document; no other document is started. */
    data class OpenDocument(val documentId: Long) : RowAction

    /** Asks "issue another invoice this month?" before any draft is created (D-13). */
    data class ConfirmSecondDocument(val templateId: Long, val month: YearMonth) : RowAction

    /** Asks whether to put a skipped template back on the month's list. */
    data class ConfirmRestore(val templateId: Long, val month: YearMonth) : RowAction
}

/** The actions of a row's overflow menu. */
enum class OverflowAction {

    /** Skip the template for the month; immediate and reversible when there is no draft. */
    SKIP,

    /** Discard the month's draft. */
    DISCARD_DRAFT,

    /** Skip the month although a draft exists, which discards the draft. */
    SKIP_WITH_DRAFT,

    /** Issue a second invoice of the month after an authorized one, through the duplicate-guard dialog. */
    ISSUE_ANOTHER,
}

/**
 * What a worklist row's tap and menu mean, as one exhaustive mapping from [WorklistState] (UI-SPEC S1, "Row behaviour
 * per state").
 *
 * The guard is keyed by template and period (D-13): a row's actions concern its own template in its own month, so
 * two templates of one customer never raise the duplicate warning for each other. A document that is in progress or
 * needs attention is always opened and never replaced by a new one; the only way to a second document after an
 * authorized one is [onIssueAnother], whose [RowAction.ConfirmSecondDocument] must be confirmed before a draft
 * exists (the repository of plan 05-09 also refuses without the confirmation).
 */
object OpenRowDecision {

    /** What tapping the row does. */
    fun onTap(row: WorklistRow): RowAction = when (row.state) {
        WorklistState.DUE,
        WorklistState.DRAFT,
        -> RowAction.OpenDraft(row.template.templateId, row.month, confirmedSecond = false)
        WorklistState.IN_PROGRESS,
        WorklistState.NEEDS_ATTENTION,
        WorklistState.AUTHORIZED,
        -> RowAction.OpenDocument(checkNotNull(row.documentId) { "a committed row always names its document" })
        WorklistState.SKIPPED -> RowAction.ConfirmRestore(row.template.templateId, row.month)
    }

    /** What "issue another invoice" does: a confirmation for an authorized row, nothing for any other state. */
    fun onIssueAnother(row: WorklistRow): RowAction? = when (row.state) {
        WorklistState.AUTHORIZED -> RowAction.ConfirmSecondDocument(row.template.templateId, row.month)
        WorklistState.NEEDS_ATTENTION,
        WorklistState.DUE,
        WorklistState.DRAFT,
        WorklistState.IN_PROGRESS,
        WorklistState.SKIPPED,
        -> null
    }

    /** The overflow menu items of the row; empty when the row has no menu. */
    fun overflowActions(row: WorklistRow): List<OverflowAction> = when (row.state) {
        WorklistState.DUE -> listOf(OverflowAction.SKIP)
        WorklistState.DRAFT -> listOf(OverflowAction.DISCARD_DRAFT, OverflowAction.SKIP_WITH_DRAFT)
        WorklistState.AUTHORIZED -> listOf(OverflowAction.ISSUE_ANOTHER)
        WorklistState.IN_PROGRESS,
        WorklistState.NEEDS_ATTENTION,
        WorklistState.SKIPPED,
        -> emptyList()
    }
}
