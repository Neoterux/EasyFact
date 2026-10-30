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

import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.data.local.issuer.IssuerProfileDao
import com.neoterux.easyfact.data.local.vault.CertificateVaultDao
import com.neoterux.easyfact.invoicing.certificate.CertificateCandidate
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.signing.SigningIdentity
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * Stub for the red step of plan 04-09: every operation answers with a benign wrong value so the tracer fails on
 * its assertions, not on a missing symbol. Replaced by the real vault in the green step.
 */
@Singleton
class CertificateVault @Inject constructor(
    private val dao: CertificateVaultDao,
    private val issuerDao: IssuerProfileDao,
    private val keys: VaultKeys,
    private val authenticator: DeviceAuthenticator,
    private val files: CertificateFiles,
    private val clock: Clock,
    private val logger: Logger,
) {

    val state: Flow<VaultState> = flowOf(VaultState.Empty)

    suspend fun inspect(bytes: ByteArray, password: CharArray): Outcome<List<CertificateCandidate>, VaultError> =
        Outcome.Ok(emptyList())

    suspend fun commit(
        bytes: ByteArray,
        password: CharArray,
        candidate: CertificateCandidate,
        mode: ProtectionMode,
    ): Outcome<CertificateSummary, VaultError> = Outcome.Err(VaultError.NoCertificate)

    suspend fun unlockForSigning(): Outcome<SigningIdentity, VaultError> = Outcome.Err(VaultError.NoCertificate)

    suspend fun remove(): Outcome<Unit, VaultError> = Outcome.Ok(Unit)

    suspend fun sweepOrphans() = Unit
}
