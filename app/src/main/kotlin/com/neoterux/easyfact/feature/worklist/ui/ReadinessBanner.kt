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

package com.neoterux.easyfact.feature.worklist.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.EasyFactPreviews
import com.neoterux.easyfact.core.ui.EasyFactTheme

/**
 * The readiness banner (UI-SPEC shared components, D-07): a sentence naming what is missing before invoices can be
 * issued and, below it, the button that opens the Setup hub. The banner itself is not clickable, so the button is
 * its one target. It never blocks drafts or review; only committing is blocked, by the readiness use case.
 *
 * [missingTitles] are the hub row titles of the failing hard items, already distinct and in the hub's order.
 */
@Composable
fun ReadinessBanner(missingTitles: List<String>, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.tertiaryContainer,
        contentColor = colors.onTertiaryContainer,
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                Icon(painter = painterResource(R.drawable.ic_status_warn), contentDescription = null)
                Text(
                    text = stringResource(
                        R.string.worklist_banner_missing,
                        missingTitles.joinToString(separator = stringResource(R.string.worklist_banner_separator)),
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
            }
            TextButton(onClick = onOpen, modifier = Modifier.align(Alignment.End)) {
                Text(text = stringResource(R.string.worklist_banner_action))
            }
        }
    }
}

@EasyFactPreviews
@Composable
private fun ReadinessBannerOneMissingPreview() {
    EasyFactTheme {
        Surface {
            ReadinessBanner(missingTitles = listOf("Certificado"), onOpen = {}, modifier = Modifier.padding(16.dp))
        }
    }
}

@EasyFactPreviews
@Composable
private fun ReadinessBannerThreeMissingPreview() {
    EasyFactTheme {
        Surface {
            ReadinessBanner(
                missingTitles = listOf("Datos del emisor", "Certificado", "Numeración"),
                onOpen = {},
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}
