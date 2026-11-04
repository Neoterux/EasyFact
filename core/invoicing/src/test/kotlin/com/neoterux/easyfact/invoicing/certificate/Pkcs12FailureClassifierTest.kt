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
import com.neoterux.easyfact.testing.Pkcs12Encoding
import com.neoterux.easyfact.testing.RucPlacement
import com.neoterux.easyfact.testing.SyntheticCertificates
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.InvalidAlgorithmParameterException
import java.security.InvalidKeyException
import java.security.NoSuchAlgorithmException
import java.security.NoSuchProviderException
import java.security.UnrecoverableKeyException
import java.security.cert.CertificateException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Random
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException

/**
 * D-15 and SETUP-07: a failed load is "wrong password" only when the file could have been verified
 * and nothing says the platform lacked a capability; everything else is "unsupported format".
 *
 * A pass here proves the rule on the JVM and on the exception shapes measured elsewhere; it proves
 * nothing about any Android level. The per-API proof is the device matrix (plan 04-15).
 *
 * Exceptions are built without message text on purpose, so a classifier that read messages could
 * not pass these tests by accident.
 */
class Pkcs12FailureClassifierTest {

    private val now: Instant = Instant.parse("2026-01-15T12:00:00Z")
    private val clock: Clock = Clock.fixed(now, ZoneOffset.UTC)
    private val password: CharArray = SyntheticCertificates.DEFAULT_PASSWORD.toCharArray()
    private val wrongPassword: CharArray = "not-the-password".toCharArray()
    private val ruc: String = SyntheticIdNumbers.privateRuc(20)

    private fun mint(encoding: Pkcs12Encoding): ByteArray {
        val identity = SyntheticCertificates.signingIdentity(
            holderName = "Test Holder",
            ruc = ruc,
            placement = RucPlacement.SUBJECT_SERIAL_NUMBER,
            notBefore = now.minus(1, ChronoUnit.DAYS),
            notAfter = now.plus(365, ChronoUnit.DAYS),
        )
        return SyntheticCertificates.pkcs12(identity, password, encoding)
    }

    private val legacyStore: ByteArray by lazy { mint(Pkcs12Encoding.LEGACY_PBE) }
    private val modernStore: ByteArray by lazy { mint(Pkcs12Encoding.MODERN_AES) }

    private fun inspect(store: ByteArray, with: CharArray = password) = CertificateInspector.inspect(store, with, ruc, clock)

    @Test
    fun aLegacyStoreOpenedWithTheWrongPassword_isWrongPassword() {
        assertEquals(Outcome.Err(CertificateError.WrongPassword), inspect(legacyStore, wrongPassword))
    }

    @Test
    fun aModernAesStoreOpenedWithTheWrongPassword_isWrongPasswordOnTheJvm() {
        assertEquals(Outcome.Err(CertificateError.WrongPassword), inspect(modernStore, wrongPassword))
    }

    @Test
    fun aStoreRewrittenToPbmac1_isUnsupportedEvenWithTheRightPassword() {
        val rewritten = SyntheticCertificates.withMacAlgorithm(legacyStore, SyntheticCertificates.PBMAC1_OID)

        assertEquals(Outcome.Err(CertificateError.UnsupportedFormat), inspect(rewritten))
    }

    @Test
    fun aStoreRewrittenToAnUnknownMacOid_isUnsupportedEvenWithTheRightPassword() {
        val rewritten = SyntheticCertificates.withMacAlgorithm(modernStore, SyntheticCertificates.UNKNOWN_MAC_OID)

        assertEquals(Outcome.Err(CertificateError.UnsupportedFormat), inspect(rewritten))
    }

    @Test
    fun randomBytes_aTruncatedStoreAndAnEmptyArray_areUnsupported() {
        val random = ByteArray(512).also { Random(1L).nextBytes(it) }
        val truncated = legacyStore.copyOf(legacyStore.size / 2)

        assertEquals(Outcome.Err(CertificateError.UnsupportedFormat), inspect(random))
        assertEquals(Outcome.Err(CertificateError.UnsupportedFormat), inspect(truncated))
        assertEquals(Outcome.Err(CertificateError.UnsupportedFormat), inspect(ByteArray(0)))
    }

