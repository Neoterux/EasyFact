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

package com.neoterux.easyfact.feature.issuer

import com.neoterux.easyfact.R
import com.neoterux.easyfact.feature.issuer.ui.IssuerFormViewModel
import com.neoterux.easyfact.feature.vault.VaultFixtures
import com.neoterux.easyfact.feature.vault.domain.CertificateSummary
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import com.neoterux.easyfact.feature.vault.domain.VaultState
import com.neoterux.easyfact.invoicing.mapping.RimpeLegend
import com.neoterux.easyfact.invoicing.setup.IssuerField
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The form's rules, driven through the ViewModel against a real in-memory database. */
@OptIn(ExperimentalCoroutinesApi::class)
class IssuerFormViewModelTest {

    private lateinit var rig: IssuerRig

    @Before
    fun open() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        rig = IssuerRig()
    }

    @After
    fun close() {
        rig.close()
        Dispatchers.resetMain()
    }

    private suspend fun loadedForm(vault: VaultState = VaultState.Empty): IssuerFormViewModel =
        rig.form(MutableStateFlow(vault)).also { it.uiState.awaitState { state -> state.loaded } }

    private fun ready(holder: String, vararg rucs: String) = VaultState.Ready(
        CertificateSummary(holder, Instant.parse("2025-01-01T00:00:00Z"), Instant.parse("2030-01-01T00:00:00Z"), rucs.toSet()),
        ProtectionMode.DEVICE_CREDENTIAL,
    )

    @Test
    fun anAllBlankSaveShowsADistinctMessageUnderEachRequiredFieldAndStoresNothing() = runTest {
        val form = loadedForm()

        val state = form.saveAndSettle()

        assertEquals(
            setOf(
                IssuerField.RUC,
                IssuerField.LEGAL_NAME,
                IssuerField.HEAD_OFFICE_ADDRESS,
                IssuerField.ESTABLISHMENT,
                IssuerField.EMISSION_POINT,
            ),
            state.errors.keys,
        )
        assertTrue(state.errors.values.none { it == 0 })
        assertEquals(state.errors.size, state.errors.values.toSet().size)
        assertFalse(state.saved)
        assertNull(rig.database.issuerProfileDao().get())
    }

    @Test
    fun typingNeverProducesAnErrorUntilSaveIsTapped() = runTest {
        val form = loadedForm()

        form.onFieldChange(IssuerField.RUC, "12")
        form.onFieldChange(IssuerField.ESTABLISHMENT, "0")
        assertTrue(form.uiState.value.errors.isEmpty())

        val afterSave = form.saveAndSettle()
        assertTrue(IssuerField.RUC in afterSave.errors)

        form.onFieldChange(IssuerField.RUC, "123")
        assertFalse(IssuerField.RUC in form.uiState.value.errors)
        assertTrue(IssuerField.ESTABLISHMENT in form.uiState.value.errors)
    }

    @Test
    fun aWrongCheckDigitAndAnOutOfRangeCodeEachGetTheirOwnMessage() = runTest {
        val form = loadedForm()
        form.fillValidIssuer()
        form.onFieldChange(IssuerField.RUC, SyntheticIdNumbers.withWrongCheckDigit(IssuerData.ruc, 9))
        form.onFieldChange(IssuerField.ESTABLISHMENT, "000")

        val state = form.saveAndSettle()

        assertEquals(R.string.issuer_error_ruc_check_digit, state.errors[IssuerField.RUC])
        assertEquals(R.string.issuer_error_out_of_range, state.errors[IssuerField.ESTABLISHMENT])
        assertNotEquals(state.errors[IssuerField.RUC], state.errors[IssuerField.ESTABLISHMENT])
    }

    @Test
    fun theProviderRucIsStoredOnlyWhileTheToggleIsOnAndRequiredThen() = runTest {
        val form = loadedForm()
        form.fillValidIssuer()

        form.onFieldChange(IssuerField.PROVIDER_RUC, IssuerData.providerRuc)
        assertTrue(form.saveAndSettle().saved)
        assertNull(rig.database.issuerProfileDao().get()?.providerRuc)

        form.onProviderToggle(true)
        assertTrue(form.saveAndSettle().saved)
        assertEquals(IssuerData.providerRuc, rig.database.issuerProfileDao().get()?.providerRuc)

        form.onFieldChange(IssuerField.PROVIDER_RUC, "")
        val blank = form.saveAndSettle()
        assertEquals(setOf(IssuerField.PROVIDER_RUC), blank.errors.keys)
        assertEquals(R.string.issuer_error_required_provider_ruc, blank.errors[IssuerField.PROVIDER_RUC])
    }

    @Test
    fun theRimpeChoiceIsStoredAsItsName() = runTest {
        val form = loadedForm()
        form.fillValidIssuer()
        form.onRimpeChange(RimpeLegend.NEGOCIO_POPULAR)

        assertTrue(form.saveAndSettle().saved)

        assertEquals("NEGOCIO_POPULAR", rig.database.issuerProfileDao().get()?.rimpeLegend)
    }

    @Test
    fun aStoredLegendThatCannotBeReadAsksTheUserToChooseAgain() = runTest {
        rig.database.issuerProfileDao().upsert(VaultFixtures.issuerRow().copy(rimpeLegend = "LEGACY"))

        val form = loadedForm()

        assertTrue(form.uiState.value.legendNeedsReview)
        assertEquals(RimpeLegend.NONE, form.uiState.value.fields.rimpeLegend)
        form.onRimpeChange(RimpeLegend.EMPRENDEDOR)
        assertFalse(form.uiState.value.legendNeedsReview)
    }

    @Test
    fun aCertificateOffersItsHolderAndItsOnlyRucAndAcceptingFillsOnlyThose() = runTest {
        val form = rig.form(MutableStateFlow(ready("Test Holder", IssuerData.ruc)))
        form.uiState.awaitState { it.loaded }
        form.onFieldChange(IssuerField.ESTABLISHMENT, "004")

        val offered = form.uiState.awaitState { it.prefill != null }
        assertEquals("Test Holder", offered.prefill?.holderName)
        assertEquals(IssuerData.ruc, offered.prefill?.ruc)
        assertEquals("", offered.fields.ruc)

        form.acceptPrefill()

        val after = form.uiState.value
        assertEquals(IssuerData.ruc, after.fields.ruc)
        assertEquals("Test Holder", after.fields.legalName)
        assertEquals("004", after.fields.establishment)
        assertEquals("", after.fields.headOfficeAddress)
        assertNull(after.prefill)
    }

    @Test
    fun withSeveralRucsOnlyTheNameIsFilledAndDismissingOffersNothingMore() = runTest {
        val form = rig.form(MutableStateFlow(ready("Test Holder", IssuerData.ruc, IssuerData.providerRuc)))
        form.uiState.awaitState { it.prefill != null }
        form.acceptPrefill()
        assertEquals("Test Holder", form.uiState.value.fields.legalName)
        assertEquals("", form.uiState.value.fields.ruc)

        val other = rig.form(MutableStateFlow(ready("Test Holder", IssuerData.ruc)))
        other.uiState.awaitState { it.prefill != null }
        other.dismissPrefill()
        assertNull(other.uiState.value.prefill)
        assertEquals("", other.uiState.value.fields.legalName)
    }

    @Test
    fun noOfferIsMadeOnceAnIssuerIsSaved() = runTest {
        val first = loadedForm()
        first.fillValidIssuer()
        assertTrue(first.saveAndSettle().saved)

        val form = rig.form(MutableStateFlow(ready("Test Holder", IssuerData.ruc)))
        val state = form.uiState.awaitState { it.loaded }

        assertNull(state.prefill)
    }

    @Test
    fun theStateAndTheOfferNeverRenderIdentityData() = runTest {
        val form = rig.form(MutableStateFlow(ready("Test Holder", IssuerData.ruc)))
        form.fillValidIssuer()
        val state = form.uiState.awaitState { it.prefill != null }

        val rendered = listOf(state.toString(), state.fields.toString(), state.prefill.toString()).joinToString(" ")

        assertFalse(rendered.contains(IssuerData.ruc))
        assertFalse(rendered.contains(IssuerData.LEGAL_NAME))
        assertFalse(rendered.contains("Test Holder"))
        assertNotNull(state.prefill)
    }
}
