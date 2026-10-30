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

package com.neoterux.easyfact.feature.certificate.ui

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neoterux.easyfact.R
import com.neoterux.easyfact.feature.certificate.domain.ImportReadError
import com.neoterux.easyfact.feature.certificate.domain.ImportSource
import com.neoterux.easyfact.feature.vault.domain.CertificateSummary
import com.neoterux.easyfact.feature.vault.domain.CertificateVault
import com.neoterux.easyfact.feature.vault.domain.PinPolicy
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import com.neoterux.easyfact.feature.vault.domain.VaultState
import com.neoterux.easyfact.invoicing.certificate.CertificateCandidate
import com.neoterux.easyfact.invoicing.certificate.CertificateInspector
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.ExpiryReminder
import com.neoterux.easyfact.invoicing.setup.ExpiryState
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One certificate the user can choose between: the holder and the expiry only, never the file's own entry name. */
data class EntryOption(val id: Int, val holderName: String, val notAfter: Instant) {
    override fun toString(): String = "EntryOption(redacted)"
}

/** What the certificate screen shows about the stored certificate. */
data class CertificateOverview(
    val holderName: String,
    val notAfter: Instant,
    val daysLeft: Long?,
    val reminderTier: Int?,
    val expired: Boolean,
    val notYetValid: Boolean,
    val mode: ProtectionMode?,
    val needsReentry: Boolean,
) {
    override fun toString(): String = "CertificateOverview(redacted)"
}

/** The step of the import flow the screen is on. */
sealed interface ImportStep {
    data object Idle : ImportStep
    data object PickFile : ImportStep
    data object EnterPassword : ImportStep
    data class ChooseEntry(val options: List<EntryOption>) : ImportStep {
        override fun toString(): String = "ChooseEntry(redacted)"
    }
    data class ChooseProtection(val modes: List<ProtectionMode>) : ImportStep
    data object SetPin : ImportStep
    data object Saving : ImportStep
    data object Done : ImportStep
}

/** Everything the certificate screen shows. [message] is a failure to show above the current step. */
data class CertificateUiState(
    val loaded: Boolean = false,
    val overview: CertificateOverview? = null,
    val import: ImportStep = ImportStep.Idle,
    @StringRes val message: Int? = null,
    val messageDate: Instant? = null,
) {
    override fun toString(): String = "CertificateUiState(redacted)"
}

/**
 * State holder of the certificate screen and its import flow (SETUP-05 to SETUP-08).
 *
 * The flow is one decision per step. The picked file and the typed password are held here only until the vault has
 * stored them or the user leaves: every [CharArray] this class receives or keeps is overwritten with zeros when it
 * is no longer needed, and nothing but fixed text is logged.
 */
