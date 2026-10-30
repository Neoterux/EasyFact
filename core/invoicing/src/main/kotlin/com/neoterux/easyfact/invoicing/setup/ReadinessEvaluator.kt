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

package com.neoterux.easyfact.invoicing.setup

import com.neoterux.easyfact.invoicing.mapping.Environment
import java.time.Clock
import java.time.Instant

/** The self-declared prerequisites the user ticks themselves; they only ever warn (D-03). */
enum class SelfDeclaredItem {
    CERTIFICATE_IS_FILE,
    TEST_AUTHORIZATION_REQUESTED,
    PRODUCTION_AUTHORIZATION_REQUESTED,
    ELECTRONIC_MEANS_AGREEMENT_ACCEPTED,
    AUTOMATIC_DEBIT_REGISTERED,
    RUC_ACTIVE,
}

/** What the readiness check knows about the issuer profile. */
sealed interface IssuerReadiness {
    data object NotConfigured : IssuerReadiness
    data class Invalid(val errors: List<IssuerFieldError>) : IssuerReadiness
    data object Valid : IssuerReadiness
}

/** What the readiness check knows about the certificate. [Present.rucMatches] is `null` before the issuer exists (D-04). */
sealed interface CertificateReadiness {
    data object Absent : CertificateReadiness
    data object NeedsPasswordReentry : CertificateReadiness
    data class Present(val notBefore: Instant, val notAfter: Instant, val rucMatches: Boolean?) : CertificateReadiness
}

/** What the readiness check knows about the active environment's counter. */
sealed interface CounterReadiness {
    data object IssuerRequired : CounterReadiness
    data object NotConfigured : CounterReadiness
    data class Configured(val health: CounterHealth) : CounterReadiness
}

/** The device clock measurement against the SRI server `Date` header (D-05). */
sealed interface ClockReadiness {
    data object NotChecked : ClockReadiness
    data class Measured(val server: Instant, val device: Instant) : ClockReadiness
}

/** Everything the evaluator reads, as raw facts. */
data class ReadinessInputs(
    val issuer: IssuerReadiness,
    val certificate: CertificateReadiness,
    val activeCounter: CounterReadiness,
    val environment: Environment,
    val clock: ClockReadiness,
    val ticked: Set<SelfDeclaredItem>,
)

/** Whether a failing row blocks issuing. */
enum class Severity { HARD, SOFT }

/** The state of one row. */
enum class ItemState { PASS, FAIL, WARN, NOT_CHECKED }

/** The rows, in the order the report lists them. */
enum class ReadinessItemId {
    ISSUER,
    CERTIFICATE,
    CERTIFICATE_RUC,
    CERTIFICATE_EXPIRY,
    SEQUENTIAL,
    SEQUENTIAL_GAP,
    ENVIRONMENT,
    CLOCK,
    SELF_DECLARED,
}

/** Why a row has its state; the Spanish text for each is `:app`'s. */
enum class ReadinessReason {
    OK,
    ISSUER_NOT_CONFIGURED,
    ISSUER_INVALID,
    CERTIFICATE_ABSENT,
    CERTIFICATE_EXPIRED,
    CERTIFICATE_NOT_YET_VALID,
    CERTIFICATE_NEEDS_PASSWORD,
    CERTIFICATE_RUC_MISMATCH,
    CERTIFICATE_RUC_NEEDS_ISSUER,
    CERTIFICATE_EXPIRING,
    SEQUENTIAL_NEEDS_ISSUER,
    SEQUENTIAL_NOT_CONFIGURED,
    SEQUENTIAL_DISCREPANCY,
    SEQUENTIAL_EXHAUSTED,
    SEQUENTIAL_GAP,
    ENVIRONMENT_TEST,
    ENVIRONMENT_PRODUCTION,
    CLOCK_SKEWED,
    CLOCK_NOT_CHECKED,
    SELF_DECLARED_UNTICKED,
}

/** One row of the report. */
data class ReadinessItem(
    val id: ReadinessItemId,
    val severity: Severity,
    val state: ItemState,
    val reason: ReadinessReason,
    val selfDeclared: SelfDeclaredItem? = null,
    val daysLeft: Long? = null,
    val reminderTier: Int? = null,
    val skewSeconds: Long? = null,
)

/** The readiness rows; [canIssue] is true only when every HARD row passes. */
data class ReadinessReport(val items: List<ReadinessItem>) {
    val canIssue: Boolean
        get() = items.filter { it.severity == Severity.HARD }.all { it.state == ItemState.PASS }
}

