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
package com.neoterux.easyfact

import android.content.Context
import com.neoterux.easyfact.core.di.DatabaseModule
import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.data.local.buildAppDatabase
import com.neoterux.easyfact.data.local.customer.CustomerDao
import com.neoterux.easyfact.data.local.invoice.InvoiceDao
import com.neoterux.easyfact.data.local.issuer.IssuerProfileDao
import com.neoterux.easyfact.data.local.sequence.SequenceDao
import com.neoterux.easyfact.data.local.settings.AppSettingsDao
import com.neoterux.easyfact.data.local.setup.SetupAckDao
import com.neoterux.easyfact.data.local.template.TemplateDao
import com.neoterux.easyfact.data.local.vault.CertificateVaultDao
import dagger.Module
import dagger.Provides
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import java.io.File
import java.util.UUID
import javax.inject.Singleton

/**
 * Replaces the production database in every Hilt device test, so a test that launches the real activity and saves
 * a synthetic issuer never writes into the data store of the app installed on the same phone.
 *
 * The database is the shipped configuration ([buildAppDatabase]) in a file of its own under the cache directory,
 * new for every test application, so each test starts from an empty store.
 */
@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [DatabaseModule::class])
object FakeDatabaseModule {

    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): AppDatabase =
        buildAppDatabase(context, File(context.cacheDir, "hilt-test-${UUID.randomUUID()}.db"))

    @Provides
    fun appSettingsDao(database: AppDatabase): AppSettingsDao = database.appSettingsDao()

    @Provides
    fun issuerProfileDao(database: AppDatabase): IssuerProfileDao = database.issuerProfileDao()

    @Provides
    fun certificateVaultDao(database: AppDatabase): CertificateVaultDao = database.certificateVaultDao()

    @Provides
    fun sequenceDao(database: AppDatabase): SequenceDao = database.sequenceDao()

    @Provides
    fun setupAckDao(database: AppDatabase): SetupAckDao = database.setupAckDao()

    @Provides
    fun customerDao(database: AppDatabase): CustomerDao = database.customerDao()

    @Provides
    fun templateDao(database: AppDatabase): TemplateDao = database.templateDao()

    @Provides
    fun invoiceDao(database: AppDatabase): InvoiceDao = database.invoiceDao()
}
