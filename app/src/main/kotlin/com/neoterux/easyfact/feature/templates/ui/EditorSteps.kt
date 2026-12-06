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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.ButtonLabel
import com.neoterux.easyfact.core.ui.EasyFactPreviews
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.core.ui.MonthSwitcher
import com.neoterux.easyfact.feature.invoicing.ui.reviewPaymentLabel
import com.neoterux.easyfact.feature.templates.domain.ExtraField
import com.neoterux.easyfact.feature.templates.domain.LineDefinition
import com.neoterux.easyfact.feature.templates.domain.PaymentChoices
import com.neoterux.easyfact.feature.templates.domain.PreviewItem
import com.neoterux.easyfact.feature.templates.domain.TemplateFieldError
import com.neoterux.easyfact.feature.templates.domain.TemplateInput
import com.neoterux.easyfact.feature.templates.domain.TemplatePreview
import com.neoterux.easyfact.feature.templates.domain.TemplatePreviewResult
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.invoicing.mapping.PaymentMethod
import java.math.BigDecimal
import java.time.YearMonth

/** The alpha Material 3 gives disabled content; list items have no disabled state of their own. */
private const val DISABLED_ALPHA = 0.38f

/**
 * Customer step (UI-SPEC S8.1): every active customer, consumidor final included, as a radio row, and the primary
 * "Usar este cliente", disabled until one is selected with the reason under it. It is a lazy list, so the editor
 * hosts it with the frame's scrolling off and gives it the height with `Modifier.weight(1f)`; the button stays below
 * the list. With no customer at all the step is the empty state and a way to add one. [selected] is the customer the
 * open step has chosen; a selection that is not in [customers] counts as none.
 */
