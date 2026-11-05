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

import android.content.Context
import android.os.Build
import android.os.Process
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.platform.app.InstrumentationRegistry
import com.neoterux.easyfact.core.log.AndroidLogSink
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.data.local.buildAppDatabase
import com.neoterux.easyfact.feature.vault.domain.AuthPurpose
import com.neoterux.easyfact.feature.vault.domain.AuthResult
import com.neoterux.easyfact.feature.vault.domain.CertificateVault
import com.neoterux.easyfact.feature.vault.domain.DeviceAuthenticator
import com.neoterux.easyfact.feature.vault.domain.PinPolicy
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import com.neoterux.easyfact.feature.vault.domain.UnlockSecret
import com.neoterux.easyfact.feature.vault.domain.VaultError
import com.neoterux.easyfact.feature.vault.platform.AndroidDeviceSecurity
import com.neoterux.easyfact.feature.vault.platform.AndroidKeystoreKeys
import com.neoterux.easyfact.feature.vault.platform.NoBackupCertificateFiles
import com.neoterux.easyfact.invoicing.certificate.CertificateCandidate
import com.neoterux.easyfact.invoicing.certificate.CertificateError
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.shared.environment.TEST_ENVIRONMENT_BAND_TAG
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.io.ByteArrayInputStream
import java.io.File
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Base64
import java.util.Properties
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.Cipher
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * The tracer of plan 04-15 (DIAG-04, SETUP-08, T-04-41): on a device, the real app launches (into the worklist since
 * plan 05-18) with the test-environment band; a golden legacy `.p12` is checked with a wrong password and then the right one, stored
 * under an app PIN, unlocked, tried with a wrong PIN, stored again as ask-each-time and tried with a wrong and the
 * right password; then this process's own log is read back and must hold none of the secrets that were used.
 *
 * What makes the log scan mean something:
 * - the vault's logger writes to the real platform log ([AndroidLogSink]), so what the vault says reaches logcat;
 * - a start marker and an end marker are written through the same logger, and only the lines between them are
 *   scanned (an app process cannot clear the log buffer). The scan fails when either marker is missing, when no line
 *   of the vault's own tag follows the start, and when the planted probe lines (a synthetic identification number and
 *   certificate bytes, logged on purpose) do not come back masked;
 * - the markers contain letters and no run of ten digits, which the redactor would otherwise mask;
 * - the lines are read with `-v brief`, so each carries its tag, and the long-digit-run rule is applied to the tags
 *   this app logs under only: framework lines of the same process can carry long counters and are not the app's.
 *
 * A phone with a secure lock screen offers only the device credential, whose prompt a test cannot drive: there the
 * test asserts the offered mode and still scans what the failed paths logged. The matrix emulators have no lock
 * screen, so every path runs there. Nothing is skipped.
 *
 * The real activity runs on the Hilt test graph ([FakeNetworkModule], [FakeDatabaseModule]): nothing leaves the
 * device. The vault under test is built from real parts on a sub-directory and a database file of its own, as
 * [PinVaultDeviceTest] does.
 */
@HiltAndroidTest
class Phase4EndToEndDeviceTest {

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    private lateinit var context: Context
    private lateinit var keys: AndroidKeystoreKeys
    private lateinit var security: AndroidDeviceSecurity
    private lateinit var db: AppDatabase
    private lateinit var databaseFile: File
    private lateinit var directory: File
    private lateinit var logger: Logger
    private lateinit var storeBytes: ByteArray
    private lateinit var storePassword: String
    private lateinit var storeCertificate: X509Certificate
    private lateinit var clock: HandClock
    private lateinit var aliasesBefore: Set<String>
    private val prompts = CopyOnWriteArrayList<AuthPurpose>()

