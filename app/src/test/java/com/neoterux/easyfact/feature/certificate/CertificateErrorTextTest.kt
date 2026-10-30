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

package com.neoterux.easyfact.feature.certificate

import com.neoterux.easyfact.feature.certificate.ui.certificateErrorDate
import com.neoterux.easyfact.feature.certificate.ui.certificateErrorText
import com.neoterux.easyfact.feature.certificate.ui.vaultErrorText
import com.neoterux.easyfact.feature.vault.domain.VaultError
import com.neoterux.easyfact.feature.vault.domain.VaultStage
import com.neoterux.easyfact.invoicing.certificate.CertificateError
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every refusal has its own plain message (SETUP-07, SETUP-10). The strings are judged for blankness by
 * `SetupStringsTest`; here every error must reach a real, distinct resource, so none is silently shared or missing.
 */
class CertificateErrorTextTest {

    private val date = Instant.parse("2026-01-15T12:00:00Z")

    private val importRefusals: Map<String, VaultError> = linkedMapOf(
        "WrongPassword" to VaultError.Certificate(CertificateError.WrongPassword),
        "UnsupportedFormat" to VaultError.Certificate(CertificateError.UnsupportedFormat),
        "Expired" to VaultError.Certificate(CertificateError.Expired(date)),
        "NotYetValid" to VaultError.Certificate(CertificateError.NotYetValid(date)),
        "RucMismatch" to VaultError.Certificate(CertificateError.RucMismatch),
        "NoUsableKey" to VaultError.Certificate(CertificateError.NoUsableKey),
        "TooLarge" to VaultError.Certificate(CertificateError.TooLarge),
        "AuthenticationCancelled" to VaultError.AuthenticationCancelled,
        "AuthenticationLockedOut" to VaultError.AuthenticationLockedOut,
        "NoSecureLockScreen" to VaultError.NoSecureLockScreen,
    )

    @Test
    fun theNamedRefusalsEachMapToTheirOwnResource() {
        val ids = importRefusals.mapValues { (_, error) -> vaultErrorText(error) }

        assertTrue("an error has no string: $ids", ids.values.all { it != 0 })
        assertEquals("two errors share a string: $ids", ids.size, ids.values.toSet().size)
    }

    @Test
    fun theUnsupportedFormatMessageDiffersFromTheWrongPasswordMessage() {
        assertNotEquals(
            vaultErrorText(VaultError.Certificate(CertificateError.UnsupportedFormat)),
            vaultErrorText(VaultError.Certificate(CertificateError.WrongPassword)),
        )
    }

    @Test
    fun everyOtherVaultErrorAlsoHasAString() {
        val others = listOf(
            VaultError.Certificate(CertificateError.EntryNotFound),
            VaultError.NoCertificate,
            VaultError.AuthenticatorUnavailable,
            VaultError.KeyInvalidated,
            VaultError.NeedsPasswordReentry,
            VaultError.StorageFailed(VaultStage.COMMIT),
            VaultError.PinInvalid,
            VaultError.WrongPin(attemptsLeft = 3),
            VaultError.PinThrottled(retryAt = date),
            VaultError.PinLockedOut,
            VaultError.SecretRequired,
            VaultError.ModeUnavailable,
        )

        for (error in others) assertTrue("no string for $error", vaultErrorText(error) != 0)
    }

    @Test
    fun aCertificateErrorMapsToTheSameStringAsItsVaultWrapper() {
        assertEquals(
            certificateErrorText(CertificateError.RucMismatch),
            vaultErrorText(VaultError.Certificate(CertificateError.RucMismatch)),
        )
    }

    @Test
    fun onlyTheValidityErrorsCarryADate() {
        assertEquals(date, certificateErrorDate(VaultError.Certificate(CertificateError.Expired(date))))
        assertEquals(date, certificateErrorDate(VaultError.Certificate(CertificateError.NotYetValid(date))))
        assertNull(certificateErrorDate(VaultError.Certificate(CertificateError.WrongPassword)))
        assertNull(certificateErrorDate(VaultError.AuthenticationCancelled))
    }
}
