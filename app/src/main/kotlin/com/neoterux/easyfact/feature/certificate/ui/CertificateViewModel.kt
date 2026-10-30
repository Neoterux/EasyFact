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
import com.neoterux.easyfact.feature.vault.domain.AppPinProtection
import com.neoterux.easyfact.feature.vault.domain.CertificateSummary
import com.neoterux.easyfact.feature.vault.domain.CertificateVault
import com.neoterux.easyfact.feature.vault.domain.PinPolicy
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import com.neoterux.easyfact.feature.vault.domain.UnlockSecret
import com.neoterux.easyfact.feature.vault.domain.VaultError
import com.neoterux.easyfact.feature.vault.domain.VaultState
import com.neoterux.easyfact.invoicing.certificate.CertificateCandidate
import com.neoterux.easyfact.invoicing.certificate.CertificateError
import com.neoterux.easyfact.invoicing.certificate.CertificateInspector
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.ExpiryReminder
import com.neoterux.easyfact.invoicing.setup.ExpiryState
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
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

/** What the flow on screen is for: a first import, a renewal that replaces the stored certificate, or typing the password again. */
enum class FlowPurpose { IMPORT, RENEW, REENTER }

/** Why the secret entry dialog is open: to check access, or to move the certificate to the phone's screen lock. */
enum class SecretPurpose { CHECK, UPGRADE }

/**
 * What the user is told about the last access check or lifecycle action. Typed, so the screen can say how many
 * attempts are left or how long to wait without the view model formatting Spanish.
 */
sealed interface AccessMessage {
    /** It worked; [id] is the sentence to show. */
    data class Success(@StringRes val id: Int = R.string.certificate_check_ok) : AccessMessage

    /** A plain failure sentence; [date] is the date it names, when it names one. */
    data class Text(@StringRes val id: Int, val date: Instant? = null) : AccessMessage

    /** The PIN was wrong and [attemptsLeft] more wrong ones discard the PIN-sealed copy. */
    data class WrongPin(val attemptsLeft: Int) : AccessMessage

    /** Too many recent wrong PINs: wait about [minutes] minutes (never fewer than one). */
    data class Throttled(val minutes: Int) : AccessMessage
}

/**
 * Everything the certificate screen shows. [message] is a failure to show above the current import step; [access] is
 * the result of the last access check or lifecycle action; [secretRequest] is the protection whose secret the
 * entry dialog is asking for (with [secretError] shown inside it).
 */
