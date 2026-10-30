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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.cert.X509Certificate
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * D-13: the matcher is strict about what counts as a RUC and agnostic about where it sits. Failure
 * messages name the kind and index of a synthetic number and never print one.
 */
class RucInCertificateTest {

    private val now: Instant = Instant.parse("2026-01-15T12:00:00Z")

    private fun certificate(
        ruc: String?,
        placement: RucPlacement,
        holderName: String = "Test Holder",
    ): X509Certificate = SyntheticCertificates.signingIdentity(
        holderName = holderName,
        ruc = ruc,
        placement = placement,
        notBefore = now.minus(1, ChronoUnit.DAYS),
        notAfter = now.plus(365, ChronoUnit.DAYS),
    ).certificate

    @Test
    fun everyPlacementButNone_yieldsExactlyTheRuc() {
        val ruc = SyntheticIdNumbers.privateRuc(11)
        for (placement in RucPlacement.values()) {
            if (placement == RucPlacement.NONE) continue
            val candidates = RucInCertificate.candidates(certificate(ruc, placement))
            assertTrue("$placement: expected only privateRuc(11), found ${candidates.size} candidate(s)", candidates == setOf(ruc))
        }
    }

    @Test
    fun noPlacement_yieldsNoCandidateAndNeverMatches() {
        val candidates = RucInCertificate.candidates(certificate(null, RucPlacement.NONE))
        assertTrue("expected no candidate, found ${candidates.size}", candidates.isEmpty())
        assertFalse(RucInCertificate.matches(candidates, SyntheticIdNumbers.privateRuc(11)))
    }

    @Test
    fun aNaturalPersonCertificateCarryingOnlyTheCedula_yieldsTheCedulaPlusOneEstablishment() {
        val candidates = RucInCertificate.candidates(certificate(SyntheticIdNumbers.cedula(0), RucPlacement.SUBJECT_SERIAL_NUMBER))
        assertTrue("expected only naturalRuc(0), found ${candidates.size} candidate(s)", candidates == setOf(SyntheticIdNumbers.naturalRuc(0)))
        assertTrue(RucInCertificate.matches(candidates, SyntheticIdNumbers.naturalRuc(0)))
    }

    @Test
    fun aNaturalPersonRucCarriedInFull_isACandidateAsItStands() {
        val candidates = RucInCertificate.candidates(certificate(SyntheticIdNumbers.naturalRuc(2), RucPlacement.EXTENSION_UTF8))
        assertTrue("expected only naturalRuc(2), found ${candidates.size} candidate(s)", candidates == setOf(SyntheticIdNumbers.naturalRuc(2)))
    }

    @Test
    fun aPublicEntityRuc_isACandidate() {
        val candidates = RucInCertificate.candidates(certificate(SyntheticIdNumbers.publicRuc(4), RucPlacement.SUBJECT_SERIAL_NUMBER))
        assertTrue("expected only publicRuc(4), found ${candidates.size} candidate(s)", candidates == setOf(SyntheticIdNumbers.publicRuc(4)))
    }

    @Test
    fun aRucInsideALongerDigitRun_isNeverACandidate() {
        val ruc = SyntheticIdNumbers.privateRuc(3)
        for (placement in listOf(RucPlacement.SUBJECT_SERIAL_NUMBER, RucPlacement.EXTENSION_UTF8)) {
            for (longer in listOf(ruc + "7", "7" + ruc)) {
                val candidates = RucInCertificate.candidates(certificate(longer, placement))
                assertTrue("$placement: a 14-digit run holding privateRuc(3) produced ${candidates.size} candidate(s)", candidates.isEmpty())
            }
        }
    }

    @Test
    fun aRucWhoseCheckDigitFails_isNeverACandidate() {
        val broken = SyntheticIdNumbers.withWrongCheckDigit(SyntheticIdNumbers.privateRuc(3), 9)
        val candidates = RucInCertificate.candidates(certificate(broken, RucPlacement.SUBJECT_SERIAL_NUMBER))
        assertTrue("a privateRuc(3) with a wrong check digit produced ${candidates.size} candidate(s)", candidates.isEmpty())
        val brokenCedula = SyntheticIdNumbers.withWrongCheckDigit(SyntheticIdNumbers.cedula(0), 9)
        val cedulaCandidates = RucInCertificate.candidates(certificate(brokenCedula, RucPlacement.SUBJECT_SERIAL_NUMBER))
        assertTrue("a cedula(0) with a wrong check digit produced ${cedulaCandidates.size} candidate(s)", cedulaCandidates.isEmpty())
    }

    @Test
    fun aCedulaInsideALongerRun_isNotACandidate() {
        val longer = SyntheticIdNumbers.cedula(0) + "7"
        val candidates = RucInCertificate.candidates(certificate(longer, RucPlacement.SUBJECT_SERIAL_NUMBER))
        assertTrue("an 11-digit run holding cedula(0) produced ${candidates.size} candidate(s)", candidates.isEmpty())
    }

    @Test
    fun lettersAroundTheDigits_doNotHideTheRuc() {
        val ruc = SyntheticIdNumbers.privateRuc(3)
        val candidates = RucInCertificate.candidates(certificate("AB-" + ruc + "-CD", RucPlacement.SUBJECT_SERIAL_NUMBER))
        assertTrue("expected only privateRuc(3), found ${candidates.size} candidate(s)", candidates == setOf(ruc))
    }

    @Test
    fun twoNumbersInOneCertificate_areBothCandidatesAndOnlyTheIssuersMatches() {
        val first = SyntheticIdNumbers.privateRuc(5)
        val second = SyntheticIdNumbers.privateRuc(6)
        val candidates = RucInCertificate.candidates(
            certificate(first, RucPlacement.SUBJECT_COMMON_NAME_TEXT, holderName = "Test Holder $second"),
        )
        assertTrue("expected privateRuc(5) and privateRuc(6), found ${candidates.size} candidate(s)", candidates == setOf(first, second))
        assertTrue(RucInCertificate.matches(candidates, first))
        assertTrue(RucInCertificate.matches(candidates, second))
        assertFalse(RucInCertificate.matches(candidates, SyntheticIdNumbers.privateRuc(7)))
    }

    @Test
    fun digitsOutsideAscii_areNotDigits() {
        val ruc = SyntheticIdNumbers.privateRuc(3)
        // Fullwidth digits U+FF10..U+FF19 are digits to Character.isDigit and are not ASCII digits.
        val fullwidth = ruc.map { (it.code - '0'.code + 0xFF10).toChar() }.joinToString("")
        val candidates = RucInCertificate.candidates(certificate(null, RucPlacement.NONE, holderName = "Test $fullwidth"))
        assertTrue("fullwidth digits produced ${candidates.size} candidate(s)", candidates.isEmpty())
    }

    @Test
    fun matches_isFalseForAnEmptySetAndForAnyValueOutsideTheSet() {
        assertFalse(RucInCertificate.matches(emptySet(), SyntheticIdNumbers.privateRuc(1)))
        assertFalse(RucInCertificate.matches(setOf(SyntheticIdNumbers.privateRuc(1)), SyntheticIdNumbers.privateRuc(2)))
        assertFalse(RucInCertificate.matches(setOf(SyntheticIdNumbers.naturalRuc(1)), SyntheticIdNumbers.cedula(1)))
    }
}
