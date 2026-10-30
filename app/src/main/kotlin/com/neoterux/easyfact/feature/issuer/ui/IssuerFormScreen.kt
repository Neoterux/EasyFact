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

package com.neoterux.easyfact.feature.issuer.ui

import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.invoicing.mapping.RimpeLegend
import com.neoterux.easyfact.invoicing.setup.IssuerField

/** The test tags of the form's controls, for the tests that look for them. */
object IssuerFormTags {
    fun field(field: IssuerField): String = "issuer-field-${field.name}"

    fun rimpe(legend: RimpeLegend): String = "issuer-rimpe-${legend.name}"

    const val ACCOUNTING = "issuer-accounting"
    const val PROVIDER_TOGGLE = "issuer-provider-toggle"
    const val SAVE = "issuer-save"
    const val PREFILL = "issuer-prefill"
}

/** Everything the form can ask its ViewModel to do, as plain functions so the screen stays stateless. */
class IssuerFormActions(
    val onFieldChange: (IssuerField, String) -> Unit,
    val onAccountingChange: (Boolean) -> Unit,
    val onRimpeChange: (RimpeLegend) -> Unit,
    val onProviderToggle: (Boolean) -> Unit,
    val onAcceptPrefill: () -> Unit,
    val onDismissPrefill: () -> Unit,
    val onSave: () -> Unit,
) {
    companion object {
        /** Actions that do nothing: previews and tests that only look at the screen. */
        val None = IssuerFormActions(
            onFieldChange = { _, _ -> },
            onAccountingChange = {},
            onRimpeChange = {},
            onProviderToggle = {},
            onAcceptPrefill = {},
            onDismissPrefill = {},
            onSave = {},
        )
    }
}

private val MinTouchHeight = 56.dp

@Composable
fun IssuerFormRoute(onDone: () -> Unit, viewModel: IssuerFormViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(state.saved) {
        if (state.saved) onDone()
    }
    IssuerFormScreen(
        state = state,
        actions = IssuerFormActions(
            onFieldChange = viewModel::onFieldChange,
            onAccountingChange = viewModel::onAccountingChange,
            onRimpeChange = viewModel::onRimpeChange,
            onProviderToggle = viewModel::onProviderToggle,
            onAcceptPrefill = viewModel::acceptPrefill,
            onDismissPrefill = viewModel::dismissPrefill,
            onSave = viewModel::save,
        ),
    )
}

