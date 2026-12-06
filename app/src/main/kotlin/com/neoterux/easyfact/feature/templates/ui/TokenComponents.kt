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

package com.neoterux.easyfact.feature.templates.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.EasyFactPreviews
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.core.ui.mergedRow
import com.neoterux.easyfact.feature.templates.domain.PreviewItem
import com.neoterux.easyfact.invoicing.placeholder.BillingPeriod
import com.neoterux.easyfact.invoicing.placeholder.PlaceholderContext
import com.neoterux.easyfact.invoicing.placeholder.PlaceholderResolver
import java.time.YearMonth

/**
 * Puts a token into a text at the cursor (UI-SPEC S8.3), so the user never has to type a brace. Pure: the same
 * function serves the line fields and the extra-field values, and the unit test needs no UI.
 */
object TokenInsertion {

    /**
     * [text] with [token] written over the selection [selectionStart] to [selectionEnd] (either order, clamped to
     * the text), and the cursor position just after the token.
     */
    fun insert(text: String, selectionStart: Int, selectionEnd: Int, token: String): Pair<String, Int> {
        val start = minOf(selectionStart, selectionEnd).coerceIn(0, text.length)
        val end = maxOf(selectionStart, selectionEnd).coerceIn(0, text.length)
        val inserted = text.substring(0, start) + token + text.substring(end)
        return inserted to start + token.length
    }
}

/** This value with [token] written at its cursor or over its selection, and the cursor after the token. */
internal fun TextFieldValue.withToken(token: String): TextFieldValue {
    val (text, cursor) = TokenInsertion.insert(text, selection.start, selection.end, token)
    return TextFieldValue(text = text, selection = TextRange(cursor))
}

/**
 * The eight tokens the chips offer, in the UI-SPEC order. Every [token] is a member of the resolver's closed,
 * case-sensitive token set (`PlaceholderResolver`); the sequence token is deliberately absent, because it resolves
 * only when the invoice is committed. [labelRes] takes the current example as its one argument when
 * [hasExample] is set, and takes none otherwise.
 */
enum class TokenChip(val token: String, @StringRes val labelRes: Int, val hasExample: Boolean) {
    YEAR("{YYYY}", R.string.template_steps_chip_year, true),
    YEAR_SHORT("{YY}", R.string.template_steps_chip_year_short, true),
    MONTH("{MM}", R.string.template_steps_chip_month, true),
    MONTH_NAME("{Month_name}", R.string.template_steps_chip_month_name, true),
    PERIOD_START("{PERIOD_START}", R.string.template_steps_chip_period_start, false),
    PERIOD_END("{PERIOD_END}", R.string.template_steps_chip_period_end, false),
    CUSTOMER_NAME("{CUSTOMER_NAME}", R.string.template_steps_chip_customer_name, false),
    CUSTOMER_ID("{CUSTOMER_ID}", R.string.template_steps_chip_customer_id, false),
    ;

    /**
     * What the token would write for [month], from the core resolver itself so the chip never disagrees with the
     * document, or `null` for a chip that shows no example. The customer fields are empty here: a chip never
     * shows customer data.
     */
    fun example(month: YearMonth): String? {
        if (!hasExample) return null
        val context = PlaceholderContext(BillingPeriod.ofMonth(month), customerName = "", customerId = "")
        return PlaceholderResolver.preview(token, context).value.text
    }
}

/**
 * The wrapping row of token chips under a pair of pattern fields (UI-SPEC S8.3): a `titleMedium` "Insertar en
 * {campo}" and a `FlowRow`, never a scrolling row, so every chip stays visible at the largest font. Each label is a
 * plain word with the example for [exampleMonth] in brackets where one helps ("Año (2026)").
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TokenChips(
    fieldLabel: String,
    exampleMonth: YearMonth,
    onInsert: (TokenChip) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.template_steps_chips_title, fieldLabel),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (chip in TokenChip.entries) {
                val example = chip.example(exampleMonth)
                val label = if (example != null) stringResource(chip.labelRes, example) else stringResource(chip.labelRes)
                AssistChip(onClick = { onInsert(chip) }, label = { Text(text = label) })
            }
        }
    }
}

/**
 * What a pattern will write, live (UI-SPEC S8.3, D-26): a `surfaceContainerHighest` block with "Se verá así: {texto}"
 * and one attention line per token the resolver did not recognise, "No se reconoce {FOO}. Saldrá tal cual." The
 * names arrive without braces, so the braces are added here. A name that is empty stands for a brace that was never
 * completed, which is worded without showing `{}`.
 */
@Composable
fun TokenPreview(item: PreviewItem, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        // One unit: the resolved text and the unknown-token lines are read together, not as separate stops.
        Column(modifier = Modifier.padding(12.dp).mergedRow(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = if (item.text.isEmpty()) {
                    stringResource(R.string.template_steps_preview_empty)
                } else {
                    stringResource(R.string.template_steps_preview, item.text)
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            for (name in item.unknownTokens) UnknownTokenLine(name)
        }
    }
}

/**
 * One attention line for a token the resolver did not recognise: a triangle and "No se reconoce {FOO}. Saldrá tal
 * cual." [name] has no braces; an empty name stands for a brace that was never completed. Shared by the live token
 * preview and the editor's preview step, so both word it the same way.
 */
@Composable
internal fun UnknownTokenLine(name: String, modifier: Modifier = Modifier) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        Icon(
            painter = painterResource(R.drawable.ic_status_warn),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = if (name.isEmpty()) {
                stringResource(R.string.template_steps_unknown_token_unfinished)
            } else {
                stringResource(R.string.template_steps_unknown_token, "{$name}")
            },
            style = MaterialTheme.typography.bodyMedium,
            // Braces are read as "left brace" or skipped; the token is spoken as its name.
            modifier = Modifier.weight(1f).then(
                if (name.isEmpty()) {
                    Modifier
                } else {
                    val spoken = stringResource(R.string.template_steps_unknown_token, name)
                    Modifier.semantics { contentDescription = spoken }
                },
            ),
        )
    }
}

// --- Previews: synthetic values only -------------------------------------------------------------------------

@EasyFactPreviews
@Composable
private fun TokenChipsPreview() {
    EasyFactTheme {
        Surface {
            TokenChips(
                fieldLabel = "Descripción",
                exampleMonth = YearMonth.of(2026, 10),
                onInsert = {},
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@EasyFactPreviews
@Composable
private fun TokenPreviewPreview() {
    EasyFactTheme {
        Surface {
            TokenPreview(
                item = PreviewItem(text = "Servicios profesionales Octubre 2026", unknownTokens = emptyList()),
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@EasyFactPreviews
@Composable
private fun TokenPreviewUnknownTokensPreview() {
    EasyFactTheme {
        Surface {
            TokenPreview(
                item = PreviewItem(text = "{PREFIX}-2610-{SUFFIX}", unknownTokens = listOf("PREFIX", "SUFFIX", "")),
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@EasyFactPreviews
@Composable
private fun TokenPreviewEmptyPreview() {
    EasyFactTheme {
        Surface {
            TokenPreview(item = PreviewItem(text = "", unknownTokens = emptyList()), modifier = Modifier.padding(16.dp))
        }
    }
}
