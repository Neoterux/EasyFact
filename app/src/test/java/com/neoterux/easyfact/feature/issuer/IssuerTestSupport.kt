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

package com.neoterux.easyfact.feature.issuer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.neoterux.easyfact.core.log.LogSink
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.data.repository.IssuerRepository
import com.neoterux.easyfact.feature.issuer.ui.IssuerFormUiState
import com.neoterux.easyfact.feature.issuer.ui.IssuerFormViewModel
import com.neoterux.easyfact.feature.setup.hubViewModelOver
import com.neoterux.easyfact.feature.setup.readinessOver
import com.neoterux.easyfact.feature.setup.ui.SetupHubViewModel
import com.neoterux.easyfact.feature.vault.domain.VaultState
import com.neoterux.easyfact.invoicing.mapping.RimpeLegend
import com.neoterux.easyfact.invoicing.setup.IssuerField
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Waits for [predicate] on real threads and in real time. `runTest` skips virtual time while it is idle, so a
 * `withTimeout` taken inside it would fire before Room's own thread had answered; this one cannot.
 */
suspend fun <T> StateFlow<T>.awaitState(timeoutMillis: Long = 10_000, predicate: (T) -> Boolean): T =
    withContext(Dispatchers.Default) { withTimeout(timeoutMillis) { first(predicate) } }

/** Waits for the first value of [this] that satisfies [predicate], on real threads. */
suspend fun <T> Flow<T>.awaitValue(timeoutMillis: Long = 10_000, predicate: (T) -> Boolean): T =
    withContext(Dispatchers.Default) { withTimeout(timeoutMillis) { first(predicate) } }

/** A real in-memory Room database behind a real [IssuerRepository], and the state holders built on it. */
class IssuerRig {

    val database: AppDatabase = Room.inMemoryDatabaseBuilder<AppDatabase>()
        .setDriver(BundledSQLiteDriver())
        .build()

    val repository = IssuerRepository(database.issuerProfileDao(), Clock.fixed(NOW, ZoneOffset.UTC))

    /** Everything the state holders logged, so a test can prove no identity data reached it. */
    val logged: MutableList<String> = CopyOnWriteArrayList()

    private val sink = LogSink { _, tag, message -> logged.add("$tag $message") }

    private val created = mutableListOf<ViewModel>()

    fun hub(): SetupHubViewModel = hubViewModelOver(
        readinessOver(
            issuerReadiness = repository.observeReadiness(),
            issuerRuc = repository.observeProfile().map { it?.ruc },
        ).snapshot,
    ).also { created += it }

    fun form(vault: Flow<VaultState> = MutableStateFlow<VaultState>(VaultState.Empty)): IssuerFormViewModel =
        IssuerFormViewModel(repository, vault, Logger(sink)).also { created += it }

    /** Stops every state holder's collection before the database it reads is closed. */
    fun close() {
        created.forEach { it.viewModelScope.cancel() }
        database.close()
    }

    companion object {
        val NOW: Instant = Instant.parse("2026-06-01T12:00:00Z")
    }
}

/** Synthetic issuer values; the RUC is minted at run time from a placeholder base. */
object IssuerData {
    val ruc: String = SyntheticIdNumbers.privateRuc(11)
    val otherRuc: String = SyntheticIdNumbers.privateRuc(12)
    const val LEGAL_NAME = "Test Emisor S.A."
    const val ADDRESS = "Av. Siempre Viva 123"
}

/** Types a valid synthetic issuer into the form, as the user would. */
fun IssuerFormViewModel.fillValidIssuer() {
    onFieldChange(IssuerField.RUC, IssuerData.ruc)
    onFieldChange(IssuerField.LEGAL_NAME, IssuerData.LEGAL_NAME)
    onFieldChange(IssuerField.HEAD_OFFICE_ADDRESS, IssuerData.ADDRESS)
    onFieldChange(IssuerField.ESTABLISHMENT, "001")
    onFieldChange(IssuerField.EMISSION_POINT, "001")
    onAccountingChange(false)
    onRimpeChange(RimpeLegend.NONE)
}

/**
 * Taps Guardar and waits until the save has settled. `saving` is set before [IssuerFormViewModel.save] returns,
 * so waiting for it to clear cannot return before the save has begun.
 */
suspend fun IssuerFormViewModel.saveAndSettle(): IssuerFormUiState {
    save()
    return uiState.awaitState { !it.saving }
}
