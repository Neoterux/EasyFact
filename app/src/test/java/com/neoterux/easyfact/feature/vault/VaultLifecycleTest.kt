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

package com.neoterux.easyfact.feature.vault

import com.neoterux.easyfact.feature.vault.domain.AuthPurpose
import com.neoterux.easyfact.feature.vault.domain.PasswordSealing
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import com.neoterux.easyfact.feature.vault.domain.VaultError
import com.neoterux.easyfact.feature.vault.domain.VaultState
import com.neoterux.easyfact.invoicing.certificate.CertificateError
import com.neoterux.easyfact.invoicing.result.Outcome
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The certificate key lifecycle (SETUP-08, D-11, D-12): an invalidated key is found before signing and repaired by
 * typing the password again, without losing the certificate file. Every layer is real except the Keystore.
 */
class VaultLifecycleTest {

    private lateinit var rig: VaultRig
    private val password get() = VaultFixtures.PASSWORD.toCharArray()
    private val fixture = VaultFixtures.threeEntries

    @Before
    fun open() {
        rig = VaultRig(security = FakeDeviceSecurity(secure = true))
        runBlocking { rig.db.issuerProfileDao().upsert(VaultFixtures.issuerRow()) }
    }

    @After
    fun close() = rig.close()

    private suspend fun commit(mode: ProtectionMode = ProtectionMode.DEVICE_CREDENTIAL, pin: String? = null) {
        val candidate = (rig.vault.inspect(fixture.store, password) as Outcome.Ok).value.single()
        val committed = rig.vault.commit(fixture.store, password, candidate, mode, pin?.toCharArray())
        assertTrue("commit failed: $committed", committed is Outcome.Ok)
    }

    private suspend fun row() = rig.dao.get()!!

    @Test
    fun anInvalidatedKeyIsFoundWithoutAPromptAndTheRowNeedsReentryWithItsFileKept() = runBlocking {
        commit()
        val before = row()
        rig.keys.invalidate(before.innerKeyAlias!!)
        rig.authenticator.purposes.clear()

        rig.vault.refreshKeyHealth()

        assertTrue("no prompt may be shown", rig.authenticator.purposes.isEmpty())
        assertTrue(row().needsReentry)
        val state = rig.vault.state.first()
        assertTrue("state was $state", state is VaultState.NeedsReentry)
        assertArrayEquals("the file is kept", fixture.store, rig.files.read(before.fileName))
        assertEquals(Outcome.Err(VaultError.NeedsPasswordReentry), rig.vault.unlockForSigning())
    }

    @Test
    fun reenteringThePasswordCreatesANewKeyGenerationKeepsTheFileAndUnlocksAgain() = runBlocking {
        commit()
        val before = row()
        rig.keys.invalidate(before.innerKeyAlias!!)
        rig.vault.refreshKeyHealth()
        rig.authenticator.purposes.clear()

        val reentered = rig.vault.reenterPassword(password, ProtectionMode.DEVICE_CREDENTIAL, null)

        assertTrue("re-entry failed: $reentered", reentered is Outcome.Ok)
        val after = row()
        assertEquals(before.keyGeneration + 1, after.keyGeneration)
        assertEquals(PasswordSealing.innerAlias(after.keyGeneration), after.innerKeyAlias)
        assertEquals(PasswordSealing.outerAlias(after.keyGeneration), after.outerKeyAlias)
        assertEquals("the file name is unchanged", before.fileName, after.fileName)
        assertEquals(before.fileGeneration, after.fileGeneration)
        assertFalse(after.needsReentry)
        assertEquals(
            "only the new generation's keys remain",
            setOf(after.innerKeyAlias, after.outerKeyAlias),
            rig.keys.aliases(),
        )
        assertEquals(setOf(before.fileName), rig.files.list())
        assertEquals("one device prompt, to seal", listOf(AuthPurpose.SEAL_PASSWORD), rig.authenticator.purposes.toList())

        val unlocked = rig.vault.unlockForSigning()
        assertTrue("unlock failed: $unlocked", unlocked is Outcome.Ok)
        assertEquals(fixture.second.certificate, (unlocked as Outcome.Ok).value.certificate)
        val state = rig.vault.state.first()
        assertTrue("state was $state", state is VaultState.Ready)
    }

    @Test
    fun aWrongPasswordOnReentryChangesNothing() = runBlocking {
        commit()
        rig.keys.invalidate(row().innerKeyAlias!!)
        rig.vault.refreshKeyHealth()
        val rowBefore = row()
        val aliasesBefore = rig.keys.aliases()
        val filesBefore = rig.files.list()
        rig.authenticator.purposes.clear()

        val result = rig.vault.reenterPassword("not-the-password".toCharArray(), ProtectionMode.DEVICE_CREDENTIAL, null)

        assertEquals(Outcome.Err(VaultError.Certificate(CertificateError.WrongPassword)), result)
        assertEquals("the row is byte-identical", rowBefore, row())
        assertEquals(aliasesBefore, rig.keys.aliases())
        assertEquals(filesBefore, rig.files.list())
        assertTrue("no key was made, so no prompt", rig.authenticator.purposes.isEmpty())
        assertNotNull(rig.files.read(rowBefore.fileName))
        assertNull(rowBefore.pinSalt)
    }
}
