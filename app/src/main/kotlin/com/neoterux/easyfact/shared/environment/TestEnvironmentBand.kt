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

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.invoicing.mapping.Environment

/** The test tag of the band, for the tests that look for it. */
const val TEST_ENVIRONMENT_BAND_TAG = "test-environment-band"

/**
 * The persistent marker that the app is working in the test environment (D-26, SETUP-12).
 *
 * It draws nothing for `null` or production. For the test environment it is a full-width row that sits below
 * the status bar and grows with the text, so it wraps instead of truncating at the largest font scale. It is
 * deliberately inert: it takes no input and has no close affordance, because a test document must never look
 * legally valid. Text and colours come only from [EnvironmentLabels].
 */
@Composable
fun TestEnvironmentBand(environment: Environment?, modifier: Modifier = Modifier) {
    if (environment == null) return
    val spec = EnvironmentLabels.band(environment) ?: return
    val dark = isSystemInDarkTheme()
    val background = Color(if (dark) spec.darkBackground else spec.lightBackground)
    val foreground = Color(if (dark) spec.darkForeground else spec.lightForeground)

    Surface(
        color = background,
        contentColor = foreground,
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .semantics(mergeDescendants = true) { heading() }
            .testTag(TEST_ENVIRONMENT_BAND_TAG),
    ) {
        Box(
            modifier = Modifier
                .heightIn(min = 40.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = stringResource(spec.text),
                style = MaterialTheme.typography.titleSmall,
                color = foreground,
            )
        }
    }
}

@Preview(name = "Test band, light", showBackground = true)
@Preview(name = "Test band, dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Test band, largest font", showBackground = true, fontScale = 2f, widthDp = 320)
@Composable
private fun TestEnvironmentBandPreview() {
    EasyFactTheme { TestEnvironmentBand(environment = Environment.TEST) }
}
