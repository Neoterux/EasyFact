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
import com.neoterux.easyfact.feature.invoicing.domain.DraftId
import com.neoterux.easyfact.feature.invoicing.domain.DraftNumbers
import com.neoterux.easyfact.feature.invoicing.domain.DraftWriteError
import com.neoterux.easyfact.feature.invoicing.domain.OpenDraftError
import com.neoterux.easyfact.feature.invoicing.domain.SkipError
import com.neoterux.easyfact.invoicing.result.Outcome
import java.math.BigDecimal
import java.time.YearMonth
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Draft get-or-create, autosave and observation (ISSUE-02, D-09, D-10) on a real in-memory Room database.
 * Quantities are compared with compareTo, never equals (research Pitfall 12).
 */
class DraftStoreTest {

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
    fun tracer_aDraftIsCreatedOnceAQuantityIsSavedAndASecondOpenResumesIt() = runTest {
        val t = rig.template()

        val first = drafts.openOrCreate(t.id, october, false).draftId()
        assertTrue(drafts.setQuantity(first, t.first, BigDecimal("3")) is Outcome.Ok)
        val second = drafts.openOrCreate(t.id, october, false).draftId()

        assertEquals(first, second)
        val snapshot = drafts.observe(first).first()!!
        assertSame("3", snapshot.quantities[t.first])
        assertNull(snapshot.lumpSum)
        assertNull(snapshot.prefill)
        assertEquals(1, rig.db.invoiceDao().observeMonth("2026-10").first().size)
    }

    @Test
    fun theDraftRowCarriesItsKeyAndTheTemplatesCustomer() = runTest {
        val t = rig.template()

        val id = drafts.openOrCreate(t.id, october, false).draftId()

        val row = rig.db.invoiceDao().get(id.value)!!
        assertEquals("DRAFT", row.status)
        assertEquals("${t.id}:2026-10", row.draftKey)
        assertEquals(t.customerId, row.customerId)
        assertEquals("2026-10", row.yearMonth)
        assertEquals(rig.clock.millis(), row.createdAt)
    }

    @Test
    fun aQuantityIsStoredAsCanonicalPlainTextAndNullClearsIt() = runTest {
        val t = rig.template()
        val id = drafts.openOrCreate(t.id, october, false).draftId()

        drafts.setQuantity(id, t.first, BigDecimal("12.50"))
        assertEquals(listOf("12.5"), rig.db.invoiceDao().inputs(id.value).map { it.quantity })
        drafts.setQuantity(id, t.first, BigDecimal("3.00"))
        assertEquals(listOf("3"), rig.db.invoiceDao().inputs(id.value).map { it.quantity })
        drafts.setQuantity(id, t.first, BigDecimal.ZERO)
        assertEquals(listOf("0"), rig.db.invoiceDao().inputs(id.value).map { it.quantity })

        assertTrue(drafts.setQuantity(id, t.first, null) is Outcome.Ok)
        assertTrue(rig.db.invoiceDao().inputs(id.value).isEmpty())
        assertTrue(drafts.observe(id).first()!!.quantities.isEmpty())
    }

    @Test
    fun canonicalTextIsPlainAndRoundTripsByCompareTo() {
        assertEquals("12.5", DraftNumbers.toStored(BigDecimal("12.50")))
        assertEquals("1000", DraftNumbers.toStored(BigDecimal("1E+3")))
        assertEquals("0", DraftNumbers.toStored(BigDecimal("0.00")))
        assertEquals("450", DraftNumbers.toStored(BigDecimal("450.00")))
        assertEquals(0, BigDecimal("12.50").compareTo(DraftNumbers.fromStored("12.5")))
        assertNull(DraftNumbers.fromStored("abc"))
        assertNull(DraftNumbers.fromStored(""))
    }

