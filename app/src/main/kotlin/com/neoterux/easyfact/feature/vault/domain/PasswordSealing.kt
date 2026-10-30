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

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The sealing primitives of the vault: AES-256-GCM with associated data, the names of the Keystore aliases and of
 * the certificate file, and the wiping conversions between a password and its bytes.
 *
 * The associated data binds a sealed blob to the vault format, the key generation and the protection mode, so a
 * blob lifted from another generation or another mode fails to open (threat T-04-23).
 */
object PasswordSealing {

    /** The vault format; part of every blob's associated data and of every Keystore alias. */
    const val FORMAT: String = "easyfact.vault.v1"

    private const val ALIAS_PREFIX = "easyfact.vault."
    private const val INNER_PREFIX = "easyfact.vault.inner."
    private const val OUTER_PREFIX = "easyfact.vault.outer."
    private const val FILE_PREFIX = "certificate-"
    private const val FILE_SUFFIX = ".p12"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128

    /** An AES-GCM result: the initialisation vector the cipher chose, and the ciphertext with its tag. */
    class Sealed(val iv: ByteArray, val ciphertext: ByteArray) {
        override fun toString(): String = "Sealed(redacted)"
    }

    /** The associated data for generation [generation] sealed under [mode]: `format|generation|mode`. */
    fun aad(generation: Long, mode: ProtectionMode): ByteArray = "$FORMAT|$generation|${mode.name}".toByteArray(Charsets.UTF_8)

    /**
     * An encrypt cipher on [key]. No initialisation vector is supplied: the Keystore refuses a caller-chosen one,
     * so the cipher picks it and [seal] reads it back.
     */
    fun encryptCipher(key: SecretKey): Cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key) }

    /** A decrypt cipher on [key] for the initialisation vector [iv]. */
    fun decryptCipher(key: SecretKey, iv: ByteArray): Cipher =
        Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv)) }

    /** Encrypts [plaintext] with [cipher] (an encrypt cipher that has not been used) bound to [aad]. */
    fun seal(cipher: Cipher, plaintext: ByteArray, aad: ByteArray): Sealed {
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)
        return Sealed(cipher.iv, ciphertext)
    }

    /**
     * Decrypts [sealed] with [cipher] (a decrypt cipher that has not been used) bound to [aad]. The cipher must have
     * been built for the same initialisation vector as [sealed]; a mismatch is refused rather than decrypted.
     * Throws a `GeneralSecurityException` when the blob or the associated data was altered.
     */
    fun open(cipher: Cipher, sealed: Sealed, aad: ByteArray): ByteArray {
        val actual: ByteArray? = cipher.iv
        require(actual == null || actual.contentEquals(sealed.iv)) { "cipher and sealed blob disagree on the initialisation vector" }
        cipher.updateAAD(aad)
        return cipher.doFinal(sealed.ciphertext)
    }

    /** The UTF-8 bytes of [password], or `null` when it cannot be encoded. The intermediate buffer is wiped. */
    fun passwordBytes(password: CharArray): ByteArray? {
        val encoded: ByteBuffer = try {
            Charsets.UTF_8.newEncoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .encode(CharBuffer.wrap(password))
        } catch (_: CharacterCodingException) {
            return null
        }
        val out = ByteArray(encoded.remaining())
        encoded.get(out)
        encoded.array().fill(0)
        return out
    }

    /** The characters of the UTF-8 [bytes], or `null` when they are not valid UTF-8. The intermediate buffer is wiped. */
    fun passwordChars(bytes: ByteArray): CharArray? {
        val decoded: CharBuffer = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
        } catch (_: CharacterCodingException) {
            return null
        }
        val out = CharArray(decoded.remaining())
        decoded.get(out)
        decoded.array().fill('\u0000')
        return out
    }

    /** The alias of the auth-bound key of generation [n]. */
    fun innerAlias(n: Long): String = "$INNER_PREFIX$n"

    /** The alias of the non-auth key of generation [n]. */
    fun outerAlias(n: Long): String = "$OUTER_PREFIX$n"

    /** The file name of generation [n]. */
    fun fileName(n: Long): String = "$FILE_PREFIX$n$FILE_SUFFIX"

    /** `true` for every alias this vault could have created, whatever its generation. */
    fun isVaultAlias(alias: String): Boolean = alias.startsWith(ALIAS_PREFIX)

    /** The generation a vault key alias carries, or `null` for any other alias. */
    fun generationOfAlias(alias: String): Long? = when {
        alias.startsWith(INNER_PREFIX) -> alias.removePrefix(INNER_PREFIX).toLongOrNull()
        alias.startsWith(OUTER_PREFIX) -> alias.removePrefix(OUTER_PREFIX).toLongOrNull()
        else -> null
    }

    /** The generation a certificate file name carries, or `null` for any other name (a temporary file, say). */
    fun generationOfFile(name: String): Long? =
        if (name.startsWith(FILE_PREFIX) && name.endsWith(FILE_SUFFIX)) {
            name.removePrefix(FILE_PREFIX).removeSuffix(FILE_SUFFIX).toLongOrNull()
        } else {
            null
        }
}
