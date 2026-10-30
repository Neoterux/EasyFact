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
import com.neoterux.easyfact.feature.setup.ui.SetupItem
import com.neoterux.easyfact.invoicing.setup.ItemState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Tracer: hub row -> form -> save -> Room -> hub row. A real in-memory Room database (host JVM, bundled
 * driver) behind a real repository feeds a real hub ViewModel and a real form ViewModel; only the vault
 * state is a plain flow.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class IssuerFormTracerTest {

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

    @Test
    fun aFreshDatabaseShowsAnIncompleteIssuerRowBeforeTheEnvironmentRow() = runTest {
        val state = rig.hub().uiState.awaitState { it.environment != null }

        assertEquals(listOf(SetupItem.ISSUER, SetupItem.CERTIFICATE, SetupItem.SEQUENTIALS, SetupItem.ENVIRONMENT, SetupItem.CLOCK), state.rows.map { it.item })
        val row = state.rows.first()
        assertEquals(R.string.setup_row_issuer, row.title)
        assertEquals(R.string.issuer_status_incomplete, row.status)
        assertEquals(ItemState.FAIL, row.state)
    }

    @Test
    fun savingAValidIssuerStoresTheSanitisedRowAndTheHubReadsComplete() = runTest {
        val hub = rig.hub()
        val form = rig.form()
        form.uiState.awaitState { it.loaded }

        form.fillValidIssuer()
        val after = form.saveAndSettle()

        assertTrue(after.saved)
        assertTrue(after.errors.isEmpty())
        val row = checkNotNull(rig.database.issuerProfileDao().get())
        assertEquals(IssuerData.ruc, row.ruc)
        assertEquals(IssuerData.LEGAL_NAME, row.legalName)
        assertEquals(IssuerData.ADDRESS, row.headOfficeAddress)
        assertEquals("001", row.establishment)
        assertEquals("001", row.emissionPoint)
        assertEquals(false, row.accountingRequired)
        assertEquals("NONE", row.rimpeLegend)
        val issuerRow = hub.uiState
            .awaitState { state -> state.rows.any { it.item == SetupItem.ISSUER && it.state == ItemState.PASS } }
            .rows.first { it.item == SetupItem.ISSUER }
        assertEquals(R.string.issuer_status_complete, issuerRow.status)
    }

    @Test
    fun reopeningTheFormLoadsTheStoredValuesIntoTheFields() = runTest {
        val first = rig.form()
        first.uiState.awaitState { it.loaded }
        first.fillValidIssuer()
        assertTrue(first.saveAndSettle().saved)

        val state = rig.form().uiState.awaitState { it.loaded }

        assertEquals(IssuerData.ruc, state.fields.ruc)
        assertEquals(IssuerData.LEGAL_NAME, state.fields.legalName)
        assertEquals(IssuerData.ADDRESS, state.fields.headOfficeAddress)
        assertEquals("001", state.fields.establishment)
        assertEquals("001", state.fields.emissionPoint)
        assertFalse(state.saved)
    }
}
