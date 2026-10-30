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
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import com.neoterux.easyfact.feature.vault.domain.VaultState
import com.neoterux.easyfact.invoicing.certificate.CertificateCandidate
import com.neoterux.easyfact.invoicing.result.Outcome
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Tracer for SETUP-05 and SETUP-08: a `.p12` is inspected, its chosen entry committed under device-credential
 * protection, and unlocked back to the identity of exactly that entry. The Keystore, the prompt and the files are
 * fakes behind the vault's ports, so the whole path runs on the JVM.
 */
class CertificateVaultTracerTest {

    private lateinit var rig: VaultRig
    private val password get() = VaultFixtures.PASSWORD.toCharArray()
    private val fixture = VaultFixtures.threeEntries

    @Before
    fun open() {
        rig = VaultRig()
        runBlocking { rig.db.issuerProfileDao().upsert(VaultFixtures.issuerRow()) }
    }

    @After
    fun close() = rig.close()

    private suspend fun chosenCandidate(): CertificateCandidate {
        val inspected = rig.vault.inspect(fixture.store, password)
        val candidates = (inspected as Outcome.Ok).value
        assertEquals("only the entry for the issuer's RUC survives", 1, candidates.size)
        return candidates.single()
    }

    @Test
    fun inspectKeepsOnlyTheEntryThatCarriesTheIssuersRuc() = runBlocking {
        val candidate = chosenCandidate()

        assertEquals("second", candidate.entryAlias)
        assertEquals(VaultFixtures.HOLDER, candidate.holderName)
    }

    @Test
    fun anImportedCertificateUnlocksToTheIdentityOfTheChosenNonFirstEntry() = runBlocking {
        val candidate = chosenCandidate()

        val committed = rig.vault.commit(fixture.store, password, candidate, ProtectionMode.DEVICE_CREDENTIAL)
        assertTrue("commit failed: $committed", committed is Outcome.Ok)

        val row = rig.dao.get()
        assertNotNull(row)
        assertEquals("DEVICE_CREDENTIAL", row!!.protectionMode)
        assertEquals("second", row.entryAlias)
        assertEquals(1L, row.keyGeneration)
        assertEquals(1L, row.fileGeneration)
        assertNotNull(row.innerIv)
        assertNotNull(row.outerIv)
        assertArrayEquals(fixture.store, rig.files.read("certificate-1.p12"))

        val unlocked = rig.vault.unlockForSigning()
        assertTrue("unlock failed: $unlocked", unlocked is Outcome.Ok)
        val identity = (unlocked as Outcome.Ok).value
        assertEquals(fixture.second.certificate, identity.certificate)
        assertEquals(
            "the device prompt is shown once to seal and once to unlock",
            listOf(AuthPurpose.SEAL_PASSWORD, AuthPurpose.UNLOCK_FOR_SIGNING),
            rig.authenticator.purposes,
        )
    }

    @Test
    fun theStoredPasswordColumnHoldsNoPasswordBytes() = runBlocking {
        rig.vault.commit(fixture.store, password, chosenCandidate(), ProtectionMode.DEVICE_CREDENTIAL)

        val row = rig.dao.get()!!
        val passwordBytes = VaultFixtures.PASSWORD.toByteArray(Charsets.UTF_8)
        assertFalse("the password is readable in wrapped_password", containsRun(row.wrappedPassword!!, passwordBytes))
        assertFalse("the password is readable in inner_iv", containsRun(row.innerIv!!, passwordBytes))
        assertFalse("the password is readable in outer_iv", containsRun(row.outerIv!!, passwordBytes))
    }

    @Test
    fun theStateFlowEmitsReadyWithTheHolderName() = runBlocking {
        assertEquals(VaultState.Empty, rig.vault.state.first())

        rig.vault.commit(fixture.store, password, chosenCandidate(), ProtectionMode.DEVICE_CREDENTIAL)

        val state = rig.vault.state.first()
        assertTrue("state was $state", state is VaultState.Ready)
        assertEquals(VaultFixtures.HOLDER, (state as VaultState.Ready).summary.holderName)
        assertEquals(ProtectionMode.DEVICE_CREDENTIAL, state.mode)
    }
}
