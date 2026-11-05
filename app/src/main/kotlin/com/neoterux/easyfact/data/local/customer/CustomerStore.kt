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

package com.neoterux.easyfact.data.local.customer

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
import kotlinx.coroutines.flow.Flow

/**
 * One buyer in the local directory. [identificationType] is the SRI buyer identification code (04, 05, 06,
 * 07 or 08). The three `lookup_*` columns keep the raw strings the public SRI lookup answered (D-17) and
 * [lookupCheckedAt] is when it did (epoch milliseconds, D-18); all are `null` for a customer never looked up.
 * [archivedFromPeriod] is the first `yyyy-MM` period the customer is no longer billed in (D-21), `null`
 * while active. [builtIn] marks the seeded consumidor final row, which is never archived.
 *
 * Every field here is customer data, so [toString] is a fixed string and never renders a value.
 */
@Entity(
    tableName = "customer",
    indices = [Index(value = ["identification_type", "identification"], unique = true)],
)
data class CustomerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "identification_type") val identificationType: String,
    val identification: String,
    @ColumnInfo(name = "legal_name") val legalName: String,
    @ColumnInfo(name = "billing_email") val billingEmail: String,
    val address: String? = null,
    val phone: String? = null,
    val notes: String? = null,
    @ColumnInfo(name = "lookup_status") val lookupStatus: String? = null,
    @ColumnInfo(name = "lookup_ghost") val lookupGhost: String? = null,
    @ColumnInfo(name = "lookup_nonexistent") val lookupNonexistent: String? = null,
    @ColumnInfo(name = "lookup_checked_at") val lookupCheckedAt: Long? = null,
    @ColumnInfo(name = "archived_from_period") val archivedFromPeriod: String? = null,
    @ColumnInfo(name = "built_in") val builtIn: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
) {
    override fun toString(): String = "CustomerEntity(redacted)"
}

/**
 * An additional billing address of a customer (D-19), kept in [position] order. These are used for mail
 * delivery only and are never written into the document's `infoAdicional`.
 */
@Entity(
    tableName = "customer_email",
    foreignKeys = [
        ForeignKey(
            entity = CustomerEntity::class,
            parentColumns = ["id"],
            childColumns = ["customer_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["customer_id"])],
)
data class CustomerEmailEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "customer_id") val customerId: Long,
    val position: Int,
    val email: String,
) {
    override fun toString(): String = "CustomerEmailEntity(redacted)"
}

/**
 * Customer access. A customer is archived, never deleted (D-21): a template and the committed documents
 * behind it keep pointing at the row, so there is deliberately no customer delete here.
 */
@Dao
interface CustomerDao {

    /** Every customer, the built-in consumidor final first, then by legal name ignoring case. */
    @Query("SELECT * FROM customer ORDER BY built_in DESC, legal_name COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<CustomerEntity>>

    @Query("SELECT * FROM customer WHERE id = :id")
    fun observe(id: Long): Flow<CustomerEntity?>

    @Query("SELECT * FROM customer WHERE id = :id")
    suspend fun get(id: Long): CustomerEntity?

    @Query("SELECT * FROM customer WHERE identification_type = :type AND identification = :identification")
    suspend fun findByIdentification(type: String, identification: String): CustomerEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(row: CustomerEntity): Long

    /** Inserts the row unless its identification already exists; returns the new id or `-1`. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertOrIgnore(row: CustomerEntity): Long

    @Update
    suspend fun update(row: CustomerEntity): Int

    /**
     * Archives the customer from [yearMonth] on, or reactivates it with `null`. The built-in customer is
     * never touched, so the result is `0` for it.
     */
    @Query("UPDATE customer SET archived_from_period = :yearMonth, updated_at = :at WHERE id = :id AND built_in = 0")
    suspend fun setArchivedFrom(id: Long, yearMonth: String?, at: Long): Int

    @Query(
        "UPDATE customer SET lookup_status = :status, lookup_ghost = :ghost, lookup_nonexistent = :nonexistent, " +
            "lookup_checked_at = :checkedAt WHERE id = :id",
    )
    suspend fun updateLookup(id: Long, status: String?, ghost: String?, nonexistent: String?, checkedAt: Long?): Int

    @Query("SELECT * FROM customer_email WHERE customer_id = :customerId ORDER BY position ASC, id ASC")
    suspend fun emails(customerId: Long): List<CustomerEmailEntity>

    @Query("SELECT * FROM customer_email WHERE customer_id = :customerId ORDER BY position ASC, id ASC")
    fun observeEmails(customerId: Long): Flow<List<CustomerEmailEntity>>

    @Query("DELETE FROM customer_email WHERE customer_id = :customerId")
    suspend fun deleteEmails(customerId: Long): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertEmails(rows: List<CustomerEmailEntity>)
}
