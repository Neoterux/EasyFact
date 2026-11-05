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

import com.neoterux.easyfact.data.local.settings.AppSettingsDao
import com.neoterux.easyfact.data.local.settings.AppSettingsEntity
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.result.Outcome
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Why an environment could not be set. */
sealed interface EnvironmentError {

    /** Production cannot be persisted until the production sign-off exists (D-25). */
    data object ProductionLocked : EnvironmentError
}

/**
 * The SRI environment the app is working in.
 *
 * Production is locked: [set] refuses to persist it, and any stored code other than the test code is
 * read as test. The environment is stored and compared as its exact protocol code string, never as an
 * ordinal or a display label.
 */
@Singleton
class EnvironmentRepository @Inject constructor(
    private val settings: AppSettingsDao,
) {

    /**
     * The active environment. While production is locked (D-25) every stored value reads as test: a fresh
     * install has no row, the test code is `1`, and any other code, including production's `2`, is not
     * trusted because there is no production sign-off record to back it. The stored code is observed so
     * the flow re-emits when the row changes; the sign-off phase replaces this mapping with a real read.
     */
    val activeEnvironment: Flow<Environment> = settings.observeEnvironmentCode().map { Environment.TEST }

    suspend fun set(environment: Environment): Outcome<Unit, EnvironmentError> {
        if (environment != Environment.TEST) return Outcome.Err(EnvironmentError.ProductionLocked)
        settings.insertDefault(AppSettingsEntity(environmentCode = Environment.TEST.code))
        settings.setEnvironmentCode(Environment.TEST.code)
        return Outcome.Ok(Unit)
    }
}
