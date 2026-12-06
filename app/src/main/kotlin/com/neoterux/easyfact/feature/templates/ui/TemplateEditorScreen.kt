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

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.BusyLabel
import com.neoterux.easyfact.core.ui.ButtonLabel
import com.neoterux.easyfact.core.ui.DiscardChangesDialog
import com.neoterux.easyfact.core.ui.EasyFactPreviews
import com.neoterux.easyfact.core.ui.EasyFactScreen
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.core.ui.Notice
import com.neoterux.easyfact.core.ui.NoticeTone
import com.neoterux.easyfact.core.ui.StatusLabel
import com.neoterux.easyfact.feature.invoicing.ui.reviewPaymentLabel
import com.neoterux.easyfact.feature.templates.domain.CreditTermSetting
import com.neoterux.easyfact.feature.templates.domain.EditorModel
import com.neoterux.easyfact.feature.templates.domain.EditorStep
import com.neoterux.easyfact.feature.templates.domain.ExtraField
import com.neoterux.easyfact.feature.templates.domain.LineDefinition
import com.neoterux.easyfact.feature.templates.domain.OverviewRow
import com.neoterux.easyfact.feature.templates.domain.PaymentChoices
import com.neoterux.easyfact.feature.templates.domain.PreviewItem
import com.neoterux.easyfact.feature.templates.domain.TemplateFieldError
import com.neoterux.easyfact.feature.templates.domain.TemplateInput
import com.neoterux.easyfact.feature.templates.domain.TemplatePreview
import com.neoterux.easyfact.feature.templates.domain.TemplatePreviewResult
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.invoicing.mapping.PaymentMethod
import com.neoterux.easyfact.invoicing.setup.ItemState
import java.math.BigDecimal
import java.time.YearMonth

/**
 * Everything the editor's screen can ask for, as plain functions so the screen stays preview-able. Every function
 * defaults to doing nothing, so `TemplateEditorActions()` is what a preview passes.
 */
data class TemplateEditorActions(
    val onBack: () -> Unit = {},
    val onOpenStep: (EditorStep) -> Unit = {},
    val onApplyStep: () -> Unit = {},
    val onSave: () -> Unit = {},
    val onDuplicate: () -> Unit = {},
    val onAddCustomer: () -> Unit = {},
    val onCustomerChoose: (Long) -> Unit = {},
    val onNameChange: (String) -> Unit = {},
    val onStrategyChoose: (TemplateStrategy) -> Unit = {},
    val onOpenLine: (Int) -> Unit = {},
    val onAddLine: () -> Unit = {},
    val onRemoveLine: (Int) -> Unit = {},
    val onLineCodeChange: (String) -> Unit = {},
    val onLineDescriptionChange: (String) -> Unit = {},
    val onLinePriceChange: (String) -> Unit = {},
    val onLineIvaChoose: (String) -> Unit = {},
    val onPaymentChoose: (PaymentMethod) -> Unit = {},
    val onCreditToggle: (Boolean) -> Unit = {},
    val onCreditDaysChange: (String) -> Unit = {},
    val onAddField: () -> Unit = {},
    val onFieldNameChange: (Int, String) -> Unit = { _, _ -> },
    val onFieldValueChange: (Int, String) -> Unit = { _, _ -> },
    val onRemoveField: (Int) -> Unit = {},
    val onPreviousMonth: () -> Unit = {},
    val onNextMonth: () -> Unit = {},
    val onBackToTemplate: () -> Unit = {},
)

/**
 * The template editor destination (UI-SPEC S8): one destination whose steps are internal state of the view model.
 * System back and the bar's arrow take the same road, [TemplateEditorViewModel.onBack]: a step goes back to the
 * overview and drops its edits, and the overview leaves, asking first when something is unsaved. Back never saves.
 *
 * [onOpenCopy] receives the id of the template to copy; the caller replaces this destination by an editor opened on
 * the copy. [onSaved] receives the id of a new template or copy once it is stored; the caller replaces this
 * destination by an editor opened on that id, so a recreated process reloads the stored template, not a fresh one.
 * [onAddCustomer] opens the customer form from the customer step's empty state.
 */
