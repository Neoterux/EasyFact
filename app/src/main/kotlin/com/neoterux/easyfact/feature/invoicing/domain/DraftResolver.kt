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

package com.neoterux.easyfact.feature.invoicing.domain

import com.neoterux.easyfact.feature.customers.domain.Customer
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.templates.domain.CreditTermSetting
import com.neoterux.easyfact.feature.templates.domain.LineDefinition
import com.neoterux.easyfact.feature.templates.domain.Template
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.invoicing.mapping.AdditionalInfoBudget
import com.neoterux.easyfact.invoicing.mapping.PaymentMethod
import com.neoterux.easyfact.invoicing.placeholder.BillingPeriod
import com.neoterux.easyfact.invoicing.placeholder.PlaceholderContext
import com.neoterux.easyfact.invoicing.placeholder.PlaceholderResolver
import com.neoterux.easyfact.invoicing.result.EngineWarning
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.totals.ConsumidorFinalGuard
import com.neoterux.easyfact.invoicing.totals.InvoiceCalculator
import com.neoterux.easyfact.invoicing.totals.InvoiceTotals
import com.neoterux.easyfact.invoicing.totals.LineInput
import com.neoterux.easyfact.invoicing.totals.TotalsError
import java.math.BigDecimal
import java.time.YearMonth

/**
 * One template line as the review shows it (D-10, D-11). [code] and [description] are the patterns resolved for
 * display against the draft's month, with the pending-sequence marker shown as an ellipsis; they are never the
 * text that is committed. [unknownTokens] lists the tokens of those two patterns the resolver did not know.
 * [unitPrice] is the line's fixed price, or, for a lump-sum line, the total the user typed. [input] is what the
 * user typed (a quantity, or the lump-sum total) and is `null` while the field is empty; empty is not zero.
 * [carried] is `true` while [input] still equals the value the draft was prefilled with (D-14). [subtotal] is the
 * line base as the core calculator wrote it, or `null` when the calculator refused the invoice.
 *
 * Every value here is customer or billing data, so [toString] is a fixed string.
 */
data class ReviewLine(
    val lineId: Long,
    val code: String,
    val description: String,
    val unknownTokens: List<String>,
    val unitPrice: BigDecimal?,
    val ivaCode: String?,
    val input: BigDecimal?,
    val carried: Boolean,
    val subtotal: BigDecimal?,
) {
    override fun toString(): String = "ReviewLine(redacted)"
}

/**
 * Something the review tells the user about the draft. Blocking notices keep **Emitir factura** disabled;
 * attention notices are shown and, for the zero values, turn the first press into a confirmation; the neutral
 * notice only informs. [DraftResolver.resolve] returns them in that order (UI-SPEC S2 item 3).
 */
sealed interface ReviewNotice {

    /** The buyer is a consumidor final and the total passes the cap the core guard enforces (CUST-08). */
    data object CapExceeded : ReviewNotice

    /** The infoAdicional entries do not fit: [excess] is how many template fields must go (D-25). */
    data class AdditionalInfoOverflow(val excess: Int) : ReviewNotice

    /** The customer has no billing email, which the document always needs (D-20). */
    data object MissingBuyerEmail : ReviewNotice

    /** The core calculator refused the lines for [error], which names a position and never an amount. */
    data class CalculationRefused(val error: TotalsError) : ReviewNotice

    /** The buyer is a consumidor final: such an invoice can be neither annulled nor corrected (CUST-08). */
    data object ConsumidorFinal : ReviewNotice

    /**
     * Tokens of the template the resolver did not know (D-38), by name without the braces, in first-occurrence
     * order and listed once each. They are the user's own template text, but [toString] still hides them.
     */
    data class UnknownTokens(val tokens: List<String>) : ReviewNotice {
        override fun toString(): String = "UnknownTokens(redacted)"
    }

    /** [count] lines have a typed quantity or total of zero (D-27); an empty field is never counted. */
    data class ZeroQuantities(val count: Int) : ReviewNotice

    /** Every input is typed and the invoice total is zero (D-27). */
    data object ZeroTotal : ReviewNotice

    /**
     * At least one value still equals the document the draft was prefilled from, which was for [fromMonth] (D-14);
     * [lumpSum] says the value is the lump-sum total rather than quantities.
     */
    data class CarriedOver(val fromMonth: YearMonth, val lumpSum: Boolean) : ReviewNotice

    /** Whether this notice keeps the invoice from being issued. */
    val isBlocking: Boolean
        get() = this is CapExceeded || this is AdditionalInfoOverflow || this is MissingBuyerEmail ||
            this is CalculationRefused
}

