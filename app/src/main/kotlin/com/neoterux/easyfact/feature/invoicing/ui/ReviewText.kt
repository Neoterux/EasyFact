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

package com.neoterux.easyfact.feature.invoicing.ui

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.IvaLabelKind
import com.neoterux.easyfact.core.ui.MoneyFormatter
import com.neoterux.easyfact.core.ui.NoticeTone
import com.neoterux.easyfact.core.ui.ivaLabelKind
import com.neoterux.easyfact.feature.invoicing.domain.CommitError
import com.neoterux.easyfact.feature.invoicing.domain.ReviewNotice
import com.neoterux.easyfact.invoicing.mapping.PaymentMethod
import com.neoterux.easyfact.invoicing.totals.ConsumidorFinalGuard
import com.neoterux.easyfact.invoicing.totals.InvoiceTotals
import com.neoterux.easyfact.invoicing.totals.IvaRateTable
import com.neoterux.easyfact.invoicing.totals.TotalsError
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * One piece of copy of the review screen, as the resource it names and the arguments that fill it. It is plain data
 * so a JVM test can read which resource a variant maps to; [reviewString] turns it into text on the screen.
 * Amounts are always handed over already formatted by [MoneyFormatter], so no string holds a number of its own.
 */
internal sealed interface ReviewCopy {

    /** The resource this copy reads: a string, or a plural for [Plural]. */
    val resId: Int

    /** A plain string resource. */
    data class Str(@StringRes override val resId: Int, val args: List<Any> = emptyList()) : ReviewCopy

    /** A plural resource, chosen by [quantity]. */
    data class Plural(
        @PluralsRes override val resId: Int,
        val quantity: Int,
        val args: List<Any> = emptyList(),
    ) : ReviewCopy
}

/** The text of [copy] in the current locale. */
@Composable
internal fun reviewString(copy: ReviewCopy): String = when (copy) {
    is ReviewCopy.Str -> stringResource(copy.resId, *copy.args.toTypedArray())
    is ReviewCopy.Plural -> pluralStringResource(copy.resId, copy.quantity, *copy.args.toTypedArray())
}

// --- Notices -----------------------------------------------------------------------------------------------------

/** How many unknown tokens one notice names before it says "y N más" (UI-SPEC S2 item 3). */
private const val MAX_LISTED_TOKENS = 3

/**
 * The copy of [notice]. Exhaustive, with no fallback branch: a notice added to [ReviewNotice] does not compile until
 * it has words (D-12). Unknown-token names carry no braces in the domain; they are wrapped here.
 */
internal fun reviewNoticeCopy(notice: ReviewNotice): ReviewCopy = when (notice) {
    ReviewNotice.CapExceeded -> ReviewCopy.Str(
        R.string.review_notice_cap_exceeded,
        listOf(MoneyFormatter.format(ConsumidorFinalGuard.CONSUMIDOR_FINAL_CAP)),
    )
    is ReviewNotice.AdditionalInfoOverflow -> ReviewCopy.Str(R.string.review_notice_additional_info_overflow)
    ReviewNotice.MissingBuyerEmail -> ReviewCopy.Str(R.string.review_notice_missing_buyer_email)
    is ReviewNotice.CalculationRefused -> ReviewCopy.Str(refusalText(notice.error))
    ReviewNotice.ConsumidorFinal -> ReviewCopy.Str(R.string.review_notice_consumidor_final)
    is ReviewNotice.UnknownTokens -> unknownTokensCopy(notice.tokens)
    is ReviewNotice.ZeroQuantities -> ReviewCopy.Plural(
        R.plurals.review_notice_zero_quantities,
        notice.count,
        listOf(notice.count),
    )
    ReviewNotice.ZeroTotal -> ReviewCopy.Str(
        R.string.review_notice_zero_total,
        listOf(MoneyFormatter.format(BigDecimal.ZERO)),
    )
    is ReviewNotice.CarriedOver -> ReviewCopy.Str(
        if (notice.lumpSum) R.string.review_notice_carried_total else R.string.review_notice_carried_quantities,
    )
}

