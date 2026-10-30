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

package com.neoterux.easyfact.data.repository

import com.neoterux.easyfact.data.local.issuer.IssuerProfileDao
import com.neoterux.easyfact.invoicing.mapping.IssuerProfile
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.IssuerFieldError
import com.neoterux.easyfact.invoicing.setup.IssuerForm
import com.neoterux.easyfact.invoicing.setup.IssuerReadiness
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** The stored issuer as the form shows it, and whether the stored RIMPE legend could not be read. */
data class StoredIssuerForm(val form: IssuerForm, val legendNeedsReview: Boolean) {
    override fun toString(): String = "StoredIssuerForm(redacted)"
}

/** Placeholder: compiles, stores nothing. Replaced by the real repository in the GREEN commit. */
@Singleton
class IssuerRepository @Inject constructor(
    private val dao: IssuerProfileDao,
    private val clock: Clock,
) {
    fun observeReadiness(): Flow<IssuerReadiness> = flowOf(IssuerReadiness.NotConfigured)

    fun observeProfile(): Flow<IssuerProfile?> = flowOf(null)

    suspend fun loadForm(): StoredIssuerForm? = null

    suspend fun save(form: IssuerForm): Outcome<IssuerProfile, List<IssuerFieldError>> = Outcome.Err(emptyList())
}
