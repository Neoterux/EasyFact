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

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.data.repository.CustomerRepository
import com.neoterux.easyfact.data.repository.TemplateRepository
import com.neoterux.easyfact.feature.customers.domain.Customer
import com.neoterux.easyfact.feature.customers.domain.TaxpayerWarnings
import com.neoterux.easyfact.feature.templates.domain.Template
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import dagger.hilt.android.lifecycle.HiltViewModel
import java.text.Collator
import java.util.Locale
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** Why the Plantillas list has no rows (UI-SPEC S7): each kind leads to one next step. */
enum class TemplatesEmpty {

    /** Nobody can own a template yet: no active customer other than the built-in consumidor final. */
    NO_CUSTOMER,

    /** There are customers to bill but no template of theirs. */
    NO_TEMPLATES,
}

/**
 * One template as a row of the Plantillas list. [flagged] is set when the SRI lookup stored with the customer carries
 * a warning (D-17), so the row can ask the user to check the customer. The name and the customer's name are the user's
 * own data, so [toString] is a fixed string.
 */
data class TemplateRowUi(
    val id: Long,
    val name: String,
    val customerName: String,
    val strategy: TemplateStrategy,
    val lineCount: Int,
    val flagged: Boolean,
) {
    override fun toString(): String = "TemplateRowUi(redacted)"
}

/**
 * What the Plantillas list shows. [rows] are the templates of customers who are not archived (D-21), by name.
 * [emptyKind] is set only when [rows] is empty and the state is known; [loadFailed] means a read failed and nothing
 * is known about the list. [toString] is a fixed string.
 */
data class TemplatesUiState(
    val loading: Boolean = true,
    val rows: List<TemplateRowUi> = emptyList(),
    val emptyKind: TemplatesEmpty? = null,
    val loadFailed: Boolean = false,
) {
    override fun toString(): String = "TemplatesUiState(redacted)"
}

/**
 * State holder of the Plantillas tab (TMPL-01, TMPL-07, D-17, D-21). It joins the templates with the customers: a
 * template whose customer is archived is hidden at once (D-21), and a row is flagged when its customer's stored SRI
 * lookup carries a warning. The empty kind follows the same rule as the worklist, computed from the rows that are
 * visible: no customer other than consumidor final leads to adding a customer, otherwise to creating a template.
 *
 * A read that fails ends in [TemplatesUiState.loadFailed], never an exception; the cause is logged under a constant
 * message. The primary constructor takes the two flows so a test can drive the state without Hilt.
 */
@HiltViewModel
class TemplatesViewModel internal constructor(
    templates: Flow<List<Template>>,
    customers: Flow<List<Customer>>,
    private val logger: Logger,
) : ViewModel() {

    @Inject
    constructor(
        templates: TemplateRepository,
        customers: CustomerRepository,
        logger: Logger,
    ) : this(templates.observeAll(), customers.observeAll(), logger)

    val uiState: StateFlow<TemplatesUiState> = combine(templates, customers) { owned, all -> build(owned, all) }
        .catch { cause ->
            if (cause is CancellationException) throw cause
            logger.error(TAG, "template list read failed", cause)
            emit(TemplatesUiState(loading = false, loadFailed = true))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), TemplatesUiState())

    private fun build(owned: List<Template>, all: List<Customer>): TemplatesUiState {
        val active = all.filter { it.archivedFrom == null }
        val byId = active.associateBy { it.id }
        val collator = Collator.getInstance(SPANISH_ECUADOR)
        val rows = owned
            .mapNotNull { template -> byId[template.customerId]?.let { template to it } }
            .map { (template, customer) ->
                TemplateRowUi(
                    id = template.id,
                    name = template.name,
                    customerName = customer.legalName,
                    strategy = template.strategy,
                    lineCount = template.lines.size,
                    flagged = customer.lookup
                        ?.let { TaxpayerWarnings.warningsFor(it.status, it.ghostFlag, it.nonexistentFlag).isNotEmpty() }
                        ?: false,
                )
            }
            .sortedWith { a, b -> collator.compare(a.name, b.name).takeIf { it != 0 } ?: a.id.compareTo(b.id) }
        return TemplatesUiState(
            loading = false,
            rows = rows,
            emptyKind = when {
                rows.isNotEmpty() -> null
                active.none { !it.builtIn } -> TemplatesEmpty.NO_CUSTOMER
                else -> TemplatesEmpty.NO_TEMPLATES
            },
        )
    }

    private companion object {
        const val TAG = "Templates"
        const val STOP_TIMEOUT_MS = 5_000L
        val SPANISH_ECUADOR: Locale = Locale.forLanguageTag("es-EC")
    }
}
