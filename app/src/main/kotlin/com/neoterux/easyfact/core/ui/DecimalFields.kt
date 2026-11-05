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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * The one lenient decimal rule for every money and quantity field (UI-SPEC Typography, OD-7).
 *
 * A field takes digits and at most one separator, `,` or `.`, followed by at most [MAX_DECIMALS] digits. There is
 * no thousands grouping and no minus sign, so a negative value or a third decimal cannot be typed. Nothing here
 * touches a `Double`: the text goes straight to a [BigDecimal].
 *
 * The screen's state holds the filtered text, and the ViewModel calls [parse] on submit. The SRI document uses
 * `.` for its decimals; that conversion is the invoicing engine's job, never this object's.
 */
object DecimalInput {

    /** The SRI's two-decimal rule for money and for the quantities this app issues (OD-7). */
    const val MAX_DECIMALS = 2

    /**
     * Keeps the digits of [raw] and its first `,` or `.`; drops every other character and every digit past
     * [MAX_DECIMALS] after the separator. The separator the user typed is kept as typed, and a trailing one is
     * kept so the user can keep typing.
     */
    fun filter(raw: String): String {
        val kept = StringBuilder()
        var separatorSeen = false
        var decimals = 0
        for (char in raw) {
            when {
                char in '0'..'9' -> {
                    if (!separatorSeen) {
                        kept.append(char)
                    } else if (decimals < MAX_DECIMALS) {
                        kept.append(char)
                        decimals++
                    }
                }
                (char == ',' || char == '.') && !separatorSeen -> {
                    separatorSeen = true
                    kept.append(char)
                }
            }
        }
        return kept.toString()
    }

    /**
     * The amount [text] stands for, or `null` when it holds no digit. Empty is a typing state, not zero: the
     * caller decides whether a missing value is an error on submit. Either separator is read as the decimal point,
     * and the typed scale is kept (`12,50` is `12.50`). The text is filtered first, so a sign never survives.
     */
    fun parse(text: String): BigDecimal? {
        val clean = filter(text)
        if (clean.none { it in '0'..'9' }) return null
        return clean.replace(',', '.').toBigDecimalOrNull()
    }
}

/**
 * Money on screen in the es-EC format: `$1.234,50` (UI-SPEC Typography, Number format).
 *
 * The separators come from the es-EC symbols of the platform's CLDR data, and the amount is rounded
 * `HALF_UP` to two decimals. The JVM's data is what the tests check; the same equality on a device's ICU is a
 * recorded backstop, not a verified fact.
 */
object MoneyFormatter {

    private val locale = Locale.forLanguageTag("es-EC")

    fun format(amount: BigDecimal): String {
        val format = DecimalFormat("#,##0.00", DecimalFormatSymbols(locale))
        format.roundingMode = RoundingMode.HALF_UP
        val rounded = amount.setScale(MONEY_SCALE, RoundingMode.HALF_UP)
        val sign = if (rounded.signum() < 0) "-" else ""
        return sign + "$" + format.format(rounded.abs())
    }

    private const val MONEY_SCALE = 2
}

/**
 * A text field for an amount in dollars, with a leading `$`. [value] is the filtered text; [onValueChange]
 * receives it already filtered by [DecimalInput.filter]. Empty is a valid typing state and an invalid submitted
 * one, which the screen's state decides. The help line, or the error when [isError] is set, shares one slot.
 */
@Composable
fun MoneyField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    isError: Boolean = false,
    imeAction: ImeAction = ImeAction.Next,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    DecimalTextField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        modifier = modifier,
        supportingText = supportingText,
        isError = isError,
        imeAction = imeAction,
        keyboardActions = keyboardActions,
        prefix = "$",
    )
}

/** A text field for a quantity: the same rule as [MoneyField], without the `$`. */
@Composable
fun QuantityField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    isError: Boolean = false,
    imeAction: ImeAction = ImeAction.Next,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    DecimalTextField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        modifier = modifier,
        supportingText = supportingText,
        isError = isError,
        imeAction = imeAction,
        keyboardActions = keyboardActions,
        prefix = null,
    )
}

@Composable
private fun DecimalTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier,
    supportingText: String?,
    isError: Boolean,
    imeAction: ImeAction,
    keyboardActions: KeyboardActions,
    prefix: String?,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { typed -> onValueChange(DecimalInput.filter(typed)) },
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        isError = isError,
        supportingText = supportingText?.let { { Text(it) } },
        prefix = prefix?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = imeAction),
        keyboardActions = keyboardActions,
    )
}

// --- Previews: synthetic values only -------------------------------------------------------------------------

@EasyFactPreviews
@Composable
private fun MoneyFieldPreview() {
    EasyFactTheme {
        Surface {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                MoneyField(value = "", onValueChange = {}, label = "Total sin IVA", supportingText = "Antes del IVA.")
                MoneyField(value = "1234,50", onValueChange = {}, label = "Total sin IVA")
                MoneyField(
                    value = "",
                    onValueChange = {},
                    label = "Total sin IVA",
                    supportingText = "Escriba el total.",
                    isError = true,
                )
            }
        }
    }
}

@EasyFactPreviews
@Composable
private fun QuantityFieldPreview() {
    EasyFactTheme {
        Surface {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                QuantityField(value = "", onValueChange = {}, label = "Cantidad")
                QuantityField(value = "12,5", onValueChange = {}, label = "Cantidad")
                QuantityField(
                    value = "",
                    onValueChange = {},
                    label = "Cantidad",
                    supportingText = "Escriba la cantidad.",
                    isError = true,
                )
            }
        }
    }
}
