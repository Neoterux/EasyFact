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
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.neoterux.easyfact.core.log.LogSink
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
import java.io.ByteArrayInputStream
import java.io.File
import java.security.KeyStore
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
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
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The app-PIN and ask-each-time protection of the certificate on the device Keystore, the real no-backup files and
 * the production database factory (SETUP-08, D-09, D-10, D-12). It runs in the device matrix (plan 04-15); the
 * matrix emulators have no lock screen, which is exactly the phone these paths are for.
 *
 * The store and its password are the golden `p12-legacy-pbe` pair from the test APK's assets, the one encoding
 * measured to open on every API level. There is no issuer row, so the RUC check is skipped (D-04).
 *
 * Nothing is skipped. What depends on the phone, whether it has a secure lock screen, is read from the phone and
 * the assertions follow it: a phone with a lock screen offers only the device credential, which this test asserts
 * and logs, and the auth-bound path that follows needs a person at the prompt, so it is manual UAT. The clock is
 * moved by hand, starting inside the certificate's validity, so the PIN delays take no real time and a wrong device
 * clock cannot fail the test.
 *
 * The Keystore namespace is shared with the app. The test records the vault aliases present before it starts and
 * removes only those that appeared during it; it never calls the vault's orphan sweep, which would delete the real
 * certificate's keys on a developer phone.
 */
@RunWith(AndroidJUnit4::class)
class PinVaultDeviceTest {

    private lateinit var context: Context
    private lateinit var keys: AndroidKeystoreKeys
    private lateinit var security: AndroidDeviceSecurity
    private lateinit var db: AppDatabase
    private lateinit var databaseFile: File
    private lateinit var directory: File
    private lateinit var storeBytes: ByteArray
    private lateinit var storePassword: String
    private lateinit var storeCertificate: java.security.cert.X509Certificate
    private lateinit var clock: HandClock
    private lateinit var aliasesBefore: Set<String>
    private val prompts = CopyOnWriteArrayList<AuthPurpose>()
    private val logged = CopyOnWriteArrayList<String>()

    @Before
    fun open() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        val logger = Logger(LogSink { _, tag, message -> logged.add("$tag $message") })
        keys = AndroidKeystoreKeys(context, logger)
        security = AndroidDeviceSecurity(context)
        aliasesBefore = keys.aliases()
        databaseFile = File(context.noBackupFilesDir, "pin-vault-test-${UUID.randomUUID()}.db")
        db = buildAppDatabase(context, databaseFile)
        directory = File(context.noBackupFilesDir, "certificate-test-${UUID.randomUUID()}")

        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val manifest = Properties().apply { load(assets.open("golden/manifest.properties")) }
        val prefix = "case.p12-legacy-pbe"
        storeBytes = assets.open("golden/${manifest.getProperty("$prefix.p12")}").use { it.readBytes() }
        storePassword = manifest.getProperty("$prefix.password")
        val keyStore = KeyStore.getInstance("PKCS12").apply { load(ByteArrayInputStream(storeBytes), storePassword.toCharArray()) }
        storeCertificate = keyStore.getCertificate(keyStore.aliases().toList().single()) as java.security.cert.X509Certificate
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

    private fun vault(policy: PinPolicy): CertificateVault = CertificateVault(
        dao = db.certificateVaultDao(),
        issuerDao = db.issuerProfileDao(),
        keys = keys,
        authenticator = RecordingAuthenticator(prompts),
        files = NoBackupCertificateFiles(directory),
        deviceSecurity = security,
        pinPolicy = policy,
        clock = clock,
        logger = Logger(LogSink { _, tag, message -> logged.add("$tag $message") }),
    )

    private suspend fun candidateOf(vault: CertificateVault): CertificateCandidate {
        val inspected = vault.inspect(storeBytes, storePassword.toCharArray())
        assertTrue("API ${Build.VERSION.SDK_INT}: the golden store was refused: $inspected", inspected is Outcome.Ok)
        return (inspected as Outcome.Ok).value.single()
    }

