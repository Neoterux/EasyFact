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

import com.neoterux.easyfact.R
import com.neoterux.easyfact.feature.setup.domain.ReadinessSnapshot
import com.neoterux.easyfact.invoicing.setup.ItemState
import com.neoterux.easyfact.invoicing.setup.ReadinessItem
import com.neoterux.easyfact.invoicing.setup.ReadinessItemId
import com.neoterux.easyfact.invoicing.setup.ReadinessReason

/**
 * The readiness report as the hub's rows (04-UI-SPEC S1). The report has nine kinds of item; the hub shows five rows.
 *
 * A row's state is the state the report gives it and nothing else (T-04-40): the certificate row is the worst of the
 * certificate, RUC and expiry items, the numbering row the worse of the counter and its gap. This mapping never
 * decides what blocks issuing; [SetupHubUiState.canIssue] is the report's own verdict.
 */
internal object HubRows {

    /** The hub state for [snapshot]; [clockChecking] is true while the clock probe is running. */
    fun build(snapshot: ReadinessSnapshot, clockChecking: Boolean): SetupHubUiState {
        val report = snapshot.report
        val rows = listOf(
            row(SetupItem.ISSUER, report.item(ReadinessItemId.ISSUER), snapshot),
            row(SetupItem.CERTIFICATE, certificateItem(snapshot), snapshot),
            sequentialsRow(snapshot),
            row(SetupItem.ENVIRONMENT, report.item(ReadinessItemId.ENVIRONMENT), snapshot),
            clockRow(snapshot, clockChecking),
        )
        return SetupHubUiState(
            environment = snapshot.environment,
            canIssue = report.canIssue,
            missing = rows.filter { it.state == ItemState.FAIL }.map { it.title },
            rows = rows,
            selfDeclared = report.items
                .filter { it.id == ReadinessItemId.SELF_DECLARED }
                .mapNotNull { item ->
                    item.selfDeclared?.let {
                        SelfDeclaredRowUi(it, ReadinessText.label(it), ticked = item.state == ItemState.PASS)
                    }
                },
            expiry = expiryBanner(report),
        )
    }

    /**
     * The expiry reminder, taken from the report's expiry item only when it warns (D-16): a certificate with more than
     * 60 days left has none, and an expired one has none either, because its row already fails with the plain reason.
     */
    private fun expiryBanner(report: com.neoterux.easyfact.invoicing.setup.ReadinessReport): ExpiryBannerUi? {
        val item = report.item(ReadinessItemId.CERTIFICATE_EXPIRY)
        val daysLeft = item.daysLeft
        val tier = item.reminderTier
        return if (item.state == ItemState.WARN && daysLeft != null && tier != null) ExpiryBannerUi(daysLeft, tier) else null
    }

    /** The skew in whole minutes, rounded to the nearest; the threshold is above two minutes, so it reads 2 or more. */
    fun skewMinutes(seconds: Long): Long = (seconds + SECONDS_PER_MINUTE / 2) / SECONDS_PER_MINUTE

    private const val SECONDS_PER_MINUTE = 60L

    private fun com.neoterux.easyfact.invoicing.setup.ReadinessReport.item(id: ReadinessItemId): ReadinessItem = items.first { it.id == id }

    /**
     * The one certificate item to show: a failure first (absent, expired, not yet valid, needs the password, then a
     * RUC that does not match), then the expiry warning, otherwise the passing certificate. A RUC that could not be
     * compared yet because the issuer is missing is left to the issuer row.
     */
    private fun certificateItem(snapshot: ReadinessSnapshot): ReadinessItem {
        val report = snapshot.report
        val certificate = report.item(ReadinessItemId.CERTIFICATE)
        val ruc = report.item(ReadinessItemId.CERTIFICATE_RUC)
        val expiry = report.item(ReadinessItemId.CERTIFICATE_EXPIRY)
        return when {
            certificate.state != ItemState.PASS -> certificate
            ruc.state == ItemState.FAIL -> ruc
            expiry.state == ItemState.WARN -> expiry
            else -> certificate
        }
    }

    private fun row(item: SetupItem, shown: ReadinessItem, snapshot: ReadinessSnapshot) = SetupRowUi(
        item = item,
        title = ReadinessText.title(shown.id),
        status = ReadinessText.status(shown),
        state = shown.state,
        detail = ReadinessText.detail(shown, snapshot),
    )

    /**
     * The numbering row. It opens the review for a counter in discrepancy, the issuer form when there is no issuer to
     * take the counter's codes from (the numbering screen would only send the user there), and the numbering screen
     * otherwise.
     */
    private fun sequentialsRow(snapshot: ReadinessSnapshot): SetupRowUi {
        val counter = snapshot.report.item(ReadinessItemId.SEQUENTIAL)
        val gap = snapshot.report.item(ReadinessItemId.SEQUENTIAL_GAP)
        val shown = if (counter.state == ItemState.PASS && gap.state == ItemState.WARN) gap else counter
        return row(SetupItem.SEQUENTIALS, shown, snapshot).copy(
            destination = if (counter.reason == ReadinessReason.SEQUENTIAL_NEEDS_ISSUER) SetupItem.ISSUER else SetupItem.SEQUENTIALS,
            review = snapshot.counterReview,
        )
    }

    /** The clock row only informs: it has no destination, and while the probe runs it says so instead of guessing. */
    private fun clockRow(snapshot: ReadinessSnapshot, clockChecking: Boolean): SetupRowUi {
        val item = snapshot.report.item(ReadinessItemId.CLOCK)
        if (clockChecking && item.state == ItemState.NOT_CHECKED) {
            return SetupRowUi(
                item = SetupItem.CLOCK,
                title = R.string.setup_row_clock,
                status = R.string.readiness_word_clock_checking,
                state = ItemState.NOT_CHECKED,
                destination = null,
            )
        }
        return row(SetupItem.CLOCK, item, snapshot).copy(destination = null)
    }
}
