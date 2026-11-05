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

package com.neoterux.easyfact.data.local.invoice

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import com.neoterux.easyfact.data.local.customer.CustomerEntity
import com.neoterux.easyfact.data.local.template.InvoiceTemplateEntity
import kotlinx.coroutines.flow.Flow

// SQL below is assembled from the InvoiceStatus constants so no status literal is scattered (research Pitfall 10).
private const val DRAFT = InvoiceStatus.DRAFT_NAME
private const val AUTHORIZED = InvoiceStatus.AUTHORIZED_NAME

/**
 * The one shared document table (D-08): a draft and, from Phase 6, a committed document are the same row,
 * so committing is a status move and never a copy. Phase 6 adds its commit columns to this entity in place.
 *
 * [yearMonth] is the billing month as `yyyy-MM` (D-01). [status] is an [InvoiceStatus] name. [draftKey] is
 * `<templateId>:<yearMonth>` while the row is a draft and `NULL` otherwise; its unique index admits one live
 * draft per template and month while any number of committed rows (all `NULL`) coexist (D-09). [lumpSumAmount]
 * is decimal text, [prefillSourceId] the document a draft was prefilled from (D-14).
 *
 * The row names a customer and holds amounts, so [toString] is a fixed string.
 */
@Entity(
    tableName = "invoice",
    foreignKeys = [
        ForeignKey(
            entity = InvoiceTemplateEntity::class,
            parentColumns = ["id"],
            childColumns = ["template_id"],
        ),
        ForeignKey(
            entity = CustomerEntity::class,
            parentColumns = ["id"],
            childColumns = ["customer_id"],
        ),
    ],
    indices = [
        Index(value = ["draft_key"], unique = true),
        Index(value = ["template_id", "year_month"]),
        Index(value = ["customer_id"]),
    ],
)
data class InvoiceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "template_id") val templateId: Long,
    @ColumnInfo(name = "customer_id") val customerId: Long,
    @ColumnInfo(name = "year_month") val yearMonth: String,
    val status: String,
    @ColumnInfo(name = "draft_key") val draftKey: String?,
    @ColumnInfo(name = "lump_sum_amount") val lumpSumAmount: String? = null,
    @ColumnInfo(name = "prefill_source_id") val prefillSourceId: Long? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "committed_at") val committedAt: Long? = null,
) {
    override fun toString(): String = "InvoiceEntity(redacted)"

    companion object {
        /** The draft key of a template and month: the value of [draftKey] for a live draft. */
        fun draftKeyOf(templateId: Long, yearMonth: String): String = "$templateId:$yearMonth"
    }
}

/**
 * The quantity a user typed for one template line of one document. An empty field has no row. The
 * [templateLineId] is a plain indexed column with no foreign key (research Pitfall 3): a committed
 * document's inputs feed the next month's prefill (D-14) and must outlive the removal of the line.
 */
