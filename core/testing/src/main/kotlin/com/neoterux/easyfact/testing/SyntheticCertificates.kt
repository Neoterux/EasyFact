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

package com.neoterux.easyfact.testing

import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.DERPrintableString
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.DERUTF8String
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.X500NameBuilder
import org.bouncycastle.asn1.pkcs.MacData
import org.bouncycastle.asn1.pkcs.Pfx
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.DigestInfo
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Security
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.util.Date

/**
 * The issuer-name variants a synthetic certificate can carry. They exist because the issuer
 * name is the part of the signature most likely to differ between what a certificate holds and
 * what the signed document must say (research Pitfall 5).
 */
enum class IssuerShape {
    /** Country, organization and common name only. */
    PLAIN,

    /** Adds OID 2.5.4.97 (organizationIdentifier) encoded as a `UTF8String`; renders as `#0c...`. */
    ORGANIZATION_IDENTIFIER_UTF8,

    /** Adds OID 2.5.4.97 encoded as a `PrintableString`; renders as `#13...`. */
    ORGANIZATION_IDENTIFIER_PRINTABLE,

    /** A common name containing non-ASCII letters, to prove they survive a PKCS#12 round trip. */
    NON_ASCII,
}

/**
 * Which cryptographic parameters protect a PKCS#12 store. A certificate file produced by an older
 * tool uses [LEGACY_PBE] (SHA-1 with Triple DES and RC2); one produced by a current JDK uses
 * [MODERN_AES] (PBES2 with AES and a SHA-256 MAC). Whether Android API 31 can open both is an
 * open question, and this switch is what makes it testable on a device.
 */
enum class Pkcs12Encoding { LEGACY_PBE, MODERN_AES }

/**
 * Where a synthetic signing certificate carries an identification number. Real certificate
 * authorities disagree about the location and nothing authoritative documents it (research A1), so
 * the matcher must not depend on one; each variant here is a placement it has to cope with. The
 * extension variants use OIDs under the documentation arc of RFC 5612 (see
 * [SyntheticCertificates.EXTENSION_TEXT_OID] and [SyntheticCertificates.EXTENSION_NESTED_OID]),
 * never an OID that belongs to a real authority.
 */
enum class RucPlacement {
    /** The subject carries a `serialNumber` attribute (OID 2.5.4.5) holding a `PrintableString`. */
    SUBJECT_SERIAL_NUMBER,

    /** The subject common name is `<holder> RUC <number>`. */
    SUBJECT_COMMON_NAME_TEXT,

    /** A non-critical extension whose value is a `UTF8String` `RUC:<number>`. */
    EXTENSION_UTF8,

    /** A non-critical extension whose value is a `PrintableString` `RUC:<number>`. */
    EXTENSION_PRINTABLE,

    /** A non-critical extension whose value is a SEQUENCE of an OID and a SEQUENCE holding a `UTF8String`. */
    EXTENSION_NESTED_SEQUENCE,

    /** A subject alternative name of type `directoryName` holding a `serialNumber` attribute. */
    SUBJECT_ALT_NAME_DIRECTORY,

    /** No identification number anywhere. */
    NONE,
}

/** The `keyUsage` extension a synthetic signing certificate carries. */
enum class KeyUsageSpec {
    /** No `keyUsage` extension at all. */
    ABSENT,

    /** `digitalSignature` only. */
    DIGITAL_SIGNATURE,

    /** `nonRepudiation` (content commitment) only. */
    NON_REPUDIATION,

    /** `keyEncipherment` only: a certificate that must not be used to sign. */
    KEY_ENCIPHERMENT_ONLY,
}

/** A freshly minted key pair and its self-signed certificate. Held in memory only. */
class SyntheticIdentity(val privateKey: PrivateKey, val certificate: X509Certificate)

/** One entry of a multi-entry PKCS#12 store built by [SyntheticCertificates.pkcs12]. */
sealed interface Pkcs12Entry {

    /** A private key with its certificate, stored under [alias]. */
    data class Key(val alias: String, val identity: SyntheticIdentity) : Pkcs12Entry

    /** A trusted certificate with no key, stored under [alias]. */
    data class CertificateOnly(val alias: String, val certificate: X509Certificate) : Pkcs12Entry
}

/**
 * Mints obviously synthetic RSA-2048 identities and PKCS#12 stores for tests (AGENTS.md section
 * 2.2). Nothing here touches the file system: every function returns bytes or objects, and a
 * caller that wants a file chooses a destination under `build/`. No minted key may ever be written
 * to a tracked path.
 *
 * BouncyCastle is used only to build the certificate, because the JDK has no public API for it.
 * The certificate's own signature algorithm (SHA-256 with RSA) is unrelated to the RSA-SHA1 the SRI
 * requires for signing documents; it only has to make the certificate well formed.
 */
