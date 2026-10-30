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
import com.neoterux.easyfact.R
import com.neoterux.easyfact.feature.vault.domain.VaultError
import com.neoterux.easyfact.invoicing.certificate.CertificateError
import java.time.Instant

/**
 * The plain-Spanish message for a vault failure (SETUP-07, D-13, D-15). Every variant has a string of its own and the
 * `when` has no fallback branch, so a variant added later does not compile until it is given a message. No message
 * shows an exception text, a code or English.
 *
 * Count wording ("le quedan 3 intentos") belongs to the access check of plan 04-21; here a wrong PIN has a plain
 * message without the count.
 */
@StringRes
fun vaultErrorText(error: VaultError): Int = when (error) {
    is VaultError.Certificate -> certificateErrorText(error.error)
    VaultError.NoCertificate -> R.string.certificate_error_none_stored
    VaultError.NoSecureLockScreen -> R.string.certificate_error_no_lock_screen
    VaultError.AuthenticationCancelled -> R.string.certificate_error_prompt_cancelled
    VaultError.AuthenticationLockedOut -> R.string.certificate_error_prompt_locked_out
    VaultError.AuthenticatorUnavailable -> R.string.certificate_error_prompt_unavailable
    VaultError.KeyInvalidated -> R.string.certificate_error_security_changed
    VaultError.NeedsPasswordReentry -> R.string.certificate_error_security_changed
    is VaultError.StorageFailed -> R.string.certificate_error_storage
    VaultError.PinInvalid -> R.string.certificate_error_pin_too_short
    is VaultError.WrongPin -> R.string.certificate_error_pin_wrong
    is VaultError.PinThrottled -> R.string.certificate_error_pin_throttled
    VaultError.PinLockedOut -> R.string.certificate_error_pin_discarded
    VaultError.SecretRequired -> R.string.certificate_error_secret_required
    VaultError.ModeUnavailable -> R.string.certificate_error_mode_unavailable
}

/** The message for a refusal of the certificate file itself. */
@StringRes
fun certificateErrorText(error: CertificateError): Int = when (error) {
    CertificateError.TooLarge -> R.string.certificate_error_too_large
    CertificateError.WrongPassword -> R.string.certificate_error_wrong_password
    CertificateError.UnsupportedFormat -> R.string.certificate_error_unsupported_format
    CertificateError.NoUsableKey -> R.string.certificate_error_no_usable_key
    is CertificateError.Expired -> R.string.certificate_error_expired
    is CertificateError.NotYetValid -> R.string.certificate_error_not_yet_valid
    CertificateError.RucMismatch -> R.string.certificate_error_ruc_mismatch
    CertificateError.EntryNotFound -> R.string.certificate_error_entry_not_found
}

/**
 * The date the message for [error] names, as an instant the screen formats in the composable layer: the end of
 * validity of an expired certificate, the start of validity of one not valid yet, otherwise `null`.
 */
fun certificateErrorDate(error: VaultError): Instant? = when (val refusal = (error as? VaultError.Certificate)?.error) {
    is CertificateError.Expired -> refusal.notAfter
    is CertificateError.NotYetValid -> refusal.notBefore
    CertificateError.TooLarge,
    CertificateError.WrongPassword,
    CertificateError.UnsupportedFormat,
    CertificateError.NoUsableKey,
    CertificateError.RucMismatch,
    CertificateError.EntryNotFound,
    null,
    -> null
}
