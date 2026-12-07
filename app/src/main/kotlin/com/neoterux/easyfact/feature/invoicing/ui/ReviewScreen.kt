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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.ButtonLabel
import com.neoterux.easyfact.core.ui.EasyFactPreviews
import com.neoterux.easyfact.core.ui.EasyFactScreen
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.core.ui.IvaLabelKind
import com.neoterux.easyfact.core.ui.MoneyField
import com.neoterux.easyfact.core.ui.MoneyFormatter
import com.neoterux.easyfact.core.ui.MonthLabel
import com.neoterux.easyfact.core.ui.Notice
import com.neoterux.easyfact.core.ui.NoticeTone
import com.neoterux.easyfact.core.ui.QuantityField
import com.neoterux.easyfact.core.ui.ivaLabel
import com.neoterux.easyfact.core.ui.ivaLabelKind
import com.neoterux.easyfact.core.ui.mergedRow
import com.neoterux.easyfact.feature.customers.domain.Customer
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.invoicing.domain.CommitError
import com.neoterux.easyfact.feature.invoicing.domain.DraftId
import com.neoterux.easyfact.feature.invoicing.domain.DraftResolver
import com.neoterux.easyfact.feature.invoicing.domain.DraftSnapshot
import com.neoterux.easyfact.feature.invoicing.domain.PrefillSource
import com.neoterux.easyfact.feature.invoicing.domain.ReviewLine
import com.neoterux.easyfact.feature.invoicing.domain.ReviewModel
import com.neoterux.easyfact.feature.invoicing.domain.ReviewNotice
import com.neoterux.easyfact.feature.templates.domain.CreditTermSetting
import com.neoterux.easyfact.feature.templates.domain.ExtraField
import com.neoterux.easyfact.feature.templates.domain.LineDefinition
import com.neoterux.easyfact.feature.templates.domain.Template
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.feature.worklist.ui.DiscardDraftDialog
import com.neoterux.easyfact.feature.worklist.ui.monthInSentence
import com.neoterux.easyfact.invoicing.mapping.PaymentMethod
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

/** What a tap or a keystroke on the review screen can do; plain functions so the screen stays preview-able. */
data class ReviewActions(
    val onBack: () -> Unit,
    val onQuantityChange: (lineId: Long, text: String) -> Unit,
    val onLumpSumChange: (text: String) -> Unit,
    val onIssue: () -> Unit,
    val onDiscard: () -> Unit,
    val onDiscardConfirmed: () -> Unit,
    val onDiscardDismissed: () -> Unit,
    val onConfirmZero: () -> Unit,
    val onDismissZero: () -> Unit,
    val onRetryLoad: () -> Unit,
) {
    companion object {
        /** Every action does nothing, for previews. */
        val None = ReviewActions({}, { _, _ -> }, {}, {}, {}, {}, {}, {}, {}, {})
    }
}

/**
 * The review screen wired to [ReviewViewModel] (UI-SPEC S2). Opening the committed document and leaving are the
 * caller's navigation (plan 05-18): the view model sends each of them once, and the top bar's back arrow leaves too.
 * Back never asks: the draft is saved as it is typed.
 */
@Composable
fun ReviewRoute(
    target: ReviewTarget,
    onOpenDocument: (documentId: Long) -> Unit,
    onBack: () -> Unit,
    viewModel: ReviewViewModel = hiltViewModel<ReviewViewModel, ReviewViewModel.Factory>(
        creationCallback = { factory -> factory.create(target) },
    ),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is ReviewEvent.OpenDocument -> onOpenDocument(event.documentId)
                ReviewEvent.Back -> onBack()
            }
        }
    }
    ReviewScreen(
        state = state,
        actions = ReviewActions(
            onBack = onBack,
            onQuantityChange = viewModel::onQuantityChange,
            onLumpSumChange = viewModel::onLumpSumChange,
            onIssue = viewModel::onIssue,
            onDiscard = viewModel::onDiscard,
            onDiscardConfirmed = viewModel::onDiscardConfirmed,
            onDiscardDismissed = viewModel::onDiscardDismissed,
            onConfirmZero = viewModel::onConfirmZero,
            onDismissZero = viewModel::onDismissZero,
            onRetryLoad = viewModel::onRetryLoad,
        ),
    )
}

