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

package com.neoterux.easyfact.data.repository

import com.neoterux.easyfact.data.local.invoice.InvoiceStatus
import com.neoterux.easyfact.feature.invoicing.domain.OpenDraftError
import com.neoterux.easyfact.invoicing.result.Outcome
import java.math.BigDecimal
import java.time.YearMonth
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The duplicate guard (ISSUE-03, D-13, threat T-05-26) and the prefill from the last committed document (D-14),
 * both evaluated in the repository so no screen can bypass them. Real in-memory Room.
 */
class DraftGuardTest {

    private lateinit var rig: DraftRig
    private val drafts get() = rig.drafts
    private val october = YearMonth.of(2026, 10)

    @Before
    fun open() {
        rig = DraftRig()
    }

    @After
    fun close() = rig.close()

    private fun assertSame(expected: String, actual: BigDecimal?) {
        assertNotNull(actual)
        assertEquals(0, BigDecimal(expected).compareTo(actual))
    }

    @Test
    fun everyInProgressOrNeedsAttentionStatusSteersToThatDocumentEvenWhenConfirmed() = runTest {
        val statuses = listOf("SIGNED", "SUBMITTED", "RECEIVED", "RETURNED", "NOT_AUTHORIZED", "PENDING_X")
        for (status in statuses) {
            val t = rig.template()
            val document = rig.committed(t, status, "2026-10")

            assertEquals(status, Outcome.Err(OpenDraftError.UnfinishedDocument(document)), drafts.openOrCreate(t.id, october, false))
            assertEquals(status, Outcome.Err(OpenDraftError.UnfinishedDocument(document)), drafts.openOrCreate(t.id, october, true))
            assertNull(status, drafts.findDraft(t.id, october))
        }
    }

    @Test
    fun anUnfinishedDocumentOfAnotherMonthOrTemplateDoesNotBlock() = runTest {
        val t = rig.template()
        val other = rig.template()
        rig.committed(t, "SUBMITTED", "2026-09")
        rig.committed(other, "SUBMITTED", "2026-10")

        assertTrue(drafts.openOrCreate(t.id, october, false) is Outcome.Ok)
    }

    @Test
    fun anAuthorizedDocumentAsksForConfirmationAndConfirmingCreatesASecondDraft() = runTest {
        val t = rig.template()
        val authorized = rig.committed(t, InvoiceStatus.AUTHORIZED_NAME, "2026-10")

        assertEquals(Outcome.Err(OpenDraftError.AuthorizedExists(authorized)), drafts.openOrCreate(t.id, october, false))
        assertNull(drafts.findDraft(t.id, october))

        val second = drafts.openOrCreate(t.id, october, true).draftId()

        assertNotEquals(authorized, second.value)
        assertEquals(second, drafts.findDraft(t.id, october))
        val rows = rig.db.invoiceDao().forTemplateAndMonth(t.id, "2026-10")
        assertEquals(listOf(InvoiceStatus.AUTHORIZED_NAME, InvoiceStatus.DRAFT_NAME), rows.map { it.status })
        assertEquals(authorized, rows.first().id)
        assertNull(rows.first().draftKey)
    }

    @Test
    fun aSecondDraftBesideAnAuthorizedDocumentIsResumedNotForked() = runTest {
        val t = rig.template()
        rig.committed(t, InvoiceStatus.AUTHORIZED_NAME, "2026-10")
        val second = drafts.openOrCreate(t.id, october, true).draftId()

        assertEquals(second, drafts.openOrCreate(t.id, october, true).draftId())
        assertEquals(second, drafts.openOrCreate(t.id, october, false).draftId())
        assertEquals(2, rig.db.invoiceDao().forTemplateAndMonth(t.id, "2026-10").size)
    }

    @Test
    fun aNewDraftStartsFromTheLastCommittedDocumentOfTheSameTemplate() = runTest {
        val t = rig.template()
        val source = rig.committed(
            t,
            InvoiceStatus.AUTHORIZED_NAME,
            "2026-09",
            inputs = mapOf(t.first to "3", t.second to "5"),
        )

        val id = drafts.openOrCreate(t.id, october, false).draftId()

        val snapshot = drafts.observe(id).first()!!
        assertSame("3", snapshot.quantities[t.first])
        assertSame("5", snapshot.quantities[t.second])
        val prefill = snapshot.prefill!!
        assertEquals(source, prefill.invoiceId)
        assertEquals(YearMonth.of(2026, 9), prefill.month)
        assertSame("3", prefill.quantities[t.first])
        assertSame("5", prefill.quantities[t.second])
        assertEquals(source, rig.db.invoiceDao().get(id.value)!!.prefillSourceId)
    }

