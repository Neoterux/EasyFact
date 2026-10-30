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

package com.neoterux.easyfact.feature.vault.domain

import com.neoterux.easyfact.invoicing.certificate.CertificateError
import java.time.Instant

/**
 * How the stored `.p12` password is protected. The database column holds the enum name.
 *
 * A phone with a secure lock screen offers only [DEVICE_CREDENTIAL]; a phone without one offers [APP_PIN] and
 * [ASK_EACH_TIME] (D-09). [CertificateVault.availableModes] is the single place that decides which.
 */
enum class ProtectionMode {
    /** Sealed under a Keystore key that needs the phone's biometric or lock-screen credential for every use. */
    DEVICE_CREDENTIAL,

    /** Sealed under a key derived from a PIN the user types, then sealed again under a non-auth Keystore key (D-10). */
    APP_PIN,

    /** Nothing is kept: the user types the `.p12` password every time the certificate signs (D-09). */
    ASK_EACH_TIME,
}

/**
 * The secret a user types to release the certificate for one signing. Which variant is needed depends on the
 * stored [ProtectionMode]; [DEVICE_CREDENTIAL][ProtectionMode.DEVICE_CREDENTIAL] needs none, because the device
 * prompt is the secret.
 *
 * The vault never wipes these arrays: the caller owns them. [toString] is fixed text, so a secret cannot reach a
 * log or a diagnostics bundle through string rendering.
 */
sealed interface UnlockSecret {

    /** The app PIN, ASCII digits only. */
    class Pin(val digits: CharArray) : UnlockSecret {
        override fun toString(): String = "UnlockSecret.Pin(redacted)"
    }

    /** The `.p12` password typed for this one use. */
    class Password(val chars: CharArray) : UnlockSecret {
        override fun toString(): String = "UnlockSecret.Password(redacted)"
    }
}

/**
 * What a screen may show about the stored certificate: the holder, the validity window and the identification
 * numbers found in it. Never the alias, the file name or any key material.
 *
 * Every field is identity data, so [toString] is fixed text and these values never reach a log.
 */
class CertificateSummary(
    val holderName: String,
    val notBefore: Instant,
    val notAfter: Instant,
    val rucCandidates: Set<String>,
) {

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CertificateSummary) return false
        return holderName == other.holderName &&
            notBefore == other.notBefore &&
            notAfter == other.notAfter &&
            rucCandidates == other.rucCandidates
    }

    override fun hashCode(): Int {
        var result = holderName.hashCode()
        result = 31 * result + notBefore.hashCode()
        result = 31 * result + notAfter.hashCode()
        result = 31 * result + rucCandidates.hashCode()
        return result
    }

    override fun toString(): String = "CertificateSummary(redacted)"
}

/** Where the vault stands, as the Setup hub and the readiness evaluator read it. */
sealed interface VaultState {

    /** No certificate is stored. */
    data object Empty : VaultState

    /** A certificate is stored and its password can be released with [mode]. */
    class Ready(val summary: CertificateSummary, val mode: ProtectionMode) : VaultState {
        override fun equals(other: Any?): Boolean = other is Ready && summary == other.summary && mode == other.mode

        override fun hashCode(): Int = 31 * summary.hashCode() + mode.hashCode()

        override fun toString(): String = "VaultState.Ready(redacted)"
    }

    /**
     * The certificate file is kept but its password can no longer be released (the phone's security changed,
     * D-12): the user must type the password again. This is a hard failure of the readiness item.
     */
    class NeedsReentry(val summary: CertificateSummary) : VaultState {
        override fun equals(other: Any?): Boolean = other is NeedsReentry && summary == other.summary

        override fun hashCode(): Int = summary.hashCode()

        override fun toString(): String = "VaultState.NeedsReentry(redacted)"
    }
}

/** The step of storing or reading the certificate that failed; it names a stage, never a cause. */
enum class VaultStage { KEY_GENERATION, SEAL, FILE_WRITE, COMMIT, FILE_READ, UNSEAL }

/**
 * Why a vault operation did not complete. Each variant names one reason the caller can act on. No variant carries
 * an exception message, the password, certificate bytes, key material or an identification number, because these
 * values are rendered into the on-device diagnostics log.
 */
sealed interface VaultError {

    /** The file was refused by the certificate checks (wrong password, expired, other RUC, ...). */
    data class Certificate(val error: CertificateError) : VaultError

    /** Nothing is stored. */
    data object NoCertificate : VaultError

    /** The phone has no secure lock screen, so a key that needs the device credential cannot exist. */
    data object NoSecureLockScreen : VaultError

    /** The user dismissed the device prompt. */
    data object AuthenticationCancelled : VaultError

    /** Too many wrong attempts: the platform refuses further prompts for now. */
    data object AuthenticationLockedOut : VaultError

    /** The platform cannot show the prompt at all. */
    data object AuthenticatorUnavailable : VaultError

    /** The auth-bound key was permanently invalidated by a change to the phone's security (D-12). */
    data object KeyInvalidated : VaultError

    /** The certificate is stored but its password must be typed again before it can sign. */
    data object NeedsPasswordReentry : VaultError

    /** Storage or sealing failed at [stage]; whatever was stored before the call is unchanged. */
    data class StorageFailed(val stage: VaultStage) : VaultError

    /** The PIN is not at least the minimum number of ASCII digits. Nothing was stored or counted. */
    data object PinInvalid : VaultError

    /** The PIN was wrong; [attemptsLeft] more wrong ones discard the PIN-sealed copy (D-10). */
    data class WrongPin(val attemptsLeft: Int) : VaultError

    /** Too many recent wrong PINs: no attempt is accepted before [retryAt]. No key was derived. */
    data class PinThrottled(val retryAt: Instant) : VaultError

    /** The last allowed attempt failed: the PIN-sealed copy was discarded and the password must be typed again. */
    data object PinLockedOut : VaultError

    /** The stored protection mode needs a secret ([UnlockSecret.Pin] or [UnlockSecret.Password]) and none fitting was given. */
    data object SecretRequired : VaultError

    /** The requested protection mode is not offered on this phone (D-09). Nothing was stored. */
    data object ModeUnavailable : VaultError
}
