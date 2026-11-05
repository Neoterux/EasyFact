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

package com.neoterux.easyfact.feature.customers.domain

import com.neoterux.easyfact.invoicing.identification.EmailVerdict
import com.neoterux.easyfact.invoicing.identification.IdentificationVerdict
import com.neoterux.easyfact.invoicing.text.SanitizerError
import java.time.Instant
import java.time.YearMonth

/**
 * The buyer identification type of a customer, as the SRI code stored with the row (D-15). The codes are the
 * ones of the core `BuyerIdType`; this enum is the app's own so the directory never depends on the mapping
 * package's input model.
 */
enum class CustomerIdType(val code: String) {
    RUC("04"),
    CEDULA("05"),
    PASSPORT("06"),
    CONSUMIDOR_FINAL("07"),
    FOREIGN("08"),
    ;

    companion object {
        /**
         * The types the customer form offers. Consumidor final (07) is the one built-in row and is never
         * chosen from the form.
         */
        val formChoices: List<CustomerIdType> = listOf(RUC, CEDULA, PASSPORT, FOREIGN)

        /** The type stored as [code], or `null` for a code no value has. */
        fun fromCode(code: String): CustomerIdType? = entries.firstOrNull { it.code == code }
    }
}

/**
 * What the public SRI lookup last said about a customer (D-17, D-18). [status] and both flags are the raw
 * trimmed strings the SRI wrote, never interpreted into a closed set; [checkedAt] is when the answer was
 * received. [toString] is a fixed string: the record belongs to an identified taxpayer.
 */
data class TaxpayerLookup(
    val status: String?,
    val ghostFlag: String?,
    val nonexistentFlag: String?,
    val checkedAt: Instant,
) {
    override fun toString(): String = "TaxpayerLookup(redacted)"
}

/**
 * One buyer in the local directory. [extraEmails] are additional billing addresses used for mail delivery
 * only (D-19); they are never written into the document. [archivedFrom] is the first period the customer is no
 * longer billed in, `null` while active (D-21). [builtIn] marks the seeded consumidor final row.
 *
 * [toString] is a fixed string: every field here is customer data.
 */
data class Customer(
    val id: Long,
    val idType: CustomerIdType,
    val identification: String,
    val legalName: String,
    val billingEmail: String,
    val extraEmails: List<String>,
    val address: String?,
    val phone: String?,
    val notes: String?,
    val lookup: TaxpayerLookup?,
    val archivedFrom: YearMonth?,
    val builtIn: Boolean,
) {
    override fun toString(): String = "Customer(redacted)"
}

/**
 * What the customer form submits: [id] is `null` for a new customer. Text is raw, as typed; the repository
 * validates and cleans it on save. [toString] is a fixed string.
 */
data class CustomerInput(
    val id: Long?,
    val idType: CustomerIdType,
    val identification: String,
    val legalName: String,
    val billingEmail: String,
    val extraEmails: List<String>,
    val address: String?,
    val phone: String?,
    val notes: String?,
) {
    override fun toString(): String = "CustomerInput(redacted)"
}

/** The form fields a [CustomerFieldError] can belong to. */
enum class CustomerField {
    IDENTIFICATION,
    LEGAL_NAME,
    BILLING_EMAIL,
    EXTRA_EMAIL,
    ADDRESS,
    PHONE,
    NOTES,
}

/**
 * One fault in a submitted customer, kept typed so the form can word it for its own field (D-15). No variant
 * carries the text that was checked: the verdict types name the fault and, at most, a measured length.
 */
sealed interface CustomerFieldError {
    val field: CustomerField

    /** A mandatory field is empty. */
    data class Required(override val field: CustomerField) : CustomerFieldError

    /** The identification failed the check for its type; [verdict] says which rule. */
    data class Identification(val verdict: IdentificationVerdict) : CustomerFieldError {
        override val field: CustomerField get() = CustomerField.IDENTIFICATION
    }

    /** Free text was refused by the sanitiser or is over its limit. */
    data class Text(override val field: CustomerField, val error: SanitizerError) : CustomerFieldError

    /**
     * An email address failed the shape check; [index] is the position among the extra emails, or `null` for
     * the billing email.
     */
    data class Email(override val field: CustomerField, val index: Int?, val verdict: EmailVerdict) :
        CustomerFieldError

    /** More than [max] extra emails were entered. */
    data class TooManyExtraEmails(val max: Int) : CustomerFieldError {
        override val field: CustomerField get() = CustomerField.EXTRA_EMAIL
    }
}

/** Why a customer could not be saved. */
sealed interface CustomerSaveError {

    /** One or more fields failed validation; nothing was stored. */
    data class Fields(val errors: List<CustomerFieldError>) : CustomerSaveError

    /**
     * Another customer already has this identification type and number. [archived] is `true` when that other
     * customer is archived, so the form can offer to restore it instead of creating a second one (CUST-01).
     */
    data class DuplicateIdentification(val archived: Boolean) : CustomerSaveError

    /** The built-in consumidor final's identity cannot change. */
    data object BuiltInIdentityLocked : CustomerSaveError

    /** There is no customer with the id. */
    data object NotFound : CustomerSaveError
}

/** Why a customer could not be archived or restored. */
sealed interface ArchiveError {

    /** There is no customer with the id. */
    data object NotFound : ArchiveError

    /** The built-in consumidor final is never archived. */
    data object BuiltIn : ArchiveError

    /** The customer still has [count] invoices that are not authorized (D-21). */
    data class Unfinished(val count: Int) : ArchiveError
}