@Composable
fun TemplateEditorRoute(
    target: TemplateEditorTarget,
    onClose: () -> Unit,
    onOpenCopy: (Long) -> Unit,
    onSaved: (Long) -> Unit,
    onAddCustomer: () -> Unit,
) {
    val copySuffix = stringResource(R.string.templates_copy_suffix)
    val viewModel = hiltViewModel<TemplateEditorViewModel, TemplateEditorViewModel.Factory>(
        creationCallback = { factory -> factory.create(target, copySuffix) },
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                // After a save the editor shows the stored copy and a new template or copy is re-keyed to its stored id;
                // it only leaves when that copy could not be read back.
                is TemplateEditorEvent.Saved -> when {
                    viewModel.uiState.value.model == null -> onClose()
                    target.afterSave(event.id) != target -> onSaved(event.id)
                }
                is TemplateEditorEvent.OpenCopy -> onOpenCopy(event.templateId)
                TemplateEditorEvent.Close -> onClose()
            }
        }
    }
    BackHandler { viewModel.onBack() }

    TemplateEditorScreen(
        state = state,
        actions = TemplateEditorActions(
            onBack = viewModel::onBack,
            onOpenStep = { viewModel.openStep(it) },
            onApplyStep = viewModel::applyStep,
            onSave = viewModel::save,
            onDuplicate = viewModel::duplicate,
            onAddCustomer = onAddCustomer,
            onCustomerChoose = viewModel::onCustomerChoose,
            onNameChange = viewModel::onNameChange,
            onStrategyChoose = viewModel::onStrategyChange,
            onOpenLine = { viewModel.openStep(EditorStep.LINE_TEXT, it) },
            onAddLine = viewModel::addLine,
            onRemoveLine = viewModel::removeLine,
            onLineCodeChange = viewModel::onLineCodeChange,
            onLineDescriptionChange = viewModel::onLineDescriptionChange,
            onLinePriceChange = viewModel::onLinePriceChange,
            onLineIvaChoose = viewModel::onLineIvaChoose,
            onPaymentChoose = viewModel::onPaymentChoose,
            onCreditToggle = viewModel::onCreditToggle,
            onCreditDaysChange = viewModel::onCreditDaysChange,
            onAddField = viewModel::addField,
            onFieldNameChange = viewModel::onFieldNameChange,
            onFieldValueChange = viewModel::onFieldValueChange,
            onRemoveField = viewModel::removeField,
            onPreviousMonth = viewModel::onPreviousPreviewMonth,
            onNextMonth = viewModel::onNextPreviewMonth,
            onBackToTemplate = viewModel::discardStep,
        ),
    )
    if (state.showDiscardDialog) {
        DiscardChangesDialog(onKeepEditing = viewModel::onDiscardDismiss, onLeave = viewModel::onDiscardConfirm)
    }
}

/**
 * The editor, stateless: a dispatcher over [EditorStep]. Every step is content of the frame's one scroll container,
 * except the customer step, whose own lazy list is the container (LD-7), so the frame is told not to scroll then.
 */
@Composable
fun TemplateEditorScreen(state: TemplateEditorUiState, actions: TemplateEditorActions) {
    val model = state.model
    EasyFactScreen(
        title = stringResource(R.string.templates_editor_title),
        onBack = actions.onBack,
        scrollable = model?.step != EditorStep.CUSTOMER,
    ) {
        when {
            state.loadFailed -> Notice(NoticeTone.BLOCKING, stringResource(R.string.templates_load_failed))
            model == null -> BusyLabel()
            else -> EditorStepHost(state, model, actions)
        }
    }
}

