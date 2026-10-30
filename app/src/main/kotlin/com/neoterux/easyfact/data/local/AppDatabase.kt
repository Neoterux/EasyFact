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

import androidx.room3.Database
import androidx.room3.RoomDatabase
import com.neoterux.easyfact.data.local.issuer.IssuerProfileDao
import com.neoterux.easyfact.data.local.issuer.IssuerProfileEntity
import com.neoterux.easyfact.data.local.sequence.CounterAdjustmentEntity
import com.neoterux.easyfact.data.local.sequence.SequenceCounterEntity
import com.neoterux.easyfact.data.local.sequence.SequenceDao
import com.neoterux.easyfact.data.local.sequence.SequenceLedgerEntity
import com.neoterux.easyfact.data.local.settings.AppSettingsDao
import com.neoterux.easyfact.data.local.settings.AppSettingsEntity
import com.neoterux.easyfact.data.local.setup.SetupAckDao
import com.neoterux.easyfact.data.local.setup.SetupAckEntity
import com.neoterux.easyfact.data.local.vault.CertificateVaultDao
import com.neoterux.easyfact.data.local.vault.CertificateVaultEntity

/**
 * The application database, schema version 1 and complete for the whole of phase 4: no later phase 4 plan
 * adds an entity. The version stays at 1 until the first release, and the exported schema JSON is tracked
 * under `app/schemas`.
 */
@Database(
    entities = [
        AppSettingsEntity::class,
        IssuerProfileEntity::class,
        CertificateVaultEntity::class,
        SequenceCounterEntity::class,
        SequenceLedgerEntity::class,
        CounterAdjustmentEntity::class,
        SetupAckEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun appSettingsDao(): AppSettingsDao

    abstract fun issuerProfileDao(): IssuerProfileDao

    abstract fun certificateVaultDao(): CertificateVaultDao

    abstract fun sequenceDao(): SequenceDao

    abstract fun setupAckDao(): SetupAckDao
}
