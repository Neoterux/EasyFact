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

import com.neoterux.easyfact.R
import com.neoterux.easyfact.invoicing.mapping.Environment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The band's labels and colours (D-26, D-27). The contrast of text on the band is proven here, in light and in
 * dark, by the WCAG relative-luminance formula; if a pair fails, the colour in [EnvironmentLabels] changes,
 * never the threshold.
 */
class EnvironmentLabelsTest {

    private companion object {
        /** WCAG 2.x level AA for normal text. */
        const val AA = 4.5
    }

    private val testBand: BandSpec
        get() = EnvironmentLabels.band(Environment.TEST) ?: error("the test environment must have a band")

    @Test
    fun productionHasNoBand() {
        assertNull(EnvironmentLabels.band(Environment.PRODUCTION))
    }

    @Test
    fun theTestEnvironmentHasTheBandText() {
        assertNotNull(EnvironmentLabels.band(Environment.TEST))
        assertEquals(R.string.test_environment_band, testBand.text)
    }

    @Test
    fun theLightPairReachesAa() {
        val ratio = contrastRatio(testBand.lightForeground, testBand.lightBackground)

        assertTrue("light pair contrast $ratio is below $AA", ratio >= AA)
    }

    @Test
    fun theDarkPairReachesAa() {
        val ratio = contrastRatio(testBand.darkForeground, testBand.darkBackground)

        assertTrue("dark pair contrast $ratio is below $AA", ratio >= AA)
    }

    @Test
    fun everyBandColourIsOpaque() {
        val colours = listOf(testBand.lightBackground, testBand.lightForeground, testBand.darkBackground, testBand.darkForeground)

        for (colour in colours) {
            assertEquals("colour ${colour.toString(16)} must be opaque", 0xFFL, colour ushr 24)
        }
    }

    @Test
    fun blackOnWhiteIsTwentyOneToOne() {
        assertEquals(21.0, contrastRatio(0xFF000000, 0xFFFFFFFF), 1e-9)
    }

    @Test
    fun theOrderOfTheArgumentsDoesNotChangeTheRatio() {
        assertEquals(21.0, contrastRatio(0xFFFFFFFF, 0xFF000000), 1e-9)
    }

    @Test
    fun aColourAgainstItselfIsOneToOne() {
        assertEquals(1.0, contrastRatio(0xFFFFC107, 0xFFFFC107), 1e-9)
    }

    @Test
    fun theLinearisationSwitchesAtTheWcagThreshold() {
        // 0x0A / 255 = 0.0392 is below 0.03928 (divided by 12.92); 0x0B / 255 = 0.0431 is above it.
        val below = relativeLuminance(0xFF0A0A0A)
        val above = relativeLuminance(0xFF0B0B0B)

        assertEquals(10.0 / 255.0 / 12.92, below, 1e-12)
        assertEquals(Math.pow((11.0 / 255.0 + 0.055) / 1.055, 2.4), above, 1e-12)
    }

    @Test
    fun theTestEnvironmentHasANameAndALegalNoteAndProductionOnlyAName() {
        assertNotEquals(EnvironmentLabels.name(Environment.TEST), EnvironmentLabels.name(Environment.PRODUCTION))
        assertEquals(R.string.environment_test, EnvironmentLabels.name(Environment.TEST))
        assertEquals(R.string.environment_production, EnvironmentLabels.name(Environment.PRODUCTION))
        assertEquals(R.string.environment_test_legal_note, EnvironmentLabels.legalNote(Environment.TEST))
        assertNull(EnvironmentLabels.legalNote(Environment.PRODUCTION))
    }
}

/** The WCAG 2.x contrast ratio of two opaque ARGB colours, from 1.0 (equal) to 21.0 (black on white). */
internal fun contrastRatio(foreground: Long, background: Long): Double {
    val a = relativeLuminance(foreground)
    val b = relativeLuminance(background)
    return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
}

/** The WCAG 2.x relative luminance of an opaque ARGB colour, from 0.0 to 1.0. */
internal fun relativeLuminance(argb: Long): Double {
    fun linear(channel: Long): Double {
        val c = channel / 255.0
        return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
    }
    val red = linear((argb shr 16) and 0xFF)
    val green = linear((argb shr 8) and 0xFF)
    val blue = linear(argb and 0xFF)
    return 0.2126 * red + 0.7152 * green + 0.0722 * blue
}
