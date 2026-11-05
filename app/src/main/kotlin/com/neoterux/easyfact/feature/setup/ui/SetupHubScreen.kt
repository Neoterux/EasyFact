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

import android.content.res.Configuration
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neoterux.easyfact.R
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.core.ui.StatusLabel
import com.neoterux.easyfact.feature.certificate.ui.formatCertificateDate
import com.neoterux.easyfact.feature.sequentials.domain.ActiveCounterState
import com.neoterux.easyfact.feature.sequentials.domain.CounterSnapshot
import com.neoterux.easyfact.feature.setup.domain.CounterReview
import com.neoterux.easyfact.feature.setup.domain.ReadinessSnapshot
import com.neoterux.easyfact.invoicing.mapping.Environment
import com.neoterux.easyfact.invoicing.setup.CertificateReadiness
import com.neoterux.easyfact.invoicing.setup.ClockReadiness
import com.neoterux.easyfact.invoicing.setup.CounterHealth
import com.neoterux.easyfact.invoicing.setup.CounterKey
import com.neoterux.easyfact.invoicing.setup.CounterReadiness
import com.neoterux.easyfact.invoicing.setup.IssuerReadiness
import com.neoterux.easyfact.invoicing.setup.ItemState
import com.neoterux.easyfact.invoicing.setup.ReadinessEvaluator
import com.neoterux.easyfact.invoicing.setup.ReadinessInputs
import com.neoterux.easyfact.invoicing.setup.SelfDeclaredItem
import com.neoterux.easyfact.shared.environment.EnvironmentLabels
import com.neoterux.easyfact.shared.environment.ExpiryBanner
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * Wires [SetupHubViewModel] to [SetupHubScreen]; [onOpen] is told which screen a tapped row opens, [onReview]
 * which counter to review when the tapped row asks for it, and [onOpenBillingCutoff] when the Preferencias row is
 * tapped.
 */
@Composable
fun SetupHubRoute(
    onOpen: (SetupItem) -> Unit,
    onReview: (CounterReview) -> Unit,
    onOpenBillingCutoff: () -> Unit,
    viewModel: SetupHubViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // Each time the hub comes to the front: measure the clock and look for a key the phone invalidated.
    LifecycleStartEffect(Unit) {
        viewModel.onStart()
        onStopOrDispose {}
    }
    SetupHubScreen(
        state = state,
        onOpen = onOpen,
        onReview = onReview,
        onOpenBillingCutoff = onOpenBillingCutoff,
        onTick = viewModel::onTick,
    )
}

/**
 * The setup hub, which is the readiness check (D-01, 04-UI-SPEC S1): the title, a summary card that answers "can I
 * issue invoices, and if not, what is missing?", the expiry reminder when the certificate is close to its last day,
 * one Material 3 [ListItem] per readiness row, and the user's own confirmations as checkboxes (the last never
 * change whether invoices can be issued, SETUP-15).
 *
 * Everything is one column and that column is the screen's only scroll container (LD-7): rows grow with the font
 * scale and the whole hub scrolls together at the largest size. Rows keep the stock [ListItem] styles: the title as
 * the headline, the status word with its glyph and then the detail line under it.
 */
@Composable
fun SetupHubScreen(
    state: SetupHubUiState,
    onOpen: (SetupItem) -> Unit,
    onReview: (CounterReview) -> Unit,
    onOpenBillingCutoff: () -> Unit,
    onTick: (SelfDeclaredItem, Boolean) -> Unit = { _, _ -> },
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState()),
    ) {
        Text(
            text = stringResource(R.string.setup_hub_title),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 16.dp)
                .semantics { heading() },
        )
        val environment = state.environment ?: return@Column
        SummaryCard(state = state, environment = environment)
        state.expiry?.let { ExpiryBanner(daysLeft = it.daysLeft, tier = it.tier, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
        for (row in state.rows) {
            val destination = row.destination
            val onClick = when {
                row.review != null -> ({ onReview(row.review) })
                destination != null -> ({ onOpen(destination) })
                else -> null
            }
            SetupRow(row = row, onClick = onClick)
            HorizontalDivider()
        }
        SelfDeclaredSection(rows = state.selfDeclared, onTick = onTick)
        PreferencesSection(cutoffDay = state.cutoffDay, onOpenBillingCutoff = onOpenBillingCutoff)
    }
}

