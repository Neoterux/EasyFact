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
package com.neoterux.easyfact.core.log

import com.neoterux.easyfact.R
import com.neoterux.easyfact.data.local.issuer.IssuerProfileEntity
import com.neoterux.easyfact.data.local.vault.CertificateVaultEntity
import com.neoterux.easyfact.data.repository.StoredIssuerForm
import com.neoterux.easyfact.feature.certificate.ui.AccessMessage
import com.neoterux.easyfact.feature.certificate.ui.CertificateOverview
import com.neoterux.easyfact.feature.certificate.ui.CertificateUiState
import com.neoterux.easyfact.feature.certificate.ui.EntryOption
import com.neoterux.easyfact.feature.certificate.ui.ImportStep
import com.neoterux.easyfact.feature.issuer.ui.IssuerFormFields
import com.neoterux.easyfact.feature.issuer.ui.IssuerFormUiState
import com.neoterux.easyfact.feature.issuer.ui.PrefillOffer
import com.neoterux.easyfact.feature.sequentials.ui.SequentialsUiState
import com.neoterux.easyfact.feature.setup.ui.SetupHubUiState
import com.neoterux.easyfact.feature.setup.ui.SetupItem
import com.neoterux.easyfact.feature.setup.ui.SetupRowUi
import com.neoterux.easyfact.feature.vault.domain.CertificateSummary
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import com.neoterux.easyfact.feature.vault.domain.UnlockSecret
import com.neoterux.easyfact.feature.vault.domain.VaultError
import com.neoterux.easyfact.feature.vault.domain.VaultStage
import com.neoterux.easyfact.feature.vault.domain.VaultState
import com.neoterux.easyfact.invoicing.certificate.CertificateCandidate
import com.neoterux.easyfact.invoicing.certificate.CertificateError
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.mapping.RimpeLegend
import com.neoterux.easyfact.invoicing.setup.CounterKey
import com.neoterux.easyfact.invoicing.setup.IssuerField
import com.neoterux.easyfact.invoicing.setup.IssuerForm
import com.neoterux.easyfact.invoicing.setup.ItemState
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import java.time.Instant
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DIAG-04 and AGENTS.md section 7: no identity-holding type of the app renders a RUC, a holder name, a password, a
 * PIN or byte content through `toString()`. That is what a stray `println`, a string template in a log call or a
 * crash report would print, and the on-device diagnostics log would keep it.
 *
 * **Adding an identity-holding type to the app means adding it to [types] by hand.** The list is explicit on
 * purpose: nothing finds a new type for you, so a type that is not listed is not proven redacted. Each entry is
 * built with a planted value in every text, number and byte field, and its rendering must contain none of them.
 *
 * Types that deliberately render their codes (a counter key is an establishment and an emission point, not identity)
 * are listed too: they must still render no identity value.
 */
class RedactionTest {

    private val ruc = SyntheticIdNumbers.privateRuc(21)
    private val holder = "Test Holder"
    private val password = "synthetic-password"
    private val pin = "246813"
    private val bytes = ByteArray(BYTE_COUNT) { 0x41 }
    private val instant = Instant.parse("2026-10-27T12:00:00Z")

    private val form = IssuerForm(
        ruc = ruc,
        legalName = holder,
        tradeName = holder,
        headOfficeAddress = "$holder street",
        establishment = "001",
        emissionPoint = "002",
        accountingRequired = true,
        specialTaxpayerNumber = ruc,
        rimpeLegend = RimpeLegend.NONE,
        withholdingAgentNumber = ruc,
    )

    private val fields = IssuerFormFields(
        ruc = ruc,
        legalName = holder,
        tradeName = holder,
        headOfficeAddress = "$holder street",
        establishment = "001",
        emissionPoint = "002",
        accountingRequired = true,
        specialTaxpayerNumber = ruc,
        rimpeLegend = RimpeLegend.NONE,
        withholdingAgentNumber = ruc,
    )

    private val summary = CertificateSummary(holder, instant, instant, setOf(ruc))
    private val entry = EntryOption(id = 1, holderName = holder, notAfter = instant)
    private val overview = CertificateOverview(
        holderName = holder,
        notAfter = instant,
        daysLeft = 30,
        reminderTier = 30,
        expired = false,
        notYetValid = false,
        mode = ProtectionMode.APP_PIN,
        needsReentry = false,
    )