    @Before
    fun open() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        logger = Logger(AndroidLogSink())
        keys = AndroidKeystoreKeys(context, logger)
        security = AndroidDeviceSecurity(context)
        aliasesBefore = keys.aliases()
        databaseFile = File(context.noBackupFilesDir, "e2e-test-${UUID.randomUUID()}.db")
        db = buildAppDatabase(context, databaseFile)
        directory = File(context.noBackupFilesDir, "e2e-certificate-${UUID.randomUUID()}")

        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val manifest = Properties().apply { load(assets.open("golden/manifest.properties")) }
        val prefix = "case.p12-legacy-pbe"
        storeBytes = assets.open("golden/${manifest.getProperty("$prefix.p12")}").use { it.readBytes() }
        storePassword = manifest.getProperty("$prefix.password")
        val keyStore = KeyStore.getInstance("PKCS12").apply { load(ByteArrayInputStream(storeBytes), storePassword.toCharArray()) }
        storeCertificate = keyStore.getCertificate(keyStore.aliases().toList().single()) as X509Certificate
        clock = HandClock(storeCertificate.notBefore.toInstant().plus(Duration.ofDays(1)))
    }

    @After
    fun close() {
        db.close()
        databaseFile.delete()
        File(databaseFile.path + "-journal").delete()
        File(databaseFile.path + "-wal").delete()
        File(databaseFile.path + "-shm").delete()
        directory.deleteRecursively()
        (keys.aliases() - aliasesBefore).forEach { keys.delete(it) }
    }

    private fun vault(): CertificateVault = CertificateVault(
        dao = db.certificateVaultDao(),
        issuerDao = db.issuerProfileDao(),
        keys = keys,
        authenticator = RecordingAuthenticator(prompts),
        files = NoBackupCertificateFiles(directory),
        deviceSecurity = security,
        pinPolicy = PinPolicy(iterations = REDUCED_ITERATIONS),
        clock = clock,
        logger = logger,
    )

    @Test
    fun theVaultPathLeavesNoSecretInThisProcessLog() = runBlocking {
        val api = Build.VERSION.SDK_INT

        // The app launched into the worklist (home since plan 05-18) and shows the band.
        composeRule.waitUntil(WAIT_MILLIS) { composeRule.onAllNodesWithTag(TEST_ENVIRONMENT_BAND_TAG).fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithTag(TEST_ENVIRONMENT_BAND_TAG).assertIsDisplayed()

        val letters = (1..LETTERS).map { ('a'..'z').random() }.joinToString("")
        val startMarker = "scan-start-$letters"
        val endMarker = "scan-end-$letters"
        logger.info(PROBE_TAG, startMarker)

        val vault = vault()
        val wrongPassword = "wrong-" + storePassword.reversed()
        assertEquals(
            "API $api",
            Outcome.Err(VaultError.Certificate(CertificateError.WrongPassword)),
            vault.inspect(storeBytes, wrongPassword.toCharArray()),
        )
        val candidate = candidateOf(vault)
        val modes = vault.availableModes()

        if (security.isDeviceSecure()) {
            // The device prompt cannot be driven by a test; the offered mode is the assertion (manual UAT covers the rest).
            assertEquals("API $api", listOf(ProtectionMode.DEVICE_CREDENTIAL), modes)
        } else {
            assertEquals("API $api", listOf(ProtectionMode.APP_PIN, ProtectionMode.ASK_EACH_TIME), modes)
            val committed = vault.commit(storeBytes, storePassword.toCharArray(), candidate, ProtectionMode.APP_PIN, PIN.toCharArray())
            assertTrue("API $api: commit under a PIN failed: $committed", committed is Outcome.Ok)

            val unlocked = vault.unlockForSigning(UnlockSecret.Pin(PIN.toCharArray()))
            assertTrue("API $api: unlock with the PIN failed: $unlocked", unlocked is Outcome.Ok)
            assertEquals(storeCertificate, (unlocked as Outcome.Ok).value.certificate)
            assertEquals(
                "API $api",
                Outcome.Err(VaultError.WrongPin(PinPolicy().maxAttempts - 1)),
                vault.unlockForSigning(UnlockSecret.Pin(WRONG_PIN.toCharArray())),
            )

            val renewed = vault.commit(storeBytes, storePassword.toCharArray(), candidate, ProtectionMode.ASK_EACH_TIME)
            assertTrue("API $api: commit as ask-each-time failed: $renewed", renewed is Outcome.Ok)
            assertEquals(
                "API $api",
                Outcome.Err(VaultError.Certificate(CertificateError.WrongPassword)),
                vault.unlockForSigning(UnlockSecret.Password(wrongPassword.toCharArray())),
            )
            val right = vault.unlockForSigning(UnlockSecret.Password(storePassword.toCharArray()))
            assertTrue("API $api: unlock with the password failed: $right", right is Outcome.Ok)
            assertTrue("the device prompt must never be shown on a phone without a lock screen", prompts.isEmpty())
        }

        // Probes planted on purpose: a thirteen-digit number and certificate bytes sent through the app's logger.
        val syntheticNumber = "7".repeat(10) + "001"
        val certificateBase64 = Base64.getEncoder().encodeToString(storeCertificate.encoded.copyOf(CERTIFICATE_SAMPLE_BYTES))
        logger.info(PROBE_TAG, "probe number $syntheticNumber")
        logger.info(PROBE_TAG, "probe bytes $certificateBase64")
        logger.info(PROBE_TAG, endMarker)

        val scanned = linesBetween(startMarker, endMarker)
        assertTrue("API $api: the log scan found nothing between the markers", scanned.isNotEmpty())

        val secrets = mapOf(
            "the certificate password" to storePassword,
            "the wrong password" to wrongPassword,
            "the PIN" to PIN,
            "the full identification number" to syntheticNumber,
            "the certificate bytes in base64" to certificateBase64,
        )
        for ((what, secret) in secrets) {
            val leaking = scanned.filter { it.text.contains(secret) }
            assertTrue("API $api: ${leaking.size} log line(s) carry $what; first tag: ${leaking.firstOrNull()?.tag}", leaking.isEmpty())
        }

        val own = scanned.filter { it.tag in APP_TAGS }
        val digitRun = Regex("[0-9]{$LONG_DIGIT_RUN,}")
        val longRuns = own.filter { digitRun.containsMatchIn(it.text) }
        assertTrue("API $api: ${longRuns.size} line(s) under the app's tags carry a run of $LONG_DIGIT_RUN or more digits; tags: ${longRuns.map { it.tag }}", longRuns.isEmpty())

        // The scan had something to read: the probes came back masked, and (on a phone without a lock screen) the vault spoke.
        assertTrue("API $api: the planted number did not come back masked", own.any { it.text.contains("probe number") && it.text.contains("*******001") })
        assertTrue("API $api: the planted bytes did not come back redacted", own.any { it.text.contains("probe bytes") && it.text.contains("[redacted-blob]") })
        if (!security.isDeviceSecure()) {
            assertTrue("API $api: no vault line follows the start marker, so the scan proves nothing about the vault", own.any { it.tag == VAULT_TAG && it.text.contains("stored as generation") })
        }
    }

    private suspend fun candidateOf(vault: CertificateVault): CertificateCandidate {
        val inspected = vault.inspect(storeBytes, storePassword.toCharArray())
        assertTrue("API ${Build.VERSION.SDK_INT}: the golden store was refused: $inspected", inspected is Outcome.Ok)
        return (inspected as Outcome.Ok).value.single()
    }

    /** One line of `logcat -v brief`; a line with no tag of its own continues the one before it. */
    private class LogLine(val tag: String, val text: String)

    /**
     * This process's log lines after [start] and up to [end], waiting a few seconds for the log daemon to hold the
     * end marker. Fails, naming which marker, when either never appears.
     */
    private fun linesBetween(start: String, end: String): List<LogLine> {
        val deadline = System.nanoTime() + Duration.ofSeconds(WAIT_FOR_LOG_SECONDS).toNanos()
        var lines: List<LogLine>
        do {
            lines = readOwnLog()
            if (lines.any { it.text.contains(end) }) break
            Thread.sleep(POLL_MILLIS)
        } while (System.nanoTime() < deadline)
        val from = lines.indexOfFirst { it.text.contains(start) }
        val to = lines.indexOfFirst { it.text.contains(end) }
        assertTrue("the start marker never reached the log (${lines.size} lines read)", from >= 0)
        assertTrue("the end marker never reached the log (${lines.size} lines read)", to > from)
        return lines.subList(from, to + 1)
    }

    private fun readOwnLog(): List<LogLine> {
        val process = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "brief", "--pid=${Process.myPid()}"))
        val raw = process.inputStream.bufferedReader().use { it.readText() }
        process.waitFor()
        val pattern = Regex("^[VDIWEF]/(.+?)\\s*\\(\\s*\\d+\\):\\s?(.*)$")
        val lines = ArrayList<LogLine>()
        var tag = ""
        for (line in raw.lines()) {
            val match = pattern.matchEntire(line)
            if (match != null) {
                tag = match.groupValues[1]
                lines += LogLine(tag, match.groupValues[2])
            } else if (line.isNotEmpty() && !line.startsWith("---")) {
                lines += LogLine(tag, line)
            }
        }
        return lines
    }

    /** The device prompt, which the PIN and ask-each-time paths must never reach: every use is recorded and refused. */
    private class RecordingAuthenticator(private val purposes: MutableList<AuthPurpose>) : DeviceAuthenticator {
        override suspend fun authenticate(cipher: Cipher, purpose: AuthPurpose): AuthResult {
            purposes.add(purpose)
            return AuthResult.Unavailable
        }
    }

    /** A clock the test holds inside the certificate's validity, so a wrong device clock cannot fail the test. */
    private class HandClock(private val current: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId): Clock = this

        override fun instant(): Instant = current
    }

    private companion object {
        const val PIN = "246813"
        const val WRONG_PIN = "111111"
        const val PROBE_TAG = "P4Probe"
        const val VAULT_TAG = "Vault"
        const val WAIT_MILLIS = 15_000L
        const val LETTERS = 16
        const val LONG_DIGIT_RUN = 10
        const val CERTIFICATE_SAMPLE_BYTES = 48
        const val WAIT_FOR_LOG_SECONDS = 10L
        const val POLL_MILLIS = 250L

        /** Enough rounds to exercise the derivation, few enough that the PIN steps stay quick on the slowest emulator. */
        const val REDUCED_ITERATIONS = 1_000

        /** Every tag this app logs under (`TAG` constants of the shipping source), plus the test's own probe tag. */
        val APP_TAGS = setOf(
            PROBE_TAG, VAULT_TAG, "VaultKeys", "SetupHub", "ClockProbe", "Startup", "IssuerForm", "Environment", "CounterConfirmation",
        )
    }
}
