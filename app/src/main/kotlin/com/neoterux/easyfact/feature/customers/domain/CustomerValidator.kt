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

package com.neoterux.easyfact.feature.customers.domain

/**
 * Validates a submitted customer (pure; no clock, no storage). Skeleton: the rules arrive with the
 * implementation commit.
 */
object CustomerValidator {

    /** The most extra billing emails a customer may carry (D-19). */
    const val MAX_EXTRA_EMAILS = 5

    /** The longest notes text. Notes are never written to a document, so this is the app's own bound. */
    const val MAX_NOTES = 500

    fun validate(input: CustomerInput, builtIn: Boolean = false): Pair<CustomerInput, List<CustomerFieldError>> =
        input to emptyList()
}
