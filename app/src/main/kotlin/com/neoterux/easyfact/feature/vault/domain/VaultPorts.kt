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

import com.neoterux.easyfact.invoicing.result.Outcome
import javax.crypto.Cipher
import javax.crypto.SecretKey

/**
 * The Keystore as the vault sees it. The platform implementation talks to the Android Keystore; the vault and its
 * tests see only this port, so no platform exception type crosses it.
 */
interface VaultKeys {

    /**
     * Creates an AES-256 key under [alias] that needs the phone's biometric or lock-screen credential for every
     * use. Fails with [VaultError.NoSecureLockScreen] when the phone has none.
     */
    fun generateInner(alias: String): Outcome<SecretKey, VaultError>

    /** Creates an AES-256 key under [alias] that needs no authentication; it never leaves the device. */
    fun generateOuter(alias: String): Outcome<SecretKey, VaultError>

    /** The key stored under [alias], or `null` when there is none. */
    fun key(alias: String): SecretKey?

    /**
     * An AES/GCM decrypt cipher initialised with the key under [alias] and [iv], ready to be handed to the device
     * prompt. This is the one place a permanently invalidated key is detected: the platform implementation
     * catches the platform's key-permanently-invalidated exception and returns [VaultError.KeyInvalidated].
     */
    fun decryptCipher(alias: String, iv: ByteArray): Outcome<Cipher, VaultError>

    /** Removes the key under [alias]; a no-op when there is none. */
    fun delete(alias: String)

    /** Every key alias the app holds. */
    fun aliases(): Set<String>
}

/** What a device authentication ended with. */
sealed interface AuthResult {

    /** The user authenticated; [cipher] is the one passed in, now usable. */
    class Authenticated(val cipher: Cipher) : AuthResult

    /** The user dismissed the prompt. */
    data object Cancelled : AuthResult

    /** The platform refuses further attempts for now. */
    data object LockedOut : AuthResult

    /** The platform cannot show the prompt. */
    data object Unavailable : AuthResult
}

/** Why the prompt is shown, so its text can say what is about to happen. */
enum class AuthPurpose { SEAL_PASSWORD, UNLOCK_FOR_SIGNING }

/** The device prompt (biometric or lock-screen credential) that authorises one use of an auth-bound key. */
fun interface DeviceAuthenticator {
    suspend fun authenticate(cipher: Cipher, purpose: AuthPurpose): AuthResult
}

/** The certificate directory under the no-backup files directory, as plain names and bytes. */
interface CertificateFiles {

    /** Writes [bytes] under [name] so that a reader sees either nothing or all of them; `false` on failure. */
    fun writeAtomically(name: String, bytes: ByteArray): Boolean

    /** The bytes stored under [name], or `null`. */
    fun read(name: String): ByteArray?

    /** Removes [name]; a no-op when there is none. */
    fun delete(name: String)

    /** Every name in the directory, temporary files included. */
    fun list(): Set<String>
}

/** Whether the phone has a secure lock screen, which decides which protection modes the vault offers (D-09). */
fun interface DeviceSecurity {
    fun isDeviceSecure(): Boolean
}