/**
 * The Preferencias section (05-UI-SPEC S10, PC-16): a heading and one row, "Mes de facturación", that names the day
 * the list changes month and opens the cutoff screen. It is a preference, not a readiness row, so it carries no
 * status word and is never counted in whether invoices can be issued.
 */
@Composable
private fun PreferencesSection(cutoffDay: Int, onOpenBillingCutoff: () -> Unit) {
    Text(
        text = stringResource(R.string.setup_preferences_heading),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier
            .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp)
            .semantics { heading() },
    )
    ListItem(
        headlineContent = { Text(text = stringResource(R.string.setup_preferences_cutoff_title)) },
        supportingContent = { Text(text = stringResource(R.string.setup_preferences_cutoff_detail, cutoffDay)) },
        modifier = Modifier.clickable(role = Role.Button, onClick = onOpenBillingCutoff),
    )
    HorizontalDivider()
}

/**
 * The user's own confirmations (D-03): a heading and an intro that say the marks are theirs and are not checked by
 * the app, then one checkbox row per item. The whole row toggles, so the tap target is the row, not the box.
 */
@Composable
private fun SelfDeclaredSection(rows: List<SelfDeclaredRowUi>, onTick: (SelfDeclaredItem, Boolean) -> Unit) {
    if (rows.isEmpty()) return
    Text(
        text = stringResource(R.string.readiness_self_declared_heading),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier
            .padding(start = 16.dp, end = 16.dp, top = 24.dp)
            .semantics { heading() },
    )
    Text(
        text = stringResource(R.string.readiness_self_declared_intro),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
    )
    for (row in rows) {
        val state = stringResource(if (row.ticked) R.string.readiness_word_confirmed else R.string.readiness_word_unconfirmed)
        ListItem(
            headlineContent = { Text(text = stringResource(row.label)) },
            leadingContent = { Checkbox(checked = row.ticked, onCheckedChange = null) },
            modifier = Modifier
                .toggleable(value = row.ticked, role = Role.Checkbox, onValueChange = { onTick(row.item, it) })
                .semantics { stateDescription = state },
        )
        HorizontalDivider()
    }
}

