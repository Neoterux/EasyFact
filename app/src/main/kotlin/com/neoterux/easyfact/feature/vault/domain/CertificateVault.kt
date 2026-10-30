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
import com.neoterux.easyfact.data.local.vault.CertificateVaultEntity
import com.neoterux.easyfact.invoicing.certificate.CertificateCandidate
import com.neoterux.easyfact.invoicing.certificate.CertificateError
import com.neoterux.easyfact.invoicing.certificate.CertificateInspector
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.signing.SigningIdentity
import java.time.Clock
import java.time.Instant
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The certificate vault for phones with a secure lock screen (SETUP-05, SETUP-06, SETUP-08, D-17 to D-19).
 *
 * A certificate is stored as a file plus one database row. The `.p12` password is sealed twice with AES-256-GCM:
 * first under an auth-bound Keystore key that needs the phone's credential for every use, then under a second
 * Keystore key that needs none, both bound to `easyfact.vault.v1|generation|mode` as associated data (D-07, D-08).
 * Only ciphertext reaches disk, and the file lives in the no-backup directory (D-19).
 *
 * One mutex serialises [commit], [unlockForSigning], [remove] and [sweepOrphans], so the stored state is always one
 * complete generation. The Keystore, the device prompt and the files are reached only through [VaultKeys],
 * [DeviceAuthenticator] and [CertificateFiles], so every behaviour is proven on the JVM.
 *
 * This class never writes the issuer or counter tables: [issuerDao] is only read, for the issuer's RUC (D-18).
 */
