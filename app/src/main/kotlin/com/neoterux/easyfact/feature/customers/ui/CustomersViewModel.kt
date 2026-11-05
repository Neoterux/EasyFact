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
import com.neoterux.easyfact.data.repository.CustomerRepository
import com.neoterux.easyfact.data.repository.TemplateRepository
import com.neoterux.easyfact.feature.customers.domain.Customer
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarning
import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarnings
import com.neoterux.easyfact.feature.templates.domain.Template
import dagger.hilt.android.lifecycle.HiltViewModel
import java.text.Collator
import java.util.Locale
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * One customer as a row of the Clientes list (UI-SPEC S4): who it is, how many templates it has and what the SRI
 * flagged. The name and identification are customer data, so [toString] is a fixed string.
 */
data class CustomerRowUi(
    val id: Long,
    val name: String,
    val idType: CustomerIdType,
    val identification: String,
    val templateCount: Int,
    val warnings: List<TaxpayerWarning>,
    val archived: Boolean,
) {
    override fun toString(): String = "CustomerRowUi(redacted)"
}

/**
 * What the Clientes list shows. [consumidorFinal] is the built-in row and always comes first; [active] is every
 * other customer who is not archived, by legal name. Archived customers are hidden (D-21): [archivedCount] says how
 * many exist, and [archived] lists them, last, only while [showArchived] is on.
 */
data class CustomersUiState(
    val loading: Boolean = true,
    val consumidorFinal: CustomerRowUi? = null,
    val active: List<CustomerRowUi> = emptyList(),
    val archived: List<CustomerRowUi> = emptyList(),
    val archivedCount: Int = 0,
    val showArchived: Boolean = false,
    val loadFailed: Boolean = false,
) {
    /**
     * Only consumidor final exists: the list gets its heading and the FAB is the single call to action. Not true
     * while loading or after a failed read, when nothing is known about the directory.
     */
    val isEmpty: Boolean get() = !loading && !loadFailed && active.isEmpty() && archivedCount == 0

    override fun toString(): String = "CustomersUiState(redacted)"
}

/**
 * State holder of the Clientes tab. It joins the customer directory with the templates (for each row's template
 * count) and the taxpayer warnings stored with each customer. A read that fails ends in [CustomersUiState.loadFailed],
 * never an exception; the cause is logged under a constant message.
 *
 * The primary constructor takes the two flows so a test can drive the state without Hilt; the injected constructor
 * binds them to the repositories.
 */
@HiltViewModel
class CustomersViewModel internal constructor(
    customers: Flow<List<Customer>>,
    templates: Flow<List<Template>>,
    private val logger: Logger,
) : ViewModel() {

    @Inject
    constructor(
        customers: CustomerRepository,
        templates: TemplateRepository,
        logger: Logger,
    ) : this(customers.observeAll(), templates.observeAll(), logger)

    private val showArchived = MutableStateFlow(false)

    val uiState: StateFlow<CustomersUiState> = combine(customers, templates, showArchived) { all, owned, shown ->
        build(all, owned, shown)
    }.catch { cause ->
        if (cause is CancellationException) throw cause
        logger.error(TAG, "customer list read failed", cause)
        emit(CustomersUiState(loading = false, loadFailed = true))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), CustomersUiState())

    /** Shows or hides the archived customers at the end of the list. */
    fun onShowArchived(show: Boolean) {
        showArchived.value = show
    }

    private fun build(all: List<Customer>, owned: List<Template>, shown: Boolean): CustomersUiState {
        val counts = owned.groupingBy { it.customerId }.eachCount()
        val collator = Collator.getInstance(SPANISH_ECUADOR)
        val rows = all.map { it.toRow(counts[it.id] ?: 0) }
        val (archivedRows, liveRows) = rows.partition { it.archived }
        val builtIn = all.firstOrNull { it.builtIn }?.id
        val active = liveRows.filter { it.id != builtIn }.sortedWith { a, b -> collator.compare(a.name, b.name) }
        return CustomersUiState(
            loading = false,
            consumidorFinal = liveRows.firstOrNull { it.id == builtIn },
            active = active,
            archived = if (shown) archivedRows.sortedWith { a, b -> collator.compare(a.name, b.name) } else emptyList(),
            archivedCount = archivedRows.size,
            showArchived = shown,
        )
    }

    private fun Customer.toRow(templateCount: Int) = CustomerRowUi(
        id = id,
        name = legalName,
        idType = idType,
        identification = identification,
        templateCount = templateCount,
        warnings = lookup?.let { TaxpayerWarnings.warningsFor(it.status, it.ghostFlag, it.nonexistentFlag) }.orEmpty(),
        archived = archivedFrom != null,
    )

    private companion object {
        const val TAG = "Customers"
        const val STOP_TIMEOUT_MS = 5_000L
        val SPANISH_ECUADOR: Locale = Locale.forLanguageTag("es-EC")
    }
}
