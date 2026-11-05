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

package com.neoterux.easyfact.data.local.template

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Update
import com.neoterux.easyfact.data.local.customer.CustomerEntity
import kotlinx.coroutines.flow.Flow

/**
 * A reusable invoice recipe bound to one customer. [strategy] is the item strategy name (ITEMISED or
 * LUMP_SUM), [paymentMethod] the SRI payment method code, and [creditTerm] with [creditUnit] an optional
 * credit period (whole days and the unit enum name). [createdAt] drives the listing order (OD-5).
 *
 * The customer foreign key has no delete action: customers are archived, never deleted. Every text field is
 * user data, so [toString] is a fixed string.
 */
@Entity(
    tableName = "invoice_template",
    foreignKeys = [
        ForeignKey(
            entity = CustomerEntity::class,
            parentColumns = ["id"],
            childColumns = ["customer_id"],
        ),
    ],
    indices = [Index(value = ["customer_id"])],
)
data class InvoiceTemplateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "customer_id") val customerId: Long,
    val name: String,
    val strategy: String,
    @ColumnInfo(name = "payment_method") val paymentMethod: String,
    @ColumnInfo(name = "credit_term") val creditTerm: Int? = null,
    @ColumnInfo(name = "credit_unit") val creditUnit: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
) {
    override fun toString(): String = "InvoiceTemplateEntity(redacted)"
}

/**
 * One line definition of a template. The [id] is stable for the life of the line (research Pitfall 3): a
 * draft's input is keyed by it, so an edit updates the row in place rather than replacing it. [unitPrice] is
 * decimal text and `null` for a lump-sum line.
 */
@Entity(
    tableName = "template_line",
    foreignKeys = [
        ForeignKey(
            entity = InvoiceTemplateEntity::class,
            parentColumns = ["id"],
            childColumns = ["template_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["template_id"])],
)
data class TemplateLineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "template_id") val templateId: Long,
    val position: Int,
    @ColumnInfo(name = "code_pattern") val codePattern: String,
    @ColumnInfo(name = "description_pattern") val descriptionPattern: String,
    @ColumnInfo(name = "unit_price") val unitPrice: String? = null,
    @ColumnInfo(name = "iva_code") val ivaCode: String,
) {
    override fun toString(): String = "TemplateLineEntity(redacted)"
}

/** An additional-information entry of a template: a [name] and a [valuePattern] resolved per period. */
@Entity(
    tableName = "template_field",
    foreignKeys = [
        ForeignKey(
            entity = InvoiceTemplateEntity::class,
            parentColumns = ["id"],
            childColumns = ["template_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["template_id"])],
)
data class TemplateFieldEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "template_id") val templateId: Long,
    val position: Int,
    val name: String,
    @ColumnInfo(name = "value_pattern") val valuePattern: String,
) {
    override fun toString(): String = "TemplateFieldEntity(redacted)"
}

/**
 * A template joined with the few customer columns the list needs (a query result, not an entity):
 * [lineCount] is the number of its lines.
 */
data class TemplateWithCustomer(
    @ColumnInfo(name = "template_id") val templateId: Long,
    @ColumnInfo(name = "template_name") val templateName: String,
    val strategy: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "customer_id") val customerId: Long,
    @ColumnInfo(name = "customer_legal_name") val customerLegalName: String,
    @ColumnInfo(name = "customer_built_in") val customerBuiltIn: Boolean,
    @ColumnInfo(name = "archived_from_period") val archivedFromPeriod: String?,
    @ColumnInfo(name = "lookup_status") val lookupStatus: String?,
    @ColumnInfo(name = "lookup_ghost") val lookupGhost: String?,
    @ColumnInfo(name = "lookup_nonexistent") val lookupNonexistent: String?,
    @ColumnInfo(name = "line_count") val lineCount: Int,
) {
    override fun toString(): String = "TemplateWithCustomer(redacted)"
}

@Dao
interface TemplateDao {

    @Query("SELECT * FROM invoice_template ORDER BY created_at DESC, id DESC")
    fun observeAll(): Flow<List<InvoiceTemplateEntity>>

    @Query("SELECT * FROM invoice_template WHERE customer_id = :customerId ORDER BY created_at DESC, id DESC")
    fun observeForCustomer(customerId: Long): Flow<List<InvoiceTemplateEntity>>

    @Query("SELECT * FROM invoice_template WHERE id = :id")
    fun observe(id: Long): Flow<InvoiceTemplateEntity?>

    @Query("SELECT * FROM invoice_template WHERE id = :id")
    suspend fun get(id: Long): InvoiceTemplateEntity?

    @Query("SELECT * FROM template_line WHERE template_id = :templateId ORDER BY position ASC, id ASC")
    suspend fun lines(templateId: Long): List<TemplateLineEntity>

    @Query("SELECT * FROM template_line WHERE template_id = :templateId ORDER BY position ASC, id ASC")
    fun observeLines(templateId: Long): Flow<List<TemplateLineEntity>>

    @Query("SELECT * FROM template_field WHERE template_id = :templateId ORDER BY position ASC, id ASC")
    suspend fun fields(templateId: Long): List<TemplateFieldEntity>

    @Query("SELECT * FROM template_field WHERE template_id = :templateId ORDER BY position ASC, id ASC")
    fun observeFields(templateId: Long): Flow<List<TemplateFieldEntity>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTemplate(row: InvoiceTemplateEntity): Long

    @Update
    suspend fun updateTemplate(row: InvoiceTemplateEntity): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLine(row: TemplateLineEntity): Long

    /** Updates a line in place, keeping its stable id. */
    @Update
    suspend fun updateLine(row: TemplateLineEntity): Int

    /** Removes the given lines of [templateId]; a line of another template is never matched. */
    @Query("DELETE FROM template_line WHERE template_id = :templateId AND id IN (:ids)")
    suspend fun deleteLines(templateId: Long, ids: List<Long>): Int

    @Query("DELETE FROM template_field WHERE template_id = :templateId")
    suspend fun deleteFields(templateId: Long): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertFields(rows: List<TemplateFieldEntity>)

    /** Every template with its customer's list columns and its line count, newest template first. */
    @Query(
        "SELECT t.id AS template_id, t.name AS template_name, t.strategy AS strategy, t.created_at AS created_at, " +
            "c.id AS customer_id, c.legal_name AS customer_legal_name, c.built_in AS customer_built_in, " +
            "c.archived_from_period AS archived_from_period, c.lookup_status AS lookup_status, " +
            "c.lookup_ghost AS lookup_ghost, c.lookup_nonexistent AS lookup_nonexistent, " +
            "(SELECT COUNT(*) FROM template_line l WHERE l.template_id = t.id) AS line_count " +
            "FROM invoice_template t INNER JOIN customer c ON c.id = t.customer_id " +
            "ORDER BY t.created_at DESC, t.id DESC",
    )
    fun observeWithCustomer(): Flow<List<TemplateWithCustomer>>
}
