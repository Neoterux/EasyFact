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

package com.neoterux.easyfact.data.repository

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.data.local.issuer.IssuerProfileEntity
import com.neoterux.easyfact.invoicing.identification.IdentificationVerdict
import com.neoterux.easyfact.invoicing.mapping.RimpeLegend
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.IssuerField
import com.neoterux.easyfact.invoicing.setup.IssuerFieldError
import com.neoterux.easyfact.invoicing.setup.IssuerForm
import com.neoterux.easyfact.invoicing.setup.IssuerReadiness
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** [IssuerRepository] against a real in-memory database: what is stored, what is read back, what is refused. */
class IssuerRepositoryTest {

    private lateinit var database: AppDatabase
    private lateinit var repository: IssuerRepository
    private val ruc = SyntheticIdNumbers.privateRuc(21)
    private val providerRuc = SyntheticIdNumbers.privateRuc(22)

    @Before
    fun open() {
        database = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
        repository = IssuerRepository(
            database.issuerProfileDao(),
            Clock.fixed(Instant.parse("2026-06-01T12:00:00Z"), ZoneOffset.UTC),
        )
    }

    @After
    fun close() {
        database.close()
    }

    private fun form(
        legalName: String = "Test Emisor S.A.",
        rimpe: RimpeLegend = RimpeLegend.NONE,
        withholding: String? = null,
        providerEnabled: Boolean = false,
        provider: String? = null,
    ) = IssuerForm(
        ruc = ruc,
        legalName = legalName,
        tradeName = null,
        headOfficeAddress = "Av. Siempre Viva 123",
        establishment = "001",
        emissionPoint = "002",
        accountingRequired = true,
        specialTaxpayerNumber = null,
        rimpeLegend = rimpe,
        withholdingAgentNumber = withholding,
        providerRucEnabled = providerEnabled,
        providerRuc = provider,
    )

    private fun row(rimpe: String = "NONE", issuerRuc: String = ruc) = IssuerProfileEntity(
        ruc = issuerRuc,
        legalName = "Test Emisor S.A.",
        tradeName = null,
        headOfficeAddress = "Av. Siempre Viva 123",
        establishment = "001",
        emissionPoint = "001",
        accountingRequired = false,
        specialTaxpayerNumber = null,
        rimpeLegend = rimpe,
        withholdingAgentNumber = null,
        providerRuc = null,
        updatedAt = 1_700_000_000_000,
    )

    @Test
    fun withoutARowTheIssuerIsNotConfigured() = runTest {
        assertEquals(IssuerReadiness.NotConfigured, repository.observeReadiness().first())
        assertNull(repository.observeProfile().first())
        assertNull(repository.loadForm())
    }

    @Test
    fun aValidFormIsStoredSanitisedAndReadsValid() = runTest {
        val result = repository.save(form(legalName = "  Test   Emisor   S.A. ", withholding = "00012"))

        assertTrue(result is Outcome.Ok)
        val stored = checkNotNull(database.issuerProfileDao().get())
        assertEquals("Test Emisor S.A.", stored.legalName)
        assertEquals("12", stored.withholdingAgentNumber)
        assertEquals(true, stored.accountingRequired)
        assertEquals(1_780_315_200_000, stored.updatedAt)
        assertEquals(IssuerReadiness.Valid, repository.observeReadiness().first())
    }

    @Test
    fun aRefusedFormReturnsEveryErrorAndStoresNothing() = runTest {
        val result = repository.save(form(legalName = " ").copy(ruc = "", establishment = "000"))

        val errors = (result as Outcome.Err).error
        assertEquals(
            setOf(IssuerField.RUC, IssuerField.LEGAL_NAME, IssuerField.ESTABLISHMENT),
            errors.map { it.field }.toSet(),
        )
        assertNull(database.issuerProfileDao().get())
        assertEquals(IssuerReadiness.NotConfigured, repository.observeReadiness().first())
    }

    @Test
    fun theLegendIsStoredAsItsNameAndTheDocumentTextComesFromTheEnum() = runTest {
        repository.save(form(rimpe = RimpeLegend.EMPRENDEDOR))

        assertEquals("EMPRENDEDOR", database.issuerProfileDao().get()?.rimpeLegend)
        assertEquals("CONTRIBUYENTE RÉGIMEN RIMPE", repository.observeProfile().first()?.rimpeLegend?.documentText)
    }

    @Test
    fun aStoredLegendThatIsNotAnEnumNameMakesTheProfileInvalidNeverNone() = runTest {
        database.issuerProfileDao().upsert(row(rimpe = "LEGACY"))

        assertEquals(IssuerReadiness.Invalid(emptyList()), repository.observeReadiness().first())
        assertNull(repository.observeProfile().first())
        val stored = checkNotNull(repository.loadForm())
        assertEquals(RimpeLegend.NONE, stored.form.rimpeLegend)
        assertTrue(stored.legendNeedsReview)
    }

    @Test
    fun aStoredRowThatNoLongerPassesTheValidatorReadsInvalidWithItsErrors() = runTest {
        database.issuerProfileDao().upsert(row(issuerRuc = SyntheticIdNumbers.withWrongCheckDigit(ruc, 9)))

        val readiness = repository.observeReadiness().first()

        assertEquals(
            IssuerReadiness.Invalid(
                listOf(IssuerFieldError.Identification(IssuerField.RUC, IdentificationVerdict.BadCheckDigit)),
            ),
            readiness,
        )
        assertNull(repository.observeProfile().first())
    }

    @Test
    fun theProviderRucIsStoredOnlyWhileTheToggleIsOn() = runTest {
        repository.save(form(providerEnabled = false, provider = providerRuc))
        assertNull(database.issuerProfileDao().get()?.providerRuc)

        repository.save(form(providerEnabled = true, provider = providerRuc))
        assertEquals(providerRuc, database.issuerProfileDao().get()?.providerRuc)

        repository.save(form(providerEnabled = false, provider = providerRuc))
        assertNull(database.issuerProfileDao().get()?.providerRuc)
    }

    @Test
    fun aSecondSaveReplacesTheRow() = runTest {
        repository.save(form(legalName = "Test Emisor S.A."))
        repository.save(form(legalName = "Test Otro S.A."))

        assertEquals("Test Otro S.A.", database.issuerProfileDao().get()?.legalName)
        assertEquals("Test Otro S.A.", repository.loadForm()?.form?.legalName)
    }
}
