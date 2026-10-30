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

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.neoterux.easyfact.core.log.LogSink
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.feature.vault.domain.PasswordSealing
import com.neoterux.easyfact.feature.vault.domain.VaultError
import com.neoterux.easyfact.feature.vault.platform.AndroidKeystoreKeys
import com.neoterux.easyfact.feature.vault.platform.NoBackupCertificateFiles
import com.neoterux.easyfact.invoicing.result.Outcome
import java.io.File
import java.security.GeneralSecurityException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The platform side of the certificate vault on the device under test (SETUP-08, D-19). It runs in the device
 * matrix; the matrix emulators have no screen lock, so what needs one (the prompt, and a cipher on an
 * auth-bound key) is manual UAT and is not exercised here.
 *
 * Nothing is skipped. What depends on the phone, whether it has a secure lock screen, is read from the phone and
 * the assertion follows it, so every run asserts something and a failure names the API level. Every Keystore alias
 * and every directory the test creates is removed afterwards.
 */
@RunWith(AndroidJUnit4::class)
class VaultKeystoreDeviceTest {

    private lateinit var context: Context
    private lateinit var keys: AndroidKeystoreKeys
    private val logged = CopyOnWriteArrayList<String>()
    private val aliases = mutableListOf<String>()
    private lateinit var directory: File

    @Before
    fun open() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        keys = AndroidKeystoreKeys(context, Logger(LogSink { _, tag, message -> logged.add("$tag $message") }))
        directory = File(context.noBackupFilesDir, "vault-device-test-${UUID.randomUUID()}")
    }

    @After
    fun close() {
        aliases.forEach { keys.delete(it) }
        directory.deleteRecursively()
    }

    private fun newAlias(kind: String): String = "easyfact.vault.test.$kind.${UUID.randomUUID()}".also { aliases.add(it) }

    @Test
    fun anAuthBoundKeyIsMadeExactlyWhenThePhoneHasASecureLockScreen() {
        val secure = context.getSystemService(KeyguardManager::class.java).isDeviceSecure

        val result = keys.generateInner(newAlias("inner"))

        if (secure) {
            assertTrue("API ${Build.VERSION.SDK_INT}: a secure phone refused the key: $result", result is Outcome.Ok)
        } else {
            assertEquals("API ${Build.VERSION.SDK_INT}", Outcome.Err(VaultError.NoSecureLockScreen), result)
        }
    }

    @Test
    fun theOuterKeySealsAndOpensAndRefusesDifferentAssociatedData() {
        val alias = newAlias("outer")
        val key = (keys.generateOuter(alias) as? Outcome.Ok)?.value
        assertNotNull("API ${Build.VERSION.SDK_INT}: the outer key could not be made", key)
        val plaintext = ByteArray(24) { (it * 3).toByte() }
        val aad = "easyfact.vault.v1|1|DEVICE_CREDENTIAL".toByteArray()

        val sealed = PasswordSealing.seal(PasswordSealing.encryptCipher(key!!), plaintext, aad)
        val reopened = PasswordSealing.open(PasswordSealing.decryptCipher(key, sealed.iv), sealed, aad)
        assertArrayEquals("API ${Build.VERSION.SDK_INT}", plaintext, reopened)

        try {
            PasswordSealing.open(PasswordSealing.decryptCipher(key, sealed.iv), sealed, "easyfact.vault.v1|2|DEVICE_CREDENTIAL".toByteArray())
            fail("API ${Build.VERSION.SDK_INT}: a blob opened under different associated data")
        } catch (_: GeneralSecurityException) {
            // The tag check refused it, as it must.
        }
        assertTrue("the alias must be listed", alias in keys.aliases())
        assertTrue("the key must be readable back", keys.key(alias) != null)
    }

    @Test
    fun aDecryptCipherForAMissingKeyIsATypedFailureNotAnException() {
        val result = keys.decryptCipher(newAlias("missing"), ByteArray(12))

        assertTrue("API ${Build.VERSION.SDK_INT}: $result", result is Outcome.Err)
    }

    @Test
    fun theFileStoreWritesListsReadsAndDeletesUnderTheNoBackupDirectoryLeavingNoTemporaryFile() {
        val files = NoBackupCertificateFiles(directory)
        val bytes = ByteArray(2048) { it.toByte() }

        assertTrue("API ${Build.VERSION.SDK_INT}: the write failed", files.writeAtomically("certificate-1.p12", bytes))

        assertEquals(setOf("certificate-1.p12"), files.list())
        assertArrayEquals(bytes, files.read("certificate-1.p12"))
        assertTrue("the directory must be under the no-backup directory", directory.canonicalPath.startsWith(context.noBackupFilesDir.canonicalPath))
        files.delete("certificate-1.p12")
        assertEquals(emptySet<String>(), files.list())
    }

    @Test
    fun theKeySecurityLevelIsLoggedForThisApiLevelWithoutNamingTheAlias() {
        val alias = newAlias("outer")
        keys.generateOuter(alias)

        val level = logged.firstOrNull { it.contains("security level") }
        Log.i("VaultKeystore", "API ${Build.VERSION.SDK_INT} (${Build.MODEL}): ${level ?: "no security level logged"}")

        assertNotNull("API ${Build.VERSION.SDK_INT}: no security level was logged: $logged", level)
        assertTrue("the alias must not reach the log: $level", !level!!.contains(alias))
    }
}