@Composable
fun CustomerStep(
    customers: List<CustomerChoice>,
    selected: Long?,
    onSelect: (Long) -> Unit,
    onUse: () -> Unit,
    onAddCustomer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (customers.isEmpty()) {
        NoCustomerNotice(onAddCustomer = onAddCustomer, modifier = modifier)
        return
    }
    val chosen = selected != null && customers.any { it.id == selected }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth().selectableGroup()) {
            items(customers, key = { it.id }) { customer ->
                CustomerRow(customer = customer, selected = customer.id == selected, onChoose = { onSelect(customer.id) })
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(
                onClick = onUse,
                enabled = chosen,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                ButtonLabel(
                    text = stringResource(R.string.templates_customer_use),
                    reason = if (chosen) null else stringResource(R.string.templates_overview_customer_prompt),
                )
            }
            if (!chosen) {
                Text(
                    text = stringResource(R.string.templates_overview_customer_prompt),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** One customer to choose: the whole row selects, the radio button only shows the state. */
@Composable
private fun CustomerRow(customer: CustomerChoice, selected: Boolean, onChoose: () -> Unit) {
    ListItem(
        headlineContent = { Text(text = customer.legalName, style = MaterialTheme.typography.bodyLarge) },
        supportingContent = { Text(text = customer.identification, style = MaterialTheme.typography.bodyMedium) },
        leadingContent = { RadioButton(selected = selected, onClick = null) },
        modifier = Modifier.selectable(selected = selected, role = Role.RadioButton, onClick = onChoose),
    )
}

/** Nothing to choose from: the heading, why, and the one call to action (S8.1, S7). */
@Composable
internal fun NoCustomerNotice(onAddCustomer: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = stringResource(R.string.templates_no_customer_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        Text(text = stringResource(R.string.templates_no_customer_body), style = MaterialTheme.typography.bodyLarge)
        Button(onClick = onAddCustomer, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(text = stringResource(R.string.templates_add_customer_action))
        }
    }
}

/**
 * Name and type step (UI-SPEC S8.2): the template's name, then two radio rows for the way it bills. On a saved
 * template the type is locked, so a draft never meets a different line shape (OD-4, D-10): the rows are disabled and
 * the note says what to do instead. "Usar estos datos" is disabled until both are set, with the reason under it.
 * [errors] are the faults of the last refused save; the name's own are shown under the field.
 */
@Composable
fun NameTypeStep(
    name: String,
    strategy: TemplateStrategy?,
    strategyLocked: Boolean,
    errors: List<TemplateFieldError>,
    onNameChange: (String) -> Unit,
    onStrategyChoose: (TemplateStrategy) -> Unit,
    onUse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val nameState = rememberFieldValue(name)
    val nameError = errors.firstOrNull { it is TemplateFieldError.NameRequired || it is TemplateFieldError.NameText }
    val ready = name.isNotBlank() && strategy != null

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = nameState.shownFor(name),
            onValueChange = { applyTyped(nameState, it, name, onNameChange) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(text = stringResource(R.string.templates_name_label)) },
            isError = nameError != null,
            supportingText = {
                Text(text = stringResource(nameError?.let(::templateFieldErrorText) ?: R.string.templates_name_help))
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            textStyle = MaterialTheme.typography.bodyLarge,
        )
        Text(
            text = stringResource(R.string.templates_type_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        Column(modifier = Modifier.selectableGroup()) {
            StrategyRow(
                strategy = TemplateStrategy.ITEMISED,
                help = R.string.templates_strategy_itemised_help,
                selected = strategy == TemplateStrategy.ITEMISED,
                enabled = !strategyLocked,
                onChoose = { onStrategyChoose(TemplateStrategy.ITEMISED) },
            )
            StrategyRow(
                strategy = TemplateStrategy.LUMP_SUM,
                help = R.string.templates_strategy_lump_sum_help,
                selected = strategy == TemplateStrategy.LUMP_SUM,
                enabled = !strategyLocked,
                onChoose = { onStrategyChoose(TemplateStrategy.LUMP_SUM) },
            )
        }
        if (strategyLocked) {
            Text(
                text = stringResource(R.string.templates_strategy_locked),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(onClick = onUse, enabled = ready, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                ButtonLabel(
                    text = stringResource(R.string.templates_name_type_use),
                    reason = if (ready) null else stringResource(R.string.templates_overview_name_type_prompt),
                )
            }
            if (!ready) {
                Text(
                    text = stringResource(R.string.templates_overview_name_type_prompt),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun StrategyRow(
    strategy: TemplateStrategy,
    @StringRes help: Int,
    selected: Boolean,
    enabled: Boolean,
    onChoose: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(text = stringResource(strategyLabel(strategy)), style = MaterialTheme.typography.bodyLarge) },
        supportingContent = { Text(text = stringResource(help), style = MaterialTheme.typography.bodyMedium) },
        leadingContent = { RadioButton(selected = selected, onClick = null, enabled = enabled) },
        colors = disabledAwareColors(enabled),
        modifier = Modifier.selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onChoose),
    )
}

/** The stock list-item colours, dimmed to the disabled alpha when the row cannot be used. */
@Composable
private fun disabledAwareColors(enabled: Boolean): ListItemColors {
    val defaults = ListItemDefaults.colors()
    if (enabled) return defaults
    return ListItemDefaults.colors(
        headlineColor = MaterialTheme.colorScheme.onSurface.copy(alpha = DISABLED_ALPHA),
        supportingColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = DISABLED_ALPHA),
    )
}

/** The plain name of a payment method is the review screen's; this is the official name shown under it (S8.4). */
@StringRes
internal fun paymentOfficialName(method: PaymentMethod): Int = when (method) {
    PaymentMethod.WITHOUT_FINANCIAL_SYSTEM -> R.string.templates_payment_official_without_financial_system
    PaymentMethod.DEBT_OFFSET -> R.string.templates_payment_official_debt_offset
    PaymentMethod.DEBIT_CARD -> R.string.templates_payment_official_debit_card
    PaymentMethod.ELECTRONIC_MONEY -> R.string.templates_payment_official_electronic_money
    PaymentMethod.PREPAID_CARD -> R.string.templates_payment_official_prepaid_card
    PaymentMethod.CREDIT_CARD -> R.string.templates_payment_official_credit_card
    PaymentMethod.OTHER_WITH_FINANCIAL_SYSTEM -> R.string.templates_payment_official_other_with_financial_system
    PaymentMethod.ENDORSEMENT_OF_SECURITIES -> R.string.templates_payment_official_endorsement
}

/**
 * Payment step (UI-SPEC S8.4): the eight methods as radio rows, plain label first and the official name under it,
 * the suggested method marked, then "Pago a plazo". Switched on it reveals a whole-number "Plazo" in days; days are
 * the only unit there is (D-29), so there is no unit to choose. Everything sits in the editor's one scroll column, so
 * the eight rows and the credit controls scroll together at the largest font. [creditDaysText] is what the field shows
 * as filtered; [errors] carry the credit term's fault from a refused save.
 */
@Composable
fun PaymentStep(
    method: PaymentMethod,
    creditOn: Boolean,
    creditDaysText: String,
    errors: List<TemplateFieldError>,
    onMethodChoose: (PaymentMethod) -> Unit,
    onCreditToggle: (Boolean) -> Unit,
    onCreditDaysChange: (String) -> Unit,
    onUse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val creditError = errors.firstOrNull { it is TemplateFieldError.CreditTermOutOfRange }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(modifier = Modifier.selectableGroup()) {
            for (option in PaymentChoices.ordered) {
                ListItem(
                    headlineContent = {
                        Text(text = stringResource(reviewPaymentLabel(option)), style = MaterialTheme.typography.bodyLarge)
                    },
                    supportingContent = {
                        Column {
                            Text(text = stringResource(paymentOfficialName(option)), style = MaterialTheme.typography.bodyMedium)
                            if (option == PaymentChoices.SUGGESTED) {
                                Text(
                                    text = stringResource(R.string.templates_payment_suggested),
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    },
                    leadingContent = { RadioButton(selected = option == method, onClick = null) },
                    modifier = Modifier.selectable(
                        selected = option == method,
                        role = Role.RadioButton,
                        onClick = { onMethodChoose(option) },
                    ),
                )
            }
        }
        ListItem(
            headlineContent = { Text(text = stringResource(R.string.templates_credit_switch), style = MaterialTheme.typography.bodyLarge) },
            trailingContent = { Switch(checked = creditOn, onCheckedChange = null) },
            modifier = Modifier.toggleable(value = creditOn, role = Role.Switch, onValueChange = onCreditToggle),
        )
        if (creditOn) {
            OutlinedTextField(
                value = creditDaysText,
                onValueChange = onCreditDaysChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(text = stringResource(R.string.templates_credit_days_label)) },
                suffix = { Text(text = stringResource(R.string.templates_credit_days_suffix)) },
                isError = creditError != null,
                supportingText = creditError?.let { { Text(text = stringResource(templateFieldErrorText(it))) } },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                textStyle = MaterialTheme.typography.bodyLarge,
            )
        }
        Button(onClick = onUse, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(text = stringResource(R.string.templates_payment_use))
        }
    }
}

/**
 * Preview step (UI-SPEC S8.6, D-26): a rehearsal of what the template writes for a month. The [month] has its own
 * state and no forward limit, so the user can step across a year change and watch `{YY}` roll over. One card per line
 * holds the resolved code over the resolved description, and one per extra field holds "name: value"; a token the
 * resolver did not recognise is an attention line under its text. Nothing here is editable.
 */
@Composable
fun PreviewStep(
    month: YearMonth,
    preview: TemplatePreviewResult,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onBackToTemplate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        MonthSwitcher(period = month, onPrevious = onPrevious, onNext = onNext, canGoNext = true)
        if (preview.lines.isEmpty() && preview.fields.isEmpty()) {
            Text(text = stringResource(R.string.templates_preview_empty), style = MaterialTheme.typography.bodyLarge)
        }
        for ((code, description) in preview.lines) {
            PreviewCard {
                PreviewText(code)
                PreviewText(description)
            }
        }
        for ((name, value) in preview.fields) {
            PreviewCard {
                PreviewText(value, prefix = name)
            }
        }
        OutlinedButton(onClick = onBackToTemplate, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(text = stringResource(R.string.templates_preview_back))
        }
    }
}

@Composable
private fun PreviewCard(content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

/** One resolved text, with an attention line for each token it holds that the resolver did not recognise. */
@Composable
private fun PreviewText(item: PreviewItem, prefix: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = if (prefix == null) item.text else stringResource(R.string.templates_preview_field, prefix, item.text),
            style = MaterialTheme.typography.bodyLarge,
        )
        for (name in item.unknownTokens) UnknownTokenLine(name)
    }
}

// --- Previews: synthetic data only, in light, dark and the largest font --------------------------------------

private val PREVIEW_CHOICES = listOf(
    CustomerChoice(1, "CONSUMIDOR FINAL", "9".repeat(13), builtIn = true),
    CustomerChoice(2, "Alfa Test S.A.", "9999999999001", builtIn = false),
    CustomerChoice(3, "Test Customer S.A.", "9999999999001", builtIn = false),
    CustomerChoice(
        4,
        "Zeta Test S.A. con un nombre largo que debe pasar a la línea siguiente sin cortarse",
        "9999999999001",
        builtIn = false,
    ),
)

@Composable
private fun StepHost(height: Int? = null, content: @Composable () -> Unit) {
    EasyFactTheme {
        Surface(modifier = if (height == null) Modifier else Modifier.height(height.dp)) {
            Box(modifier = Modifier.fillMaxSize().padding(16.dp)) { content() }
        }
    }
}

@EasyFactPreviews
@Composable
private fun CustomerStepSelectedPreview() = StepHost(height = 560) {
    CustomerStep(PREVIEW_CHOICES, selected = 3, onSelect = {}, onUse = {}, onAddCustomer = {}, modifier = Modifier.fillMaxSize())
}

@EasyFactPreviews
@Composable
private fun CustomerStepNoneSelectedPreview() = StepHost(height = 560) {
    CustomerStep(PREVIEW_CHOICES, selected = null, onSelect = {}, onUse = {}, onAddCustomer = {}, modifier = Modifier.fillMaxSize())
}

@EasyFactPreviews
@Composable
private fun CustomerStepEmptyPreview() = StepHost(height = 560) {
    CustomerStep(emptyList(), selected = null, onSelect = {}, onUse = {}, onAddCustomer = {}, modifier = Modifier.fillMaxSize())
}

@EasyFactPreviews
@Composable
private fun NameTypeStepNewPreview() = StepHost {
    NameTypeStep("", null, strategyLocked = false, errors = emptyList(), onNameChange = {}, onStrategyChoose = {}, onUse = {})
}

@EasyFactPreviews
@Composable
private fun NameTypeStepFilledPreview() = StepHost {
    NameTypeStep(
        "Servicios profesionales mensuales",
        TemplateStrategy.ITEMISED,
        strategyLocked = false,
        errors = emptyList(),
        onNameChange = {},
        onStrategyChoose = {},
        onUse = {},
    )
}

@EasyFactPreviews
@Composable
private fun NameTypeStepLockedPreview() = StepHost {
    NameTypeStep(
        "Servicios profesionales mensuales",
        TemplateStrategy.LUMP_SUM,
        strategyLocked = true,
        errors = emptyList(),
        onNameChange = {},
        onStrategyChoose = {},
        onUse = {},
    )
}

@EasyFactPreviews
@Composable
private fun PaymentStepDefaultPreview() = StepHost {
    PaymentStep(
        method = PaymentChoices.SUGGESTED,
        creditOn = false,
        creditDaysText = "",
        errors = emptyList(),
        onMethodChoose = {},
        onCreditToggle = {},
        onCreditDaysChange = {},
        onUse = {},
    )
}

@EasyFactPreviews
@Composable
private fun PaymentStepWithCreditPreview() = StepHost {
    PaymentStep(
        method = PaymentMethod.CREDIT_CARD,
        creditOn = true,
        creditDaysText = "30",
        errors = emptyList(),
        onMethodChoose = {},
        onCreditToggle = {},
        onCreditDaysChange = {},
        onUse = {},
    )
}

@EasyFactPreviews
@Composable
private fun PaymentStepCreditErrorPreview() = StepHost {
    PaymentStep(
        method = PaymentChoices.SUGGESTED,
        creditOn = true,
        creditDaysText = "",
        errors = listOf(TemplateFieldError.CreditTermOutOfRange),
        onMethodChoose = {},
        onCreditToggle = {},
        onCreditDaysChange = {},
        onUse = {},
    )
}

private val PREVIEW_TEMPLATE = TemplateInput(
    id = null,
    customerId = 3,
    name = "Servicios profesionales mensuales",
    strategy = TemplateStrategy.ITEMISED,
    lines = listOf(
        LineDefinition(1, "SP-{YY}{MM}", "Servicios profesionales {Month_name} {YYYY}", BigDecimal("40.00"), "0"),
        LineDefinition(2, "{PREFIX}-{YY}{MM}", "Atención adicional {MONTH_NAME} {YYYY}", BigDecimal("12.50"), "4"),
    ),
    paymentMethod = PaymentChoices.SUGGESTED,
    creditTerm = null,
    extraFields = listOf(ExtraField("Referencia", "Período {YYYY}-{MM}")),
)

@Composable
private fun PreviewStepFor(month: YearMonth, input: TemplateInput = PREVIEW_TEMPLATE) = StepHost {
    PreviewStep(
        month = month,
        preview = TemplatePreview.resolve(input, "Test Customer S.A.", "9999999999001", month),
        onPrevious = {},
        onNext = {},
        onBackToTemplate = {},
    )
}

@EasyFactPreviews
@Composable
private fun PreviewStepDefaultMonthPreview() = PreviewStepFor(YearMonth.of(2026, 10))

@EasyFactPreviews
@Composable
private fun PreviewStepDecemberPreview() = PreviewStepFor(YearMonth.of(2026, 12))

@EasyFactPreviews
@Composable
private fun PreviewStepJanuaryPreview() = PreviewStepFor(YearMonth.of(2027, 1))

@EasyFactPreviews
@Composable
private fun PreviewStepEmptyPreview() =
    PreviewStepFor(YearMonth.of(2026, 10), PREVIEW_TEMPLATE.copy(lines = emptyList(), extraFields = emptyList()))
