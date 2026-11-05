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

import androidx.room3.withWriteTransaction
import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.data.local.template.InvoiceTemplateEntity
import com.neoterux.easyfact.data.local.template.TemplateFieldEntity
import com.neoterux.easyfact.data.local.template.TemplateLineEntity
import com.neoterux.easyfact.feature.templates.domain.CreditTermSetting
import com.neoterux.easyfact.feature.templates.domain.CreditUnit
import com.neoterux.easyfact.feature.templates.domain.ExtraField
import com.neoterux.easyfact.feature.templates.domain.LineDefinition
import com.neoterux.easyfact.feature.templates.domain.Template
import com.neoterux.easyfact.feature.templates.domain.TemplateInput
import com.neoterux.easyfact.feature.templates.domain.TemplateSaveError
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.feature.templates.domain.TemplateValidator
import com.neoterux.easyfact.invoicing.mapping.PaymentMethod
import com.neoterux.easyfact.invoicing.result.Outcome
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * The templates (TMPL-01..07). The rules live here, not only in the editor: a template is validated on save and
 * every save is one write transaction, so a failure leaves the previous template, lines and fields as they were.
 *
 * Lines are saved by stable id (research Pitfall 3): an edit updates a line in place, a new line is inserted and
 * a removed line is deleted, so the quantities a draft holds for the surviving lines are never disturbed.
 *
 * The transaction is opened with the database's own write-transaction function and the DAOs are captured before
 * it, as in `SequenceAllocator` (a DAO wrapper function deadlocked on Room 3.0.x).
 */
