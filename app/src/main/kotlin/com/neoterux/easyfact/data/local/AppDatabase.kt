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
import com.neoterux.easyfact.data.local.customer.CustomerDao
import com.neoterux.easyfact.data.local.customer.CustomerEmailEntity
import com.neoterux.easyfact.data.local.customer.CustomerEntity
import com.neoterux.easyfact.data.local.invoice.InvoiceDao
import com.neoterux.easyfact.data.local.invoice.InvoiceEntity
import com.neoterux.easyfact.data.local.invoice.InvoiceLineInputEntity
import com.neoterux.easyfact.data.local.invoice.WorklistSkipEntity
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
import com.neoterux.easyfact.data.local.template.InvoiceTemplateEntity
import com.neoterux.easyfact.data.local.template.TemplateDao
import com.neoterux.easyfact.data.local.template.TemplateFieldEntity
import com.neoterux.easyfact.data.local.template.TemplateLineEntity
import com.neoterux.easyfact.data.local.vault.CertificateVaultDao
import com.neoterux.easyfact.data.local.vault.CertificateVaultEntity

/**
 * The application database, schema version 1, complete for phases 4 and 5: the seven phase 4 entities and the
 * eight phase 5 customer, template and document entities, so no later phase 5 plan adds or changes one. Phase 6
 * extends [InvoiceEntity] in place with its commit columns. The version stays at 1 until the first release, and
 * the exported schema JSON is tracked under `app/schemas`.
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
        CustomerEntity::class,
        CustomerEmailEntity::class,
        InvoiceTemplateEntity::class,
        TemplateLineEntity::class,
        TemplateFieldEntity::class,
        InvoiceEntity::class,
        InvoiceLineInputEntity::class,
        WorklistSkipEntity::class,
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

    abstract fun customerDao(): CustomerDao

    abstract fun templateDao(): TemplateDao

    abstract fun invoiceDao(): InvoiceDao
}
