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

package com.neoterux.easyfact.data.local.invoice

/**
 * The lifecycle of one document row (AGENTS.md section 5): `DRAFT -> SIGNED -> SUBMITTED -> RECEIVED ->
 * AUTHORIZED`. [RETURNED] and [NOT_AUTHORIZED] are not terminal: the SRI requires a resubmission with the
 * same access key and sequential, so they are a blocker plus a resubmit transition, never a dead end.
 *
 * The status is stored as its [name] text, so Phase 6 may add values without a migration. It must then
 * extend every exhaustive mapping over this type, and [fromStored] keeps reading a value an older build does
 * not know as `null` rather than guessing.
 */
enum class InvoiceStatus {
    DRAFT,
    SIGNED,
    SUBMITTED,
    RECEIVED,
    AUTHORIZED,
    RETURNED,
    NOT_AUTHORIZED,
    ;

    companion object {
        /** The stored text of [DRAFT]; SQL is built from this constant, never from a scattered literal. */
        const val DRAFT_NAME = "DRAFT"

        /** The stored text of [AUTHORIZED]; the one status a document cannot leave. */
        const val AUTHORIZED_NAME = "AUTHORIZED"

        /** The status stored as [stored], or `null` for a string no value of this enum has. */
        fun fromStored(stored: String): InvoiceStatus? = entries.firstOrNull { it.name == stored }
    }
}

/**
 * `true` for every status except [InvoiceStatus.DRAFT]. A row is committed the moment it leaves the draft
 * state, so this is the one definition every committed or unfinished query agrees on.
 */
val InvoiceStatus.isCommitted: Boolean get() = this != InvoiceStatus.DRAFT
