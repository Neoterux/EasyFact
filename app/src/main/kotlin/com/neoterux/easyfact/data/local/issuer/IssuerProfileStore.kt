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

package com.neoterux.easyfact.data.local.issuer

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import kotlinx.coroutines.flow.Flow

/**
 * The single issuer row: who is invoicing (one per install, [id] is always 1).
 *
 * [rimpeLegend] holds the name of a `RimpeLegend`, never its document text or ordinal. Every field here
 * is identity data, so [toString] is a fixed string and never renders a value.
 */
@Entity(tableName = "issuer_profile")
data class IssuerProfileEntity(
    @PrimaryKey val id: Int = 1,
    val ruc: String,
    @ColumnInfo(name = "legal_name") val legalName: String,
    @ColumnInfo(name = "trade_name") val tradeName: String?,
    @ColumnInfo(name = "head_office_address") val headOfficeAddress: String,
    val establishment: String,
    @ColumnInfo(name = "emission_point") val emissionPoint: String,
    @ColumnInfo(name = "accounting_required") val accountingRequired: Boolean,
    @ColumnInfo(name = "special_taxpayer_number") val specialTaxpayerNumber: String?,
    @ColumnInfo(name = "rimpe_legend") val rimpeLegend: String,
    @ColumnInfo(name = "withholding_agent_number") val withholdingAgentNumber: String?,
    @ColumnInfo(name = "provider_ruc") val providerRuc: String?,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
) {
    override fun toString(): String = "IssuerProfileEntity(redacted)"
}

@Dao
interface IssuerProfileDao {

    /** The issuer row, or `null` until setup writes it. */
    @Query("SELECT * FROM issuer_profile WHERE id = 1")
    fun observe(): Flow<IssuerProfileEntity?>

    @Query("SELECT * FROM issuer_profile WHERE id = 1")
    suspend fun get(): IssuerProfileEntity?

    /**
     * Writes the whole row, replacing any existing one. A conflict-replacing insert rather than an upsert
     * annotation: the upsert adapter recognises a key conflict by the driver's exception message, which the
     * host-JVM test stubs of the platform exception class discard, so a second write could not be tested off
     * a device. Every column is always written, so the two are equivalent for this table.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: IssuerProfileEntity)
}