    @Test
    fun theLumpSumIsSavedAndClearedAndTouchesTheDraft() = runTest {
        val t = rig.template()
        val id = drafts.openOrCreate(t.id, october, false).draftId()

        assertTrue(drafts.setLumpSum(id, BigDecimal("450.00")) is Outcome.Ok)
        assertSame("450", drafts.observe(id).first()!!.lumpSum)
        assertTrue(drafts.setLumpSum(id, null) is Outcome.Ok)
        assertNull(drafts.observe(id).first()!!.lumpSum)
    }

    @Test
    fun findDraftReturnsTheDraftOfThatMonthOnly() = runTest {
        val t = rig.template()
        val id = drafts.openOrCreate(t.id, october, false).draftId()

        assertEquals(id, drafts.findDraft(t.id, october))
        assertNull(drafts.findDraft(t.id, YearMonth.of(2026, 11)))
    }

    @Test
    fun anUnknownTemplateIsRefused() = runTest {
        val outcome = drafts.openOrCreate(9999, october, false)

        assertEquals(Outcome.Err(OpenDraftError.TemplateNotFound), outcome)
    }

    @Test
    fun aDraftOfAnotherMonthIsADifferentDraft() = runTest {
        val t = rig.template()

        val a = drafts.openOrCreate(t.id, october, false).draftId()
        val b = drafts.openOrCreate(t.id, YearMonth.of(2026, 11), false).draftId()

        assertTrue(a != b)
    }

    @Test
    fun theSnapshotNeverPrintsItsContents() = runTest {
        val t = rig.template()
        val id = drafts.openOrCreate(t.id, october, false).draftId()
        drafts.setQuantity(id, t.first, BigDecimal("7"))

        assertEquals("DraftSnapshot(redacted)", drafts.observe(id).first().toString())
    }

    @Test
    fun discardRemovesTheDraftAndItsInputs() = runTest {
        val t = rig.template()
        val id = drafts.openOrCreate(t.id, october, false).draftId()
        drafts.setQuantity(id, t.first, BigDecimal("3"))

        assertTrue(drafts.discard(id) is Outcome.Ok)

        assertNull(rig.db.invoiceDao().get(id.value))
        assertTrue(rig.db.invoiceDao().inputs(id.value).isEmpty())
        assertNull(drafts.findDraft(t.id, october))
        assertNull(drafts.observe(id).first())
        assertTrue(drafts.openOrCreate(t.id, october, false) is Outcome.Ok)
    }

    @Test
    fun aCommittedDocumentRefusesEveryWriteAndIsLeftUntouched() = runTest {
        val t = rig.template()
        val source = rig.committed(t, InvoiceStatus.AUTHORIZED_NAME, "2026-09", inputs = mapOf(t.first to "3"), lumpSum = "10")
        val committed = DraftId(source)

        assertEquals(Outcome.Err(DraftWriteError.NotADraft), drafts.discard(committed))
        assertEquals(Outcome.Err(DraftWriteError.NotADraft), drafts.setQuantity(committed, t.first, BigDecimal("9")))
        assertEquals(Outcome.Err(DraftWriteError.NotADraft), drafts.setQuantity(committed, t.second, BigDecimal("9")))
        assertEquals(Outcome.Err(DraftWriteError.NotADraft), drafts.setQuantity(committed, t.first, null))
        assertEquals(Outcome.Err(DraftWriteError.NotADraft), drafts.setLumpSum(committed, BigDecimal("99")))

        val row = rig.db.invoiceDao().get(committed.value)!!
        assertEquals(InvoiceStatus.AUTHORIZED_NAME, row.status)
        assertEquals("10", row.lumpSumAmount)
        assertEquals(5L, row.updatedAt)
        val inputs = rig.db.invoiceDao().inputs(committed.value)
        assertEquals(listOf(t.first to "3"), inputs.map { it.templateLineId to it.quantity })
        assertNull(drafts.observe(committed).first())
    }

    @Test
    fun writesToAMissingDocumentAreNotADraft() = runTest {
        assertEquals(Outcome.Err(DraftWriteError.NotADraft), drafts.setQuantity(DraftId(404), 1, BigDecimal.ONE))
        assertEquals(Outcome.Err(DraftWriteError.NotADraft), drafts.setLumpSum(DraftId(404), BigDecimal.ONE))
        assertEquals(Outcome.Err(DraftWriteError.NotADraft), drafts.discard(DraftId(404)))
    }

