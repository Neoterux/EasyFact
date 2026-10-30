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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.Principal
import java.security.PublicKey
import java.security.cert.X509Certificate
import java.util.Date
import java.util.Random
import javax.security.auth.x500.X500Principal

class DerTest {

    /** Definite-length DER for [tag] and [content], with the shortest length form. */
    private fun tlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val length = content.size
        when {
            length < 0x80 -> out.write(length)
            length < 0x100 -> { out.write(0x81); out.write(length) }
            length < 0x10000 -> { out.write(0x82); out.write(length shr 8); out.write(length and 0xFF) }
            else -> { out.write(0x83); out.write(length shr 16); out.write((length shr 8) and 0xFF); out.write(length and 0xFF) }
        }
        out.write(content)
        return out.toByteArray()
    }

    private fun utf8(text: String): ByteArray = tlv(0x0C, text.toByteArray(Charsets.UTF_8))

    private fun printable(text: String): ByteArray = tlv(0x13, text.toByteArray(Charsets.ISO_8859_1))

    private fun bmp(text: String): ByteArray = tlv(0x1E, text.toByteArray(Charsets.UTF_16BE))

    private fun sequence(vararg parts: ByteArray): ByteArray =
        tlv(0x30, parts.fold(ByteArray(0)) { acc, part -> acc + part })

    /** [depth] SEQUENCEs wrapped around [inner], the outermost at depth one. */
    private fun nested(depth: Int, inner: ByteArray): ByteArray {
        var current = inner
        repeat(depth) { current = sequence(current) }
        return current
    }

    @Test
    fun indefiniteLength_isRefused() {
        // SEQUENCE, indefinite length, end-of-contents.
        assertNull(Der.stringLeaves(byteArrayOf(0x30, 0x80.toByte(), 0x00, 0x00)))
    }

    @Test
    fun aLengthBeyondTheInput_isRefused() {
        assertNull(Der.stringLeaves(byteArrayOf(0x0C, 0x05, 0x61)))
        assertNull(Der.stringLeaves(byteArrayOf(0x04, 0x84.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x00)))
    }

    @Test
    fun truncatedInput_isRefused() {
        assertNull(Der.stringLeaves(byteArrayOf(0x30)))
        assertNull(Der.stringLeaves(byteArrayOf(0x30, 0x82.toByte(), 0x01)))
        val whole = sequence(utf8("Test Holder"))
        assertNull(Der.stringLeaves(whole.copyOf(whole.size - 1)))
    }

    @Test
    fun trailingBytesThatAreNotAnElement_areRefused() {
        assertNull(Der.stringLeaves(utf8("Test Holder") + byteArrayOf(0x0C)))
    }

    @Test
    fun nestingBeyondTheDepthCap_isRefusedAndNestingAtTheCapIsRead() {
        val leaf = utf8("Test Holder")
        // The leaf sits at depth (wrappers + 1); the cap is 16.
        assertEquals(listOf("Test Holder"), Der.stringLeaves(nested(Der.MAX_DEPTH - 1, leaf)))
        assertNull(Der.stringLeaves(nested(Der.MAX_DEPTH, leaf)))
        assertNull(Der.stringLeaves(nested(20, leaf)))
    }

    @Test
    fun nestingHiddenInsideOctetStrings_countsTowardsTheSameDepthCap() {
        var current = utf8("Test Holder")
        repeat(20) { current = tlv(0x04, current) }
        assertNull(Der.stringLeaves(current))
    }

    @Test
    fun moreElementsThanTheNodeCap_isRefused() {
        val nulls = ByteArrayOutputStream()
        repeat(Der.MAX_NODES) { nulls.write(0x05); nulls.write(0x00) }
        assertNull(Der.stringLeaves(sequence(nulls.toByteArray())))
        val fewer = ByteArrayOutputStream()
        repeat(Der.MAX_NODES / 2) { fewer.write(0x05); fewer.write(0x00) }
        assertEquals(emptyList<String>(), Der.stringLeaves(sequence(fewer.toByteArray())))
    }

    @Test
    fun aSequenceOfStrings_returnsEveryStringInOrder() {
        val der = sequence(utf8("Test Holder"), printable("Test Printable"), bmp("Test Bmp"))
        assertEquals(listOf("Test Holder", "Test Printable", "Test Bmp"), Der.stringLeaves(der))
    }

    @Test
    fun theOtherTextTypes_areCollected() {
        val der = sequence(
            tlv(0x16, "ia5".toByteArray()),
            tlv(0x1A, "visible".toByteArray()),
            tlv(0x12, "123".toByteArray()),
            tlv(0x14, "teletex".toByteArray()),
            tlv(0x02, byteArrayOf(0x05)),
        )
        assertEquals(listOf("ia5", "visible", "123", "teletex"), Der.stringLeaves(der))
    }

    @Test
    fun aContextSpecificPrimitiveOfPrintableAscii_isCollectedAndOtherBytesAreNot() {
        val printableValue = tlv(0x81, "name@example.com".toByteArray())
        val binaryValue = tlv(0x82, byteArrayOf(0x01, 0x02, 0xFF.toByte()))
        assertEquals(listOf("name@example.com"), Der.stringLeaves(sequence(printableValue, binaryValue)))
    }

    @Test
    fun aConstructedContextSpecificTag_isDescendedInto() {
        val explicit = tlv(0xA4, sequence(utf8("Test Holder")))
        assertEquals(listOf("Test Holder"), Der.stringLeaves(sequence(explicit)))
    }

    @Test
    fun aStringInsideAnOctetStringOrBitString_isFound() {
        val inner = sequence(utf8("Test Holder"))
        assertEquals(listOf("Test Holder"), Der.stringLeaves(tlv(0x04, inner)))
        // A BIT STRING starts with its count of unused bits.
        assertEquals(listOf("Test Holder"), Der.stringLeaves(tlv(0x03, byteArrayOf(0x00) + inner)))
    }

    @Test
    fun octetStringContentsThatAreNotDer_areOpaqueAndDoNotFailTheRead() {
        val opaque = tlv(0x04, byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0x01))
        val der = sequence(utf8("Test Holder"), opaque)
        assertEquals(listOf("Test Holder"), Der.stringLeaves(der))
    }

    @Test
    fun aHalfReadOctetStringContent_leavesNoStringsBehind() {
        // Looks like DER for one string and then breaks: nothing from it may leak into the result.
        val broken = tlv(0x04, utf8("Test Leak") + byteArrayOf(0x0C, 0x09))
        assertEquals(emptyList<String>(), Der.stringLeaves(broken))
    }

    @Test
    fun randomBytes_neverThrowFromTheReaderOrTheMatcher() {
        val random = Random(20_260_115L)
        repeat(1_000) {
            val bytes = ByteArray(random.nextInt(513)).also { random.nextBytes(it) }
            val leaves = Der.stringLeaves(bytes)
            assertTrue("a null result must not carry leaves", leaves == null || leaves.size <= Der.MAX_NODES)
            assertNotNull(RucInCertificate.candidates(CertificateWithExtensionValue(bytes)))
        }
    }
}

