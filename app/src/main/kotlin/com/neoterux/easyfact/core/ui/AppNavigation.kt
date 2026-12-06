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

package com.neoterux.easyfact.core.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.neoterux.easyfact.data.repository.EnvironmentRepository
import com.neoterux.easyfact.feature.billingcutoff.ui.BillingCutoffRoute
import com.neoterux.easyfact.feature.certificate.ui.CertificateRoute
import com.neoterux.easyfact.feature.customers.ui.CustomerDetailRoute
import com.neoterux.easyfact.feature.customers.ui.CustomerDetailTarget
import com.neoterux.easyfact.feature.customers.ui.CustomerFormRoute
import com.neoterux.easyfact.feature.customers.ui.CustomerFormTarget
import com.neoterux.easyfact.feature.customers.ui.CustomersRoute
import com.neoterux.easyfact.feature.invoicing.ui.DocumentRoute
import com.neoterux.easyfact.feature.invoicing.ui.DocumentTarget
import com.neoterux.easyfact.feature.invoicing.ui.ReviewRoute
import com.neoterux.easyfact.feature.invoicing.ui.ReviewTarget
import com.neoterux.easyfact.feature.issuer.ui.IssuerFormRoute
import com.neoterux.easyfact.feature.sequentials.domain.CorrectionMode
import com.neoterux.easyfact.feature.sequentials.ui.CounterConfirmationRoute
import com.neoterux.easyfact.feature.sequentials.ui.SequentialsRoute
import com.neoterux.easyfact.feature.setup.ui.EnvironmentRoute
import com.neoterux.easyfact.feature.setup.ui.SetupHubRoute
import com.neoterux.easyfact.feature.setup.ui.SetupItem
import com.neoterux.easyfact.feature.templates.ui.TemplateEditorRoute
import com.neoterux.easyfact.feature.templates.ui.TemplateEditorTarget
import com.neoterux.easyfact.feature.templates.ui.TemplatesRoute
import com.neoterux.easyfact.feature.worklist.ui.WorklistRoute
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.CounterKey
import com.neoterux.easyfact.shared.environment.EnvironmentLabels
import com.neoterux.easyfact.shared.environment.TestEnvironmentBand
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.Serializable

/** The worklist ("Facturas del mes"), the home screen and the root of the Facturas tab (D-07). */
@Serializable
data object WorklistKey : NavKey

/** The customers list, the root of the Clientes tab. */
@Serializable
data object CustomersKey : NavKey

/** The templates list, the root of the Plantillas tab. */
@Serializable
data object TemplatesKey : NavKey

/** The review of one template's invoice for [yearMonth] (`yyyy-MM`). Ids and a month only (T-05-54). */
@Serializable
data class ReviewKey(val templateId: Long, val yearMonth: String) : NavKey

/** One issued or draft document. */
@Serializable
data class DocumentKey(val documentId: Long) : NavKey

/** One customer and its templates. */
@Serializable
data class CustomerDetailKey(val customerId: Long) : NavKey

/** The customer form; [customerId] is `null` for a new customer. */
@Serializable
data class CustomerFormKey(val customerId: Long?) : NavKey

/**
 * The template editor. A new template carries no ids, one for a customer carries [customerId], an existing one its
 * [templateId], and a copy the id it copies in [copyOfTemplateId]. The editor's steps are its own state.
 */
@Serializable
data class TemplateEditorKey(
    val templateId: Long?,
    val customerId: Long?,
    val copyOfTemplateId: Long?,
) : NavKey

/** The setup hub, titled "Configuración": a pushed screen reached from the settings action of every tab. */
@Serializable
data object SetupHubKey : NavKey

/** The issuer profile form, opened from the Setup hub's issuer row. */
@Serializable
data object IssuerFormKey : NavKey

/** The certificate screen, opened from the Setup hub's certificate row. */
@Serializable
data object CertificateKey : NavKey

/** The sequentials screen, opened from the Setup hub's numbering row. */
@Serializable
data object SequentialsKey : NavKey

/** The environment screen, opened from the Setup hub's environment row (D-25). */
@Serializable
data object EnvironmentKey : NavKey

/** The billing cutoff screen (S9), opened from the Setup hub's Preferencias row (D-02). */
@Serializable
data object BillingCutoffKey : NavKey

