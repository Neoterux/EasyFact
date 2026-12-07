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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.neoterux.easyfact.R

/*
 * Small accessibility helpers shared by the screens. Each one exists because of how Compose hands semantics to the
 * platform: a description set on a merging node (a text field with a label, a button, a list item) is moved to a
 * separate child and read in addition to the node's text, so a name is always set on an inner child instead.
 */

/**
 * The fault as the field's own error semantics. Material only sets the generic "invalid input" there, so a screen
 * reader would not hear which fault it is; the message the user sees under the field is the one it reads.
 */
fun Modifier.fieldError(message: String?): Modifier =
    if (message == null) this else semantics { error(message) }

/**
 * Makes TAB leave a multi-line text field instead of typing a tab into it. Compose moves focus on TAB only for
 * single-line fields; a multi-line one inserts the character and keeps focus, a keyboard trap (WCAG 2.1.2) that also
 * puts tabs into the value. TAB (key down, no CTRL, ALT or META) moves focus to the next control and SHIFT+TAB to the
 * previous one; the key is consumed so no tab character reaches the field. Other keys, and TAB with CTRL, ALT or META
 * (which the platform may use for its own navigation), are left alone. For a field that is a single line by nature,
 * prefer `singleLine = true`, which already behaves this way.
 */
fun Modifier.tabMovesFocus(): Modifier = composed {
    val focusManager = LocalFocusManager.current
    onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown && event.key == Key.Tab &&
            !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed
        ) {
            focusManager.moveFocus(if (event.isShiftPressed) FocusDirection.Previous else FocusDirection.Next)
            true
        } else {
            false
        }
    }
}

/**
 * A row of read-only pieces (a label and its amount) spoken as one stop instead of one per piece. Not for rows that
 * hold a control: merging would swallow the control's own focus.
 */
fun Modifier.mergedRow(): Modifier = semantics(mergeDescendants = true) {}

/**
 * Marks a node whose text is a status that changes while the user waits: a screen reader reads the new text politely,
 * after what it is saying now. The node has to exist before the text changes; a node that first appears with its
 * text may stay silent on some screen reader versions.
 */
fun Modifier.politeStatus(): Modifier = semantics { liveRegion = LiveRegionMode.Polite }

/**
 * The text of a button's content. A disabled button keeps the reason it is disabled as separate text under it, so on
 * its own the button would be read as just "dimmed". When [reason] is given, the button is spoken as "[text]. [reason]".
 * The description is on this inner text, not on the button, because the button merges its children.
 * [status] makes the text a polite live region, for a label that turns into "Guardando...".
 */
@Composable
fun ButtonLabel(text: String, modifier: Modifier = Modifier, reason: String? = null, status: Boolean = false) {
    var semanticsModifier: Modifier = modifier
    if (reason != null) {
        val spoken = stringResource(R.string.shared_button_with_reason, text, reason)
        semanticsModifier = semanticsModifier.semantics { contentDescription = spoken }
    }
    if (status) semanticsModifier = semanticsModifier.politeStatus()
    Text(text = text, modifier = semanticsModifier)
}

/**
 * A spinner with its words, for a screen that is loading: the pair is one merged node reading [text], and the spinner
 * itself says nothing (a bare indicator has no name of its own). It is not a live region: a screen that opens on it
 * has nothing to change from, so the words are found by exploring, not announced.
 */
@Composable
fun BusyLabel(modifier: Modifier = Modifier, text: String = stringResource(R.string.shared_loading)) {
    Row(
        modifier = modifier.mergedRow(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(24.dp).clearAndSetSemantics {}, strokeWidth = 3.dp)
        Text(text = text, style = MaterialTheme.typography.bodyMedium)
    }
}

@EasyFactPreviews
@Composable
private fun ButtonLabelPreview() {
    EasyFactTheme {
        Surface {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = {}) { ButtonLabel(text = "Guardar plantilla") }
                Button(onClick = {}, enabled = false) {
                    ButtonLabel(text = "Emitir factura", reason = "Falta escribir la cantidad de 2 líneas.")
                }
                Button(onClick = {}, enabled = false) { ButtonLabel(text = "Guardando...", status = true) }
            }
        }
    }
}

@EasyFactPreviews
@Composable
private fun BusyLabelPreview() {
    EasyFactTheme { Surface { BusyLabel() } }
}
