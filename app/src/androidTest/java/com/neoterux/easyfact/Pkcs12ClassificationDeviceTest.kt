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
package com.neoterux.easyfact

import android.os.Build
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.neoterux.easyfact.invoicing.certificate.CertificateError
import com.neoterux.easyfact.invoicing.certificate.CertificateInspector
import com.neoterux.easyfact.invoicing.result.Outcome
import java.io.ByteArrayInputStream
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Properties
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * SETUP-07 and D-15 on the device: what [CertificateInspector] answers for each golden PKCS#12 store on this API
 * level, so a phone that cannot read a modern encoding says "export it again" and never "wrong password".
 *
 * The cases are the golden manifest's, as in [GoldenBytesSigningTest], plus one built here: the
 * `p12-legacy-pbe` bytes with the SHA-1 digest identifier of the MAC patched to an unassigned arc.
 *
 * Expectations, all asserted and none skipped:
 * - a SIGNS case below its `opensFromApi` answers `UnsupportedFormat` (never `WrongPassword`); at or above, `Ok`;
 * - a REJECTS_PASSWORD case where the encoding opens answers `WrongPassword`; below `opensFromApi` it answers
 *   `UnsupportedFormat`, because the platform cannot tell a wrong password from an unreadable encoding there;
 * - the patched store answers `UnsupportedFormat` on every level.
 *
 * A mismatch is a measurement and fails visibly, naming the API level. Every case logs one line under the tag
 * `Pkcs12Classify`. The clock is held inside the golden certificate's validity so the validity stage cannot
 * decide the outcome.
 */
@RunWith(Parameterized::class)
class Pkcs12ClassificationDeviceTest(private val caseId: String) {

    @Test
    fun theClassifierAnswersWhatThisPlatformSupports() {
        val api = Build.VERSION.SDK_INT
        val subject = subjects.getValue(caseId)
        val answer = CertificateInspector.inspect(subject.bytes, subject.password.toCharArray(), null, clockFor(subject))
        val outcome = describe(answer)
        Log.i(TAG, "api=$api case=$caseId expected=${subject.expected(api)} outcome=$outcome")

        when (val expected = subject.expected(api)) {
            Expected.OK -> {
                assertTrue("API $api case $caseId: expected Ok, got $outcome; ${rawFailure(subject)}", answer is Outcome.Ok)
                assertTrue("API $api case $caseId: Ok with no entry", (answer as Outcome.Ok).value.isNotEmpty())
            }
            Expected.WRONG_PASSWORD ->
                assertEquals("API $api case $caseId; ${rawFailure(subject)}", Outcome.Err(CertificateError.WrongPassword), answer)
            Expected.UNSUPPORTED_FORMAT ->
                assertEquals("API $api case $caseId; ${rawFailure(subject)}", Outcome.Err(CertificateError.UnsupportedFormat), answer)
        }
    }

    /**
     * The platform's own failure for this store, as class names and a short message prefix, so a mismatch names the
     * measured shape the classifier was handed. Test code only: the app never reads or renders a message.
     */
    private fun rawFailure(subject: Subject): String = try {
        KeyStore.getInstance("PKCS12").load(ByteArrayInputStream(subject.bytes), subject.password.toCharArray())
        "the platform opened the store"
    } catch (e: Exception) {
        val chain = generateSequence<Throwable>(e) { it.cause }.take(CHAIN_LIMIT)
            .joinToString(" <- ") { "${it.javaClass.name}('${it.message.orEmpty().take(MESSAGE_PREFIX)}')" }
        "platform failure: $chain"
    }

    private fun describe(answer: Outcome<*, CertificateError>): String = when (answer) {
        is Outcome.Ok -> "Ok"
        is Outcome.Err -> "Err(${answer.error.javaClass.simpleName})"
    }

    private enum class Expected { OK, WRONG_PASSWORD, UNSUPPORTED_FORMAT }