/**
 * The destination a tapped hub row opens, or `null` for a row that opens nothing (the phone's clock only informs).
 * Every row is listed, so a new row cannot be added without deciding where it goes.
 */
internal fun hubDestination(item: SetupItem): NavKey? = when (item) {
    SetupItem.ISSUER -> IssuerFormKey
    SetupItem.CERTIFICATE -> CertificateKey
    SetupItem.SEQUENTIALS -> SequentialsKey
    SetupItem.ENVIRONMENT -> EnvironmentKey
    SetupItem.CLOCK -> null
}

/**
 * The counter confirmation screen (SETUP-14, D-23): one destination for both reasons a counter is in doubt, carrying
 * the counter's codes, why it is reviewed ([mode]) and the highest number known for it.
 *
 * The codes are plain strings so the key survives the process being recreated; [toCounterKey] turns them back into
 * the counter's key, or `null` when the environment code is not one the app knows.
 */
@Serializable
data class CounterConfirmationKey(
    val environmentCode: String,
    val documentType: String,
    val establishment: String,
    val emissionPoint: String,
    val mode: CorrectionMode,
    val highestKnown: Long,
) : NavKey {

    /** The counter this destination reviews, or `null` when [environmentCode] is unknown. */
    fun toCounterKey(): CounterKey? = Environment.entries.firstOrNull { it.code == environmentCode }
        ?.let { CounterKey(it, documentType, establishment, emissionPoint) }

    companion object {
        /** The destination that reviews [key] for [mode], given the highest number known for it. */
        fun of(key: CounterKey, mode: CorrectionMode, highestKnown: Long) = CounterConfirmationKey(
            environmentCode = key.environment.code,
            documentType = key.documentType,
            establishment = key.establishment,
            emissionPoint = key.emissionPoint,
            mode = mode,
            highestKnown = highestKnown,
        )
    }
}

