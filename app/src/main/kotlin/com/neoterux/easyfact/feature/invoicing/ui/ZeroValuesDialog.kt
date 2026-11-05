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

package com.neoterux.easyfact.feature.invoicing.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.EasyFactPreviews
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.core.ui.MoneyFormatter
import java.math.BigDecimal

/**
 * "Issue with zero values?" (Phase 3 D-27): the confirmation between a draft with a typed zero and the commit. It is
 * shown only once a commit implementation is bound (Phase 6), because until then **Emitir factura** cannot be pressed.
 *
 * With [zeroLines] above zero the body names how many lines have a zero quantity, which is what the user can act on;
 * otherwise, with [zeroTotal], it says the invoice total is zero. The dismiss action, "Revisar cantidades", is the
 * safe one and also the way out by the back button or a tap outside. Both texts fit at the largest font scale
 * because the dialog holds one sentence.
 */
@Composable
fun ZeroValuesDialog(zeroLines: Int, zeroTotal: Boolean, onReview: () -> Unit, onIssueAnyway: () -> Unit) {
    AlertDialog(
        onDismissRequest = onReview,
        title = { Text(text = stringResource(R.string.review_zero_title)) },
        text = {
            Text(
                text = if (zeroLines == 0 && zeroTotal) {
                    stringResource(R.string.review_zero_total_body, MoneyFormatter.format(BigDecimal.ZERO))
                } else {
                    pluralStringResource(R.plurals.review_zero_lines_body, zeroLines, zeroLines)
                },
            )
        },
        dismissButton = {
            TextButton(onClick = onReview) { Text(text = stringResource(R.string.review_zero_review)) }
        },
        confirmButton = {
            TextButton(onClick = onIssueAnyway) { Text(text = stringResource(R.string.review_zero_confirm)) }
        },
    )
}

@EasyFactPreviews
@Composable
private fun ZeroValuesDialogLinesPreview() {
    EasyFactTheme {
        ZeroValuesDialog(zeroLines = 2, zeroTotal = false, onReview = {}, onIssueAnyway = {})
    }
}

@EasyFactPreviews
@Composable
private fun ZeroValuesDialogOneLinePreview() {
    EasyFactTheme {
        ZeroValuesDialog(zeroLines = 1, zeroTotal = false, onReview = {}, onIssueAnyway = {})
    }
}

@EasyFactPreviews
@Composable
private fun ZeroValuesDialogTotalPreview() {
    EasyFactTheme {
        ZeroValuesDialog(zeroLines = 0, zeroTotal = true, onReview = {}, onIssueAnyway = {})
    }
}