    /** Every identity-holding type of the app, built once, by the name it is reported under. */
    private val types: Map<String, Any> = linkedMapOf(
        "IssuerProfileEntity" to IssuerProfileEntity(
            ruc = ruc,
            legalName = holder,
            tradeName = holder,
            headOfficeAddress = "$holder street",
            establishment = "001",
            emissionPoint = "002",
            accountingRequired = true,
            specialTaxpayerNumber = ruc,
            rimpeLegend = "NONE",
            withholdingAgentNumber = ruc,
            updatedAt = 1L,
        ),
        "CertificateVaultEntity" to CertificateVaultEntity(
            fileName = "$holder.p12",
            fileGeneration = 1L,
            keyGeneration = 1L,
            protectionMode = ProtectionMode.APP_PIN.name,
            innerKeyAlias = "$holder-inner",
            outerKeyAlias = "$holder-outer",
            wrappedPassword = bytes,
            innerIv = bytes,
            outerIv = bytes,
            pinSalt = bytes,
            pinIterations = 1_000,
            pinLastFailureAt = 1L,
            entryAlias = "$holder-entry",
            holderName = holder,
            rucCandidates = ruc,
            notBefore = 1L,
            notAfter = 2L,
            importedAt = 1L,
        ),
        "IssuerForm" to form,
        "StoredIssuerForm" to StoredIssuerForm(form, legendNeedsReview = false),
        "IssuerFormFields" to fields,
        "IssuerFormUiState" to IssuerFormUiState(
            fields = fields,
            errors = mapOf(IssuerField.RUC to R.string.setup_row_issuer),
            prefill = PrefillOffer(holder, ruc),
            loaded = true,
        ),
        "PrefillOffer" to PrefillOffer(holder, ruc),
        "CertificateCandidate" to CertificateCandidate("$holder-entry", holder, instant, instant, setOf(ruc)),
        "CertificateSummary" to summary,
        "VaultState.Ready" to VaultState.Ready(summary, ProtectionMode.APP_PIN),
        "VaultState.NeedsReentry" to VaultState.NeedsReentry(summary),
        "VaultError.Certificate" to VaultError.Certificate(CertificateError.Expired(instant)),
        "VaultError.StorageFailed" to VaultError.StorageFailed(VaultStage.SEAL),
        "VaultError.WrongPin" to VaultError.WrongPin(attemptsLeft = 3),
        "VaultError.PinThrottled" to VaultError.PinThrottled(instant),
        "UnlockSecret.Pin" to UnlockSecret.Pin(pin.toCharArray()),
        "UnlockSecret.Password" to UnlockSecret.Password(password.toCharArray()),
        "CertificateOverview" to overview,
        "EntryOption" to entry,
        "ImportStep.ChooseEntry" to ImportStep.ChooseEntry(listOf(entry)),
        "CertificateUiState" to CertificateUiState(
            loaded = true,
            overview = overview,
            import = ImportStep.ChooseEntry(listOf(entry)),
            secretRequest = ProtectionMode.APP_PIN,
            secretError = AccessMessage.WrongPin(attemptsLeft = 3),
        ),
        "SetupHubUiState" to SetupHubUiState(
            environment = Environment.TEST,
            canIssue = false,
            missing = listOf(R.string.setup_row_issuer),
            rows = listOf(SetupRowUi(SetupItem.ISSUER, R.string.setup_row_issuer, R.string.issuer_status_complete, ItemState.PASS)),
        ),
        "SequentialsUiState" to SequentialsUiState(
            loaded = true,
            key = CounterKey(Environment.TEST, CounterKey.FACTURA, "001", "002"),
            input = "41",
            preview = "001-002-000000042",
        ),
    )

    @Test
    fun noIdentityHoldingTypeRendersAnIdentityValue() {
        val planted = mapOf(
            "the RUC" to ruc,
            "the holder name" to holder,
            "the password" to password,
            "the PIN" to pin,
            "the byte content as text" to String(bytes, Charsets.US_ASCII),
            "the byte content as numbers" to bytes.joinToString(", "),
        )

        val leaks = ArrayList<String>()
        for ((name, value) in types) {
            val rendered = value.toString()
            for ((what, secret) in planted) {
                if (rendered.contains(secret)) leaks += "$name renders $what"
            }
        }

        assertTrue("identity values leaked through toString(): $leaks", leaks.isEmpty())
    }

    @Test
    fun theListNamesEveryTypeTheKdocPromises() {
        assertTrue("only ${types.size} types are listed", types.size >= MINIMUM_TYPES)
        val required = listOf(
            "IssuerProfileEntity", "CertificateVaultEntity", "IssuerFormFields", "IssuerFormUiState", "CertificateSummary",
            "VaultState.Ready", "UnlockSecret.Pin", "UnlockSecret.Password", "CertificateOverview", "EntryOption",
            "CertificateUiState", "SetupHubUiState", "SequentialsUiState", "PrefillOffer",
        )
        assertTrue("missing from the list: ${required - types.keys}", types.keys.containsAll(required))
    }

    @Test
    fun theSecretsThemselvesAreNotTheEmptyString() {
        // Guards the test: a planted value that were empty would be "contained" in everything and fail for no reason,
        // and a RUC generator that returned nothing would make the leak check vacuous.
        assertFalse(ruc.isEmpty())
        assertTrue(ruc.length == RUC_LENGTH)
    }

    private companion object {
        const val BYTE_COUNT = 24
        const val MINIMUM_TYPES = 14
        const val RUC_LENGTH = 13
    }
}
