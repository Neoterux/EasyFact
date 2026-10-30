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

package com.neoterux.easyfact.feature.issuer.domain

import com.neoterux.easyfact.feature.vault.domain.VaultState
import kotlinx.coroutines.flow.Flow

/**
 * What the issuer form reads about the stored certificate, and nothing more (D-04).
 *
 * A narrow port instead of the vault itself: the vault needs the platform key store, the device prompt and the
 * certificate directory, none of which have Hilt bindings until plan 04-19 adds them, so injecting the vault
 * into the form now would break the application graph. [com.neoterux.easyfact.core.di.IssuerPrefillModule]
 * holds the one binding to change when they exist.
 */
fun interface VaultStateSource {

    /** The vault state as it changes. */
    fun state(): Flow<VaultState>
}
