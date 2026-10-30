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

package com.neoterux.easyfact.feature.setup.ui

import androidx.annotation.StringRes
import com.neoterux.easyfact.R
import com.neoterux.easyfact.feature.setup.domain.ReadinessSnapshot
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.ReadinessItem
import com.neoterux.easyfact.invoicing.setup.ReadinessItemId
import com.neoterux.easyfact.invoicing.setup.ReadinessReason
import com.neoterux.easyfact.invoicing.setup.SelfDeclaredItem
import com.neoterux.easyfact.shared.environment.EnvironmentLabels

/**
 * Every text the readiness report can need, as exhaustive maps: a reason, a row or a self-declared item that has no
 * text does not compile. No map has an `else` branch, so a new reason cannot reach the screen unlabelled.
 *
 * The Spanish itself is in `strings_readiness.xml` and, for words other plans own, `strings_issuer.xml`,
 * `strings_certificate.xml`, `strings_sequentials.xml` and `strings_setup.xml`.
 */
internal object ReadinessText {

    /** The title of the row that shows [id]; the three certificate items share one row, as do the two counter items. */
    @StringRes
    fun title(id: ReadinessItemId): Int = when (id) {
        ReadinessItemId.ISSUER -> R.string.setup_row_issuer
        ReadinessItemId.CERTIFICATE -> R.string.setup_row_certificate
        ReadinessItemId.CERTIFICATE_RUC -> R.string.setup_row_certificate
        ReadinessItemId.CERTIFICATE_EXPIRY -> R.string.setup_row_certificate
        ReadinessItemId.SEQUENTIAL -> R.string.setup_row_sequentials
        ReadinessItemId.SEQUENTIAL_GAP -> R.string.setup_row_sequentials
        ReadinessItemId.ENVIRONMENT -> R.string.setup_row_environment
        ReadinessItemId.CLOCK -> R.string.setup_row_clock
        ReadinessItemId.SELF_DECLARED -> R.string.readiness_self_declared_heading
    }

    /** The label the user reads next to a checkbox. They are the user's own statements, never verified (SETUP-15). */
    @StringRes
    fun label(item: SelfDeclaredItem): Int = when (item) {
        SelfDeclaredItem.CERTIFICATE_IS_FILE -> R.string.readiness_self_declared_certificate_is_file
        SelfDeclaredItem.TEST_AUTHORIZATION_REQUESTED -> R.string.readiness_self_declared_test_authorization
        SelfDeclaredItem.PRODUCTION_AUTHORIZATION_REQUESTED -> R.string.readiness_self_declared_production_authorization
        SelfDeclaredItem.ELECTRONIC_MEANS_AGREEMENT_ACCEPTED -> R.string.readiness_self_declared_electronic_means
        SelfDeclaredItem.AUTOMATIC_DEBIT_REGISTERED -> R.string.readiness_self_declared_automatic_debit
        SelfDeclaredItem.RUC_ACTIVE -> R.string.readiness_self_declared_ruc_active
    }

    /**
     * The status word of [item]. Most reasons have one word; a passing row ([ReadinessReason.OK]) has the word of the
     * row it belongs to ("Completo", "Vigente", "Listo", the environment's name, "Correcta").
     */
    @StringRes
    fun status(item: ReadinessItem): Int = when (item.reason) {
        ReadinessReason.OK -> okWord(item.id)
        ReadinessReason.ISSUER_NOT_CONFIGURED -> R.string.issuer_status_incomplete
        ReadinessReason.ISSUER_INVALID -> R.string.issuer_status_review
        ReadinessReason.CERTIFICATE_ABSENT -> R.string.certificate_status_none
        ReadinessReason.CERTIFICATE_EXPIRED -> R.string.certificate_status_expired
        ReadinessReason.CERTIFICATE_NOT_YET_VALID -> R.string.certificate_status_not_yet_valid
        ReadinessReason.CERTIFICATE_NEEDS_PASSWORD -> R.string.certificate_status_needs_password
        ReadinessReason.CERTIFICATE_RUC_MISMATCH -> R.string.readiness_word_ruc_mismatch
        ReadinessReason.CERTIFICATE_RUC_NEEDS_ISSUER -> R.string.readiness_word_unchecked
        ReadinessReason.CERTIFICATE_EXPIRING -> R.string.readiness_word_expiring
        ReadinessReason.SEQUENTIAL_NEEDS_ISSUER -> R.string.sequentials_status_needs_issuer
        ReadinessReason.SEQUENTIAL_NOT_CONFIGURED -> R.string.sequentials_status_not_configured
        ReadinessReason.SEQUENTIAL_DISCREPANCY -> R.string.sequentials_status_review
        ReadinessReason.SEQUENTIAL_EXHAUSTED -> R.string.sequentials_status_review
        ReadinessReason.SEQUENTIAL_GAP -> R.string.sequentials_status_review
        ReadinessReason.ENVIRONMENT_TEST -> EnvironmentLabels.name(Environment.TEST)
        ReadinessReason.ENVIRONMENT_PRODUCTION -> EnvironmentLabels.name(Environment.PRODUCTION)
        ReadinessReason.CLOCK_SKEWED -> R.string.readiness_word_clock_review
        ReadinessReason.CLOCK_NOT_CHECKED -> R.string.readiness_word_unchecked
        ReadinessReason.SELF_DECLARED_UNTICKED -> R.string.readiness_word_unconfirmed
    }

