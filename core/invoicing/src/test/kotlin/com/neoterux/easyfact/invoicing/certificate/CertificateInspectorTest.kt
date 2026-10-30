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
import com.neoterux.easyfact.testing.KeyUsageSpec
import com.neoterux.easyfact.testing.Pkcs12Encoding
import com.neoterux.easyfact.testing.Pkcs12Entry
import com.neoterux.easyfact.testing.RucPlacement
import com.neoterux.easyfact.testing.SyntheticCertificates
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * Decision D-14 as an executable specification: which entries of a PKCS#12 file may sign, which
 * error is reported when none may, and how survivors are ordered (SETUP-06).
 *
 * Synthetic numbers are never printed: assertions name the kind and index.
 */
class CertificateInspectorTest {

    private val now: Instant = Instant.parse("2026-01-15T12:00:00Z")
    private val clock: Clock = Clock.fixed(now, ZoneOffset.UTC)
    private val password: CharArray = SyntheticCertificates.DEFAULT_PASSWORD.toCharArray()

    private val issuerRuc: String = SyntheticIdNumbers.privateRuc(10)
    private val otherRuc: String = SyntheticIdNumbers.privateRuc(11)

    private val validFrom: Instant = now.minus(1, ChronoUnit.DAYS)
    private val validUntil: Instant = now.plus(365, ChronoUnit.DAYS)

    private fun key(
        alias: String,
        holder: String,
        ruc: String?,
        notBefore: Instant = validFrom,
        notAfter: Instant = validUntil,
        usage: KeyUsageSpec = KeyUsageSpec.ABSENT,
    ): Pkcs12Entry.Key = Pkcs12Entry.Key(
        alias,
        SyntheticCertificates.signingIdentity(
            holderName = holder,
            ruc = ruc,
            placement = if (ruc == null) RucPlacement.NONE else RucPlacement.SUBJECT_SERIAL_NUMBER,
            notBefore = notBefore,
            notAfter = notAfter,
            keyUsage = usage,
        ),
    )

    private fun storeOf(vararg entries: Pkcs12Entry): ByteArray =
        SyntheticCertificates.pkcs12(entries.toList(), password, Pkcs12Encoding.LEGACY_PBE)

    private fun inspect(store: ByteArray, ruc: String? = issuerRuc) = CertificateInspector.inspect(store, password, ruc, clock)

    private fun candidatesOf(outcome: Outcome<List<CertificateCandidate>, CertificateError>): List<CertificateCandidate> {
        assertTrue("expected Ok but got $outcome", outcome is Outcome.Ok)
        return (outcome as Outcome.Ok).value
    }

    @Test
    fun theFilter_keepsOnlyTheValidKeyForTheIssuerRuc() {
        val expired = key("a", "Expired Holder", issuerRuc, now.minus(400, ChronoUnit.DAYS), now.minus(1, ChronoUnit.DAYS))
        val valid = key("b", "Valid Holder", issuerRuc)
        val foreign = key("c", "Foreign Holder", otherRuc)
        val certificateOnly = Pkcs12Entry.CertificateOnly("d", key("x", "Certificate Only Holder", issuerRuc).identity.certificate)

        val candidates = candidatesOf(inspect(storeOf(expired, valid, foreign, certificateOnly)))

        assertEquals(listOf("Valid Holder"), candidates.map { it.holderName })
        assertTrue("privateRuc(10) was not among the candidates", issuerRuc in candidates.single().rucCandidates)
    }

    @Test
    fun survivors_areOrderedByHolderName() {
        val store = storeOf(key("a", "Beta Holder", issuerRuc), key("b", "Alpha Holder", issuerRuc))

        assertEquals(listOf("Alpha Holder", "Beta Holder"), candidatesOf(inspect(store)).map { it.holderName })
    }

    @Test
    fun survivorsOfOneHolder_areOrderedByLatestNotAfterFirst() {
        val sooner = now.plus(100, ChronoUnit.DAYS)
        val later = now.plus(500, ChronoUnit.DAYS)
        val store = storeOf(
            key("a", "Same Holder", issuerRuc, notAfter = sooner),
            key("b", "Same Holder", issuerRuc, notAfter = later),
        )

        assertEquals(listOf(later, sooner), candidatesOf(inspect(store)).map { it.notAfter })
    }

