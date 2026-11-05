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

package com.neoterux.easyfact.feature.templates

import androidx.lifecycle.viewModelScope
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.log.LogSink
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.feature.customers.domain.Customer
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.templates.domain.CreditTermSetting
import com.neoterux.easyfact.feature.templates.domain.EditorModel
import com.neoterux.easyfact.feature.templates.domain.ExtraField
import com.neoterux.easyfact.feature.templates.domain.LineDefinition
import com.neoterux.easyfact.feature.templates.domain.OverviewRow
import com.neoterux.easyfact.feature.templates.domain.PaymentChoices
import com.neoterux.easyfact.feature.templates.domain.TemplateFieldError
import com.neoterux.easyfact.feature.templates.domain.TemplateInput
import com.neoterux.easyfact.feature.templates.domain.TemplatePreview
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.feature.templates.domain.TemplateTextPart
import com.neoterux.easyfact.feature.templates.ui.DuplicateOffer
import com.neoterux.easyfact.feature.templates.ui.EditorFailure
import com.neoterux.easyfact.feature.templates.ui.OverviewDetail
import com.neoterux.easyfact.feature.templates.ui.OverviewRows
import com.neoterux.easyfact.feature.templates.ui.TemplateEditorTarget
import com.neoterux.easyfact.feature.templates.ui.TemplateEditorViewModel
import com.neoterux.easyfact.feature.templates.ui.editorFailureText
import com.neoterux.easyfact.invoicing.mapping.AdditionalInfoBudget
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.text.SanitizerError
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The overview of the template editor as data (UI-SPEC S8.0, TMPL-01, TMPL-07, D-30): what each row says and
 * whether it can be opened, what is missing before a save, whether a copy is offered, which row a refused save
 * blames, and a distinct message for every failure of the failure slot. The mapping reads only the pure editor model
 * and the preview, so most tests need no view model; the tracer drives the real one.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OverviewRowsTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val created = mutableListOf<TemplateEditorViewModel>()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        runBlocking { created.forEach { it.viewModelScope.coroutineContext[Job]?.cancelAndJoin() } }
        Dispatchers.resetMain()
    }

    private val month = YearMonth.of(2026, 10)

    private fun line(id: Long? = 1, price: String? = "40.00", iva: String? = "0", description: String = "Servicios {MONTH_NAME} {YYYY}") =
        LineDefinition(id, "SP-{YY}{MM}", description, price?.let(::BigDecimal), iva)

    private fun input(
        id: Long? = null,
        customerId: Long? = 7,
        name: String = "Servicios profesionales mensuales",
        strategy: TemplateStrategy? = TemplateStrategy.ITEMISED,
        lines: List<LineDefinition> = listOf(line()),
        credit: CreditTermSetting? = null,
        extra: List<ExtraField> = emptyList(),
    ) = TemplateInput(id, customerId, name, strategy, lines, PaymentChoices.SUGGESTED, credit, extra)

    private fun rows(model: EditorModel, errors: List<TemplateFieldError> = emptyList(), name: String? = "Test Customer S.A.") =
        OverviewRows.build(
            model = model,
            customerName = name,
            preview = TemplatePreview.resolve(model.stepEdit, name.orEmpty(), "9999999999001", month),
            fieldErrors = errors,
        ).associateBy { it.row }

    private fun customer(id: Long, name: String) = Customer(
        id = id,
        idType = CustomerIdType.RUC,
        identification = "9999999999001",
        legalName = name,
        billingEmail = "customer@example.com",
        extraEmails = emptyList(),
        address = null,
        phone = null,
        notes = null,
        lookup = null,
        archivedFrom = null,
        builtIn = false,
    )

    @Test
    fun tracer_theEditorViewModelStateBecomesOverviewRowsThatSayWhatIsReadyAndWhatIsMissing() = runTest {
        val viewModel = TemplateEditorViewModel(
            target = TemplateEditorTarget(templateId = null, customerId = 7, copyOfTemplateId = null),
            copySuffix = " (copia)",
            getTemplate = { null },
            saveTemplate = { Outcome.Ok(1L) },
            duplicateTemplate = { _, _ -> Outcome.Ok(input()) },
            observeCustomers = { flowOf(listOf(customer(7, "Test Customer S.A."))) },
            defaultPeriod = { month },
            clock = Clock.fixed(Instant.parse("2026-10-05T15:00:00Z"), ZoneOffset.UTC),
            logger = Logger(LogSink { _, _, _ -> }),
        ).also { created += it }

        val state = viewModel.uiState.first { !it.loading && it.customerName != null }
        val byRow = OverviewRows.build(state.model!!, state.customerName, state.preview, state.fieldErrors)
            .associateBy { it.row }

        assertEquals(OverviewDetail.CustomerChosen("Test Customer S.A."), byRow.getValue(OverviewRow.CUSTOMER).detail)
        assertTrue(byRow.getValue(OverviewRow.CUSTOMER).ready)
        assertFalse(byRow.getValue(OverviewRow.NAME_TYPE).ready)
        assertFalse(byRow.getValue(OverviewRow.LINES).ready)
        assertEquals(
            listOf(R.string.templates_row_name_type, R.string.templates_row_lines),
            OverviewRows.missingLabels(state.model!!),
        )
        assertFalse(state.model!!.canSave)
    }

    @Test
    fun aNewEditorHasOnlyThePaymentExtraFieldsAndPreviewRowsReady() {
        val model = EditorModel(saved = null, applied = input(customerId = null, name = "", strategy = null, lines = emptyList()))

        val byRow = rows(model, name = null)

        assertFalse(byRow.getValue(OverviewRow.CUSTOMER).ready)
        assertEquals(OverviewDetail.CustomerPrompt, byRow.getValue(OverviewRow.CUSTOMER).detail)
        assertFalse(byRow.getValue(OverviewRow.NAME_TYPE).ready)
        assertEquals(OverviewDetail.NameTypePrompt, byRow.getValue(OverviewRow.NAME_TYPE).detail)
        assertFalse(byRow.getValue(OverviewRow.LINES).ready)
        assertEquals(OverviewDetail.LinesNeedType, byRow.getValue(OverviewRow.LINES).detail)
        assertEquals(
            OverviewDetail.Payment(PaymentChoices.SUGGESTED, creditDays = null),
            byRow.getValue(OverviewRow.PAYMENT).detail,
        )
        assertEquals(OverviewDetail.NoExtraFields, byRow.getValue(OverviewRow.EXTRA_FIELDS).detail)
        assertEquals(OverviewDetail.PreviewHint, byRow.getValue(OverviewRow.PREVIEW).detail)
        assertTrue(listOf(OverviewRow.PAYMENT, OverviewRow.EXTRA_FIELDS, OverviewRow.PREVIEW).all { byRow.getValue(it).ready })
        assertEquals(OverviewRow.entries, OverviewRows.build(model, null, null).map { it.row })
    }

    @Test
    fun theLinesRowWaitsForATypeAndEveryOtherRowOpens() {
        val noType = rows(EditorModel(saved = null, applied = input(strategy = null, lines = emptyList())))
        val withType = rows(EditorModel(saved = null, applied = input(lines = emptyList())))

        assertFalse(noType.getValue(OverviewRow.LINES).enabled)
        assertTrue(withType.getValue(OverviewRow.LINES).enabled)
        assertEquals(OverviewDetail.LinesPrompt, withType.getValue(OverviewRow.LINES).detail)
        assertTrue(OverviewRow.entries.filter { it != OverviewRow.LINES }.all { noType.getValue(it).enabled })
    }

    @Test
    fun theSaveReasonListsTheRowsThatAreMissingByTheirOwnTitles() {
        val noCustomer = EditorModel(saved = null, applied = input(customerId = null, name = "", strategy = null, lines = emptyList()))
        val withCustomer = EditorModel(saved = null, applied = input(name = "", strategy = null, lines = emptyList()))
        val lumpSumMissing = EditorModel(saved = null, applied = input(strategy = TemplateStrategy.LUMP_SUM, lines = emptyList()))

        assertEquals(
            listOf(R.string.templates_row_customer, R.string.templates_row_name_type, R.string.templates_row_lines),
            OverviewRows.missingLabels(noCustomer),
        )
        assertEquals(
            listOf(R.string.templates_row_name_type, R.string.templates_row_lines),
            OverviewRows.missingLabels(withCustomer),
        )
        assertEquals(listOf(R.string.templates_row_lump_sum), OverviewRows.missingLabels(lumpSumMissing))
        assertTrue(OverviewRows.missingLabels(EditorModel(saved = null, applied = input())).isEmpty())
    }

    @Test
    fun aSavedCleanTemplateIsReadyEverywhereAndOffersDuplicateUntilItIsEdited() {
        val saved = input(id = 3)
        val clean = EditorModel(saved = saved, applied = saved, strategyLocked = true)
        val dirty = clean.copy(applied = saved.copy(name = "Servicios"))
        val brandNew = EditorModel(saved = null, applied = saved.copy(id = null))

        assertTrue(rows(clean).values.all { it.ready })
        assertEquals(DuplicateOffer.AVAILABLE, OverviewRows.duplicateOffer(clean))
        assertEquals(DuplicateOffer.SAVE_FIRST, OverviewRows.duplicateOffer(dirty))
        assertEquals(DuplicateOffer.HIDDEN, OverviewRows.duplicateOffer(brandNew))
    }

    @Test
    fun onceAnInvoiceExistsTheCustomerRowIsReadOnlyAndCarriesTheLockedNote() {
        val saved = input(id = 3)
        val locked = EditorModel(saved = saved, applied = saved, strategyLocked = true, customerLocked = true)
        val open = locked.copy(customerLocked = false)

        val lockedRow = rows(locked).getValue(OverviewRow.CUSTOMER)

        assertFalse(lockedRow.enabled)
        assertTrue(lockedRow.ready)
        assertEquals(OverviewDetail.CustomerLocked("Test Customer S.A."), lockedRow.detail)
        assertTrue(rows(open).getValue(OverviewRow.CUSTOMER).enabled)
    }

    @Test
    fun aLumpSumTemplateTitlesTheRowWhatIsBilledAndShowsTheExampleDescription() {
        val lumpSum = EditorModel(
            saved = null,
            applied = input(strategy = TemplateStrategy.LUMP_SUM, lines = listOf(line(price = null))),
        )

        val row = rows(lumpSum).getValue(OverviewRow.LINES)

        assertEquals(R.string.templates_row_lump_sum, row.label)
        assertTrue(row.ready)
        assertEquals(OverviewDetail.ExampleDescription("Servicios OCTUBRE 2026"), row.detail)
        assertEquals(R.string.templates_row_lines, rows(EditorModel(saved = null, applied = input())).getValue(OverviewRow.LINES).label)
    }

    @Test
    fun anIncompleteLineIsNotReadyAndSaysSoInsteadOfAskingForALine() {
        val missingIva = EditorModel(saved = null, applied = input(lines = listOf(line(iva = null), line(id = 2))))
        val lumpSumMissingIva = EditorModel(
            saved = null,
            applied = input(strategy = TemplateStrategy.LUMP_SUM, lines = listOf(line(price = null, iva = null))),
        )

        assertEquals(OverviewDetail.LinesIncomplete(2), rows(missingIva).getValue(OverviewRow.LINES).detail)
        assertFalse(rows(missingIva).getValue(OverviewRow.LINES).ready)
        assertEquals(OverviewDetail.LumpSumIncomplete, rows(lumpSumMissingIva).getValue(OverviewRow.LINES).detail)
    }

    @Test
    fun theLinesRowCountsTheLinesOfAnItemisedTemplate() {
        val model = EditorModel(saved = null, applied = input(lines = listOf(line(id = 1), line(id = 2), line(id = 3))))

        assertEquals(OverviewDetail.LineCount(3), rows(model).getValue(OverviewRow.LINES).detail)
    }

    @Test
    fun thePaymentRowShowsTheCreditTermInDays() {
        val model = EditorModel(saved = null, applied = input(credit = CreditTermSetting(30)))

        assertEquals(
            OverviewDetail.Payment(PaymentChoices.SUGGESTED, creditDays = 30),
            rows(model).getValue(OverviewRow.PAYMENT).detail,
        )
    }

    @Test
    fun theExtraFieldsRowCountsFieldsAndNeverShowsNegativeSlots() {
        val one = EditorModel(saved = null, applied = input(extra = listOf(ExtraField("Referencia", "{YYYY}"))))
        val overflowing = EditorModel(
            saved = null,
            applied = input(extra = List(16) { ExtraField("Dato $it", "x") }),
        )

        assertEquals(OverviewDetail.ExtraFields(count = 1, remaining = AdditionalInfoBudget.remaining(false, false, 1)), rows(one).getValue(OverviewRow.EXTRA_FIELDS).detail)
        assertEquals(OverviewDetail.ExtraFields(count = 16, remaining = 0), rows(overflowing).getValue(OverviewRow.EXTRA_FIELDS).detail)
    }

    @Test
    fun aRefusedSaveFlagsTheRowsItsFaultsBelongToAndNamesThemInScreenOrder() {
        val model = EditorModel(saved = null, applied = input(credit = CreditTermSetting(0)))
        val errors = listOf(
            TemplateFieldError.FieldNameDuplicate(1),
            TemplateFieldError.CreditTermOutOfRange,
            TemplateFieldError.FieldNameReserved(0),
        )

        val byRow = rows(model, errors)

        assertTrue(byRow.getValue(OverviewRow.PAYMENT).hasError)
        assertTrue(byRow.getValue(OverviewRow.EXTRA_FIELDS).hasError)
        assertFalse(byRow.getValue(OverviewRow.LINES).hasError)
        assertEquals(
            listOf(R.string.templates_row_payment, R.string.templates_row_extra_fields),
            OverviewRows.refusedLabels(model, errors),
        )
        assertTrue(OverviewRows.refusedLabels(model, emptyList()).isEmpty())
    }

    @Test
    fun everyKindOfFaultBelongsToTheRowOfItsStep() {
        val sanitizer = SanitizerError.Empty("f")
        val part = TemplateTextPart.CODE
        val expected = mapOf<TemplateFieldError, OverviewRow>(
            TemplateFieldError.CustomerRequired to OverviewRow.CUSTOMER,
            TemplateFieldError.NameRequired to OverviewRow.NAME_TYPE,
            TemplateFieldError.NameText(sanitizer) to OverviewRow.NAME_TYPE,
            TemplateFieldError.StrategyRequired to OverviewRow.NAME_TYPE,
            TemplateFieldError.NoLines to OverviewRow.LINES,
            TemplateFieldError.LumpSumNeedsOneLine to OverviewRow.LINES,
            TemplateFieldError.LineCodeRequired(0) to OverviewRow.LINES,
            TemplateFieldError.LineDescriptionRequired(0) to OverviewRow.LINES,
            TemplateFieldError.LineText(0, part, sanitizer) to OverviewRow.LINES,
            TemplateFieldError.LinePriceRequired(0) to OverviewRow.LINES,
            TemplateFieldError.LinePriceNegative(0) to OverviewRow.LINES,
            TemplateFieldError.LinePriceTooPrecise(0) to OverviewRow.LINES,
            TemplateFieldError.LineIvaRequired(0) to OverviewRow.LINES,
            TemplateFieldError.LineIvaNotOffered(0) to OverviewRow.LINES,
            TemplateFieldError.CreditTermOutOfRange to OverviewRow.PAYMENT,
            TemplateFieldError.FieldNameRequired(0) to OverviewRow.EXTRA_FIELDS,
            TemplateFieldError.FieldNameReserved(0) to OverviewRow.EXTRA_FIELDS,
            TemplateFieldError.FieldNameDuplicate(0) to OverviewRow.EXTRA_FIELDS,
            TemplateFieldError.FieldText(0, part, sanitizer) to OverviewRow.EXTRA_FIELDS,
            TemplateFieldError.TooManyFields(-1) to OverviewRow.EXTRA_FIELDS,
        )

        expected.forEach { (error, row) -> assertEquals(row, OverviewRows.rowOf(error)) }
    }

    @Test
    fun everyEditorFailureHasItsOwnMessage() {
        val resources = EditorFailure.entries.map(::editorFailureText)

        assertEquals(5, EditorFailure.entries.size)
        assertTrue(resources.all { it != 0 })
        assertEquals(resources.size, resources.toSet().size)
        assertNotEquals(editorFailureText(EditorFailure.StrategyLocked), editorFailureText(EditorFailure.CustomerLocked))
    }
}
