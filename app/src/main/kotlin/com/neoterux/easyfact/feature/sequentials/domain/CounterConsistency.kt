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

package com.neoterux.easyfact.feature.sequentials.domain

import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.invoicing.setup.CounterHealth
import com.neoterux.easyfact.invoicing.setup.CounterKey
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** One counter judged against its ledger. */
data class CounterStatus(
    val key: CounterKey,
    val lastUsed: Long,
    val maxIssued: Long,
    val health: CounterHealth,
)

/** Placeholder so the tests compile; replaced by the implementation. */
@Singleton
class CounterConsistency @Inject constructor(
    private val db: AppDatabase,
) {

    private val published = MutableStateFlow<List<CounterStatus>>(emptyList())

    val report: StateFlow<List<CounterStatus>> = published

    suspend fun run(): List<CounterStatus> = emptyList()
}
