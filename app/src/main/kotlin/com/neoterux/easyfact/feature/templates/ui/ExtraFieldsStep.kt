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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.EasyFactPreviews
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.core.ui.Notice
import com.neoterux.easyfact.core.ui.NoticeTone
import com.neoterux.easyfact.core.ui.tabMovesFocus
import com.neoterux.easyfact.feature.templates.domain.LengthWarning
import com.neoterux.easyfact.feature.templates.domain.PreviewItem
import com.neoterux.easyfact.feature.templates.domain.PreviewPart
import com.neoterux.easyfact.feature.templates.domain.TemplateFieldError
import com.neoterux.easyfact.feature.templates.domain.TemplateTextPart
import com.neoterux.easyfact.invoicing.text.SanitizerError
import java.time.YearMonth

/**
 * One extra field as the step shows it: the [name] as typed and the [value] pattern. [toString] is a fixed string:
 * both are the user's own coding data.
 */
data class ExtraFieldUi(val name: String, val value: String) {
    override fun toString(): String = "ExtraFieldUi(redacted)"
}

/**
 * The extra-fields step (UI-SPEC S8.5, D-25). It opens on the budget: "Le quedan {M} espacios para datos
 * adicionales." and why the number is smaller than the document's total. Then one [Card] per field with its name, its
 * value (which takes tokens, with the same preview and chips as a line) and "Quitar dato", and "Agregar dato", which is
 * disabled at zero slots with "No quedan espacios." under it. [remaining] already follows the bound customer; a
 * negative value is shown as zero and its overflow arrives as an error. [previews] are the resolved values by field
 * position. A card has no scroll of its own: the editor's one scroll container carries the step.
 */
@Composable
fun ExtraFieldsStep(
    fields: List<ExtraFieldUi>,
    remaining: Int,
    previews: List<PreviewItem>,
    lengthWarnings: List<LengthWarning>,
    errors: List<TemplateFieldError>,
    exampleMonth: YearMonth,
    onAdd: () -> Unit,
    onNameChange: (index: Int, text: String) -> Unit,
    onValueChange: (index: Int, text: String) -> Unit,
    onRemove: (index: Int) -> Unit,
    onApply: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val slots = remaining.coerceAtLeast(0)
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = pluralStringResource(R.plurals.template_steps_slots_remaining, slots, slots),
            style = MaterialTheme.typography.bodyLarge,
        )
        Text(
            text = stringResource(R.string.template_steps_slots_help),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        errors.filterIsInstance<TemplateFieldError.TooManyFields>().firstOrNull()?.let {
            Notice(tone = NoticeTone.BLOCKING, text = stringResource(templateFieldErrorText(it)))
        }
        fields.forEachIndexed { index, field ->
            ExtraFieldCard(
                index = index,
                field = field,
                preview = previews.getOrNull(index) ?: PreviewItem(text = "", unknownTokens = emptyList()),
                lengthWarnings = lengthWarnings,
                errors = errors,
                exampleMonth = exampleMonth,
                onNameChange = { onNameChange(index, it) },
                onValueChange = { onValueChange(index, it) },
                onRemove = { onRemove(index) },
            )
        }
        OutlinedButton(
            onClick = onAdd,
            enabled = slots > 0,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(text = stringResource(R.string.template_steps_add_field))
        }
        if (slots == 0) {
            Text(text = stringResource(R.string.template_steps_no_slots), style = MaterialTheme.typography.bodyMedium)
        }
        Button(onClick = onApply, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(text = stringResource(R.string.template_steps_apply_fields))
        }
    }
}