/**
 * The review of one draft (UI-SPEC S2), top to bottom in one scroll column: the summary card, the autosave line, the
 * notices (blocking first), the quantity cards or the lump-sum card, the totals card and the actions. Only quantities
 * or the total can be edited; everything else is read-only text (D-11). No amount is computed here: each one is a
 * value the core calculator produced and [MoneyFormatter] writes.
 */
@Composable
fun ReviewScreen(state: ReviewUiState, actions: ReviewActions) {
    val model = state.model
    EasyFactScreen(title = stringResource(R.string.review_title), onBack = actions.onBack, scrollable = true) {
        if (state.loadFailed) {
            ReviewLoadFailed(onRetry = actions.onRetryLoad)
        } else if (!state.loading && model != null) {
            ReviewBody(state, model, actions)
        }
    }
    if (state.showZeroDialog && model != null) {
        ZeroValuesDialog(
            zeroLines = model.notices.filterIsInstance<ReviewNotice.ZeroQuantities>().firstOrNull()?.count ?: 0,
            zeroTotal = model.notices.any { it is ReviewNotice.ZeroTotal },
            onReview = actions.onDismissZero,
            onIssueAnyway = actions.onConfirmZero,
        )
    }
    if (state.showDiscardDialog) {
        DiscardDraftDialog(onKeep = actions.onDiscardDismissed, onDiscard = actions.onDiscardConfirmed)
    }
}

/** The read failed (UI-SPEC S2, G-05-5): a plain-language blocking notice, and the one action that tries again. */
@Composable
private fun ReviewLoadFailed(onRetry: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Notice(tone = NoticeTone.BLOCKING, text = stringResource(R.string.review_load_failed))
        Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.review_load_retry))
        }
    }
}

