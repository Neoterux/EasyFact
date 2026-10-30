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
 * Only the device-credential mode exists so far: the app-PIN and ask-every-time modes for phones without a
 * secure lock screen (D-09, D-10) are added by a later plan, together with the code that handles them.
 */
enum class ProtectionMode {
    /** Sealed under a Keystore key that needs the phone's biometric or lock-screen credential for every use. */
    DEVICE_CREDENTIAL,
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
}
