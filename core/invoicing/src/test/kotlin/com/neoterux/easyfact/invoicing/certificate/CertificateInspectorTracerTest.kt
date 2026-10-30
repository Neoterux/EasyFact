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
import com.neoterux.easyfact.testing.SyntheticIdentity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.interfaces.RSAPrivateKey
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * The tracer slice of SETUP-05 to SETUP-07: a store minted at test time is opened by
 * [CertificateInspector], becomes a [CertificateCandidate], and the candidate's alias reopens as the
 * signer's [com.neoterux.easyfact.invoicing.signing.SigningIdentity].
 *
 * Synthetic numbers are never printed: assertions name the kind and index.
 */
class CertificateInspectorTracerTest {

    private val now: Instant = Instant.parse("2026-01-15T12:00:00Z")
    private val clock: Clock = Clock.fixed(now, ZoneOffset.UTC)
    private val password: CharArray = SyntheticCertificates.DEFAULT_PASSWORD.toCharArray()
    private val ruc: String = SyntheticIdNumbers.privateRuc(5)

    private fun mintedIdentity(): SyntheticIdentity = SyntheticCertificates.signingIdentity(
        holderName = "Test Holder",
        ruc = ruc,
        placement = RucPlacement.SUBJECT_SERIAL_NUMBER,
        notBefore = now.minus(1, ChronoUnit.DAYS),
        notAfter = now.plus(365, ChronoUnit.DAYS),
    )

    private fun storeOf(identity: SyntheticIdentity): ByteArray =
        SyntheticCertificates.pkcs12(identity, password, Pkcs12Encoding.LEGACY_PBE)

    @Test
    fun aMintedStore_becomesOneCandidateWithItsHolderValidityAndRuc() {
        val identity = mintedIdentity()
        val outcome = CertificateInspector.inspect(storeOf(identity), password, ruc, clock)

        assertTrue("expected Ok but got $outcome", outcome is Outcome.Ok)
        val candidates = (outcome as Outcome.Ok).value
        assertEquals(1, candidates.size)
        val candidate = candidates.single()
        assertEquals("Test Holder", candidate.holderName)
        assertEquals(identity.certificate.notBefore.toInstant(), candidate.notBefore)
        assertEquals(identity.certificate.notAfter.toInstant(), candidate.notAfter)
        assertTrue("privateRuc(5) was not among the candidates", ruc in candidate.rucCandidates)
    }

    @Test
    fun theChosenAlias_reopensAsTheSignersIdentity() {
        val identity = mintedIdentity()
        val store = storeOf(identity)
        val candidate = (CertificateInspector.inspect(store, password, ruc, clock) as Outcome.Ok).value.single()

        val outcome = CertificateInspector.identity(store, password, candidate.entryAlias)

        assertTrue("expected Ok but got $outcome", outcome is Outcome.Ok)
        val signing = (outcome as Outcome.Ok).value
        assertEquals(identity.certificate, signing.certificate)
        val key = signing.privateKey
        assertTrue("the key is not an RSA private key", key is RSAPrivateKey)
        assertEquals(2048, (key as RSAPrivateKey).modulus.bitLength())
    }

    @Test
    fun aWrongPassword_isReportedAsWrongPassword() {
        val store = storeOf(mintedIdentity())

        val outcome = CertificateInspector.inspect(store, "not-the-password".toCharArray(), ruc, clock)

        assertEquals(Outcome.Err(CertificateError.WrongPassword), outcome)
    }

    @Test
    fun aStoreOverOneMebibyte_isRefusedAsTooLarge() {
        val oversized = ByteArray(CertificateInspector.MAX_STORE_BYTES + 1)

        assertEquals(Outcome.Err(CertificateError.TooLarge), CertificateInspector.inspect(oversized, password, ruc, clock))
        assertEquals(Outcome.Err(CertificateError.TooLarge), CertificateInspector.identity(oversized, password, "any"))
    }
}
