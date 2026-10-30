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
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The certificate vault (SETUP-05, SETUP-06, SETUP-08, D-09, D-10, D-17 to D-19).
 *
 * A certificate is stored as a file plus one database row. The `.p12` password is protected in one of three ways,
 * chosen from [availableModes] by whether the phone has a secure lock screen (D-09):
 *
 * - [ProtectionMode.DEVICE_CREDENTIAL]: sealed twice with AES-256-GCM, first under an auth-bound Keystore key that
 *   needs the phone's credential for every use, then under a second Keystore key that needs none, both bound to
 *   `easyfact.vault.v1|generation|mode` as associated data (D-07, D-08).
 * - [ProtectionMode.APP_PIN]: sealed under a key derived from the user's PIN, then under the non-auth Keystore key
 *   (D-10, owner decision Q2). See [AppPinProtection] for the residual risk.
 * - [ProtectionMode.ASK_EACH_TIME]: nothing is kept; the user types the password for every use.
 *
 * Only ciphertext reaches disk, and the file lives in the no-backup directory (D-19).
 *
 * One mutex serialises [commit], [unlockForSigning], [remove], [sweepOrphans] and the key-lifecycle operations
 * ([refreshKeyHealth], [reenterPassword], [switchToDeviceCredential], [canUpgradeToDeviceCredential]), so the stored
 * state is always one complete generation. The Keystore, the device prompt and the files are reached only through [VaultKeys],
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
    private val random = SecureRandom()

    /** The vault as the Setup hub reads it, re-emitted whenever the row changes. */
    val state: Flow<VaultState> = dao.observe().map { row -> if (row == null) VaultState.Empty else stateOf(row) }

    /**
     * The protection modes this phone offers: the device credential when it has a secure lock screen, otherwise the
     * app PIN and ask-each-time (D-09). Read on every call, because the lock screen can change under the app.
     */
    fun availableModes(): List<ProtectionMode> =
        if (deviceSecurity.isDeviceSecure()) {
            listOf(ProtectionMode.DEVICE_CREDENTIAL)
        } else {
            listOf(ProtectionMode.APP_PIN, ProtectionMode.ASK_EACH_TIME)
        }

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
     * state as it was, so the previous certificate stays unlockable.
     *
     * [mode] must be one of [availableModes], or nothing is stored and the result is [VaultError.ModeUnavailable].
     * [ProtectionMode.APP_PIN] needs [pin] (at least six ASCII digits, else [VaultError.PinInvalid]). The caller
     * owns [password] and [pin] and wipes them.
     */
    suspend fun commit(
        bytes: ByteArray,
        password: CharArray,
        candidate: CertificateCandidate,
        mode: ProtectionMode,
        pin: CharArray? = null,
    ): Outcome<CertificateSummary, VaultError> = mutex.withLock { commitLocked(bytes, password, candidate, mode, pin) }

    /**
     * The signing identity of the stored entry, released the way the row was protected:
     *
     * - device credential: the user authenticates on the device (D-07) and [secret] is ignored. A permanently
     *   invalidated key marks the row as needing the password again and keeps the file (D-12);
     * - app PIN: [secret] must be a [UnlockSecret.Pin], else [VaultError.SecretRequired];
     * - ask each time: [secret] must be a [UnlockSecret.Password], else [VaultError.SecretRequired].
     *
     * The caller owns [secret] and wipes it.
     */
    suspend fun unlockForSigning(secret: UnlockSecret? = null): Outcome<SigningIdentity, VaultError> =
        mutex.withLock { unlockLocked(secret) }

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

    /**
     * Looks for a stored key that can no longer release the password, without showing the device prompt, and marks
     * the row as needing the password again when it finds one (D-12, SETUP-08). Call it before a signing attempt, so
     * the readiness list shows the problem instead of the signing step failing.
     *
     * Two things count as a key that is gone: an auth-bound key the platform reports as permanently invalidated
     * (the lock screen was removed or changed, a fingerprint was enrolled), and a key the row names that the
     * Keystore no longer holds at all. Both leave the file in place and are repaired by [reenterPassword]. A phone
     * with a healthy key, and a row that keeps no key ([ProtectionMode.ASK_EACH_TIME]), are left untouched.
     */
    suspend fun refreshKeyHealth() = mutex.withLock { refreshLocked() }

    /**
     * Stores the password typed again for the certificate already in the vault, protected under [mode] with a new key
     * generation (D-12, D-09). Used when the phone's security changed under a stored key, and after the PIN-sealed
     * copy was discarded for too many wrong PINs ([VaultError.PinLockedOut]).
     *
     * [password] is first checked against the stored file; a wrong one returns [VaultError.Certificate] and changes
     * nothing. The file is kept, the previous generation's keys are deleted once the new one is committed, the
     * attempt counter starts again from zero and the row no longer needs re-entry. [mode] must be one of
     * [availableModes], else [VaultError.ModeUnavailable]; [ProtectionMode.APP_PIN] needs [pin]. The caller owns
     * [password] and [pin] and wipes them.
     */
    suspend fun reenterPassword(password: CharArray, mode: ProtectionMode, pin: CharArray?): Outcome<CertificateSummary, VaultError> =
        mutex.withLock { reenterLocked(password, mode, pin) }

    /**
     * Moves a certificate protected by an app PIN or by ask-each-time to the device credential, for a phone that now
     * has a secure lock screen (D-11). [secret] is the current secret: the PIN for [ProtectionMode.APP_PIN] (it goes
     * through the same attempt counting and delays as an unlock) or the `.p12` password for
     * [ProtectionMode.ASK_EACH_TIME]. The password is then sealed again under a new auth-bound key generation, with
     * one device prompt, and the PIN columns and the previous keys are deleted. The file is kept.
     *
     * Returns [VaultError.ModeUnavailable], touching nothing, when the phone has no secure lock screen or the row is
     * already protected by the device credential.
     */
    suspend fun switchToDeviceCredential(secret: UnlockSecret): Outcome<Unit, VaultError> =
        mutex.withLock { switchLocked(secret) }

    /** `true` when [switchToDeviceCredential] is worth offering: a usable PIN or ask-each-time row on a phone with a lock screen. */
    suspend fun canUpgradeToDeviceCredential(): Boolean = mutex.withLock {
        val row = try {
            dao.get()
        } catch (e: Exception) {
            rethrowCancellation(e)
            null
        }
        deviceSecurity.isDeviceSecure() &&
            row != null &&
            !row.needsReentry &&
            modeOf(row).let { it == ProtectionMode.APP_PIN || it == ProtectionMode.ASK_EACH_TIME }
    }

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
        if (mode !in availableModes()) return Outcome.Err(VaultError.ModeUnavailable)
        if (mode == ProtectionMode.APP_PIN && (pin == null || !AppPinProtection.validate(pin, pinPolicy))) {
            return Outcome.Err(VaultError.PinInvalid)
        }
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
            val protection = when (val made = protect(mode, password, pin, generation, innerAlias, outerAlias)) {
                is Outcome.Ok -> made.value
                is Outcome.Err -> return made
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
                innerKeyAlias = protection.innerKeyAlias,
                outerKeyAlias = protection.outerKeyAlias,
                wrappedPassword = protection.wrappedPassword,
                innerIv = protection.innerIv,
                outerIv = protection.outerIv,
                pinSalt = protection.pinSalt,
                pinIterations = protection.pinIterations,
                pinLastFailureAt = null,
                entryAlias = candidate.entryAlias,
                holderName = candidate.holderName,
                rucCandidates = candidate.rucCandidates.sorted().joinToString(","),
                notBefore = candidate.notBefore.toEpochMilli(),
                notAfter = candidate.notAfter.toEpochMilli(),
                importedAt = clock.millis(),
            )
            committed = writePointer(row)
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

    /** Seals [password] under [mode] for key generation [generation]; [pin] is read only for [ProtectionMode.APP_PIN]. */
    private suspend fun protect(
        mode: ProtectionMode,
        password: CharArray,
        pin: CharArray?,
        generation: Long,
        innerAlias: String,
        outerAlias: String,
    ): Outcome<Protection, VaultError> = when (mode) {
        ProtectionMode.DEVICE_CREDENTIAL -> protectWithDeviceCredential(password, generation, innerAlias, outerAlias)
        ProtectionMode.APP_PIN -> protectWithPin(password, pin ?: CharArray(0), generation, outerAlias)
        ProtectionMode.ASK_EACH_TIME -> Outcome.Ok(Protection.NONE)
    }

    /**
     * The pointer write: the one database write that makes [row] the stored generation, and so the commit point. It
     * runs to completion even if the caller is cancelled. Returns `true` exactly when the row points at
     * [row]'s key generation afterwards; a write that reported failure may still have landed, and the row says which.
     */
    private suspend fun writePointer(row: CertificateVaultEntity): Boolean = withContext(NonCancellable) {
        try {
            dao.upsert(row)
            true
        } catch (_: Exception) {
            try {
                dao.get()?.keyGeneration == row.keyGeneration
            } catch (_: Exception) {
                false
            }
        }
    }

    /** What a protection mode writes into the row; every field is `null` when the mode keeps nothing. */
    private class Protection(
        val innerKeyAlias: String?,
        val outerKeyAlias: String?,
        val wrappedPassword: ByteArray?,
        val innerIv: ByteArray?,
        val outerIv: ByteArray?,
        val pinSalt: ByteArray?,
        val pinIterations: Int?,
    ) {
        companion object {
            val NONE = Protection(null, null, null, null, null, null, null)
        }
    }

    /** Creates both Keystore keys, asks the user to authenticate, and seals the password under them (D-07, D-08). */
    private suspend fun protectWithDeviceCredential(
        password: CharArray,
        generation: Long,
        innerAlias: String,
        outerAlias: String,
    ): Outcome<Protection, VaultError> {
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
        val sealed = when (val result = sealPassword(password, authenticated, outerKey, generation, ProtectionMode.DEVICE_CREDENTIAL)) {
            is Outcome.Ok -> result.value
            is Outcome.Err -> return result
        }
        return Outcome.Ok(
            Protection(innerAlias, outerAlias, sealed.outer.ciphertext, sealed.inner.iv, sealed.outer.iv, null, null),
        )
    }

    /**
     * Seals the password under a key derived from [pin] with a fresh random salt, then under a new non-auth outer
     * key (D-10, Q2). No auth-bound key exists in this mode and the device prompt is never shown.
     */
    private suspend fun protectWithPin(
        password: CharArray,
        pin: CharArray,
        generation: Long,
        outerAlias: String,
    ): Outcome<Protection, VaultError> {
        val outerKey = when (val made = keys.generateOuter(outerAlias)) {
            is Outcome.Ok -> made.value
            is Outcome.Err -> return made
        }
        val salt = ByteArray(pinPolicy.saltBytes).also { random.nextBytes(it) }
        val innerCipher = try {
            val derived = withContext(Dispatchers.Default) { AppPinProtection.deriveKey(pin, salt, pinPolicy.iterations) }
            PasswordSealing.encryptCipher(derived)
        } catch (e: Exception) {
            rethrowCancellation(e)
            return Outcome.Err(VaultError.StorageFailed(VaultStage.KEY_GENERATION))
        }
        val sealed = when (val result = sealPassword(password, innerCipher, outerKey, generation, ProtectionMode.APP_PIN)) {
            is Outcome.Ok -> result.value
            is Outcome.Err -> return result
        }
        return Outcome.Ok(
            Protection(null, outerAlias, sealed.outer.ciphertext, sealed.inner.iv, sealed.outer.iv, salt, pinPolicy.iterations),
        )
    }

    private suspend fun unlockLocked(secret: UnlockSecret?): Outcome<SigningIdentity, VaultError> {
        val row = when (val read = readRow()) {
            is Outcome.Ok -> read.value ?: return Outcome.Err(VaultError.NoCertificate)
            is Outcome.Err -> return read
        }
        if (row.needsReentry) return Outcome.Err(VaultError.NeedsPasswordReentry)
        // The stored mode decides, never availableModes(): a row sealed under a lock screen the user has since
        // removed is a key-lifecycle matter (D-12), not a reason to refuse here.
        val storedMode = modeOf(row) ?: return Outcome.Err(VaultError.NeedsPasswordReentry)
        // A key the row names but the Keystore no longer holds is the same dead end as an invalidated one (D-12): the
        // password cannot be released, the file is intact, and typing the password again is the repair. Checking here
        // keeps it ahead of the prompt and ahead of the PIN counter, so it costs the user no attempt.
        if (keysVanished(row)) {
            markNeedsReentry(row, "a stored key is gone")
            return Outcome.Err(VaultError.KeyInvalidated)
        }
        return when (val mode = storedMode) {
            ProtectionMode.DEVICE_CREDENTIAL -> unlockWithDeviceCredential(row, mode)
            ProtectionMode.APP_PIN -> releasePin(row, mode, secret) { password, certificateBytes ->
                identityOf(certificateBytes, password, row)
            }
            ProtectionMode.ASK_EACH_TIME -> unlockWithTypedPassword(row, secret)
        }
    }

    private suspend fun unlockWithDeviceCredential(row: CertificateVaultEntity, mode: ProtectionMode): Outcome<SigningIdentity, VaultError> {
        val innerAlias = row.innerKeyAlias
        val innerIv = row.innerIv
        if (innerAlias == null || innerIv == null) return Outcome.Err(VaultError.StorageFailed(VaultStage.UNSEAL))
        val aad = PasswordSealing.aad(row.keyGeneration, mode)

        val joined = when (val opened = openOuterLayer(row, aad)) {
            is Outcome.Ok -> opened.value
            is Outcome.Err -> return opened
        }
        var passwordBytes: ByteArray? = null
        var passwordChars: CharArray? = null
        try {
            val innerCiphertext = innerCiphertextOf(joined, innerIv) ?: return Outcome.Err(VaultError.StorageFailed(VaultStage.UNSEAL))

            val certificateBytes = readCertificate(row) ?: return Outcome.Err(VaultError.StorageFailed(VaultStage.FILE_READ))

            val prepared = when (val made = keys.decryptCipher(innerAlias, innerIv)) {
                is Outcome.Ok -> made.value
                is Outcome.Err -> {
                    if (made.error == VaultError.KeyInvalidated) markNeedsReentry(row, "key invalidated")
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

            return identityOf(certificateBytes, passwordChars, row)
        } finally {
            joined.fill(0)
            passwordBytes?.fill(0)
            passwordChars?.fill('\u0000')
        }
    }

    /**
     * Opens the outer Keystore layer, then the PIN-derived inner layer, with the typed PIN, under D-10's attempt
     * rules. The order is the contract and every step before the derivation costs the user nothing:
     *
     * 1. a row already at the attempt limit is discarded and refused; a row inside its delay is refused with the
     *    time it reopens, and no key is derived;
     * 2. the outer layer is opened and the certificate file is read, so a missing Keystore key or file is a storage
     *    fault and not a wrong PIN;
     * 3. the incremented counter and the attempt time are written, and nothing is derived if that write fails;
     * 4. only then is the key derived and the inner layer opened. A wrong PIN keeps the increment; the right one
     *    resets it. The tenth failure discards the PIN-sealed copy and leaves the file in place.
     *
     * The PIN never leaves this function except as the derived key, and nothing derived from it is kept. On the right
     * PIN, [use] receives the released `.p12` password and the stored file; both are wiped when it returns.
     */
    private suspend fun <T> releasePin(
        row: CertificateVaultEntity,
        mode: ProtectionMode,
        secret: UnlockSecret?,
        use: suspend (password: CharArray, certificateBytes: ByteArray) -> Outcome<T, VaultError>,
    ): Outcome<T, VaultError> {
        val pin = (secret as? UnlockSecret.Pin)?.digits ?: return Outcome.Err(VaultError.SecretRequired)
        if (!AppPinProtection.validate(pin, pinPolicy)) return Outcome.Err(VaultError.PinInvalid)

        val failures = row.pinFailedAttempts
        if (failures >= pinPolicy.maxAttempts) {
            discardPinCopy(row, failures)
            return Outcome.Err(VaultError.PinLockedOut)
        }
        val lastFailure = row.pinLastFailureAt
        if (lastFailure != null) {
            val retryAt = Instant.ofEpochMilli(lastFailure).plus(AppPinProtection.delayAfter(failures))
            if (clock.instant().isBefore(retryAt)) return Outcome.Err(VaultError.PinThrottled(retryAt))
        }

        val innerIv = row.innerIv
        val salt = row.pinSalt
        val iterations = row.pinIterations
        if (innerIv == null || salt == null || iterations == null) return Outcome.Err(VaultError.StorageFailed(VaultStage.UNSEAL))
        val aad = PasswordSealing.aad(row.keyGeneration, mode)

        val joined = when (val opened = openOuterLayer(row, aad)) {
            is Outcome.Ok -> opened.value
            is Outcome.Err -> return opened
        }
        var passwordBytes: ByteArray? = null
        var passwordChars: CharArray? = null
        try {
            val innerCiphertext = innerCiphertextOf(joined, innerIv) ?: return Outcome.Err(VaultError.StorageFailed(VaultStage.UNSEAL))
            val certificateBytes = readCertificate(row) ?: return Outcome.Err(VaultError.StorageFailed(VaultStage.FILE_READ))

            // Persist the attempt before the PIN is checked. If this write fails nothing is checked: failing open
            // here would make the attempt limit bypassable by making the write fail.
            val attempts = failures + 1
            val counted = row.rebuilt(pinFailedAttempts = attempts, pinLastFailureAt = clock.millis())
            try {
                withContext(NonCancellable) { dao.upsert(counted) }
            } catch (e: Exception) {
                rethrowCancellation(e)
                return Outcome.Err(VaultError.StorageFailed(VaultStage.COMMIT))
            }

            passwordBytes = try {
                val derived = withContext(Dispatchers.Default) { AppPinProtection.deriveKey(pin, salt, iterations) }
                PasswordSealing.open(PasswordSealing.decryptCipher(derived, innerIv), PasswordSealing.Sealed(innerIv, innerCiphertext), aad)
            } catch (_: AEADBadTagException) {
                // The only outcome that means "wrong PIN": the key derived from it did not open the seal.
                if (attempts >= pinPolicy.maxAttempts) {
                    discardPinCopy(counted, attempts)
                    return Outcome.Err(VaultError.PinLockedOut)
                }
                return Outcome.Err(VaultError.WrongPin(pinPolicy.maxAttempts - attempts))
            } catch (e: Exception) {
                rethrowCancellation(e)
                return Outcome.Err(VaultError.StorageFailed(VaultStage.UNSEAL))
            }

            try {
                withContext(NonCancellable) { dao.upsert(counted.rebuilt(pinFailedAttempts = 0, pinLastFailureAt = null)) }
            } catch (e: Exception) {
                rethrowCancellation(e)
                logger.warn(TAG, "PIN accepted, the attempt counter could not be reset")
            }
            passwordChars = PasswordSealing.passwordChars(passwordBytes)
                ?: return Outcome.Err(VaultError.StorageFailed(VaultStage.UNSEAL))

            return use(passwordChars, certificateBytes)
        } finally {
            joined.fill(0)
            passwordBytes?.fill(0)
            passwordChars?.fill('\u0000')
        }
    }

    /**
     * Discards the PIN-sealed copy of the password after the last allowed failure (D-10): the sealed password, both
     * initialisation vectors and the PIN inputs are cleared and the row needs the password typed again. The
     * certificate file and the outer Keystore key are left for the re-entry to replace; the counter stays at
     * [attempts] so a repeat call still reports the lock-out. A write that fails is logged and the lock-out is still
     * reported: the counter already stands at the limit, so the next attempt retries the discard.
     */
    private suspend fun discardPinCopy(row: CertificateVaultEntity, attempts: Int) {
        val discarded = row.rebuilt(
            wrappedPassword = null,
            innerIv = null,
            outerIv = null,
            pinSalt = null,
            pinIterations = null,
            pinFailedAttempts = attempts,
            pinLastFailureAt = null,
            needsReentry = true,
        )
        try {
            withContext(NonCancellable) { dao.upsert(discarded) }
            logger.warn(TAG, "too many wrong PINs, the PIN-sealed password was discarded")
        } catch (e: Exception) {
            rethrowCancellation(e)
            logger.warn(TAG, "too many wrong PINs, the PIN-sealed password could not be discarded")
        }
    }

    /** Ask-each-time: nothing is stored, so the typed password opens the stored file entry directly (D-09). */
    private fun unlockWithTypedPassword(row: CertificateVaultEntity, secret: UnlockSecret?): Outcome<SigningIdentity, VaultError> {
        val typed = (secret as? UnlockSecret.Password)?.chars ?: return Outcome.Err(VaultError.SecretRequired)
        val certificateBytes = readCertificate(row) ?: return Outcome.Err(VaultError.StorageFailed(VaultStage.FILE_READ))
        return identityOf(certificateBytes, typed, row)
    }

    /** The outer-layer plaintext (`inner_iv || inner ciphertext`) of [row]. The caller wipes it. */
    private fun openOuterLayer(row: CertificateVaultEntity, aad: ByteArray): Outcome<ByteArray, VaultError> {
        val outerAlias = row.outerKeyAlias
        val wrapped = row.wrappedPassword
        val outerIv = row.outerIv
        if (outerAlias == null || wrapped == null || outerIv == null) return Outcome.Err(VaultError.StorageFailed(VaultStage.UNSEAL))
        val outerKey = keys.key(outerAlias) ?: return Outcome.Err(VaultError.StorageFailed(VaultStage.UNSEAL))
        return try {
            Outcome.Ok(PasswordSealing.open(PasswordSealing.decryptCipher(outerKey, outerIv), PasswordSealing.Sealed(outerIv, wrapped), aad))
        } catch (e: Exception) {
            rethrowCancellation(e)
            Outcome.Err(VaultError.StorageFailed(VaultStage.UNSEAL))
        }
    }

    /** The inner ciphertext after the leading [innerIv] of [joined], or `null` when [joined] does not start with it. */
    private fun innerCiphertextOf(joined: ByteArray, innerIv: ByteArray): ByteArray? =
        if (joined.size <= innerIv.size || !joined.copyOfRange(0, innerIv.size).contentEquals(innerIv)) {
            null
        } else {
            joined.copyOfRange(innerIv.size, joined.size)
        }

    /** The stored certificate file of [row], or `null` when it cannot be read. */
    private fun readCertificate(row: CertificateVaultEntity): ByteArray? = try {
        files.read(row.fileName)
    } catch (e: Exception) {
        rethrowCancellation(e)
        null
    }

    private fun identityOf(certificateBytes: ByteArray, password: CharArray, row: CertificateVaultEntity): Outcome<SigningIdentity, VaultError> =
        when (val identity = CertificateInspector.identity(certificateBytes, password, row.entryAlias)) {
            is Outcome.Ok -> Outcome.Ok(identity.value)
            is Outcome.Err -> Outcome.Err(VaultError.Certificate(identity.error))
        }

    private suspend fun refreshLocked() {
        val row = try {
            dao.get()
        } catch (e: Exception) {
            rethrowCancellation(e)
            null
        } ?: return
        if (row.needsReentry) return
        val mode = modeOf(row) ?: return
        if (mode == ProtectionMode.ASK_EACH_TIME) return
        if (keysVanished(row)) {
            markNeedsReentry(row, "a stored key is gone")
            return
        }
        if (mode == ProtectionMode.DEVICE_CREDENTIAL) {
            val alias = row.innerKeyAlias ?: return
            val iv = row.innerIv ?: return
            // The same port call unlock uses: initialising the cipher is where the platform reports a permanently
            // invalidated key, and it shows no prompt. The cipher itself is never used.
            val probe = keys.decryptCipher(alias, iv)
            if (probe is Outcome.Err && probe.error == VaultError.KeyInvalidated) markNeedsReentry(row, "key invalidated")
        }
    }

    private suspend fun reenterLocked(password: CharArray, mode: ProtectionMode, pin: CharArray?): Outcome<CertificateSummary, VaultError> {
        if (mode !in availableModes()) return Outcome.Err(VaultError.ModeUnavailable)
        if (mode == ProtectionMode.APP_PIN && (pin == null || !AppPinProtection.validate(pin, pinPolicy))) {
            return Outcome.Err(VaultError.PinInvalid)
        }
        val row = when (val read = readRow()) {
            is Outcome.Ok -> read.value ?: return Outcome.Err(VaultError.NoCertificate)
            is Outcome.Err -> return read
        }
        // Nothing is created before the password is proven against the stored file, so a wrong one changes nothing.
        val certificateBytes = readCertificate(row) ?: return Outcome.Err(VaultError.StorageFailed(VaultStage.FILE_READ))
        when (val verified = CertificateInspector.identity(certificateBytes, password, row.entryAlias)) {
            is Outcome.Ok -> Unit
            is Outcome.Err -> return Outcome.Err(VaultError.Certificate(verified.error))
        }
        return resealLocked(row, password, mode, pin)
    }

    private suspend fun switchLocked(secret: UnlockSecret): Outcome<Unit, VaultError> {
        val row = when (val read = readRow()) {
            is Outcome.Ok -> read.value ?: return Outcome.Err(VaultError.NoCertificate)
            is Outcome.Err -> return read
        }
        if (row.needsReentry) return Outcome.Err(VaultError.NeedsPasswordReentry)
        val mode = modeOf(row) ?: return Outcome.Err(VaultError.NeedsPasswordReentry)
        // Checked before anything is counted or created, so a phone without a lock screen leaves the row as it was.
        if (mode == ProtectionMode.DEVICE_CREDENTIAL || !deviceSecurity.isDeviceSecure()) return Outcome.Err(VaultError.ModeUnavailable)
        if (keysVanished(row)) {
            markNeedsReentry(row, "a stored key is gone")
            return Outcome.Err(VaultError.KeyInvalidated)
        }
        val moved = when (mode) {
            ProtectionMode.APP_PIN -> releasePin(row, mode, secret) { password, _ ->
                resealLocked(row, password, ProtectionMode.DEVICE_CREDENTIAL, null)
            }
            ProtectionMode.ASK_EACH_TIME -> {
                val typed = (secret as? UnlockSecret.Password)?.chars ?: return Outcome.Err(VaultError.SecretRequired)
                val certificateBytes = readCertificate(row) ?: return Outcome.Err(VaultError.StorageFailed(VaultStage.FILE_READ))
                when (val verified = CertificateInspector.identity(certificateBytes, typed, row.entryAlias)) {
                    is Outcome.Ok -> resealLocked(row, typed, ProtectionMode.DEVICE_CREDENTIAL, null)
                    is Outcome.Err -> Outcome.Err(VaultError.Certificate(verified.error))
                }
            }
            ProtectionMode.DEVICE_CREDENTIAL -> Outcome.Err(VaultError.ModeUnavailable)
        }
        return when (moved) {
            is Outcome.Ok -> Outcome.Ok(Unit)
            is Outcome.Err -> moved
        }
    }

    /**
     * Seals [password] under [mode] in a new key generation and points the row at it, keeping the certificate file,
     * the chosen entry and the metadata of [previous]. The PIN columns, the attempt counter and the re-entry flag
     * start clean. Only keys are removed afterwards (the previous generation's) or on failure (the new one's): the
     * file name is shared by both generations and must survive.
     */
    private suspend fun resealLocked(
        previous: CertificateVaultEntity,
        password: CharArray,
        mode: ProtectionMode,
        pin: CharArray?,
    ): Outcome<CertificateSummary, VaultError> {
        val generation = nextGeneration(previous)
        val innerAlias = PasswordSealing.innerAlias(generation)
        val outerAlias = PasswordSealing.outerAlias(generation)

        var committed = false
        try {
            val protection = when (val made = protect(mode, password, pin, generation, innerAlias, outerAlias)) {
                is Outcome.Ok -> made.value
                is Outcome.Err -> return made
            }
            val row = CertificateVaultEntity(
                id = previous.id,
                fileName = previous.fileName,
                fileGeneration = previous.fileGeneration,
                keyGeneration = generation,
                protectionMode = mode.name,
                innerKeyAlias = protection.innerKeyAlias,
                outerKeyAlias = protection.outerKeyAlias,
                wrappedPassword = protection.wrappedPassword,
                innerIv = protection.innerIv,
                outerIv = protection.outerIv,
                pinSalt = protection.pinSalt,
                pinIterations = protection.pinIterations,
                pinFailedAttempts = 0,
                pinLastFailureAt = null,
                needsReentry = false,
                entryAlias = previous.entryAlias,
                holderName = previous.holderName,
                rucCandidates = previous.rucCandidates,
                notBefore = previous.notBefore,
                notAfter = previous.notAfter,
                importedAt = previous.importedAt,
            )
            committed = writePointer(row)
            if (!committed) return Outcome.Err(VaultError.StorageFailed(VaultStage.COMMIT))
        } finally {
            if (!committed) {
                keys.delete(innerAlias)
                keys.delete(outerAlias)
            }
        }
        discardKeys(previous)
        logger.info(TAG, "password sealed again as generation $generation")
        return Outcome.Ok(summaryOfRow(previous))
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
        discardKeys(row)
    }

    /** Deletes only the keys [row] pointed at. The file stays: re-entry and the upgrade keep it under the new generation. */
    private fun discardKeys(row: CertificateVaultEntity) {
        row.innerKeyAlias?.let { keys.delete(it) }
        row.outerKeyAlias?.let { keys.delete(it) }
    }

    private suspend fun markNeedsReentry(row: CertificateVaultEntity, reason: String) {
        try {
            withContext(NonCancellable) { dao.upsert(row.rebuilt(needsReentry = true)) }
            logger.warn(TAG, "$reason, password must be entered again")
        } catch (e: Exception) {
            rethrowCancellation(e)
            logger.warn(TAG, "$reason, the row could not be marked")
        }
    }

    /**
     * `true` when a Keystore key [row] names is not there any more (D-12). A key is counted as gone only when it can
     * neither be read nor found in the alias list. Both lookups also answer "nothing" when the Keystore itself
     * fails, so a transient fault can read as a vanished key; the cost is one password re-entry, with the file kept.
     */
    private fun keysVanished(row: CertificateVaultEntity): Boolean {
        if (modeOf(row) == ProtectionMode.ASK_EACH_TIME) return false
        return listOfNotNull(row.innerKeyAlias, row.outerKeyAlias).any { alias -> keys.key(alias) == null && alias !in keys.aliases() }
    }

    private fun stateOf(row: CertificateVaultEntity): VaultState {
        val summary = summaryOfRow(row)
        val mode = modeOf(row)
        // A stored mode this build does not know is treated as unusable until the password is entered again.
        return if (row.needsReentry || mode == null) VaultState.NeedsReentry(summary) else VaultState.Ready(summary, mode)
    }

    private fun modeOf(row: CertificateVaultEntity): ProtectionMode? = ProtectionMode.entries.firstOrNull { it.name == row.protectionMode }

    private fun summaryOfRow(row: CertificateVaultEntity) = CertificateSummary(
        holderName = row.holderName,
        notBefore = Instant.ofEpochMilli(row.notBefore),
        notAfter = Instant.ofEpochMilli(row.notAfter),
        rucCandidates = row.rucCandidates.split(',').filter { it.isNotEmpty() }.toSet(),
    )

    private fun summaryOf(candidate: CertificateCandidate) =
        CertificateSummary(candidate.holderName, candidate.notBefore, candidate.notAfter, candidate.rucCandidates)

    private fun rethrowCancellation(e: Exception) {
        if (e is CancellationException) throw e
    }

    /** [this] with the given columns replaced; the entity has no `copy` on purpose, so every other column is carried over. */
    private fun CertificateVaultEntity.rebuilt(
        wrappedPassword: ByteArray? = this.wrappedPassword,
        innerIv: ByteArray? = this.innerIv,
        outerIv: ByteArray? = this.outerIv,
        pinSalt: ByteArray? = this.pinSalt,
        pinIterations: Int? = this.pinIterations,
        pinFailedAttempts: Int = this.pinFailedAttempts,
        pinLastFailureAt: Long? = this.pinLastFailureAt,
        needsReentry: Boolean = this.needsReentry,
    ) = CertificateVaultEntity(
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
        needsReentry = needsReentry,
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