@Entity(
    tableName = "invoice_line_input",
    primaryKeys = ["invoice_id", "template_line_id"],
    foreignKeys = [
        ForeignKey(
            entity = InvoiceEntity::class,
            parentColumns = ["id"],
            childColumns = ["invoice_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["template_line_id"])],
)
data class InvoiceLineInputEntity(
    @ColumnInfo(name = "invoice_id") val invoiceId: Long,
    @ColumnInfo(name = "template_line_id") val templateLineId: Long,
    val quantity: String,
) {
    override fun toString(): String = "InvoiceLineInputEntity(redacted)"
}

/** A month the user chose to skip for a template (D-05); the worklist hides it. */
@Entity(
    tableName = "worklist_skip",
    primaryKeys = ["template_id", "year_month"],
    foreignKeys = [
        ForeignKey(
            entity = InvoiceTemplateEntity::class,
            parentColumns = ["id"],
            childColumns = ["template_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class WorklistSkipEntity(
    @ColumnInfo(name = "template_id") val templateId: Long,
    @ColumnInfo(name = "year_month") val yearMonth: String,
    @ColumnInfo(name = "skipped_at") val skippedAt: Long,
) {
    override fun toString(): String = "WorklistSkipEntity(redacted)"
}

/**
 * One document of a month as the worklist reads it (a query result, not an entity). [hasInputs] is `true`
 * when a lump-sum amount is set or at least one input row exists, so the underlying Flow also re-emits when an
 * input changes.
 */
data class InvoiceMonthRow(
    @ColumnInfo(name = "invoice_id") val invoiceId: Long,
    @ColumnInfo(name = "template_id") val templateId: Long,
    val status: String,
    @ColumnInfo(name = "has_inputs") val hasInputs: Boolean,
) {
    override fun toString(): String = "InvoiceMonthRow(redacted)"
}

/**
 * Document and draft-input access. A committed document is never altered or removed here (D-10, D-21):
 * every delete and every input write is constrained to the draft status in SQL, and a statement that finds
 * no draft changes nothing and reports `0`.
 */
@Dao
interface InvoiceDao {

    /** Inserts a draft unless one already holds its key; returns the new id, or `-1` when the key was taken. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertDraftOrIgnore(row: InvoiceEntity): Long

    @Query("SELECT * FROM invoice WHERE draft_key = :key")
    suspend fun draftByKey(key: String): InvoiceEntity?

    @Query("SELECT * FROM invoice WHERE id = :id")
    suspend fun get(id: Long): InvoiceEntity?

    @Query("SELECT * FROM invoice WHERE id = :id")
    fun observe(id: Long): Flow<InvoiceEntity?>

    /** The latest committed (not draft) document of a template, the source of the next prefill (D-14). */
    @Query(
        "SELECT * FROM invoice WHERE template_id = :templateId AND status <> '$DRAFT' " +
            "ORDER BY committed_at DESC, id DESC LIMIT 1",
    )
    suspend fun lastCommittedForTemplate(templateId: Long): InvoiceEntity?

    @Query("SELECT * FROM invoice WHERE template_id = :templateId AND year_month = :yearMonth ORDER BY id ASC")
    suspend fun forTemplateAndMonth(templateId: Long, yearMonth: String): List<InvoiceEntity>

    @Query("SELECT * FROM invoice WHERE year_month = :yearMonth ORDER BY id ASC")
    fun observeMonth(yearMonth: String): Flow<List<InvoiceEntity>>

    @Query(
        "SELECT i.id AS invoice_id, i.template_id AS template_id, i.status AS status, " +
            "(i.lump_sum_amount IS NOT NULL OR " +
            "EXISTS (SELECT 1 FROM invoice_line_input x WHERE x.invoice_id = i.id)) AS has_inputs " +
            "FROM invoice i WHERE i.year_month = :yearMonth ORDER BY i.id ASC",
    )
    fun observeMonthRows(yearMonth: String): Flow<List<InvoiceMonthRow>>

    /** Documents of the customer that are not authorized: drafts, in-flight and returned, and unknown values. */
    @Query("SELECT COUNT(*) FROM invoice WHERE customer_id = :customerId AND status <> '$AUTHORIZED'")
    suspend fun countUnfinishedForCustomer(customerId: Long): Int

    @Query("SELECT COUNT(*) FROM invoice WHERE template_id = :templateId AND status <> '$DRAFT'")
    suspend fun countCommittedForTemplate(templateId: Long): Int

    @Query("UPDATE invoice SET lump_sum_amount = :amount, updated_at = :at WHERE id = :id AND status = '$DRAFT'")
    suspend fun setLumpSum(id: Long, amount: String?, at: Long): Int

    @Query("UPDATE invoice SET updated_at = :at WHERE id = :id AND status = '$DRAFT'")
    suspend fun touch(id: Long, at: Long): Int

    /** Removes a draft and, by cascade, its inputs; a committed document is never matched. */
    @Query("DELETE FROM invoice WHERE id = :id AND status = '$DRAFT'")
    suspend fun deleteDraft(id: Long): Int

    @Query("SELECT * FROM invoice_line_input WHERE invoice_id = :invoiceId")
    suspend fun inputs(invoiceId: Long): List<InvoiceLineInputEntity>

    @Query("SELECT * FROM invoice_line_input WHERE invoice_id = :invoiceId")
    fun observeInputs(invoiceId: Long): Flow<List<InvoiceLineInputEntity>>

    /**
     * Writes or replaces one input, only when [invoiceId] is a draft; on a committed document it writes
     * nothing. The result is not reported, so a caller that needs to know reads [inputs] back.
     */
    @Query(
        "INSERT OR REPLACE INTO invoice_line_input (invoice_id, template_line_id, quantity) " +
            "SELECT id, :lineId, :quantity FROM invoice WHERE id = :invoiceId AND status = '$DRAFT'",
    )
    suspend fun putInput(invoiceId: Long, lineId: Long, quantity: String)

    /**
     * Writes or replaces a batch of inputs. The statement cannot test each row's document, so the caller
     * passes only rows of a draft it just obtained from [draftByKey] or [insertDraftOrIgnore].
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putInputs(rows: List<InvoiceLineInputEntity>)

    @Query(
        "DELETE FROM invoice_line_input WHERE invoice_id = :invoiceId AND template_line_id = :lineId " +
            "AND invoice_id IN (SELECT id FROM invoice WHERE status = '$DRAFT')",
    )
    suspend fun deleteInput(invoiceId: Long, lineId: Long): Int

    /** Removes the inputs for the given lines from draft documents only; committed inputs stay (D-14). */
    @Query(
        "DELETE FROM invoice_line_input WHERE template_line_id IN (:lineIds) " +
            "AND invoice_id IN (SELECT id FROM invoice WHERE status = '$DRAFT')",
    )
    suspend fun deleteDraftInputsForLines(lineIds: List<Long>): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSkip(row: WorklistSkipEntity)

    @Query("DELETE FROM worklist_skip WHERE template_id = :templateId AND year_month = :yearMonth")
    suspend fun deleteSkip(templateId: Long, yearMonth: String): Int

    @Query("SELECT * FROM worklist_skip WHERE template_id = :templateId AND year_month = :yearMonth")
    suspend fun skip(templateId: Long, yearMonth: String): WorklistSkipEntity?

    @Query("SELECT * FROM worklist_skip WHERE year_month = :yearMonth")
    fun observeSkips(yearMonth: String): Flow<List<WorklistSkipEntity>>
}
