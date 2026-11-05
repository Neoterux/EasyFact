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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.neoterux.easyfact.R
import com.neoterux.easyfact.feature.worklist.domain.WorklistState

/**
 * A worklist row state as a glyph followed by a word (05-UI-SPEC Shared components), never colour alone. It reuses
 * [StatusLabel]'s layout (20dp glyph, 4dp gap); [StatusLabel] itself is unchanged.
 *
 * | state | word | glyph | word colour |
 * |-------|------|-------|-------------|
 * | [WorklistState.NEEDS_ATTENTION] | Requiere atención | cross | `error` |
 * | [WorklistState.DUE] | Pendiente | empty circle | `onSurface` |
 * | [WorklistState.DRAFT] | Borrador | half-filled circle | `onSurface` |
 * | [WorklistState.IN_PROGRESS] | En proceso | clock face | `onSurface` |
 * | [WorklistState.AUTHORIZED] | Autorizada | check | `onSurface` |
 * | [WorklistState.SKIPPED] | Omitida | dash | `onSurfaceVariant` |
 *
 * Six shapes, six words: distinct in grey scale. The glyph repeats the word, so it has no description of its own.
 * The word wraps; it is never cut.
 */
@Composable
fun WorklistStatusLabel(state: WorklistState, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val color = when (state) {
        WorklistState.NEEDS_ATTENTION -> colors.error
        WorklistState.DUE -> colors.onSurface
        WorklistState.DRAFT -> colors.onSurface
        WorklistState.IN_PROGRESS -> colors.onSurface
        WorklistState.AUTHORIZED -> colors.onSurface
        WorklistState.SKIPPED -> colors.onSurfaceVariant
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
        Text(text = stringResource(wordOf(state)), style = MaterialTheme.typography.labelLarge, color = color)
    }
}

private val GLYPH_SIZE = 20.dp

@DrawableRes
private fun glyphOf(state: WorklistState): Int = when (state) {
    WorklistState.NEEDS_ATTENTION -> R.drawable.ic_status_fail
    WorklistState.DUE -> R.drawable.ic_status_due
    WorklistState.DRAFT -> R.drawable.ic_status_draft
    WorklistState.IN_PROGRESS -> R.drawable.ic_status_progress
    WorklistState.AUTHORIZED -> R.drawable.ic_status_pass
    WorklistState.SKIPPED -> R.drawable.ic_status_unchecked
}

private fun wordOf(state: WorklistState): Int = when (state) {
    WorklistState.NEEDS_ATTENTION -> R.string.shared_status_needs_attention
    WorklistState.DUE -> R.string.shared_status_due
    WorklistState.DRAFT -> R.string.shared_status_draft
    WorklistState.IN_PROGRESS -> R.string.shared_status_in_progress
    WorklistState.AUTHORIZED -> R.string.shared_status_authorized
    WorklistState.SKIPPED -> R.string.shared_status_skipped
}

@EasyFactPreviews
@Composable
private fun WorklistStatusLabelPreview() {
    EasyFactTheme {
        Surface {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                WorklistState.entries.forEach { WorklistStatusLabel(it) }
            }
        }
    }
}