    @StringRes
    private fun okWord(id: ReadinessItemId): Int = when (id) {
        ReadinessItemId.ISSUER -> R.string.issuer_status_complete
        ReadinessItemId.CERTIFICATE -> R.string.certificate_status_ready
        ReadinessItemId.CERTIFICATE_RUC -> R.string.certificate_status_ready
        ReadinessItemId.CERTIFICATE_EXPIRY -> R.string.certificate_status_ready
        ReadinessItemId.SEQUENTIAL -> R.string.readiness_word_ready
        ReadinessItemId.SEQUENTIAL_GAP -> R.string.readiness_word_ready
        ReadinessItemId.ENVIRONMENT -> R.string.environment_test
        ReadinessItemId.CLOCK -> R.string.readiness_word_clock_ok
        ReadinessItemId.SELF_DECLARED -> R.string.readiness_word_confirmed
    }

    /**
     * The sentence under the status word of [item], or `null` when the word says it all. [snapshot] supplies the facts
     * a sentence names: the certificate's last day and the next sequential.
     */
    fun detail(item: ReadinessItem, snapshot: ReadinessSnapshot): RowDetail? = when (item.reason) {
        ReadinessReason.OK -> okDetail(item.id, snapshot)
        ReadinessReason.ISSUER_NOT_CONFIGURED -> null
        ReadinessReason.ISSUER_INVALID -> null
        ReadinessReason.CERTIFICATE_ABSENT -> RowDetail.Text(R.string.readiness_detail_certificate_absent)
        ReadinessReason.CERTIFICATE_EXPIRED -> RowDetail.Text(R.string.readiness_detail_certificate_expired)
        ReadinessReason.CERTIFICATE_NOT_YET_VALID -> RowDetail.Text(R.string.readiness_detail_certificate_not_yet_valid)
        ReadinessReason.CERTIFICATE_NEEDS_PASSWORD -> RowDetail.Text(R.string.readiness_detail_certificate_needs_password)
        ReadinessReason.CERTIFICATE_RUC_MISMATCH -> RowDetail.Text(R.string.readiness_detail_certificate_ruc_mismatch)
        ReadinessReason.CERTIFICATE_RUC_NEEDS_ISSUER -> RowDetail.Text(R.string.readiness_detail_certificate_ruc_needs_issuer)
        ReadinessReason.CERTIFICATE_EXPIRING ->
            item.daysLeft?.let { RowDetail.Count(R.plurals.readiness_detail_certificate_expiring, it.toInt()) }
        ReadinessReason.SEQUENTIAL_NEEDS_ISSUER -> RowDetail.Text(R.string.readiness_detail_sequential_needs_issuer)
        ReadinessReason.SEQUENTIAL_NOT_CONFIGURED -> RowDetail.Text(R.string.readiness_detail_sequential_not_configured)
        ReadinessReason.SEQUENTIAL_DISCREPANCY -> RowDetail.Text(R.string.readiness_detail_sequential_discrepancy)
        ReadinessReason.SEQUENTIAL_EXHAUSTED -> RowDetail.Text(R.string.readiness_detail_sequential_exhausted)
        ReadinessReason.SEQUENTIAL_GAP -> RowDetail.Text(R.string.readiness_detail_sequential_gap)
        ReadinessReason.ENVIRONMENT_TEST -> EnvironmentLabels.legalNote(Environment.TEST)?.let { RowDetail.Text(it) }
        ReadinessReason.ENVIRONMENT_PRODUCTION -> EnvironmentLabels.legalNote(Environment.PRODUCTION)?.let { RowDetail.Text(it) }
        ReadinessReason.CLOCK_SKEWED -> item.skewSeconds?.let {
            RowDetail.Text(R.string.readiness_detail_clock_skewed, listOf(HubRows.skewMinutes(it).toString()))
        }
        ReadinessReason.CLOCK_NOT_CHECKED -> RowDetail.Text(R.string.readiness_detail_clock_not_checked)
        ReadinessReason.SELF_DECLARED_UNTICKED -> null
    }

    private fun okDetail(id: ReadinessItemId, snapshot: ReadinessSnapshot): RowDetail? = when (id) {
        ReadinessItemId.ISSUER -> null
        ReadinessItemId.CERTIFICATE -> snapshot.certificateNotAfter?.let { RowDetail.Dated(R.string.readiness_detail_certificate_valid, it) }
        ReadinessItemId.CERTIFICATE_RUC -> null
        ReadinessItemId.CERTIFICATE_EXPIRY -> null
        ReadinessItemId.SEQUENTIAL ->
            snapshot.nextSequential?.let { RowDetail.Text(R.string.sequentials_status_next, listOf(it)) }
        ReadinessItemId.SEQUENTIAL_GAP -> null
        ReadinessItemId.ENVIRONMENT -> null
        ReadinessItemId.CLOCK -> null
        ReadinessItemId.SELF_DECLARED -> null
    }
}
