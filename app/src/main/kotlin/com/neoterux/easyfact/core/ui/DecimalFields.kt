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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.neoterux.easyfact.R
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * What a money or quantity text stands for (see [DecimalInput.read]).
 *
 * [Empty] is a typing state, not zero. [TooPrecise] and [Malformed] are texts the app refuses to turn into a number:
 * the field keeps them as typed and flags them, because guessing would change an invoiced amount without feedback.
 */
sealed interface DecimalReading {

    /** The text holds no digit. */
    data object Empty : DecimalReading

    /** The text is exactly this amount, at the scale it was typed with. */
    data class Amount(val value: BigDecimal) : DecimalReading

    /** More than [DecimalInput.MAX_DECIMALS] digits sit after the decimal point. */
    data object TooPrecise : DecimalReading

    /** The separators are neither one decimal point nor well-formed thousands grouping. */
    data object Malformed : DecimalReading
}

/**
 * The one lenient decimal rule for every money and quantity field (UI-SPEC Typography, OD-7).
 *
 * Either `,` or `.` can be the decimal point, and the last separator is. Well-formed thousands grouping of the
 * other kind is accepted, so `1.234,50`, `$1.234,50` and `1,234.50` all read as 1234.50. A text with more than
 * [MAX_DECIMALS] decimals, or one whose separators cannot be read unambiguously (`12,345`, `1,2,3`), is flagged and
 * kept as typed: it is never cut and never turned into a number. There is no minus sign, so a negative value cannot
 * be typed. Nothing here touches a `Double`: the text goes straight to a [BigDecimal].
 *
 * The owner's decision of 2026-11-05 (UAT gap G-05-4) supersedes the 05-UI-SPEC sentence that said these fields take
 * no thousands grouping; OD-7's two-decimal limit is unchanged.
 *
 * The screen's state holds the filtered text, and the ViewModel calls [parse] on submit. The SRI document uses
 * `.` for its decimals; that conversion is the invoicing engine's job, never this object's.
 */
object DecimalInput {

    /** The SRI's two-decimal rule for money and for the quantities this app issues (OD-7). */
    const val MAX_DECIMALS = 2

    private const val GROUP_SIZE = 3

    /**
     * Keeps every digit, `,` and `.` of [raw], in their original order, and drops every other character (letters,
     * `$`, spaces, `-`). It never drops a digit or a separator: a filter that cut a keystroke would turn typing
     * `1.234,50` into `1.23` and then `1.23,50`, a different amount. Keeping every keystroke makes each
     * intermediate state either a correct amount or a flagged text.
     */
    fun filter(raw: String): String {
        val kept = StringBuilder(raw.length)
        for (char in raw) {
            if (char in '0'..'9' || char == ',' || char == '.') kept.append(char)
        }
        return kept.toString()
    }

    /**
     * Reads [text] after [filter], in one left-to-right pass with no regular expression:
     *
     * 1. No digit is [DecimalReading.Empty].
     * 2. With both separators present, the decimal point is the kind of the last one and it must occur exactly
     *    once, otherwise [DecimalReading.Malformed]; the other kind is grouping. With one kind only, a single
     *    occurrence is the decimal point and several are all grouping.
     * 3. Grouping must be well formed (first group of 1 to 3 digits, every later group of exactly 3), otherwise
     *    [DecimalReading.Malformed].
     * 4. Digits after the decimal point are counted as typed: more than [MAX_DECIMALS] is
     *    [DecimalReading.TooPrecise], so `12,500` is flagged because in es-EC it can mean twelve thousand five
     *    hundred. A trailing separator (`12,`) is a typing state and reads as the whole number.
     */
    fun read(text: String): DecimalReading {
        val clean = filter(text)
        if (clean.none { it in '0'..'9' }) return DecimalReading.Empty

        var commas = 0
        var periods = 0
        var last = ' '
        for (char in clean) {
            if (char == ',') {
                commas++
                last = char
            } else if (char == '.') {
                periods++
                last = char
            }
        }
        if (commas == 0 && periods == 0) return DecimalReading.Amount(BigDecimal(clean))

        val decimalPoint: Char?
        val grouping: Char?
        if (commas > 0 && periods > 0) {
            val occurrences = if (last == ',') commas else periods
            if (occurrences != 1) return DecimalReading.Malformed
            decimalPoint = last
            grouping = if (last == ',') '.' else ','
        } else {
            val kind = if (commas > 0) ',' else '.'
            if (commas + periods == 1) {
                decimalPoint = kind
                grouping = null
            } else {
                decimalPoint = null
                grouping = kind
            }
        }

        val split = if (decimalPoint == null) -1 else clean.indexOf(decimalPoint)
        val integerPart = if (split < 0) clean else clean.substring(0, split)
        val fraction = if (split < 0) "" else clean.substring(split + 1)

        if (grouping != null && !isWellGrouped(integerPart, grouping)) return DecimalReading.Malformed
        if (fraction.length > MAX_DECIMALS) return DecimalReading.TooPrecise

        val integerDigits = if (grouping == null) integerPart else integerPart.replace(grouping.toString(), "")
        val digits = integerDigits.ifEmpty { "0" }
        return DecimalReading.Amount(BigDecimal(if (fraction.isEmpty()) digits else "$digits.$fraction"))
    }

