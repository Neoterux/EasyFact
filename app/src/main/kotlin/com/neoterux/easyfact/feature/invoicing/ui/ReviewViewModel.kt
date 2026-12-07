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
import com.neoterux.easyfact.core.di.ApplicationScope
import com.neoterux.easyfact.core.di.IoDispatcher
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.core.ui.DecimalInput
import com.neoterux.easyfact.data.repository.CustomerRepository
import com.neoterux.easyfact.data.repository.DraftRepository
import com.neoterux.easyfact.data.repository.TemplateRepository
import com.neoterux.easyfact.feature.customers.domain.Customer
import com.neoterux.easyfact.feature.invoicing.domain.CommitError
import com.neoterux.easyfact.feature.invoicing.domain.CommitInvoice
import com.neoterux.easyfact.feature.invoicing.domain.CommitOutcome
import com.neoterux.easyfact.feature.invoicing.domain.DraftId
import com.neoterux.easyfact.feature.invoicing.domain.DraftNumbers
import com.neoterux.easyfact.feature.invoicing.domain.DraftResolver
import com.neoterux.easyfact.feature.invoicing.domain.DraftSnapshot
import com.neoterux.easyfact.feature.invoicing.domain.DraftWriteError
import com.neoterux.easyfact.feature.invoicing.domain.ReviewModel
import com.neoterux.easyfact.feature.invoicing.domain.ReviewNotice
import com.neoterux.easyfact.feature.templates.domain.Template
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.invoicing.result.Outcome
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeParseException
import java.util.Optional
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * State holder of the review screen (ISSUE-02, UI-SPEC S2).
 *
 * It keeps what the user types in memory, so a field never lags behind the keyboard, and hands every change to the
 * draft repository (autosave, D-09). Everything else on the screen is [DraftResolver]'s output over the current draft,
 * template and customer; money is never computed here.
 *
 * **Writes.** Every change is queued under its field with the latest value winning, and one writer at a time drains
 * the queue on the application scope, so leaving the screen cannot cancel a write that is on its way and two writes to
 * one field can never land out of order. A write that fails is kept and tried again with the next change, and is
 * reported as [ReviewUiState.autosaveFailed] until a pass succeeds.
 *
 * **Emitir factura (D-12).** The only way to commit is the injected optional [CommitInvoice]; with none bound the
 * button is [EmitirState.Unavailable]. Even with one, the commit is called only after the queued writes have been
 * stored, because the implementation re-reads the draft and an unsaved edit would otherwise be issued stale. A draft
 * with a typed zero asks for the zero-values confirmation first.
 *
 * **Read failures.** When reading the draft, its template or its customer fails, the source becomes [Source.Failed]:
 * the screen leaves its loading state and shows a blocking notice with a retry button. A failure is not a vanished
 * draft, so it never sends [ReviewEvent.Back]. [onRetryLoad] restarts the read, only from that state and only on a
 * tap (never on a timer). What the user typed, and the queue of writes, are left alone, so a retry shows it again.
 *
 * The primary constructor takes plain flows and functions so a test can drive it; Hilt uses the assisted one.
 */