/** Shows the step the model is on; the lines and fields steps are the ones of plan 05-15. */
@Composable
private fun ColumnScope.EditorStepHost(state: TemplateEditorUiState, model: EditorModel, actions: TemplateEditorActions) {
    val preview = state.preview
    val edit = model.stepEdit
    val headingFocus = remember { FocusRequester() }
    val rowFocus = remember { OverviewRow.entries.associateWith { FocusRequester() } }
    // Keyed so each step gets a fresh heading node: focus requested on a node that already holds it fires no
    // focus event, and TalkBack would stay where it was.
    key(model.step, model.stepIndex) { StepHeading(model, headingFocus) }
    // The host is on screen for the whole editor, so only its first composition stays quiet. After that a step
    // takes focus on its heading, and a return to the overview puts it back on the row of the step just left.
    val previous = remember { arrayOfNulls<EditorStep>(1) }
    LaunchedEffect(model.step, model.stepIndex) {
        val left = previous[0]
        previous[0] = model.step
        when {
            // The effect only runs when the step or its index changed, so the first run is the only quiet one.
            left == null -> Unit
            model.step == EditorStep.OVERVIEW -> overviewRowOf(left)?.let { rowFocus.getValue(it).requestFocus() }
            else -> headingFocus.requestFocus()
        }
    }
    when (model.step) {
        EditorStep.OVERVIEW -> OverviewContent(state, model, actions, rowFocus)
        EditorStep.CUSTOMER -> CustomerStep(
            customers = state.customers,
            selected = edit.customerId,
            onSelect = actions.onCustomerChoose,
            onUse = actions.onApplyStep,
            onAddCustomer = actions.onAddCustomer,
            modifier = Modifier.weight(1f),
        )
        EditorStep.NAME_TYPE -> NameTypeStep(
            name = edit.name,
            strategy = edit.strategy,
            strategyLocked = model.strategyLocked,
            errors = state.fieldErrors,
            onNameChange = actions.onNameChange,
            onStrategyChoose = actions.onStrategyChoose,
            onUse = actions.onApplyStep,
        )
        EditorStep.PAYMENT -> PaymentStep(
            method = edit.paymentMethod,
            creditOn = edit.creditTerm != null,
            creditDaysText = state.creditDaysText,
            errors = state.fieldErrors,
            onMethodChoose = actions.onPaymentChoose,
            onCreditToggle = actions.onCreditToggle,
            onCreditDaysChange = actions.onCreditDaysChange,
            onUse = actions.onApplyStep,
        )
        EditorStep.PREVIEW -> PreviewStep(
            month = state.previewMonth,
            preview = preview ?: EMPTY_PREVIEW,
            onPrevious = actions.onPreviousMonth,
            onNext = actions.onNextMonth,
            onBackToTemplate = actions.onBackToTemplate,
        )
        EditorStep.LINES -> LinesStep(
            lines = lineRows(edit, preview),
            onOpenLine = actions.onOpenLine,
            onAddLine = actions.onAddLine,
        )
        EditorStep.LINE_TEXT -> model.stepIndex?.let { index ->
            val line = edit.lines.getOrNull(index) ?: return@let
            val (codePreview, descriptionPreview) = preview?.lines?.getOrNull(index) ?: (EMPTY_ITEM to EMPTY_ITEM)
            LineTextStep(
                code = line.codePattern,
                description = line.descriptionPattern,
                codePreview = codePreview,
                descriptionPreview = descriptionPreview,
                lineIndex = index,
                lengthWarnings = preview?.lengthWarnings.orEmpty(),
                errors = state.fieldErrors,
                exampleMonth = state.previewMonth,
                // A line is removable once it is part of the template; a lump-sum template always keeps its one line.
                isExisting = index < model.applied.lines.size && edit.strategy != TemplateStrategy.LUMP_SUM,
                onCodeChange = actions.onLineCodeChange,
                onDescriptionChange = actions.onLineDescriptionChange,
                onNext = actions.onApplyStep,
                onRemove = { actions.onRemoveLine(index) },
            )
        }
        EditorStep.LINE_PRICE -> model.stepIndex?.let { index ->
            val line = edit.lines.getOrNull(index) ?: return@let
            LinePriceStep(
                strategy = edit.strategy ?: TemplateStrategy.ITEMISED,
                priceText = state.priceText,
                ivaCode = line.ivaCode,
                lineIndex = index,
                errors = state.fieldErrors,
                onPriceChange = actions.onLinePriceChange,
                onIvaChoose = actions.onLineIvaChoose,
                onApply = actions.onApplyStep,
            )
        }
        EditorStep.EXTRA_FIELDS -> ExtraFieldsStep(
            fields = edit.extraFields.map { ExtraFieldUi(it.name, it.valuePattern) },
            remaining = model.remainingSlots(),
            previews = preview?.fields?.map { it.second }.orEmpty(),
            lengthWarnings = preview?.lengthWarnings.orEmpty(),
            errors = state.fieldErrors,
            exampleMonth = state.previewMonth,
            onAdd = actions.onAddField,
            onNameChange = actions.onFieldNameChange,
            onValueChange = actions.onFieldValueChange,
            onRemove = actions.onRemoveField,
            onApply = actions.onApplyStep,
        )
    }
}