@Singleton
class TemplateRepository @Inject constructor(
    private val db: AppDatabase,
    private val clock: Clock,
) {

    /**
     * Test seam: runs inside the save transaction after every write and before the commit, so a test can throw
     * there and observe the rollback. Production code never sets it.
     */
    internal var beforeCommit: suspend () -> Unit = {}

    /** Every template, newest first. A row this build cannot read (an unknown stored code) is not shown. */
    fun observeAll(): Flow<List<Template>> {
        val dao = db.templateDao()
        return dao.observeAll().map { rows ->
            rows.mapNotNull { row -> toTemplate(row, dao.lines(row.id), dao.fields(row.id)) }
        }
    }

    /** The template with [id], re-emitted when its row, lines or fields change; `null` when there is none. */
    fun observe(id: Long): Flow<Template?> {
        val dao = db.templateDao()
        return combine(dao.observe(id), dao.observeLines(id), dao.observeFields(id)) { row, lines, fields ->
            row?.let { toTemplate(it, lines, fields) }
        }
    }

    /** The template with [id], or `null` when there is none. */
    suspend fun get(id: Long): Template? {
        val dao = db.templateDao()
        val row = dao.get(id) ?: return null
        return toTemplate(row, dao.lines(id), dao.fields(id))
    }

    /**
     * Validates [input] and stores it: a new template when [TemplateInput.id] is `null`, otherwise an update of
     * that row (an unknown id, or a line id that does not belong to the template, is
     * [TemplateSaveError.NotFound]). Extra fields are replaced, not appended; lines are kept, inserted or
     * removed by id. A refused save stores nothing, and a failure inside the transaction rolls all of it back
     * ([TemplateSaveError.RolledBack]).
     */
    suspend fun save(input: TemplateInput): Outcome<Long, TemplateSaveError> {
        val templates = db.templateDao()
        val customers = db.customerDao()
        val now = clock.millis()
        return try {
            db.withWriteTransaction<Outcome<Long, TemplateSaveError>> {
                val existing = input.id?.let { templates.get(it) }
                if (input.id != null && existing == null) {
                    return@withWriteTransaction Outcome.Err(TemplateSaveError.NotFound)
                }
                val customer = input.customerId?.let { customers.get(it) }
                if (input.customerId != null && (customer == null || customer.archivedFromPeriod != null)) {
                    return@withWriteTransaction Outcome.Err(TemplateSaveError.CustomerNotAvailable)
                }
                val storedLines = existing?.let { templates.lines(it.id) }.orEmpty()
                val storedIds = storedLines.map { it.id }.toSet()
                val keptIds = input.lines.mapNotNull { it.id }
                if (keptIds.any { it !in storedIds } || keptIds.size != keptIds.toSet().size) {
                    return@withWriteTransaction Outcome.Err(TemplateSaveError.NotFound)
                }
                val (cleaned, errors) = TemplateValidator.validate(
                    input,
                    customerHasAddress = customer?.address != null,
                    customerHasPhone = customer?.phone != null,
                )
                if (errors.isNotEmpty()) {
                    return@withWriteTransaction Outcome.Err(TemplateSaveError.Fields(errors))
                }
                val templateId = if (existing == null) {
                    templates.insertTemplate(newRow(cleaned, now))
                } else {
                    templates.updateTemplate(updatedRow(existing, cleaned, now))
                    existing.id
                }
                val removed = storedIds - keptIds.toSet()
                if (removed.isNotEmpty()) templates.deleteLines(templateId, removed.toList())
                cleaned.lines.forEachIndexed { position, line ->
                    val row = lineRow(templateId, position, line)
                    if (line.id == null) templates.insertLine(row) else templates.updateLine(row)
                }
                templates.deleteFields(templateId)
                if (cleaned.extraFields.isNotEmpty()) {
                    templates.insertFields(
                        cleaned.extraFields.mapIndexed { position, field ->
                            TemplateFieldEntity(
                                templateId = templateId,
                                position = position,
                                name = field.name,
                                valuePattern = field.valuePattern,
                            )
                        },
                    )
                }
                beforeCommit()
                Outcome.Ok(templateId)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            // Caught outside the transaction, after Room rolled it back: nothing was written.
            Outcome.Err(TemplateSaveError.RolledBack)
        }
    }

    // The checked values are validated, so the nullable fields of the cleaned input are present here.
    private fun newRow(cleaned: TemplateInput, now: Long) = InvoiceTemplateEntity(
        customerId = checkNotNull(cleaned.customerId),
        name = cleaned.name,
        strategy = checkNotNull(cleaned.strategy).name,
        paymentMethod = cleaned.paymentMethod.code,
        creditTerm = cleaned.creditTerm?.days,
        creditUnit = cleaned.creditTerm?.let { CREDIT_UNIT_NAME },
        createdAt = now,
        updatedAt = now,
    )

    private fun updatedRow(existing: InvoiceTemplateEntity, cleaned: TemplateInput, now: Long) = existing.copy(
        customerId = checkNotNull(cleaned.customerId),
        name = cleaned.name,
        paymentMethod = cleaned.paymentMethod.code,
        creditTerm = cleaned.creditTerm?.days,
        creditUnit = cleaned.creditTerm?.let { CREDIT_UNIT_NAME },
        updatedAt = now,
    )

    private fun lineRow(templateId: Long, position: Int, line: LineDefinition) = TemplateLineEntity(
        id = line.id ?: 0,
        templateId = templateId,
        position = position,
        codePattern = line.codePattern,
        descriptionPattern = line.descriptionPattern,
        unitPrice = line.unitPrice?.toPlainString(),
        ivaCode = checkNotNull(line.ivaCode),
    )

    /**
     * The domain template for [row], or `null` for a row whose stored strategy or payment code this build does
     * not know (it is not shown rather than guessed).
     */
    private fun toTemplate(
        row: InvoiceTemplateEntity,
        lines: List<TemplateLineEntity>,
        fields: List<TemplateFieldEntity>,
    ): Template? {
        val strategy = TemplateStrategy.entries.firstOrNull { it.name == row.strategy } ?: return null
        val payment = PaymentMethod.entries.firstOrNull { it.code == row.paymentMethod } ?: return null
        val days = row.creditTerm
        return Template(
            id = row.id,
            customerId = row.customerId,
            name = row.name,
            strategy = strategy,
            lines = lines.sortedWith(compareBy({ it.position }, { it.id })).map {
                LineDefinition(
                    id = it.id,
                    codePattern = it.codePattern,
                    descriptionPattern = it.descriptionPattern,
                    unitPrice = it.unitPrice?.let(::BigDecimal),
                    ivaCode = it.ivaCode,
                )
            },
            paymentMethod = payment,
            creditTerm = if (days != null && row.creditUnit == CREDIT_UNIT_NAME) CreditTermSetting(days) else null,
            extraFields = fields.sortedWith(compareBy({ it.position }, { it.id })).map { ExtraField(it.name, it.valuePattern) },
            createdAt = Instant.ofEpochMilli(row.createdAt),
            customerLocked = false,
        )
    }

    private companion object {
        /** The stored name of the one credit unit, days (D-29). */
        val CREDIT_UNIT_NAME: String = CreditUnit.DAYS.name
    }
}
