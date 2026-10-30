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

package com.neoterux.easyfact.feature.sequentials.ui

import androidx.annotation.StringRes
import com.neoterux.easyfact.R
import com.neoterux.easyfact.feature.sequentials.domain.CorrectionMode

/** The heading of the confirmation screen for [mode]. */
@StringRes
internal fun counterConfirmationTitle(mode: CorrectionMode): Int = when (mode) {
    CorrectionMode.CONFLICT -> R.string.counter_confirmation_conflict_title
    CorrectionMode.DISCREPANCY -> R.string.counter_confirmation_discrepancy_title
}

/** The plain-words reason the number is in doubt, for [mode]. */
@StringRes
internal fun counterConfirmationExplanation(mode: CorrectionMode): Int = when (mode) {
    CorrectionMode.CONFLICT -> R.string.counter_confirmation_conflict_body
    CorrectionMode.DISCREPANCY -> R.string.counter_confirmation_discrepancy_body
}
