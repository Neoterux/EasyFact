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

import com.neoterux.easyfact.feature.templates.domain.EditorModel
import com.neoterux.easyfact.feature.templates.domain.TemplateFieldError
import com.neoterux.easyfact.feature.templates.domain.TemplatePreviewResult
import java.time.YearMonth

/**
 * Which template the editor opens on. [templateId] is a saved template to edit; [copyOfTemplateId] is a template to
 * start a copy of (D-27); with neither, the editor starts a new template, for [customerId] when the editor was
 * opened from a customer (UI-SPEC S8.1). Plain ids only, so the destination that carries it survives the process
 * being recreated.
 */
data class TemplateEditorTarget(val templateId: Long?, val customerId: Long?, val copyOfTemplateId: Long?)

/**
 * The target the editor must be reachable by once its template was stored as [savedId]. A new template or a copy
 * carries no id, so a navigation key left as it was would rebuild a fresh unsaved template after the process was
 * recreated and a second save would insert a duplicate; the stored template's id is what survives. A target that
 * already names a template stays as it is.
 */
internal fun TemplateEditorTarget.afterSave(savedId: Long): TemplateEditorTarget =
    if (templateId == null) TemplateEditorTarget(templateId = savedId, customerId = null, copyOfTemplateId = null) else this

/**
 * One row of the customer step: an active customer, consumidor final included. [toString] is a fixed string: both
 * fields are customer data.
 */
data class CustomerChoice(val id: Long, val legalName: String, val identification: String, val builtIn: Boolean) {
    override fun toString(): String = "CustomerChoice(redacted)"
}

/**
 * Why a save or a duplicate did not happen. It fills the editor's failure slot, a blocking notice above the primary
 * button, and nothing the user typed is lost (UI-SPEC S8.0). The screen words each value.
 */
enum class EditorFailure {

    /** The template could not be stored; try again. */
    SaveFailed,

    /** The template could not be copied; try again. */
    DuplicateFailed,

    /** The repository refused a strategy change on a saved template. */
    StrategyLocked,

    /** The repository refused a customer change once a document exists. */
    CustomerLocked,

    /** The chosen customer no longer exists or is archived; choose another. */
    CustomerNotAvailable,
}

/**
 * Everything the template editor shows (UI-SPEC S8).
 *
 * - [model] is the whole step model; `null` while [loading] and when [loadFailed].
 * - [customers] are the active customers the customer step lists; [customerName] is the name of the customer the
 *   open step has chosen, archived or not, so the overview can still name a customer who has since been archived.
 * - [previewMonth] is the preview step's own month, starting on the worklist's default period and with no forward
 *   limit (D-26); [preview] resolves the template being edited for it, or is `null` while nothing is loaded.
 * - [priceText] and [creditDaysText] are what the open price and credit fields show, exactly as filtered: a typed
 *   `40,` must keep its comma, which a number cannot hold.
 * - [fieldErrors] are the typed faults of the last refused save, cleared by the next edit.
 * - [failure] is the failure slot; it stays until a save succeeds or the user leaves.
 *
 * [toString] is a fixed string: the state holds the user's patterns and a customer's name.
 */
data class TemplateEditorUiState(
    val previewMonth: YearMonth,
    val loading: Boolean = true,
    val loadFailed: Boolean = false,
    val model: EditorModel? = null,
    val customers: List<CustomerChoice> = emptyList(),
    val customerName: String? = null,
    val preview: TemplatePreviewResult? = null,
    val priceText: String = "",
    val creditDaysText: String = "",
    val fieldErrors: List<TemplateFieldError> = emptyList(),
    val saving: Boolean = false,
    val failure: EditorFailure? = null,
    val showDiscardDialog: Boolean = false,
) {
    override fun toString(): String = "TemplateEditorUiState(redacted)"
}

/** A one-shot thing the editor tells its screen. */
sealed interface TemplateEditorEvent {

    /** The template was stored under [id] and the editor now shows the saved copy. */
    data class Saved(val id: Long) : TemplateEditorEvent

    /** The editor should be replaced by one opened on a copy of template [templateId] (D-27). */
    data class OpenCopy(val templateId: Long) : TemplateEditorEvent

    /** Leave the editor: nothing is unsaved, or the user confirmed discarding. */
    data object Close : TemplateEditorEvent
}
