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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.PrivateKey
import java.security.UnrecoverableKeyException
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.time.Clock
import java.time.Instant
import java.util.Collections
import javax.security.auth.x500.X500Principal

/**
 * Opens a PKCS#12 file and picks the entries that can sign (SETUP-05, SETUP-06, SETUP-07).
 *
 * The store is always opened with `KeyStore.getInstance("PKCS12")` and no provider argument, so it
 * is the platform's own parser that runs: SunJSSE on the JVM, the platform BouncyCastle on ART.
 * Every failure to open it goes through [Pkcs12FailureClassifier]; no exception leaves this object
 * and none is carried in a result.
 *
 * The caller owns [password] and wipes it afterwards. Nothing here keeps it.
 */
object CertificateInspector {

    /** The largest store opened; anything bigger is refused before the platform parser sees it (T-04-13). */
    const val MAX_STORE_BYTES: Int = 1_048_576

    /**
     * The entries of [store] that may sign, ordered for display; or the one reason none may.
     *
     * This is decision D-14 (SETUP-06) applied to every entry the store lists, never to a presumed
     * first one. An entry survives three stages in turn:
     *
     *  1. **Key.** It is a key entry whose private key is RSA, whose certificate's public key is
     *     RSA with a 2048-bit modulus (AGENTS.md section 6.2: the signer refuses any other size),
     *     and whose `keyUsage` is absent or allows `digitalSignature` or `nonRepudiation`.
     *     Certificate-only entries, which a store commonly holds for the authority's chain, are not
     *     keys and never count as a failure of this stage.
     *  2. **Validity.** [clock] now lies in `[notBefore, notAfter)`.
     *  3. **RUC.** When [issuerRuc] is known the certificate carries it ([RucInCertificate]); when it
     *     is `null` (a certificate imported before the issuer form, D-04) the stage is skipped.
     *
     * When nothing survives, the error names the first stage that emptied the set, so the reason is
     * always the earliest one the user can act on: [CertificateError.NoUsableKey], then
     * [CertificateError.Expired] or [CertificateError.NotYetValid], then
     * [CertificateError.RucMismatch]. If the validity stage is what emptied the set and entries
     * failed it both ways, [CertificateError.Expired] is reported.
     *
     * With exactly one survivor the caller may use it without asking; with several they are ordered
     * by holder name, then by latest `notAfter` first, then by alias for a stable result.
     */
    fun inspect(
        store: ByteArray,
        password: CharArray,
        issuerRuc: String?,
        clock: Clock,
    ): Outcome<List<CertificateCandidate>, CertificateError> {
        val keyStore = when (val opened = open(store, password)) {
            is Outcome.Ok -> opened.value
            is Outcome.Err -> return opened
        }
        return try {
            val now = clock.instant()
            val keys = ArrayList<CertificateCandidate>()
            for (alias in Collections.list(keyStore.aliases())) {
                if (!keyStore.isKeyEntry(alias)) continue
                val certificate = keyStore.getCertificate(alias) as? X509Certificate ?: continue
                if (!canSign(keyStore, alias, password, certificate)) continue
                keys.add(candidateOf(alias, certificate))
            }
            if (keys.isEmpty()) return Outcome.Err(CertificateError.NoUsableKey)

            val current = keys.filter { !now.isBefore(it.notBefore) && now.isBefore(it.notAfter) }
            if (current.isEmpty()) return Outcome.Err(validityError(keys, now))

            val survivors = if (issuerRuc == null) current else current.filter { issuerRuc in it.rucCandidates }
            if (survivors.isEmpty()) return Outcome.Err(CertificateError.RucMismatch)

            Outcome.Ok(survivors.sortedWith(DISPLAY_ORDER))
        } catch (_: Exception) {
            Outcome.Err(CertificateError.UnsupportedFormat)
        }
    }

    /**
     * The [SigningIdentity] of exactly the entry [entryAlias], which should be the alias of a
     * [CertificateCandidate] that [inspect] returned for the same [store].
     */
    fun identity(
        store: ByteArray,
        password: CharArray,
        entryAlias: String,
    ): Outcome<SigningIdentity, CertificateError> {
        val keyStore = when (val opened = open(store, password)) {
            is Outcome.Ok -> opened.value
            is Outcome.Err -> return opened
        }
        return try {
            if (!keyStore.isKeyEntry(entryAlias)) return Outcome.Err(CertificateError.EntryNotFound)
            val key = keyStore.getKey(entryAlias, password) as? PrivateKey
                ?: return Outcome.Err(CertificateError.NoUsableKey)
            val certificate = keyStore.getCertificate(entryAlias) as? X509Certificate
                ?: return Outcome.Err(CertificateError.NoUsableKey)
            Outcome.Ok(SigningIdentity(key, certificate))
        } catch (_: UnrecoverableKeyException) {
            Outcome.Err(CertificateError.WrongPassword)
        } catch (_: Exception) {
            Outcome.Err(CertificateError.UnsupportedFormat)
        }
    }

