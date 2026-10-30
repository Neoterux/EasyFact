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

package com.neoterux.easyfact.data.local.vault

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import kotlinx.coroutines.flow.Flow

/**
 * The single certificate-vault row ([id] is always 1): which PKCS#12 file is stored and how its password is
 * protected. The file itself lives in the no-backup directory; this row only describes it.
 *
 * [protectionMode] holds the name of one of `DEVICE_CREDENTIAL`, `APP_PIN` or `ASK_EACH_TIME`. The byte-array
 * columns hold wrapped key material and PIN-derivation inputs, so this is a plain class with content-based
 * [equals] and [hashCode], and [toString] is a fixed string that never renders a holder, a candidate or a byte.
 */
@Entity(tableName = "certificate_vault")
class CertificateVaultEntity(
    @PrimaryKey val id: Int = 1,
    @ColumnInfo(name = "file_name") val fileName: String,
    @ColumnInfo(name = "file_generation") val fileGeneration: Long,
    @ColumnInfo(name = "key_generation") val keyGeneration: Long,
    @ColumnInfo(name = "protection_mode") val protectionMode: String,
    @ColumnInfo(name = "inner_key_alias") val innerKeyAlias: String?,
    @ColumnInfo(name = "outer_key_alias") val outerKeyAlias: String?,
    @ColumnInfo(name = "wrapped_password") val wrappedPassword: ByteArray?,
    @ColumnInfo(name = "inner_iv") val innerIv: ByteArray?,
    @ColumnInfo(name = "outer_iv") val outerIv: ByteArray?,
    @ColumnInfo(name = "pin_salt") val pinSalt: ByteArray?,
    @ColumnInfo(name = "pin_iterations") val pinIterations: Int?,
    @ColumnInfo(name = "pin_failed_attempts", defaultValue = "0") val pinFailedAttempts: Int = 0,
    @ColumnInfo(name = "pin_last_failure_at") val pinLastFailureAt: Long?,
    @ColumnInfo(name = "needs_reentry", defaultValue = "0") val needsReentry: Boolean = false,
    /** The alias of the PKCS#12 entry the user chose when the file held more than one. */
    @ColumnInfo(name = "entry_alias") val entryAlias: String,
    @ColumnInfo(name = "holder_name") val holderName: String,
    /** The RUC candidates found in the certificate, comma-joined. */
    @ColumnInfo(name = "ruc_candidates") val rucCandidates: String,
    @ColumnInfo(name = "not_before") val notBefore: Long,
    @ColumnInfo(name = "not_after") val notAfter: Long,
    @ColumnInfo(name = "imported_at") val importedAt: Long,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CertificateVaultEntity) return false
        return id == other.id &&
            fileName == other.fileName &&
            fileGeneration == other.fileGeneration &&
            keyGeneration == other.keyGeneration &&
            protectionMode == other.protectionMode &&
            innerKeyAlias == other.innerKeyAlias &&
            outerKeyAlias == other.outerKeyAlias &&
            wrappedPassword.contentEquals(other.wrappedPassword) &&
            innerIv.contentEquals(other.innerIv) &&
            outerIv.contentEquals(other.outerIv) &&
            pinSalt.contentEquals(other.pinSalt) &&
            pinIterations == other.pinIterations &&
            pinFailedAttempts == other.pinFailedAttempts &&
            pinLastFailureAt == other.pinLastFailureAt &&
            needsReentry == other.needsReentry &&
            entryAlias == other.entryAlias &&
            holderName == other.holderName &&
            rucCandidates == other.rucCandidates &&
            notBefore == other.notBefore &&
            notAfter == other.notAfter &&
            importedAt == other.importedAt
    }

    override fun hashCode(): Int {
        var result = id
        result = 31 * result + fileName.hashCode()
        result = 31 * result + fileGeneration.hashCode()
        result = 31 * result + keyGeneration.hashCode()
        result = 31 * result + protectionMode.hashCode()
        result = 31 * result + (innerKeyAlias?.hashCode() ?: 0)
        result = 31 * result + (outerKeyAlias?.hashCode() ?: 0)
        result = 31 * result + wrappedPassword.contentHashCode()
        result = 31 * result + innerIv.contentHashCode()
        result = 31 * result + outerIv.contentHashCode()
        result = 31 * result + pinSalt.contentHashCode()
        result = 31 * result + (pinIterations ?: 0)
        result = 31 * result + pinFailedAttempts
        result = 31 * result + (pinLastFailureAt?.hashCode() ?: 0)
        result = 31 * result + needsReentry.hashCode()
        result = 31 * result + entryAlias.hashCode()
        result = 31 * result + holderName.hashCode()
        result = 31 * result + rucCandidates.hashCode()
        result = 31 * result + notBefore.hashCode()
        result = 31 * result + notAfter.hashCode()
        result = 31 * result + importedAt.hashCode()
        return result
    }

    override fun toString(): String = "CertificateVaultEntity(redacted)"
}

@Dao
interface CertificateVaultDao {

    /** The vault row, or `null` while no certificate is stored. */
    @Query("SELECT * FROM certificate_vault WHERE id = 1")
    fun observe(): Flow<CertificateVaultEntity?>

    @Query("SELECT * FROM certificate_vault WHERE id = 1")
    suspend fun get(): CertificateVaultEntity?

    /**
     * Writes the whole row, replacing any existing one. A conflict-replacing insert rather than an upsert
     * annotation: the upsert adapter recognises a key conflict by the driver's exception message, which the
     * host-JVM test stubs of the platform exception class discard, so a second write could not be tested off
     * a device. Every column is always written, so the two are equivalent for this table.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: CertificateVaultEntity)

    /**
     * Removes the stored certificate's row. This is the only row removal in the schema: the user may remove
     * their certificate, but never a counter or a ledger entry (D-18).
     */
    @Query("DELETE FROM certificate_vault")
    suspend fun clear()
}
