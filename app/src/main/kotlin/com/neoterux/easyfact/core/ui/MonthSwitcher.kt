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

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.neoterux.easyfact.R
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The month as the user reads it, `Octubre 2026` (05-UI-SPEC): the es-EC `LLLL yyyy` pattern with the first letter
 * upper-cased. It is computed in the UI layer and never reaches a document.
 */
object MonthLabel {

    private val locale = Locale.forLanguageTag("es-EC")

    fun format(month: YearMonth): String =
        month.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale)).replaceFirstChar { it.titlecase(locale) }
}

/**
 * The month with a chevron on each side (D-06). The month is a heading and wraps between the two 48dp chevrons
 * instead of being cut at the largest font. With [canGoNext] false the "Mes siguiente" chevron is disabled and
 * drawn with the stock disabled alpha.
 */
@Composable
fun MonthSwitcher(
    period: YearMonth,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    canGoNext: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onPrevious) {
            Icon(
                painter = painterResource(R.drawable.ic_chevron_left),
                contentDescription = stringResource(R.string.shared_month_previous),
            )
        }
        Text(
            text = MonthLabel.format(period),
            modifier = Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        IconButton(onClick = onNext, enabled = canGoNext) {
            Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = stringResource(R.string.shared_month_next),
            )
        }
    }
}

@EasyFactPreviews
@Composable
private fun MonthSwitcherPreview() {
    EasyFactTheme {
        Surface {
            MonthSwitcher(
                period = YearMonth.of(2026, 10),
                onPrevious = {},
                onNext = {},
                canGoNext = true,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@EasyFactPreviews
@Composable
private fun MonthSwitcherNextDisabledPreview() {
    EasyFactTheme {
        Surface {
            MonthSwitcher(
                period = YearMonth.of(2026, 10),
                onPrevious = {},
                onNext = {},
                canGoNext = false,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@EasyFactPreviews
@Composable
private fun MonthSwitcherLongMonthPreview() {
    EasyFactTheme {
        Surface {
            MonthSwitcher(
                period = YearMonth.of(2026, 9),
                onPrevious = {},
                onNext = {},
                canGoNext = true,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}