object SyntheticCertificates {

    /** An obviously synthetic store and key password. */
    const val DEFAULT_PASSWORD: String = "synthetic-password"

    private const val ORGANIZATION_IDENTIFIER_OID = "2.5.4.97"
    private const val ORGANIZATION_IDENTIFIER_VALUE = "VATES-A00000000"
    private const val RSA_KEY_BITS = 2048
    private const val SERIAL_BITS = 62

    /** The MAC algorithm OID of PBMAC1 (RFC 8018), which the JDK refuses to open. */
    const val PBMAC1_OID: String = "1.2.840.113549.1.5.14"

    /** A MAC algorithm OID that names nothing, under the RFC 5612 documentation arc. */
    const val UNKNOWN_MAC_OID: String = "1.3.6.1.4.1.32473.9"

    /** Synthetic extension carrying a text value; under the RFC 5612 documentation arc, never a real authority's OID. */
    const val EXTENSION_TEXT_OID: String = "1.3.6.1.4.1.32473.1"

    /** Synthetic extension carrying a nested SEQUENCE; under the RFC 5612 documentation arc. */
    const val EXTENSION_NESTED_OID: String = "1.3.6.1.4.1.32473.2"

    private const val KEY_PROTECTION = "keystore.pkcs12.keyProtectionAlgorithm"
    private const val CERT_PROTECTION = "keystore.pkcs12.certProtectionAlgorithm"
    private const val MAC_ALGORITHM = "keystore.pkcs12.macAlgorithm"

    /**
     * A new RSA-2048 key pair with a self-signed certificate valid from [notBefore] to [notAfter].
     * Serial numbers are fixed per [shape], not random, so a regenerated fixture is diffable.
     *
     * [random] defaults to the platform's secure generator. A caller that needs the same identity
     * on every run (a golden-byte fixture whose expected output must be reproducible) passes a
     * seeded generator; such a key is derivable from its seed and must never protect anything.
     */
    fun rsa2048(
        shape: IssuerShape = IssuerShape.PLAIN,
        notBefore: Instant,
        notAfter: Instant,
        random: SecureRandom? = null,
    ): SyntheticIdentity = rsa(RSA_KEY_BITS, shape, notBefore, notAfter, random)

    /**
     * Like [rsa2048], with the modulus size chosen by the caller. It exists so a test can prove that
     * a signer refuses a key of the wrong size; real identities are always [rsa2048].
     */
    fun rsa(
        keyBits: Int,
        shape: IssuerShape = IssuerShape.PLAIN,
        notBefore: Instant,
        notAfter: Instant,
        random: SecureRandom? = null,
    ): SyntheticIdentity {
        val generator = KeyPairGenerator.getInstance("RSA")
        if (random == null) generator.initialize(keyBits) else generator.initialize(keyBits, random)
        val keyPair = generator.generateKeyPair()
        return selfSigned(keyPair, "SHA256withRSA", shape, notBefore, notAfter)
    }

    /**
     * A new NIST P-256 key pair with a self-signed certificate. It exists so a test can prove that
     * a signer returns a typed failure, rather than a `ClassCastException`, for a non-RSA certificate.
     */
    fun ecP256(
        notBefore: Instant,
        notAfter: Instant,
    ): SyntheticIdentity {
        val keyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        return selfSigned(keyPair, "SHA256withECDSA", IssuerShape.PLAIN, notBefore, notAfter)
    }