@Composable
fun IssuerFormScreen(state: IssuerFormUiState, actions: IssuerFormActions) {
    val fields = state.fields
    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.issuer_title),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier
                .padding(top = 16.dp)
                .semantics { heading() },
        )
        Text(text = stringResource(R.string.issuer_intro), style = MaterialTheme.typography.bodyLarge)

        state.prefill?.let { PrefillCard(it, actions.onAcceptPrefill, actions.onDismissPrefill) }

        IssuerTextField(
            field = IssuerField.RUC,
            value = fields.ruc,
            state = state,
            actions = actions,
            label = R.string.issuer_field_ruc,
            help = R.string.issuer_help_ruc,
            keyboardType = KeyboardType.Number,
        )
        IssuerTextField(
            field = IssuerField.LEGAL_NAME,
            value = fields.legalName,
            state = state,
            actions = actions,
            label = R.string.issuer_field_legal_name,
            help = R.string.issuer_help_legal_name,
            capitalization = KeyboardCapitalization.Words,
        )
        IssuerTextField(
            field = IssuerField.TRADE_NAME,
            value = fields.tradeName,
            state = state,
            actions = actions,
            label = R.string.issuer_field_trade_name,
            help = R.string.issuer_help_trade_name,
            capitalization = KeyboardCapitalization.Words,
        )
        IssuerTextField(
            field = IssuerField.HEAD_OFFICE_ADDRESS,
            value = fields.headOfficeAddress,
            state = state,
            actions = actions,
            label = R.string.issuer_field_address,
            help = R.string.issuer_help_address,
            capitalization = KeyboardCapitalization.Sentences,
        )
        IssuerTextField(
            field = IssuerField.ESTABLISHMENT,
            value = fields.establishment,
            state = state,
            actions = actions,
            label = R.string.issuer_field_establishment,
            help = R.string.issuer_help_establishment,
            keyboardType = KeyboardType.Number,
        )
        IssuerTextField(
            field = IssuerField.EMISSION_POINT,
            value = fields.emissionPoint,
            state = state,
            actions = actions,
            label = R.string.issuer_field_emission_point,
            help = R.string.issuer_help_emission_point,
            keyboardType = KeyboardType.Number,
        )

        SwitchRow(
            checked = fields.accountingRequired,
            label = R.string.issuer_switch_accounting,
            help = R.string.issuer_switch_accounting_help,
            tag = IssuerFormTags.ACCOUNTING,
            onCheckedChange = actions.onAccountingChange,
        )

        // Letters are allowed in a special-taxpayer number, so this one is not a numeric keyboard.
        IssuerTextField(
            field = IssuerField.SPECIAL_TAXPAYER_NUMBER,
            value = fields.specialTaxpayerNumber,
            state = state,
            actions = actions,
            label = R.string.issuer_field_special_taxpayer,
            help = R.string.issuer_help_special_taxpayer,
            keyboardType = KeyboardType.Ascii,
        )
        IssuerTextField(
            field = IssuerField.WITHHOLDING_AGENT_NUMBER,
            value = fields.withholdingAgentNumber,
            state = state,
            actions = actions,
            label = R.string.issuer_field_withholding,
            help = R.string.issuer_help_withholding,
            keyboardType = KeyboardType.Number,
        )

        RimpeGroup(selected = fields.rimpeLegend, needsReview = state.legendNeedsReview, onSelect = actions.onRimpeChange)

        SwitchRow(
            checked = fields.providerRucEnabled,
            label = R.string.issuer_switch_provider,
            help = R.string.issuer_switch_provider_help,
            tag = IssuerFormTags.PROVIDER_TOGGLE,
            onCheckedChange = actions.onProviderToggle,
        )
        if (fields.providerRucEnabled) {
            IssuerTextField(
                field = IssuerField.PROVIDER_RUC,
                value = fields.providerRuc,
                state = state,
                actions = actions,
                label = R.string.issuer_field_provider_ruc,
                help = R.string.issuer_help_provider_ruc,
                keyboardType = KeyboardType.Number,
            )
        }

        state.failure?.let {
            Text(
                text = stringResource(it),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Button(
            onClick = actions.onSave,
            enabled = !state.saving,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = MinTouchHeight)
                .padding(bottom = 16.dp)
                .testTag(IssuerFormTags.SAVE),
        ) {
            Text(
                text = stringResource(if (state.saving) R.string.issuer_saving else R.string.issuer_save),
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}

@Composable
private fun IssuerTextField(
    field: IssuerField,
    value: String,
    state: IssuerFormUiState,
    actions: IssuerFormActions,
    @StringRes label: Int,
    @StringRes help: Int,
    keyboardType: KeyboardType = KeyboardType.Text,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
) {
    val error = state.errors[field]
    OutlinedTextField(
        value = value,
        onValueChange = { actions.onFieldChange(field, it) },
        label = { Text(text = stringResource(label)) },
        supportingText = { Text(text = stringResource(error ?: help)) },
        isError = error != null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, capitalization = capitalization),
        textStyle = MaterialTheme.typography.bodyLarge,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchHeight)
            .testTag(IssuerFormTags.field(field)),
    )
}

