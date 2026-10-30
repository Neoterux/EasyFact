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

package com.neoterux.easyfact.core.di

import android.content.Context
import com.neoterux.easyfact.feature.vault.domain.CertificateFiles
import com.neoterux.easyfact.feature.vault.domain.DeviceAuthenticator
import com.neoterux.easyfact.feature.vault.domain.DeviceSecurity
import com.neoterux.easyfact.feature.vault.domain.PinPolicy
import com.neoterux.easyfact.feature.vault.domain.VaultKeys
import com.neoterux.easyfact.feature.vault.platform.AndroidDeviceSecurity
import com.neoterux.easyfact.feature.vault.platform.AndroidKeystoreKeys
import com.neoterux.easyfact.feature.vault.platform.NoBackupCertificateFiles
import com.neoterux.easyfact.feature.vault.platform.PlatformDeviceAuthenticator
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

/**
 * Binds the platform side of the certificate vault: the file store, the Keystore keys, the device prompt and the
 * lock-screen check, plus the shipped PIN policy.
 *
 * The certificate directory lives under the app's no-backup files directory, which the platform excludes from
 * backup and device transfer independently of the backup rule files (AGENTS.md section 6.4). The device tests
 * build their own store on a sub-directory of it, so they never touch a real install's certificate.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class VaultModule {

    @Binds
    abstract fun vaultKeys(impl: AndroidKeystoreKeys): VaultKeys

    @Binds
    abstract fun deviceAuthenticator(impl: PlatformDeviceAuthenticator): DeviceAuthenticator

    @Binds
    abstract fun deviceSecurity(impl: AndroidDeviceSecurity): DeviceSecurity

    companion object {

        private const val CERTIFICATE_DIRECTORY = "certificate"

        /** The PIN rules of D-10 at their shipped values; tests build the policy themselves with fewer iterations. */
        @Provides
        fun pinPolicy(): PinPolicy = PinPolicy()

        @Provides
        @Singleton
        fun certificateFiles(@ApplicationContext context: Context): CertificateFiles =
            NoBackupCertificateFiles(File(context.noBackupFilesDir, CERTIFICATE_DIRECTORY))
    }
}
