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

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.ButtonLabel
import com.neoterux.easyfact.core.ui.EasyFactPreviews
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.core.ui.IvaLabelKind
import com.neoterux.easyfact.core.ui.MoneyField
import com.neoterux.easyfact.core.ui.MoneyFormatter
import com.neoterux.easyfact.core.ui.Notice
import com.neoterux.easyfact.core.ui.NoticeTone
import com.neoterux.easyfact.core.ui.StatusLabel
import com.neoterux.easyfact.core.ui.ivaLabel
import com.neoterux.easyfact.core.ui.ivaLabelKind
import com.neoterux.easyfact.core.ui.tabMovesFocus
import com.neoterux.easyfact.feature.templates.domain.IvaChoices
import com.neoterux.easyfact.feature.templates.domain.LengthWarning
import com.neoterux.easyfact.feature.templates.domain.PreviewItem
import com.neoterux.easyfact.feature.templates.domain.PreviewPart
import com.neoterux.easyfact.feature.templates.domain.TemplateFieldError
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.invoicing.setup.ItemState
import java.math.BigDecimal
import java.time.YearMonth

/**
 * One row of the lines list: the resolved [code] and [description] for the default period, and what the line costs.
 * [unitPrice] is `null` while no price is typed; [ivaCode] is `null` while none is chosen (D-23). [toString] is a
 * fixed string: the previews hold the user's patterns and, after resolving, a customer's name.
 */
data class LineRowUi(
    val code: PreviewItem,
    val description: PreviewItem,
    val unitPrice: BigDecimal?,
    val ivaCode: String?,
) {
    /** Whether either pattern holds a token the resolver did not recognise. */
    val hasUnknownToken: Boolean get() = code.unknownTokens.isNotEmpty() || description.unknownTokens.isNotEmpty()

    override fun toString(): String = "LineRowUi(redacted)"
}

/**
 * The lines of an itemised template (UI-SPEC S8.3): one row per line in the order they were added, with the
 * resolved description as the headline, "{precio} - IVA {x}%" below it and a warning label when a pattern has an
 * unknown token. A tap opens that line's two steps. A step is content for the editor's one scroll container and adds
 * none of its own.
 */
@Composable
fun LinesStep(
    lines: List<LineRowUi>,
    onOpenLine: (Int) -> Unit,
    onAddLine: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(modifier = Modifier.fillMaxWidth()) {
            lines.forEachIndexed { index, line ->
                if (index > 0) HorizontalDivider()
                LineRow(line = line, onClick = { onOpenLine(index) })
            }
            if (lines.isNotEmpty()) HorizontalDivider()
        }
        OutlinedButton(
            onClick = onAddLine,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(text = stringResource(R.string.template_steps_add_line))
        }
    }
}

@Composable
private fun LineRow(line: LineRowUi, onClick: () -> Unit) {
    val headline = line.description.text.ifEmpty { stringResource(R.string.template_steps_line_untitled) }
    val price = line.unitPrice?.let { MoneyFormatter.format(it) } ?: stringResource(R.string.template_steps_line_missing_price)
    val iva = when (ivaLabelKind(line.ivaCode)) {
        is IvaLabelKind.Rated -> stringResource(R.string.template_steps_line_iva, ivaLabel(line.ivaCode))
        IvaLabelKind.NotSubject, IvaLabelKind.Exempt -> ivaLabel(line.ivaCode)
        IvaLabelKind.Unavailable -> stringResource(R.string.template_steps_line_missing_iva)
    }
    ListItem(
        headlineContent = { Text(text = headline) },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(text = stringResource(R.string.template_steps_line_supporting, price, iva))
                if (line.hasUnknownToken) {
                    StatusLabel(ItemState.WARN, stringResource(R.string.template_steps_line_unknown_label))
                }
            }
        },
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
    )
}

/** The two fields of the text step, so a chip knows which one to write into. */
private enum class PatternField { CODE, DESCRIPTION }

/**
 * The state behind a pattern field whose text belongs to someone else. It holds a [TextFieldValue] only so the cursor
 * and selection survive and a chip can write at the cursor; the text shown is always the owner's, through [shownFor].
 * An edit the owner drops or rewrites therefore never leaves characters on screen that the model does not hold,
 * the way `BasicTextField(value: String)` behaves.
 */
