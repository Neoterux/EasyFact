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

import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.signing.SigningIdentity
import java.time.Clock

/**
 * Opens a PKCS#12 file and picks the entries that can sign.
 *
 * This is the walking skeleton: both operations are declared and refuse every input.
 */
object CertificateInspector {

    /** The largest store opened; anything bigger is refused before the platform parser sees it. */
    const val MAX_STORE_BYTES: Int = 1_048_576

    fun inspect(
        store: ByteArray,
        password: CharArray,
        issuerRuc: String?,
        clock: Clock,
    ): Outcome<List<CertificateCandidate>, CertificateError> = Outcome.Err(CertificateError.UnsupportedFormat)

    fun identity(
        store: ByteArray,
        password: CharArray,
        entryAlias: String,
    ): Outcome<SigningIdentity, CertificateError> = Outcome.Err(CertificateError.EntryNotFound)
}
