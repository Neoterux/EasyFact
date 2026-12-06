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

package com.neoterux.easyfact.feature.templates.domain

import com.neoterux.easyfact.invoicing.mapping.AdditionalInfoBudget

/**
 * The steps of the template editor (UI-SPEC S8). They are internal state of one destination, not navigation keys:
 * [OVERVIEW] lists the rows, and every other step is one decision opened from it. [LINES] is the list of lines,
 * [LINE_TEXT] and [LINE_PRICE] are the two steps of one line (the index is [EditorModel.stepIndex]).
 */
enum class EditorStep { OVERVIEW, CUSTOMER, NAME_TYPE, LINES, LINE_TEXT, LINE_PRICE, PAYMENT, EXTRA_FIELDS, PREVIEW }

/** The rows of the overview, in the order the screen lists them (UI-SPEC S8.0). */
enum class OverviewRow { CUSTOMER, NAME_TYPE, LINES, PAYMENT, EXTRA_FIELDS, PREVIEW }

/** What a line still lacks before it counts as complete. */
enum class LineGap { CODE, DESCRIPTION, PRICE, IVA }

/**
 * The template editor's rules, with no screen and no Android type (TMPL-01..07, UI-SPEC S8).
 *
 * Edits live in memory until the user saves. [applied] is the template as the user has built it so far; [stepEdit]
 * is [applied] plus whatever the open step has changed. A step's primary action copies [stepEdit] into [applied]
 * ([applyStep]); a step's back drops it ([discardStep]), so back never applies anything (Phase 4 rule). Only the
 * view model's save writes to the database.
 *
 * [saved] is the template as last stored, or `null` for one that has never been saved. [opened] is the template the
 * editor started on, so a new template or an unsaved copy that has not been touched is not "dirty": there is
 * nothing the user typed that would be lost. Prices are compared by value, so `40` and `40.00` are the same.
 *
 * The locks (OD-4, D-30) are read from the saved template: [strategyLocked] once it is saved, [customerLocked]
 * once a non-draft invoice exists. They only stop the editor offering the change; the repository enforces both
 * again. [customerHasAddress] and [customerHasPhone] describe the customer in [stepEdit] and size the extra-field
 * budget (D-25).
 *
 * [creditOverflow] and [stepCreditOverflow] travel beside [applied] and [stepEdit]: the credit days digits the user
 * typed when they are too long for the term's `Int`, so the field and the overview keep showing what was typed
 * while the term itself is out of range and a save refuses it. They are `null` for any representable value.
 *
 * [toString] is a fixed string: the model holds the user's patterns.
 */
