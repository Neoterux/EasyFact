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

package com.neoterux.easyfact.feature.worklist

import com.neoterux.easyfact.feature.worklist.domain.OpenRowDecision
import com.neoterux.easyfact.feature.worklist.domain.OverflowAction
import com.neoterux.easyfact.feature.worklist.domain.RowAction
import com.neoterux.easyfact.feature.worklist.domain.WorklistRecord
import com.neoterux.easyfact.feature.worklist.domain.WorklistRow
import com.neoterux.easyfact.feature.worklist.domain.WorklistState
import com.neoterux.easyfact.feature.worklist.domain.WorklistTemplate
import com.neoterux.easyfact.feature.worklist.domain.derive
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What a row's tap, "issue another" and overflow menu mean for each state (D-13, T-05-24). */
class OpenRowDecisionTest {

    private val month = YearMonth.of(2026, 10)

    private fun template(id: Long, customerId: Long = 1) = WorklistTemplate(
        templateId = id,
        templateName = "Template $id",
        customerId = customerId,
        customerName = "Test Customer S.A.",
        createdIn = YearMonth.of(2026, 1),
        customerArchivedFrom = null,
    )

    /** One derived row of template 1 for [status] (a stored status), or a skipped / due row when it is `null`. */
    private fun row(status: String?, skipped: Boolean = false): WorklistRow {
        val records = listOfNotNull(status?.let { WorklistRecord(41, 1, it, hasInputs = false, authorizedTotal = null) })
        return derive(month, month, listOf(template(1)), records, if (skipped) setOf(1L) else emptySet()).rows.single()
    }

    private val byState: Map<WorklistState, WorklistRow> by lazy {
        mapOf(
            WorklistState.DUE to row(null),
            WorklistState.DRAFT to row("DRAFT"),
            WorklistState.IN_PROGRESS to row("SUBMITTED"),
            WorklistState.NEEDS_ATTENTION to row("RETURNED"),
            WorklistState.AUTHORIZED to row("AUTHORIZED"),
            WorklistState.SKIPPED to row(null, skipped = true),
        )
    }

    @Test
    fun everyStateIsCovered() {
        assertEquals(WorklistState.entries.toSet(), byState.keys)
        for ((state, row) in byState) assertEquals(state, row.state)
    }

    @Test
    fun aDueRowOpensTheDraftWithoutAConfirmation() {
        assertEquals(RowAction.OpenDraft(1, month, confirmedSecond = false), OpenRowDecision.onTap(byState.getValue(WorklistState.DUE)))
    }

    @Test
    fun aDraftRowResumesTheDraft() {
        assertEquals(RowAction.OpenDraft(1, month, confirmedSecond = false), OpenRowDecision.onTap(byState.getValue(WorklistState.DRAFT)))
    }

    @Test
    fun inProgressNeedsAttentionAndAuthorizedOpenTheExistingDocument() {
        for (state in listOf(WorklistState.IN_PROGRESS, WorklistState.NEEDS_ATTENTION, WorklistState.AUTHORIZED)) {
            assertEquals(state.name, RowAction.OpenDocument(41), OpenRowDecision.onTap(byState.getValue(state)))
        }
    }

    @Test
    fun aSkippedRowAsksToRestore() {
        assertEquals(RowAction.ConfirmRestore(1, month), OpenRowDecision.onTap(byState.getValue(WorklistState.SKIPPED)))
    }

    @Test
    fun onlyAnAuthorizedRowCanIssueAnotherAndOnlyThroughAConfirmation() {
        assertEquals(
            RowAction.ConfirmSecondDocument(1, month),
            OpenRowDecision.onIssueAnother(byState.getValue(WorklistState.AUTHORIZED)),
        )
        for (state in WorklistState.entries - WorklistState.AUTHORIZED) {
            assertNull(state.name, OpenRowDecision.onIssueAnother(byState.getValue(state)))
        }
    }

    @Test
    fun noTapStartsASecondDocumentWithoutTheConfirmation() {
        for ((state, row) in byState) {
            val action = OpenRowDecision.onTap(row)
            if (action is RowAction.OpenDraft) assertEquals(state.name, false, action.confirmedSecond)
        }
    }

    @Test
    fun theOverflowMenuOfEachState() {
        val expected = mapOf(
            WorklistState.DUE to listOf(OverflowAction.SKIP),
            WorklistState.DRAFT to listOf(OverflowAction.DISCARD_DRAFT, OverflowAction.SKIP_WITH_DRAFT),
            WorklistState.AUTHORIZED to listOf(OverflowAction.ISSUE_ANOTHER),
            WorklistState.IN_PROGRESS to emptyList(),
            WorklistState.NEEDS_ATTENTION to emptyList(),
            WorklistState.SKIPPED to emptyList(),
        )
        for ((state, actions) in expected) {
            assertEquals(state.name, actions, OpenRowDecision.overflowActions(byState.getValue(state)))
        }
    }

    @Test
    fun anAuthorizedTemplateDoesNotMakeASiblingTemplateOfTheSameCustomerAskForAConfirmation() {
        val templates = listOf(template(1, customerId = 9), template(2, customerId = 9))
        val records = listOf(WorklistRecord(50, 1, "AUTHORIZED", hasInputs = false, authorizedTotal = null))
        val rows = derive(month, month, templates, records, emptySet()).rows.associateBy { it.template.templateId }

        assertEquals(RowAction.OpenDocument(50), OpenRowDecision.onTap(rows.getValue(1)))
        assertEquals(RowAction.OpenDraft(2, month, confirmedSecond = false), OpenRowDecision.onTap(rows.getValue(2)))
    }
}