/**
 * The readiness check as one pure, headless evaluator (D-01, D-02, SETUP-15).
 *
 * The Setup hub renders the report and Phase 6's issue flow reads [ReadinessReport.canIssue] and the HARD
 * rows before signing, so both see the same verdict.
 *
 * D-02, HARD (a failing row blocks issuing): issuer not configured or invalid; no certificate; certificate
 * expired; certificate not yet valid; certificate RUC mismatch; key needing password re-entry; active
 * counter not configured, in DISCREPANCY or EXHAUSTED.
 * D-02, SOFT (a failing row warns): clock skewed or not checked; each unticked self-declared item (D-03);
 * certificate expiring within 60 days; an unacknowledged counter gap (D-22).
 *
 * Rows always come in one fixed order, whatever their states: issuer, certificate, certificate RUC,
 * certificate expiry, sequential, sequential gap, environment, clock, then one row per [SelfDeclaredItem]
 * in declaration order. No row carries prose; the reasons are enums and the Spanish text is `:app`'s.
 */
object ReadinessEvaluator {

    /** Evaluates [inputs]; [clock] is the only source of "now" for the certificate window. */
    fun evaluate(inputs: ReadinessInputs, clock: Clock): ReadinessReport {
        val expiry = (inputs.certificate as? CertificateReadiness.Present)
            ?.let { ExpiryReminder.evaluate(it.notBefore, it.notAfter, clock) }
        val items = buildList {
            add(issuerItem(inputs.issuer))
            add(certificateItem(inputs.certificate, expiry))
            add(certificateRucItem(inputs.certificate))
            add(expiryItem(expiry))
            add(sequentialItem(inputs.activeCounter))
            add(sequentialGapItem(inputs.activeCounter))
            add(environmentItem(inputs.environment))
            add(clockItem(inputs.clock))
            SelfDeclaredItem.entries.forEach { add(selfDeclaredItem(it, it in inputs.ticked)) }
        }
        return ReadinessReport(items)
    }

    private fun item(
        id: ReadinessItemId,
        severity: Severity,
        state: ItemState,
        reason: ReadinessReason,
    ) = ReadinessItem(id, severity, state, reason)

    private fun issuerItem(issuer: IssuerReadiness): ReadinessItem {
        val (state, reason) = when (issuer) {
            IssuerReadiness.NotConfigured -> ItemState.FAIL to ReadinessReason.ISSUER_NOT_CONFIGURED
            is IssuerReadiness.Invalid -> ItemState.FAIL to ReadinessReason.ISSUER_INVALID
            IssuerReadiness.Valid -> ItemState.PASS to ReadinessReason.OK
        }
        return item(ReadinessItemId.ISSUER, Severity.HARD, state, reason)
    }

    private fun certificateItem(certificate: CertificateReadiness, expiry: ExpiryState?): ReadinessItem {
        val (state, reason) = when (certificate) {
            CertificateReadiness.Absent -> ItemState.FAIL to ReadinessReason.CERTIFICATE_ABSENT
            CertificateReadiness.NeedsPasswordReentry -> ItemState.FAIL to ReadinessReason.CERTIFICATE_NEEDS_PASSWORD
            is CertificateReadiness.Present -> when (expiry) {
                ExpiryState.Expired -> ItemState.FAIL to ReadinessReason.CERTIFICATE_EXPIRED
                ExpiryState.NotYetValid -> ItemState.FAIL to ReadinessReason.CERTIFICATE_NOT_YET_VALID
                else -> ItemState.PASS to ReadinessReason.OK
            }
        }
        return item(ReadinessItemId.CERTIFICATE, Severity.HARD, state, reason)
    }

    private fun certificateRucItem(certificate: CertificateReadiness): ReadinessItem {
        val (state, reason) = when (certificate) {
            CertificateReadiness.Absent -> ItemState.NOT_CHECKED to ReadinessReason.CERTIFICATE_ABSENT
            CertificateReadiness.NeedsPasswordReentry ->
                ItemState.NOT_CHECKED to ReadinessReason.CERTIFICATE_NEEDS_PASSWORD
            is CertificateReadiness.Present -> when (certificate.rucMatches) {
                null -> ItemState.NOT_CHECKED to ReadinessReason.CERTIFICATE_RUC_NEEDS_ISSUER
                false -> ItemState.FAIL to ReadinessReason.CERTIFICATE_RUC_MISMATCH
                true -> ItemState.PASS to ReadinessReason.OK
            }
        }
        return item(ReadinessItemId.CERTIFICATE_RUC, Severity.HARD, state, reason)
    }

