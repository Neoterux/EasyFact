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
package com.neoterux.easyfact.invoicing.certificate

import java.time.Instant

/**
 * One entry of a PKCS#12 file that can be used to sign (decision D-14, SETUP-06).
 *
 * [entryAlias] is the key [CertificateInspector.identity] and the vault use to reopen the chosen
 * entry. It is an internal handle, never display text: the user chooses between entries by
 * [holderName] and [notAfter] only, and a screen must not render the alias.
 *
 * [rucCandidates] are the identification numbers [RucInCertificate] found in the certificate.
 *
 * Nothing in [toString] identifies the holder, the alias or any number: these values reach logs.
 */
class CertificateCandidate(
    val entryAlias: String,
    val holderName: String,
    val notBefore: Instant,
    val notAfter: Instant,
    val rucCandidates: Set<String>,
) {

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CertificateCandidate) return false
        return entryAlias == other.entryAlias &&
            holderName == other.holderName &&
            notBefore == other.notBefore &&
            notAfter == other.notAfter &&
            rucCandidates == other.rucCandidates
    }

    override fun hashCode(): Int {
        var result = entryAlias.hashCode()
        result = 31 * result + holderName.hashCode()
        result = 31 * result + notBefore.hashCode()
        result = 31 * result + notAfter.hashCode()
        result = 31 * result + rucCandidates.hashCode()
        return result
    }

    override fun toString(): String = "CertificateCandidate(redacted)"
}

/**
 * Why a certificate file could not be turned into a signing identity.
 *
 * Each variant names one reason the user can act on. These values are rendered into the on-device
 * diagnostics log, so **no variant carries an exception message, the password, certificate bytes
 * or a full identification number**, and none does.
 */
sealed interface CertificateError {

    /** The file is larger than [CertificateInspector.MAX_STORE_BYTES]; it was not opened. */
    data object TooLarge : CertificateError

    /** The file is a certificate store this platform can read and the password does not open it. */
    data object WrongPassword : CertificateError

    /** The platform cannot read this file; the user should export the certificate again (D-15, SETUP-07). */
    data object UnsupportedFormat : CertificateError

    /** No entry holds an RSA-2048 private key whose key usage allows signing. */
    data object NoUsableKey : CertificateError

    /** Every usable entry has expired; [notAfter] is the latest end of validity among them. */
    data class Expired(val notAfter: Instant) : CertificateError

    /** Every usable entry is not valid yet; [notBefore] is the earliest start of validity among them. */
    data class NotYetValid(val notBefore: Instant) : CertificateError

    /** Valid signing entries exist and none of them carries the issuer's identification number. */
    data object RucMismatch : CertificateError

    /** The requested entry alias is not a key entry of the store. */
    data object EntryNotFound : CertificateError
}
