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

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.EasyFactPreviews
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.core.ui.MonthLabel
import java.time.YearMonth
import java.util.Locale

/** The month inside a sentence: "octubre 2026". At the start of a sentence [MonthLabel] is used as it is. */
internal fun monthInSentence(month: YearMonth): String =
    MonthLabel.format(month).replaceFirstChar { it.lowercase(Locale.forLanguageTag("es-EC")) }

/**
 * "Issue another invoice this month?" (D-13): the one confirmation that stands between an authorized document and a
 * second one. Plan 05-16 reuses it from the document screen. The dismiss action is the safe one.
 */
@Composable
fun DuplicateGuardDialog(templateName: String, month: YearMonth, onKeep: () -> Unit, onIssue: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(text = stringResource(R.string.worklist_dialog_duplicate_title)) },
        text = {
            Text(
                text = stringResource(R.string.worklist_dialog_duplicate_body, templateName, monthInSentence(month)),
            )
        },
        dismissButton = {
            TextButton(onClick = onKeep) { Text(text = stringResource(R.string.worklist_dialog_duplicate_keep)) }
        },
        confirmButton = {
            TextButton(onClick = onIssue) { Text(text = stringResource(R.string.worklist_dialog_duplicate_confirm)) }
        },
    )
}

/** "Bill this month again?" when a skipped row is tapped. */
@Composable
fun RestoreSkippedDialog(templateName: String, month: YearMonth, onKeep: () -> Unit, onRestore: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(text = stringResource(R.string.worklist_dialog_restore_title)) },
        text = {
            Text(text = stringResource(R.string.worklist_dialog_restore_body, templateName, monthInSentence(month)))
        },
        dismissButton = {
            TextButton(onClick = onKeep) { Text(text = stringResource(R.string.worklist_dialog_restore_keep)) }
        },
        confirmButton = {
            TextButton(onClick = onRestore) { Text(text = stringResource(R.string.worklist_dialog_restore_confirm)) }
        },
    )
}

/** "Do not bill this month?" on a row with a draft: skipping discards what was typed, so it asks. */
@Composable
fun SkipWithDraftDialog(templateName: String, onKeep: () -> Unit, onSkip: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(text = stringResource(R.string.worklist_dialog_skip_title)) },
        text = { Text(text = stringResource(R.string.worklist_dialog_skip_body, templateName)) },
        dismissButton = {
            TextButton(onClick = onKeep) { Text(text = stringResource(R.string.worklist_dialog_skip_keep)) }
        },
        confirmButton = {
            TextButton(onClick = onSkip) { Text(text = stringResource(R.string.worklist_dialog_skip_confirm)) }
        },
    )
}

/** "Discard the draft?" with the destructive confirmation in the error colour. Plan 05-16 reuses it. */
@Composable
fun DiscardDraftDialog(onKeep: () -> Unit, onDiscard: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(text = stringResource(R.string.worklist_dialog_discard_title)) },
        text = { Text(text = stringResource(R.string.worklist_dialog_discard_body)) },
        dismissButton = {
            TextButton(onClick = onKeep) { Text(text = stringResource(R.string.worklist_dialog_discard_keep)) }
        },
        confirmButton = {
            TextButton(onClick = onDiscard) {
                Text(
                    text = stringResource(R.string.worklist_dialog_discard_confirm),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
    )
}

private const val PREVIEW_TEMPLATE = "Servicios profesionales mensuales"
private val PREVIEW_MONTH: YearMonth = YearMonth.of(2026, 10)

@EasyFactPreviews
@Composable
private fun DuplicateGuardDialogPreview() {
    EasyFactTheme {
        DuplicateGuardDialog(PREVIEW_TEMPLATE, PREVIEW_MONTH, onKeep = {}, onIssue = {})
    }
}

@EasyFactPreviews
@Composable
private fun RestoreSkippedDialogPreview() {
    EasyFactTheme {
        RestoreSkippedDialog(PREVIEW_TEMPLATE, PREVIEW_MONTH, onKeep = {}, onRestore = {})
    }
}

@EasyFactPreviews
@Composable
private fun SkipWithDraftDialogPreview() {
    EasyFactTheme {
        SkipWithDraftDialog(PREVIEW_TEMPLATE, onKeep = {}, onSkip = {})
    }
}

@EasyFactPreviews
@Composable
private fun DiscardDraftDialogPreview() {
    EasyFactTheme {
        DiscardDraftDialog(onKeep = {}, onDiscard = {})
    }
}
