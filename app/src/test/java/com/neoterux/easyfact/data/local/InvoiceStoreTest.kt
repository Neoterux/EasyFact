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

package com.neoterux.easyfact.data.local

import androidx.room3.Room
import androidx.room3.useWriterConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.neoterux.easyfact.data.local.customer.CustomerEntity
import com.neoterux.easyfact.data.local.invoice.InvoiceEntity
import com.neoterux.easyfact.data.local.invoice.InvoiceLineInputEntity
import com.neoterux.easyfact.data.local.invoice.InvoiceStatus
import com.neoterux.easyfact.data.local.invoice.isCommitted
import com.neoterux.easyfact.data.local.template.InvoiceTemplateEntity
import com.neoterux.easyfact.data.local.template.TemplateLineEntity
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The invoice table's draft-key uniqueness, foreign keys and draft-only writes (D-08, D-09, D-10, D-21). */
class InvoiceStoreTest {

    private lateinit var db: AppDatabase
    private var customerId = 0L
    private var templateId = 0L
    private var lineId = 0L

    @Before
    fun open() = runBlocking {
        db = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
        customerId = db.customerDao().insert(
            CustomerEntity(
                identificationType = "04",
                identification = SyntheticIdNumbers.privateRuc(2),
                legalName = "Test Customer S.A.",
                billingEmail = "billing@example.com",
                createdAt = 1,
                updatedAt = 1,
            ),
        )
        templateId = db.templateDao().insertTemplate(template(customerId))
        lineId = db.templateDao().insertLine(line(templateId))
    }

    @After
    fun close() = db.close()

    /** A statement through the writer connection, bypassing the DAO, so a constraint is judged by the schema alone. */
    private suspend fun rawWrite(sql: String) {
        db.useWriterConnection { connection -> connection.usePrepared(sql) { statement -> statement.step() } }
    }

    /**
     * The host-JVM stub of the platform exception drops its message (STATE 04-07), so the kind of failure
     * cannot be read from it. Each refusal is therefore paired with a control that succeeds for the same
     * statement shape, and the foreign-key pragma is read back directly.
     */
    private fun assertRefused(failure: Throwable) {
        assertTrue("unexpected failure type: $failure", failure is android.database.SQLException)
    }

    private fun template(forCustomer: Long) = InvoiceTemplateEntity(
        customerId = forCustomer,
        name = "Test Template",
        strategy = "ITEMISED",
        paymentMethod = "20",
        createdAt = 2,
        updatedAt = 2,
    )

    private fun line(forTemplate: Long) = TemplateLineEntity(
        templateId = forTemplate,
        position = 0,
        codePattern = "CODE-{YY}{MM}",
        descriptionPattern = "Service {MONTH_NAME}",
        unitPrice = "10.00",
        ivaCode = "0",
    )

    private fun draft(month: String, template: Long = templateId) = InvoiceEntity(
        templateId = template,
        customerId = customerId,
        yearMonth = month,
        status = InvoiceStatus.DRAFT_NAME,
        draftKey = InvoiceEntity.draftKeyOf(template, month),
        createdAt = 5,
        updatedAt = 5,
    )

    private fun committed(month: String, status: InvoiceStatus, committedAt: Long = 9) = InvoiceEntity(
        templateId = templateId,
        customerId = customerId,
        yearMonth = month,
        status = status.name,
        draftKey = null,
        createdAt = 5,
        updatedAt = 5,
        committedAt = committedAt,
    )

    @Test
    fun twoCommittedRowsAndOneDraftShareATemplateAndMonth() = runBlocking {
        val dao = db.invoiceDao()

        dao.insertDraftOrIgnore(committed("2026-10", InvoiceStatus.AUTHORIZED))
        dao.insertDraftOrIgnore(committed("2026-10", InvoiceStatus.AUTHORIZED))
        val draftId = dao.insertDraftOrIgnore(draft("2026-10"))

        assertTrue(draftId > 0)
        assertEquals(3, dao.forTemplateAndMonth(templateId, "2026-10").size)
        assertEquals(draftId, dao.draftByKey(InvoiceEntity.draftKeyOf(templateId, "2026-10"))?.id)
    }

