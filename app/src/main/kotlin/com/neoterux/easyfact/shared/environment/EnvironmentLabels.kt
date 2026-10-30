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

package com.neoterux.easyfact.shared.environment

import androidx.annotation.StringRes
import com.neoterux.easyfact.R
import com.neoterux.easyfact.invoicing.mapping.Environment

/**
 * The band that marks a screen, or a document, as belonging to the test environment: its text and its colour
 * pairs, as ARGB values so a pure JVM test can check the contrast without a theme.
 *
 * There is one pair per theme because the band must stay readable in both. Every pair is held to WCAG AA
 * (contrast ratio of at least 4.5:1) by `EnvironmentLabelsTest`.
 */
data class BandSpec(
    @StringRes val text: Int,
    val lightBackground: Long,
    val lightForeground: Long,
    val darkBackground: Long,
    val darkForeground: Long,
)

/**
 * The single source of every environment label: names, the legal note and the test band's text and colours.
 *
 * D-27: the RIDE (Phase 6/7) and the file list (Phase 7) must take their test label, text and colours from
 * here and must not restate them, so a test document looks the same everywhere it appears. Production has no
 * band: nothing is drawn for it, and an environment this object does not know can never be mistaken for it.
 */
object EnvironmentLabels {

    private val testBand = BandSpec(
        text = R.string.test_environment_band,
        // Amber with black text in light mode, a dark amber with white text in dark mode.
        lightBackground = 0xFFFFC107,
        lightForeground = 0xFF000000,
        darkBackground = 0xFF7A4F00,
        darkForeground = 0xFFFFFFFF,
    )

    /** The band to show for [environment], or `null` when none applies (production). */
    fun band(environment: Environment): BandSpec? = when (environment) {
        Environment.TEST -> testBand
        Environment.PRODUCTION -> null
    }

    /** The display name of [environment]. */
    @StringRes
    fun name(environment: Environment): Int = when (environment) {
        Environment.TEST -> R.string.environment_test
        Environment.PRODUCTION -> R.string.environment_production
    }

    /** The note that a document issued in [environment] has no tax validity, or `null` when it does. */
    @StringRes
    fun legalNote(environment: Environment): Int? = when (environment) {
        Environment.TEST -> R.string.environment_test_legal_note
        Environment.PRODUCTION -> null
    }

    /** The summary sentence that says invoices can be issued in [environment]; only the test one says "de prueba". */
    @StringRes
    fun canIssueSentence(environment: Environment): Int = when (environment) {
        Environment.TEST -> R.string.readiness_summary_can_issue_test
        Environment.PRODUCTION -> R.string.readiness_summary_can_issue_production
    }
}
