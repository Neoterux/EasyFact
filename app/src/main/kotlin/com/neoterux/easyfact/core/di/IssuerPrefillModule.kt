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

import com.neoterux.easyfact.feature.issuer.domain.VaultStateSource
import com.neoterux.easyfact.feature.vault.domain.CertificateVault
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * Binds the certificate state the issuer form reads for its prefill offer to the vault's own state flow.
 *
 * The form depends on the narrow [VaultStateSource] port rather than on the vault, so a form test needs no
 * Keystore; the application graph answers the port with the real vault.
 */
@Module
@InstallIn(SingletonComponent::class)
object IssuerPrefillModule {

    @Provides
    fun vaultStateSource(vault: CertificateVault): VaultStateSource = VaultStateSource { vault.state }
}