    /**
     * A new RSA-2048 identity whose certificate carries [ruc] in the place [placement] names, valid
     * from [notBefore] to [notAfter]. The subject is `C=EC, CN=<holderName>` plus the number; the
     * issuer is the synthetic CA name of [IssuerShape.PLAIN]. [ruc] may be any digit string a test
     * wants the certificate to carry, valid or not; it must be non-null unless [placement] is
     * [RucPlacement.NONE]. Each identity gets a random serial, so several can share one store.
     *
     * [keyUsage] adds a critical `keyUsage` extension, or none for [KeyUsageSpec.ABSENT].
     */
    fun signingIdentity(
        holderName: String,
        ruc: String?,
        placement: RucPlacement,
        notBefore: Instant,
        notAfter: Instant,
        keyUsage: KeyUsageSpec = KeyUsageSpec.ABSENT,
        random: SecureRandom? = null,
    ): SyntheticIdentity {
        require(placement == RucPlacement.NONE || ruc != null) { "placement $placement needs a number" }
        val generator = KeyPairGenerator.getInstance("RSA")
        if (random == null) generator.initialize(RSA_KEY_BITS) else generator.initialize(RSA_KEY_BITS, random)
        val keyPair = generator.generateKeyPair()
        val serial = BigInteger(SERIAL_BITS, random ?: SecureRandom()).add(BigInteger.ONE)
        val subject = subjectName(holderName, ruc, placement)
        val builder = JcaX509v3CertificateBuilder(
            issuerName(IssuerShape.PLAIN),
            serial,
            Date.from(notBefore),
            Date.from(notAfter),
            subject,
            keyPair.public,
        )
        if (ruc != null) addRucExtension(builder, ruc, placement)
        when (keyUsage) {
            KeyUsageSpec.ABSENT -> Unit
            KeyUsageSpec.DIGITAL_SIGNATURE -> builder.addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature))
            KeyUsageSpec.NON_REPUDIATION -> builder.addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.nonRepudiation))
            KeyUsageSpec.KEY_ENCIPHERMENT_ONLY -> builder.addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.keyEncipherment))
        }
        val holder = builder.build(JcaContentSignerBuilder("SHA256withRSA").build(keyPair.private))
        return SyntheticIdentity(keyPair.private, JcaX509CertificateConverter().getCertificate(holder))
    }

    private fun subjectName(holderName: String, ruc: String?, placement: RucPlacement): X500Name {
        val builder = X500NameBuilder(BCStyle.INSTANCE).addRDN(BCStyle.C, "EC")
        when (placement) {
            RucPlacement.SUBJECT_COMMON_NAME_TEXT -> builder.addRDN(BCStyle.CN, "$holderName RUC $ruc")
            else -> builder.addRDN(BCStyle.CN, holderName)
        }
        if (placement == RucPlacement.SUBJECT_SERIAL_NUMBER) builder.addRDN(BCStyle.SERIALNUMBER, DERPrintableString(ruc))
        return builder.build()
    }

    private fun addRucExtension(builder: JcaX509v3CertificateBuilder, ruc: String, placement: RucPlacement) {
        when (placement) {
            RucPlacement.EXTENSION_UTF8 ->
                builder.addExtension(ASN1ObjectIdentifier(EXTENSION_TEXT_OID), false, DERUTF8String("RUC:$ruc"))
            RucPlacement.EXTENSION_PRINTABLE ->
                builder.addExtension(ASN1ObjectIdentifier(EXTENSION_TEXT_OID), false, DERPrintableString("RUC:$ruc"))
            RucPlacement.EXTENSION_NESTED_SEQUENCE -> builder.addExtension(
                ASN1ObjectIdentifier(EXTENSION_NESTED_OID),
                false,
                DERSequence(
                    arrayOf<ASN1Encodable>(
                        ASN1ObjectIdentifier(EXTENSION_TEXT_OID),
                        DERSequence(DERUTF8String(ruc)),
                    ),
                ),
            )
            RucPlacement.SUBJECT_ALT_NAME_DIRECTORY -> {
                val directory = X500NameBuilder(BCStyle.INSTANCE).addRDN(BCStyle.SERIALNUMBER, DERPrintableString(ruc)).build()
                builder.addExtension(
                    Extension.subjectAlternativeName,
                    false,
                    GeneralNames(GeneralName(GeneralName.directoryName, directory)),
                )
            }
            RucPlacement.SUBJECT_SERIAL_NUMBER, RucPlacement.SUBJECT_COMMON_NAME_TEXT, RucPlacement.NONE -> Unit
        }
    }

    private fun selfSigned(
        keyPair: KeyPair,
        signatureAlgorithm: String,
        shape: IssuerShape,
        notBefore: Instant,
        notAfter: Instant,
    ): SyntheticIdentity {
        val name = issuerName(shape)
        val holder = JcaX509v3CertificateBuilder(
            name,
            BigInteger.valueOf(1000L + shape.ordinal),
            Date.from(notBefore),
            Date.from(notAfter),
            name,
            keyPair.public,
        ).build(JcaContentSignerBuilder(signatureAlgorithm).build(keyPair.private))
        return SyntheticIdentity(keyPair.private, JcaX509CertificateConverter().getCertificate(holder))
    }

    /**
     * Serializes [identity] as a PKCS#12 store protected by [password], using the parameter set
     * [encoding] names.
     *
     * The JDK picks its PKCS#12 algorithms from JVM-wide security properties, so they are set
     * around the store call and restored in a `finally` block; the function is synchronized so two
     * callers cannot interleave. A store written here and read back on the same JVM proves the
     * format, not the platform: the Android side is exercised separately by the device matrix.
     */
    @Synchronized
    fun pkcs12(
        identity: SyntheticIdentity,
        password: CharArray,
        encoding: Pkcs12Encoding,
        alias: String = "signing",
    ): ByteArray = withEncoding(encoding) {
        val store = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry(alias, identity.privateKey, password, arrayOf(identity.certificate))
        }
        ByteArrayOutputStream().also { store.store(it, password) }.toByteArray()
    }

    /** Runs [block] with the JVM-wide PKCS#12 algorithms [encoding] names, restoring the previous values afterwards. */
    private fun <T> withEncoding(encoding: Pkcs12Encoding, block: () -> T): T {
        val names = listOf(KEY_PROTECTION, CERT_PROTECTION, MAC_ALGORITHM)
        val previous = names.associateWith { Security.getProperty(it) }
        try {
            if (encoding == Pkcs12Encoding.LEGACY_PBE) {
                Security.setProperty(KEY_PROTECTION, "PBEWithSHA1AndDESede")
                Security.setProperty(CERT_PROTECTION, "PBEWithSHA1AndRC2_40")
                Security.setProperty(MAC_ALGORITHM, "HmacPBESHA1")
            }
            return block()
        } finally {
            for ((name, value) in previous) Security.setProperty(name, value ?: "")
        }
    }

    /**
     * Serializes several [entries] into one PKCS#12 store protected by [password], using the
     * parameter set [encoding] names. Aliases must be distinct; every key entry is protected by
     * [password] as well.
     */
    @Synchronized
    fun pkcs12(
        entries: List<Pkcs12Entry>,
        password: CharArray,
        encoding: Pkcs12Encoding,
    ): ByteArray = withEncoding(encoding) {
        val store = KeyStore.getInstance("PKCS12").apply { load(null, null) }
        for (entry in entries) {
            when (entry) {
                is Pkcs12Entry.Key ->
                    store.setKeyEntry(entry.alias, entry.identity.privateKey, password, arrayOf(entry.identity.certificate))
                is Pkcs12Entry.CertificateOnly -> store.setCertificateEntry(entry.alias, entry.certificate)
            }
        }
        ByteArrayOutputStream().also { store.store(it, password) }.toByteArray()
    }

    /**
     * A copy of [store] whose MAC algorithm identifier is replaced by [oid] (parameters `NULL`),
     * with the MAC value, salt and iteration count left as they were, re-encoded as DER.
     *
     * The result is deliberately invalid: nothing can verify a MAC under an algorithm it was not
     * computed with, and the JDK refuses it ([PBMAC1_OID] and [UNKNOWN_MAC_OID] were both measured
     * to raise an `IOException` on JDK 25). It exists to prove the PKCS#12 classifier (plan 04-06)
     * on the JVM. How Android API 31 treats a real PBMAC1 store is open question Q7 and is settled
     * on a device, not here.
     */
    fun withMacAlgorithm(store: ByteArray, oid: String): ByteArray {
        val pfx = Pfx.getInstance(store)
        val macData = pfx.macData ?: error("the store carries no MAC")
        val replaced = MacData(
            DigestInfo(AlgorithmIdentifier(ASN1ObjectIdentifier(oid), DERNull.INSTANCE), macData.mac.digest),
            macData.salt,
            macData.iterationCount.toInt(),
        )
        return Pfx(pfx.authSafe, replaced).getEncoded("DER")
    }

    private fun issuerName(shape: IssuerShape): X500Name {
        val builder = X500NameBuilder(BCStyle.INSTANCE)
            .addRDN(BCStyle.C, "EC")
            .addRDN(BCStyle.O, "Test CA S.A.")
            .addRDN(BCStyle.CN, if (shape == IssuerShape.NON_ASCII) "Test Ñandú CA" else "Test Signing CA")
        when (shape) {
            IssuerShape.ORGANIZATION_IDENTIFIER_UTF8 ->
                builder.addRDN(ASN1ObjectIdentifier(ORGANIZATION_IDENTIFIER_OID), DERUTF8String(ORGANIZATION_IDENTIFIER_VALUE))
            IssuerShape.ORGANIZATION_IDENTIFIER_PRINTABLE ->
                builder.addRDN(ASN1ObjectIdentifier(ORGANIZATION_IDENTIFIER_OID), DERPrintableString(ORGANIZATION_IDENTIFIER_VALUE))
            IssuerShape.PLAIN, IssuerShape.NON_ASCII -> Unit
        }
        return builder.build()
    }
}