    private class Subject(
        val bytes: ByteArray,
        val password: String,
        val kind: String,
        val opensFromApi: Int,
    ) {
        fun expected(api: Int): Expected = when (kind) {
            "SIGNS" -> if (api < opensFromApi) Expected.UNSUPPORTED_FORMAT else Expected.OK
            "REJECTS_PASSWORD" -> if (api < opensFromApi) Expected.UNSUPPORTED_FORMAT else Expected.WRONG_PASSWORD
            PATCHED -> Expected.UNSUPPORTED_FORMAT
            else -> error("unknown expectation '$kind'")
        }
    }

    private companion object {
        const val TAG = "Pkcs12Classify"
        const val ASSET_DIR = "golden"
        const val PATCHED_CASE = "mac-digest-oid-unknown"
        const val PATCHED = "PATCHED"
        const val CHAIN_LIMIT = 4
        const val MESSAGE_PREFIX = 40

        /** DER of the SHA-1 digest algorithm identifier's object identifier: tag, length 5, 1.3.14.3.2.26. */
        val SHA1_OID = byteArrayOf(0x06, 0x05, 0x2B, 0x0E, 0x03, 0x02, 0x1A)

        /** An unassigned final arc, so the digest is one nothing implements. */
        const val UNASSIGNED_ARC: Byte = 0x63

        fun readAsset(path: String): ByteArray =
            InstrumentationRegistry.getInstrumentation().context.assets.open(path).use { it.readBytes() }

        val properties: Properties by lazy {
            Properties().apply { load(ByteArrayInputStream(readAsset("$ASSET_DIR/manifest.properties"))) }
        }

        val signingTime: Instant by lazy { OffsetDateTime.parse(properties.getProperty("signingTime")).toInstant() }

        val subjects: Map<String, Subject> by lazy {
            val ids = properties.getProperty("cases").split(',').filter { it.isNotBlank() }
            assertTrue("the manifest names no case", ids.isNotEmpty())
            val fromManifest = ids.associateWith { id ->
                val prefix = "case.$id"
                Subject(
                    bytes = readAsset("$ASSET_DIR/${properties.getProperty("$prefix.p12")}"),
                    password = properties.getProperty("$prefix.password"),
                    kind = properties.getProperty("$prefix.expect"),
                    opensFromApi = properties.getProperty("$prefix.opensFromApi")?.toIntOrNull() ?: 0,
                )
            }
            val legacy = fromManifest.getValue("p12-legacy-pbe")
            fromManifest + (PATCHED_CASE to Subject(patchedMacDigest(legacy.bytes), legacy.password, PATCHED, 0))
        }

        /** [store] with the last SHA-1 identifier, which belongs to the MAC, ending in an unassigned arc. */
        fun patchedMacDigest(store: ByteArray): ByteArray {
            val at = (store.size - SHA1_OID.size downTo 0).firstOrNull { start ->
                SHA1_OID.indices.all { store[start + it] == SHA1_OID[it] }
            }
            assertTrue("the legacy store holds no SHA-1 digest identifier to patch", at != null)
            return store.copyOf().also { it[at!! + SHA1_OID.size - 1] = UNASSIGNED_ARC }
        }

        /**
         * A clock one day after the certificate becomes valid when this platform can open the store, else the
         * manifest's signing time, which is also inside the validity. A store that cannot be opened never reaches the
         * validity stage, so the fallback only has to exist.
         */
        fun clockFor(subject: Subject): Clock {
            val instant = try {
                val store = KeyStore.getInstance("PKCS12")
                store.load(ByteArrayInputStream(subject.bytes), subject.password.toCharArray())
                val certificate = store.getCertificate(store.aliases().nextElement()) as X509Certificate
                certificate.notBefore.toInstant().plus(Duration.ofDays(1))
            } catch (_: Exception) {
                signingTime
            }
            return Clock.fixed(instant, ZoneOffset.UTC)
        }

        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun cases(): List<Array<Any>> = subjects.keys.map { arrayOf<Any>(it) }
    }
}