/** The visual anchor of the hub: the verdict as a status and one sentence, and what is missing when it fails. */
@Composable
private fun SummaryCard(state: SetupHubUiState, environment: Environment) {
    Card(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.canIssue) {
                StatusLabel(ItemState.PASS, stringResource(EnvironmentLabels.canIssueSentence(environment)))
            } else {
                StatusLabel(ItemState.FAIL, stringResource(R.string.readiness_summary_cannot_issue))
                if (state.missing.isNotEmpty()) {
                    val titles = state.missing.map { stringResource(it) }.joinToString(", ")
                    Text(text = stringResource(R.string.readiness_summary_missing, titles), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/**
 * One readiness row. With a destination ([onClick] set) it is a button; without one (the phone's clock) it only
 * informs, so it neither looks nor announces as clickable. Either way it reads as one node: title, status, detail.
 */
@Composable
private fun SetupRow(row: SetupRowUi, onClick: (() -> Unit)?) {
    val modifier = if (onClick != null) {
        Modifier.clickable(role = Role.Button, onClick = onClick)
    } else {
        Modifier.semantics(mergeDescendants = true) {}
    }
    ListItem(
        headlineContent = { Text(text = stringResource(row.title)) },
        supportingContent = {
            Column {
                StatusLabel(row.state, stringResource(row.status))
                row.detail?.let { Text(text = it.resolve()) }
            }
        },
        modifier = modifier,
    )
}

@Composable
private fun RowDetail.resolve(): String = when (this) {
    is RowDetail.Text -> stringResource(res, *args.toTypedArray())
    is RowDetail.Dated -> stringResource(res, formatCertificateDate(date))
    is RowDetail.Count -> pluralStringResource(res, count, count)
}

// --- Previews: synthetic facts only, built through the real evaluator and the real row mapping ----------------

private val previewNow: Instant = Instant.parse("2026-06-01T12:00:00Z")
private val previewKey = CounterKey(Environment.TEST, CounterKey.FACTURA, "001", "001")

private fun counterState(health: CounterHealth, lastUsed: Long = 123, maxIssued: Long = 123) =
    ActiveCounterState.Configured(previewKey, CounterSnapshot(lastUsed, maxIssued, hasLedgerRows = maxIssued > 0, health = health))

/** A hub state with every fact in order unless a preview names one that is not. */
private fun previewState(
    issuer: IssuerReadiness = IssuerReadiness.Valid,
    certificate: CertificateReadiness = CertificateReadiness.Present(
        notBefore = previewNow.minusSeconds(86_400L * 30),
        notAfter = previewNow.plusSeconds(86_400L * 200),
        rucMatches = true,
    ),
    counter: ActiveCounterState = counterState(CounterHealth.OK),
    clockReading: ClockReadiness = ClockReadiness.Measured(previewNow, previewNow),
    ticked: Set<SelfDeclaredItem> = emptySet(),
    clockChecking: Boolean = false,
): SetupHubUiState {
    val health = (counter as? ActiveCounterState.Configured)?.snapshot?.health
    val counterReadiness = when (counter) {
        ActiveCounterState.NoIssuer -> CounterReadiness.IssuerRequired
        is ActiveCounterState.NotConfigured -> CounterReadiness.NotConfigured
        is ActiveCounterState.Configured -> CounterReadiness.Configured(counter.snapshot.health)
    }
    val report = ReadinessEvaluator.evaluate(
        ReadinessInputs(issuer, certificate, counterReadiness, Environment.TEST, clockReading, ticked),
        Clock.fixed(previewNow, ZoneOffset.UTC),
    )
    val configured = counter as? ActiveCounterState.Configured
    val snapshot = ReadinessSnapshot(
        report = report,
        environment = Environment.TEST,
        certificateNotAfter = (certificate as? CertificateReadiness.Present)?.notAfter,
        nextSequential = if (health == CounterHealth.OK) "001-001-000000124" else null,
        counterReview = configured?.takeIf { health == CounterHealth.DISCREPANCY }
            ?.let { CounterReview(previewKey, it.snapshot.maxIssued) },
    )
    return HubRows.build(snapshot, clockChecking)
}

private fun expiringIn(days: Long) = CertificateReadiness.Present(
    notBefore = previewNow.minusSeconds(86_400L * 300),
    notAfter = previewNow.plusSeconds(86_400L * days),
    rucMatches = true,
)

@Preview(name = "light", showBackground = true, heightDp = 1500)
@Preview(name = "dark", showBackground = true, heightDp = 1500, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "largest font", showBackground = true, heightDp = 3200, fontScale = 2f)
private annotation class HubPreviews

@Composable
private fun HubPreviewHost(state: SetupHubUiState) {
    EasyFactTheme { Surface { SetupHubScreen(state = state, onOpen = {}, onReview = {}, onOpenBillingCutoff = {}) } }
}

/** 1. Fresh install: nothing is done, every required row is failing and the clock was not checked. */
@HubPreviews
@Composable
private fun SetupHubFreshInstallPreview() = HubPreviewHost(
    previewState(
        issuer = IssuerReadiness.NotConfigured,
        certificate = CertificateReadiness.Absent,
        counter = ActiveCounterState.NoIssuer,
        clockReading = ClockReadiness.NotChecked,
    ),
)

/** 2. Partial: the issuer is complete, the certificate and the numbering are not. */
@HubPreviews
@Composable
private fun SetupHubIssuerDonePreview() = HubPreviewHost(
    previewState(
        certificate = CertificateReadiness.Absent,
        counter = ActiveCounterState.NotConfigured(previewKey),
        clockReading = ClockReadiness.NotChecked,
    ),
)

/** 3. Everything in order: the summary says invoices can be issued. None of the user's own confirmations is ticked. */
@HubPreviews
@Composable
private fun SetupHubAllPassingPreview() = HubPreviewHost(previewState())

/** Everything in order and some of the user's own confirmations ticked: the verdict is the same. */
@HubPreviews
@Composable
private fun SetupHubSomeTickedPreview() = HubPreviewHost(
    previewState(ticked = setOf(SelfDeclaredItem.CERTIFICATE_IS_FILE, SelfDeclaredItem.RUC_ACTIVE)),
)

/** 4. The counter is behind its ledger: the numbering row asks for a review. */
@HubPreviews
@Composable
private fun SetupHubNumberingDiscrepancyPreview() =
    HubPreviewHost(previewState(counter = counterState(CounterHealth.DISCREPANCY, lastUsed = 5, maxIssued = 10)))

/** 5. The phone's security changed: the certificate needs its password again. */
@HubPreviews
@Composable
private fun SetupHubCertificateNeedsPasswordPreview() =
    HubPreviewHost(previewState(certificate = CertificateReadiness.NeedsPasswordReentry))

/** 6. The phone's clock differs from the SRI's by more than two minutes: a warning, issuing stays possible. */
@HubPreviews
@Composable
private fun SetupHubClockWarningPreview() =
    HubPreviewHost(previewState(clockReading = ClockReadiness.Measured(previewNow, previewNow.plusSeconds(400))))

/** 7. The clock could not be checked (offline): a warning word, never a block. */
@HubPreviews
@Composable
private fun SetupHubClockNotCheckedPreview() = HubPreviewHost(previewState(clockReading = ClockReadiness.NotChecked))

/** The clock probe is running: the row says so until it answers. */
@HubPreviews
@Composable
private fun SetupHubClockCheckingPreview() =
    HubPreviewHost(previewState(clockReading = ClockReadiness.NotChecked, clockChecking = true))

/** The certificate is in its last weeks: a warning on its row, issuing stays possible. */
@HubPreviews
@Composable
private fun SetupHubCertificateExpiringPreview() = HubPreviewHost(
    previewState(
        certificate = CertificateReadiness.Present(
            notBefore = previewNow.minusSeconds(86_400L * 300),
            notAfter = previewNow.plusSeconds(86_400L * 40),
            rucMatches = true,
        ),
    ),
)

/** 8. The certificate is 60 days from its last day: the banner appears at the widest tier, issuing stays possible. */
@HubPreviews
@Composable
private fun SetupHubExpiryBannerSixtyDaysPreview() = HubPreviewHost(previewState(certificate = expiringIn(days = 60)))

/** 8. The certificate is 7 days from its last day: the banner at the last tier, in the same attention colour. */
@HubPreviews
@Composable
private fun SetupHubExpiryBannerSevenDaysPreview() = HubPreviewHost(previewState(certificate = expiringIn(days = 7)))

/** The numbering has a gap: a warning on its row, issuing stays possible. */
@HubPreviews
@Composable
private fun SetupHubNumberingGapPreview() =
    HubPreviewHost(previewState(counter = counterState(CounterHealth.GAP, lastUsed = 8, maxIssued = 5)))

/** The Preferencias row with a cutoff day other than the default. */
@HubPreviews
@Composable
private fun SetupHubPreferencesCutoffPreview() = HubPreviewHost(previewState().copy(cutoffDay = 25))

/** 9. Before the repository has answered which environment is active: only the title. */
@Preview(name = "before the environment is known", showBackground = true)
@Composable
private fun SetupHubBeforeEnvironmentPreview() = HubPreviewHost(SetupHubUiState())
