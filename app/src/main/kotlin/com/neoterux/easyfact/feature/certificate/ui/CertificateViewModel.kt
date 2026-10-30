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
import com.neoterux.easyfact.feature.certificate.domain.ImportSource
import com.neoterux.easyfact.feature.vault.domain.CertificateVault
import com.neoterux.easyfact.feature.vault.domain.PinPolicy
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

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

/** State holder of the certificate screen and its import flow (SETUP-05 to SETUP-08). */
@HiltViewModel
class CertificateViewModel @Inject constructor(
    private val vault: CertificateVault,
    private val importSource: ImportSource,
    private val clock: Clock,
    private val pinPolicy: PinPolicy,
) : ViewModel() {

    val uiState: StateFlow<CertificateUiState> = MutableStateFlow(CertificateUiState())

    fun startImport() {}

    fun onFilePicked(uri: String) {}

    fun onPasswordSubmitted(password: CharArray) {}
}
