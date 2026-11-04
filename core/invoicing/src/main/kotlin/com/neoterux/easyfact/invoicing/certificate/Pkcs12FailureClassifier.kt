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

import java.io.IOException
import java.security.InvalidAlgorithmParameterException
import java.security.InvalidKeyException
import java.security.NoSuchAlgorithmException
import java.security.NoSuchProviderException
import java.security.UnrecoverableKeyException
import java.security.cert.CertificateException
import java.util.Collections
import java.util.IdentityHashMap
import javax.crypto.BadPaddingException

/**
 * Tells "the password is wrong" apart from "this file cannot be read here" after a PKCS#12 load
 * failed (decision D-15, SETUP-07).
 *
 * The platform reports both as an `IOException`, so the exception type alone cannot separate them.
 * Two independent signals are combined, and the verdict does not depend on the text of an exception,
 * which varies by platform and may quote key or file details. The one exception is [MAC_REFUSAL_PREFIX],
 * a fixed constant the Android BouncyCastle provider starts its message with when it could not construct
 * the MAC at all (see "Measured shapes"); the message is compared against that prefix and is never stored,
 * logged or returned.
 *
 *  1. **The MAC digest in the file.** [Der.pfxMacDigestOid] reads it from the bytes. A MAC whose
 *     digest is SHA-1 or one of the SHA-2 family is one every supported platform can verify, so a
 *     failure there can be a wrong password. Anything else (PBMAC1, an unknown identifier, bytes
 *     that are not a PFX, a truncated file) cannot be verified, so no password would help.
 *  2. **The cause chain.** A missing algorithm, provider or unusable key anywhere in the chain
 *     means the platform could not process the file. A failure that is an `IOException` with
 *     no cause at all, or one caused by the platform's "key could not be recovered" family, is
 *     the shape of a wrong password.
 *
 * Measured shapes: on API 31 a store protected with AES and a SHA-256 MAC is refused with an
 * `IOException` that has **no cause** and whose message starts with `error constructing MAC` (the cause is
 * flattened into the text; measured by plan 04-15 on the device matrix, with the right and the wrong
 * password alike, because the MAC is never reached). Without the message that shape is the same as the
 * Android wrong-password shape below, and the user would be told their correct password is wrong, so it
 * is recognised by [MAC_REFUSAL_PREFIX]. On JDK 25 a store with a MAC
 * algorithm it does not know fails with an `IOException` caused by a `NoSuchAlgorithmException`
 * (unsupported). A wrong password is an `IOException` alone on the Android BouncyCastle provider
 * and an `IOException` caused by an `UnrecoverableKeyException` on the JDK (wrong password).
 *
 * What this cannot do: a corrupted file that still has a SHA-1 or SHA-2 MAC is indistinguishable
 * from a wrong password and is reported as one. The proof per Android level is the device matrix
 * (plan 04-15), not a JVM run; API 32 and 33, and a genuine PBMAC1 store on Android, are
 * unmeasured (open question Q7).
 */
object Pkcs12FailureClassifier {

    /** SHA-1, SHA-224, SHA-256, SHA-384 and SHA-512: the MAC digests a supported platform verifies. */
    private val KNOWN_MAC_DIGESTS: Set<String> = setOf(
        "1.3.14.3.2.26",
        "2.16.840.1.101.3.4.2.4",
        "2.16.840.1.101.3.4.2.1",
        "2.16.840.1.101.3.4.2.2",
        "2.16.840.1.101.3.4.2.3",
    )

    /** How many links of a cause chain are followed. */
    private const val MAX_CHAIN = 8

    /** How the Android BouncyCastle PKCS#12 loader starts the message of an `IOException` when the MAC could not be constructed. */
    private const val MAC_REFUSAL_PREFIX = "error constructing MAC"

    /**
     * The reason [failure], raised while loading [store], is reported to the user. Only
     * [CertificateError.WrongPassword] or [CertificateError.UnsupportedFormat] is returned.
     */
    fun classify(failure: Throwable, store: ByteArray): CertificateError {
        val oid = Der.pfxMacDigestOid(store)
        if (oid == null || oid !in KNOWN_MAC_DIGESTS) return CertificateError.UnsupportedFormat

        val causes = causesOf(failure)
        if ((listOf(failure) + causes).any(::isMissingCapability)) return CertificateError.UnsupportedFormat

        if ((listOf(failure) + causes).any(::isMacRefusal)) return CertificateError.UnsupportedFormat

        val looksLikeWrongPassword = failure is IOException && (causes.isEmpty() || causes.any(::isKeyRecoveryFailure))
        return if (looksLikeWrongPassword) CertificateError.WrongPassword else CertificateError.UnsupportedFormat
    }

    /** The causes of [failure], nearest first, at most [MAX_CHAIN] of them, each visited once. */
    private fun causesOf(failure: Throwable): List<Throwable> {
        val seen: MutableSet<Throwable> = Collections.newSetFromMap(IdentityHashMap())
        seen.add(failure)
        val chain = ArrayList<Throwable>()
        var next = failure.cause
        while (next != null && chain.size < MAX_CHAIN && seen.add(next)) {
            chain.add(next)
            next = next.cause
        }
        return chain
    }

    private fun isMissingCapability(error: Throwable): Boolean =
        error is NoSuchAlgorithmException ||
            error is NoSuchProviderException ||
            error is InvalidKeyException ||
            error is InvalidAlgorithmParameterException ||
            error is CertificateException

    /**
     * The Android BouncyCastle provider could not build the MAC (the platform lacks the MAC algorithm or key type the
     * file uses). A wrong password is a different message there, so this is never a password failure. Only the start
     * of the message is compared, against a constant; the text itself is not kept.
     */
    private fun isMacRefusal(error: Throwable): Boolean = error is IOException && error.message?.startsWith(MAC_REFUSAL_PREFIX) == true

    /** `AEADBadTagException` is a [BadPaddingException], so one check covers both. */
    private fun isKeyRecoveryFailure(error: Throwable): Boolean =
        error is UnrecoverableKeyException || error is BadPaddingException
}