/**
 * The name of the open step, as a visible heading above it, and the node that takes focus when the step changes.
 * `requestFocus()` moves input focus; TalkBack follows the input-focus event to accessibility focus, so a screen
 * reader reads the new step instead of staying on the control that was just replaced. The overview has no heading
 * of its own (the bar's title names it); returning to it focuses the row of the step just left. Trade-off: with a
 * keyboard or D-pad the heading is a focus stop that shows no focus indicator, which is accepted.
 */
@Composable
private fun StepHeading(model: EditorModel, requester: FocusRequester) {
    if (model.step == EditorStep.OVERVIEW) return
    Text(
        text = stepHeadingText(model.step, model.stepIndex, model.applied.strategy),
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.focusRequester(requester).focusable().semantics { heading() },
    )
}

@Composable
private fun stepHeadingText(step: EditorStep, index: Int?, strategy: TemplateStrategy?): String = when (step) {
    EditorStep.OVERVIEW -> ""
    EditorStep.CUSTOMER -> stringResource(R.string.templates_row_customer)
    EditorStep.NAME_TYPE -> stringResource(R.string.templates_row_name_type)
    EditorStep.LINES -> stringResource(R.string.templates_row_lines)
    EditorStep.PAYMENT -> stringResource(R.string.templates_row_payment)
    EditorStep.EXTRA_FIELDS -> stringResource(R.string.templates_row_extra_fields)
    EditorStep.PREVIEW -> stringResource(R.string.templates_row_preview)
    EditorStep.LINE_TEXT, EditorStep.LINE_PRICE ->
        if (strategy == TemplateStrategy.LUMP_SUM) {
            stringResource(
                if (step == EditorStep.LINE_TEXT) R.string.templates_step_lump_text else R.string.templates_step_lump_price,
            )
        } else {
            stringResource(
                if (step == EditorStep.LINE_TEXT) R.string.templates_step_line_text else R.string.templates_step_line_price,
                (index ?: 0) + 1,
            )
        }
}

private val EMPTY_ITEM = PreviewItem(text = "", unknownTokens = emptyList())

private val EMPTY_PREVIEW = TemplatePreviewResult(lines = emptyList(), fields = emptyList(), lengthWarnings = emptyList())

/** The rows of the lines list: each line with its resolved code and description for the preview month. */
internal fun lineRows(input: TemplateInput, preview: TemplatePreviewResult?): List<LineRowUi> =
    input.lines.mapIndexed { index, line ->
        val (code, description) = preview?.lines?.getOrNull(index) ?: (EMPTY_ITEM to EMPTY_ITEM)
        LineRowUi(code = code, description = description, unitPrice = line.unitPrice, ivaCode = line.ivaCode)
    }

/** The overview step a tap on [row] opens. */
internal fun stepOf(row: OverviewRow): EditorStep = when (row) {
    OverviewRow.CUSTOMER -> EditorStep.CUSTOMER
    OverviewRow.NAME_TYPE -> EditorStep.NAME_TYPE
    OverviewRow.LINES -> EditorStep.LINES
    OverviewRow.PAYMENT -> EditorStep.PAYMENT
    OverviewRow.EXTRA_FIELDS -> EditorStep.EXTRA_FIELDS
    OverviewRow.PREVIEW -> EditorStep.PREVIEW
}

/** The overview row that opens [step], or `null` for the overview itself. A line's two steps belong to the lines row. */
internal fun overviewRowOf(step: EditorStep): OverviewRow? = when (step) {
    EditorStep.OVERVIEW -> null
    EditorStep.CUSTOMER -> OverviewRow.CUSTOMER
    EditorStep.NAME_TYPE -> OverviewRow.NAME_TYPE
    EditorStep.LINES, EditorStep.LINE_TEXT, EditorStep.LINE_PRICE -> OverviewRow.LINES
    EditorStep.PAYMENT -> OverviewRow.PAYMENT
    EditorStep.EXTRA_FIELDS -> OverviewRow.EXTRA_FIELDS
    EditorStep.PREVIEW -> OverviewRow.PREVIEW
}

/**
 * The overview (S8.0): six rows with a status and a detail, then the unsaved-changes notice, the failure slot, the
 * primary action with the reason it is disabled, and "Duplicar plantilla" on a saved template. The visual anchor is
 * the first row that is not ready.
 */
