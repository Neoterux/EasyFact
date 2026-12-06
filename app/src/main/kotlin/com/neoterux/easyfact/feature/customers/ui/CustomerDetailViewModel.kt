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

package com.neoterux.easyfact.feature.customers.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.data.repository.BillingCutoffRepository
import com.neoterux.easyfact.data.repository.CustomerRepository
import com.neoterux.easyfact.data.repository.TemplateRepository
import com.neoterux.easyfact.feature.customers.domain.ArchiveError
import com.neoterux.easyfact.feature.customers.domain.Customer
import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarning
import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarnings
import com.neoterux.easyfact.feature.templates.domain.Template
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.invoicing.result.Outcome
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import java.text.Collator
import java.time.Instant
import java.time.YearMonth
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The customer a detail screen shows. Only an id, so the navigation key that carries it survives recreation. */
data class CustomerDetailTarget(val customerId: Long)

/** One of the customer's templates as a detail row: its name, its strategy and how many lines it has. */
data class TemplateSummaryUi(val id: Long, val name: String, val strategy: TemplateStrategy, val lineCount: Int) {
    override fun toString(): String = "TemplateSummaryUi(redacted)"
}

/**
 * The two months the archive dialog names: [stays] is the default period in effect now, where the customer is still
 * listed; [leavesFrom] is the period after it, from which the customer stops appearing (D-21). Both are read once
 * from the clock and the cutoff when the dialog is requested.
 */
data class ArchiveDialogUi(val stays: YearMonth, val leavesFrom: YearMonth)

/** A label the data card can carry; absent values never produce a row. */
enum class CustomerDataField { BILLING_EMAIL, EXTRA_EMAILS, ADDRESS, PHONE, NOTES }

/** One read-only label and value pair of the data card. The value is customer data, so [toString] is fixed. */
data class CustomerDataRow(val field: CustomerDataField, val value: String) {
    override fun toString(): String = "CustomerDataRow(redacted)"
}

/**
 * The rows of the data card for [customer]: the billing email, the other emails (one per line), address, phone and
 * notes, in that order. A null or blank value is omitted, never shown as a dash (UI-SPEC S5).
 */
fun customerDataRows(customer: Customer): List<CustomerDataRow> = buildList {
    fun add(field: CustomerDataField, value: String?) {
        val text = value?.trim().orEmpty()
        if (text.isNotEmpty()) add(CustomerDataRow(field, text))
    }
    add(CustomerDataField.BILLING_EMAIL, customer.billingEmail)
    add(CustomerDataField.EXTRA_EMAILS, customer.extraEmails.filter { it.isNotBlank() }.joinToString("\n"))
    add(CustomerDataField.ADDRESS, customer.address)
    add(CustomerDataField.PHONE, customer.phone)
    add(CustomerDataField.NOTES, customer.notes)
}

/**
 * Everything the customer detail (UI-SPEC S5) shows. [warnings] come from the stored SRI lookup and
 * [warningsCheckedAt] is the day it was made (D-18). [unfinished] is how many of the customer's invoices are not
 * authorized: while it is above zero the customer cannot be archived and the screen says why.
 */
data class CustomerDetailUiState(
    val loading: Boolean = true,
    val customer: Customer? = null,
    val warnings: List<TaxpayerWarning> = emptyList(),
    val warningsCheckedAt: Instant? = null,
    val templates: List<TemplateSummaryUi> = emptyList(),
    val unfinished: Int = 0,
    val dialog: ArchiveDialogUi? = null,
    val archiveFailed: Boolean = false,
    val restoreFailed: Boolean = false,
    val loadFailed: Boolean = false,
) {
    val archived: Boolean get() = customer?.archivedFrom != null

    /** The built-in consumidor final has no archive action and no identity edit (D-20, CUST-08). */
    val canArchive: Boolean get() = customer != null && !customer.builtIn && !archived

    /** Whether the customer's type, number and name may change; false for consumidor final. */
    val canEditIdentity: Boolean get() = customer != null && !customer.builtIn

    /** The number of unfinished invoices keeping the customer from being archived, or `null` when nothing does. */
    val archiveBlocked: Int? get() = unfinished.takeIf { canArchive && it > 0 }

    /** Whether Archivar cliente can be tapped: archivable and nothing unfinished. */
    val archiveEnabled: Boolean get() = canArchive && unfinished == 0

    /** A new template can be started for a customer who is not archived. */
    val canAddTemplate: Boolean get() = customer != null && !archived

    val noTemplates: Boolean get() = templates.isEmpty()

    val dataRows: List<CustomerDataRow> get() = customer?.let(::customerDataRows).orEmpty()

    override fun toString(): String = "CustomerDetailUiState(redacted)"
}

/**
 * State holder of one customer's page. It shows the customer with its warnings and templates, knows whether
 * archiving is possible and why not, and runs the archive and restore actions. A failed archive or restore ends in
 * a flag the screen shows above the actions until a retry succeeds; storage exceptions are caught here because
 * [CustomerRepository] types only its refusals. Nothing in this class writes an invoice (CUST-09): archiving only
 * moves the customer's own period.
 *
 * The primary constructor takes plain functions so a test needs no Hilt; the assisted constructor binds them to
 * the repositories.
 */
