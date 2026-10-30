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

import com.neoterux.easyfact.data.local.setup.SetupAckDao
import com.neoterux.easyfact.data.local.setup.SetupAckEntity
import com.neoterux.easyfact.invoicing.setup.SelfDeclaredItem
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * The setup items the user ticked themselves (SETUP-15, D-03).
 *
 * A tick is the user's own statement, stored with the moment it was made and nothing else. It is never compliance
 * data: the readiness evaluator reads the ticked set only to show or hide a warning, and no tick can make invoices
 * issuable or not. Unticking removes the row.
 */
@Singleton
class SetupAckRepository @Inject constructor(
    private val dao: SetupAckDao,
    private val clock: Clock,
) {

    /**
     * The ticked items, re-emitted whenever one changes. A stored name that is not a [SelfDeclaredItem] (a row an
     * older or newer version wrote) is ignored, never an error.
     */
    fun observeTicked(): Flow<Set<SelfDeclaredItem>> = dao.observeAll().map { rows ->
        val known = SelfDeclaredItem.entries.associateBy { it.name }
        rows.mapNotNullTo(mutableSetOf()) { known[it.item] }
    }

    /** Stores or removes the tick of [item]. */
    suspend fun setTicked(item: SelfDeclaredItem, ticked: Boolean) {
        if (ticked) {
            dao.upsert(SetupAckEntity(item = item.name, acknowledgedAt = clock.millis()))
        } else {
            dao.remove(item.name)
        }
    }
}