    /** The expiry row only ever warns; once the certificate is expired the CERTIFICATE row carries the block. */
    private fun expiryItem(expiry: ExpiryState?): ReadinessItem {
        val valid = expiry as? ExpiryState.Valid
        val warn = valid?.reminderTier != null
        return ReadinessItem(
            id = ReadinessItemId.CERTIFICATE_EXPIRY,
            severity = Severity.SOFT,
            state = if (warn) ItemState.WARN else ItemState.PASS,
            reason = if (warn) ReadinessReason.CERTIFICATE_EXPIRING else ReadinessReason.OK,
            daysLeft = valid?.daysLeft,
            reminderTier = valid?.reminderTier,
        )
    }

    private fun sequentialItem(counter: CounterReadiness): ReadinessItem {
        val (state, reason) = when (counter) {
            CounterReadiness.IssuerRequired -> ItemState.FAIL to ReadinessReason.SEQUENTIAL_NEEDS_ISSUER
            CounterReadiness.NotConfigured -> ItemState.FAIL to ReadinessReason.SEQUENTIAL_NOT_CONFIGURED
            is CounterReadiness.Configured -> when (counter.health) {
                CounterHealth.DISCREPANCY -> ItemState.FAIL to ReadinessReason.SEQUENTIAL_DISCREPANCY
                CounterHealth.EXHAUSTED -> ItemState.FAIL to ReadinessReason.SEQUENTIAL_EXHAUSTED
                CounterHealth.OK, CounterHealth.GAP -> ItemState.PASS to ReadinessReason.OK
            }
        }
        return item(ReadinessItemId.SEQUENTIAL, Severity.HARD, state, reason)
    }

    private fun sequentialGapItem(counter: CounterReadiness): ReadinessItem {
        val gap = counter is CounterReadiness.Configured && counter.health == CounterHealth.GAP
        return item(
            ReadinessItemId.SEQUENTIAL_GAP,
            Severity.SOFT,
            if (gap) ItemState.WARN else ItemState.PASS,
            if (gap) ReadinessReason.SEQUENTIAL_GAP else ReadinessReason.OK,
        )
    }

    /** Informational: the test environment is a valid choice, so the row passes; the band labels it. */
    private fun environmentItem(environment: Environment): ReadinessItem = item(
        ReadinessItemId.ENVIRONMENT,
        Severity.SOFT,
        ItemState.PASS,
        when (environment) {
            Environment.TEST -> ReadinessReason.ENVIRONMENT_TEST
            Environment.PRODUCTION -> ReadinessReason.ENVIRONMENT_PRODUCTION
        },
    )

    /** [ReadinessItem.skewSeconds] is the magnitude of the difference; the direction is not a row concern. */
    private fun clockItem(clock: ClockReadiness): ReadinessItem = when (clock) {
        ClockReadiness.NotChecked -> item(
            ReadinessItemId.CLOCK,
            Severity.SOFT,
            ItemState.NOT_CHECKED,
            ReadinessReason.CLOCK_NOT_CHECKED,
        )
        is ClockReadiness.Measured -> {
            val state = ClockSkew.classify(clock.server, clock.device)
            val seconds = if (state.skew.isNegative) state.skew.negated().seconds else state.skew.seconds
            val skewed = state is ClockState.Skewed
            ReadinessItem(
                id = ReadinessItemId.CLOCK,
                severity = Severity.SOFT,
                state = if (skewed) ItemState.WARN else ItemState.PASS,
                reason = if (skewed) ReadinessReason.CLOCK_SKEWED else ReadinessReason.OK,
                skewSeconds = seconds,
            )
        }
    }

    private fun selfDeclaredItem(declared: SelfDeclaredItem, ticked: Boolean): ReadinessItem = ReadinessItem(
        id = ReadinessItemId.SELF_DECLARED,
        severity = Severity.SOFT,
        state = if (ticked) ItemState.PASS else ItemState.WARN,
        reason = if (ticked) ReadinessReason.OK else ReadinessReason.SELF_DECLARED_UNTICKED,
        selfDeclared = declared,
    )
}