@Composable
private fun OverviewContent(
    state: TemplateEditorUiState,
    model: EditorModel,
    actions: TemplateEditorActions,
    rowFocus: Map<OverviewRow, FocusRequester>,
) {
    val rows = OverviewRows.build(model, state.customerName, state.preview, state.fieldErrors)
    Column(modifier = Modifier.fillMaxWidth()) {
        rows.forEachIndexed { index, row ->
            if (index > 0) HorizontalDivider()
            OverviewRowItem(
                row = row,
                focusRequester = rowFocus.getValue(row.row),
                onClick = { actions.onOpenStep(stepOf(row.row)) },
            )
        }
        HorizontalDivider()
    }

    if (model.dirty) Notice(NoticeTone.NEUTRAL, stringResource(R.string.templates_dirty_notice))

    state.failure?.let { Notice(NoticeTone.BLOCKING, stringResource(editorFailureText(it))) }
    val refused = OverviewRows.refusedLabels(model, state.fieldErrors)
    if (refused.isNotEmpty()) {
        Notice(
            tone = NoticeTone.BLOCKING,
            text = stringResource(R.string.templates_save_refused, refused.map { stringResource(it) }.joinToString(", ")),
        )
    }

    // The reason is also the button's own description: a disabled button on its own is only read as dimmed.
    val missingReason = if (model.canSave) {
        null
    } else {
        stringResource(R.string.templates_save_missing, OverviewRows.missingLabels(model).map { stringResource(it) }.joinToString(", "))
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Button(
            onClick = actions.onSave,
            enabled = model.canSave && !state.saving,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            ButtonLabel(
                text = stringResource(if (state.saving) R.string.templates_saving else R.string.templates_save_action),
                reason = missingReason,
                status = true,
            )
        }
        if (missingReason != null) {
            Text(
                text = missingReason,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    val offer = OverviewRows.duplicateOffer(model)
    if (offer != DuplicateOffer.HIDDEN) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(
                onClick = actions.onDuplicate,
                enabled = offer == DuplicateOffer.AVAILABLE && !state.saving,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                ButtonLabel(
                    text = stringResource(R.string.templates_duplicate_action),
                    reason = if (offer == DuplicateOffer.SAVE_FIRST) stringResource(R.string.templates_duplicate_save_first) else null,
                )
            }
            if (offer == DuplicateOffer.SAVE_FIRST) {
                Text(
                    text = stringResource(R.string.templates_duplicate_save_first),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** One overview row: the title, the status as a glyph and a word, and what the row holds or lacks. */
@Composable
private fun OverviewRowItem(row: OverviewRowUi, focusRequester: FocusRequester, onClick: () -> Unit) {
    val (state, word) = when {
        row.hasError -> ItemState.FAIL to R.string.templates_status_review
        row.ready -> ItemState.PASS to R.string.templates_status_ready
        else -> ItemState.WARN to R.string.templates_status_missing
    }
    ListItem(
        headlineContent = { Text(text = stringResource(row.label)) },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusLabel(state = state, text = stringResource(word))
                for (line in overviewDetailText(row.detail)) {
                    Text(text = line, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        modifier = Modifier
            .focusRequester(focusRequester)
            // A clickable only takes focus from the keyboard; the return from a step must focus it by touch too.
            // A disabled row stays out of the focus order.
            .focusProperties { canFocus = row.enabled }
            .clickable(enabled = row.enabled, role = Role.Button, onClick = onClick),
    )
}

/** The words of a row's detail, one line each. */
@Composable
private fun overviewDetailText(detail: OverviewDetail): List<String> = when (detail) {
    is OverviewDetail.CustomerChosen -> listOfNotNull(detail.name)
    OverviewDetail.CustomerPrompt -> listOf(stringResource(R.string.templates_overview_customer_prompt))
    is OverviewDetail.CustomerLocked ->
        listOfNotNull(detail.name, stringResource(R.string.templates_overview_customer_locked))
    is OverviewDetail.NameAndStrategy -> listOf(
        stringResource(
            R.string.templates_overview_name_type_detail,
            detail.name,
            stringResource(strategyLabel(detail.strategy)),
        ),
    )
    OverviewDetail.NameTypePrompt -> listOf(stringResource(R.string.templates_overview_name_type_prompt))
    OverviewDetail.LinesNeedType -> listOf(stringResource(R.string.templates_overview_lines_need_type))
    OverviewDetail.LinesPrompt -> listOf(stringResource(R.string.templates_overview_lines_prompt))
    is OverviewDetail.LinesIncomplete ->
        listOf(pluralStringResource(R.plurals.templates_overview_lines_incomplete, detail.count, detail.count))
    is OverviewDetail.LineCount ->
        listOf(pluralStringResource(R.plurals.templates_overview_lines_count, detail.count, detail.count))
    OverviewDetail.LumpSumPrompt -> listOf(stringResource(R.string.templates_overview_lump_sum_prompt))
    OverviewDetail.LumpSumIncomplete -> listOf(stringResource(R.string.templates_overview_lump_sum_incomplete))
    is OverviewDetail.ExampleDescription -> listOfNotNull(detail.text.ifEmpty { null })
    is OverviewDetail.Payment -> listOfNotNull(
        stringResource(reviewPaymentLabel(detail.method)),
        detail.creditDaysTyped?.let { stringResource(R.string.templates_overview_credit_typed, it) }
            ?: detail.creditDays?.let { pluralStringResource(R.plurals.review_summary_credit, it, it) },
    )
    OverviewDetail.NoExtraFields -> listOf(stringResource(R.string.templates_overview_extra_none))
    is OverviewDetail.ExtraFields -> listOf(
        stringResource(
            R.string.templates_overview_extra_join,
            pluralStringResource(R.plurals.templates_overview_extra_count, detail.count, detail.count),
            pluralStringResource(R.plurals.templates_overview_extra_slots, detail.remaining, detail.remaining),
        ),
    )
    OverviewDetail.PreviewHint -> listOf(stringResource(R.string.templates_overview_preview_hint))
}

/** The plain name of an item strategy, as the overview and the name-and-type step write it. */
@StringRes
internal fun strategyLabel(strategy: TemplateStrategy): Int = when (strategy) {
    TemplateStrategy.ITEMISED -> R.string.templates_strategy_itemised
    TemplateStrategy.LUMP_SUM -> R.string.templates_strategy_lump_sum
}

// --- Previews: synthetic data only, on the stateless screen, in light, dark and the largest font ---------------

private const val PREVIEW_CUSTOMER = "Test Customer S.A."
private const val PREVIEW_IDENTIFICATION = "9999999999001"
private val PREVIEW_MONTH: YearMonth = YearMonth.of(2026, 10)
private val PREVIEW_HEIGHT = 1000.dp

private fun previewLine(price: String?, iva: String? = "0") = LineDefinition(
    id = 1,
    codePattern = "SP-{YY}{MM}",
    descriptionPattern = "Servicios profesionales {MONTH_NAME} {YYYY}",
    unitPrice = price?.let(::BigDecimal),
    ivaCode = iva,
)

private fun previewInput(
    customerId: Long? = 7,
    name: String = "Servicios profesionales mensuales",
    strategy: TemplateStrategy? = TemplateStrategy.ITEMISED,
    lines: List<LineDefinition> = listOf(previewLine("40.00")),
    credit: CreditTermSetting? = null,
    extra: List<ExtraField> = emptyList(),
) = TemplateInput(
    id = null,
    customerId = customerId,
    name = name,
    strategy = strategy,
    lines = lines,
    paymentMethod = PaymentChoices.SUGGESTED,
    creditTerm = credit,
    extraFields = extra,
)

private fun previewState(
    model: EditorModel,
    customerName: String? = PREVIEW_CUSTOMER,
    failure: EditorFailure? = null,
    errors: List<TemplateFieldError> = emptyList(),
) = TemplateEditorUiState(
    previewMonth = PREVIEW_MONTH,
    loading = false,
    model = model,
    customerName = customerName,
    preview = TemplatePreview.resolve(model.stepEdit, customerName.orEmpty(), PREVIEW_IDENTIFICATION, PREVIEW_MONTH),
    failure = failure,
    fieldErrors = errors,
)

@Composable
private fun PreviewHost(state: TemplateEditorUiState) {
    EasyFactTheme {
        Surface(modifier = Modifier.height(PREVIEW_HEIGHT)) {
            TemplateEditorScreen(state = state, actions = TemplateEditorActions())
        }
    }
}

private val savedInput = previewInput().copy(id = 3)

@EasyFactPreviews
@Composable
private fun OverviewNewPreview() = PreviewHost(
    previewState(
        EditorModel(
            saved = null,
            applied = previewInput(customerId = null, name = "", strategy = null, lines = emptyList()),
        ),
        customerName = null,
    ),
)

@EasyFactPreviews
@Composable
private fun OverviewReadyToSavePreview() =
    PreviewHost(previewState(EditorModel(saved = null, applied = previewInput(), opened = previewInput(name = ""))))

@EasyFactPreviews
@Composable
private fun OverviewDirtyPreview() = PreviewHost(
    previewState(EditorModel(saved = savedInput, applied = savedInput.copy(name = "Servicios profesionales"))),
)

@EasyFactPreviews
@Composable
private fun OverviewSavedPreview() =
    PreviewHost(previewState(EditorModel(saved = savedInput, applied = savedInput, strategyLocked = true)))

@EasyFactPreviews
@Composable
private fun OverviewCustomerLockedPreview() = PreviewHost(
    previewState(EditorModel(saved = savedInput, applied = savedInput, strategyLocked = true, customerLocked = true)),
)

@EasyFactPreviews
@Composable
private fun OverviewLumpSumPreview() = PreviewHost(
    previewState(
        EditorModel(
            saved = null,
            applied = previewInput(strategy = TemplateStrategy.LUMP_SUM, lines = listOf(previewLine(price = null))),
            opened = previewInput(name = ""),
        ),
    ),
)

@EasyFactPreviews
@Composable
private fun OverviewCreditOverflowPreview() = PreviewHost(
    previewState(
        EditorModel(
            saved = null,
            applied = previewInput(credit = CreditTermSetting(Int.MAX_VALUE)),
            opened = previewInput(name = ""),
            creditOverflow = "99999999999999999999",
        ),
    ),
)

@EasyFactPreviews
@Composable
private fun OverviewSaveFailedPreview() = PreviewHost(
    previewState(
        EditorModel(saved = savedInput, applied = savedInput.copy(name = "Servicios profesionales")),
        failure = EditorFailure.SaveFailed,
    ),
)

@EasyFactPreviews
@Composable
private fun OverviewSaveRefusedPreview() = PreviewHost(
    previewState(
        EditorModel(saved = null, applied = previewInput(credit = CreditTermSetting(0)), opened = previewInput(name = "")),
        errors = listOf(TemplateFieldError.CreditTermOutOfRange),
    ),
)

@EasyFactPreviews
@Composable
private fun StepHeadingPaymentPreview() = PreviewHost(
    previewState(EditorModel(saved = null, applied = previewInput(), step = EditorStep.PAYMENT)),
)

@EasyFactPreviews
@Composable
private fun StepHeadingLineTextPreview() = PreviewHost(
    previewState(EditorModel(saved = null, applied = previewInput(), step = EditorStep.LINE_TEXT, stepIndex = 0)),
)

@EasyFactPreviews
@Composable
private fun StepHeadingCustomerPreview() = PreviewHost(
    previewState(EditorModel(saved = null, applied = previewInput(), step = EditorStep.CUSTOMER)).copy(
        customers = listOf(
            CustomerChoice(7, PREVIEW_CUSTOMER, PREVIEW_IDENTIFICATION, builtIn = false),
            CustomerChoice(8, "Second Test S.A.", PREVIEW_IDENTIFICATION, builtIn = false),
        ),
    ),
)

@EasyFactPreviews
@Composable
private fun StepHeadingCustomerEmptyPreview() = PreviewHost(
    previewState(EditorModel(saved = null, applied = previewInput(customerId = null), step = EditorStep.CUSTOMER)),
)

@EasyFactPreviews
@Composable
private fun StepHeadingLumpSumTextPreview() = PreviewHost(
    previewState(
        EditorModel(
            saved = null,
            applied = previewInput(strategy = TemplateStrategy.LUMP_SUM, lines = listOf(previewLine(price = null))),
            step = EditorStep.LINE_TEXT,
            stepIndex = 0,
        ),
    ),
)

@EasyFactPreviews
@Composable
private fun StepHeadingLinePricePreview() = PreviewHost(
    previewState(EditorModel(saved = null, applied = previewInput(), step = EditorStep.LINE_PRICE, stepIndex = 0)).copy(
        priceText = "40.00",
    ),
)