@Composable
private fun ExtraFieldCard(
    index: Int,
    field: ExtraFieldUi,
    preview: PreviewItem,
    lengthWarnings: List<LengthWarning>,
    errors: List<TemplateFieldError>,
    exampleMonth: YearMonth,
    onNameChange: (String) -> Unit,
    onValueChange: (String) -> Unit,
    onRemove: () -> Unit,
) {
    val valueState = rememberFieldValue(field.value)
    val nameError = fieldNameError(errors, index)
    val valueError = fieldValueError(errors, index)
    // The cards share their visible labels. What a screen reader or Voice Access hears replaces the label text itself
    // (a description on the field or button would be read beside it) with the same words and the row number.
    val nameName = stringResource(R.string.template_steps_field_name_numbered, index + 1)
    val valueName = stringResource(R.string.template_steps_field_value_numbered, index + 1)
    val removeName = stringResource(R.string.template_steps_remove_field_numbered, index + 1)
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = field.name,
                onValueChange = onNameChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = {
                    Text(
                        text = stringResource(R.string.template_steps_field_name_label),
                        modifier = Modifier.semantics { contentDescription = nameName },
                    )
                },
                isError = nameError != null,
                supportingText = nameError?.let { { Text(text = stringResource(templateFieldErrorText(it))) } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                textStyle = MaterialTheme.typography.bodyLarge,
            )
            for (warning in lengthWarnings) {
                if (warning.part == PreviewPart.FIELD_NAME && warning.index == index) LengthWarningNotice(warning)
            }
            OutlinedTextField(
                value = valueState.shownFor(field.value),
                onValueChange = { applyTyped(valueState, it, field.value, onValueChange) },
                modifier = Modifier.fillMaxWidth().tabMovesFocus(),
                label = {
                    Text(
                        text = stringResource(R.string.template_steps_field_value_label),
                        modifier = Modifier.semantics { contentDescription = valueName },
                    )
                },
                isError = valueError != null,
                supportingText = valueError?.let { { Text(text = stringResource(templateFieldErrorText(it))) } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                textStyle = MaterialTheme.typography.bodyLarge,
            )
            PatternPreview(
                item = preview,
                part = PreviewPart.FIELD_VALUE,
                lineIndex = index,
                lengthWarnings = lengthWarnings,
            )
            TokenChips(
                fieldLabel = stringResource(R.string.template_steps_field_value),
                exampleMonth = exampleMonth,
                onInsert = { chip -> insertToken(valueState, field.value, chip.token, onValueChange) },
            )
            TextButton(onClick = onRemove) {
                Text(
                    text = stringResource(R.string.template_steps_remove_field),
                    modifier = Modifier.semantics { contentDescription = removeName },
                )
            }
        }
    }
}

// --- Previews: synthetic values only -------------------------------------------------------------------------

private val previewMonth: YearMonth = YearMonth.of(2026, 10)

private val twoFields = listOf(
    ExtraFieldUi(name = "Referencia", value = "Honorarios {Month_name} {YYYY}"),
    ExtraFieldUi(name = "Período", value = "{PERIOD_START} al {PERIOD_END}"),
)

private val twoPreviews = listOf(
    PreviewItem(text = "Honorarios Octubre 2026", unknownTokens = emptyList()),
    PreviewItem(text = "01/10/2026 al 31/10/2026", unknownTokens = emptyList()),
)

@EasyFactPreviews
@Composable
private fun ExtraFieldsStepNonePreview() {
    EasyFactTheme {
        Surface {
            ExtraFieldsStep(
                fields = emptyList(),
                remaining = 11,
                previews = emptyList(),
                lengthWarnings = emptyList(),
                errors = emptyList(),
                exampleMonth = previewMonth,
                onAdd = {},
                onNameChange = { _, _ -> },
                onValueChange = { _, _ -> },
                onRemove = {},
                onApply = {},
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@EasyFactPreviews
@Composable
private fun ExtraFieldsStepTwoFieldsPreview() {
    EasyFactTheme {
        Surface {
            ExtraFieldsStep(
                fields = twoFields,
                remaining = 9,
                previews = twoPreviews,
                lengthWarnings = emptyList(),
                errors = emptyList(),
                exampleMonth = previewMonth,
                onAdd = {},
                onNameChange = { _, _ -> },
                onValueChange = { _, _ -> },
                onRemove = {},
                onApply = {},
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@EasyFactPreviews
@Composable
private fun ExtraFieldsStepNoSlotsPreview() {
    EasyFactTheme {
        Surface {
            ExtraFieldsStep(
                fields = twoFields,
                remaining = 0,
                previews = twoPreviews,
                lengthWarnings = emptyList(),
                errors = emptyList(),
                exampleMonth = previewMonth,
                onAdd = {},
                onNameChange = { _, _ -> },
                onValueChange = { _, _ -> },
                onRemove = {},
                onApply = {},
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

/** A reserved name on the first field and an unknown token with a length warning on the second. */
@EasyFactPreviews
@Composable
private fun ExtraFieldsStepErrorsPreview() {
    EasyFactTheme {
        Surface {
            ExtraFieldsStep(
                fields = listOf(
                    ExtraFieldUi(name = "Email", value = "Honorarios"),
                    ExtraFieldUi(name = "Referencia", value = "{PREFIX} {YYYY}"),
                ),
                remaining = 1,
                previews = listOf(
                    PreviewItem(text = "Honorarios", unknownTokens = emptyList()),
                    PreviewItem(text = "{PREFIX} 2026", unknownTokens = listOf("PREFIX")),
                ),
                lengthWarnings = listOf(LengthWarning(PreviewPart.FIELD_VALUE, index = 1, limit = 300, actual = 312)),
                errors = listOf(
                    TemplateFieldError.FieldNameReserved(0),
                    TemplateFieldError.FieldText(1, TemplateTextPart.VALUE, SanitizerError.UnsupportedCharacter("f")),
                ),
                exampleMonth = previewMonth,
                onAdd = {},
                onNameChange = { _, _ -> },
                onValueChange = { _, _ -> },
                onRemove = {},
                onApply = {},
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}
