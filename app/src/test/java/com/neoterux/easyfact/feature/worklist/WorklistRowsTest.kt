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

import com.neoterux.easyfact.feature.worklist.domain.RowDetail
import com.neoterux.easyfact.feature.worklist.domain.WorklistPage
import com.neoterux.easyfact.feature.worklist.domain.WorklistRecord
import com.neoterux.easyfact.feature.worklist.domain.WorklistRow
import com.neoterux.easyfact.feature.worklist.domain.WorklistState
import com.neoterux.easyfact.feature.worklist.domain.WorklistSummary
import com.neoterux.easyfact.feature.worklist.domain.WorklistTemplate
import com.neoterux.easyfact.feature.worklist.domain.derive
import com.neoterux.easyfact.feature.worklist.domain.stateOf
import java.math.BigDecimal
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every row-state, listing, archive, counting and sort rule of the worklist (D-03, D-04, D-06, D-21, OD-5). */
class WorklistRowsTest {

    private val oct = YearMonth.of(2026, 10)
    private val nov = YearMonth.of(2026, 11)
    private val dec = YearMonth.of(2026, 12)
    private val sep = YearMonth.of(2026, 9)

    private fun template(
        id: Long,
        customerName: String = "Test Customer S.A.",
        templateName: String = "Template $id",
        customerId: Long = id,
        createdIn: YearMonth = YearMonth.of(2026, 1),
        archivedFrom: YearMonth? = null,
    ) = WorklistTemplate(id, templateName, customerId, customerName, createdIn, archivedFrom)

    private fun record(
        id: Long,
        templateId: Long,
        status: String,
        hasInputs: Boolean = false,
        total: BigDecimal? = null,
    ) = WorklistRecord(id, templateId, status, hasInputs, total)

    private fun page(
        templates: List<WorklistTemplate>,
        records: List<WorklistRecord> = emptyList(),
        skipped: Set<Long> = emptySet(),
        month: YearMonth = oct,
        defaultPeriod: YearMonth = oct,
    ): WorklistPage = derive(month, defaultPeriod, templates, records, skipped)

    private fun single(
        records: List<WorklistRecord> = emptyList(),
        skipped: Boolean = false,
    ): WorklistRow = page(listOf(template(1)), records, if (skipped) setOf(1L) else emptySet()).rows.single()

    @Test
    fun everyStoredStatusMapsToOneState() {
        val expected = mapOf(
            "DRAFT" to WorklistState.DRAFT,
            "SIGNED" to WorklistState.IN_PROGRESS,
            "SUBMITTED" to WorklistState.IN_PROGRESS,
            "RECEIVED" to WorklistState.IN_PROGRESS,
            "AUTHORIZED" to WorklistState.AUTHORIZED,
            "RETURNED" to WorklistState.NEEDS_ATTENTION,
            "NOT_AUTHORIZED" to WorklistState.NEEDS_ATTENTION,
            "PENDING_X" to WorklistState.NEEDS_ATTENTION,
            "" to WorklistState.NEEDS_ATTENTION,
            "draft" to WorklistState.NEEDS_ATTENTION,
        )
        for ((stored, state) in expected) {
            assertEquals("status '$stored'", state, stateOf(stored))
        }
    }

    @Test
    fun anUnknownStoredStatusKeepsItsRowAndShowsNeedsAttention() {
        val row = single(listOf(record(7, 1, "PENDING_X")))

        assertEquals(WorklistState.NEEDS_ATTENTION, row.state)
        assertEquals(RowDetail.NeedsFix, row.detail)
        assertEquals(7L, row.documentId)
    }

    @Test
    fun precedenceWhenSeveralRecordsShareATemplateAndMonth() {
        data class Case(val name: String, val statuses: List<String>, val skipped: Boolean, val state: WorklistState)

        val cases = listOf(
            Case("authorized and a newer draft", listOf("AUTHORIZED", "DRAFT"), false, WorklistState.DRAFT),
            Case("returned and authorized", listOf("RETURNED", "AUTHORIZED"), false, WorklistState.NEEDS_ATTENTION),
            Case("submitted and draft", listOf("SUBMITTED", "DRAFT"), false, WorklistState.IN_PROGRESS),
            Case("not authorized and submitted", listOf("NOT_AUTHORIZED", "SUBMITTED"), false, WorklistState.NEEDS_ATTENTION),
            Case("authorized and skip", listOf("AUTHORIZED"), true, WorklistState.AUTHORIZED),
            Case("draft and skip", listOf("DRAFT"), true, WorklistState.DRAFT),
            Case("skip only", emptyList(), true, WorklistState.SKIPPED),
            Case("nothing", emptyList(), false, WorklistState.DUE),
        )
        for (case in cases) {
            val records = case.statuses.mapIndexed { i, s -> record(10L + i, 1, s) }
            assertEquals(case.name, case.state, single(records, case.skipped).state)
        }
    }