    @Test
    fun anEcKeyOnly_isNoUsableKey() {
        val ec = Pkcs12Entry.Key("ec", SyntheticCertificates.ecP256(validFrom, validUntil))

        assertEquals(Outcome.Err(CertificateError.NoUsableKey), inspect(storeOf(ec)))
    }

    @Test
    fun anRsa1024KeyOnly_isNoUsableKey() {
        val small = Pkcs12Entry.Key("small", SyntheticCertificates.rsa(keyBits = 1024, notBefore = validFrom, notAfter = validUntil))

        assertEquals(Outcome.Err(CertificateError.NoUsableKey), inspect(storeOf(small)))
    }

    @Test
    fun aKeyEnciphermentOnlyKey_isNoUsableKey() {
        val encryptionOnly = key("a", "Encryption Holder", issuerRuc, usage = KeyUsageSpec.KEY_ENCIPHERMENT_ONLY)

        assertEquals(Outcome.Err(CertificateError.NoUsableKey), inspect(storeOf(encryptionOnly)))
    }

    @Test
    fun anAbsentKeyUsageAndEachSigningKeyUsage_areAccepted() {
        for (usage in listOf(KeyUsageSpec.ABSENT, KeyUsageSpec.DIGITAL_SIGNATURE, KeyUsageSpec.NON_REPUDIATION)) {
            val store = storeOf(key("a", "Usage Holder", issuerRuc, usage = usage))

            assertEquals("key usage $usage was refused", 1, candidatesOf(inspect(store)).size)
        }
    }

    @Test
    fun aStoreWithNoKeyEntryAtAll_isNoUsableKey() {
        val certificateOnly = Pkcs12Entry.CertificateOnly("a", key("x", "Certificate Only Holder", issuerRuc).identity.certificate)

        assertEquals(Outcome.Err(CertificateError.NoUsableKey), inspect(storeOf(certificateOnly)))
    }

    @Test
    fun onlyExpiredKeys_areExpiredWithTheLatestNotAfter() {
        val older = now.minus(30, ChronoUnit.DAYS)
        val newer = now.minus(2, ChronoUnit.DAYS)
        val store = storeOf(
            key("a", "First Holder", issuerRuc, now.minus(500, ChronoUnit.DAYS), older),
            key("b", "Second Holder", issuerRuc, now.minus(500, ChronoUnit.DAYS), newer),
        )

        assertEquals(Outcome.Err(CertificateError.Expired(newer)), inspect(store))
    }

    @Test
    fun onlyNotYetValidKeys_areNotYetValidWithTheEarliestNotBefore() {
        val earlier = now.plus(10, ChronoUnit.DAYS)
        val later = now.plus(50, ChronoUnit.DAYS)
        val store = storeOf(
            key("a", "First Holder", issuerRuc, later, later.plus(365, ChronoUnit.DAYS)),
            key("b", "Second Holder", issuerRuc, earlier, earlier.plus(365, ChronoUnit.DAYS)),
        )

        assertEquals(Outcome.Err(CertificateError.NotYetValid(earlier)), inspect(store))
    }

    @Test
    fun validKeysNoneOfWhichCarryTheIssuerRuc_areRucMismatch() {
        val store = storeOf(key("a", "First Holder", otherRuc), key("b", "Second Holder", null))

        assertEquals(Outcome.Err(CertificateError.RucMismatch), inspect(store))
    }

    @Test
    fun anUnknownIssuerRuc_skipsTheRucFilterAndReturnsEveryUsableKey() {
        val store = storeOf(key("a", "First Holder", issuerRuc), key("b", "Second Holder", otherRuc))

        val candidates = candidatesOf(inspect(store, ruc = null))

        assertEquals(listOf("First Holder", "Second Holder"), candidates.map { it.holderName })
        assertTrue("privateRuc(10) missing from the first candidate", issuerRuc in candidates[0].rucCandidates)
        assertTrue("privateRuc(11) missing from the second candidate", otherRuc in candidates[1].rucCandidates)
    }