    @Test
    fun aSecondDraftWithTheSameKeyIsRefusedOnEveryPath() = runBlocking {
        val dao = db.invoiceDao()
        dao.insertDraftOrIgnore(draft("2026-10"))

        assertEquals(-1L, dao.insertDraftOrIgnore(draft("2026-10")))
        val countBefore = dao.forTemplateAndMonth(templateId, "2026-10").size

        // The raw ABORT path: a plain insert of the same key through the writer connection must fail, while
        // the same statement with a free key (the control) succeeds.
        rawWrite("INSERT INTO invoice (template_id, customer_id, year_month, status, draft_key, created_at, " +
            "updated_at) VALUES ($templateId, $customerId, '2026-12', 'DRAFT', 'free-key', 1, 1)")
        val failure = assertThrows(Exception::class.java) {
            runBlocking {
                rawWrite("INSERT INTO invoice (template_id, customer_id, year_month, status, " +
                    "draft_key, created_at, updated_at) VALUES ($templateId, $customerId, '2026-10', 'DRAFT', " +
                    "'${InvoiceEntity.draftKeyOf(templateId, "2026-10")}', 1, 1)")
            }
        }
        assertRefused(failure)
        assertEquals(countBefore, dao.forTemplateAndMonth(templateId, "2026-10").size)
        assertEquals(1, dao.forTemplateAndMonth(templateId, "2026-12").size)
    }

    @Test
    fun theForeignKeyPragmaIsOn() = runBlocking {
        val enabled = db.useWriterConnection { connection ->
            connection.usePrepared("PRAGMA foreign_keys") { statement ->
                statement.step()
                statement.getLong(0)
            }
        }
        assertEquals(1L, enabled)
    }

    @Test
    fun aDraftOfAnotherMonthCoexists() = runBlocking {
        val dao = db.invoiceDao()

        val october = dao.insertDraftOrIgnore(draft("2026-10"))
        val november = dao.insertDraftOrIgnore(draft("2026-11"))

        assertTrue(october > 0 && november > 0 && october != november)
    }

    @Test
    fun aLineOfAMissingTemplateIsRefused() = runBlocking<Unit> {
        assertTrue(db.templateDao().insertLine(line(templateId)) > 0)
        val failure = assertThrows(Exception::class.java) { runBlocking { db.templateDao().insertLine(line(9_999)) } }
        assertRefused(failure)
    }

    @Test
    fun aTemplateOfAMissingCustomerIsRefused() = runBlocking<Unit> {
        assertTrue(db.templateDao().insertTemplate(template(customerId)) > 0)
        val failure = assertThrows(Exception::class.java) {
            runBlocking { db.templateDao().insertTemplate(template(9_999)) }
        }
        assertRefused(failure)
    }

    @Test
    fun deleteDraftRemovesADraftAndItsInputsButNeverACommittedRow() = runBlocking {
        val dao = db.invoiceDao()
        val committedId = dao.insertDraftOrIgnore(committed("2026-09", InvoiceStatus.AUTHORIZED))
        dao.putInputs(listOf(InvoiceLineInputEntity(committedId, lineId, "2")))
        val draftId = dao.insertDraftOrIgnore(draft("2026-10"))
        dao.putInput(draftId, lineId, "4")

        assertEquals(0, dao.deleteDraft(committedId))
        assertNotNull(dao.get(committedId))
        assertEquals(1, dao.inputs(committedId).size)

        assertEquals(1, dao.deleteDraft(draftId))
        assertNull(dao.get(draftId))
        assertTrue(dao.inputs(draftId).isEmpty())
    }