@HiltViewModel(assistedFactory = CustomerDetailViewModel.Factory::class)
class CustomerDetailViewModel internal constructor(
    private val target: CustomerDetailTarget,
    private val observeCustomer: (Long) -> Flow<Customer?>,
    private val observeTemplates: () -> Flow<List<Template>>,
    private val unfinishedCount: suspend (Long) -> Int,
    private val archiveCustomer: suspend (Long) -> Outcome<YearMonth, ArchiveError>,
    private val unarchiveCustomer: suspend (Long) -> Outcome<Unit, ArchiveError>,
    private val defaultPeriodNow: suspend () -> YearMonth,
    private val logger: Logger,
) : ViewModel() {

    @AssistedInject
    constructor(
        @Assisted target: CustomerDetailTarget,
        customers: CustomerRepository,
        templates: TemplateRepository,
        cutoff: BillingCutoffRepository,
        logger: Logger,
    ) : this(
        target = target,
        observeCustomer = customers::observe,
        observeTemplates = templates::observeAll,
        unfinishedCount = customers::unfinishedCount,
        archiveCustomer = customers::archive,
        unarchiveCustomer = customers::unarchive,
        defaultPeriodNow = cutoff::defaultPeriodNow,
        logger = logger,
    )

    /** Creates the state holder for the customer a navigation entry carries. */
    @AssistedFactory
    interface Factory {
        fun create(target: CustomerDetailTarget): CustomerDetailViewModel
    }

    private val mutableState = MutableStateFlow(CustomerDetailUiState())
    val uiState: StateFlow<CustomerDetailUiState> = mutableState.asStateFlow()

    private var actionJob: Job? = null

    init {
        viewModelScope.launch { readUnfinished() }
        viewModelScope.launch {
            combine(observeCustomer(target.customerId), observeTemplates()) { customer, templates ->
                customer to templates
            }.catch { cause ->
                if (cause is CancellationException) throw cause
                logger.error(TAG, "customer detail read failed", cause)
                mutableState.update { it.copy(loading = false, loadFailed = true) }
            }.collect { (customer, templates) -> show(customer, templates) }
        }
    }

    /**
     * Opens the archive dialog, naming the two months from the clock and the cutoff, but only for a customer that can
     * be archived. The unfinished count is read again first, so work that appeared since the screen opened still
     * keeps the dialog closed.
     */
    fun onArchiveRequested() {
        if (actionJob?.isActive == true) return
        actionJob = viewModelScope.launch {
            readUnfinished()
            if (!mutableState.value.archiveEnabled) return@launch
            try {
                val stays = defaultPeriodNow()
                mutableState.update { it.copy(dialog = ArchiveDialogUi(stays, stays.plusMonths(1))) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
                logger.error(TAG, "archive dialog months unavailable", failure)
                mutableState.update { it.copy(archiveFailed = true) }
            }
        }
    }

    /** Closes the archive dialog without archiving. */
    fun onArchiveDismissed() {
        mutableState.update { it.copy(dialog = null) }
    }

    /** Archives the customer after the dialog was confirmed; a refusal or a failure raises [CustomerDetailUiState.archiveFailed]. */
    fun onArchiveConfirmed() {
        if (actionJob?.isActive == true || mutableState.value.dialog == null) return
        mutableState.update { it.copy(dialog = null) }
        actionJob = viewModelScope.launch {
            try {
                when (val outcome = archiveCustomer(target.customerId)) {
                    is Outcome.Ok -> mutableState.update {
                        it.copy(unfinished = 0, archiveFailed = false, restoreFailed = false)
                    }
                    is Outcome.Err -> {
                        val refusal = outcome.error
                        logger.warn(TAG, "archive refused: ${refusal::class.simpleName}")
                        mutableState.update {
                            it.copy(
                                unfinished = (refusal as? ArchiveError.Unfinished)?.count ?: it.unfinished,
                                archiveFailed = true,
                            )
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
                logger.error(TAG, "customer archive failed", failure)
                mutableState.update { it.copy(archiveFailed = true) }
            }
        }
    }

    /** Makes an archived customer billable again; a refusal or a failure raises [CustomerDetailUiState.restoreFailed]. */
    fun onRestore() {
        if (actionJob?.isActive == true) return
        actionJob = viewModelScope.launch {
            try {
                when (val outcome = unarchiveCustomer(target.customerId)) {
                    is Outcome.Ok -> mutableState.update { it.copy(archiveFailed = false, restoreFailed = false) }
                    is Outcome.Err -> {
                        logger.warn(TAG, "restore refused: ${outcome.error::class.simpleName}")
                        mutableState.update { it.copy(restoreFailed = true) }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
                logger.error(TAG, "customer restore failed", failure)
                mutableState.update { it.copy(restoreFailed = true) }
            }
        }
    }

    /** Reads the unfinished count again each time the screen comes back to the front. */
    fun onResume() {
        viewModelScope.launch { readUnfinished() }
    }

    private suspend fun readUnfinished() {
        try {
            val count = unfinishedCount(target.customerId)
            mutableState.update { it.copy(unfinished = count) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            // The count only enables the button; the repository refuses again inside its own transaction.
            logger.error(TAG, "unfinished count unavailable", failure)
        }
    }

    private fun show(customer: Customer?, templates: List<Template>) {
        if (customer == null) {
            mutableState.update { it.copy(loading = false, customer = null, loadFailed = true) }
            return
        }
        val lookup = customer.lookup
        val collator = Collator.getInstance(SPANISH_ECUADOR)
        val own = templates.filter { it.customerId == customer.id }
            .sortedWith { a, b -> collator.compare(a.name, b.name) }
            .map { TemplateSummaryUi(it.id, it.name, it.strategy, it.lines.size) }
        mutableState.update {
            it.copy(
                loading = false,
                loadFailed = false,
                customer = customer,
                warnings = lookup?.let { l -> TaxpayerWarnings.warningsFor(l.status, l.ghostFlag, l.nonexistentFlag) }.orEmpty(),
                warningsCheckedAt = lookup?.checkedAt,
                templates = own,
            )
        }
    }

    private companion object {
        const val TAG = "CustomerDetail"
        val SPANISH_ECUADOR: Locale = Locale.forLanguageTag("es-EC")
    }
}
