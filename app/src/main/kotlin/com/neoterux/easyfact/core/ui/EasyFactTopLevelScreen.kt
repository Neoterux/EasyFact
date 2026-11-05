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

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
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
import androidx.compose.ui.unit.dp
import com.neoterux.easyfact.R

/**
 * The three top-level tabs, in the order the navigation bar shows them (05-UI-SPEC Shared components). The label
 * and the glyph of a tab live here, so the bar and any test of it read the same words.
 */
enum class TopLevelTab(@StringRes val label: Int, @DrawableRes val glyph: Int) {
    INVOICES(R.string.shared_tab_invoices, R.drawable.ic_nav_invoices),
    CUSTOMERS(R.string.shared_tab_customers, R.drawable.ic_nav_customers),
    TEMPLATES(R.string.shared_tab_templates, R.drawable.ic_nav_templates),
}

/**
 * The frame of a top-level tab: a Material 3 [Scaffold] with a small [TopAppBar] whose title is a heading and
 * whose one action opens the Setup hub, a [NavigationBar] with the three [TopLevelTab]s, and an optional
 * floating action (05-UI-SPEC Shared components, D-07).
 *
 * The bar has no navigation icon: a tab is a root, not a pushed screen. The settings action is on every tab so
 * the Setup hub stays one tap away wherever the user is (D-07). Each tab shows its glyph and its word at all
 * times; the glyph carries no description of its own because the label says it.
 *
 * [content] receives the scaffold padding and does not scroll by itself: a tab's own `LazyColumn` is its one
 * scroll container (LD-7), and it applies the padding it is handed. Insets are consumed once, by this scaffold;
 * the shell draws the test-environment band above it, so the frame draws no band of its own (T-05-60).
 *
 * [floatingAction] is where a tab puts its `ExtendedFloatingActionButton`; a list that has one reserves 88 dp at
 * its bottom so the last row is never covered.
 *
 * The bar and the navigation bar keep their stock heights and grow with the font scale; the tab labels are
 * never truncated (unverified at a font scale of 2 until the previews are rendered).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EasyFactTopLevelScreen(
    title: String,
    selectedTab: TopLevelTab,
    onSelectTab: (TopLevelTab) -> Unit,
    onSettings: () -> Unit,
    floatingAction: (@Composable () -> Unit)? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = title, modifier = Modifier.semantics { heading() }) },
                actions = {
                    IconButton(onClick = onSettings) {
                        Icon(
                            painter = painterResource(R.drawable.ic_settings),
                            contentDescription = stringResource(R.string.shared_settings),
                        )
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                TopLevelTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = tab == selectedTab,
                        onClick = { onSelectTab(tab) },
                        icon = { Icon(painter = painterResource(tab.glyph), contentDescription = null) },
                        label = { Text(text = stringResource(tab.label)) },
                        alwaysShowLabel = true,
                    )
                }
            }
        },
        floatingActionButton = { floatingAction?.invoke() },
        content = content,
    )
}

/** A fixed canvas, because a [Scaffold] fills whatever it is given and a bare preview would collapse. */
private const val PREVIEW_HEIGHT_DP = 520

@Composable
private fun TopLevelPreview(selectedTab: TopLevelTab, withFab: Boolean) {
    EasyFactTheme {
        Surface {
            Box(modifier = Modifier.height(PREVIEW_HEIGHT_DP.dp)) {
                EasyFactTopLevelScreen(
                    title = "Facturas del mes",
                    selectedTab = selectedTab,
                    onSelectTab = {},
                    onSettings = {},
                    floatingAction = if (withFab) {
                        {
                            ExtendedFloatingActionButton(
                                onClick = {},
                                icon = {
                                    Icon(painter = painterResource(R.drawable.ic_add), contentDescription = null)
                                },
                                text = { Text("Agregar cliente") },
                            )
                        }
                    } else {
                        null
                    },
                ) { padding ->
                    Text(text = "Contenido de prueba de la pestaña.", modifier = Modifier.padding(padding).padding(16.dp))
                }
            }
        }
    }
}

@EasyFactPreviews
@Composable
private fun TopLevelInvoicesPreview() = TopLevelPreview(TopLevelTab.INVOICES, withFab = false)

@EasyFactPreviews
@Composable
private fun TopLevelCustomersPreview() = TopLevelPreview(TopLevelTab.CUSTOMERS, withFab = false)

@EasyFactPreviews
@Composable
private fun TopLevelTemplatesPreview() = TopLevelPreview(TopLevelTab.TEMPLATES, withFab = false)

@EasyFactPreviews
@Composable
private fun TopLevelInvoicesWithFabPreview() = TopLevelPreview(TopLevelTab.INVOICES, withFab = true)

@EasyFactPreviews
@Composable
private fun TopLevelCustomersWithFabPreview() = TopLevelPreview(TopLevelTab.CUSTOMERS, withFab = true)

@EasyFactPreviews
@Composable
private fun TopLevelTemplatesWithFabPreview() = TopLevelPreview(TopLevelTab.TEMPLATES, withFab = true)