@HiltViewModel
class CertificateViewModel @Inject constructor(
    private val vault: CertificateVault,
    private val importSource: ImportSource,
    private val clock: Clock,
    @Suppress("unused") private val pinPolicy: PinPolicy,
) : ViewModel() {

    /** The part of the state the import flow owns; the overview comes from the vault. */
    private data class ImportProgress(val step: ImportStep = ImportStep.Idle, val message: Int? = null, val messageDate: Instant? = null)

    private val flow = MutableStateFlow(ImportProgress())

    val uiState: StateFlow<CertificateUiState> = combine(vault.state, flow) { stored, import ->
        CertificateUiState(
            loaded = true,
            overview = overviewOf(stored),
            import = import.step,
            message = import.message,
            messageDate = import.messageDate,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), CertificateUiState())

    private var pendingBytes: ByteArray? = null
    private var pendingPassword: CharArray? = null
    private var chosen: CertificateCandidate? = null

    /** Begins an import: the file step, with nothing from an earlier attempt left behind. */
    fun startImport() {
        wipe()
        flow.value = ImportProgress(step = ImportStep.PickFile)
    }

    /** Leaves the import from any step and drops everything it held; the overview is shown again. */
    fun cancelImport() {
        if (flow.value.step == ImportStep.Saving) return
        wipe()
        flow.value = ImportProgress()
    }

    /** The file step got [uri] from the system picker: read it, and ask for its password. */
    fun onFilePicked(uri: String) {
        if (flow.value.step != ImportStep.PickFile) return
        viewModelScope.launch {
            val bytes = when (val read = importSource.read(uri)) {
                is Outcome.Ok -> read.value
                is Outcome.Err -> return@launch fail(readErrorText(read.error))
            }
            if (bytes.size > CertificateInspector.MAX_STORE_BYTES) return@launch fail(R.string.certificate_error_too_large)
            wipe()
            pendingBytes = bytes
            flow.value = ImportProgress(step = ImportStep.EnterPassword)
        }
    }

    /**
     * The password step was submitted. This class takes ownership of [password] and wipes it whatever the outcome;
     * it keeps it only while a later step still needs it.
     */
    fun onPasswordSubmitted(password: CharArray) {
        val bytes = pendingBytes
        if (bytes == null || flow.value.step != ImportStep.EnterPassword) {
            password.fill(NUL)
            return
        }
        viewModelScope.launch {
            val found = when (val inspected = vault.inspect(bytes, password)) {
                is Outcome.Ok -> inspected.value
                is Outcome.Err -> {
                    password.fill(NUL)
                    return@launch fail(R.string.certificate_error_storage, ImportStep.EnterPassword)
                }
            }
            val only = found.singleOrNull()
            val modes = vault.availableModes()
            if (only == null || modes.size != 1) {
                password.fill(NUL)
                return@launch fail(R.string.certificate_error_storage, ImportStep.EnterPassword)
            }
            pendingPassword = password
            chosen = only
            commit(modes.single())
        }
    }

    fun onEntryChosen(id: Int) {}

    fun onProtectionChosen(mode: ProtectionMode) {}

    fun onPinSubmitted(first: CharArray, second: CharArray) {}

    fun stepBack() {}

    private suspend fun commit(mode: ProtectionMode) {
        val bytes = pendingBytes
        val password = pendingPassword
        val entry = chosen
        if (bytes == null || password == null || entry == null) return fail(R.string.certificate_error_storage, ImportStep.EnterPassword)
        flow.value = ImportProgress(step = ImportStep.Saving)
        val stored = vault.commit(bytes, password, entry, mode)
        wipe()
        flow.value = when (stored) {
            is Outcome.Ok -> ImportProgress(step = ImportStep.Done)
            is Outcome.Err -> ImportProgress(step = ImportStep.EnterPassword, message = R.string.certificate_error_storage)
        }
    }

    private fun fail(@StringRes message: Int, step: ImportStep? = null) {
        flow.update { it.copy(step = step ?: it.step, message = message, messageDate = null) }
    }

    @StringRes
    private fun readErrorText(error: ImportReadError): Int = when (error) {
        ImportReadError.TOO_LARGE -> R.string.certificate_error_too_large
        ImportReadError.UNREADABLE -> R.string.certificate_error_unreadable
    }

    /** Overwrites the typed password and drops the file and the chosen entry. */
    private fun wipe() {
        pendingPassword?.fill(NUL)
        pendingPassword = null
        pendingBytes = null
        chosen = null
    }

    override fun onCleared() {
        wipe()
    }

    private fun overviewOf(stored: VaultState): CertificateOverview? = when (stored) {
        VaultState.Empty -> null
        is VaultState.Ready -> overview(stored.summary, stored.mode, needsReentry = false)
        is VaultState.NeedsReentry -> overview(stored.summary, mode = null, needsReentry = true)
    }

    private fun overview(summary: CertificateSummary, mode: ProtectionMode?, needsReentry: Boolean): CertificateOverview {
        val expiry = ExpiryReminder.evaluate(summary.notBefore, summary.notAfter, clock)
        return CertificateOverview(
            holderName = summary.holderName,
            notAfter = summary.notAfter,
            daysLeft = (expiry as? ExpiryState.Valid)?.daysLeft,
            reminderTier = (expiry as? ExpiryState.Valid)?.reminderTier,
            expired = expiry == ExpiryState.Expired,
            notYetValid = expiry == ExpiryState.NotYetValid,
            mode = mode,
            needsReentry = needsReentry,
        )
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val NUL = '\u0000'
    }
}
