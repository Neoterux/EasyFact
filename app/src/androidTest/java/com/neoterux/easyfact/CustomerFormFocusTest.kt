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

package com.neoterux.easyfact

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.feature.customers.domain.CustomerField
import com.neoterux.easyfact.feature.customers.domain.CustomerFieldError
import com.neoterux.easyfact.feature.customers.domain.CustomerIdType
import com.neoterux.easyfact.feature.customers.domain.CustomerSaveError
import com.neoterux.easyfact.feature.customers.domain.CustomerValidator
import com.neoterux.easyfact.feature.customers.ui.CustomerFormActions
import com.neoterux.easyfact.feature.customers.ui.CustomerFormScreen
import com.neoterux.easyfact.feature.customers.ui.CustomerFormTags
import com.neoterux.easyfact.feature.customers.ui.CustomerFormUiState
import com.neoterux.easyfact.invoicing.identification.EmailVerdict
import com.neoterux.easyfact.invoicing.identification.IdentificationVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * G3: after a save refused on a field, focus moves to the first invalid field in visual order, every time the save
 * is refused, and the field carries its message as error semantics. `requestFocus()` moves input focus and TalkBack
 * follows that event; that TalkBack then reads the field with its error is checked on a device.
 */
class CustomerFormFocusTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val identificationError = CustomerFieldError.Identification(IdentificationVerdict.WrongLength(13, 3))
    private val nameError = CustomerFieldError.Required(CustomerField.LEGAL_NAME)
    private val emailError = CustomerFieldError.Email(CustomerField.BILLING_EMAIL, null, EmailVerdict.Malformed)

    private val invalid = CustomerFormUiState(
        identification = "123",
        errors = mapOf(
            CustomerField.IDENTIFICATION to identificationError,
            CustomerField.LEGAL_NAME to nameError,
            CustomerField.BILLING_EMAIL to emailError,
        ),
        dirty = true,
    )

    private fun string(id: Int, vararg args: Any) =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    private val hasError = SemanticsMatcher.keyIsDefined(SemanticsProperties.Error)

    /**
     * Pinned to touch mode, as a person tapping the screen is. Outside it the platform hands focus back by itself
     * after a clear, and a refusal then shows two lose-and-regain cycles (a known gap, G16).
     */
    @Before
    fun touchMode() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
    }

    /** Whether the form as a whole held focus, each time that changed: a field that lost and regained it shows as false, true. */
    private val formFocus = mutableListOf<Boolean>()

    private fun show(initial: CustomerFormUiState): (CustomerFormUiState) -> Unit {
        var state by mutableStateOf(initial)
        composeRule.setContent {
            EasyFactTheme {
                Box(Modifier.onFocusChanged { formFocus += it.hasFocus }) {
                    CustomerFormScreen(state = state, actions = CustomerFormActions.None)
                }
            }
        }
        return { next ->
            state = next
            composeRule.waitForIdle()
        }
    }

    /** What a refused save does to the state: the faults arrive together with one more refusal counted. */
    private fun CustomerFormUiState.refused(errors: Map<CustomerField, CustomerFieldError> = this.errors) =
        copy(errors = errors, failedSaves = failedSaves + 1)

    @Test
    fun aRefusedSaveFocusesTheFirstInvalidFieldInVisualOrder() {
        val update = show(CustomerFormUiState(dirty = true))

        update(invalid.refused())

        composeRule.onNodeWithTag(CustomerFormTags.NUMBER).assertIsFocused()
        composeRule.onNodeWithTag(CustomerFormTags.NAME).assertIsNotFocused()
    }

    @Test
    fun theFirstInvalidFieldIsTheFirstOnlyInVisualOrderNotInMapOrder() {
        val update = show(CustomerFormUiState(dirty = true))

        update(
            CustomerFormUiState(
                errors = mapOf(CustomerField.NOTES to CustomerFieldError.Required(CustomerField.NOTES), CustomerField.BILLING_EMAIL to emailError),
                failedSaves = 1,
            ),
        )

        composeRule.onNodeWithTag(CustomerFormTags.EMAIL).assertIsFocused()
    }

    @Test
    fun aDuplicateIdentificationFocusesTheNumber() {
        val update = show(CustomerFormUiState(dirty = true))

        update(CustomerFormUiState(duplicate = CustomerSaveError.DuplicateIdentification(archived = false), failedSaves = 1))

        composeRule.onNodeWithTag(CustomerFormTags.NUMBER).assertIsFocused()
    }

    @Test
    fun theFocusedFieldCarriesItsOwnMessageAsErrorSemantics() {
        val update = show(CustomerFormUiState(dirty = true))

        update(invalid.refused())

        val message = string(R.string.customer_form_error_name_required)
        composeRule.onNodeWithTag(CustomerFormTags.NUMBER).assert(
            SemanticsMatcher("error text is the number's own message") {
                it.config.getOrNull(SemanticsProperties.Error) == string(R.string.customer_form_error_ruc_invalid)
            },
        )
        composeRule.onNodeWithTag(CustomerFormTags.NAME).assert(
            SemanticsMatcher("error text is the field's own message, not the generic one") {
                it.config.getOrNull(SemanticsProperties.Error) == message
            },
        )
    }

    @Test
    fun aSecondRefusedSaveMovesFocusBackToTheFirstInvalidField() {
        val update = show(CustomerFormUiState(dirty = true))
        update(invalid.refused())
        composeRule.onNodeWithTag(CustomerFormTags.NUMBER).assertIsFocused()

        // The user taps another field, then presses Save again with the same faults.
        composeRule.onNodeWithTag(CustomerFormTags.EMAIL).performClick()
        composeRule.onNodeWithTag(CustomerFormTags.EMAIL).assertIsFocused()
        update(invalid.refused().refused())

        composeRule.onNodeWithTag(CustomerFormTags.NUMBER).assertIsFocused()
    }

    @Test
    fun aSecondRefusedSaveWhileTheFirstInvalidFieldStillHoldsFocusLosesAndRegainsItSoTheFocusEventFires() {
        val update = show(CustomerFormUiState(dirty = true))
        update(invalid.refused())
        formFocus.clear()

        update(invalid.refused().refused())

        composeRule.onNodeWithTag(CustomerFormTags.NUMBER).assertIsFocused()
        // A node that keeps focus fires no event and TalkBack stays silent; it must have lost it and got it back.
        assertEquals(listOf(false, true), formFocus)
    }

    @Test
    fun focusMovesFromAnotherFieldWithoutTheFormEverLosingFocusSoTheKeyboardStaysUp() {
        val update = show(CustomerFormUiState(dirty = true))
        composeRule.onNodeWithTag(CustomerFormTags.ADDRESS).performClick()
        composeRule.onNodeWithTag(CustomerFormTags.ADDRESS).assertIsFocused()
        formFocus.clear()

        update(invalid.refused())

        composeRule.onNodeWithTag(CustomerFormTags.NUMBER).assertIsFocused()
        assertFalse("the form must not drop focus in between: the keyboard would close and reopen", false in formFocus)
    }

    @Test
    fun restoringTheScreenKeepsFocusStillAndTheNextRefusedSaveMovesItAgain() {
        val tester = StateRestorationTester(composeRule)
        var state by mutableStateOf(CustomerFormUiState(dirty = true))
        tester.setContent {
            EasyFactTheme { CustomerFormScreen(state = state, actions = CustomerFormActions.None) }
        }
        state = invalid.refused()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(CustomerFormTags.NUMBER).assertIsFocused()

        tester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        // The refusal the restored screen starts with is history: it must not pull focus.
        composeRule.onNodeWithTag(CustomerFormTags.NUMBER).assertIsNotFocused()
        state = state.refused()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(CustomerFormTags.NUMBER).assertIsFocused()
    }

    @Test
    fun aBuiltInCustomerWithAnEmailFaultFocusesTheEmail() {
        val builtIn = CustomerFormUiState(
            idType = CustomerIdType.CONSUMIDOR_FINAL,
            identification = "9".repeat(13),
            legalName = "CONSUMIDOR FINAL",
            builtIn = true,
        )
        val update = show(builtIn)

        update(builtIn.copy(errors = mapOf(CustomerField.BILLING_EMAIL to CustomerFieldError.Required(CustomerField.BILLING_EMAIL)), failedSaves = 1))

        composeRule.onNodeWithTag(CustomerFormTags.EMAIL).assertIsFocused()
    }

    @Test
    fun theOptionalFieldsAreVisitedInScreenOrderAddressPhoneNotes() {
        val update = show(CustomerFormUiState(dirty = true))
        val all = mapOf(
            CustomerField.ADDRESS to CustomerFieldError.Required(CustomerField.ADDRESS),
            CustomerField.PHONE to CustomerFieldError.Required(CustomerField.PHONE),
            CustomerField.NOTES to CustomerFieldError.Required(CustomerField.NOTES),
        )

        update(CustomerFormUiState(errors = all, failedSaves = 1))
        composeRule.onNodeWithTag(CustomerFormTags.ADDRESS).assertIsFocused()

        update(CustomerFormUiState(errors = all - CustomerField.ADDRESS, failedSaves = 2))
        composeRule.onNodeWithTag(CustomerFormTags.PHONE).assertIsFocused()

        update(CustomerFormUiState(errors = all - CustomerField.ADDRESS - CustomerField.PHONE, failedSaves = 3))
        composeRule.onNodeWithTag(CustomerFormTags.NOTES).assertIsFocused()
    }

    @Test
    fun aFormThatOpensWithRefusalsAlreadyCountedDoesNotStealFocus() {
        composeRule.setContent {
            EasyFactTheme { CustomerFormScreen(state = invalid.copy(failedSaves = 2), actions = CustomerFormActions.None) }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(CustomerFormTags.NUMBER).assertIsNotFocused()
    }

    private val tooMany = CustomerValidator.MAX_EXTRA_EMAILS + 1

    private fun extraEmailsState() = CustomerFormUiState(
        identification = "9999999999001",
        legalName = "Test Customer S.A.",
        billingEmail = "customer@example.com",
        extraEmails = List(tooMany) { "billing$it@example.com" },
    )

    @Test
    fun anEarlierExtraEmailRowFaultWinsOverTheListFaultOnTheLastRow() {
        val update = show(extraEmailsState())

        update(
            extraEmailsState().copy(
                errors = mapOf(CustomerField.EXTRA_EMAIL to CustomerFieldError.TooManyExtraEmails(CustomerValidator.MAX_EXTRA_EMAILS)),
                extraEmailErrors = mapOf(0 to CustomerFieldError.Email(CustomerField.EXTRA_EMAIL, 0, EmailVerdict.Malformed)),
                failedSaves = 1,
            ),
        )

        composeRule.onNodeWithTag(CustomerFormTags.extra(0)).assertIsFocused()
    }

    // The form stops offering "add" at the maximum, so the list-wide fault cannot normally appear; the last-field
    // placement is defensive, and this pins it.
    @Test
    fun theTooManyExtraEmailsErrorIsTheErrorOfTheLastExtraEmailField() {
        val update = show(extraEmailsState())

        update(
            extraEmailsState().copy(
                errors = mapOf(CustomerField.EXTRA_EMAIL to CustomerFieldError.TooManyExtraEmails(CustomerValidator.MAX_EXTRA_EMAILS)),
                failedSaves = 1,
            ),
        )

        val message = string(R.string.customer_form_error_too_many_extra_emails, CustomerValidator.MAX_EXTRA_EMAILS)
        val last = composeRule.onNodeWithTag(CustomerFormTags.extra(tooMany - 1))
        last.assert(
            SemanticsMatcher("the field's error contains the aggregate message") {
                it.config.getOrNull(SemanticsProperties.Error).orEmpty().contains(message)
            },
        )
        last.assertIsFocused()
        assertTrue(
            "earlier extra emails are not marked",
            composeRule.onNodeWithTag(CustomerFormTags.extra(0)).fetchSemanticsNode().config
                .getOrNull(SemanticsProperties.Error) == null,
        )
    }
}
