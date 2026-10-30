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

package com.neoterux.easyfact.core.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.shared.environment.EnvironmentLabels
import com.neoterux.easyfact.shared.environment.contrastRatio
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The fixed seed scheme (owner decision LD-3): the literal values, the contrast of every role pair the app uses, and
 * the distance of the attention colour from the test band's amber.
 */
class EasyFactThemeTest {

    private class Role(val name: String, val light: Long, val dark: Long, val read: (ColorScheme) -> Color)

    /** The generator's table from plan 04-25, role for role. */
    private val table = listOf(
        Role("primary", 0xFF8E4D30, 0xFFFFB597) { it.primary },
        Role("onPrimary", 0xFFFFFFFF, 0xFF552107) { it.onPrimary },
        Role("primaryContainer", 0xFFFFDBCD, 0xFF71361B) { it.primaryContainer },
        Role("onPrimaryContainer", 0xFF71361B, 0xFFFFDBCD) { it.onPrimaryContainer },
        Role("inversePrimary", 0xFFFFB597, 0xFF8E4D30) { it.inversePrimary },
        Role("secondary", 0xFF77574A, 0xFFE7BEAE) { it.secondary },
        Role("onSecondary", 0xFFFFFFFF, 0xFF442A1F) { it.onSecondary },
        Role("secondaryContainer", 0xFFFFDBCD, 0xFF5D4034) { it.secondaryContainer },
        Role("onSecondaryContainer", 0xFF5D4034, 0xFFFFDBCD) { it.onSecondaryContainer },
        Role("tertiary", 0xFF4A607C, 0xFFB2C8E8) { it.tertiary },
        Role("onTertiary", 0xFFFFFFFF, 0xFF1B324B) { it.onTertiary },
        Role("tertiaryContainer", 0xFFD2E4FF, 0xFF324863) { it.tertiaryContainer },
        Role("onTertiaryContainer", 0xFF324863, 0xFFD2E4FF) { it.onTertiaryContainer },
        Role("error", 0xFFBA1A1A, 0xFFFFB4AB) { it.error },
        Role("onError", 0xFFFFFFFF, 0xFF690005) { it.onError },
        Role("errorContainer", 0xFFFFDAD6, 0xFF93000A) { it.errorContainer },
        Role("onErrorContainer", 0xFF93000A, 0xFFFFDAD6) { it.onErrorContainer },
        Role("background", 0xFFFFF8F6, 0xFF1A110E) { it.background },
        Role("onBackground", 0xFF231A16, 0xFFF1DFD9) { it.onBackground },
        Role("surface", 0xFFFFF8F6, 0xFF1A110E) { it.surface },
        Role("onSurface", 0xFF231A16, 0xFFF1DFD9) { it.onSurface },
        Role("surfaceVariant", 0xFFF5DED6, 0xFF53443E) { it.surfaceVariant },
        Role("onSurfaceVariant", 0xFF53443E, 0xFFD8C2BA) { it.onSurfaceVariant },
        Role("outline", 0xFF85736D, 0xFFA08D86) { it.outline },
        Role("outlineVariant", 0xFFD8C2BA, 0xFF53443E) { it.outlineVariant },
        Role("scrim", 0xFF000000, 0xFF000000) { it.scrim },
        Role("inverseSurface", 0xFF382E2A, 0xFFF1DFD9) { it.inverseSurface },
        Role("inverseOnSurface", 0xFFFFEDE7, 0xFF382E2A) { it.inverseOnSurface },
        Role("surfaceDim", 0xFFE8D6D0, 0xFF1A110E) { it.surfaceDim },
        Role("surfaceBright", 0xFFFFF8F6, 0xFF423733) { it.surfaceBright },
        Role("surfaceContainerLowest", 0xFFFFFFFF, 0xFF140C09) { it.surfaceContainerLowest },
        Role("surfaceContainerLow", 0xFFFFF1EC, 0xFF231A16) { it.surfaceContainerLow },
        Role("surfaceContainer", 0xFFFCEAE4, 0xFF271E1A) { it.surfaceContainer },
        Role("surfaceContainerHigh", 0xFFF6E4DE, 0xFF322824) { it.surfaceContainerHigh },
        Role("surfaceContainerHighest", 0xFFF1DFD9, 0xFF3D322E) { it.surfaceContainerHighest },
    )

    /** A (content, container) pair of roles that the app draws text or glyphs on. */
    private class RolePair(val name: String, val content: (ColorScheme) -> Color, val container: (ColorScheme) -> Color)

