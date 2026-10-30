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

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/*
 * The scheme's values come from plan 04-25's role table, generated with Google's material-color-utilities 0.3.0:
 * seed #8A5D4A ("muted clay"), the stock tonal-spot variant, contrast level 0. The tertiary palette is overridden to
 * slate blue (hue 255, chroma 24) because the automatic tertiary was a pale yellow, too close to the amber of the
 * test-environment band, and amber is reserved for that band. Do not regenerate or hand-tune a value: change the
 * seed and regenerate the whole table. EasyFactThemeTest holds every value and the contrast of the pairs in use.
 */

/** The fixed light scheme (see [EasyFactTheme]). */
internal val EasyFactLightColorScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF8E4D30),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDBCD),
    onPrimaryContainer = Color(0xFF71361B),
    inversePrimary = Color(0xFFFFB597),
    secondary = Color(0xFF77574A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFFDBCD),
    onSecondaryContainer = Color(0xFF5D4034),
    tertiary = Color(0xFF4A607C),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFD2E4FF),
    onTertiaryContainer = Color(0xFF324863),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    background = Color(0xFFFFF8F6),
    onBackground = Color(0xFF231A16),
    surface = Color(0xFFFFF8F6),
    onSurface = Color(0xFF231A16),
    surfaceVariant = Color(0xFFF5DED6),
    onSurfaceVariant = Color(0xFF53443E),
    outline = Color(0xFF85736D),
    outlineVariant = Color(0xFFD8C2BA),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFF382E2A),
    inverseOnSurface = Color(0xFFFFEDE7),
    surfaceDim = Color(0xFFE8D6D0),
    surfaceBright = Color(0xFFFFF8F6),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFF1EC),
    surfaceContainer = Color(0xFFFCEAE4),
    surfaceContainerHigh = Color(0xFFF6E4DE),
    surfaceContainerHighest = Color(0xFFF1DFD9),
)

/** The fixed dark scheme (see [EasyFactTheme]). */
internal val EasyFactDarkColorScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFFFFB597),
    onPrimary = Color(0xFF552107),
    primaryContainer = Color(0xFF71361B),
    onPrimaryContainer = Color(0xFFFFDBCD),
    inversePrimary = Color(0xFF8E4D30),
    secondary = Color(0xFFE7BEAE),
    onSecondary = Color(0xFF442A1F),
    secondaryContainer = Color(0xFF5D4034),
    onSecondaryContainer = Color(0xFFFFDBCD),
    tertiary = Color(0xFFB2C8E8),
    onTertiary = Color(0xFF1B324B),
    tertiaryContainer = Color(0xFF324863),
    onTertiaryContainer = Color(0xFFD2E4FF),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF1A110E),
    onBackground = Color(0xFFF1DFD9),
    surface = Color(0xFF1A110E),
    onSurface = Color(0xFFF1DFD9),
    surfaceVariant = Color(0xFF53443E),
    onSurfaceVariant = Color(0xFFD8C2BA),
    outline = Color(0xFFA08D86),
    outlineVariant = Color(0xFF53443E),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFFF1DFD9),
    inverseOnSurface = Color(0xFF382E2A),
    surfaceDim = Color(0xFF1A110E),
    surfaceBright = Color(0xFF423733),
    surfaceContainerLowest = Color(0xFF140C09),
    surfaceContainerLow = Color(0xFF231A16),
    surfaceContainer = Color(0xFF271E1A),
    surfaceContainerHigh = Color(0xFF322824),
    surfaceContainerHighest = Color(0xFF3D322E),
)

/**
 * The app's Material 3 theme, light or dark by the system setting.
 *
 * The colour scheme is fixed ([EasyFactLightColorScheme], [EasyFactDarkColorScheme]) and dynamic colour is
 * deliberately not used: the scheme must be the same on every device so the contrast of what sits on it, and the
 * distance of the attention colour from the test-environment band's amber, stay predictable (LD-3).
 */
@Composable
fun EasyFactTheme(content: @Composable () -> Unit) {
    val colorScheme = if (isSystemInDarkTheme()) EasyFactDarkColorScheme else EasyFactLightColorScheme
    MaterialTheme(colorScheme = colorScheme, content = content)
}