@Composable
private fun SwitchRow(
    checked: Boolean,
    @StringRes label: Int,
    @StringRes help: Int,
    tag: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchHeight)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 4.dp)
            .testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = stringResource(label), style = MaterialTheme.typography.titleMedium)
            Text(text = stringResource(help), style = MaterialTheme.typography.bodyMedium)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun RimpeGroup(selected: RimpeLegend, needsReview: Boolean, onSelect: (RimpeLegend) -> Unit) {
    Column(modifier = Modifier.selectableGroup()) {
        Text(
            text = stringResource(R.string.issuer_rimpe_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        if (needsReview) {
            Text(
                text = stringResource(R.string.issuer_rimpe_review),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.error,
            )
        }
        for (legend in RimpeLegend.entries) {
            RimpeOption(legend = legend, selected = legend == selected, onSelect = { onSelect(legend) })
        }
    }
}

@Composable
private fun RimpeOption(legend: RimpeLegend, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchHeight)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = 4.dp)
            .testTag(IssuerFormTags.rimpe(legend)),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column {
            Text(text = stringResource(rimpeName(legend)), style = MaterialTheme.typography.titleMedium)
            if (selected) {
                // The exact words the invoice will carry; they are document content, read from the engine type.
                val documentText = legend.documentText
                Text(
                    text = if (documentText == null) {
                        stringResource(R.string.issuer_rimpe_none_note)
                    } else {
                        stringResource(R.string.issuer_rimpe_will_say, documentText)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@StringRes
private fun rimpeName(legend: RimpeLegend): Int = when (legend) {
    RimpeLegend.NONE -> R.string.issuer_rimpe_none
    RimpeLegend.EMPRENDEDOR -> R.string.issuer_rimpe_emprendedor
    RimpeLegend.NEGOCIO_POPULAR -> R.string.issuer_rimpe_negocio_popular
}

@Composable
private fun PrefillCard(offer: PrefillOffer, onAccept: () -> Unit, onDismiss: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().testTag(IssuerFormTags.PREFILL)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text = stringResource(R.string.issuer_prefill_title), style = MaterialTheme.typography.titleMedium)
            Text(text = stringResource(R.string.issuer_prefill_body), style = MaterialTheme.typography.bodyLarge)
            Text(text = stringResource(R.string.issuer_prefill_name, offer.holderName), style = MaterialTheme.typography.bodyLarge)
            offer.ruc?.let {
                Text(text = stringResource(R.string.issuer_prefill_ruc, it), style = MaterialTheme.typography.bodyLarge)
            }
            Button(onClick = onAccept, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchHeight)) {
                Text(text = stringResource(R.string.issuer_prefill_accept))
            }
            OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchHeight)) {
                Text(text = stringResource(R.string.issuer_prefill_dismiss))
            }
        }
    }
}

// --- Previews: synthetic data only, one set of three renderings per meaningful state ---------------------------

@Preview(name = "light", showBackground = true, heightDp = 1500)
@Preview(name = "dark", showBackground = true, heightDp = 1500, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "largest font", showBackground = true, heightDp = 3200, fontScale = 2f)
private annotation class IssuerFormPreviews

private val previewFields = IssuerFormFields(
    ruc = "9999999999001",
    legalName = "Test Issuer S.A.",
    tradeName = "Test Trade",
    headOfficeAddress = "1 Example Street",
    establishment = "001",
    emissionPoint = "001",
)

@Composable
private fun PreviewHost(state: IssuerFormUiState) {
    EasyFactTheme { Surface { IssuerFormScreen(state = state, actions = IssuerFormActions.None) } }
}

@IssuerFormPreviews
@Composable
private fun IssuerFormEmptyPreview() = PreviewHost(IssuerFormUiState(loaded = true))

@IssuerFormPreviews
@Composable
private fun IssuerFormFilledPreview() = PreviewHost(IssuerFormUiState(fields = previewFields, loaded = true))

@IssuerFormPreviews
@Composable
private fun IssuerFormErrorsPreview() = PreviewHost(
    IssuerFormUiState(
        fields = previewFields.copy(ruc = "99999", establishment = "000", emissionPoint = ""),
        errors = mapOf(
            IssuerField.RUC to R.string.issuer_error_ruc_wrong_length,
            IssuerField.ESTABLISHMENT to R.string.issuer_error_out_of_range,
            IssuerField.EMISSION_POINT to R.string.issuer_error_required_emission_point,
        ),
        loaded = true,
    ),
)

@IssuerFormPreviews
@Composable
private fun IssuerFormProviderAndRimpePreview() = PreviewHost(
    IssuerFormUiState(
        fields = previewFields.copy(
            rimpeLegend = RimpeLegend.EMPRENDEDOR,
            providerRucEnabled = true,
            providerRuc = "9999999999001",
            accountingRequired = true,
        ),
        loaded = true,
    ),
)

@IssuerFormPreviews
@Composable
private fun IssuerFormPrefillPreview() = PreviewHost(
    IssuerFormUiState(prefill = PrefillOffer(holderName = "Test Holder", ruc = "9999999999001"), loaded = true),
)

@IssuerFormPreviews
@Composable
private fun IssuerFormLegendReviewPreview() = PreviewHost(
    IssuerFormUiState(fields = previewFields, legendNeedsReview = true, loaded = true),
)