/** The resource [reviewNoticeCopy] reads for [notice]. */
internal fun reviewNoticeText(notice: ReviewNotice): Int = reviewNoticeCopy(notice).resId

/** The tone of [notice]: the blocking ones, the attention ones and the one neutral note (UI-SPEC S2 item 3). */
internal fun reviewNoticeTone(notice: ReviewNotice): NoticeTone = when (notice) {
    ReviewNotice.CapExceeded -> NoticeTone.BLOCKING
    is ReviewNotice.AdditionalInfoOverflow -> NoticeTone.BLOCKING
    ReviewNotice.MissingBuyerEmail -> NoticeTone.BLOCKING
    is ReviewNotice.CalculationRefused -> NoticeTone.BLOCKING
    ReviewNotice.ConsumidorFinal -> NoticeTone.ATTENTION
    is ReviewNotice.UnknownTokens -> NoticeTone.ATTENTION
    is ReviewNotice.ZeroQuantities -> NoticeTone.ATTENTION
    ReviewNotice.ZeroTotal -> NoticeTone.ATTENTION
    is ReviewNotice.CarriedOver -> NoticeTone.NEUTRAL
}

@StringRes
private fun refusalText(error: TotalsError): Int = when (error) {
    TotalsError.NoLines -> R.string.review_notice_refused_no_lines
    is TotalsError.NegativeQuantity -> R.string.review_notice_refused_negative_quantity
    is TotalsError.NegativeUnitPrice -> R.string.review_notice_refused_negative_price
    is TotalsError.UnknownIvaCode -> R.string.review_notice_refused_iva
    is TotalsError.IvaCodeNotComputable -> R.string.review_notice_refused_iva_not_computable
}

/**
 * The unknown-token notice: at most three names, each in braces, then "y N más" for the rest. The plural follows the
 * number of tokens, so one token reads in the singular.
 */
private fun unknownTokensCopy(tokens: List<String>): ReviewCopy {
    val listed = tokens.take(MAX_LISTED_TOKENS).joinToString(", ") { "{$it}" }
    val more = tokens.size - MAX_LISTED_TOKENS
    return if (more > 0) {
        ReviewCopy.Plural(R.plurals.review_notice_unknown_tokens_more, tokens.size, listOf(listed, more))
    } else {
        ReviewCopy.Plural(R.plurals.review_notice_unknown_tokens, tokens.size, listOf(listed))
    }
}

// --- Emitir factura ----------------------------------------------------------------------------------------------

/**
 * The reason sentence under a disabled **Emitir factura**. [lumpSum] picks "Falta escribir el total." over the plural
 * count of lines, because a lump-sum template has one total and no quantities.
 */
internal fun emitirBlockCopy(block: EmitirBlock, lumpSum: Boolean): ReviewCopy = when (block) {
    is EmitirBlock.MissingInputs ->
        if (lumpSum) {
            ReviewCopy.Str(R.string.review_emitir_missing_total)
        } else {
            ReviewCopy.Plural(R.plurals.review_emitir_missing_quantities, block.count, listOf(block.count))
        }
    EmitirBlock.Blocking -> ReviewCopy.Str(R.string.review_emitir_blocked)
}

/** The resource [emitirBlockCopy] reads. */
internal fun emitirBlockText(block: EmitirBlock, lumpSum: Boolean): Int = emitirBlockCopy(block, lumpSum).resId

/**
 * What the screen says when a commit is refused. Exhaustive with no fallback branch, so a variant Phase 6 adds to
 * [CommitError] fails to compile until it has copy (D-12).
 */
@StringRes
internal fun commitErrorText(error: CommitError): Int = when (error) {
    CommitError.NotReady -> R.string.review_commit_error_not_ready
    CommitError.DraftNotFound -> R.string.review_commit_error_draft_not_found
    CommitError.DraftIncomplete -> R.string.review_commit_error_draft_incomplete
    CommitError.ConsumidorFinalCapExceeded -> R.string.review_commit_error_cap_exceeded
    CommitError.MappingFailed -> R.string.review_commit_error_mapping_failed
}