    /**
     * `true` on a phone without a lock screen, where the paths under test exist. On a phone with one, asserts that
     * only the device credential is offered, logs why the rest does not run, and returns `false`.
     */
    private fun locklessOrNoted(vault: CertificateVault): Boolean {
        if (!security.isDeviceSecure()) return true
        assertEquals("API ${Build.VERSION.SDK_INT}", listOf(ProtectionMode.DEVICE_CREDENTIAL), vault.availableModes())
        Log.i(TAG, "API ${Build.VERSION.SDK_INT} (${Build.MODEL}): this phone has a lock screen, the PIN paths are covered on the lock-less matrix emulators")
        return false
    }

    @Test
    fun aPhoneWithoutALockScreenOffersThePinAndAskEachTimeAndOneWithAScreenLockOffersOnlyTheDeviceCredential() {
        val vault = vault(PinPolicy(iterations = REDUCED_ITERATIONS))

        val expected = if (security.isDeviceSecure()) {
            listOf(ProtectionMode.DEVICE_CREDENTIAL)
        } else {
            listOf(ProtectionMode.APP_PIN, ProtectionMode.ASK_EACH_TIME)
        }

        assertEquals("API ${Build.VERSION.SDK_INT}", expected, vault.availableModes())
    }

    @Test
    fun aPinCommitUnlocksTheStoresIdentityAndNoColumnOrFileHoldsThePassword() = runBlocking {
        val vault = vault(PinPolicy())
        if (!locklessOrNoted(vault)) return@runBlocking

        val committed = vault.commit(storeBytes, storePassword.toCharArray(), candidateOf(vault), ProtectionMode.APP_PIN, PIN.toCharArray())
        assertTrue("API ${Build.VERSION.SDK_INT}: commit failed: $committed", committed is Outcome.Ok)
        val unlocked = vault.unlockForSigning(UnlockSecret.Pin(PIN.toCharArray()))

        assertTrue("API ${Build.VERSION.SDK_INT}: unlock failed: $unlocked", unlocked is Outcome.Ok)
        assertEquals(storeCertificate, (unlocked as Outcome.Ok).value.certificate)
        assertTrue("the device prompt must never be shown for a PIN", prompts.isEmpty())
        val secrets = listOf(storePassword.toByteArray(Charsets.UTF_8), PIN.toByteArray(Charsets.UTF_8))
        for (secret in secrets) {
            assertFalse("a column of the vault row holds a secret in the clear", everyColumnOfTheVaultRow().any { containsRun(it, secret) })
            assertFalse("the database file holds a secret in the clear", containsRun(databaseFile.readBytes(), secret))
        }
        assertFalse("the log holds the PIN", logged.any { it.contains(PIN) })
        assertFalse("the log holds the password", logged.any { it.contains(storePassword) })
    }

    @Test
    fun tenWrongPinsDiscardThePinCopyKeepTheFileAndAReenteredPasswordWithANewPinRestoresUnlock() = runBlocking {
        val vault = vault(PinPolicy(iterations = REDUCED_ITERATIONS))
        if (!locklessOrNoted(vault)) return@runBlocking
        vault.commit(storeBytes, storePassword.toCharArray(), candidateOf(vault), ProtectionMode.APP_PIN, PIN.toCharArray())

        for (failure in 1..9) {
            assertEquals(Outcome.Err(VaultError.WrongPin(10 - failure)), vault.unlockForSigning(UnlockSecret.Pin(WRONG_PIN.toCharArray())))
            clock.advance(Duration.ofMinutes(61))
        }
        val lockedOut = vault.unlockForSigning(UnlockSecret.Pin(WRONG_PIN.toCharArray()))

        assertEquals("API ${Build.VERSION.SDK_INT}", Outcome.Err(VaultError.PinLockedOut), lockedOut)
        assertEquals("the certificate file is still there", 1, directory.listFiles { file -> file.name.endsWith(".p12") }?.size)
        assertEquals(
            "even the right PIN has nothing left to open",
            Outcome.Err(VaultError.NeedsPasswordReentry),
            vault.unlockForSigning(UnlockSecret.Pin(PIN.toCharArray())),
        )

        val reentered = vault.reenterPassword(storePassword.toCharArray(), ProtectionMode.APP_PIN, NEW_PIN.toCharArray())

        assertTrue("API ${Build.VERSION.SDK_INT}: re-entry failed: $reentered", reentered is Outcome.Ok)
        val unlocked = vault.unlockForSigning(UnlockSecret.Pin(NEW_PIN.toCharArray()))
        assertTrue("API ${Build.VERSION.SDK_INT}: unlock after re-entry failed: $unlocked", unlocked is Outcome.Ok)
        assertEquals(storeCertificate, (unlocked as Outcome.Ok).value.certificate)
        assertEquals("only the new outer key remains", 1, keys.aliases().minus(aliasesBefore).size)
    }

