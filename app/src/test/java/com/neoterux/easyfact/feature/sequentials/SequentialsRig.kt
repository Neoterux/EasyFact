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

package com.neoterux.easyfact.feature.sequentials

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.data.repository.EnvironmentRepository
import com.neoterux.easyfact.data.repository.IssuerRepository
import com.neoterux.easyfact.feature.sequentials.domain.ActiveCounter
import com.neoterux.easyfact.feature.sequentials.domain.CounterConsistency
import com.neoterux.easyfact.feature.sequentials.domain.CounterCorrectionUseCase
import com.neoterux.easyfact.feature.sequentials.domain.CounterSetup
import com.neoterux.easyfact.feature.sequentials.ui.SequentialsViewModel
import com.neoterux.easyfact.feature.setup.hubViewModelOver
import com.neoterux.easyfact.feature.setup.readinessOver
import com.neoterux.easyfact.feature.setup.ui.SetupHubViewModel
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.mapping.RimpeLegend
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.CounterKey
import com.neoterux.easyfact.invoicing.setup.IssuerForm
import com.neoterux.easyfact.invoicing.setup.IssuerReadiness
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A real in-memory Room database behind the real repositories and [CounterSetup], and the state holders built on
 * them. Everything is synthetic: the issuer RUC is minted at run time from a placeholder base.
 */
class SequentialsRig {

    val clock: Clock = Clock.fixed(Instant.parse("2026-06-01T12:00:00Z"), ZoneOffset.UTC)
    val database: AppDatabase = inMemoryDatabase()
    val issuers = IssuerRepository(database.issuerProfileDao(), clock)
    val environments = EnvironmentRepository(database.appSettingsDao())
    val setup = CounterSetup(database, clock)
    val activeCounter = ActiveCounter(environments, issuers)
    val consistency = CounterConsistency(database)
    val correction = CounterCorrectionUseCase(database, consistency, clock)

    private val created = mutableListOf<ViewModel>()

    /** The counter a valid issuer with [establishment] and [emissionPoint] selects in the test environment. */
    fun keyOf(establishment: String = "001", emissionPoint: String = "001") =
        CounterKey(Environment.TEST, CounterKey.FACTURA, establishment, emissionPoint)

    /** Saves a valid synthetic issuer with the given codes, as the issuer form would. */
    suspend fun saveIssuer(establishment: String = "001", emissionPoint: String = "001") {
        val form = IssuerForm(
            ruc = SyntheticIdNumbers.privateRuc(11),
            legalName = "Test Emisor S.A.",
            tradeName = null,
            headOfficeAddress = "Av. Siempre Viva 123",
            establishment = establishment,
            emissionPoint = emissionPoint,
            accountingRequired = false,
            specialTaxpayerNumber = null,
            rimpeLegend = RimpeLegend.NONE,
            withholdingAgentNumber = null,
        )
        check(issuers.save(form) is Outcome.Ok) { "the synthetic issuer was refused" }
    }

    fun viewModel(): SequentialsViewModel = SequentialsViewModel(activeCounter, setup).also { created += it }

    /** The setup hub over the real active counter and the real consistency report; the issuer counts as valid. */
    fun hubViewModel(): SetupHubViewModel = hubViewModelOver(
        readinessOver(
            issuerReadiness = flowOf(IssuerReadiness.Valid),
            counter = activeCounter.observe(setup),
            consistency = consistency.report,
            environment = environments.activeEnvironment,
            clock = clock,
        ).snapshot,
    ).also { created += it }

    /** Registers a state holder built by a test so [close] stops its collection before the database is closed. */
    fun <T : ViewModel> track(viewModel: T): T = viewModel.also { created += it }

    /** Stops every state holder's collection before the database it reads is closed. */
    fun close() {
        created.forEach { it.viewModelScope.cancel() }
        database.close()
    }
}

/**
 * Waits on real threads for the first state that satisfies [predicate] and returns it; when none arrives within
 * [timeoutMillis] it returns the latest state instead of throwing, so the assertion that follows fails on the value
 * the state holder actually reached rather than on a timeout.
 */
suspend fun <T> StateFlow<T>.settle(timeoutMillis: Long = 5_000, predicate: (T) -> Boolean): T =
    withContext(Dispatchers.Default) { withTimeoutOrNull(timeoutMillis) { first(predicate) } ?: value }

/** The first value that satisfies [predicate], or `null` when the flow ends or stays silent for [timeoutMillis]. */
suspend fun <T> Flow<T>.settleOrNull(timeoutMillis: Long = 5_000, predicate: (T) -> Boolean): T? =
    withContext(Dispatchers.Default) { withTimeoutOrNull(timeoutMillis) { first(predicate) } }