    private fun open(store: ByteArray, password: CharArray): Outcome<KeyStore, CertificateError> {
        if (store.size > MAX_STORE_BYTES) return Outcome.Err(CertificateError.TooLarge)
        return try {
            val keyStore = KeyStore.getInstance("PKCS12")
            keyStore.load(ByteArrayInputStream(store), password)
            Outcome.Ok(keyStore)
        } catch (e: Exception) {
            Outcome.Err(Pkcs12FailureClassifier.classify(e, store))
        }
    }

    /** Stage 1: an RSA-2048 private key whose certificate allows signing. A key that cannot be read does not qualify. */
    private fun canSign(keyStore: KeyStore, alias: String, password: CharArray, certificate: X509Certificate): Boolean {
        val publicKey = certificate.publicKey as? RSAPublicKey ?: return false
        if (publicKey.modulus.bitLength() != REQUIRED_KEY_BITS) return false
        val usage = certificate.keyUsage
        if (usage != null && !usage.getOrElse(DIGITAL_SIGNATURE_BIT) { false } && !usage.getOrElse(NON_REPUDIATION_BIT) { false }) {
            return false
        }
        return try {
            keyStore.getKey(alias, password) is RSAPrivateKey
        } catch (_: GeneralSecurityException) {
            false
        }
    }

    /** Why every usable key fell at the validity stage: expired if any did, else not yet valid. */
    private fun validityError(keys: List<CertificateCandidate>, now: Instant): CertificateError {
        val expired = keys.filter { !now.isBefore(it.notAfter) }
        if (expired.isNotEmpty()) return CertificateError.Expired(expired.maxOf { it.notAfter })
        return CertificateError.NotYetValid(keys.minOf { it.notBefore })
    }

    private fun candidateOf(alias: String, certificate: X509Certificate): CertificateCandidate = CertificateCandidate(
        entryAlias = alias,
        holderName = holderName(certificate),
        notBefore = certificate.notBefore.toInstant(),
        notAfter = certificate.notAfter.toInstant(),
        rucCandidates = RucInCertificate.candidates(certificate),
    )

    /**
     * The subject common name, or the whole RFC 2253 subject when there is none. The name is read
     * from `X500Principal.getName(RFC2253)` and its RDNs are split here, honouring the escapes that
     * format defines, so a comma or a plus sign inside a name does not cut it short.
     */
    private fun holderName(certificate: X509Certificate): String {
        val subject = certificate.subjectX500Principal.getName(X500Principal.RFC2253)
        return commonName(subject)?.takeIf { it.isNotBlank() } ?: subject
    }

    private fun commonName(rfc2253: String): String? {
        var start = 0
        var escaped = false
        for (index in 0..rfc2253.length) {
            val atEnd = index == rfc2253.length
            val separator = !atEnd && !escaped && (rfc2253[index] == ',' || rfc2253[index] == '+')
            if (atEnd || separator) {
                attributeValue(rfc2253.substring(start, index), "CN")?.let { return it }
                start = index + 1
                escaped = false
            } else {
                escaped = !escaped && rfc2253[index] == '\\'
            }
        }
        return null
    }

    /** The unescaped value of [attribute] in one `type=value` pair, or `null` for another attribute type. */
    private fun attributeValue(pair: String, attribute: String): String? {
        val equals = pair.indexOf('=')
        if (equals < 0 || !pair.substring(0, equals).trim().equals(attribute, ignoreCase = true)) return null
        return unescape(pair.substring(equals + 1))
    }

    /** Resolves `\x` escapes and `\XX` hexadecimal pairs, which carry the bytes of UTF-8 text. */
    private fun unescape(value: String): String {
        val text = StringBuilder()
        val pending = ByteArrayOutputStream()
        fun flush() {
            if (pending.size() > 0) {
                text.append(String(pending.toByteArray(), Charsets.UTF_8))
                pending.reset()
            }
        }
        var index = 0
        while (index < value.length) {
            val c = value[index]
            if (c == '\\' && index + 1 < value.length) {
                val hex = if (index + 2 < value.length) value.substring(index + 1, index + 3).toIntOrNull(HEX_RADIX) else null
                if (hex != null && value[index + 1].isHexDigit() && value[index + 2].isHexDigit()) {
                    pending.write(hex)
                    index += HEX_ESCAPE_LENGTH
                } else {
                    flush()
                    text.append(value[index + 1])
                    index += 2
                }
            } else {
                flush()
                text.append(c)
                index += 1
            }
        }
        flush()
        return text.toString().trim()
    }

    private fun Char.isHexDigit(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

    private val DISPLAY_ORDER: Comparator<CertificateCandidate> =
        compareBy<CertificateCandidate> { it.holderName }
            .thenByDescending { it.notAfter }
            .thenBy { it.entryAlias }

    private const val REQUIRED_KEY_BITS = 2048
    private const val DIGITAL_SIGNATURE_BIT = 0
    private const val NON_REPUDIATION_BIT = 1
    private const val HEX_RADIX = 16
    private const val HEX_ESCAPE_LENGTH = 3
}