    @Test
    fun askEachTimeUnlocksWithTheRightPasswordAndRefusesAWrongOneKeepingNoKey() = runBlocking {
        val vault = vault(PinPolicy(iterations = REDUCED_ITERATIONS))
        if (!locklessOrNoted(vault)) return@runBlocking
        val committed = vault.commit(storeBytes, storePassword.toCharArray(), candidateOf(vault), ProtectionMode.ASK_EACH_TIME)
        assertTrue("API ${Build.VERSION.SDK_INT}: commit failed: $committed", committed is Outcome.Ok)

        val right = vault.unlockForSigning(UnlockSecret.Password(storePassword.toCharArray()))
        val wrong = vault.unlockForSigning(UnlockSecret.Password("not-the-password".toCharArray()))

        assertTrue("API ${Build.VERSION.SDK_INT}: unlock failed: $right", right is Outcome.Ok)
        assertEquals(storeCertificate, (right as Outcome.Ok).value.certificate)
        assertEquals("API ${Build.VERSION.SDK_INT}", Outcome.Err(VaultError.Certificate(CertificateError.WrongPassword)), wrong)
        assertEquals("ask-each-time keeps no Keystore key", emptySet<String>(), keys.aliases() - aliasesBefore)
        assertTrue(prompts.isEmpty())
    }

    /** Every column of every vault row as bytes: blobs as stored, text as UTF-8, numbers as their decimal text. */
    private fun everyColumnOfTheVaultRow(): List<ByteArray> {
        val values = ArrayList<ByteArray>()
        SQLiteDatabase.openDatabase(databaseFile.path, null, SQLiteDatabase.OPEN_READONLY).use { database ->
            database.rawQuery("SELECT * FROM certificate_vault", null).use { cursor ->
                while (cursor.moveToNext()) {
                    for (column in 0 until cursor.columnCount) {
                        when (cursor.getType(column)) {
                            Cursor.FIELD_TYPE_BLOB -> values.add(cursor.getBlob(column))
                            Cursor.FIELD_TYPE_NULL -> Unit
                            else -> values.add(cursor.getString(column).toByteArray(Charsets.UTF_8))
                        }
                    }
                }
            }
        }
        assertTrue("the vault row was not found, so this scan would prove nothing", values.isNotEmpty())
        return values
    }

    private fun containsRun(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty() || needle.size > haystack.size) return false
        for (start in 0..haystack.size - needle.size) {
            var matches = true
            for (offset in needle.indices) {
                if (haystack[start + offset] != needle[offset]) {
                    matches = false
                    break
                }
            }
            if (matches) return true
        }
        return false
    }

    /** The device prompt, which the PIN paths must never reach: every use is recorded and refused. */
    private class RecordingAuthenticator(private val purposes: MutableList<AuthPurpose>) : DeviceAuthenticator {
        override suspend fun authenticate(cipher: Cipher, purpose: AuthPurpose): AuthResult {
            purposes.add(purpose)
            return AuthResult.Unavailable
        }
    }

    /** A clock the test moves by hand. */
    private class HandClock(@Volatile var current: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId): Clock = this

        override fun instant(): Instant = current

        fun advance(amount: Duration) {
            current = current.plus(amount)
        }
    }

    private companion object {
        const val TAG = "PinVault"
        const val PIN = "246813"
        const val NEW_PIN = "135790"
        const val WRONG_PIN = "111111"

        /** Enough rounds to exercise the derivation, few enough that ten failures stay quick on an emulator. */
        const val REDUCED_ITERATIONS = 1_000
    }
}
