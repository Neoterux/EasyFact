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

/** Placeholder for the red phase. */
object ReadinessEvaluator {

    fun evaluate(inputs: ReadinessInputs, clock: Clock): ReadinessReport = ReadinessReport(emptyList())
}
