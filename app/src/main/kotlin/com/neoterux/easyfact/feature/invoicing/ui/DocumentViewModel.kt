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

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.data.repository.DocumentRepository
import com.neoterux.easyfact.data.repository.DocumentSummary
import com.neoterux.easyfact.data.repository.DraftRepository
import com.neoterux.easyfact.feature.invoicing.domain.DraftId
import com.neoterux.easyfact.feature.invoicing.domain.OpenDraftError
import com.neoterux.easyfact.feature.worklist.domain.WorklistState
import com.neoterux.easyfact.invoicing.result.Outcome
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.YearMonth
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Which document the screen shows: its row id, as the worklist handed it over (D-13). */
data class DocumentTarget(val documentId: Long)

/**
 * Everything the document screen shows (UI-SPEC S3). [summary] is `null` while [loading], when the document does not
 * exist ([notFound]) and when it could not be read ([loadFailed]). [showDuplicateDialog] is the duplicate guard of
 * D-13; [issueFailed] is the inline failure of a refused "issue another".
 *
 * [toString] is a fixed string: the summary names a customer.
 */
data class DocumentUiState(
    val loading: Boolean = true,
    val summary: DocumentSummary? = null,
    val showDuplicateDialog: Boolean = false,
    val issueFailed: Boolean = false,
    val notFound: Boolean = false,
    val loadFailed: Boolean = false,
) {
    override fun toString(): String = "DocumentUiState(redacted)"
}

/** One-shot navigation requests of the document screen. */
sealed interface DocumentEvent {

    /** A new draft for [templateId] and [yearMonth] (stored `yyyy-MM` text) is ready; open its review. */
    data class OpenReview(val templateId: Long, val yearMonth: String) : DocumentEvent
}

/**
 * State holder of the document screen (UI-SPEC S3, D-13). The screen is read-only except for one action: **Emitir
 * otra factura de este mes** on an authorized document. That action never writes by itself: it opens the duplicate
 * guard, and the only call that requests a second document is the confirmation of that dialog, with the repository's
 * `confirmedSecond` set. Declining writes nothing; a refusal or an exception becomes an inline failure.
 *
 * The primary constructor takes plain functions so a test can drive it; Hilt uses the assisted one.
 */
@HiltViewModel(assistedFactory = DocumentViewModel.Factory::class)
class DocumentViewModel internal constructor(
    private val target: DocumentTarget,
    observeSummary: (documentId: Long) -> Flow<DocumentSummary?>,
    private val openOrCreate: suspend (templateId: Long, month: YearMonth, confirmedSecond: Boolean) ->
    Outcome<DraftId, OpenDraftError>,
    private val logger: Logger,
) : ViewModel() {

    @AssistedInject
    constructor(
        @Assisted target: DocumentTarget,
        documents: DocumentRepository,
        drafts: DraftRepository,
        logger: Logger,
    ) : this(
        target = target,
        observeSummary = documents::observeSummary,
        openOrCreate = drafts::openOrCreate,
        logger = logger,
    )

    /** Creates the state holder for the document a navigation entry carries. */
    @AssistedFactory
    interface Factory {
        fun create(target: DocumentTarget): DocumentViewModel
    }

    private sealed interface Load {
        data object Pending : Load
        data class Done(val summary: DocumentSummary?) : Load
        data object Failed : Load
    }

    private data class Flags(val showDuplicateDialog: Boolean = false, val issueFailed: Boolean = false)

    private val flags = MutableStateFlow(Flags())
    private val eventChannel = Channel<DocumentEvent>(Channel.BUFFERED)

    /** One-shot navigation requests; buffered, so none is lost before the screen starts collecting. */
    val events: Flow<DocumentEvent> = eventChannel.receiveAsFlow()

    private val loaded: Flow<Load> = observeSummary(target.documentId)
        .map<DocumentSummary?, Load> { Load.Done(it) }
        .catch { failure ->
            if (failure is CancellationException) throw failure
            logger.error(TAG, READ_FAILED, failure)
            emit(Load.Failed)
        }

    val uiState: StateFlow<DocumentUiState> =
        combine(loaded, flags) { load, state -> derive(load, state) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, derive(Load.Pending, Flags()))

    private fun derive(load: Load, state: Flags): DocumentUiState = when (load) {
        Load.Pending -> DocumentUiState()
        Load.Failed -> DocumentUiState(loading = false, loadFailed = true)
        is Load.Done -> DocumentUiState(
            loading = false,
            summary = load.summary,
            showDuplicateDialog = state.showDuplicateDialog && load.summary != null,
            issueFailed = state.issueFailed,
            notFound = load.summary == null,
        )
    }

    private fun current(): DocumentUiState = uiState.value

    /** **Emitir otra factura de este mes** was pressed. Only an authorized document offers it; this opens the guard. */
    fun onIssueAnother() {
        if (current().summary?.state != WorklistState.AUTHORIZED) return
        flags.update { it.copy(showDuplicateDialog = true, issueFailed = false) }
    }

    /** The user declined the guard: nothing was written and nothing is. */
    fun onDismissIssue() {
        flags.update { it.copy(showDuplicateDialog = false) }
    }

    /**
     * The user confirmed the guard: the one call that asks for a second document. It does nothing unless the dialog is
     * open on an authorized document, so a stray or repeated call cannot create a draft.
     */
    fun onConfirmIssue() {
        val summary = current().summary ?: return
        if (summary.state != WorklistState.AUTHORIZED || !flags.value.showDuplicateDialog) return
        flags.update { it.copy(showDuplicateDialog = false, issueFailed = false) }
        viewModelScope.launch {
            try {
                when (openOrCreate(summary.templateId, summary.month, true)) {
                    is Outcome.Ok -> eventChannel.trySend(DocumentEvent.OpenReview(summary.templateId, summary.month.toString()))
                    is Outcome.Err -> flags.update { it.copy(issueFailed = true) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
                logger.error(TAG, ISSUE_FAILED, failure)
                flags.update { it.copy(issueFailed = true) }
            }
        }
    }

    private companion object {
        const val TAG = "Document"
        const val READ_FAILED = "document summary read failed"
        const val ISSUE_FAILED = "document issue-another call failed"
    }
}