@Composable
private fun ReviewBody(state: ReviewUiState, model: ReviewModel, actions: ReviewActions) {
    val lumpSum = model.strategy == TemplateStrategy.LUMP_SUM
    val carriedFrom = model.notices.filterIsInstance<ReviewNotice.CarriedOver>().firstOrNull()?.fromMonth

    SummaryCard(state, model)
    AutosaveSlot(state)
    model.notices.forEach { notice ->
        Notice(tone = reviewNoticeTone(notice), text = reviewString(reviewNoticeCopy(notice)))
    }
    if (lumpSum) {
        LumpSumCard(state, model.lines.firstOrNull(), carriedFrom, actions)
    } else {
        Text(
            text = stringResource(R.string.review_heading_quantities),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        model.lines.forEachIndexed { index, line -> LineCard(state, line, index, carriedFrom, actions) }
    }
    TotalsCard(model)
    state.commitError?.let { error ->
        Notice(tone = NoticeTone.BLOCKING, text = stringResource(commitErrorText(error)))
    }
    EmitirSection(state, lumpSum, actions)
    TextButton(
        onClick = actions.onDiscard,
        enabled = !state.inFlight,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
    ) {
        Text(text = stringResource(R.string.review_discard_action))
    }
}

@Composable
private fun SummaryCard(state: ReviewUiState, model: ReviewModel) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text = model.buyerName, style = MaterialTheme.typography.titleLarge)
            Text(
                text = stringResource(R.string.review_summary_template, model.templateName),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = stringResource(R.string.review_summary_period, MonthLabel.format(model.month)),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = stringResource(
                    R.string.review_summary_payment,
                    stringResource(reviewPaymentLabel(model.payment)),
                ),
                style = MaterialTheme.typography.bodyLarge,
            )
            model.creditTerm?.let { term ->
                Text(
                    text = pluralStringResource(R.plurals.review_summary_credit, term.days, term.days),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            Text(
                text = stringResource(R.string.review_summary_issue_date, reviewIssueDate(state.issueDate)),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/**
 * The autosave line, or the Blocking notice that replaces it (UI-SPEC S2 item 2): a failed autosave, or, ahead of it,
 * the failed discard the user just asked for. Both clear on their own: the first at the next successful save, the
 * second when **Descartar borrador** is pressed again.
 */
@Composable
private fun AutosaveSlot(state: ReviewUiState) {
    if (state.discardFailed) {
        Notice(tone = NoticeTone.BLOCKING, text = stringResource(R.string.review_discard_failed))
    } else if (state.autosaveFailed) {
        Notice(tone = NoticeTone.BLOCKING, text = stringResource(R.string.review_autosave_failed))
    } else {
        Text(
            text = stringResource(R.string.review_autosave),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LineCard(state: ReviewUiState, line: ReviewLine, index: Int, carriedFrom: YearMonth?, actions: ReviewActions) {
    // Every card has the same visible label, so what a screen reader or Voice Access hears replaces it with the line number.
    val quantityName = stringResource(R.string.review_line_quantity_named, index + 1)
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text = line.description, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = stringResource(R.string.review_line_code, line.code),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            PriceLine(line)
            QuantityField(
                value = state.fieldText[line.lineId].orEmpty(),
                onValueChange = { actions.onQuantityChange(line.lineId, it) },
                label = stringResource(R.string.review_line_quantity),
                labelDescription = quantityName,
                supportingText = carriedMark(line, carriedFrom),
                enabled = !state.inFlight,
            )
            line.subtotal?.let { subtotal ->
                Text(
                    text = stringResource(R.string.review_line_subtotal, MoneyFormatter.format(subtotal)),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.End,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** "{precio} c/u - IVA {x}%", or the IVA words alone for a code that is not a rate. A line with no price says none. */
@Composable
private fun PriceLine(line: ReviewLine) {
    val price = line.unitPrice ?: return
    val formatted = MoneyFormatter.format(price)
    val text = when (val kind = ivaLabelKind(line.ivaCode)) {
        is IvaLabelKind.Rated -> stringResource(R.string.review_line_price_rated, formatted, kind.percent)
        IvaLabelKind.NotSubject,
        IvaLabelKind.Exempt,
        IvaLabelKind.Unavailable,
        -> stringResource(R.string.review_line_price_other, formatted, ivaLabel(line.ivaCode))
    }
    Text(text = text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** "Igual que en {mes}" while the value equals the one it was carried from: text, never colour (D-14). */
@Composable
private fun carriedMark(line: ReviewLine, carriedFrom: YearMonth?): String? =
    if (line.carried && carriedFrom != null) {
        stringResource(R.string.review_line_carried, monthInSentence(carriedFrom))
    } else {
        null
    }

@Composable
private fun LumpSumCard(state: ReviewUiState, line: ReviewLine?, carriedFrom: YearMonth?, actions: ReviewActions) {
    Text(
        text = stringResource(R.string.review_total_label),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() },
    )
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (line != null) {
                Text(text = line.description, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = stringResource(R.string.review_line_code, line.code),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            MoneyField(
                value = state.lumpSumText,
                onValueChange = actions.onLumpSumChange,
                label = stringResource(R.string.review_lump_sum_field),
                supportingText = line?.let { carriedMark(it, carriedFrom) },
                enabled = !state.inFlight,
            )
        }
    }
}

/** One row per tax group, then the grand total (UI-SPEC S2 item 5). Every amount is the calculator's own. */
@Composable
private fun TotalsCard(model: ReviewModel) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val totals = model.totals
            if (totals == null) {
                Text(text = stringResource(R.string.review_totals_unavailable), style = MaterialTheme.typography.bodyLarge)
            } else {
                taxRows(totals).forEach { row ->
                    AmountRow(
                        label = reviewString(taxGroupLabel(row.code, row.kind)),
                        amount = MoneyFormatter.format(row.amount),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                HorizontalDivider()
                AmountRow(
                    label = stringResource(R.string.review_total_label),
                    amount = MoneyFormatter.format(totals.grandTotal),
                    style = MaterialTheme.typography.titleLarge,
                )
            }
        }
    }
}

@Composable
private fun AmountRow(label: String, amount: String, style: TextStyle) {
    // One stop for "Subtotal IVA 0%" and its amount, not one for each.
    Row(modifier = Modifier.fillMaxWidth().mergedRow(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(text = label, style = style, modifier = Modifier.weight(1f))
        Text(text = amount, style = style, textAlign = TextAlign.End)
    }
}

/**
 * **Emitir factura**, rendered strictly from [EmitirState] (D-12): visible and disabled with the pending note while
 * no commit is bound, disabled with its reason while the draft is not ready, enabled otherwise.
 */
@Composable
private fun EmitirSection(state: ReviewUiState, lumpSum: Boolean, actions: ReviewActions) {
    val emitir = state.emitir
    val note = when (emitir) {
        EmitirState.Unavailable -> ReviewCopy.Str(R.string.review_emitir_pending)
        EmitirState.Enabled -> null
        is EmitirState.Disabled -> emitirBlockCopy(emitir.reason, lumpSum)
    }
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val noteText = note?.let { reviewString(it) }
        Button(
            onClick = actions.onIssue,
            enabled = emitir == EmitirState.Enabled && !state.inFlight,
            modifier = Modifier.fillMaxWidth(),
        ) {
            ButtonLabel(text = stringResource(R.string.review_emitir_action), reason = noteText)
        }
        noteText?.let { Text(text = it, style = MaterialTheme.typography.bodyMedium) }
    }
}

// --- Previews: synthetic values only ------------------------------------------------------------------------------

private const val PREVIEW_RUC = "9999999999001"
private val PREVIEW_MONTH: YearMonth = YearMonth.of(2026, 10)
private val PREVIEW_DATE: LocalDate = LocalDate.of(2026, 11, 5)
private const val PREVIEW_TEMPLATE_ID = 5L
private const val PREVIEW_CUSTOMER_ID = 9L

private fun previewLine(id: Long, code: String, description: String, price: String?, iva: String?) =
    LineDefinition(id, code, description, price?.let(::BigDecimal), iva)

private val previewItemisedLines = listOf(
    previewLine(1, "{YY}{MM}-A", "Servicios profesionales {Month_name} {YYYY}", "40.00", "0"),
    previewLine(2, "{YY}{MM}-B", "Consulta adicional {Month_name} {YYYY}", "25.50", "4"),
)

private fun previewTemplate(
    strategy: TemplateStrategy = TemplateStrategy.ITEMISED,
    lines: List<LineDefinition> = previewItemisedLines,
    creditTerm: CreditTermSetting? = null,
    extraFields: List<ExtraField> = emptyList(),
) = Template(
    id = PREVIEW_TEMPLATE_ID,
    customerId = PREVIEW_CUSTOMER_ID,
    name = "Servicios profesionales mensuales",
    strategy = strategy,
    lines = lines,
    paymentMethod = PaymentMethod.OTHER_WITH_FINANCIAL_SYSTEM,
    creditTerm = creditTerm,
    extraFields = extraFields,
    createdAt = Instant.parse("2026-09-01T00:00:00Z"),
    customerLocked = false,
)

private fun previewCustomer(consumidorFinal: Boolean = false) = Customer(
    id = PREVIEW_CUSTOMER_ID,
    idType = if (consumidorFinal) CustomerIdType.CONSUMIDOR_FINAL else CustomerIdType.RUC,
    identification = if (consumidorFinal) "9".repeat(13) else PREVIEW_RUC,
    legalName = if (consumidorFinal) "CONSUMIDOR FINAL" else "Test Customer S.A.",
    billingEmail = "customer@example.com",
    extraEmails = emptyList(),
    address = null,
    phone = null,
    notes = null,
    lookup = null,
    archivedFrom = null,
    builtIn = consumidorFinal,
)

private fun previewSnapshot(
    quantities: Map<Long, String> = emptyMap(),
    lumpSum: String? = null,
    prefill: PrefillSource? = null,
) = DraftSnapshot(
    id = DraftId(31),
    templateId = PREVIEW_TEMPLATE_ID,
    customerId = PREVIEW_CUSTOMER_ID,
    month = PREVIEW_MONTH,
    quantities = quantities.mapValues { BigDecimal(it.value) },
    lumpSum = lumpSum?.let(::BigDecimal),
    prefill = prefill,
    updatedAt = Instant.parse("2026-11-04T12:00:00Z"),
)

/** The preview state, resolved by the real resolver so every amount in a preview is a core calculator result. */
private fun previewState(
    template: Template = previewTemplate(),
    customer: Customer = previewCustomer(),
    snapshot: DraftSnapshot = previewSnapshot(),
    emitir: EmitirState = EmitirState.Unavailable,
    autosaveFailed: Boolean = false,
    discardFailed: Boolean = false,
    commitError: CommitError? = null,
    showZeroDialog: Boolean = false,
    showDiscardDialog: Boolean = false,
    committing: Boolean = false,
): ReviewUiState {
    val model = DraftResolver.resolve(snapshot, template, customer)
    return ReviewUiState(
        issueDate = PREVIEW_DATE,
        loading = false,
        model = model,
        fieldText = model.lines.associate { line ->
            line.lineId to snapshot.quantities[line.lineId]?.toPlainString()?.replace('.', ',').orEmpty()
        },
        lumpSumText = snapshot.lumpSum?.toPlainString()?.replace('.', ',').orEmpty(),
        autosaveFailed = autosaveFailed,
        discardFailed = discardFailed,
        emitir = emitir,
        commitError = commitError,
        showZeroDialog = showZeroDialog,
        showDiscardDialog = showDiscardDialog,
        committing = committing,
    )
}

private val previewFilled = previewSnapshot(quantities = mapOf(1L to "3", 2L to "2"))

private val previewLumpSumTemplate = previewTemplate(
    strategy = TemplateStrategy.LUMP_SUM,
    lines = listOf(previewLine(1, "{YY}{MM}", "Servicios profesionales {Month_name} {YYYY}", null, "4")),
)

/** One line at 20.00 without IVA: two units stay under the consumidor final cap. */
private val previewSmallTemplate = previewTemplate(
    lines = listOf(previewLine(1, "{YY}{MM}", "Servicio de prueba {Month_name} {YYYY}", "20.00", "0")),
)

@Composable
private fun PreviewHost(state: ReviewUiState) {
    EasyFactTheme {
        Surface {
            ReviewScreen(state = state, actions = ReviewActions.None)
        }
    }
}

@EasyFactPreviews
@Composable
private fun ReviewItemisedEmptyPreview() = PreviewHost(
    previewState(emitir = EmitirState.Disabled(EmitirBlock.MissingInputs(count = 2))),
)

@EasyFactPreviews
@Composable
private fun ReviewFilledPreview() = PreviewHost(previewState(snapshot = previewFilled))

@EasyFactPreviews
@Composable
private fun ReviewCarriedOverPreview() = PreviewHost(
    previewState(
        snapshot = previewSnapshot(
            quantities = mapOf(1L to "3", 2L to "2"),
            prefill = PrefillSource(
                invoiceId = 77,
                month = YearMonth.of(2026, 9),
                quantities = mapOf(1L to BigDecimal("3"), 2L to BigDecimal("2")),
                lumpSum = null,
            ),
        ),
    ),
)

@EasyFactPreviews
@Composable
private fun ReviewZeroQuantityPreview() = PreviewHost(
    previewState(snapshot = previewSnapshot(quantities = mapOf(1L to "0", 2L to "2")), emitir = EmitirState.Enabled),
)

@EasyFactPreviews
@Composable
private fun ReviewConsumidorFinalUnderCapPreview() = PreviewHost(
    previewState(
        template = previewSmallTemplate,
        customer = previewCustomer(consumidorFinal = true),
        snapshot = previewSnapshot(quantities = mapOf(1L to "2")),
    ),
)

@EasyFactPreviews
@Composable
private fun ReviewConsumidorFinalOverCapPreview() = PreviewHost(
    previewState(
        customer = previewCustomer(consumidorFinal = true),
        snapshot = previewFilled,
        emitir = EmitirState.Disabled(EmitirBlock.Blocking),
    ),
)

@EasyFactPreviews
@Composable
private fun ReviewLumpSumEmptyPreview() = PreviewHost(
    previewState(
        template = previewLumpSumTemplate,
        emitir = EmitirState.Disabled(EmitirBlock.MissingInputs(count = 1)),
    ),
)

@EasyFactPreviews
@Composable
private fun ReviewLumpSumFilledPreview() = PreviewHost(
    previewState(template = previewLumpSumTemplate, snapshot = previewSnapshot(lumpSum = "120.50")),
)

@EasyFactPreviews
@Composable
private fun ReviewLumpSumCarriedPreview() = PreviewHost(
    previewState(
        template = previewTemplate(
            strategy = TemplateStrategy.LUMP_SUM,
            lines = previewLumpSumTemplate.lines,
            creditTerm = CreditTermSetting(days = 30),
        ),
        snapshot = previewSnapshot(
            lumpSum = "120.50",
            prefill = PrefillSource(
                invoiceId = 77,
                month = YearMonth.of(2026, 9),
                quantities = emptyMap(),
                lumpSum = BigDecimal("120.50"),
            ),
        ),
    ),
)

@EasyFactPreviews
@Composable
private fun ReviewUnknownTokenPreview() = PreviewHost(
    previewState(
        template = previewTemplate(
            lines = listOf(previewLine(1, "{PREFIX}-{YY}{MM}-{SUFFIX}", "Servicios {Month_name} {YYYY}", "40.00", "0")),
        ),
        snapshot = previewSnapshot(quantities = mapOf(1L to "1")),
    ),
)

@EasyFactPreviews
@Composable
private fun ReviewAutosaveFailurePreview() = PreviewHost(
    previewState(snapshot = previewFilled, autosaveFailed = true),
)

@EasyFactPreviews
@Composable
private fun ReviewDiscardFailurePreview() = PreviewHost(
    previewState(snapshot = previewFilled, discardFailed = true),
)

@EasyFactPreviews
@Composable
private fun ReviewEmitirPendingPreview() = PreviewHost(
    previewState(snapshot = previewFilled, emitir = EmitirState.Unavailable),
)

@EasyFactPreviews
@Composable
private fun ReviewCommitErrorPreview() = PreviewHost(
    previewState(snapshot = previewFilled, emitir = EmitirState.Enabled, commitError = CommitError.NotReady),
)

/** Eight lines: the totals card and **Emitir factura** must stay reachable in the one scroll column at 2x font. */
@EasyFactPreviews
@Composable
private fun ReviewManyLinesPreview() {
    val lines = (1L..8L).map { id ->
        previewLine(id, "{YY}{MM}-$id", "Servicio de prueba número $id {Month_name} {YYYY}", "12.50", if (id % 2L == 0L) "4" else "0")
    }
    PreviewHost(
        previewState(
            template = previewTemplate(lines = lines),
            snapshot = previewSnapshot(quantities = lines.associate { it.id!! to "2" }),
        ),
    )
}

@EasyFactPreviews
@Composable
private fun ReviewZeroDialogOpenPreview() = PreviewHost(
    previewState(
        snapshot = previewSnapshot(quantities = mapOf(1L to "0", 2L to "2")),
        emitir = EmitirState.Enabled,
        showZeroDialog = true,
    ),
)

@EasyFactPreviews
@Composable
private fun ReviewDiscardDialogOpenPreview() = PreviewHost(
    previewState(snapshot = previewFilled, showDiscardDialog = true),
)

@EasyFactPreviews
@Composable
private fun ReviewCommittingPreview() = PreviewHost(
    previewState(snapshot = previewFilled, emitir = EmitirState.Enabled, committing = true),
)

@EasyFactPreviews
@Composable
private fun ReviewLoadingPreview() = PreviewHost(ReviewUiState(issueDate = PREVIEW_DATE))

@EasyFactPreviews
@Composable
private fun ReviewLoadFailedPreview() =
    PreviewHost(ReviewUiState(issueDate = PREVIEW_DATE, loading = false, loadFailed = true))
