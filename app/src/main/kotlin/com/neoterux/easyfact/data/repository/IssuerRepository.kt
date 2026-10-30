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

package com.neoterux.easyfact.data.repository

import com.neoterux.easyfact.data.local.issuer.IssuerProfileDao
import com.neoterux.easyfact.data.local.issuer.IssuerProfileEntity
import com.neoterux.easyfact.invoicing.mapping.IssuerProfile
import com.neoterux.easyfact.invoicing.mapping.RimpeLegend
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.IssuerFieldError
import com.neoterux.easyfact.invoicing.setup.IssuerForm
import com.neoterux.easyfact.invoicing.setup.IssuerProfileValidator
import com.neoterux.easyfact.invoicing.setup.IssuerReadiness
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * The stored issuer as the form shows it.
 *
 * [legendNeedsReview] is `true` when the stored RIMPE legend name is not one the app knows: [form] then holds
 * [RimpeLegend.NONE] only so the form has something to display, and the user must choose again. The core form type
 * has no such flag and stays untouched.
 */
data class StoredIssuerForm(val form: IssuerForm, val legendNeedsReview: Boolean) {
    override fun toString(): String = "StoredIssuerForm(redacted)"
}

/**
 * The issuer profile, one per install (SETUP-01..04).
 *
 * Only what [IssuerProfileValidator] returns is ever written, so the stored row equals what the engine will put
 * on a document. The row is validated again on every read: a stored row that no longer passes, or whose RIMPE
 * legend name is not an enum value, reads as invalid and never as a silently defaulted valid profile (T-04-29).
 */
@Singleton
class IssuerRepository @Inject constructor(
    private val dao: IssuerProfileDao,
    private val clock: Clock,
) {

    /** What the readiness check knows about the issuer, re-emitted whenever the row changes. */
    fun observeReadiness(): Flow<IssuerReadiness> = dao.observe().map { row -> readinessOf(row) }

    /** The issuer profile when the stored row is valid, otherwise `null`. */
    fun observeProfile(): Flow<IssuerProfile?> = dao.observe().map { row -> row?.let { profileOf(it) } }

    /** The stored values for the form, or `null` until the issuer was first saved. */
    suspend fun loadForm(): StoredIssuerForm? = dao.get()?.let { toStoredForm(it) }

    /**
     * Validates [form] and, when every field passes, stores the sanitised profile. A refused form stores nothing
     * and returns every field error at once.
     */
    suspend fun save(form: IssuerForm): Outcome<IssuerProfile, List<IssuerFieldError>> =
        when (val result = IssuerProfileValidator.validate(form)) {
            is Outcome.Err -> result
            is Outcome.Ok -> {
                dao.upsert(toEntity(result.value, clock.millis()))
                result
            }
        }

    private fun readinessOf(row: IssuerProfileEntity?): IssuerReadiness {
        if (row == null) return IssuerReadiness.NotConfigured
        val stored = toStoredForm(row)
        // An unreadable legend is a hard failure of the row itself, not a field error the user can see.
        if (stored.legendNeedsReview) return IssuerReadiness.Invalid(emptyList())
        return when (val result = IssuerProfileValidator.validate(stored.form)) {
            is Outcome.Ok -> IssuerReadiness.Valid
            is Outcome.Err -> IssuerReadiness.Invalid(result.error)
        }
    }

    private fun profileOf(row: IssuerProfileEntity): IssuerProfile? {
        val stored = toStoredForm(row)
        if (stored.legendNeedsReview) return null
        return (IssuerProfileValidator.validate(stored.form) as? Outcome.Ok)?.value
    }

    private fun toStoredForm(row: IssuerProfileEntity): StoredIssuerForm {
        val legend = RimpeLegend.entries.firstOrNull { it.name == row.rimpeLegend }
        return StoredIssuerForm(
            form = IssuerForm(
                ruc = row.ruc,
                legalName = row.legalName,
                tradeName = row.tradeName,
                headOfficeAddress = row.headOfficeAddress,
                establishment = row.establishment,
                emissionPoint = row.emissionPoint,
                accountingRequired = row.accountingRequired,
                specialTaxpayerNumber = row.specialTaxpayerNumber,
                rimpeLegend = legend ?: RimpeLegend.NONE,
                withholdingAgentNumber = row.withholdingAgentNumber,
                providerRucEnabled = row.providerRuc != null,
                providerRuc = row.providerRuc,
            ),
            legendNeedsReview = legend == null,
        )
    }

    private fun toEntity(profile: IssuerProfile, updatedAt: Long) = IssuerProfileEntity(
        ruc = profile.ruc,
        legalName = profile.legalName,
        tradeName = profile.tradeName,
        headOfficeAddress = profile.headOfficeAddress,
        establishment = profile.establishment,
        emissionPoint = profile.emissionPoint,
        accountingRequired = profile.accountingRequired,
        specialTaxpayerNumber = profile.specialTaxpayerNumber,
        rimpeLegend = profile.rimpeLegend.name,
        withholdingAgentNumber = profile.withholdingAgent?.number,
        providerRuc = profile.providerRuc,
        updatedAt = updatedAt,
    )
}
