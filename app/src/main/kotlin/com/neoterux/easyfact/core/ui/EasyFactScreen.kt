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

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.neoterux.easyfact.R

/**
 * The frame of every non-root screen: a Material 3 [Scaffold] with a small [TopAppBar] whose navigation icon is the
 * back arrow, and the content below it (04-UI-SPEC Global rules).
 *
 * The bar is fixed. [content] sits in the screen's one vertical scroll container, so a screen that grows at a large
 * font scale scrolls here and nowhere else; a screen must not add a second scroll container of its own. Insets are
 * applied once, by the scaffold; a screen pads for nothing but its own 16 dp margin. [onBack] behaves like the
 * system back: it never saves, confirms or applies a default.
 *
 * The bar keeps the stock height. A title long enough to wrap at the largest font scale may clip; every title in
 * this phase is one short noun (unverified until previewed on a device).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EasyFactScreen(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = title, modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_back),
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Preview(name = "light", showBackground = true, heightDp = 400)
@Preview(name = "dark", showBackground = true, heightDp = 400, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "largest font", showBackground = true, heightDp = 600, fontScale = 2f)
private annotation class ScreenPreviews

@ScreenPreviews
@Composable
private fun EasyFactScreenShortTitlePreview() {
    EasyFactTheme {
        Surface {
            EasyFactScreen(title = "Certificado", onBack = {}) {
                Text("Contenido de prueba de la pantalla.")
            }
        }
    }
}

@ScreenPreviews
@Composable
private fun EasyFactScreenLongTitlePreview() {
    EasyFactTheme {
        Surface {
            EasyFactScreen(title = "Datos del emisor y de su establecimiento", onBack = {}) {
                Text("Contenido de prueba de la pantalla.")
            }
        }
    }
}