    @Test
    fun validityIsHalfOpen_theInstantOfNotBeforeIsValidAndTheInstantOfNotAfterIsExpired() {
        val starting = key("a", "Starting Holder", issuerRuc, notBefore = now, notAfter = validUntil)
        val ending = key("b", "Ending Holder", issuerRuc, notBefore = validFrom, notAfter = now)

        assertEquals(listOf("Starting Holder"), candidatesOf(inspect(storeOf(starting, ending))).map { it.holderName })
        assertEquals(Outcome.Err(CertificateError.Expired(now)), inspect(storeOf(ending)))
    }

    @Test
    fun theErrorNamesTheStageAtWhichTheLastSurvivorFell_notTheFirstEntryToFail() {
        val expired = key("a", "Expired Holder", issuerRuc, now.minus(500, ChronoUnit.DAYS), now.minus(1, ChronoUnit.DAYS))
        val ec = Pkcs12Entry.Key("ec", SyntheticCertificates.ecP256(validFrom, validUntil))
        val certificateOnly = Pkcs12Entry.CertificateOnly("c", key("x", "Certificate Only Holder", issuerRuc).identity.certificate)

        val expiredOutcome = inspect(storeOf(ec, certificateOnly, expired))

        assertTrue("expected Expired but got $expiredOutcome", (expiredOutcome as Outcome.Err).error is CertificateError.Expired)
    }

    @Test
    fun anExpiredKeyAlongsideANotYetValidKey_isReportedAsExpired() {
        val expiredUntil = now.minus(1, ChronoUnit.DAYS)
        val futureFrom = now.plus(10, ChronoUnit.DAYS)
        val store = storeOf(
            key("a", "Expired Holder", issuerRuc, now.minus(500, ChronoUnit.DAYS), expiredUntil),
            key("b", "Future Holder", issuerRuc, futureFrom, futureFrom.plus(365, ChronoUnit.DAYS)),
        )

        assertEquals(Outcome.Err(CertificateError.Expired(expiredUntil)), inspect(store))
    }

    @Test
    fun theChosenSecondAlias_reopensAsItsOwnIdentity_notTheFirstEntrys() {
        val first = key("alias-one", "First Holder", issuerRuc)
        val second = key("alias-two", "Second Holder", issuerRuc)
        val third = key("alias-three", "Third Holder", issuerRuc)
        val store = storeOf(first, second, third)

        val chosen = candidatesOf(inspect(store)).single { it.holderName == "Second Holder" }
        val outcome = CertificateInspector.identity(store, password, chosen.entryAlias)

        assertTrue("expected Ok but got $outcome", outcome is Outcome.Ok)
        val certificate = (outcome as Outcome.Ok).value.certificate
        assertEquals(second.identity.certificate, certificate)
        assertFalse("the first entry's certificate came back", first.identity.certificate == certificate)
    }

    @Test
    fun anAliasThatIsNotAKeyEntry_isEntryNotFound() {
        val certificateOnly = Pkcs12Entry.CertificateOnly("only-cert", key("x", "Certificate Only Holder", issuerRuc).identity.certificate)
        val store = storeOf(key("a", "Valid Holder", issuerRuc), certificateOnly)

        assertEquals(Outcome.Err(CertificateError.EntryNotFound), CertificateInspector.identity(store, password, "only-cert"))
        assertEquals(Outcome.Err(CertificateError.EntryNotFound), CertificateInspector.identity(store, password, "missing"))
    }

    @Test
    fun theHolderName_survivesACommaAndNonAsciiLetters() {
        val store = storeOf(key("a", "Test, Ñandú Holder S.A.", issuerRuc))

        assertEquals(listOf("Test, Ñandú Holder S.A."), candidatesOf(inspect(store)).map { it.holderName })
    }

    @Test
    fun aCandidatesToString_revealsNeitherTheNumberNorTheHolderNorTheAlias() {
        val store = storeOf(key("secret-alias", "Private Holder", issuerRuc))

        val text = candidatesOf(inspect(store)).single().toString()

        assertFalse("the holder name leaked", text.contains("Private Holder"))
        assertFalse("the alias leaked", text.contains("secret-alias"))
        assertFalse("privateRuc(10) leaked", text.contains(issuerRuc))
    }
}
