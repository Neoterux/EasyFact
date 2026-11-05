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
import com.neoterux.easyfact.data.local.settings.AppSettingsEntity
import com.neoterux.easyfact.invoicing.billing.DefaultPeriod
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.result.Outcome
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Why a billing cutoff day could not be saved. */
sealed interface CutoffError {

    /** The day is not from 1 to 28. */
    data object OutOfRange : CutoffError
}

/**
 * The billing cutoff day (D-02) and the month the worklist opens on because of it.
 *
 * The day is stored with the other settings. A missing or out-of-range stored value reads as
 * [DefaultPeriod.DEFAULT_CUTOFF_DAY]: a stored value is data, and a corrupt one must not stop the worklist from
 * opening. "Today" is the injected [Clock] (America/Guayaquil in production), never the system clock.
 */
@Singleton
class BillingCutoffRepository @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
) {

    /** The cutoff day in effect; re-emits when the stored day changes. */
    fun observeCutoffDay(): Flow<Int> = db.appSettingsDao().observeCutoffDay().map { stored ->
        if (stored != null && DefaultPeriod.isValidCutoffDay(stored)) stored else DefaultPeriod.DEFAULT_CUTOFF_DAY
    }

    /**
     * Stores [day] when it is from 1 to 28 and refuses it otherwise, leaving the stored day as it was. The settings
     * row is created if absent and only its cutoff column is written, so another setting is never reset.
     */
    suspend fun setCutoffDay(day: Int): Outcome<Unit, CutoffError> {
        if (!DefaultPeriod.isValidCutoffDay(day)) return Outcome.Err(CutoffError.OutOfRange)
        val dao = db.appSettingsDao()
        dao.insertDefault(AppSettingsEntity(environmentCode = Environment.TEST.code))
        dao.setCutoffDay(day)
        return Outcome.Ok(Unit)
    }

    /**
     * The month to bill, from the clock's date when each value is collected and the cutoff in effect. It re-emits
     * when the cutoff changes, not when midnight passes: a caller that stays open across the boundary asks again
     * through [defaultPeriodNow].
     */
    fun observeDefaultPeriod(): Flow<YearMonth> =
        observeCutoffDay().map { DefaultPeriod.defaultFor(LocalDate.now(clock), it) }

    /** The month to bill right now. */
    suspend fun defaultPeriodNow(): YearMonth =
        DefaultPeriod.defaultFor(LocalDate.now(clock), observeCutoffDay().first())
}
