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

import com.neoterux.easyfact.feature.certificate.domain.ImportSource
import com.neoterux.easyfact.feature.certificate.platform.ContentResolverImportSource
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Binds the certificate import to the system file picker's content resolver. */
@Module
@InstallIn(SingletonComponent::class)
abstract class CertificateModule {

    @Binds
    abstract fun importSource(impl: ContentResolverImportSource): ImportSource
}