@Composable
internal fun rememberFieldValue(initial: String): MutableState<TextFieldValue> =
    remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }

/** What the field shows: the held cursor and selection over the owner's [text] (clamped to it). */
internal fun MutableState<TextFieldValue>.shownFor(text: String): TextFieldValue =
    value.let { if (it.text == text) it else it.copy(text = text) }

/** Keeps the typed cursor and reports the text to the owner only when it differs from the [ownerText] it shows. */
internal fun applyTyped(
    state: MutableState<TextFieldValue>,
    typed: TextFieldValue,
    ownerText: String,
    onTextChange: (String) -> Unit,
) {
    state.value = typed
    if (typed.text != ownerText) onTextChange(typed.text)
}

/** Writes [token] at the cursor of the field [state] shows over [ownerText] and reports the new text. */
internal fun insertToken(
    state: MutableState<TextFieldValue>,
    ownerText: String,
    token: String,
    onTextChange: (String) -> Unit,
) {
    val inserted = state.shownFor(ownerText).withToken(token)
    state.value = inserted
    onTextChange(inserted.text)
}

/**
 * First step of a line, "Texto de la línea" (UI-SPEC S8.3): the Código and Descripción fields, a [TokenPreview] under
 * each, the token chips and the actions. A chip writes its token at the cursor of the field that last had focus,
 * Descripción by default, and reports the new text through [onCodeChange] or [onDescriptionChange] like typing does,
 * so the editor's own state re-resolves the previews. [lineIndex] picks this line's faults out of [errors] and
 * [lengthWarnings]. "Quitar línea" appears only for an [isExisting] line, as the last item with 24 dp above it.
 */
@Composable
fun LineTextStep(
    code: String,
    description: String,
    codePreview: PreviewItem,
    descriptionPreview: PreviewItem,
    lineIndex: Int,
    lengthWarnings: List<LengthWarning>,
    errors: List<TemplateFieldError>,
    exampleMonth: YearMonth,
    isExisting: Boolean,
    onCodeChange: (String) -> Unit,
    onDescriptionChange: (String) -> Unit,
    onNext: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val codeState = rememberFieldValue(code)
    val descriptionState = rememberFieldValue(description)
    var lastFocused by remember { mutableStateOf(PatternField.DESCRIPTION) }
    val codeError = lineCodeError(errors, lineIndex)
    val descriptionError = lineDescriptionError(errors, lineIndex)
    val codeLabel = stringResource(R.string.template_steps_field_code)
    val descriptionLabel = stringResource(R.string.template_steps_field_description)

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = codeState.shownFor(code),
            onValueChange = { applyTyped(codeState, it, code, onCodeChange) },
            modifier = Modifier.fillMaxWidth().onFocusChanged { if (it.isFocused) lastFocused = PatternField.CODE },
            singleLine = true,
            label = { Text(text = codeLabel) },
            isError = codeError != null,
            supportingText = codeError?.let { { Text(text = stringResource(templateFieldErrorText(it))) } },
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Next,
            ),
            textStyle = MaterialTheme.typography.bodyLarge,
        )
        PatternPreview(item = codePreview, part = PreviewPart.CODE, lineIndex = lineIndex, lengthWarnings = lengthWarnings)

        OutlinedTextField(
            value = descriptionState.shownFor(description),
            onValueChange = { applyTyped(descriptionState, it, description, onDescriptionChange) },
            modifier = Modifier.fillMaxWidth().tabMovesFocus().onFocusChanged { if (it.isFocused) lastFocused = PatternField.DESCRIPTION },
            label = { Text(text = descriptionLabel) },
            isError = descriptionError != null,
            supportingText = descriptionError?.let { { Text(text = stringResource(templateFieldErrorText(it))) } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            textStyle = MaterialTheme.typography.bodyLarge,
        )
        PatternPreview(
            item = descriptionPreview,
            part = PreviewPart.DESCRIPTION,
            lineIndex = lineIndex,
            lengthWarnings = lengthWarnings,
        )

        TokenChips(
            fieldLabel = if (lastFocused == PatternField.CODE) codeLabel else descriptionLabel,
            exampleMonth = exampleMonth,
            onInsert = { chip ->
                when (lastFocused) {
                    PatternField.CODE -> insertToken(codeState, code, chip.token, onCodeChange)
                    PatternField.DESCRIPTION -> insertToken(descriptionState, description, chip.token, onDescriptionChange)
                }
            },
        )

        Button(onClick = onNext, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(text = stringResource(R.string.template_steps_next_price))
        }
        if (isExisting) {
            TextButton(onClick = onRemove, modifier = Modifier.padding(top = 12.dp)) {
                Text(text = stringResource(R.string.template_steps_remove_line))
            }
        }
    }
}

