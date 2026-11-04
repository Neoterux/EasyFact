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

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.neoterux.easyfact.core.ui.EasyFactTheme
import com.neoterux.easyfact.feature.certificate.ui.AccessMessage
import com.neoterux.easyfact.feature.certificate.ui.CertificateActions
import com.neoterux.easyfact.feature.certificate.ui.CertificateOverview
import com.neoterux.easyfact.feature.certificate.ui.CertificateScreen
import com.neoterux.easyfact.feature.certificate.ui.CertificateTags
import com.neoterux.easyfact.feature.certificate.ui.CertificateUiState
import com.neoterux.easyfact.feature.certificate.ui.EntryOption
import com.neoterux.easyfact.feature.certificate.ui.FlowPurpose
import com.neoterux.easyfact.feature.certificate.ui.ImportStep
import com.neoterux.easyfact.feature.certificate.ui.SecretEntryTags
import com.neoterux.easyfact.feature.vault.domain.ProtectionMode
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * The certificate screen as a component, with hand-built states: the blocking and reminder notices, the entry
 * choice (holder and date, never the entry's own name), the password step's show toggle, the stock touch target of
 * the access check, and the two dialogs. No skips: a measurement that cannot be taken is a visible failure. It runs
 * in the plan 04-15 device matrix.
 */
class CertificateScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val overview = CertificateOverview(
        holderName = "Test Holder",
        notAfter = Instant.parse("2030-01-15T12:00:00Z"),
        daysLeft = 400,
        reminderTier = null,
        expired = false,
        notYetValid = false,
        mode = ProtectionMode.DEVICE_CREDENTIAL,
        needsReentry = false,
    )

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun text(id: Int, vararg args: Any): String = context.getString(id, *args)

    private fun show(state: CertificateUiState, actions: CertificateActions = CertificateActions.None) {
        composeRule.setContent { EasyFactTheme { CertificateScreen(state = state, actions = actions) } }
    }

    @Test
    fun anExpiredCertificateShowsTheBlockingExplanationWithItsDate() {
        show(
            CertificateUiState(
                loaded = true,
                overview = overview.copy(daysLeft = null, expired = true, notAfter = Instant.parse("2026-01-15T12:00:00Z")),
            ),
        )

        composeRule.onNodeWithText("No podrá emitir facturas hasta que importe uno vigente.", substring = true).assertIsDisplayed()
        // The last day is named twice on purpose: in the overview and in the blocking explanation.
        composeRule.onAllNodesWithText("15 de enero de 2026", substring = true).assertCountEquals(2)
        composeRule.onAllNodesWithText("15 de enero de 2026", substring = true).onFirst().assertIsDisplayed()
    }

    @Test
    fun aCertificateFortyFiveDaysFromExpiryShowsTheSixtyDayReminder() {
        show(CertificateUiState(loaded = true, overview = overview.copy(daysLeft = 45, reminderTier = 60)))

        val reminder = context.resources.getQuantityString(R.plurals.certificate_notice_expiring, 45, 45)
        composeRule.onNodeWithText(reminder).assertIsDisplayed()
    }

    @Test
    fun theEntryChoiceListsHolderNamesAndDatesAndNoEntryNames() {
        val options = listOf(
            EntryOption(0, "Test Holder One", Instant.parse("2030-01-15T12:00:00Z")),
            EntryOption(1, "Test Holder Two", Instant.parse("2028-06-30T12:00:00Z")),
        )
        show(CertificateUiState(loaded = true, import = ImportStep.ChooseEntry(options)))

        composeRule.onNodeWithText("Test Holder One").assertIsDisplayed()
        composeRule.onNodeWithText("Test Holder Two").assertIsDisplayed()
        composeRule.onAllNodesWithText("Vence el", substring = true).assertCountEquals(2)
        composeRule.onAllNodesWithText("alias", substring = true, ignoreCase = true).assertCountEquals(0)
    }

    @Test
    fun thePasswordStepHasAShowToggle() {
        show(CertificateUiState(loaded = true, import = ImportStep.EnterPassword))

        // The visible word sits inside a node whose own semantics are cleared (so a screen reader reads one description,
        // "Mostrar contraseña"), which makes the word reachable only in the unmerged tree. The tap goes where the user's does.
        composeRule.onNodeWithContentDescription(text(R.string.secret_show_password_description)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.secret_show), useUnmergedTree = true).assertIsDisplayed().performClick()

        composeRule.onNodeWithText(text(R.string.secret_hide), useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(text(R.string.secret_hide_password_description)).assertIsDisplayed()
    }

    @Test
    fun theAccessCheckButtonHasTheStockTouchTargetAndReportsTheTap() {
        var taps = 0

        show(CertificateUiState(loaded = true, overview = overview), CertificateActions.None.with(onCheckAccess = { taps += 1 }))

        composeRule.onNodeWithTag(CertificateTags.CHECK_ACCESS).assertIsDisplayed().assertTouchHeightIsEqualTo(48.dp).performClick()
        assertEquals(1, taps)
    }

    @Test
    fun whileCheckingTheAccessButtonIsOffAndSaysSo() {
        show(CertificateUiState(loaded = true, overview = overview, checking = true))

        composeRule.onNodeWithTag(CertificateTags.CHECK_ACCESS).assertIsNotEnabled()
        composeRule.onNodeWithText(text(R.string.certificate_check_busy)).assertIsDisplayed()
    }

    @Test
    fun theResultOfTheCheckIsShownInlineBesideTheButton() {
        show(CertificateUiState(loaded = true, overview = overview, access = AccessMessage.Success()))

        composeRule.onNodeWithTag(CertificateTags.ACCESS_RESULT).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.certificate_check_ok)).assertIsDisplayed()
    }

    @Test
    fun aCertificateThatNeedsThePasswordPutsTheReentryInThePrimarySlot() {
        var taps = 0

        show(
            CertificateUiState(loaded = true, overview = overview.copy(mode = null, needsReentry = true)),
            CertificateActions.None.with(onReenter = { taps += 1 }),
        )

        composeRule.onNodeWithTag(CertificateTags.CHECK_ACCESS).assertDoesNotExist()
        composeRule.onNodeWithTag(CertificateTags.REENTER).assertIsDisplayed().performClick()
        assertEquals(1, taps)
    }

    @Test
    fun theRemoveConfirmationSaysWhatStaysAndOffersBothActions() {
        var kept = 0
        var removed = 0

        show(
            CertificateUiState(loaded = true, overview = overview, confirmingRemove = true),
            CertificateActions.None.with(onCancelRemove = { kept += 1 }, onConfirmRemove = { removed += 1 }),
        )

        composeRule.onNodeWithText(text(R.string.certificate_remove_title)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.certificate_remove_body)).assertIsDisplayed()
        composeRule.onNodeWithTag(CertificateTags.REMOVE_KEEP).performClick()
        assertEquals(1, kept)
        composeRule.onNodeWithTag(CertificateTags.REMOVE_CONFIRM).performClick()
        assertEquals(1, removed)
    }

    @Test
    fun theSecretEntryDialogKeepsItsConfirmOffUntilSomethingIsTypedAndShowsTheError() {
        val submitted = mutableListOf<String>()

        show(
            CertificateUiState(
                loaded = true,
                overview = overview.copy(mode = ProtectionMode.APP_PIN),
                secretRequest = ProtectionMode.APP_PIN,
                secretError = AccessMessage.WrongPin(3),
            ),
            CertificateActions.None.with(onSecretSubmit = { chars -> submitted.add(String(chars)) }),
        )

        composeRule.onNodeWithText(text(R.string.secret_entry_title_pin)).assertIsDisplayed()
        val left = context.resources.getQuantityString(R.plurals.certificate_error_pin_wrong_left, 3, 3)
        composeRule.onNodeWithText(left).assertIsDisplayed()
        composeRule.onNodeWithTag(SecretEntryTags.CONFIRM).assertIsNotEnabled()

        composeRule.onNodeWithTag(SecretEntryTags.FIELD).performTextInput("123456")

        composeRule.onNodeWithTag(SecretEntryTags.CONFIRM).assertIsEnabled().performClick()
        assertEquals(listOf("123456"), submitted)
    }

    @Test
    fun renewingSaysTheNewCertificateReplacesTheCurrentOne() {
        show(CertificateUiState(loaded = true, import = ImportStep.PickFile, purpose = FlowPurpose.RENEW))

        composeRule.onNodeWithText(text(R.string.import_renew_note)).assertIsDisplayed()
    }
}

/** A copy of these actions with some handlers replaced, so a test names only what it observes. */
private fun CertificateActions.with(
    onCheckAccess: (() -> Unit)? = null,
    onSecretSubmit: ((CharArray) -> Unit)? = null,
    onReenter: (() -> Unit)? = null,
    onConfirmRemove: (() -> Unit)? = null,
    onCancelRemove: (() -> Unit)? = null,
): CertificateActions = CertificateActions(
    onBack = onBack,
    onImport = onImport,
    import = import,
    onCheckAccess = onCheckAccess ?: this.onCheckAccess,
    onSecretSubmit = onSecretSubmit ?: this.onSecretSubmit,
    onSecretCancel = onSecretCancel,
    onRenew = onRenew,
    onReenter = onReenter ?: this.onReenter,
    onUpgrade = onUpgrade,
    onRemove = onRemove,
    onConfirmRemove = onConfirmRemove ?: this.onConfirmRemove,
    onCancelRemove = onCancelRemove ?: this.onCancelRemove,
)