/**
 * A draft resolved into what the document would say right now (D-10): the buyer, the payment, the lines and the
 * core totals, recomputed from the current template and customer every time.
 *
 * [totals] is `null` when the calculator refused the lines. [missingInputs] is the number of template lines whose
 * quantity (or the lump-sum total) is still empty. [notices] is ordered blocking, attention, neutral.
 *
 * [toString] is a fixed string: the model holds the customer's name and every amount.
 */
data class ReviewModel(
    val buyerName: String,
    val buyerType: CustomerIdType,
    val templateName: String,
    val month: YearMonth,
    val strategy: TemplateStrategy,
    val payment: PaymentMethod,
    val creditTerm: CreditTermSetting?,
    val lines: List<ReviewLine>,
    val totals: InvoiceTotals?,
    val missingInputs: Int,
    val notices: List<ReviewNotice>,
) {
    /** `true` while any notice keeps **Emitir factura** disabled. */
    val blocking: Boolean get() = notices.any { it.isBlocking }

    override fun toString(): String = "ReviewModel(redacted)"
}

/**
 * Turns a stored draft, its template and its customer into the [ReviewModel] the review screen shows.
 *
 * Pure: no Android and no storage. Only what the user typed comes from the draft (D-10); the buyer, the payment,
 * the credit term and each line's code and description are resolved again from the template and customer given
 * here, so editing either is reflected at once. Template lines are the only source of lines: an input stored for a
 * line the template no longer has is never read, and a line the draft has no input for starts empty.
 *
 * **All money comes from the core calculator.** This object only hands it the typed quantities and prices; it
 * never multiplies, sums or rounds an amount, and it reads totals and subtotals back from the calculator's own
 * result. The preview text is for display only and never reaches the commit path (research Anti-Patterns): the
 * commit re-resolves with the real sequential.
 */
object DraftResolver {

    /** What the screen shows where the sequential will be assigned at issue (D-37). */
    private const val PENDING_SEQUENCE_TEXT = "…"

    fun resolve(snapshot: DraftSnapshot, template: Template, customer: Customer): ReviewModel {
        val context = PlaceholderContext(
            period = BillingPeriod.ofMonth(snapshot.month),
            customerName = customer.legalName,
            customerId = customer.identification,
        )
        val lumpSum = template.strategy == TemplateStrategy.LUMP_SUM
        // A lump-sum template has exactly one line; any further stored line is ignored rather than guessed at.
        val definitions = template.lines.filter { it.id != null }.let { if (lumpSum) it.take(1) else it }

        val resolved = definitions.mapNotNull { definition ->
            definition.id?.let { id -> resolveLine(id, definition, snapshot, context, lumpSum) }
        }
        val inputs = resolved.map { line ->
            LineInput(
                quantity = if (lumpSum) BigDecimal.ONE else line.input ?: BigDecimal.ZERO,
                unitPrice = line.unitPrice ?: BigDecimal.ZERO,
                // A line without an IVA code is refused by the calculator as an unknown code (D-23).
                ivaRateCode = line.ivaCode.orEmpty(),
            )
        }

        val totals: InvoiceTotals?
        val refusal: TotalsError?
        val warnings: List<EngineWarning>
        when (val outcome = InvoiceCalculator.calculate(inputs)) {
            is Outcome.Ok -> {
                totals = outcome.value.value
                refusal = null
                warnings = outcome.value.warnings
            }
            is Outcome.Err -> {
                totals = null
                refusal = outcome.error
                warnings = emptyList()
            }
        }

        val lines = resolved.mapIndexed { index, line -> line.copy(subtotal = totals?.lines?.getOrNull(index)?.base) }
        val missingInputs = lines.count { it.input == null }
        val notices = noticesOf(
            Facts(
                snapshot = snapshot,
                template = template,
                customer = customer,
                context = context,
                lumpSum = lumpSum,
                lines = lines,
                totals = totals,
                refusal = refusal,
                warnings = warnings,
                missingInputs = missingInputs,
            ),
        )

        return ReviewModel(
            buyerName = customer.legalName,
            buyerType = customer.idType,
            templateName = template.name,
            month = snapshot.month,
            strategy = template.strategy,
            payment = template.paymentMethod,
            creditTerm = template.creditTerm,
            lines = lines,
            totals = totals,
            missingInputs = missingInputs,
            notices = notices,
        )
    }

    /** What [noticesOf] reads, gathered once so the rules below stay short. */
    private class Facts(
        val snapshot: DraftSnapshot,
        val template: Template,
        val customer: Customer,
        val context: PlaceholderContext,
        val lumpSum: Boolean,
        val lines: List<ReviewLine>,
        val totals: InvoiceTotals?,
        val refusal: TotalsError?,
        val warnings: List<EngineWarning>,
        val missingInputs: Int,
    )