    @Test
    fun anAuthorizedDocumentWithANewerDraftShowsDraftAndStillCountsAsIssued() {
        val result = page(
            listOf(template(1)),
            listOf(record(10, 1, "AUTHORIZED"), record(11, 1, "DRAFT", hasInputs = true)),
        )
        val row = result.rows.single()

        assertEquals(WorklistState.DRAFT, row.state)
        assertEquals(RowDetail.AlreadyAuthorized, row.detail)
        assertEquals(11L, row.draftId)
        assertEquals(10L, row.authorizedId)
        assertNull(row.documentId)
        assertEquals(WorklistSummary(issued = 1, total = 1, pending = 0, skipped = 0), result.summary)
    }

    @Test
    fun theCountsOfOneRowOfEveryState() {
        val templates = (1L..6L).map { template(it, customerName = "Customer $it") }
        val records = listOf(
            record(1, 2, "DRAFT"),
            record(2, 3, "SUBMITTED"),
            record(3, 4, "AUTHORIZED"),
            record(4, 5, "RETURNED"),
        )
        val result = page(templates, records, skipped = setOf(6L))

        assertEquals(
            setOf(
                WorklistState.DUE,
                WorklistState.DRAFT,
                WorklistState.IN_PROGRESS,
                WorklistState.AUTHORIZED,
                WorklistState.NEEDS_ATTENTION,
                WorklistState.SKIPPED,
            ),
            result.rows.map { it.state }.toSet(),
        )
        assertEquals(WorklistSummary(issued = 3, total = 5, pending = 2, skipped = 1), result.summary)
    }

    @Test
    fun noRowsGivesAllZeroCounts() {
        assertEquals(WorklistSummary(issued = 0, total = 0, pending = 0, skipped = 0), page(emptyList()).summary)
    }

    @Test
    fun anUnknownStatusIsCountedAsIssuedButNeverAsAuthorized() {
        val result = page(listOf(template(1)), listOf(record(1, 1, "PENDING_X")))

        assertEquals(WorklistSummary(issued = 1, total = 1, pending = 0, skipped = 0), result.summary)
        assertEquals(WorklistState.NEEDS_ATTENTION, result.rows.single().state)
    }

    @Test
    fun twoTemplatesOfOneCustomerAreTwoRowsSortedByTemplateName() {
        val result = page(
            listOf(
                template(1, customerName = "Test Customer S.A.", templateName = "Zeta", customerId = 5),
                template(2, customerName = "Test Customer S.A.", templateName = "Alpha", customerId = 5),
            ),
        )

        assertEquals(listOf("Alpha", "Zeta"), result.rows.map { it.template.templateName })
        assertEquals(2, result.summary.total)
    }

    @Test
    fun listingInThePastDependsOnWhenTheTemplateWasCreated() {
        val t = template(1, createdIn = nov)

        assertEquals(1, page(listOf(t), month = oct, defaultPeriod = oct).rows.size)
        assertEquals(1, page(listOf(t), month = nov, defaultPeriod = oct).rows.size)
        assertEquals(1, page(listOf(t), month = dec, defaultPeriod = oct).rows.size)
        assertTrue(page(listOf(t), month = sep, defaultPeriod = oct).rows.isEmpty())
    }

    @Test
    fun aTemplateCreatedInAMonthIsListedInThatMonthWhenItIsInThePast() {
        val t = template(1, createdIn = sep)

        assertEquals(WorklistState.DUE, page(listOf(t), month = sep, defaultPeriod = nov).rows.single().state)
    }

    @Test
    fun aPastMonthBeforeCreationListsTheTemplateWhenItHasASkipOrARecord() {
        val t = template(1, createdIn = nov)

        val withSkip = page(listOf(t), skipped = setOf(1L), month = sep, defaultPeriod = oct)
        assertEquals(WorklistState.SKIPPED, withSkip.rows.single().state)

        val withRecord = page(listOf(t), listOf(record(1, 1, "AUTHORIZED")), month = sep, defaultPeriod = oct)
        assertEquals(WorklistState.AUTHORIZED, withRecord.rows.single().state)
    }

    @Test
    fun anArchivedCustomersTemplatesAreListedOnlyBeforeThePeriodOfTheArchive() {
        val t = template(1, archivedFrom = nov)

        assertEquals(1, page(listOf(t), month = oct, defaultPeriod = oct).rows.size)
        assertTrue(page(listOf(t), month = nov, defaultPeriod = oct).rows.isEmpty())
        assertTrue(page(listOf(t), month = dec, defaultPeriod = oct).rows.isEmpty())
    }

