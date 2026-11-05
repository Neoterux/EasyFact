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

package com.neoterux.easyfact.feature.templates

import com.neoterux.easyfact.feature.templates.domain.ExtraField
import com.neoterux.easyfact.feature.templates.domain.IvaChoices
import com.neoterux.easyfact.feature.templates.domain.LineDefinition
import com.neoterux.easyfact.feature.templates.domain.TemplateFieldError
import com.neoterux.easyfact.feature.templates.domain.TemplateInput
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.feature.templates.domain.TemplateValidator
import com.neoterux.easyfact.invoicing.mapping.PaymentMethod
import com.neoterux.easyfact.invoicing.totals.IvaRateTable
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The IVA codes a template may use come from the core table and nothing is preselected (TMPL-05, D-23). Pure
 * JVM: the catalogue and the validator hold no state.
 */
class IvaChoicesTest {

    private fun inputWith(iva: String?) = TemplateInput(
        id = null,
        customerId = 1,
        name = "Test template",
        strategy = TemplateStrategy.ITEMISED,
        lines = listOf(LineDefinition(null, "{YY}{MM}", "Test line", BigDecimal("10.00"), iva)),
        paymentMethod = PaymentMethod.OTHER_WITH_FINANCIAL_SYSTEM,
        creditTerm = null,
        extraFields = emptyList<ExtraField>(),
    )

    private fun errorsFor(iva: String?) = TemplateValidator.validate(inputWith(iva), customerHasAddress = false, customerHasPhone = false).second

    @Test
    fun theOfferedCodesAreTheComputableTableEntriesInTableOrder() {
        assertEquals(listOf("0", "2", "3", "4", "5", "6", "7", "10"), IvaChoices.offered)
        assertEquals(IvaRateTable.entries.map { it.code }.filter { it != "8" }, IvaChoices.offered)
    }

    @Test
    fun codeEightAndUnknownCodesAreNotOffered() {
        assertFalse(IvaChoices.isOffered("8"))
        assertFalse(IvaChoices.isOffered("99"))
        assertFalse(IvaChoices.isOffered(""))
        assertTrue(IvaChoices.offered.all(IvaChoices::isOffered))
    }

    @Test
    fun noMemberOfTheCatalogueIsADefaultOrSuggestedCode() {
        val members = IvaChoices::class.java.declaredMethods.map { it.name } + IvaChoices::class.java.declaredFields.map { it.name }
        assertTrue(members.none { it.contains("default", ignoreCase = true) || it.contains("suggest", ignoreCase = true) })
    }

    @Test
    fun aLineWithoutAnIvaCodeIsRefusedAndNeverFilledIn() {
        assertEquals(listOf<TemplateFieldError>(TemplateFieldError.LineIvaRequired(0)), errorsFor(null))
    }

    @Test
    fun aStoredCodeThatIsNotOfferedIsRefusedNotKeptSilently() {
        assertEquals(listOf<TemplateFieldError>(TemplateFieldError.LineIvaNotOffered(0)), errorsFor("8"))
        assertEquals(listOf<TemplateFieldError>(TemplateFieldError.LineIvaNotOffered(0)), errorsFor("99"))
    }

    @Test
    fun everyOfferedCodePassesTheValidator() {
        IvaChoices.offered.forEach { assertEquals("code $it", emptyList<TemplateFieldError>(), errorsFor(it)) }
    }
}