    @Test
    fun deleteDraftInputsForLinesLeavesTheCommittedInputs() = runBlocking {
        val dao = db.invoiceDao()
        val committedId = dao.insertDraftOrIgnore(committed("2026-09", InvoiceStatus.AUTHORIZED))
        dao.putInputs(listOf(InvoiceLineInputEntity(committedId, lineId, "2")))
        val draftId = dao.insertDraftOrIgnore(draft("2026-10"))
        dao.putInput(draftId, lineId, "4")

        assertEquals(1, dao.deleteDraftInputsForLines(listOf(lineId)))

        assertTrue(dao.inputs(draftId).isEmpty())
        assertEquals(listOf(InvoiceLineInputEntity(committedId, lineId, "2")), dao.inputs(committedId))
    }

    @Test
    fun aCommittedRowRefusesEveryDraftOnlyWrite() = runBlocking {
        val dao = db.invoiceDao()
        val committedId = dao.insertDraftOrIgnore(committed("2026-09", InvoiceStatus.SUBMITTED))

        assertEquals(0, dao.setLumpSum(committedId, "50.00", 7))
        assertEquals(0, dao.touch(committedId, 7))
        dao.putInput(committedId, lineId, "1")
        assertTrue(dao.inputs(committedId).isEmpty())
        assertNull(dao.get(committedId)?.lumpSumAmount)
        assertEquals(5L, dao.get(committedId)?.updatedAt)
    }

    @Test
    fun setLumpSumAndTouchWriteADraft() = runBlocking {
        val dao = db.invoiceDao()
        val draftId = dao.insertDraftOrIgnore(draft("2026-10"))

        assertEquals(1, dao.setLumpSum(draftId, "50.00", 7))
        assertEquals("50.00", dao.get(draftId)?.lumpSumAmount)
        assertEquals(1, dao.touch(draftId, 8))
        assertEquals(8L, dao.get(draftId)?.updatedAt)
    }

    @Test
    fun theStatusEnumKnowsItsStoredNames() {
        assertEquals(InvoiceStatus.AUTHORIZED, InvoiceStatus.fromStored("AUTHORIZED"))
        assertNull(InvoiceStatus.fromStored("PENDING_X"))
        assertFalse(InvoiceStatus.DRAFT.isCommitted)
        assertTrue(InvoiceStatus.RETURNED.isCommitted)
        assertEquals(InvoiceStatus.DRAFT.name, InvoiceStatus.DRAFT_NAME)
        assertEquals(InvoiceStatus.AUTHORIZED.name, InvoiceStatus.AUTHORIZED_NAME)
    }

    @Test
    fun unfinishedAndCommittedCountsFollowTheStatus() = runBlocking {
        val dao = db.invoiceDao()
        dao.insertDraftOrIgnore(draft("2026-10"))
        dao.insertDraftOrIgnore(committed("2026-09", InvoiceStatus.SUBMITTED))
        dao.insertDraftOrIgnore(committed("2026-08", InvoiceStatus.RETURNED))
        dao.insertDraftOrIgnore(committed("2026-07", InvoiceStatus.AUTHORIZED))
        rawWrite(
            "INSERT INTO invoice (template_id, customer_id, year_month, status, draft_key, created_at, updated_at) " +
                "VALUES ($templateId, $customerId, '2026-06', 'PENDING_X', NULL, 1, 1)",
        )

        assertEquals(4, dao.countUnfinishedForCustomer(customerId))
        assertEquals(4, dao.countCommittedForTemplate(templateId))
    }

    @Test
    fun theLastCommittedDocumentIgnoresDraftsAndOrdersByCommitTime() = runBlocking {
        val dao = db.invoiceDao()
        dao.insertDraftOrIgnore(draft("2026-10"))
        dao.insertDraftOrIgnore(committed("2026-08", InvoiceStatus.AUTHORIZED, committedAt = 20))
        val newest = dao.insertDraftOrIgnore(committed("2026-09", InvoiceStatus.AUTHORIZED, committedAt = 30))

        assertEquals(newest, dao.lastCommittedForTemplate(templateId)?.id)
    }
}
