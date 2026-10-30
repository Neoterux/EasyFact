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
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.neoterux.easyfact.R
import com.neoterux.easyfact.invoicing.setup.ItemState

/**
 * A status as a glyph followed by a word (04-UI-SPEC Shared components): never colour alone. The four states have
 * four distinct shapes (check, cross, triangle, dash), so the state reads the same in grey scale.
 *
 * | state | glyph | word colour |
 * |-------|-------|-------------|
 * | [ItemState.PASS] | check | `onSurface` |
 * | [ItemState.FAIL] | cross | `error` |
 * | [ItemState.WARN] | triangle | `onSurface` |
 * | [ItemState.NOT_CHECKED] | dash | `onSurfaceVariant` |
 *
 * The glyph repeats what the word says, so it has no description of its own. The word wraps; it is never cut.
 */
@Composable
fun StatusLabel(state: ItemState, text: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val color = when (state) {
        ItemState.PASS -> colors.onSurface
        ItemState.FAIL -> colors.error
        ItemState.WARN -> colors.onSurface
        ItemState.NOT_CHECKED -> colors.onSurfaceVariant
    }
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(glyphOf(state)),
            contentDescription = null,
            modifier = Modifier.size(GLYPH_SIZE),
            tint = color,
        )
        Text(text = text, style = MaterialTheme.typography.labelLarge, color = color)
    }
}

private val GLYPH_SIZE = 20.dp

@DrawableRes
private fun glyphOf(state: ItemState): Int = when (state) {
    ItemState.PASS -> R.drawable.ic_status_pass
    ItemState.FAIL -> R.drawable.ic_status_fail
    ItemState.WARN -> R.drawable.ic_status_warn
    ItemState.NOT_CHECKED -> R.drawable.ic_status_unchecked
}

@Preview(name = "light", showBackground = true)
@Preview(name = "dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "largest font", showBackground = true, fontScale = 2f)
private annotation class StatusLabelPreviews

@StatusLabelPreviews
@Composable
private fun StatusLabelStatesPreview() {
    EasyFactTheme {
        Surface {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                StatusLabel(ItemState.PASS, "Vigente")
                StatusLabel(ItemState.FAIL, "Pendiente")
                StatusLabel(ItemState.WARN, "Vence pronto")
                StatusLabel(ItemState.NOT_CHECKED, "Sin comprobar")
            }
        }
    }
}