    @Test
    fun anArchivedTemplateWithADocumentOrDraftStaysListedInThatMonth() {
        val t = template(1, archivedFrom = nov)

        for (status in listOf("AUTHORIZED", "DRAFT", "RETURNED", "SUBMITTED")) {
            val result = page(listOf(t), listOf(record(1, 1, status)), month = nov, defaultPeriod = oct)
            assertEquals(status, 1, result.rows.size)
        }
        assertTrue(page(listOf(t), listOf(record(1, 1, "AUTHORIZED")), month = dec, defaultPeriod = oct).rows.size == 1)
    }

    @Test
    fun aSkipAloneDoesNotKeepAnArchivedTemplateListed() {
        val t = template(1, archivedFrom = nov)

        assertTrue(page(listOf(t), skipped = setOf(1L), month = nov, defaultPeriod = oct).rows.isEmpty())
    }

    @Test
    fun detailLines() {
        assertEquals(RowDetail.InputsSaved, single(listOf(record(1, 1, "DRAFT", hasInputs = true))).detail)
        assertEquals(RowDetail.NoInputsYet, single(listOf(record(1, 1, "DRAFT", hasInputs = false))).detail)
        assertEquals(
            RowDetail.Total(BigDecimal("40.00")),
            single(listOf(record(1, 1, "AUTHORIZED", total = BigDecimal("40.00")))).detail,
        )
        assertEquals(RowDetail.None, single(listOf(record(1, 1, "AUTHORIZED", total = null))).detail)
        assertEquals(RowDetail.SkippedIn(oct), single(skipped = true).detail)
        assertEquals(RowDetail.Processing, single(listOf(record(1, 1, "RECEIVED"))).detail)
        assertEquals(RowDetail.NeedsFix, single(listOf(record(1, 1, "NOT_AUTHORIZED"))).detail)
        assertEquals(RowDetail.None, single().detail)
    }

    @Test
    fun theDocumentAndDraftIdsFollowTheState() {
        val due = single()
        assertNull(due.documentId)
        assertNull(due.draftId)
        assertNull(due.authorizedId)

        val draft = single(listOf(record(4, 1, "DRAFT")))
        assertNull(draft.documentId)
        assertEquals(4L, draft.draftId)

        val authorized = single(listOf(record(5, 1, "AUTHORIZED"), record(9, 1, "AUTHORIZED")))
        assertEquals(9L, authorized.documentId)
        assertEquals(9L, authorized.authorizedId)

        val skipped = single(skipped = true)
        assertNull(skipped.documentId)
    }

    @Test
    fun rowsSortByStateThenCustomerThenTemplate() {
        val templates = listOf(
            template(1, customerName = "Zed Customer", templateName = "T"),
            template(2, customerName = "Alpha Customer", templateName = "T"),
            template(3, customerName = "Alpha Customer", templateName = "A"),
            template(4, customerName = "Mid Customer", templateName = "T"),
            template(5, customerName = "Beta Customer", templateName = "T"),
            template(6, customerName = "Gamma Customer", templateName = "T"),
        )
        val records = listOf(
            record(1, 4, "RETURNED"),
            record(2, 5, "AUTHORIZED"),
            record(3, 6, "SUBMITTED"),
        )
        val result = page(templates, records, skipped = setOf(1L))

        assertEquals(
            listOf(4L, 3L, 2L, 6L, 5L, 1L),
            result.rows.map { it.template.templateId },
        )
        assertEquals(
            listOf(
                WorklistState.NEEDS_ATTENTION,
                WorklistState.DUE,
                WorklistState.DUE,
                WorklistState.IN_PROGRESS,
                WorklistState.AUTHORIZED,
                WorklistState.SKIPPED,
            ),
            result.rows.map { it.state },
        )
    }

    @Test
    fun skippedRowsAreNotInTheTotalButAreCounted() {
        val result = page(listOf(template(1), template(2)), skipped = setOf(1L, 2L))

        assertEquals(WorklistSummary(issued = 0, total = 0, pending = 0, skipped = 2), result.summary)
    }

    @Test
    fun noTypeHoldingANameOrAnAmountPrintsIt() {
        val row = single(listOf(record(1, 1, "AUTHORIZED", total = BigDecimal("123.45"))))
        val printed = listOf(
            row.toString(),
            row.template.toString(),
            record(1, 1, "AUTHORIZED", total = BigDecimal("123.45")).toString(),
            RowDetail.Total(BigDecimal("123.45")).toString(),
        )
        for (text in printed) {
            assertFalse(text, text.contains("Test Customer"))
            assertFalse(text, text.contains("123.45"))
        }
    }
}
