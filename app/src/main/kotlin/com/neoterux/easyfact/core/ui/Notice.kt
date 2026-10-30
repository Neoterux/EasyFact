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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.neoterux.easyfact.R

/** How a [Notice] reads: the colour role and the glyph that goes with it (04-UI-SPEC Shared components). */
enum class NoticeTone {
    /** Success or plain information, on the neutral container. */
    NEUTRAL,

    /** A warning that does not block: the attention container and a triangle. */
    ATTENTION,

    /** A failure that blocks: the error container and a cross. */
    BLOCKING,
}

/**
 * An inline message that stays on the screen until the cause is fixed: never a snackbar, toast or dialog (X-7). It
 * is not interactive and has no close affordance. The text is announced when it appears.
 *
 * [NoticeTone.NEUTRAL] shows a check glyph only when [success] is set. Colours are roles, so the dark theme and a
 * later seed colour need no change here.
 */
@Composable
fun Notice(tone: NoticeTone, text: String, modifier: Modifier = Modifier, success: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val container = when (tone) {
        NoticeTone.NEUTRAL -> colors.surfaceContainerHighest
        NoticeTone.ATTENTION -> colors.tertiaryContainer
        NoticeTone.BLOCKING -> colors.errorContainer
    }
    val content = when (tone) {
        NoticeTone.NEUTRAL -> colors.onSurface
        NoticeTone.ATTENTION -> colors.onTertiaryContainer
        NoticeTone.BLOCKING -> colors.onErrorContainer
    }
    val glyph = when (tone) {
        NoticeTone.NEUTRAL -> if (success) R.drawable.ic_status_pass else null
        NoticeTone.ATTENTION -> R.drawable.ic_status_warn
        NoticeTone.BLOCKING -> R.drawable.ic_status_fail
    }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.medium,
        color = container,
        contentColor = content,
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (glyph != null) Icon(painter = painterResource(glyph), contentDescription = null)
            Text(text = text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        }
    }
}

@Preview(name = "light", showBackground = true, heightDp = 420)
@Preview(name = "dark", showBackground = true, heightDp = 420, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "largest font", showBackground = true, heightDp = 900, fontScale = 2f)
private annotation class NoticePreviews

@NoticePreviews
@Composable
private fun NoticeTonesPreview() {
    EasyFactTheme {
        Surface {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Notice(NoticeTone.NEUTRAL, "Su certificado quedó guardado.", success = true)
                Notice(NoticeTone.NEUTRAL, "Los comprobantes de prueba no tienen validez tributaria.")
                Notice(NoticeTone.ATTENTION, "Recomendación: active un bloqueo de pantalla en los ajustes del teléfono.")
                Notice(NoticeTone.BLOCKING, "La contraseña no coincide. Escríbala otra vez.")
            }
        }
    }
}
