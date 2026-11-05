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

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import com.neoterux.easyfact.data.repository.IssuerRepository
import com.neoterux.easyfact.invoicing.mapping.RimpeLegend
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.invoicing.setup.IssuerForm
import com.neoterux.easyfact.shared.environment.TEST_ENVIRONMENT_BAND_TAG
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * SETUP-12 and D-26 in the real app: the test-environment band is displayed, and is the topmost content, on the
 * three tabs (Facturas, Clientes, Plantillas), on the hub ("Configuración", opened from the settings action), the
 * issuer form, the certificate screen, the sequentials screen and the environment screen.
 *
 * "Topmost" is measured, not assumed: no other node of the screen starts higher than the band. The band is drawn
 * once by the navigation shell, so this would catch a screen that drew over it or a shell that moved it.
 *
 * The real activity runs on the Hilt test graph, where the clock source and the database are replaced
 * ([FakeNetworkModule], [FakeDatabaseModule]): nothing leaves the device and no installed data is touched. A valid
 * synthetic issuer is saved first, because with none the numbering row opens the issuer form instead of the
 * sequentials screen. No skips: a measurement that cannot be taken is a visible failure.
 */
@HiltAndroidTest
class BandOnEveryScreenDeviceTest {

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Inject
    lateinit var issuers: IssuerRepository

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun saveASyntheticIssuer() {
        hiltRule.inject()
        val form = IssuerForm(
            ruc = syntheticPrivateRuc(),
            legalName = "Test Emisor S.A.",
            tradeName = null,
            headOfficeAddress = "Av. Siempre Viva 123",
            establishment = "001",
            emissionPoint = "001",
            accountingRequired = false,
            specialTaxpayerNumber = null,
            rimpeLegend = RimpeLegend.NONE,
            withholdingAgentNumber = null,
        )
        val saved = runBlocking { issuers.save(form) }
        assertTrue("the synthetic issuer was refused: ${(saved as? Outcome.Err)?.error}", saved is Outcome.Ok)
    }

    @Test
    fun theBandIsTheTopmostContentOnTheTabsTheHubAndEveryScreenItOpens() {
        val hubTitle = context.getString(R.string.setup_hub_title)
        val worklistTitle = context.getString(R.string.worklist_title)
        // The app opens on the worklist; the hub is one tap away through the settings action.
        waitForText(worklistTitle)
        assertBandIsTopmost("facturas")
        composeRule.onNodeWithContentDescription(context.getString(R.string.shared_settings)).performClick()
        waitForHub(hubTitle)
        // With an issuer saved the numbering row reads "not configured" and opens the sequentials screen.
        waitForText(context.getString(R.string.sequentials_status_not_configured))
        assertBandIsTopmost("hub")

        for ((screen, rowTitle) in listOf(
            "issuer form" to R.string.setup_row_issuer,
            "certificate screen" to R.string.setup_row_certificate,
            "sequentials screen" to R.string.setup_row_sequentials,
            "environment screen" to R.string.setup_row_environment,
        )) {
            composeRule.onNodeWithText(context.getString(rowTitle)).performScrollTo().performClick()
            composeRule.waitUntil(WAIT_MILLIS) { composeRule.onAllNodesWithText(hubTitle).fetchSemanticsNodes().isEmpty() }
            composeRule.waitForIdle()
            assertBandIsTopmost(screen)

            Espresso.pressBack()
            waitForHub(hubTitle)
        }

        // Back from the hub returns to the tab it was opened from, then the other two tabs are visited.
        Espresso.pressBack()
        waitForText(worklistTitle)
        for ((screen, tab, title) in listOf(
            Triple("clientes", R.string.shared_tab_customers, R.string.customers_title),
            Triple("plantillas", R.string.shared_tab_templates, R.string.templates_title),
        )) {
            composeRule.onNodeWithText(context.getString(tab)).performClick()
            // The tab's label and the screen's bar title read the same, so the title is waited for twice over.
            composeRule.waitUntil(WAIT_MILLIS) {
                composeRule.onAllNodesWithText(context.getString(title)).fetchSemanticsNodes().size >= 2
            }
            composeRule.waitForIdle()
            assertBandIsTopmost(screen)
        }
    }

    private fun waitForHub(hubTitle: String) = waitForText(hubTitle)

    private fun waitForText(text: String) {
        composeRule.waitUntil(WAIT_MILLIS) { composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    /** The band is displayed and no other placed node of the screen, outside the band and the nodes that contain it, starts above it. */
    private fun assertBandIsTopmost(screen: String) {
        composeRule.waitUntil(WAIT_MILLIS) {
            composeRule.onAllNodesWithTag(TEST_ENVIRONMENT_BAND_TAG).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(TEST_ENVIRONMENT_BAND_TAG).assertIsDisplayed()

        val band = composeRule.onNodeWithTag(TEST_ENVIRONMENT_BAND_TAG, useUnmergedTree = true).fetchSemanticsNode()
        val bandTop = band.boundsInWindow.top
        // The band's own nodes and its ancestors (the shell column and surface contain the band, so they start at or above it).
        val inBand = HashSet<Int>().also { collect(band, it) }
        generateSequence(band.parent) { it.parent }.forEach { inBand += it.id }
        val root = composeRule.onRoot(useUnmergedTree = true).fetchSemanticsNode()

        val above = ArrayList<String>()
        var others = 0
        fun visit(node: SemanticsNode) {
            val bounds = node.boundsInWindow
            val real = node.id != root.id && node.id !in inBand && node.layoutInfo.isPlaced &&
                bounds.width > 0f && bounds.height > 0f
            if (real) {
                others++
                if (bounds.top < bandTop) above += "node ${node.id} top=${bounds.top}"
            }
            node.children.forEach(::visit)
        }
        visit(root)

        assertTrue("$screen: no other content was found to compare the band with", others > 0)
        assertTrue("$screen: content starts above the band (band top=$bandTop): ${above.take(5)}", above.isEmpty())
    }

    private fun collect(node: SemanticsNode, into: MutableSet<Int>) {
        into += node.id
        node.children.forEach { collect(it, into) }
    }

    /**
     * A structurally valid private-company RUC built at run time (third digit 9, modulus-11 check digit at the tenth
     * position, establishment 001), so no identification-number-shaped literal is tracked. It is not a real number.
     */
    private fun syntheticPrivateRuc(): String {
        val weights = intArrayOf(4, 3, 2, 7, 6, 5, 4, 3, 2)
        for (body in 0 until 1_000_000) {
            val firstNine = "09" + "9" + body.toString().padStart(6, '0')
            val sum = firstNine.indices.sumOf { (firstNine[it] - '0') * weights[it] }
            val check = (MODULUS - sum % MODULUS) % MODULUS
            if (check < 10) return firstNine + check + "001"
        }
        error("no body gave a usable check digit")
    }

    private companion object {
        const val WAIT_MILLIS = 15_000L
        const val MODULUS = 11
    }
}
