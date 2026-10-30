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

/** The fixed light scheme (see [EasyFactTheme]). */
internal val EasyFactLightColorScheme: ColorScheme = lightColorScheme()

/** The fixed dark scheme (see [EasyFactTheme]). */
internal val EasyFactDarkColorScheme: ColorScheme = darkColorScheme()

/**
 * The app's Material 3 theme, light or dark by the system setting.
 *
 * Dynamic colour is deliberately not used: the colour scheme must be the same on every device so the
 * contrast of what sits on it, the test-environment band above all, stays predictable.
 */
@Composable
fun EasyFactTheme(content: @Composable () -> Unit) {
    val colorScheme = if (isSystemInDarkTheme()) EasyFactDarkColorScheme else EasyFactLightColorScheme
    MaterialTheme(colorScheme = colorScheme, content = content)
}
