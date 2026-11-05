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

import com.neoterux.easyfact.feature.invoicing.domain.CommitInvoice
import dagger.BindsOptionalOf
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * Declares the commit contract as an optional binding (D-12).
 *
 * Nothing implements [CommitInvoice] until Phase 6 adds exactly one `@Binds` for it in its own module, so a
 * consumer that injects `java.util.Optional<CommitInvoice>` sees it empty and keeps **Emitir factura** disabled.
 * No fake, stub or placeholder is ever bound here; test doubles live in test source only.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class CommitContractModule {

    @BindsOptionalOf
    abstract fun commitInvoice(): CommitInvoice
}
