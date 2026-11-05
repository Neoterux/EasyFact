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

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.neoterux.easyfact.R

/**
 * The one dialog a form shows when its back would throw away typing that was not saved (05-UI-SPEC Shared
 * components, LD-4). Back itself never saves or applies anything; this only asks first.
 *
 * Both actions are verb plus object. The safe one, [onKeepEditing], is on the left and is also what dismissing
 * the dialog does (a tap outside or the system back), so unsaved typing is dropped only by the explicit,
 * error-coloured "Salir sin guardar" on the right (T-05-61).
 */
@Composable
fun DiscardChangesDialog(onKeepEditing: () -> Unit, onLeave: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeepEditing,
        title = { Text(text = stringResource(R.string.shared_discard_title)) },
        text = { Text(text = stringResource(R.string.shared_discard_body)) },
        dismissButton = {
            TextButton(onClick = onKeepEditing) { Text(text = stringResource(R.string.shared_discard_keep)) }
        },
        confirmButton = {
            TextButton(onClick = onLeave) {
                Text(
                    text = stringResource(R.string.shared_discard_leave),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
    )
}

@EasyFactPreviews
@Composable
private fun DiscardChangesDialogPreview() {
    EasyFactTheme {
        DiscardChangesDialog(onKeepEditing = {}, onLeave = {})
    }
}