    private fun isWellGrouped(integerPart: String, grouping: Char): Boolean {
        val groups = integerPart.split(grouping)
        if (groups.first().length !in 1..GROUP_SIZE) return false
        return groups.drop(1).all { it.length == GROUP_SIZE }
    }

    /**
     * The amount [text] stands for, or `null` when it is [DecimalReading.Empty], [DecimalReading.TooPrecise] or
     * [DecimalReading.Malformed]. Empty is a typing state, not zero: the caller decides whether a missing value is an
     * error on submit. The typed scale is kept (`12,50` is `12.50`). The text is read after [filter], so a sign never
     * survives and the result is never negative.
     */
    fun parse(text: String): BigDecimal? = (read(text) as? DecimalReading.Amount)?.value

    /**
     * Whether [text] is kept on screen as typed but has no amount: more than two decimals, or separators that
     * cannot be read unambiguously. The one predicate the fields use to show the two-decimal error.
     */
    fun isFlagged(text: String): Boolean = when (read(text)) {
        DecimalReading.TooPrecise, DecimalReading.Malformed -> true
        DecimalReading.Empty, is DecimalReading.Amount -> false
    }

    /**
     * Whether a stored [value] needs more than [MAX_DECIMALS] decimals once trailing zeros are ignored. It is the
     * value-side twin of [DecimalReading.TooPrecise]: such a value always renders with more than two fraction digits,
     * and that text is flagged. It applies the same rule as `TemplateValidator.priceOf`, so the editor, the review
     * screen and the validator agree on what "more than two decimals" means.
     */
    fun isTooPrecise(value: BigDecimal): Boolean = value.stripTrailingZeros().scale() > MAX_DECIMALS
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
 *
 * While [value] is flagged ([DecimalInput.isFlagged]: more than two decimals, or separators that cannot be read
 * unambiguously) the field shows the two-decimal error itself, in place of [supportingText]. A field with
 * [enabled] false keeps its text but takes no input (the review screen locks it while Emitir is committing).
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
    enabled: Boolean = true,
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
        enabled = enabled,
    )
}

/**
 * A text field for a quantity: the same rule as [MoneyField], without the `$`. A flagged text shows the two-decimal
 * error itself, in place of [supportingText].
 */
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
    labelDescription: String? = null,
    enabled: Boolean = true,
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
        labelDescription = labelDescription,
        enabled = enabled,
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
    labelDescription: String? = null,
    enabled: Boolean = true,
) {
    // Derived from the text on every composition: nothing is remembered, so the field stays stateless.
    val flagged = DecimalInput.isFlagged(value)
    val shownSupportingText = if (flagged) stringResource(R.string.shared_decimal_format_error) else supportingText
    val fault = isError || flagged
    // Material alone says "invalid input"; the message under the field is the one a screen reader gets as the error.
    OutlinedTextField(
        value = value,
        onValueChange = { typed -> onValueChange(DecimalInput.filter(typed)) },
        modifier = modifier.fillMaxWidth().fieldError(if (fault) shownSupportingText else null),
        label = { Text(label, modifier = labelDescription?.let { name -> Modifier.semantics { contentDescription = name } } ?: Modifier) },
        enabled = enabled,
        singleLine = true,
        isError = fault,
        // A fault is read politely when it shows up; a plain hint ("Igual que en septiembre") is not an alert.
        supportingText = shownSupportingText?.let { { Text(it, modifier = if (fault) Modifier.politeStatus() else Modifier) } },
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
                MoneyField(value = "1.234,50", onValueChange = {}, label = "Total sin IVA")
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
private fun MoneyFieldFlaggedPreview() {
    EasyFactTheme {
        Surface {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                MoneyField(value = "12,345", onValueChange = {}, label = "Total sin IVA")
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

@EasyFactPreviews
@Composable
private fun DecimalFieldsDisabledPreview() {
    EasyFactTheme {
        Surface {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                MoneyField(value = "1234,50", onValueChange = {}, label = "Total sin IVA", enabled = false)
                QuantityField(value = "12,5", onValueChange = {}, label = "Cantidad", enabled = false)
            }
        }
    }
}

@EasyFactPreviews
@Composable
private fun QuantityFieldFlaggedPreview() {
    EasyFactTheme {
        Surface {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                QuantityField(value = "1,2,3", onValueChange = {}, label = "Cantidad")
            }
        }
    }
}
