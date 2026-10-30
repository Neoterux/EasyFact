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

import com.neoterux.easyfact.testing.RucPlacement
import com.neoterux.easyfact.testing.SyntheticCertificates
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import com.neoterux.easyfact.testing.Pkcs12Encoding
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * The tracer slice of D-13: a store minted at test time, loaded the way the vault will load it,
 * yields the issuer RUC through the matcher. Failure messages name the kind and index of a
 * synthetic number and never print it.
 */
class RucInCertificateTracerTest {

    private val now: Instant = Instant.parse("2026-01-15T12:00:00Z")
    private val password: CharArray = SyntheticCertificates.DEFAULT_PASSWORD.toCharArray()

    private fun loadedCertificate(ruc: String): X509Certificate {
        val identity = SyntheticCertificates.signingIdentity(
            holderName = "Test Holder",
            ruc = ruc,
            placement = RucPlacement.SUBJECT_SERIAL_NUMBER,
            notBefore = now.minus(1, ChronoUnit.DAYS),
            notAfter = now.plus(365, ChronoUnit.DAYS),
        )
        val bytes = SyntheticCertificates.pkcs12(identity, password, Pkcs12Encoding.LEGACY_PBE)
        val store = KeyStore.getInstance("PKCS12")
        store.load(ByteArrayInputStream(bytes), password)
        return store.getCertificate("signing") as X509Certificate
    }

    @Test
    fun aMintedStoreCarryingTheIssuerRuc_yieldsExactlyThatRucAsACandidate() {
        val ruc = SyntheticIdNumbers.privateRuc(3)
        val candidates = RucInCertificate.candidates(loadedCertificate(ruc))
        assertTrue("privateRuc(3) was not the only candidate; found ${candidates.size} candidate(s)", candidates == setOf(ruc))
    }

    @Test
    fun matches_isTrueForTheIssuerRucAndFalseForAnother() {
        val candidates = RucInCertificate.candidates(loadedCertificate(SyntheticIdNumbers.privateRuc(3)))
        assertTrue("privateRuc(3) should match", RucInCertificate.matches(candidates, SyntheticIdNumbers.privateRuc(3)))
        assertFalse("privateRuc(4) should not match", RucInCertificate.matches(candidates, SyntheticIdNumbers.privateRuc(4)))
    }
}