/** The preview of one pattern with the length warnings that belong to it, each warning its own attention line. */
@Composable
internal fun PatternPreview(
    item: PreviewItem,
    part: PreviewPart,
    lineIndex: Int,
    lengthWarnings: List<LengthWarning>,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TokenPreview(item = item)
        for (warning in lengthWarnings) {
            if (warning.part == part && warning.index == lineIndex) LengthWarningNotice(warning)
        }
    }
}

/** One length warning as a non-blocking attention notice (UI-SPEC D-38: it never stops the save). */
@Composable
internal fun LengthWarningNotice(warning: LengthWarning, modifier: Modifier = Modifier) {
    Notice(
        tone = NoticeTone.ATTENTION,
        text = stringResource(lengthWarningText(warning.part), warning.actual, warning.limit),
        modifier = modifier,
    )
}

/**
 * Second step of a line, "Precio e IVA" (UI-SPEC S8.3, D-22, D-23). The price field exists only for an ITEMISED
 * template: a lump-sum line stores no price, because the total is typed at issue time. The IVA choice lists every
 * `IvaChoices.offered` code in table order with plain words from `ivaLabel`, and **none is selected** until the user
 * picks one: the app never makes the tax decision. "Usar esta línea" stays disabled, with "Elija el IVA." directly
 * under it, until a code the app offers is chosen.
 */