    @Test
    fun theLatestCommittedDocumentByCommitTimeIsTheSource() = runTest {
        val t = rig.template()
        rig.committed(t, InvoiceStatus.AUTHORIZED_NAME, "2026-08", inputs = mapOf(t.first to "1"), committedAt = 10)
        val newest = rig.committed(t, "SUBMITTED", "2026-09", inputs = mapOf(t.first to "2"), committedAt = 20)

        val snapshot = drafts.observe(drafts.openOrCreate(t.id, october, false).draftId()).first()!!

        assertEquals(newest, snapshot.prefill!!.invoiceId)
        assertSame("2", snapshot.quantities[t.first])
    }

    @Test
    fun aLineRemovedFromTheTemplateIsNotCarriedAndAnAddedLineStartsEmpty() = runTest {
        val t = rig.template()
        rig.committed(
            t,
            InvoiceStatus.AUTHORIZED_NAME,
            "2026-09",
            inputs = mapOf(t.first to "3", t.second to "5"),
        )
        val current = rig.templates.repository.get(t.id)!!
        val kept = current.lines.first()
        val saved = rig.templates.repository.save(
            templateInput(
                t.customerId,
                id = t.id,
                lines = listOf(
                    line(code = kept.codePattern, description = kept.descriptionPattern, price = "40.00", id = kept.id),
                    line(code = "{YY}{MM}-C", description = "Nueva linea", price = "10.00"),
                ),
            ),
        )
        assertTrue(saved is Outcome.Ok)
        val after = rig.templates.repository.get(t.id)!!
        val added = after.lines.single { it.id != kept.id }.id!!

        val snapshot = drafts.observe(drafts.openOrCreate(t.id, YearMonth.of(2026, 11), false).draftId()).first()!!

        assertEquals(setOf(t.first), snapshot.quantities.keys)
        assertSame("3", snapshot.quantities[t.first])
        assertNull(snapshot.quantities[added])
        assertNull(snapshot.quantities[t.second])
    }

    @Test
    fun aLumpSumTemplateCarriesTheLastTotal() = runTest {
        val t = rig.template()
        rig.committed(t, InvoiceStatus.AUTHORIZED_NAME, "2026-09", lumpSum = "450.00")

        val snapshot = drafts.observe(drafts.openOrCreate(t.id, october, false).draftId()).first()!!

        assertSame("450", snapshot.lumpSum)
        assertSame("450", snapshot.prefill!!.lumpSum)
        assertEquals("450", rig.db.invoiceDao().get(snapshot.id.value)!!.lumpSumAmount)
    }

    @Test
    fun theFirstDraftOfATemplateStartsEmptyWithNoPrefill() = runTest {
        val t = rig.template()
        rig.committed(rig.template(), InvoiceStatus.AUTHORIZED_NAME, "2026-09", inputs = mapOf(1L to "9"))

        val id = drafts.openOrCreate(t.id, october, false).draftId()

        val snapshot = drafts.observe(id).first()!!
        assertTrue(snapshot.quantities.isEmpty())
        assertNull(snapshot.lumpSum)
        assertNull(snapshot.prefill)
        assertNull(rig.db.invoiceDao().get(id.value)!!.prefillSourceId)
    }

    @Test
    fun aDraftIsNeverTheSourceOfAnotherDraft() = runTest {
        val t = rig.template()
        val earlier = drafts.openOrCreate(t.id, YearMonth.of(2026, 9), false).draftId()
        drafts.setQuantity(earlier, t.first, BigDecimal("8"))

        val snapshot = drafts.observe(drafts.openOrCreate(t.id, october, false).draftId()).first()!!

        assertNull(snapshot.prefill)
        assertTrue(snapshot.quantities.isEmpty())
    }

    @Test
    fun anArchivedCustomerCannotGetADraftFromThatPeriodOnButCanBefore() = runTest {
        val t = rig.template(customerArchivedFrom = "2026-10")

        assertEquals(Outcome.Err(OpenDraftError.CustomerArchived), drafts.openOrCreate(t.id, october, false))
        assertEquals(Outcome.Err(OpenDraftError.CustomerArchived), drafts.openOrCreate(t.id, YearMonth.of(2026, 12), false))
        assertTrue(drafts.openOrCreate(t.id, YearMonth.of(2026, 9), false) is Outcome.Ok)
        assertNull(drafts.findDraft(t.id, october))
    }

    @Test
    fun aRefusedOpenWritesNothing() = runTest {
        val t = rig.template()
        rig.committed(t, "SUBMITTED", "2026-10")
        val before = rig.db.invoiceDao().observeMonth("2026-10").first().size

        drafts.openOrCreate(t.id, october, true)

        assertEquals(before, rig.db.invoiceDao().observeMonth("2026-10").first().size)
    }
}