@HiltViewModel(assistedFactory = ReviewViewModel.Factory::class)
class ReviewViewModel internal constructor(
    private val target: ReviewTarget,
    private val findDraft: suspend (templateId: Long, month: YearMonth) -> DraftId?,
    private val observeDraft: (DraftId) -> Flow<DraftSnapshot?>,
    private val observeTemplate: (templateId: Long) -> Flow<Template?>,
    private val observeCustomer: (customerId: Long) -> Flow<Customer?>,
    private val saveQuantity: suspend (DraftId, Long, BigDecimal?) -> Outcome<Unit, DraftWriteError>,
    private val saveLumpSum: suspend (DraftId, BigDecimal?) -> Outcome<Unit, DraftWriteError>,
    private val discardDraft: suspend (DraftId) -> Outcome<Unit, DraftWriteError>,
    private val commit: (suspend (DraftId) -> Outcome<CommitOutcome, CommitError>)?,
    private val clock: Clock,
    private val appScope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val logger: Logger,
) : ViewModel() {

    @AssistedInject
    constructor(
        @Assisted target: ReviewTarget,
        drafts: DraftRepository,
        templates: TemplateRepository,
        customers: CustomerRepository,
        commit: Optional<CommitInvoice>,
        clock: Clock,
        @ApplicationScope appScope: CoroutineScope,
        @IoDispatcher io: CoroutineDispatcher,
        logger: Logger,
    ) : this(
        target = target,
        findDraft = drafts::findDraft,
        observeDraft = drafts::observe,
        observeTemplate = templates::observe,
        observeCustomer = customers::observe,
        saveQuantity = drafts::setQuantity,
        saveLumpSum = drafts::setLumpSum,
        discardDraft = drafts::discard,
        commit = if (commit.isPresent) commit.get().let { bound -> { draft -> bound.commit(draft) } } else null,
        clock = clock,
        appScope = appScope,
        io = io,
        logger = logger,
    )

    /** Creates the state holder for the draft a navigation entry carries. */
    @AssistedFactory
    interface Factory {
        fun create(target: ReviewTarget): ReviewViewModel
    }

    private sealed interface Source {
        data object Loading : Source
        data object Gone : Source
        data object Failed : Source
        class Ready(val snapshot: DraftSnapshot, val template: Template, val customer: Customer) : Source
    }

    /** The short-lived flags of the screen: notices and dialogs that are not derived from the draft. */
    private data class Flags(
        val autosaveFailed: Boolean = false,
        val discardFailed: Boolean = false,
        val showZeroDialog: Boolean = false,
        val showDiscardDialog: Boolean = false,
        val commitError: CommitError? = null,
        val committing: Boolean = false,
        val discarding: Boolean = false,
    )

    /**
     * `true` from the press of Emitir or of the discard confirmation until the screen is left; a commit or discard
     * that failed clears it. It is the one gate of typing: once either succeeded, navigation follows and the draft is
     * no longer the user's to edit.
     */
    private val Flags.inFlight: Boolean get() = committing || discarding

    /** Which stored value a queued write is for. */
    private sealed interface FieldKey {
        data class Line(val lineId: Long) : FieldKey
        data object LumpSum : FieldKey
    }

    private val source = MutableStateFlow<Source>(Source.Loading)

    // Declared above the init block, which assigns it: a declaration below would be re-initialised to null after init.
    private var observeJob: Job? = null
    private val typedFields = MutableStateFlow<Map<Long, String>>(emptyMap())
    private val typedLumpSum = MutableStateFlow<String?>(null)
    private val flags = MutableStateFlow(Flags())

    @Volatile
    private var draftId: DraftId? = null

    private val eventChannel = Channel<ReviewEvent>(Channel.BUFFERED)

    /** One-shot navigation requests; buffered, so none is lost before the screen starts collecting. */
    val events: Flow<ReviewEvent> = eventChannel.receiveAsFlow()

    val uiState: StateFlow<ReviewUiState> =
        combine(source, typedFields, typedLumpSum, flags) { src, fields, lump, state ->
            derive(src, fields, lump, state)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, derive(Source.Loading, emptyMap(), null, Flags()))

    // --- Typing and autosave -------------------------------------------------------------------------------------

    /** The user typed in the quantity field of template line [lineId]. The text is filtered, shown and queued. */
    fun onQuantityChange(lineId: Long, raw: String) {
        // A commit or a discard is under way (or has succeeded and navigation follows): a keystroke is ignored.
        if (flags.value.inFlight) return
        val model = current().model ?: return
        // A stale screen must not create an input row for a line the template no longer has.
        if (model.strategy != TemplateStrategy.ITEMISED || model.lines.none { it.lineId == lineId }) return
        val text = DecimalInput.filter(raw)
        typedFields.update { it + (lineId to text) }
        flags.update { it.copy(commitError = null) }
        enqueue(FieldKey.Line(lineId), DecimalInput.parse(text))
    }

    /** The user typed the lump-sum total (the amount before IVA). The text is filtered, shown and queued. */
    fun onLumpSumChange(raw: String) {
        if (flags.value.inFlight) return
        val model = current().model ?: return
        if (model.strategy != TemplateStrategy.LUMP_SUM) return
        val text = DecimalInput.filter(raw)
        typedLumpSum.value = text
        flags.update { it.copy(commitError = null) }
        enqueue(FieldKey.LumpSum, DecimalInput.parse(text))
    }

    private val pendingLock = Any()
    private val pending = LinkedHashMap<FieldKey, BigDecimal?>()
    private val writer = Mutex()

    private fun enqueue(key: FieldKey, value: BigDecimal?) {
        synchronized(pendingLock) { pending[key] = value }
        // The application scope, never the view model's: leaving the screen must not cancel a write on its way.
        appScope.launch(io) { flushPending() }
    }

    /**
     * Stores everything queued, one writer at a time. Returns `true` when nothing is left unsaved. A failed value is
     * put back unless a newer one was queued meanwhile, so the next flush tries it again.
     */
    private suspend fun flushPending(): Boolean = writer.withLock { drain() }

    private suspend fun drain(): Boolean {
        val id = draftId ?: return true
        while (true) {
            // A discard waits for the writer, and a screen that has left has nothing to store for: nothing more is
            // stored for a draft that may be about to go away or is gone. A draft left behind when its template or
            // customer vanished is unreachable from this screen, so a value dropped for it is never shown again.
            if (flags.value.discarding || synchronized(navigationLock) { left }) return true
            val batch = synchronized(pendingLock) { pending.entries.map { it.key to it.value }.also { pending.clear() } }
            if (batch.isEmpty()) return true
            var failed = false
            for ((key, value) in batch) {
                if (!store(id, key, value)) {
                    failed = true
                    synchronized(pendingLock) { if (key !in pending) pending[key] = value }
                }
            }
            flags.update { it.copy(autosaveFailed = failed) }
            if (failed) return false
        }
    }

    private suspend fun store(id: DraftId, key: FieldKey, value: BigDecimal?): Boolean =
        try {
            val outcome = when (key) {
                is FieldKey.Line -> saveQuantity(id, key.lineId, value)
                FieldKey.LumpSum -> saveLumpSum(id, value)
            }
            outcome is Outcome.Ok
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            logger.error(TAG, WRITE_FAILED, failure)
            false
        }

    // --- Emitir factura ------------------------------------------------------------------------------------------

    /**
     * **Emitir factura** was pressed. Nothing happens unless it is enabled. A draft with a typed zero opens the
     * zero-values dialog; any other draft is committed.
     */
    fun onIssue() {
        val state = current()
        val model = state.model ?: return
        if (state.emitir != EmitirState.Enabled || state.committing) return
        if (model.notices.any { it is ReviewNotice.ZeroQuantities || it is ReviewNotice.ZeroTotal }) {
            flags.update { it.copy(showZeroDialog = true) }
        } else {
            startCommit()
        }
    }

    /** The user confirmed the zero-values dialog: the only call that commits a draft with a typed zero. */
    fun onConfirmZero() {
        flags.update { it.copy(showZeroDialog = false) }
        if (current().emitir == EmitirState.Enabled) startCommit()
    }

    /** The user closed the zero-values dialog without confirming. */
    fun onDismissZero() {
        flags.update { it.copy(showZeroDialog = false) }
    }

    private fun startCommit() {
        val bound = commit ?: return
        val id = draftId ?: return
        if (!tryBeginBusy()) return
        flags.update { it.copy(committing = true, commitError = null, showZeroDialog = false) }
        appScope.launch(io) {
            var navigateTo: ReviewEvent? = null
            try {
                // The commit re-reads the draft, so every typed value must be stored first (D-10).
                if (flushPending()) {
                    when (val outcome = bound(id)) {
                        is Outcome.Ok -> navigateTo = when (val committed = outcome.value) {
                            is CommitOutcome.Committed -> ReviewEvent.OpenDocument(committed.documentId)
                        }
                        is Outcome.Err -> flags.update { it.copy(commitError = outcome.error) }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
                logger.error(TAG, COMMIT_FAILED, failure)
            } finally {
                // After a success it stays set: the screen is about to be replaced and must not take keystrokes.
                if (navigateTo == null) flags.update { it.copy(committing = false) }
                endBusy(navigateTo)
            }
        }
    }

    // --- Discarding ----------------------------------------------------------------------------------------------

    /** **Descartar borrador** was pressed: ask first. */
    fun onDiscard() {
        flags.update { it.copy(showDiscardDialog = true, discardFailed = false) }
    }

    /** The user kept the draft. */
    fun onDiscardDismissed() {
        flags.update { it.copy(showDiscardDialog = false) }
    }

    /**
     * The user confirmed: the draft is deleted. Typing is gated and the writer stops storing while it runs; the queued
     * values are dropped only once the deletion succeeded, and are stored again if it did not.
     */
    fun onDiscardConfirmed() {
        flags.update { it.copy(showDiscardDialog = false, discardFailed = false) }
        // Unreachable in practice: the discard action is only on screen once a draft has been resolved, and the draft
        // id is set before that. A silent return is therefore not a hidden failure and needs no message.
        val id = draftId ?: return
        if (!tryBeginBusy()) return
        flags.update { it.copy(discarding = true) }
        appScope.launch(io) {
            var navigateTo: ReviewEvent? = null
            var leaving = false
            try {
                val discarded = writer.withLock {
                    val outcome = discardDraft(id)
                    // What the user typed belongs to a draft that is gone; storing it would only fail.
                    if (outcome is Outcome.Ok) synchronized(pendingLock) { pending.clear() }
                    outcome
                }
                if (discarded is Outcome.Ok) {
                    flags.update { it.copy(autosaveFailed = false) }
                    navigateTo = ReviewEvent.Back
                } else {
                    flags.update { it.copy(discardFailed = true) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
                logger.error(TAG, DISCARD_FAILED, failure)
                flags.update { it.copy(discardFailed = true) }
            } finally {
                // After a success it stays set until the screen is left.
                if (navigateTo == null) flags.update { it.copy(discarding = false) }
                leaving = endBusy(navigateTo)
            }
            // The draft stays, so whatever was held back while the discard ran is stored now.
            if (!leaving) flushPending()
        }
    }

    // --- Leaving -------------------------------------------------------------------------------------------------

    private val navigationLock = Any()
    private var busy = false
    private var goneSeen = false
    private var left = false

    /** `true` for the one caller that may run a commit or a discard now; both change what the draft is. */
    private fun tryBeginBusy(): Boolean = synchronized(navigationLock) {
        if (busy || left) false else { busy = true; true }
    }

    /**
     * Ends the commit or discard. [navigateTo] is its own destination, if it succeeded. While one runs, the draft
     * disappearing is expected and is not announced; if it failed after the draft vanished anyway, the screen leaves.
     * Returns `true` when the screen is leaving or has left, so a caller has nothing left to store.
     */
    private fun endBusy(navigateTo: ReviewEvent?): Boolean {
        val send = synchronized(navigationLock) {
            busy = false
            when {
                left -> null
                navigateTo != null -> navigateTo
                goneSeen -> ReviewEvent.Back
                else -> null
            }?.also { left = true }
        }
        send?.let { eventChannel.trySend(it) }
        return send != null || synchronized(navigationLock) { left }
    }

    private fun onDraftGone() {
        val send = synchronized(navigationLock) {
            goneSeen = true
            if (busy || left) false else { left = true; true }
        }
        if (send) eventChannel.trySend(ReviewEvent.Back)
    }

    // --- Observing the draft -------------------------------------------------------------------------------------

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun observeDraftSource() {
        try {
            val month = try {
                YearMonth.parse(target.yearMonth)
            } catch (_: DateTimeParseException) {
                logger.error(TAG, UNREADABLE_MONTH)
                null
            }
            val id = month?.let { withContext(io) { findDraft(target.templateId, it) } }
            if (id == null) {
                source.value = Source.Gone
                onDraftGone()
                return
            }
            draftId = id
            val templateAndCustomer: Flow<Pair<Template, Customer>?> = observeTemplate(target.templateId)
                .flatMapLatest { template ->
                    if (template == null) {
                        flowOf(null)
                    } else {
                        observeCustomer(template.customerId).map { customer -> customer?.let { template to it } }
                    }
                }
            combine(observeDraft(id), templateAndCustomer) { snapshot, pair ->
                if (snapshot == null || pair == null) Source.Gone else Source.Ready(snapshot, pair.first, pair.second)
            }.collect { resolved ->
                source.value = resolved
                if (resolved is Source.Gone) onDraftGone()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            logger.error(TAG, OBSERVE_FAILED, failure)
            // Not onDraftGone(): a read failure is not a vanished draft, and the screen must not leave.
            source.value = Source.Failed
        }
    }

    /**
     * **Cargar la factura de nuevo** was pressed. Restarts the read, and only from the failed state: a tap in any
     * other state, or a second tap before the new read has failed again, does nothing. Typed values are kept (D-09).
     */
    fun onRetryLoad() {
        if (!source.compareAndSet(Source.Failed, Source.Loading)) return
        observeJob?.cancel()
        observeJob = viewModelScope.launch { observeDraftSource() }
    }

    // --- Deriving the state --------------------------------------------------------------------------------------

    private fun current(): ReviewUiState = derive(source.value, typedFields.value, typedLumpSum.value, flags.value)

    private fun derive(src: Source, fields: Map<Long, String>, lump: String?, state: Flags): ReviewUiState {
        val issueDate = LocalDate.now(clock)
        val base = ReviewUiState(
            issueDate = issueDate,
            autosaveFailed = state.autosaveFailed,
            discardFailed = state.discardFailed,
            showZeroDialog = state.showZeroDialog,
            showDiscardDialog = state.showDiscardDialog,
            commitError = state.commitError,
            committing = state.committing,
            discarding = state.discarding,
        )
        return when (src) {
            Source.Loading -> base.copy(emitir = emitirFor(null))
            Source.Gone -> base.copy(loading = false, gone = true, emitir = emitirFor(null))
            Source.Failed -> base.copy(loading = false, loadFailed = true, emitir = emitirFor(null))
            is Source.Ready -> {
                val effective = overlay(src.snapshot, fields, lump)
                val model = DraftResolver.resolve(effective, src.template, src.customer)
                base.copy(
                    loading = false,
                    model = model,
                    fieldText = model.lines.associate { line ->
                        line.lineId to (fields[line.lineId] ?: textOf(src.snapshot.quantities[line.lineId]))
                    },
                    lumpSumText = lump ?: textOf(src.snapshot.lumpSum),
                    emitir = emitirFor(model),
                )
            }
        }
    }

    /**
     * The stored draft with what the user has typed laid over it, so totals follow the keyboard, not the database.
     *
     * A stored value that needs more than two decimals, with nothing typed over it, is left out: the field shows it
     * as flagged text, so the totals and Emitir count it as missing instead of as a number. Nothing is written; the
     * stored value stays until the user types (D-09, D-10).
     */
    private fun overlay(snapshot: DraftSnapshot, fields: Map<Long, String>, lump: String?): DraftSnapshot {
        val quantities = snapshot.quantities
            .filter { (lineId, value) -> lineId in fields || !DecimalInput.isTooPrecise(value) }
            .toMutableMap()
        for ((lineId, text) in fields) {
            val value = DecimalInput.parse(text)
            if (value == null) quantities.remove(lineId) else quantities[lineId] = value
        }
        return snapshot.copy(
            quantities = quantities,
            lumpSum = if (lump == null) {
                snapshot.lumpSum?.takeUnless { DecimalInput.isTooPrecise(it) }
            } else {
                DecimalInput.parse(lump)
            },
        )
    }

    private fun emitirFor(model: ReviewModel?): EmitirState = when {
        commit == null -> EmitirState.Unavailable
        model == null -> EmitirState.Disabled(EmitirBlock.Blocking)
        model.missingInputs > 0 -> EmitirState.Disabled(EmitirBlock.MissingInputs(model.missingInputs))
        model.blocking -> EmitirState.Disabled(EmitirBlock.Blocking)
        else -> EmitirState.Enabled
    }

    /** A stored amount as field text, with the decimal comma the screen's locale writes. */
    private fun textOf(value: BigDecimal?): String =
        value?.let { DraftNumbers.toStored(it).replace('.', ',') }.orEmpty()

    // The collection may start (and finish) inside this constructor on an immediate dispatcher, so every property
    // above must be initialised first: keep this block last.
    init {
        observeJob = viewModelScope.launch { observeDraftSource() }
    }

    private companion object {
        const val TAG = "Review"
        const val WRITE_FAILED = "review draft write failed"
        const val COMMIT_FAILED = "review commit call failed"
        const val DISCARD_FAILED = "review draft discard failed"
        const val OBSERVE_FAILED = "review draft observation failed"
        const val UNREADABLE_MONTH = "review opened for an unreadable month"
    }
}