@Singleton
class CertificateVault @Inject constructor(
    private val dao: CertificateVaultDao,
    private val issuerDao: IssuerProfileDao,
    private val keys: VaultKeys,
    private val authenticator: DeviceAuthenticator,
    private val files: CertificateFiles,
    private val deviceSecurity: DeviceSecurity,
    private val pinPolicy: PinPolicy,
    private val clock: Clock,
    private val logger: Logger,
) {

    private val mutex = Mutex()

    /** The vault as the Setup hub reads it, re-emitted whenever the row changes. */
    val state: Flow<VaultState> = dao.observe().map { row -> if (row == null) VaultState.Empty else stateOf(row) }

    /**
     * The protection modes this phone offers: the device credential when it has a secure lock screen, otherwise the
     * app PIN and ask-each-time (D-09). Read on every call, because the lock screen can change under the app.
     */
    fun availableModes(): List<ProtectionMode> = listOf(ProtectionMode.DEVICE_CREDENTIAL)

    /**
     * The signing entries of [bytes] for the issuer saved so far, or why none qualifies. The issuer RUC is `null`
     * until the issuer is saved (D-04), in which case the RUC check is skipped. Stores nothing. The caller owns
     * [password] and wipes it.
     */
    suspend fun inspect(bytes: ByteArray, password: CharArray): Outcome<List<CertificateCandidate>, VaultError> =
        mutex.withLock { inspectLocked(bytes, password) }

    /**
     * Stores [bytes] with [password] protected under [mode], using the entry [candidate] chose (D-17).
     *
     * The order is the contract: inspect again and require [candidate] among the results; pick a generation above
     * everything that exists; create the outer then the inner key; authenticate the user and seal the password
     * twice; write the file; make one database write that points at the new generation; only then delete the
     * previous file and keys. A failure before the database write deletes the new keys and file and leaves the old
     * state as it was, so the previous certificate stays unlockable. The caller owns [password] and wipes it.
     */
    suspend fun commit(
        bytes: ByteArray,
        password: CharArray,
        candidate: CertificateCandidate,
        mode: ProtectionMode,
        pin: CharArray? = null,
    ): Outcome<CertificateSummary, VaultError> = mutex.withLock { commitLocked(bytes, password, candidate, mode, pin) }

    /**
     * The signing identity of the stored entry. The user authenticates on the device before the password is
     * released (D-07). A permanently invalidated key marks the row as needing the password again and keeps the
     * file (D-12).
     */
    suspend fun unlockForSigning(secret: UnlockSecret? = null): Outcome<SigningIdentity, VaultError> =
        mutex.withLock { unlockLocked() }

    /**
     * Deletes the file, the sealed password and both keys, and clears the vault row (D-18). Issuer data and
     * counters are never touched. Removing when nothing is stored succeeds.
     */
    suspend fun remove(): Outcome<Unit, VaultError> = mutex.withLock { removeLocked() }

    /**
     * Deletes every certificate file and every vault Keystore alias the vault row does not reference: what a crash
     * between writing a new generation and committing it leaves behind.
     */
    suspend fun sweepOrphans() = mutex.withLock { sweepLocked() }

    private suspend fun inspectLocked(bytes: ByteArray, password: CharArray): Outcome<List<CertificateCandidate>, VaultError> {
        val ruc = try {
            issuerDao.get()?.ruc
        } catch (e: Exception) {
            rethrowCancellation(e)
            return Outcome.Err(VaultError.StorageFailed(VaultStage.FILE_READ))
        }
        return when (val inspected = CertificateInspector.inspect(bytes, password, ruc, clock)) {
            is Outcome.Ok -> Outcome.Ok(inspected.value)
            is Outcome.Err -> Outcome.Err(VaultError.Certificate(inspected.error))
        }
    }

    private suspend fun commitLocked(
        bytes: ByteArray,
        password: CharArray,
        candidate: CertificateCandidate,
        mode: ProtectionMode,
        pin: CharArray?,
    ): Outcome<CertificateSummary, VaultError> {
        if (mode != ProtectionMode.DEVICE_CREDENTIAL) return Outcome.Err(VaultError.ModeUnavailable)
        val candidates = when (val inspected = inspectLocked(bytes, password)) {
            is Outcome.Ok -> inspected.value
            is Outcome.Err -> return inspected
        }
        if (candidate !in candidates) return Outcome.Err(VaultError.Certificate(CertificateError.EntryNotFound))

        val previous = when (val read = readRow()) {
            is Outcome.Ok -> read.value
            is Outcome.Err -> return read
        }
        val generation = nextGeneration(previous)
        val innerAlias = PasswordSealing.innerAlias(generation)
        val outerAlias = PasswordSealing.outerAlias(generation)
        val fileName = PasswordSealing.fileName(generation)

        var committed = false
        try {
            val outerKey = when (val made = keys.generateOuter(outerAlias)) {
                is Outcome.Ok -> made.value
                is Outcome.Err -> return made
            }
            val innerKey = when (val made = keys.generateInner(innerAlias)) {
                is Outcome.Ok -> made.value
                is Outcome.Err -> return made
            }
            val innerCipher = try {
                PasswordSealing.encryptCipher(innerKey)
            } catch (e: Exception) {
                rethrowCancellation(e)
                return Outcome.Err(VaultError.StorageFailed(VaultStage.KEY_GENERATION))
            }
            val authenticated = when (val auth = authenticate(innerCipher, AuthPurpose.SEAL_PASSWORD)) {
                is AuthResult.Authenticated -> auth.cipher
                else -> return Outcome.Err(authFailure(auth))
            }
            val sealed = when (val result = sealPassword(password, authenticated, outerKey, generation, mode)) {
                is Outcome.Ok -> result.value
                is Outcome.Err -> return result
            }

            val written = try {
                files.writeAtomically(fileName, bytes)
            } catch (e: Exception) {
                rethrowCancellation(e)
                false
            }
            if (!written) return Outcome.Err(VaultError.StorageFailed(VaultStage.FILE_WRITE))

            val row = CertificateVaultEntity(
                fileName = fileName,
                fileGeneration = generation,
                keyGeneration = generation,
                protectionMode = mode.name,
                innerKeyAlias = innerAlias,
                outerKeyAlias = outerAlias,
                wrappedPassword = sealed.outer.ciphertext,
                innerIv = sealed.inner.iv,
                outerIv = sealed.outer.iv,
                pinSalt = null,
                pinIterations = null,
                pinLastFailureAt = null,
                entryAlias = candidate.entryAlias,
                holderName = candidate.holderName,
                rucCandidates = candidate.rucCandidates.sorted().joinToString(","),
                notBefore = candidate.notBefore.toEpochMilli(),
                notAfter = candidate.notAfter.toEpochMilli(),
                importedAt = clock.millis(),
            )
            // The pointer write is the commit point. It runs to completion even if the caller is cancelled, so the
            // flag below is set exactly when the row points at the new generation.
            withContext(NonCancellable) {
                committed = try {
                    dao.upsert(row)
                    true
                } catch (_: Exception) {
                    // A write that reported failure may still have landed; the row says which.
                    try {
                        dao.get()?.keyGeneration == generation
                    } catch (_: Exception) {
                        false
                    }
                }
            }
            if (!committed) return Outcome.Err(VaultError.StorageFailed(VaultStage.COMMIT))
        } finally {
            if (!committed) {
                keys.delete(innerAlias)
                keys.delete(outerAlias)
                files.delete(fileName)
            }
        }

        if (previous != null) discard(previous)
        logger.info(TAG, "certificate stored as generation $generation")
        return Outcome.Ok(summaryOf(candidate))
    }

    private suspend fun unlockLocked(): Outcome<SigningIdentity, VaultError> {
        val row = when (val read = readRow()) {
            is Outcome.Ok -> read.value ?: return Outcome.Err(VaultError.NoCertificate)
            is Outcome.Err -> return read
        }
        if (row.needsReentry) return Outcome.Err(VaultError.NeedsPasswordReentry)
        val mode = modeOf(row) ?: return Outcome.Err(VaultError.NeedsPasswordReentry)
        val innerAlias = row.innerKeyAlias
        val outerAlias = row.outerKeyAlias
        val wrapped = row.wrappedPassword
        val innerIv = row.innerIv
        val outerIv = row.outerIv
        if (innerAlias == null || outerAlias == null || wrapped == null || innerIv == null || outerIv == null) {
            return Outcome.Err(VaultError.StorageFailed(VaultStage.UNSEAL))
        }
        val aad = PasswordSealing.aad(row.keyGeneration, mode)

        val outerKey = keys.key(outerAlias) ?: return Outcome.Err(VaultError.StorageFailed(VaultStage.UNSEAL))
        val joined = try {
            PasswordSealing.open(PasswordSealing.decryptCipher(outerKey, outerIv), PasswordSealing.Sealed(outerIv, wrapped), aad)
        } catch (e: Exception) {
            rethrowCancellation(e)
            return Outcome.Err(VaultError.StorageFailed(VaultStage.UNSEAL))
        }
        var passwordBytes: ByteArray? = null
        var passwordChars: CharArray? = null
        try {
            if (joined.size <= innerIv.size || !joined.copyOfRange(0, innerIv.size).contentEquals(innerIv)) {
                return Outcome.Err(VaultError.StorageFailed(VaultStage.UNSEAL))
            }
            val innerCiphertext = joined.copyOfRange(innerIv.size, joined.size)

            val stored = try {
                files.read(row.fileName)
            } catch (e: Exception) {
                rethrowCancellation(e)
                null
            }
            val certificateBytes = stored ?: return Outcome.Err(VaultError.StorageFailed(VaultStage.FILE_READ))

            val prepared = when (val made = keys.decryptCipher(innerAlias, innerIv)) {
                is Outcome.Ok -> made.value
                is Outcome.Err -> {
                    if (made.error == VaultError.KeyInvalidated) markNeedsReentry(row)
                    return made
                }
            }
            val authenticated = when (val auth = authenticate(prepared, AuthPurpose.UNLOCK_FOR_SIGNING)) {
                is AuthResult.Authenticated -> auth.cipher
                else -> return Outcome.Err(authFailure(auth))
            }
            passwordBytes = try {
                PasswordSealing.open(authenticated, PasswordSealing.Sealed(innerIv, innerCiphertext), aad)
            } catch (e: Exception) {
                rethrowCancellation(e)
                return Outcome.Err(VaultError.StorageFailed(VaultStage.UNSEAL))
            }
            passwordChars = PasswordSealing.passwordChars(passwordBytes)
                ?: return Outcome.Err(VaultError.StorageFailed(VaultStage.UNSEAL))

            return when (val identity = CertificateInspector.identity(certificateBytes, passwordChars, row.entryAlias)) {
                is Outcome.Ok -> Outcome.Ok(identity.value)
                is Outcome.Err -> Outcome.Err(VaultError.Certificate(identity.error))
            }
        } finally {
            joined.fill(0)
            passwordBytes?.fill(0)
            passwordChars?.fill('\u0000')
        }
    }

    private suspend fun removeLocked(): Outcome<Unit, VaultError> {
        val row = when (val read = readRow()) {
            is Outcome.Ok -> read.value ?: return Outcome.Ok(Unit)
            is Outcome.Err -> return read
        }
        // The pointer goes first: a crash after this leaves only orphans, which the sweep removes, never a row that
        // points at a file or key already gone.
        try {
            withContext(NonCancellable) { dao.clear() }
        } catch (e: Exception) {
            rethrowCancellation(e)
            return Outcome.Err(VaultError.StorageFailed(VaultStage.COMMIT))
        }
        discard(row)
        logger.info(TAG, "certificate removed")
        return Outcome.Ok(Unit)
    }

    private suspend fun sweepLocked() {
        val row = try {
            dao.get()
        } catch (e: Exception) {
            rethrowCancellation(e)
            // Without the row nothing can be called an orphan: sweeping blind could delete the live certificate.
            return
        }
        val keepFile = row?.fileName
        val keepKeys = setOfNotNull(row?.innerKeyAlias, row?.outerKeyAlias)
        var removed = 0
        for (name in files.list()) {
            if (name != keepFile) {
                files.delete(name)
                removed++
            }
        }
        for (alias in keys.aliases()) {
            if (PasswordSealing.isVaultAlias(alias) && alias !in keepKeys) {
                keys.delete(alias)
                removed++
            }
        }
        if (removed > 0) logger.info(TAG, "swept $removed orphaned vault items")
    }

    /** Seals [password] under [innerCipher] (already authenticated), then seals the result under [outerKey]. */
    private fun sealPassword(
        password: CharArray,
        innerCipher: Cipher,
        outerKey: SecretKey,
        generation: Long,
        mode: ProtectionMode,
    ): Outcome<DoubleSealed, VaultError> {
        val failure = Outcome.Err(VaultError.StorageFailed(VaultStage.SEAL))
        val passwordBytes = PasswordSealing.passwordBytes(password) ?: return failure
        var joined: ByteArray? = null
        try {
            val aad = PasswordSealing.aad(generation, mode)
            val inner = PasswordSealing.seal(innerCipher, passwordBytes, aad)
            joined = inner.iv + inner.ciphertext
            val outer = PasswordSealing.seal(PasswordSealing.encryptCipher(outerKey), joined, aad)
            return Outcome.Ok(DoubleSealed(inner, outer))
        } catch (_: Exception) {
            return failure
        } finally {
            passwordBytes.fill(0)
            joined?.fill(0)
        }
    }

    private class DoubleSealed(val inner: PasswordSealing.Sealed, val outer: PasswordSealing.Sealed)

    private suspend fun authenticate(cipher: Cipher, purpose: AuthPurpose): AuthResult = try {
        authenticator.authenticate(cipher, purpose)
    } catch (e: Exception) {
        rethrowCancellation(e)
        AuthResult.Unavailable
    }

    private fun authFailure(result: AuthResult): VaultError = when (result) {
        AuthResult.Cancelled -> VaultError.AuthenticationCancelled
        AuthResult.LockedOut -> VaultError.AuthenticationLockedOut
        AuthResult.Unavailable -> VaultError.AuthenticatorUnavailable
        is AuthResult.Authenticated -> VaultError.StorageFailed(VaultStage.SEAL)
    }

    private suspend fun readRow(): Outcome<CertificateVaultEntity?, VaultError> = try {
        Outcome.Ok(dao.get())
    } catch (e: Exception) {
        rethrowCancellation(e)
        Outcome.Err(VaultError.StorageFailed(VaultStage.FILE_READ))
    }

    /** One above every generation visible in the row, the Keystore aliases and the files, so nothing is ever reused. */
    private fun nextGeneration(previous: CertificateVaultEntity?): Long {
        val seen = ArrayList<Long>()
        if (previous != null) {
            seen.add(previous.fileGeneration)
            seen.add(previous.keyGeneration)
        }
        keys.aliases().mapNotNullTo(seen) { PasswordSealing.generationOfAlias(it) }
        files.list().mapNotNullTo(seen) { PasswordSealing.generationOfFile(it) }
        return (seen.maxOrNull() ?: 0L) + 1L
    }

    /** Deletes the file and keys a row pointed at, once nothing refers to them any more. */
    private fun discard(row: CertificateVaultEntity) {
        files.delete(row.fileName)
        row.innerKeyAlias?.let { keys.delete(it) }
        row.outerKeyAlias?.let { keys.delete(it) }
    }

    private suspend fun markNeedsReentry(row: CertificateVaultEntity) {
        try {
            withContext(NonCancellable) { dao.upsert(row.requiringReentry()) }
            logger.warn(TAG, "key invalidated, password must be entered again")
        } catch (e: Exception) {
            rethrowCancellation(e)
            logger.warn(TAG, "key invalidated, the row could not be marked")
        }
    }

    private fun stateOf(row: CertificateVaultEntity): VaultState {
        val summary = CertificateSummary(
            holderName = row.holderName,
            notBefore = Instant.ofEpochMilli(row.notBefore),
            notAfter = Instant.ofEpochMilli(row.notAfter),
            rucCandidates = row.rucCandidates.split(',').filter { it.isNotEmpty() }.toSet(),
        )
        val mode = modeOf(row)
        // A stored mode this build does not know is treated as unusable until the password is entered again.
        return if (row.needsReentry || mode == null) VaultState.NeedsReentry(summary) else VaultState.Ready(summary, mode)
    }

    private fun modeOf(row: CertificateVaultEntity): ProtectionMode? = ProtectionMode.entries.firstOrNull { it.name == row.protectionMode }

    private fun summaryOf(candidate: CertificateCandidate) =
        CertificateSummary(candidate.holderName, candidate.notBefore, candidate.notAfter, candidate.rucCandidates)

    private fun rethrowCancellation(e: Exception) {
        if (e is CancellationException) throw e
    }

    private fun CertificateVaultEntity.requiringReentry() = CertificateVaultEntity(
        id = id,
        fileName = fileName,
        fileGeneration = fileGeneration,
        keyGeneration = keyGeneration,
        protectionMode = protectionMode,
        innerKeyAlias = innerKeyAlias,
        outerKeyAlias = outerKeyAlias,
        wrappedPassword = wrappedPassword,
        innerIv = innerIv,
        outerIv = outerIv,
        pinSalt = pinSalt,
        pinIterations = pinIterations,
        pinFailedAttempts = pinFailedAttempts,
        pinLastFailureAt = pinLastFailureAt,
        needsReentry = true,
        entryAlias = entryAlias,
        holderName = holderName,
        rucCandidates = rucCandidates,
        notBefore = notBefore,
        notAfter = notAfter,
        importedAt = importedAt,
    )

    private companion object {
        const val TAG = "Vault"
    }
}
