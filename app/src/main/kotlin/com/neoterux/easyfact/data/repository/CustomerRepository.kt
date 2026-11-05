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

import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.feature.customers.domain.Customer
import com.neoterux.easyfact.feature.customers.domain.CustomerInput
import com.neoterux.easyfact.feature.customers.domain.CustomerSaveError
import com.neoterux.easyfact.invoicing.result.Outcome
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** The customer directory. Skeleton: behaviour arrives with the implementation commit. */
@Singleton
class CustomerRepository @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
) {

    fun observeAll(): Flow<List<Customer>> = flowOf(emptyList())

    fun observe(id: Long): Flow<Customer?> = flowOf(null)

    suspend fun save(input: CustomerInput): Outcome<Long, CustomerSaveError> =
        Outcome.Err(CustomerSaveError.NotFound)
}