// --- Totals ------------------------------------------------------------------------------------------------------

/** Whether a totals row shows a group's base or the IVA charged on it. */
internal enum class TaxRowKind { SUBTOTAL, TAX }

/** One row of the totals card: the IVA code of its group, what the row shows and the amount the core wrote. */
internal data class TaxRow(val code: String, val kind: TaxRowKind, val amount: BigDecimal)

/**
 * The rows of the totals card, one subtotal per tax group in the calculator's order, followed by the group's IVA row
 * when the group has a rate above zero. A zero-rated, not-subject or exempt group has no IVA row: its amount is zero
 * and the subtotal row already says so. Every amount is read from [totals]; none is computed here.
 */
internal fun taxRows(totals: InvoiceTotals): List<TaxRow> = totals.taxTotals.flatMap { group ->
    val subtotal = TaxRow(group.rateCode, TaxRowKind.SUBTOTAL, group.taxableBase)
    val charged = IvaRateTable.lookup(group.rateCode)?.percent?.signum()?.let { it > 0 } ?: false
    if (ivaLabelKind(group.rateCode) is IvaLabelKind.Rated && charged) {
        listOf(subtotal, TaxRow(group.rateCode, TaxRowKind.TAX, group.amount))
    } else {
        listOf(subtotal)
    }
}

/**
 * The label of a totals row, built on [ivaLabelKind], the same mapping the IVA words everywhere else come from. Only
 * a rated group has an IVA row, so the other kinds always answer with their subtotal wording.
 */
internal fun taxGroupLabel(code: String, kind: TaxRowKind): ReviewCopy = when (val label = ivaLabelKind(code)) {
    is IvaLabelKind.Rated -> when (kind) {
        TaxRowKind.SUBTOTAL -> ReviewCopy.Str(R.string.review_totals_subtotal_rated, listOf(label.percent))
        TaxRowKind.TAX -> ReviewCopy.Str(R.string.review_totals_tax_rated, listOf(label.percent))
    }
    IvaLabelKind.NotSubject -> ReviewCopy.Str(R.string.review_totals_subtotal_not_subject)
    IvaLabelKind.Exempt -> ReviewCopy.Str(R.string.review_totals_subtotal_exempt)
    IvaLabelKind.Unavailable -> ReviewCopy.Str(R.string.review_totals_subtotal_unavailable)
}

// --- Summary card ------------------------------------------------------------------------------------------------

/** The plain name of a payment method (UI-SPEC S8.4, plain column). Exhaustive over the eight SRI codes. */
@StringRes
internal fun reviewPaymentLabel(method: PaymentMethod): Int = when (method) {
    PaymentMethod.WITHOUT_FINANCIAL_SYSTEM -> R.string.review_payment_without_financial_system
    PaymentMethod.DEBT_OFFSET -> R.string.review_payment_debt_offset
    PaymentMethod.DEBIT_CARD -> R.string.review_payment_debit_card
    PaymentMethod.ELECTRONIC_MONEY -> R.string.review_payment_electronic_money
    PaymentMethod.PREPAID_CARD -> R.string.review_payment_prepaid_card
    PaymentMethod.CREDIT_CARD -> R.string.review_payment_credit_card
    PaymentMethod.OTHER_WITH_FINANCIAL_SYSTEM -> R.string.review_payment_other_with_financial_system
    PaymentMethod.ENDORSEMENT_OF_SECURITIES -> R.string.review_payment_endorsement
}

private val issueDateFormat: DateTimeFormatter =
    DateTimeFormatter.ofPattern("d 'de' MMMM 'de' yyyy", Locale.forLanguageTag("es-EC"))

/** The issue date as the summary card writes it, `5 de noviembre de 2026`. It is text only (ISSUE-04). */
internal fun reviewIssueDate(date: LocalDate): String = issueDateFormat.format(date)