@Composable
fun LinePriceStep(
    strategy: TemplateStrategy,
    priceText: String,
    ivaCode: String?,
    lineIndex: Int,
    errors: List<TemplateFieldError>,
    onPriceChange: (String) -> Unit,
    onIvaChoose: (String) -> Unit,
    onApply: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val priceError = linePriceError(errors, lineIndex)
    val ivaError = lineIvaError(errors, lineIndex)
    val ivaChosen = ivaCode != null && IvaChoices.isOffered(ivaCode)

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (strategy == TemplateStrategy.ITEMISED) {
            MoneyField(
                value = priceText,
                onValueChange = onPriceChange,
                label = stringResource(R.string.template_steps_price_label),
                supportingText = priceError?.let { stringResource(templateFieldErrorText(it)) },
                isError = priceError != null,
                imeAction = ImeAction.Done,
            )
        }
        Text(
            text = stringResource(R.string.template_steps_iva_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        Column(modifier = Modifier.selectableGroup()) {
            for (code in IvaChoices.offered) {
                IvaRow(code = code, selected = code == ivaCode, onChoose = { onIvaChoose(code) })
                HorizontalDivider()
            }
        }
        if (ivaError != null) {
            Notice(tone = NoticeTone.BLOCKING, text = stringResource(templateFieldErrorText(ivaError)))
        }
        Button(onClick = onApply, enabled = ivaChosen, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            ButtonLabel(
                text = stringResource(R.string.template_steps_apply_line),
                reason = if (ivaChosen) null else stringResource(R.string.template_steps_iva_choose_reason),
            )
        }
        if (!ivaChosen) {
            Text(
                text = stringResource(R.string.template_steps_iva_choose_reason),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** One IVA option: the whole row selects, the radio button only shows the state. */
@Composable
private fun IvaRow(code: String, selected: Boolean, onChoose: () -> Unit) {
    ListItem(
        headlineContent = { Text(text = ivaLabel(code)) },
        leadingContent = { RadioButton(selected = selected, onClick = null) },
        modifier = Modifier.selectable(selected = selected, role = Role.RadioButton, onClick = onChoose),
    )
}

// --- Previews: synthetic values only -------------------------------------------------------------------------

private val previewMonth: YearMonth = YearMonth.of(2026, 10)

private fun item(text: String, vararg unknown: String) = PreviewItem(text = text, unknownTokens = unknown.toList())

private val previewLines = listOf(
    LineRowUi(
        code = item("SP-2610"),
        description = item("Servicios profesionales Octubre 2026"),
        unitPrice = BigDecimal("40.00"),
        ivaCode = "0",
    ),
    LineRowUi(
        code = item("{PREFIX}-2610", "PREFIX"),
        description = item("Atención adicional Octubre 2026"),
        unitPrice = BigDecimal("12.50"),
        ivaCode = "4",
    ),
    LineRowUi(code = item(""), description = item(""), unitPrice = null, ivaCode = null),
)

@EasyFactPreviews
@Composable
private fun LinesStepPreview() {
    EasyFactTheme {
        Surface {
            LinesStep(lines = previewLines, onOpenLine = {}, onAddLine = {}, modifier = Modifier.padding(16.dp))
        }
    }
}

@EasyFactPreviews
@Composable
private fun LinesStepEmptyPreview() {
    EasyFactTheme {
        Surface { LinesStep(lines = emptyList(), onOpenLine = {}, onAddLine = {}, modifier = Modifier.padding(16.dp)) }
    }
}

@EasyFactPreviews
@Composable
private fun LineTextStepEmptyPreview() {
    EasyFactTheme {
        Surface {
            LineTextStep(
                code = "",
                description = "",
                codePreview = item(""),
                descriptionPreview = item(""),
                lineIndex = 0,
                lengthWarnings = emptyList(),
                errors = listOf(
                    TemplateFieldError.LineCodeRequired(0),
                    TemplateFieldError.LineDescriptionRequired(0),
                ),
                exampleMonth = previewMonth,
                isExisting = false,
                onCodeChange = {},
                onDescriptionChange = {},
                onNext = {},
                onRemove = {},
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@EasyFactPreviews
@Composable
private fun LineTextStepFilledPreview() {
    EasyFactTheme {
        Surface {
            LineTextStep(
                code = "SP-{YY}{MM}",
                description = "Servicios profesionales {Month_name} {YYYY}",
                codePreview = item("SP-2610"),
                descriptionPreview = item("Servicios profesionales Octubre 2026"),
                lineIndex = 0,
                lengthWarnings = emptyList(),
                errors = emptyList(),
                exampleMonth = previewMonth,
                isExisting = true,
                onCodeChange = {},
                onDescriptionChange = {},
                onNext = {},
                onRemove = {},
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

/** One of the two patterns resolves, the other holds unknown tokens and is too long (UI-C partial). */
@EasyFactPreviews
@Composable
private fun LineTextStepUnknownTokenPreview() {
    EasyFactTheme {
        Surface {
            LineTextStep(
                code = "{PREFIX}-{YY}{MM}-{SUFFIX}",
                description = "Servicios profesionales {Month_name} {YYYY}",
                codePreview = item("{PREFIX}-2610-{SUFFIX}", "PREFIX", "SUFFIX"),
                descriptionPreview = item("Servicios profesionales Octubre 2026"),
                lineIndex = 0,
                lengthWarnings = listOf(LengthWarning(PreviewPart.CODE, index = 0, limit = 25, actual = 27)),
                errors = emptyList(),
                exampleMonth = previewMonth,
                isExisting = true,
                onCodeChange = {},
                onDescriptionChange = {},
                onNext = {},
                onRemove = {},
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@EasyFactPreviews
@Composable
private fun LinePriceStepNoIvaPreview() {
    EasyFactTheme {
        Surface {
            LinePriceStep(
                strategy = TemplateStrategy.ITEMISED,
                priceText = "40,",
                ivaCode = null,
                lineIndex = 0,
                errors = emptyList(),
                onPriceChange = {},
                onIvaChoose = {},
                onApply = {},
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@EasyFactPreviews
@Composable
private fun LinePriceStepChosenPreview() {
    EasyFactTheme {
        Surface {
            LinePriceStep(
                strategy = TemplateStrategy.ITEMISED,
                priceText = "40,00",
                ivaCode = IvaChoices.offered.first(),
                lineIndex = 0,
                errors = emptyList(),
                onPriceChange = {},
                onIvaChoose = {},
                onApply = {},
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@EasyFactPreviews
@Composable
private fun LinePriceStepLumpSumPreview() {
    EasyFactTheme {
        Surface {
            LinePriceStep(
                strategy = TemplateStrategy.LUMP_SUM,
                priceText = "",
                ivaCode = null,
                lineIndex = 0,
                errors = listOf(TemplateFieldError.LineIvaRequired(0)),
                onPriceChange = {},
                onIvaChoose = {},
                onApply = {},
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}
