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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.neoterux.easyfact.R

/**
 * An `ExtendedFloatingActionButton` whose [label] reaches accessibility services.
 *
 * Material 3 1.4.0 wraps the text slot of the extended button in `clearAndSetSemantics {}`, so the visible label
 * is not in the semantics tree: TalkBack, Switch Access and Voice Access meet a clickable node with no name. The
 * icon is not wrapped, so its description is merged into the button's node; giving the icon the same words as the
 * visible label names the button without changing how it looks. The label is a parameter, not a literal, so the
 * words stay in `strings.xml`.
 *
 * Remove the icon description once Material 3 no longer clears the text slot; `ExtendedFabAccessibilityTest`
 * fails when that happens, so the label is never exposed twice.
 */
@Composable
fun LabelledFab(
    label: String,
    @DrawableRes icon: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ExtendedFloatingActionButton(
        onClick = onClick,
        modifier = modifier,
        icon = { Icon(painter = painterResource(icon), contentDescription = label) },
        text = { Text(text = label) },
    )
}

/** A fixed canvas, because a bare preview of a floating button would collapse. */
private const val PREVIEW_HEIGHT_DP = 96

@EasyFactPreviews
@Composable
private fun LabelledFabPreview() {
    EasyFactTheme {
        Surface {
            Box(modifier = Modifier.height(PREVIEW_HEIGHT_DP.dp)) {
                LabelledFab(label = stringResource(R.string.templates_create_action), icon = R.drawable.ic_add, onClick = {})
            }
        }
    }
}
