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

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import com.neoterux.easyfact.feature.setup.domain.CounterReview
import com.neoterux.easyfact.invoicing.billing.DefaultPeriod
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.ItemState
import com.neoterux.easyfact.invoicing.setup.SelfDeclaredItem
import java.time.Instant

/** The rows of the setup hub (D-01), in the order they are drawn. */
enum class SetupItem { ISSUER, CERTIFICATE, SEQUENTIALS, ENVIRONMENT, CLOCK }

/**
 * The sentence under a row's status word. The text of every variant is a string resource; the facts it names are
 * carried as values, so the view model never formats a date or a plural (those belong to the composable layer).
 */
sealed interface RowDetail {

    /** A sentence, with [args] filling its placeholders in order. */
    data class Text(@StringRes val res: Int, val args: List<String> = emptyList()) : RowDetail

    /** A sentence naming a [date], formatted by the composable layer. */
    data class Dated(@StringRes val res: Int, val date: Instant) : RowDetail

    /** A sentence that counts something and is chosen by [count] (a plural). */
    data class Count(@PluralsRes val res: Int, val count: Int) : RowDetail
}

/**
 * One row of the setup hub: what it is, its title, the [state] the readiness report gives it and the word and
 * detail that say so (04-UI-SPEC S1, PC-8).
 *
 * [destination] is the screen a tap opens, or `null` for a row that only informs (the phone's clock). It is not
 * always [item]: the numbering row with no issuer opens the issuer form. [review] is set only on a row whose
 * counter is in discrepancy: tapping the row then opens the confirmation for that counter instead.
 */
data class SetupRowUi(
    val item: SetupItem,
    @StringRes val title: Int,
    @StringRes val status: Int,
    val state: ItemState,
    val detail: RowDetail? = null,
    val destination: SetupItem? = item,
    val review: CounterReview? = null,
)

/** One self-declared confirmation the user can tick: the user's own word, never verified by the app (SETUP-15). */
data class SelfDeclaredRowUi(val item: SelfDeclaredItem, @StringRes val label: Int, val ticked: Boolean)

/**
 * The in-app reminder that the certificate is close to its last day (D-16, 04-UI-SPEC S9): the calendar [daysLeft]
 * and the reminder [tier] (60, 30, 14 or 7) the evaluator reached. It only warns; it never blocks issuing.
 */
data class ExpiryBannerUi(val daysLeft: Long, val tier: Int)

/**
 * The setup hub's state. [environment] is `null` until the repository has answered. [canIssue] is the readiness
 * report's verdict and nothing else; [missing] are the title string ids of the failing rows, for the summary sentence.
 * [expiry] is the banner to show above the rows, or `null` when the certificate is more than 60 days from its last
 * day, is expired (its row then fails instead) or is absent. [cutoffDay] is the billing cutoff in effect, shown on the
 * Preferencias row (D-02); it is a preference, never a readiness fact, so it feeds no verdict, no missing list and no
 * row.
 */
data class SetupHubUiState(
    val environment: Environment? = null,
    val canIssue: Boolean = false,
    val missing: List<Int> = emptyList(),
    val rows: List<SetupRowUi> = emptyList(),
    val selfDeclared: List<SelfDeclaredRowUi> = emptyList(),
    val expiry: ExpiryBannerUi? = null,
    val cutoffDay: Int = DefaultPeriod.DEFAULT_CUTOFF_DAY,
)