    @Test
    fun theMeasuredApi31Refusal_anIoExceptionCausedByAnInvalidKey_isUnsupported() {
        val failure = IOException(InvalidKeyException())

        assertEquals(CertificateError.UnsupportedFormat, Pkcs12FailureClassifier.classify(failure, legacyStore))
    }

    @Test
    fun anIoExceptionWithNoCause_isWrongPassword_theAndroidBouncyCastleShape() {
        assertEquals(CertificateError.WrongPassword, Pkcs12FailureClassifier.classify(IOException(), legacyStore))
    }

    @Test
    fun theKeyRecoveryFailures_areWrongPassword() {
        val causes = listOf(UnrecoverableKeyException(), BadPaddingException(), AEADBadTagException())

        for (cause in causes) {
            assertEquals(
                "${cause.javaClass.simpleName} was not read as a wrong password",
                CertificateError.WrongPassword,
                Pkcs12FailureClassifier.classify(IOException(cause), modernStore),
            )
        }
    }

    @Test
    fun everyMissingCapabilityInTheChain_isUnsupported_atAnyDepth() {
        val causes = listOf<Throwable>(
            NoSuchAlgorithmException(),
            NoSuchProviderException(),
            InvalidKeyException(),
            InvalidAlgorithmParameterException(),
            CertificateException(),
        )

        for (cause in causes) {
            val nested = IOException(RuntimeException(cause))
            assertEquals(
                "${cause.javaClass.simpleName} was not read as unsupported",
                CertificateError.UnsupportedFormat,
                Pkcs12FailureClassifier.classify(nested, legacyStore),
            )
            val recoveryFirst = IOException(UnrecoverableKeyException().apply { initCause(cause) })
            assertEquals(
                "${cause.javaClass.simpleName} behind a key recovery failure was not read as unsupported",
                CertificateError.UnsupportedFormat,
                Pkcs12FailureClassifier.classify(recoveryFirst, legacyStore),
            )
        }
    }

    @Test
    fun aFailureThatIsNotAnIoException_isUnsupported() {
        assertEquals(CertificateError.UnsupportedFormat, Pkcs12FailureClassifier.classify(IllegalArgumentException(), legacyStore))
        assertEquals(CertificateError.UnsupportedFormat, Pkcs12FailureClassifier.classify(UnrecoverableKeyException(), legacyStore))
    }

    @Test
    fun anIoExceptionCausedBySomethingElse_isUnsupported() {
        assertEquals(CertificateError.UnsupportedFormat, Pkcs12FailureClassifier.classify(IOException(IllegalStateException()), legacyStore))
    }

    @Test
    fun aUnknownMacDigest_isUnsupportedWhateverTheFailureLooksLike() {
        val rewritten = SyntheticCertificates.withMacAlgorithm(legacyStore, SyntheticCertificates.UNKNOWN_MAC_OID)

        assertEquals(CertificateError.UnsupportedFormat, Pkcs12FailureClassifier.classify(IOException(), rewritten))
        assertEquals(CertificateError.UnsupportedFormat, Pkcs12FailureClassifier.classify(IOException(UnrecoverableKeyException()), rewritten))
    }

    @Test
    fun theMeasuredApi31Refusal_aCauselessIoExceptionThatSaysItCouldNotConstructTheMac_isUnsupported() {
        // Plan 04-15 measured this on the API 31 emulator for an AES store with a SHA-256 MAC, with the right and the
        // wrong password: no cause, the platform exception flattened into the message. It must not read as a password.
        val failure = IOException("error constructing MAC: java.security.InvalidKeyException: synthetic")

        assertEquals(CertificateError.UnsupportedFormat, Pkcs12FailureClassifier.classify(failure, legacyStore))
        assertEquals(CertificateError.UnsupportedFormat, Pkcs12FailureClassifier.classify(failure, modernStore))
        assertEquals(CertificateError.UnsupportedFormat, Pkcs12FailureClassifier.classify(IOException(failure), modernStore))
    }

