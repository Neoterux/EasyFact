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

import com.neoterux.easyfact.feature.templates.domain.CreditTermSetting
import com.neoterux.easyfact.feature.templates.domain.CreditUnit
import com.neoterux.easyfact.feature.templates.domain.LineDefinition
import com.neoterux.easyfact.feature.templates.domain.PaymentChoices
import com.neoterux.easyfact.feature.templates.domain.TemplateFieldError
import com.neoterux.easyfact.feature.templates.domain.TemplateInput
import com.neoterux.easyfact.feature.templates.domain.TemplateStrategy
import com.neoterux.easyfact.feature.templates.domain.TemplateValidator
import com.neoterux.easyfact.feature.templates.domain.toCore
import com.neoterux.easyfact.invoicing.limits.DocumentLimits
import com.neoterux.easyfact.invoicing.mapping.CreditTerm
import com.neoterux.easyfact.invoicing.mapping.PaymentMethod
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The payment method list, the suggested method and the days-only credit term (TMPL-06, D-24, D-29). Pure JVM.
 */
class PaymentChoicesTest {

    private fun errorsFor(creditTerm: CreditTermSetting?) = TemplateValidator.validate(
        TemplateInput(
            id = null,
            customerId = 1,
            name = "Test template",
            strategy = TemplateStrategy.LUMP_SUM,
            lines = listOf(LineDefinition(null, "{YY}{MM}", "Test line", null, "0")),
            paymentMethod = PaymentChoices.SUGGESTED,
            creditTerm = creditTerm,
            extraFields = emptyList(),
        ),
        customerHasAddress = false,
        customerHasPhone = false,
    ).second

    @Test
    fun theMethodsAreListedInTheCoreEnumOrder() {
        assertEquals(PaymentMethod.entries, PaymentChoices.ordered)
        assertEquals(listOf("01", "15", "16", "17", "18", "19", "20", "21"), PaymentChoices.ordered.map { it.code })
    }

    @Test
    fun theSuggestedMethodIsOtherWithFinancialSystemCodeTwenty() {
        assertEquals(PaymentMethod.OTHER_WITH_FINANCIAL_SYSTEM, PaymentChoices.SUGGESTED)
        assertEquals("20", PaymentChoices.SUGGESTED.code)
        assertTrue(PaymentChoices.SUGGESTED in PaymentChoices.ordered)
    }

    @Test
    fun daysIsTheOnlyCreditUnitAndItsDocumentValueIsDias() {
        assertEquals(listOf(CreditUnit.DAYS), CreditUnit.entries)
        assertEquals("dias", CreditUnit.DAYS.documentValue)
        assertTrue(CreditUnit.DAYS.documentValue.length <= DocumentLimits.CREDIT_TERM_UNIT)
    }

    @Test
    fun aCreditTermConvertsToTheCorePlazoAndUnit() {
        val core = CreditTermSetting(30).toCore()

        assertEquals(CreditTerm(BigDecimal(30), "dias"), core)
        assertEquals(0, BigDecimal(30).compareTo(core.term))
    }

    @Test
    fun theCreditTermRangeIsOneToNineThousandNineHundredNinetyNineDays() {
        val outOfRange = listOf<TemplateFieldError>(TemplateFieldError.CreditTermOutOfRange)

        assertEquals(outOfRange, errorsFor(CreditTermSetting(0)))
        assertEquals(outOfRange, errorsFor(CreditTermSetting(10000)))
        assertEquals(outOfRange, errorsFor(CreditTermSetting(-5)))
        assertEquals(emptyList<TemplateFieldError>(), errorsFor(CreditTermSetting(1)))
        assertEquals(emptyList<TemplateFieldError>(), errorsFor(CreditTermSetting(9999)))
    }

    @Test
    fun anUnsetCreditTermIsValidAndWritesNothing() {
        assertEquals(emptyList<TemplateFieldError>(), errorsFor(null))
    }
}
