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
import com.neoterux.easyfact.data.local.customer.CustomerEmailEntity
import com.neoterux.easyfact.data.local.customer.CustomerEntity
import com.neoterux.easyfact.data.local.invoice.InvoiceEntity
import com.neoterux.easyfact.data.local.invoice.InvoiceLineInputEntity
import com.neoterux.easyfact.data.local.invoice.InvoiceMonthRow
import com.neoterux.easyfact.data.local.invoice.WorklistSkipEntity
import com.neoterux.easyfact.data.local.template.InvoiceTemplateEntity
import com.neoterux.easyfact.data.local.template.TemplateFieldEntity
import com.neoterux.easyfact.data.local.template.TemplateLineEntity
import com.neoterux.easyfact.data.local.template.TemplateWithCustomer
import com.neoterux.easyfact.data.local.issuer.IssuerProfileEntity
import com.neoterux.easyfact.data.local.vault.CertificateVaultEntity
import com.neoterux.easyfact.data.remote.RucRecord
import com.neoterux.easyfact.data.repository.DocumentSummary
import com.neoterux.easyfact.data.repository.StoredIssuerForm
import com.neoterux.easyfact.data.repository.TemplateFieldCount
import com.neoterux.easyfact.feature.certificate.ui.AccessMessage
import com.neoterux.easyfact.feature.certificate.ui.CertificateOverview
import com.neoterux.easyfact.feature.certificate.ui.CertificateUiState
import com.neoterux.easyfact.feature.certificate.ui.EntryOption
import com.neoterux.easyfact.feature.certificate.ui.ImportStep
import com.neoterux.easyfact.feature.customers.domain.Customer
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.domain.CustomerInput
import com.neoterux.easyfact.feature.customers.domain.LookupState
import com.neoterux.easyfact.feature.customers.domain.NameSource
import com.neoterux.easyfact.feature.customers.domain.TaxpayerLookup
import com.neoterux.easyfact.feature.customers.ui.CustomerDataField
import com.neoterux.easyfact.feature.customers.ui.CustomerDataRow
import com.neoterux.easyfact.feature.customers.ui.CustomerDetailUiState
import com.neoterux.easyfact.feature.customers.ui.CustomerFormUiState
import com.neoterux.easyfact.feature.customers.ui.CustomerRowUi
import com.neoterux.easyfact.feature.customers.ui.CustomersUiState
import com.neoterux.easyfact.feature.customers.ui.TemplateSummaryUi
import com.neoterux.easyfact.feature.invoicing.domain.DraftId
import com.neoterux.easyfact.feature.invoicing.domain.DraftSnapshot
import com.neoterux.easyfact.feature.invoicing.domain.PrefillSource
import com.neoterux.easyfact.feature.invoicing.domain.ReviewLine
import com.neoterux.easyfact.feature.invoicing.domain.ReviewModel
import com.neoterux.easyfact.feature.invoicing.domain.ReviewNotice
import com.neoterux.easyfact.feature.invoicing.ui.DocumentUiState
import com.neoterux.easyfact.feature.invoicing.ui.ReviewUiState
import com.neoterux.easyfact.feature.issuer.ui.IssuerFormFields
import com.neoterux.easyfact.feature.issuer.ui.IssuerFormUiState
import com.neoterux.easyfact.feature.issuer.ui.PrefillOffer
import com.neoterux.easyfact.feature.sequentials.ui.SequentialsUiState
import com.neoterux.easyfact.feature.setup.ui.SetupHubUiState
import com.neoterux.easyfact.feature.setup.ui.SetupItem
import com.neoterux.easyfact.feature.setup.ui.SetupRowUi
import com.neoterux.easyfact.feature.templates.domain.EditorModel
import com.neoterux.easyfact.feature.templates.domain.ExtraField
import com.neoterux.easyfact.feature.templates.domain.LineDefinition
import com.neoterux.easyfact.feature.templates.domain.PreviewItem
import com.neoterux.easyfact.feature.templates.domain.Template
import com.neoterux.easyfact.feature.templates.domain.TemplateInput
import com.neoterux.easyfact.feature.templates.domain.TemplatePreviewResult
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.feature.templates.ui.CustomerChoice
import com.neoterux.easyfact.feature.templates.ui.ExtraFieldUi
import com.neoterux.easyfact.feature.templates.ui.LineRowUi
import com.neoterux.easyfact.feature.templates.ui.OverviewDetail
import com.neoterux.easyfact.feature.templates.ui.TemplateEditorUiState
import com.neoterux.easyfact.feature.templates.ui.TemplateRowUi
import com.neoterux.easyfact.feature.templates.ui.TemplatesUiState
import com.neoterux.easyfact.feature.vault.domain.CertificateSummary
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import com.neoterux.easyfact.feature.vault.domain.UnlockSecret
import com.neoterux.easyfact.feature.vault.domain.VaultError
import com.neoterux.easyfact.feature.vault.domain.VaultStage
import com.neoterux.easyfact.feature.vault.domain.VaultState
import com.neoterux.easyfact.feature.worklist.domain.RowDetail
import com.neoterux.easyfact.feature.worklist.domain.WorklistPage
import com.neoterux.easyfact.feature.worklist.domain.WorklistRecord
import com.neoterux.easyfact.feature.worklist.domain.WorklistRow
import com.neoterux.easyfact.feature.worklist.domain.WorklistState
import com.neoterux.easyfact.feature.worklist.domain.WorklistSummary
import com.neoterux.easyfact.feature.worklist.domain.WorklistTemplate
import com.neoterux.easyfact.feature.worklist.ui.RowActionKind
import com.neoterux.easyfact.feature.worklist.ui.RowFailure
import com.neoterux.easyfact.feature.worklist.ui.WorklistUiState
import com.neoterux.easyfact.invoicing.certificate.CertificateCandidate
import com.neoterux.easyfact.invoicing.certificate.CertificateError
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.mapping.PaymentMethod
import com.neoterux.easyfact.invoicing.mapping.RimpeLegend
import com.neoterux.easyfact.invoicing.setup.CounterKey
import com.neoterux.easyfact.invoicing.setup.IssuerField
import com.neoterux.easyfact.invoicing.setup.IssuerForm
import com.neoterux.easyfact.invoicing.setup.ItemState
import com.neoterux.easyfact.invoicing.totals.InvoiceTotals
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DIAG-04 and AGENTS.md section 7: no identity-holding type of the app renders a RUC, a holder or customer name, an
 * email address, an amount, a password, a PIN or byte content through `toString()`. That is what a stray `println`, a string template in a log call or a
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

    private val customerName = "Test Customer S.A."
    private val email = "billing.planted@example.com"
    private val extraEmail = "second.planted@example.com"
    private val phone = "09" + "8".repeat(PHONE_TAIL) // built at run time, never written as a phone-shaped literal
    private val amountText = "7654.32"
    private val amount = BigDecimal(amountText)
    private val month = YearMonth.of(2026, 10)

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

    private val lookupRecord = RucRecord(
        ruc = ruc,
        legalName = customerName,
        taxpayerStatus = "$customerName status",
        ghostFlag = "NO",
        nonexistentTransactionsFlag = "NO",
    )

    private val taxpayerLookup = TaxpayerLookup("$customerName status", "NO", "NO", instant)

    private val customer = Customer(
        id = 1L,
        idType = CustomerIdType.RUC,
        identification = ruc,
        legalName = customerName,
        billingEmail = email,
        extraEmails = listOf(extraEmail),
        address = "$customerName street",
        phone = phone,
        notes = "$customerName notes",
        lookup = taxpayerLookup,
        archivedFrom = month,
        builtIn = false,
    )

    private val customerInput = CustomerInput(
        id = 1L,
        idType = CustomerIdType.RUC,
        identification = ruc,
        legalName = customerName,
        billingEmail = email,
        extraEmails = listOf(extraEmail),
        address = "$customerName street",
        phone = phone,
        notes = "$customerName notes",
    )

    private val customerRow = CustomerRowUi(1L, customerName, CustomerIdType.RUC, ruc, 2, emptyList(), archived = false)

    private val line = LineDefinition(
        id = 1L,
        codePattern = "$customerName-{YY}{MM}",
        descriptionPattern = "$customerName {MONTH_NAME} {YYYY}",
        unitPrice = amount,
        ivaCode = "0",
    )

    private val extraField = ExtraField(customerName, "$customerName {YYYY}")

    private val templateInput = TemplateInput(
        id = 1L,
        customerId = 1L,
        name = customerName,
        strategy = TemplateStrategy.ITEMISED,
        lines = listOf(line),
        paymentMethod = PaymentMethod.WITHOUT_FINANCIAL_SYSTEM,
        creditTerm = null,
        extraFields = listOf(extraField),
    )

    private val previewItem = PreviewItem("$customerName $amountText", listOf(customerName))

    private val worklistTemplate = WorklistTemplate(1L, customerName, 1L, customerName, month, month)

    private val worklistRow = WorklistRow(
        template = worklistTemplate,
        month = month,
        state = WorklistState.AUTHORIZED,
        detail = RowDetail.Total(amount),
        documentId = 1L,
        draftId = null,
        authorizedId = 1L,
    )

    private val reviewLine = ReviewLine(
        lineId = 1L,
        code = customerName,
        description = "$customerName $amountText",
        unknownTokens = listOf(customerName),
        unitPrice = amount,
        ivaCode = "0",
        input = amount,
        carried = false,
        subtotal = amount,
    )

    private val reviewModel = ReviewModel(
        buyerName = customerName,
        buyerType = CustomerIdType.RUC,
        templateName = customerName,
        month = month,
        strategy = TemplateStrategy.ITEMISED,
        payment = PaymentMethod.WITHOUT_FINANCIAL_SYSTEM,
        creditTerm = null,
        lines = listOf(reviewLine),
        totals = InvoiceTotals(emptyList(), emptyList(), amount, BigDecimal.ZERO, amount, BigDecimal.ZERO),
        missingInputs = 0,
        notices = listOf(ReviewNotice.UnknownTokens(listOf(customerName))),
    )

    private val documentSummary = DocumentSummary(1L, 1L, customerName, customerName, month, WorklistState.AUTHORIZED)

    /** Every identity-holding type Phase 5 added (entities, domain models, the lookup record and every UiState). */
    private val phase5Types: Map<String, Any> = linkedMapOf(
        "CustomerEntity" to CustomerEntity(
            identificationType = "04",
            identification = ruc,
            legalName = customerName,
            billingEmail = email,
            address = "$customerName street",
            phone = phone,
            notes = "$customerName notes",
            lookupStatus = "$customerName status",
            lookupGhost = "NO",
            lookupNonexistent = "NO",
            lookupCheckedAt = 1L,
            archivedFromPeriod = "2026-10",
            createdAt = 1L,
            updatedAt = 1L,
        ),
        "CustomerEmailEntity" to CustomerEmailEntity(customerId = 1L, position = 0, email = extraEmail),
        "InvoiceTemplateEntity" to InvoiceTemplateEntity(
            customerId = 1L,
            name = customerName,
            strategy = "ITEMISED",
            paymentMethod = "01",
            createdAt = 1L,
            updatedAt = 1L,
        ),
        "TemplateLineEntity" to TemplateLineEntity(
            templateId = 1L,
            position = 0,
            codePattern = customerName,
            descriptionPattern = "$customerName $amountText",
            unitPrice = amountText,
            ivaCode = "0",
        ),
        "TemplateFieldEntity" to TemplateFieldEntity(templateId = 1L, position = 0, name = customerName, valuePattern = email),
        "TemplateWithCustomer" to TemplateWithCustomer(
            templateId = 1L,
            templateName = customerName,
            strategy = "ITEMISED",
            createdAt = 1L,
            customerId = 1L,
            customerLegalName = customerName,
            customerBuiltIn = false,
            archivedFromPeriod = "2026-10",
            lookupStatus = "$customerName status",
            lookupGhost = "NO",
            lookupNonexistent = "NO",
            lineCount = 1,
        ),
        "InvoiceEntity" to InvoiceEntity(
            templateId = 1L,
            customerId = 1L,
            yearMonth = "2026-10",
            status = "DRAFT",
            draftKey = "1:2026-10",
            lumpSumAmount = amountText,
            createdAt = 1L,
            updatedAt = 1L,
        ),
        "InvoiceLineInputEntity" to InvoiceLineInputEntity(invoiceId = 1L, templateLineId = 1L, quantity = amountText),
        "WorklistSkipEntity" to WorklistSkipEntity(templateId = 1L, yearMonth = "2026-10", skippedAt = 1L),
        "InvoiceMonthRow" to InvoiceMonthRow(invoiceId = 1L, templateId = 1L, status = "DRAFT", hasInputs = true),
        "RucRecord" to lookupRecord,
        "TaxpayerLookup" to taxpayerLookup,
        "TemplateFieldCount" to TemplateFieldCount(customerName, 3),
        "DocumentSummary" to documentSummary,
        "Customer" to customer,
        "CustomerInput" to customerInput,
        "LookupState.Running" to LookupState.Running(ruc),
        "LookupState.Found" to LookupState.Found(lookupRecord, instant),
        "NameSource.Prefilled" to NameSource.Prefilled(customerName),
        "CustomerRowUi" to customerRow,
        "CustomersUiState" to CustomersUiState(
            loading = false,
            consumidorFinal = customerRow,
            active = listOf(customerRow),
            archived = listOf(customerRow),
            archivedCount = 1,
        ),
        "TemplateSummaryUi" to TemplateSummaryUi(1L, customerName, TemplateStrategy.ITEMISED, 1),
        "CustomerDataRow" to CustomerDataRow(CustomerDataField.BILLING_EMAIL, email),
        "CustomerDetailUiState" to CustomerDetailUiState(
            loading = false,
            customer = customer,
            templates = listOf(TemplateSummaryUi(1L, customerName, TemplateStrategy.ITEMISED, 1)),
        ),
        "CustomerFormUiState" to CustomerFormUiState(
            identification = ruc,
            legalName = customerName,
            billingEmail = email,
            extraEmails = listOf(extraEmail),
            address = "$customerName street",
            phone = phone,
            notes = "$customerName notes",
            nameSource = NameSource.Prefilled(customerName),
            lookup = LookupState.Found(lookupRecord, instant),
            templateOverflow = listOf(customerName),
        ),
        "LineDefinition" to line,
        "ExtraField" to extraField,
        "TemplateInput" to templateInput,
        "Template" to Template(
            id = 1L,
            customerId = 1L,
            name = customerName,
            strategy = TemplateStrategy.ITEMISED,
            lines = listOf(line),
            paymentMethod = PaymentMethod.WITHOUT_FINANCIAL_SYSTEM,
            creditTerm = null,
            extraFields = listOf(extraField),
            createdAt = instant,
            customerLocked = false,
        ),
        "EditorModel" to EditorModel(saved = templateInput, applied = templateInput),
        "PreviewItem" to previewItem,
        "TemplatePreviewResult" to TemplatePreviewResult(
            lines = listOf(previewItem to previewItem),
            fields = listOf(customerName to previewItem),
            lengthWarnings = emptyList(),
        ),
        "ExtraFieldUi" to ExtraFieldUi(customerName, email),
        "LineRowUi" to LineRowUi(previewItem, previewItem, amount, "0"),
        "OverviewDetail.CustomerChosen" to OverviewDetail.CustomerChosen(customerName),
        "OverviewDetail.CustomerLocked" to OverviewDetail.CustomerLocked(customerName),
        "OverviewDetail.NameAndStrategy" to OverviewDetail.NameAndStrategy(customerName, TemplateStrategy.ITEMISED),
        "OverviewDetail.ExampleDescription" to OverviewDetail.ExampleDescription("$customerName $amountText"),
        "CustomerChoice" to CustomerChoice(1L, customerName, ruc, builtIn = false),
        "TemplateEditorUiState" to TemplateEditorUiState(
            previewMonth = month,
            loading = false,
            model = EditorModel(saved = templateInput, applied = templateInput),
            customers = listOf(CustomerChoice(1L, customerName, ruc, builtIn = false)),
            customerName = customerName,
            preview = TemplatePreviewResult(listOf(previewItem to previewItem), emptyList(), emptyList()),
            priceText = amountText,
            creditDaysText = "30",
        ),
        "TemplateRowUi" to TemplateRowUi(1L, customerName, customerName, TemplateStrategy.ITEMISED, 1, flagged = true),
        "TemplatesUiState" to TemplatesUiState(
            loading = false,
            rows = listOf(TemplateRowUi(1L, customerName, customerName, TemplateStrategy.ITEMISED, 1, flagged = true)),
        ),
        "PrefillSource" to PrefillSource(1L, month, mapOf(1L to amount), amount),
        "DraftSnapshot" to DraftSnapshot(
            id = DraftId(1L),
            templateId = 1L,
            customerId = 1L,
            month = month,
            quantities = mapOf(1L to amount),
            lumpSum = amount,
            prefill = PrefillSource(1L, month, mapOf(1L to amount), amount),
            updatedAt = instant,
        ),
        "ReviewLine" to reviewLine,
        "ReviewNotice.UnknownTokens" to ReviewNotice.UnknownTokens(listOf(customerName)),
        "ReviewModel" to reviewModel,
        "ReviewUiState" to ReviewUiState(
            issueDate = LocalDate.of(2026, 10, 31),
            loading = false,
            model = reviewModel,
            fieldText = mapOf(1L to amountText),
            lumpSumText = amountText,
        ),
        "DocumentUiState" to DocumentUiState(loading = false, summary = documentSummary),
        "WorklistTemplate" to worklistTemplate,
        "WorklistRecord" to WorklistRecord(1L, 1L, "AUTHORIZED", hasInputs = true, authorizedTotal = amount),
        "RowDetail.Total" to RowDetail.Total(amount),
        "WorklistRow" to worklistRow,
        "RowFailure" to RowFailure(RowActionKind.SKIP, customerName),
        "WorklistUiState" to WorklistUiState(
            loading = false,
            month = month,
            page = WorklistPage(month, listOf(worklistRow), WorklistSummary(issued = 1, total = 1, pending = 0, skipped = 0)),
            failure = RowFailure(RowActionKind.SKIP, customerName),
        ),
    )

    /** Every identity-holding type of the app, built once, by the name it is reported under. */
    private val types: Map<String, Any> = linkedMapOf<String, Any>(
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
    ) + phase5Types

    @Test
    fun noIdentityHoldingTypeRendersAnIdentityValue() {
        val planted = mapOf(
            "the RUC" to ruc,
            "the holder name" to holder,
            "the customer name" to customerName,
            "the email address" to email,
            "the second email address" to extraEmail,
            "the phone number" to phone,
            "the amount" to amountText,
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
            // Phase 5: entities, domain models, the lookup record and every UiState holding customer or document data.
            "CustomerEntity", "CustomerEmailEntity", "InvoiceTemplateEntity", "TemplateLineEntity", "TemplateFieldEntity",
            "TemplateWithCustomer", "InvoiceEntity", "InvoiceLineInputEntity", "Customer", "CustomerInput",
            "TaxpayerLookup", "RucRecord", "Template", "TemplateInput", "DraftSnapshot", "ReviewModel", "ReviewUiState",
            "CustomerFormUiState", "CustomersUiState", "CustomerDetailUiState", "WorklistUiState",
            "TemplateEditorUiState", "TemplatesUiState", "DocumentSummary", "CustomerRowUi", "TemplateSummaryUi",
            "CustomerDataRow", "TemplateRowUi", "OverviewDetail.CustomerChosen",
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
        const val PHONE_TAIL = 8
        const val MINIMUM_TYPES = 78
        const val RUC_LENGTH = 13
    }
}