    private val pairs = listOf(
        RolePair("onPrimary on primary", { it.onPrimary }, { it.primary }),
        RolePair("onPrimaryContainer on primaryContainer", { it.onPrimaryContainer }, { it.primaryContainer }),
        RolePair("onSecondary on secondary", { it.onSecondary }, { it.secondary }),
        RolePair("onSecondaryContainer on secondaryContainer", { it.onSecondaryContainer }, { it.secondaryContainer }),
        RolePair("onTertiary on tertiary", { it.onTertiary }, { it.tertiary }),
        RolePair("onTertiaryContainer on tertiaryContainer", { it.onTertiaryContainer }, { it.tertiaryContainer }),
        RolePair("onError on error", { it.onError }, { it.error }),
        RolePair("onErrorContainer on errorContainer", { it.onErrorContainer }, { it.errorContainer }),
        RolePair("onSurface on surface", { it.onSurface }, { it.surface }),
        RolePair("onBackground on background", { it.onBackground }, { it.background }),
        RolePair("onSurface on surfaceContainerHighest", { it.onSurface }, { it.surfaceContainerHighest }),
        RolePair("onSurfaceVariant on surface", { it.onSurfaceVariant }, { it.surface }),
        RolePair("onSurfaceVariant on surfaceContainerHighest", { it.onSurfaceVariant }, { it.surfaceContainerHighest }),
        RolePair("error on surface", { it.error }, { it.surface }),
        RolePair("inverseOnSurface on inverseSurface", { it.inverseOnSurface }, { it.inverseSurface }),
    )

    private fun Color.argb(): Long = toArgb().toLong() and 0xFFFFFFFFL

    @Test
    fun theLightSchemeHoldsExactlyTheTablesValues() {
        for (role in table) {
            assertEquals("light ${role.name}", role.light, role.read(EasyFactLightColorScheme).argb())
        }
    }

    @Test
    fun theDarkSchemeHoldsExactlyTheTablesValues() {
        for (role in table) {
            assertEquals("dark ${role.name}", role.dark, role.read(EasyFactDarkColorScheme).argb())
        }
    }

    @Test
    fun everyRolePairTheAppUsesReachesAaInTheLightScheme() {
        for (pair in pairs) {
            val ratio = contrastRatio(pair.content(EasyFactLightColorScheme).argb(), pair.container(EasyFactLightColorScheme).argb())
            assertTrue("light ${pair.name} is $ratio, below $AA", ratio >= AA)
        }
    }

    @Test
    fun everyRolePairTheAppUsesReachesAaInTheDarkScheme() {
        for (pair in pairs) {
            val ratio = contrastRatio(pair.content(EasyFactDarkColorScheme).argb(), pair.container(EasyFactDarkColorScheme).argb())
            assertTrue("dark ${pair.name} is $ratio, below $AA", ratio >= AA)
        }
    }

    @Test
    fun theAttentionColourIsNotWithinThirtyFiveDegreesOfTheBandsAmber() {
        val band = EnvironmentLabels.band(Environment.TEST) ?: error("the test environment must have a band")
        val amberHues = listOf(band.lightBackground, band.darkBackground).map { labHue(it) }

        for ((mode, scheme) in listOf("light" to EasyFactLightColorScheme, "dark" to EasyFactDarkColorScheme)) {
            val hue = labHue(scheme.tertiaryContainer.argb())
            for (amber in amberHues) {
                val distance = hueDistance(hue, amber)
                assertTrue("$mode tertiaryContainer hue $hue is only $distance degrees from the band hue $amber", distance > 35.0)
            }
        }
    }

    @Test
    fun theHueHelperPlacesAmberNearEightyDegreesAndSlateBlueNearTwoSixty() {
        assertEquals(84.0, labHue(0xFFFFC107), 3.0)
        assertEquals(263.0, labHue(0xFFD2E4FF), 6.0)
    }

    @Test
    fun theHueDistanceWrapsAroundThreeSixty() {
        assertEquals(20.0, hueDistance(350.0, 10.0), 1e-9)
        assertEquals(180.0, hueDistance(0.0, 180.0), 1e-9)
    }

    private companion object {
        /** WCAG 2.x level AA for normal text. */
        const val AA = 4.5

        /** The CIE Lab hue angle, in degrees from 0 to 360, of an opaque ARGB colour (sRGB, D65). */
        fun labHue(argb: Long): Double {
            fun linear(shift: Int): Double {
                val c = ((argb shr shift) and 0xFF) / 255.0
                return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
            }
            val r = linear(16)
            val g = linear(8)
            val b = linear(0)
            val x = (0.4124564 * r + 0.3575761 * g + 0.1804375 * b) / 0.95047
            val y = 0.2126729 * r + 0.7151522 * g + 0.0721750 * b
            val z = (0.0193339 * r + 0.1191920 * g + 0.9503041 * b) / 1.08883
            fun f(t: Double) = if (t > 216.0 / 24389.0) cbrt(t) else (24389.0 / 27.0 * t + 16.0) / 116.0
            val a = 500.0 * (f(x) - f(y))
            val bStar = 200.0 * (f(y) - f(z))
            val degrees = Math.toDegrees(atan2(bStar, a))
            return if (degrees < 0) degrees + 360.0 else degrees
        }

        /** The shorter way round the hue circle between two angles, from 0 to 180 degrees. */
        fun hueDistance(first: Double, second: Double): Double {
            val difference = abs(first - second) % 360.0
            return if (difference > 180.0) 360.0 - difference else difference
        }
    }
}