/** Holds the active environment for the app shell, which draws the test band above every destination. */
@HiltViewModel
class AppShellViewModel @Inject constructor(
    environmentRepository: EnvironmentRepository,
) : ViewModel() {

    /** The active environment, `null` until the repository has answered. */
    val activeEnvironment: StateFlow<Environment?> = environmentRepository.activeEnvironment
        .map<Environment, Environment?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

/**
 * The navigation shell: the worklist is home, the three tabs keep a back stack each ([TopLevelBackStacks]), and every
 * other destination is pushed on the stack of the tab it was opened from.
 *
 * The test-environment band is drawn here, once, above the navigation display, so every destination of this and
 * later phases shows it while the environment is the test one (D-26).
 *
 * No destination is drawn until the environment is known, so a screen can never appear without the band that
 * belongs above it.
 */
@Composable
fun AppNavigation(viewModel: AppShellViewModel = hiltViewModel()) {
    val environment by viewModel.activeEnvironment.collectAsStateWithLifecycle()
    val stacks = rememberTopLevelBackStacks()
    val activity = LocalActivity.current
    val bandShown = environment?.let { EnvironmentLabels.band(it) } != null

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize()) {
            TestEnvironmentBand(environment)
            if (environment != null) {
                // The band pads for the status bar itself; the destinations below must not pad for it again.
                val contentModifier = if (bandShown) {
                    Modifier.consumeWindowInsets(WindowInsets.statusBars)
                } else {
                    Modifier
                }
                Box(modifier = contentModifier.weight(1f)) {
                    NavDisplay(
                        backStack = stacks.visible(),
                        // Back pops the selected tab; from the root of Facturas nothing is left, so the app is left.
                        onBack = { if (!stacks.pop()) activity?.finish() },
                        entryDecorators = listOf(
                            rememberSaveableStateHolderNavEntryDecorator(),
                            rememberViewModelStoreNavEntryDecorator(),
                        ),
                        entryProvider = entryProvider {
                            entry<WorklistKey> {
                                WorklistRoute(
                                    onOpenReview = { templateId, yearMonth -> stacks.pushSingleTop(ReviewKey(templateId, yearMonth)) },
                                    onOpenDocument = { documentId -> stacks.pushSingleTop(DocumentKey(documentId)) },
                                    onOpenSetup = { stacks.pushSingleTop(SetupHubKey) },
                                    onAddCustomer = { stacks.push(CustomerFormKey(null)) },
                                    onCreateTemplate = { stacks.push(TemplateEditorKey(null, null, null)) },
                                    onSelectTab = stacks::select,
                                )
                            }
                            entry<CustomersKey> {
                                CustomersRoute(
                                    onOpenCustomer = { id -> stacks.push(CustomerDetailKey(id)) },
                                    onAddCustomer = { stacks.push(CustomerFormKey(null)) },
                                    onSelectTab = stacks::select,
                                    onSettings = { stacks.pushSingleTop(SetupHubKey) },
                                )
                            }
                            entry<TemplatesKey> {
                                TemplatesRoute(
                                    onOpenTemplate = { id -> stacks.push(TemplateEditorKey(id, null, null)) },
                                    onCreateTemplate = { stacks.push(TemplateEditorKey(null, null, null)) },
                                    onAddCustomer = { stacks.push(CustomerFormKey(null)) },
                                    onSelectTab = stacks::select,
                                    onSettings = { stacks.pushSingleTop(SetupHubKey) },
                                )
                            }
                            entry<CustomerDetailKey> { key ->
                                CustomerDetailRoute(
                                    target = CustomerDetailTarget(key.customerId),
                                    onAddTemplate = { id -> stacks.push(TemplateEditorKey(null, id, null)) },
                                    onEditCustomer = { id -> stacks.push(CustomerFormKey(id)) },
                                    onOpenTemplate = { id -> stacks.push(TemplateEditorKey(id, null, null)) },
                                    onBack = { stacks.pop() },
                                )
                            }
                            entry<CustomerFormKey> { key ->
                                CustomerFormRoute(
                                    target = CustomerFormTarget(key.customerId),
                                    onDone = { stacks.pop() },
                                    onBack = { stacks.pop() },
                                )
                            }
                            entry<TemplateEditorKey> { key ->
                                TemplateEditorRoute(
                                    target = TemplateEditorTarget(key.templateId, key.customerId, key.copyOfTemplateId),
                                    onClose = { stacks.pop() },
                                    onOpenCopy = { id -> stacks.replaceTop(TemplateEditorKey(null, null, id)) },
                                    onSaved = { id -> stacks.replaceTop(TemplateEditorKey(id, null, null)) },
                                    onAddCustomer = { stacks.push(CustomerFormKey(null)) },
                                )
                            }
                            entry<ReviewKey> { key ->
                                ReviewRoute(
                                    target = ReviewTarget(key.templateId, key.yearMonth),
                                    onOpenDocument = { id -> stacks.replaceTop(DocumentKey(id)) },
                                    onBack = { stacks.pop() },
                                )
                            }
                            entry<DocumentKey> { key ->
                                DocumentRoute(
                                    target = DocumentTarget(key.documentId),
                                    onOpenReview = { templateId, yearMonth -> stacks.push(ReviewKey(templateId, yearMonth)) },
                                    onBack = { stacks.pop() },
                                )
                            }
                            entry<SetupHubKey> {
                                SetupHubRoute(
                                    onOpen = { item -> hubDestination(item)?.let { stacks.push(it) } },
                                    onOpenBillingCutoff = { stacks.push(BillingCutoffKey) },
                                    // Only a counter in discrepancy carries a review; every other row opens its own screen.
                                    onReview = { review ->
                                        stacks.push(CounterConfirmationKey.of(review.key, CorrectionMode.DISCREPANCY, review.highestKnown))
                                    },
                                    onBack = { stacks.pop() },
                                )
                            }
                            entry<IssuerFormKey> { IssuerFormRoute(onDone = { stacks.pop() }) }
                            entry<CertificateKey> { CertificateRoute(onBack = { stacks.pop() }) }
                            entry<SequentialsKey> {
                                SequentialsRoute(
                                    onBack = { stacks.pop() },
                                    onOpenIssuer = { stacks.push(IssuerFormKey) },
                                )
                            }
                            entry<EnvironmentKey> { EnvironmentRoute(onBack = { stacks.pop() }) }
                            entry<BillingCutoffKey> {
                                BillingCutoffRoute(
                                    onDone = { stacks.pop() },
                                    onBack = { stacks.pop() },
                                )
                            }
                            entry<CounterConfirmationKey> { target ->
                                CounterConfirmationRoute(target = target, onBack = { stacks.pop() })
                            }
                        },
                    )
                }
            }
        }
    }
}
