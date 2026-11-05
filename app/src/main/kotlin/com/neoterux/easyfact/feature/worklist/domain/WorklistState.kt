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

package com.neoterux.easyfact.feature.worklist.domain

/**
 * The six states a worklist row can show (D-04), declared in the order they sort: [sortGroup] 1 is the top of the
 * list and 6 the bottom, so work that needs the user floats up and finished work sinks.
 *
 * [NEEDS_ATTENTION] is a DEVUELTA or NO AUTORIZADO invoice, which is not terminal: the SRI requires a resubmission
 * with the same access key and sequential. The mapping from a stored invoice status to one of these states lives
 * in the worklist use case (plan 05-08); this enum only names the states and their order.
 */
enum class WorklistState(val sortGroup: Int) {
    /** A returned or not-authorized invoice that waits for the user. */
    NEEDS_ATTENTION(1),

    /** A template whose invoice for the month is due and not started. */
    DUE(2),

    /** An invoice the user started and has not finished. */
    DRAFT(3),

    /** An invoice on its way through signing, submission or authorization. */
    IN_PROGRESS(4),

    /** An invoice the SRI authorized. */
    AUTHORIZED(5),

    /** A template the user chose to skip for the month. */
    SKIPPED(6),
}