/**
 * A certificate stand-in whose only content is a plain subject and one extension whose value is
 * whatever bytes the test supplies, so the matcher can be driven with input no real certificate
 * would carry. Everything the matcher does not read throws.
 */
@Suppress("OVERRIDE_DEPRECATION")
internal class CertificateWithExtensionValue(private val extensionValue: ByteArray) : X509Certificate() {

    private val principal = X500Principal("CN=Test Holder")

    override fun getSubjectX500Principal(): X500Principal = principal
    override fun getCriticalExtensionOIDs(): Set<String> = emptySet()
    override fun getNonCriticalExtensionOIDs(): Set<String> = setOf(EXTENSION_OID)
    override fun getExtensionValue(oid: String): ByteArray? = if (oid == EXTENSION_OID) extensionValue else null

    override fun hasUnsupportedCriticalExtension(): Boolean = false
    override fun checkValidity() = unsupported()
    override fun checkValidity(date: Date?) = unsupported()
    override fun getVersion(): Int = unsupported()
    override fun getSerialNumber(): BigInteger = unsupported()
    override fun getIssuerDN(): Principal = unsupported()
    override fun getSubjectDN(): Principal = unsupported()
    override fun getNotBefore(): Date = unsupported()
    override fun getNotAfter(): Date = unsupported()
    override fun getTBSCertificate(): ByteArray = unsupported()
    override fun getSignature(): ByteArray = unsupported()
    override fun getSigAlgName(): String = unsupported()
    override fun getSigAlgOID(): String = unsupported()
    override fun getSigAlgParams(): ByteArray = unsupported()
    override fun getIssuerUniqueID(): BooleanArray = unsupported()
    override fun getSubjectUniqueID(): BooleanArray = unsupported()
    override fun getKeyUsage(): BooleanArray = unsupported()
    override fun getBasicConstraints(): Int = unsupported()
    override fun getEncoded(): ByteArray = unsupported()
    override fun verify(key: PublicKey?) = unsupported()
    override fun verify(key: PublicKey?, sigProvider: String?) = unsupported()
    override fun toString(): String = "CertificateWithExtensionValue"
    override fun getPublicKey(): PublicKey = unsupported()

    private fun unsupported(): Nothing = throw UnsupportedOperationException("not read by the matcher")

    private companion object {
        /** A documentation-arc OID (RFC 5612), never a real authority's. */
        const val EXTENSION_OID = "1.3.6.1.4.1.32473.77"
    }
}