    /** Blocking notices first, then attention, then neutral (UI-SPEC S2 item 3). */
    private fun noticesOf(facts: Facts): List<ReviewNotice> =
        blockingNotices(facts) + attentionNotices(facts) + neutralNotices(facts)

    private fun blockingNotices(facts: Facts): List<ReviewNotice> = buildList {
        val totals = facts.totals
        val consumidorFinal = facts.customer.idType == CustomerIdType.CONSUMIDOR_FINAL
        // The only place the cap is judged: the guard, on the amount the mapper writes as the invoice total.
        if (consumidorFinal && totals != null && ConsumidorFinalGuard.check(totals.grandTotal) is Outcome.Err) {
            add(ReviewNotice.CapExceeded)
        }
        // A template saved with room can overflow later, when the customer gains an address or a phone (D-25).
        val remaining = AdditionalInfoBudget.remaining(
            hasAddress = facts.customer.address != null,
            hasPhone = facts.customer.phone != null,
            templateFieldCount = facts.template.extraFields.size,
        )
        if (remaining < 0) add(ReviewNotice.AdditionalInfoOverflow(-remaining))
        // The email stays required for every buyer, a consumidor final included (D-20).
        if (facts.customer.billingEmail.isBlank()) add(ReviewNotice.MissingBuyerEmail)
        facts.refusal?.let { add(ReviewNotice.CalculationRefused(it)) }
    }

    private fun attentionNotices(facts: Facts): List<ReviewNotice> = buildList {
        if (facts.customer.idType == CustomerIdType.CONSUMIDOR_FINAL) add(ReviewNotice.ConsumidorFinal)

        val fieldTokens = facts.template.extraFields.flatMap {
            tokenNames(PlaceholderResolver.preview(it.valuePattern, facts.context).warnings)
        }
        val tokens = (facts.lines.flatMap { it.unknownTokens } + fieldTokens).distinct()
        if (tokens.isNotEmpty()) add(ReviewNotice.UnknownTokens(tokens))

        // Only a typed zero warns: the calculator was given zero for an empty field, and an empty field is missing.
        val zeroLines = facts.warnings.mapNotNull { warning ->
            when (warning) {
                is EngineWarning.ZeroQuantity -> warning.lineIndex
                is EngineWarning.ZeroLineTotal -> warning.lineIndex
                else -> null
            }
        }.distinct().count { index -> facts.lines.getOrNull(index)?.input != null }
        // A lump-sum total of zero is reported as the zero total, not as a quantity.
        if (zeroLines > 0 && !facts.lumpSum) add(ReviewNotice.ZeroQuantities(zeroLines))
        if (facts.missingInputs == 0 && EngineWarning.ZeroInvoiceTotal in facts.warnings) add(ReviewNotice.ZeroTotal)
    }

    private fun neutralNotices(facts: Facts): List<ReviewNotice> {
        val source = facts.snapshot.prefill ?: return emptyList()
        return if (facts.lines.any { it.carried }) {
            listOf(ReviewNotice.CarriedOver(source.month, facts.lumpSum))
        } else {
            emptyList()
        }
    }

    private fun resolveLine(
        id: Long,
        definition: LineDefinition,
        snapshot: DraftSnapshot,
        context: PlaceholderContext,
        lumpSum: Boolean,
    ): ReviewLine {
        val code = PlaceholderResolver.preview(definition.codePattern, context)
        val description = PlaceholderResolver.preview(definition.descriptionPattern, context)
        val input = if (lumpSum) snapshot.lumpSum else snapshot.quantities[id]
        val prefilled = if (lumpSum) snapshot.prefill?.lumpSum else snapshot.prefill?.quantities?.get(id)
        return ReviewLine(
            lineId = id,
            code = displayText(code.value.text),
            description = displayText(description.value.text),
            unknownTokens = tokenNames(code.warnings + description.warnings),
            unitPrice = if (lumpSum) input else definition.unitPrice,
            ivaCode = definition.ivaCode,
            input = input,
            carried = input != null && prefilled != null && input.compareTo(prefilled) == 0,
            subtotal = null,
        )
    }

    private fun displayText(preview: String): String =
        preview.replace(PlaceholderResolver.PENDING_SEQUENCE_MARKER, PENDING_SEQUENCE_TEXT)

    /**
     * The names of the unrecognised tokens in [warnings], without the braces the resolver keeps in the fragment,
     * deduplicated and in first-occurrence order. A fragment with no closing brace loses only its opening one.
     */
    private fun tokenNames(warnings: List<EngineWarning>): List<String> =
        warnings.filterIsInstance<EngineWarning.UnrecognisedToken>()
            .map { it.token.removePrefix("{").removeSuffix("}") }
            .distinct()
}