    @Test
    fun aWrongPasswordMessageOfTheAndroidProviderIsStillAWrongPassword() {
        val failure = IOException("PKCS12 key store mac invalid - wrong password or corrupted file.")

        assertEquals(CertificateError.WrongPassword, Pkcs12FailureClassifier.classify(failure, modernStore))
    }

    @Test
    fun aMisleadingMessageDoesNotDecideTheVerdict_onlyTheFixedMacRefusalPrefixIsRead() {
        val misleadingWrong = IOException("NoSuchAlgorithmException InvalidKeyException unsupported")
        val misleadingRight = IOException(NoSuchAlgorithmException("keystore password was incorrect"))

        assertEquals(CertificateError.WrongPassword, Pkcs12FailureClassifier.classify(misleadingWrong, legacyStore))
        assertEquals(CertificateError.UnsupportedFormat, Pkcs12FailureClassifier.classify(misleadingRight, legacyStore))
    }

    @Test
    fun aCauseChainThatLoopsBack_endsAndIsClassified() {
        val first = IOException()
        val second = RuntimeException()
        first.initCause(second)
        second.initCause(first)

        assertEquals(CertificateError.UnsupportedFormat, Pkcs12FailureClassifier.classify(first, legacyStore))
    }

    @Test
    fun theMacDigestOid_isReadFromLegacyModernAndRewrittenStores() {
        assertEquals("1.3.14.3.2.26", Der.pfxMacDigestOid(legacyStore))
        assertEquals("2.16.840.1.101.3.4.2.1", Der.pfxMacDigestOid(modernStore))
        assertEquals(
            SyntheticCertificates.PBMAC1_OID,
            Der.pfxMacDigestOid(SyntheticCertificates.withMacAlgorithm(legacyStore, SyntheticCertificates.PBMAC1_OID)),
        )
    }

    @Test
    fun theMacDigestOid_isNullWhenThereIsNoReadableMac() {
        val random = ByteArray(512).also { Random(1L).nextBytes(it) }
        val withoutMac = tlv(0x30, tlv(0x02, byteArrayOf(3)), tlv(0x30, tlv(0x02, byteArrayOf(0))))
        val indefinite = byteArrayOf(0x30, 0x80.toByte(), 0x00, 0x00)
        val truncatedArc = pfxWithOid(byteArrayOf(0x2A, 0x86.toByte()))
        val hugeArc = pfxWithOid(byteArrayOf(0x2A) + ByteArray(10) { 0xFF.toByte() } + byteArrayOf(0x01))

        assertNull(Der.pfxMacDigestOid(random))
        assertNull(Der.pfxMacDigestOid(legacyStore.copyOf(legacyStore.size / 2)))
        assertNull(Der.pfxMacDigestOid(ByteArray(0)))
        assertNull(Der.pfxMacDigestOid(withoutMac))
        assertNull(Der.pfxMacDigestOid(indefinite))
        assertNull(Der.pfxMacDigestOid(truncatedArc))
        assertNull(Der.pfxMacDigestOid(hugeArc))
    }

    @Test
    fun aHandBuiltPfx_yieldsItsDigestOid() {
        assertEquals("1.2.840.113549", Der.pfxMacDigestOid(pfxWithOid(byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D))))
    }

    private fun tlv(tag: Int, vararg parts: ByteArray): ByteArray {
        val content = ByteArrayOutputStream().also { out -> parts.forEach { out.write(it) } }.toByteArray()
        require(content.size < 0x80) { "test helper handles short lengths only" }
        return byteArrayOf(tag.toByte(), content.size.toByte()) + content
    }

    /** A structurally complete PFX whose MAC digest algorithm identifier holds [oidContent]. */
    private fun pfxWithOid(oidContent: ByteArray): ByteArray {
        val algorithm = tlv(0x30, tlv(0x06, oidContent))
        val digestInfo = tlv(0x30, algorithm, tlv(0x04, ByteArray(4)))
        val macData = tlv(0x30, digestInfo, tlv(0x04, ByteArray(4)), tlv(0x02, byteArrayOf(1)))
        return tlv(0x30, tlv(0x02, byteArrayOf(3)), tlv(0x30, tlv(0x02, byteArrayOf(0))), macData)
    }
}