    @Test
    fun aNegativeAmountIsRefusedAndStoresNothing() = runTest {
        val t = rig.template()
        val id = drafts.openOrCreate(t.id, october, false).draftId()
        drafts.setQuantity(id, t.first, BigDecimal("2"))

        assertEquals(Outcome.Err(DraftWriteError.Negative), drafts.setQuantity(id, t.first, BigDecimal("-1")))
        assertEquals(Outcome.Err(DraftWriteError.Negative), drafts.setLumpSum(id, BigDecimal("-0.01")))

        val snapshot = drafts.observe(id).first()!!
        assertSame("2", snapshot.quantities[t.first])
        assertNull(snapshot.lumpSum)
        assertTrue(drafts.setLumpSum(id, BigDecimal.ZERO) is Outcome.Ok)
    }

    @Test
    fun skippingAMonthWithNoDraftStoresASkip() = runTest {
        val t = rig.template()

        assertTrue(drafts.skip(t.id, october, false) is Outcome.Ok)

        val skip = rig.db.invoiceDao().skip(t.id, "2026-10")!!
        assertEquals(rig.clock.millis(), skip.skippedAt)
    }

    @Test
    fun skippingWithADraftNeedsTheUsersAgreementAndThenReplacesTheDraft() = runTest {
        val t = rig.template()
        val id = drafts.openOrCreate(t.id, october, false).draftId()
        drafts.setQuantity(id, t.first, BigDecimal("3"))

        assertEquals(Outcome.Err(SkipError.DraftExists), drafts.skip(t.id, october, false))
        assertNull(rig.db.invoiceDao().skip(t.id, "2026-10"))
        assertNotNull(rig.db.invoiceDao().get(id.value))

        assertTrue(drafts.skip(t.id, october, true) is Outcome.Ok)

        assertNull(rig.db.invoiceDao().get(id.value))
        assertTrue(rig.db.invoiceDao().inputs(id.value).isEmpty())
        assertNotNull(rig.db.invoiceDao().skip(t.id, "2026-10"))
    }

    @Test
    fun skippingAMonthWithACommittedDocumentIsRefusedWhateverTheStatus() = runTest {
        val t = rig.template()
        rig.committed(t, InvoiceStatus.AUTHORIZED_NAME, "2026-10")
        assertEquals(Outcome.Err(SkipError.HasDocument), drafts.skip(t.id, october, false))
        assertEquals(Outcome.Err(SkipError.HasDocument), drafts.skip(t.id, october, true))
        assertNull(rig.db.invoiceDao().skip(t.id, "2026-10"))

        val u = rig.template()
        rig.committed(u, "SUBMITTED", "2026-10")
        assertEquals(Outcome.Err(SkipError.HasDocument), drafts.skip(u.id, october, true))
    }

    @Test
    fun aRefusedSkipKeepsTheDraftBesideAnAuthorizedDocument() = runTest {
        val t = rig.template()
        rig.committed(t, InvoiceStatus.AUTHORIZED_NAME, "2026-10")
        val second = drafts.openOrCreate(t.id, october, true).draftId()

        assertEquals(Outcome.Err(SkipError.HasDocument), drafts.skip(t.id, october, true))

        assertNotNull(rig.db.invoiceDao().get(second.value))
    }

    @Test
    fun restoreRemovesOnlyThatMonthsSkip() = runTest {
        val t = rig.template()
        drafts.skip(t.id, october, false)
        drafts.skip(t.id, YearMonth.of(2026, 11), false)

        drafts.restore(t.id, october)

        assertNull(rig.db.invoiceDao().skip(t.id, "2026-10"))
        assertNotNull(rig.db.invoiceDao().skip(t.id, "2026-11"))
        drafts.restore(t.id, october)
    }
}