data class EditorModel(
    val saved: TemplateInput?,
    val applied: TemplateInput,
    val step: EditorStep = EditorStep.OVERVIEW,
    val stepIndex: Int? = null,
    val stepEdit: TemplateInput = applied,
    val strategyLocked: Boolean = false,
    val customerLocked: Boolean = false,
    val customerHasAddress: Boolean = false,
    val customerHasPhone: Boolean = false,
    val opened: TemplateInput = saved ?: applied,
    val creditOverflow: String? = null,
    val stepCreditOverflow: String? = creditOverflow,
) {

    // --- Readiness ----------------------------------------------------------------------------------------------

    /** What line [index] of [applied] still lacks; empty when it is complete, and also for an index that is not a line. */
    fun lineGaps(index: Int): List<LineGap> {
        val line = applied.lines.getOrNull(index) ?: return emptyList()
        return buildList {
            if (line.codePattern.isBlank()) add(LineGap.CODE)
            if (line.descriptionPattern.isBlank()) add(LineGap.DESCRIPTION)
            if (applied.strategy != TemplateStrategy.LUMP_SUM && line.unitPrice == null) add(LineGap.PRICE)
            if (line.ivaCode == null || !IvaChoices.isOffered(line.ivaCode)) add(LineGap.IVA)
        }
    }

    /** Whether [row] of the overview is ready, judged on [applied] (UI-SPEC S8.0). */
    fun rowReady(row: OverviewRow): Boolean = when (row) {
        OverviewRow.CUSTOMER -> applied.customerId != null
        OverviewRow.NAME_TYPE -> applied.name.isNotBlank() && applied.strategy != null
        OverviewRow.LINES -> linesReady()
        OverviewRow.PAYMENT, OverviewRow.EXTRA_FIELDS, OverviewRow.PREVIEW -> true
    }

    private fun linesReady(): Boolean {
        val lines = applied.lines
        val shapeOk = when (applied.strategy) {
            null -> false
            TemplateStrategy.ITEMISED -> lines.isNotEmpty()
            TemplateStrategy.LUMP_SUM -> lines.size == 1
        }
        return shapeOk && lines.indices.all { lineGaps(it).isEmpty() }
    }

    /** The rows that must be ready before the template can be saved and are not, in overview order. */
    fun missingRows(): List<OverviewRow> = REQUIRED_ROWS.filterNot(::rowReady)

    /** Whether "Guardar plantilla" is enabled: the three required rows are ready. */
    val canSave: Boolean get() = missingRows().isEmpty()

    /** Whether the applied template differs from what was saved, or from what the editor opened on if never saved. */
    val dirty: Boolean get() = applied.normalised() != (saved ?: opened).normalised()

    /** "Duplicar plantilla" is offered only on a saved template with no unsaved changes (UI-SPEC S8.0). */
    val canDuplicate: Boolean get() = saved != null && !dirty

    /** The extra-field slots left for the customer in [stepEdit] (D-25); negative when the template overflows. */
    fun remainingSlots(): Int =
        AdditionalInfoBudget.remaining(customerHasAddress, customerHasPhone, stepEdit.extraFields.size)

    // --- Steps --------------------------------------------------------------------------------------------------

    /**
     * Opens [step], starting from [applied] (any unapplied edit of an earlier step is dropped). [index] names the
     * line of [EditorStep.LINE_TEXT] and [EditorStep.LINE_PRICE]; an index that is not a line leaves the model as it
     * is. Opening [EditorStep.LINES] on a lump-sum template goes straight to its one line, adding it when absent
     * (UI-SPEC S8.3). Opening [EditorStep.OVERVIEW] is [discardStep].
     */
    fun openStep(step: EditorStep, index: Int? = null): EditorModel {
        if (step == EditorStep.OVERVIEW) return discardStep()
        val base = copy(step = step, stepIndex = null, stepEdit = applied, stepCreditOverflow = creditOverflow)
        return when (step) {
            EditorStep.LINES ->
                if (applied.strategy == TemplateStrategy.LUMP_SUM) base.lumpSumLine() else base
            EditorStep.LINE_TEXT, EditorStep.LINE_PRICE ->
                if (index != null && index in applied.lines.indices) base.copy(stepIndex = index) else this
            else -> base
        }
    }

    private fun lumpSumLine(): EditorModel {
        val lines = if (applied.lines.isEmpty()) listOf(BLANK_LINE) else applied.lines
        return copy(step = EditorStep.LINE_TEXT, stepIndex = 0, stepEdit = applied.copy(lines = lines))
    }

    /**
     * The open step's primary action: [stepEdit] becomes [applied]. The two steps of a line chain (text, then
     * price and IVA, then the list); every other step returns to the overview. A lump-sum line has no list to
     * return to, so it ends at the overview.
     */
    fun applyStep(): EditorModel {
        if (step == EditorStep.OVERVIEW) return this
        val next = copy(applied = stepEdit, creditOverflow = stepCreditOverflow)
        return when (step) {
            EditorStep.LINE_TEXT -> next.copy(step = EditorStep.LINE_PRICE)
            EditorStep.LINE_PRICE ->
                if (stepEdit.strategy == TemplateStrategy.LUMP_SUM) {
                    next.toOverview()
                } else {
                    next.copy(step = EditorStep.LINES, stepIndex = null)
                }
            else -> next.toOverview()
        }
    }

    /** The open step's back: its edits are dropped, [applied] is unchanged and the overview is shown. */
    fun discardStep(): EditorModel = toOverview()

    private fun toOverview() =
        copy(step = EditorStep.OVERVIEW, stepIndex = null, stepEdit = applied, stepCreditOverflow = creditOverflow)

    // --- Edits (all on the open step) ---------------------------------------------------------------------------

    /** Changes [stepEdit] while a step is open; on the overview there is nothing to edit and the model is unchanged. */
    fun editInput(change: (TemplateInput) -> TemplateInput): EditorModel =
        if (step == EditorStep.OVERVIEW) this else copy(stepEdit = change(stepEdit))

    /**
     * Sets the days of the open step's credit term, if it has one, and the typed digits [overflow] when they do not
     * fit the term (`null` otherwise). The overflow follows the term: with no term there is none.
     */
    fun withCreditDays(days: Int, overflow: String?): EditorModel =
        if (step == EditorStep.OVERVIEW || stepEdit.creditTerm == null) {
            this
        } else {
            copy(stepEdit = stepEdit.copy(creditTerm = CreditTermSetting(days)), stepCreditOverflow = overflow)
        }

    /** Changes line [index] of [stepEdit]; an index that is not a line leaves the model unchanged. */
    fun editLine(index: Int, change: (LineDefinition) -> LineDefinition): EditorModel = editInput { input ->
        if (index !in input.lines.indices) {
            input
        } else {
            input.copy(lines = input.lines.mapIndexed { position, line -> if (position == index) change(line) else line })
        }
    }

    /** Changes extra field [index] of [stepEdit]; an index that is not a field leaves the model unchanged. */
    fun editField(index: Int, change: (ExtraField) -> ExtraField): EditorModel = editInput { input ->
        if (index !in input.extraFields.indices) {
            input
        } else {
            input.copy(
                extraFields = input.extraFields.mapIndexed { position, field -> if (position == index) change(field) else field },
            )
        }
    }

    /**
     * Chooses the item strategy, unless it is locked (OD-4). A lump-sum template has one line and no price, so
     * choosing it keeps the first line only and clears its price; choosing itemised keeps the lines, whose prices
     * are then missing until entered.
     */
    fun withStrategy(strategy: TemplateStrategy): EditorModel {
        if (strategyLocked) return this
        return editInput { input ->
            if (strategy == TemplateStrategy.LUMP_SUM) {
                input.copy(strategy = strategy, lines = input.lines.take(1).map { it.copy(unitPrice = null) })
            } else {
                input.copy(strategy = strategy)
            }
        }
    }

    /** Chooses the customer, unless it is locked (D-30). */
    fun withCustomer(customerId: Long): EditorModel =
        if (customerLocked) this else editInput { it.copy(customerId = customerId) }

    /** Records whether the customer in [stepEdit] has an address and a phone, which size the extra-field budget. */
    fun withCustomerFacts(hasAddress: Boolean, hasPhone: Boolean): EditorModel =
        if (hasAddress == customerHasAddress && hasPhone == customerHasPhone) {
            this
        } else {
            copy(customerHasAddress = hasAddress, customerHasPhone = hasPhone)
        }

    /**
     * Adds an empty line and opens its text step. A lump-sum template that already has its line gets nothing. It is
     * offered from the list and from the overview; from a step that is open it adds to that step's edit.
     */
    fun addLine(): EditorModel {
        val base = if (step == EditorStep.OVERVIEW) applied else stepEdit
        if (base.strategy == TemplateStrategy.LUMP_SUM && base.lines.isNotEmpty()) return this
        val lines = base.lines + BLANK_LINE
        return copy(step = EditorStep.LINE_TEXT, stepIndex = lines.lastIndex, stepEdit = base.copy(lines = lines))
    }

    /**
     * Removes line [index] and applies the removal at once, then shows the list, keeping every other line, its
     * order and its id (so the quantities a draft holds for them survive). The one line of a lump-sum template
     * cannot be removed.
     */
    fun removeLine(index: Int): EditorModel {
        val base = if (step == EditorStep.OVERVIEW) applied else stepEdit
        if (base.strategy == TemplateStrategy.LUMP_SUM || index !in base.lines.indices) return this
        val without = base.copy(lines = base.lines.filterIndexed { position, _ -> position != index })
        val next = if (step == EditorStep.OVERVIEW) EditorStep.OVERVIEW else EditorStep.LINES
        return copy(applied = without, stepEdit = without, step = next, stepIndex = null)
    }

    /** Adds an empty extra field in the extra-fields step, unless no slot is left (D-25). */
    fun addField(): EditorModel =
        if (step != EditorStep.EXTRA_FIELDS || remainingSlots() <= 0) {
            this
        } else {
            copy(stepEdit = stepEdit.copy(extraFields = stepEdit.extraFields + BLANK_FIELD))
        }

    /** Removes extra field [index] in the extra-fields step; the order of the others is kept. */
    fun removeField(index: Int): EditorModel =
        if (step != EditorStep.EXTRA_FIELDS || index !in stepEdit.extraFields.indices) {
            this
        } else {
            copy(stepEdit = stepEdit.copy(extraFields = stepEdit.extraFields.filterIndexed { position, _ -> position != index }))
        }

    override fun toString(): String = "EditorModel(redacted)"

    private companion object {
        val REQUIRED_ROWS = listOf(OverviewRow.CUSTOMER, OverviewRow.NAME_TYPE, OverviewRow.LINES)
        val BLANK_LINE = LineDefinition(id = null, codePattern = "", descriptionPattern = "", unitPrice = null, ivaCode = null)
        val BLANK_FIELD = ExtraField(name = "", valuePattern = "")
    }
}

/** This input with every price reduced to its value, so two inputs that differ only in a price's scale are equal. */
private fun TemplateInput.normalised(): TemplateInput =
    copy(lines = lines.map { it.copy(unitPrice = it.unitPrice?.stripTrailingZeros()) })