data class CertificateUiState(
    val loaded: Boolean = false,
    val overview: CertificateOverview? = null,
    val import: ImportStep = ImportStep.Idle,
    @StringRes val message: Int? = null,
    val messageDate: Instant? = null,
    val purpose: FlowPurpose = FlowPurpose.IMPORT,
    val checking: Boolean = false,
    val access: AccessMessage? = null,
    val secretRequest: ProtectionMode? = null,
    val secretPurpose: SecretPurpose = SecretPurpose.CHECK,
    val secretError: AccessMessage? = null,
    val confirmingRemove: Boolean = false,
    val canUpgrade: Boolean = false,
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
    private val pinPolicy: PinPolicy,
) : ViewModel() {

    /** The part of the state the import flow owns; the overview comes from the vault. */
    private data class ImportProgress(
        val step: ImportStep = ImportStep.Idle,
        val message: Int? = null,
        val messageDate: Instant? = null,
        val purpose: FlowPurpose = FlowPurpose.IMPORT,
    )

    private val flow = MutableStateFlow(ImportProgress())

    /** The part of the state the access check and the lifecycle actions own, apart from the import flow. */
    private data class AccessProgress(
        val checking: Boolean = false,
        val result: AccessMessage? = null,
        val secretRequest: ProtectionMode? = null,
        val secretPurpose: SecretPurpose = SecretPurpose.CHECK,
        val secretError: AccessMessage? = null,
        val confirmingRemove: Boolean = false,
    )

    private val accessFlow = MutableStateFlow(AccessProgress())

    /** Whether the move to the screen lock is worth offering; the phone's lock screen changes without the vault row changing. */
    private val upgradeFlow = MutableStateFlow(false)

    /** Counts the times the screen came back to the front, so the days left are counted again from the clock. */
    private val resumes = MutableStateFlow(0)

    val uiState: StateFlow<CertificateUiState> = combine(vault.state, flow, accessFlow, upgradeFlow, resumes) { stored, import, access, upgrade, _ ->
        CertificateUiState(
            loaded = true,
            overview = overviewOf(stored),
            import = import.step,
            message = import.message,
            messageDate = import.messageDate,
            purpose = import.purpose,
            checking = access.checking,
            access = access.result,
            secretRequest = access.secretRequest,
            secretPurpose = access.secretPurpose,
            secretError = access.secretError,
            confirmingRemove = access.confirmingRemove,
            canUpgrade = upgrade,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), CertificateUiState())

    init {
        viewModelScope.launch { vault.state.collect { refreshUpgrade() } }
    }

    private var pendingBytes: ByteArray? = null
    private var pendingPassword: CharArray? = null
    private var candidates: List<CertificateCandidate> = emptyList()
    private var chosen: CertificateCandidate? = null
    private var offeredModes: List<ProtectionMode> = emptyList()

    /**
     * Checks that the stored certificate can be unlocked, then discards the identity (SETUP-08). [secret] is the PIN or
     * the password the stored protection needs; with none, a PIN or password protection opens the entry dialog.
     */
    fun checkAccess(secret: UnlockSecret? = null) {
        if (accessFlow.value.checking) {
            wipeSecret(secret)
            return
        }
        viewModelScope.launch { runAccessCheck(secret) }
    }

    /**
     * The entry dialog was submitted with the PIN or password typed in it. This class takes ownership of [chars], which
     * the stored protection decides how to read, and overwrites it whatever the outcome.
     */
    fun submitSecret(chars: CharArray) {
        val secret = when (accessFlow.value.secretRequest) {
            ProtectionMode.APP_PIN -> UnlockSecret.Pin(chars)
            ProtectionMode.ASK_EACH_TIME -> UnlockSecret.Password(chars)
            ProtectionMode.DEVICE_CREDENTIAL, null -> {
                chars.fill(NUL)
                return
            }
        }
        when (accessFlow.value.secretPurpose) {
            SecretPurpose.CHECK -> checkAccess(secret)
            SecretPurpose.UPGRADE -> upgradeToScreenLock(secret)
        }
    }

    /** Begins a renewal: the import steps, with the stored certificate kept until the new one is stored (D-17). */
    fun renew() = begin(FlowPurpose.RENEW, ImportStep.PickFile)

    /** Asks for confirmation before the certificate is removed (D-18); nothing is removed yet. */
    fun requestRemove() {
        accessFlow.update { if (it.checking) it else it.copy(confirmingRemove = true, result = null) }
    }

    /** The user kept the certificate: the confirmation closes. */
    fun cancelRemove() {
        accessFlow.update { it.copy(confirmingRemove = false) }
    }

    /** The user confirmed: deletes the certificate, its sealed password and its keys; issuer data and numbering stay. */
    fun confirmRemove() {
        if (!accessFlow.value.confirmingRemove || accessFlow.value.checking) return
        viewModelScope.launch {
            accessFlow.update { it.copy(confirmingRemove = false, checking = true, result = null) }
            when (val removed = vault.remove()) {
                is Outcome.Ok -> accessFlow.update { it.copy(checking = false) }
                is Outcome.Err -> accessFlow.update { it.copy(checking = false, result = accessMessageOf(removed.error)) }
            }
        }
    }

    /**
     * Moves the certificate to the phone's screen lock (D-11). With no [secret] it opens the entry dialog for the
     * current PIN or password; with one it switches. This class owns [secret] and wipes it.
     */
    fun upgradeToScreenLock(secret: UnlockSecret? = null) {
        if (accessFlow.value.checking) {
            wipeSecret(secret)
            return
        }
        viewModelScope.launch { runUpgrade(secret) }
    }

    private suspend fun runUpgrade(secret: UnlockSecret?) {
        try {
            if (secret == null) {
                val mode = (vault.state.first() as? VaultState.Ready)?.mode
                accessFlow.update {
                    if (mode == ProtectionMode.APP_PIN || mode == ProtectionMode.ASK_EACH_TIME) {
                        it.copy(secretRequest = mode, secretPurpose = SecretPurpose.UPGRADE, secretError = null, result = null)
                    } else {
                        it.copy(result = AccessMessage.Text(R.string.certificate_error_mode_unavailable))
                    }
                }
                return
            }
            accessFlow.update { it.copy(checking = true, result = null, secretError = null) }
            val outcome = try {
                vault.switchToDeviceCredential(secret)
            } finally {
                wipeSecret(secret)
            }
            when (outcome) {
                is Outcome.Ok -> {
                    accessFlow.update {
                        it.copy(
                            checking = false,
                            result = AccessMessage.Success(R.string.certificate_upgrade_done),
                            secretRequest = null,
                            secretError = null,
                        )
                    }
                    refreshUpgrade()
                }
                is Outcome.Err -> failAccess(outcome.error)
            }
        } finally {
            wipeSecret(secret)
        }
    }

    /** Begins typing the password again after the phone's security changed or the PIN copy was discarded (D-12). */
    fun startReentry() = begin(FlowPurpose.REENTER, ImportStep.EnterPassword)

    /**
     * Stores the password typed again under [mode] for the certificate already stored (D-12). This class owns
     * [password] and [pin] and wipes them.
     */
    fun reenterPassword(password: CharArray, mode: ProtectionMode, pin: CharArray? = null) {
        viewModelScope.launch { runReentry(password, mode, pin) }
    }

    /** Stores the typed [password] again under [mode]; [password] and [pin] are overwritten whatever the outcome. */
    private suspend fun runReentry(password: CharArray, mode: ProtectionMode, pin: CharArray?) {
        flow.value = ImportProgress(step = ImportStep.Saving, purpose = FlowPurpose.REENTER)
        val result = try {
            vault.reenterPassword(password, mode, pin)
        } finally {
            password.fill(NUL)
            pin?.fill(NUL)
        }
        flow.value = when (result) {
            is Outcome.Ok -> progress(step = ImportStep.Done)
            // The file is kept and the password was wiped: the user types it again.
            is Outcome.Err -> progress(
                step = ImportStep.EnterPassword,
                message = vaultErrorText(result.error),
                messageDate = certificateErrorDate(result.error),
            )
        }
    }

    /** The password typed in the re-entry flow: keep it while the protection is chosen, then store it. */
    private fun submitReentryPassword(password: CharArray) {
        if (flow.value.step != ImportStep.EnterPassword) {
            password.fill(NUL)
            return
        }
        pendingPassword?.fill(NUL)
        pendingPassword = password
        viewModelScope.launch {
            val modes = vault.availableModes()
            offeredModes = modes
            if (modes.size == 1) {
                reentryCommit(modes.single(), pin = null)
            } else {
                flow.value = progress(step = ImportStep.ChooseProtection(modes))
            }
        }
    }

    private suspend fun reentryCommit(mode: ProtectionMode, pin: CharArray?) {
        val password = pendingPassword
        pendingPassword = null
        if (password == null) {
            pin?.fill(NUL)
            return fail(R.string.certificate_error_storage, ImportStep.EnterPassword)
        }
        runReentry(password, mode, pin)
    }

    /** The screen came back to the front: look for a lost key, and read the date and the phone's lock screen again. */
    fun onResume() {
        viewModelScope.launch {
            vault.refreshKeyHealth()
            refreshUpgrade()
            resumes.update { it + 1 }
        }
    }

    private suspend fun refreshUpgrade() {
        upgradeFlow.value = vault.canUpgradeToDeviceCredential()
    }

    /** Closes the secret entry dialog without checking anything. */
    fun cancelSecretEntry() {
        accessFlow.update { if (it.checking) it else it.copy(secretRequest = null, secretError = null) }
    }

    /**
     * The stored protection decides what the check needs. A PIN or password protection with no [secret] opens the
     * entry dialog and unlocks nothing; every other case unlocks, discards the identity and reports. This class owns
     * [secret] and overwrites it before the result is published, whatever the outcome.
     */
    private suspend fun runAccessCheck(secret: UnlockSecret?) {
        try {
            val mode = (vault.state.first() as? VaultState.Ready)?.mode
            if (secret == null && (mode == ProtectionMode.APP_PIN || mode == ProtectionMode.ASK_EACH_TIME)) {
                accessFlow.update { it.copy(secretRequest = mode, secretPurpose = SecretPurpose.CHECK, secretError = null, result = null) }
                return
            }
            accessFlow.update { it.copy(checking = true, result = null, secretError = null) }
            val outcome = try {
                vault.unlockForSigning(secret)
            } finally {
                wipeSecret(secret)
            }
            when (outcome) {
                // The identity is dropped unread: the check only proves that the certificate opens.
                is Outcome.Ok -> accessFlow.update {
                    it.copy(checking = false, result = AccessMessage.Success(), secretRequest = null, secretError = null)
                }
                is Outcome.Err -> failAccess(outcome.error)
            }
        } finally {
            wipeSecret(secret)
        }
    }

    /**
     * A wrong secret, a throttled PIN and a too-short PIN keep the dialog open with the reason inside it; every other
     * failure closes the dialog and is shown on the screen.
     */
    private fun failAccess(error: VaultError) {
        val message = accessMessageOf(error)
        val staysInDialog = when (error) {
            is VaultError.WrongPin, is VaultError.PinThrottled, VaultError.PinInvalid, VaultError.SecretRequired -> true
            is VaultError.Certificate -> error.error == CertificateError.WrongPassword
            else -> false
        }
        accessFlow.update { current ->
            if (current.secretRequest != null && staysInDialog) {
                current.copy(checking = false, secretError = message)
            } else {
                current.copy(checking = false, result = message, secretRequest = null, secretError = null)
            }
        }
    }

    private fun accessMessageOf(error: VaultError): AccessMessage = when (error) {
        is VaultError.WrongPin -> AccessMessage.WrongPin(error.attemptsLeft)
        is VaultError.PinThrottled -> AccessMessage.Throttled(minutesUntil(error.retryAt))
        else -> AccessMessage.Text(vaultErrorText(error), certificateErrorDate(error))
    }

    /** Whole minutes to wait until [retryAt], rounded up and never fewer than one: a 30 second delay reads as one minute. */
    private fun minutesUntil(retryAt: Instant): Int {
        val seconds = Duration.between(clock.instant(), retryAt).seconds
        return ((seconds + SECONDS_PER_MINUTE - 1) / SECONDS_PER_MINUTE).coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
    }

    private fun wipeSecret(secret: UnlockSecret?) {
        when (secret) {
            is UnlockSecret.Pin -> secret.digits.fill(NUL)
            is UnlockSecret.Password -> secret.chars.fill(NUL)
            null -> Unit
        }
    }

    /** Begins an import: the file step, with nothing from an earlier attempt left behind. */
    fun startImport() = begin(FlowPurpose.IMPORT, ImportStep.PickFile)

    /** Starts [purpose]'s flow at [step], forgetting what an earlier flow held and the result it left on screen. */
    private fun begin(purpose: FlowPurpose, step: ImportStep) {
        wipe()
        accessFlow.update { it.copy(result = null) }
        flow.value = ImportProgress(step = step, purpose = purpose)
    }

    /** The flow's progress at [step], for the purpose the flow already has. */
    private fun progress(step: ImportStep, message: Int? = null, messageDate: Instant? = null): ImportProgress =
        ImportProgress(step = step, message = message, messageDate = messageDate, purpose = flow.value.purpose)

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
            flow.value = progress(step = ImportStep.EnterPassword)
        }
    }

    /**
     * The password step was submitted. This class takes ownership of [password] and wipes it whatever the outcome;
     * it keeps it only while a later step still needs it.
     */
    fun onPasswordSubmitted(password: CharArray) {
        if (flow.value.purpose == FlowPurpose.REENTER) return submitReentryPassword(password)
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
                    return@launch fail(inspected.error, ImportStep.EnterPassword)
                }
            }
            if (found.isEmpty()) {
                password.fill(NUL)
                return@launch fail(R.string.certificate_error_no_usable_key, ImportStep.EnterPassword)
            }
            pendingPassword = password
            candidates = found
            if (found.size == 1) {
                chosen = found.single()
                chooseProtection()
            } else {
                flow.value = progress(step = ImportStep.ChooseEntry(entryOptions()))
            }
        }
    }

    /** The user chose the entry listed as [id]. Only the options the last list carried are accepted. */
    fun onEntryChosen(id: Int) {
        if (flow.value.step !is ImportStep.ChooseEntry) return
        chosen = candidates.getOrNull(id) ?: return
        viewModelScope.launch { chooseProtection() }
    }

    /** The user chose [mode]. The app PIN asks for the PIN next; the other modes store at once. */
    fun onProtectionChosen(mode: ProtectionMode) {
        if (flow.value.step !is ImportStep.ChooseProtection || mode !in offeredModes) return
        if (mode == ProtectionMode.APP_PIN) {
            flow.value = progress(step = ImportStep.SetPin)
        } else if (flow.value.purpose == FlowPurpose.REENTER) {
            viewModelScope.launch { reentryCommit(mode, pin = null) }
        } else {
            viewModelScope.launch { commit(mode, pin = null) }
        }
    }

    /**
     * The PIN step was submitted with the PIN typed twice. This class takes ownership of both arrays and wipes them
     * whatever the outcome. A PIN that is too short is reported before a mismatch.
     */
    fun onPinSubmitted(first: CharArray, second: CharArray) {
        val inStep = flow.value.step == ImportStep.SetPin
        val refusal = when {
            !inStep -> null
            !AppPinProtection.validate(first, pinPolicy) -> R.string.certificate_error_pin_too_short
            !first.contentEquals(second) -> R.string.certificate_error_pin_mismatch
            else -> null
        }
        second.fill(NUL)
        if (!inStep || refusal != null) {
            first.fill(NUL)
            if (refusal != null) fail(refusal)
            return
        }
        viewModelScope.launch {
            if (flow.value.purpose == FlowPurpose.REENTER) reentryCommit(ProtectionMode.APP_PIN, first) else commit(ProtectionMode.APP_PIN, first)
        }
    }

    /**
     * One step back, never forward and never storing: the file step returns to the overview, the password step to the
     * file step, and later steps to the step before them. What a step left behind is wiped when it is left.
     */
    fun stepBack() {
        when (flow.value.step) {
            ImportStep.Idle, ImportStep.Saving -> Unit
            ImportStep.Done, ImportStep.PickFile -> cancelImport()
            ImportStep.EnterPassword ->
                if (flow.value.purpose == FlowPurpose.REENTER) {
                    cancelImport()
                } else {
                    wipe()
                    flow.value = progress(step = ImportStep.PickFile)
                }
            is ImportStep.ChooseEntry -> backToPassword()
            is ImportStep.ChooseProtection ->
                if (candidates.size > 1) {
                    chosen = null
                    flow.value = progress(step = ImportStep.ChooseEntry(entryOptions()))
                } else {
                    backToPassword()
                }
            ImportStep.SetPin -> flow.value = progress(step = ImportStep.ChooseProtection(offeredModes))
        }
    }

    /** Drops the typed password and the candidates, keeps the file, and asks for the password again. */
    private fun backToPassword() {
        pendingPassword?.fill(NUL)
        pendingPassword = null
        candidates = emptyList()
        chosen = null
        flow.value = progress(step = ImportStep.EnterPassword)
    }

    /** With one protection the phone offers, store at once; with several, ask which (D-09). */
    private suspend fun chooseProtection() {
        val modes = vault.availableModes()
        offeredModes = modes
        if (modes.size == 1) {
            commit(modes.single(), pin = null)
        } else {
            flow.value = progress(step = ImportStep.ChooseProtection(modes))
        }
    }

    private fun entryOptions(): List<EntryOption> =
        candidates.mapIndexed { index, entry -> EntryOption(index, entry.holderName, entry.notAfter) }

    /** Stores the chosen entry under [mode]. [pin] is owned by this call and wiped afterwards, as is the password. */
    private suspend fun commit(mode: ProtectionMode, pin: CharArray?) {
        val bytes = pendingBytes
        val password = pendingPassword
        val entry = chosen
        if (bytes == null || password == null || entry == null) {
            pin?.fill(NUL)
            return fail(R.string.certificate_error_storage, ImportStep.EnterPassword)
        }
        flow.value = progress(step = ImportStep.Saving)
        val stored = try {
            vault.commit(bytes, password, entry, mode, pin)
        } finally {
            pin?.fill(NUL)
        }
        pendingPassword?.fill(NUL)
        pendingPassword = null
        chosen = null
        candidates = emptyList()
        flow.value = when (stored) {
            is Outcome.Ok -> {
                pendingBytes = null
                progress(step = ImportStep.Done)
            }
            // The file stays for another try; the password was wiped, so the user types it again.
            is Outcome.Err -> progress(
                step = ImportStep.EnterPassword,
                message = vaultErrorText(stored.error),
                messageDate = certificateErrorDate(stored.error),
            )
        }
    }

    private fun fail(error: VaultError, step: ImportStep) {
        flow.value = progress(step = step, message = vaultErrorText(error), messageDate = certificateErrorDate(error))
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
        candidates = emptyList()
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
        const val SECONDS_PER_MINUTE = 60L
    }
}
