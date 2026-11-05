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

package com.neoterux.easyfact.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack

/** The root destination of [tab], the one its stack starts with and the one system back returns to. */
internal fun TopLevelTab.root(): NavKey = when (this) {
    TopLevelTab.INVOICES -> WorklistKey
    TopLevelTab.CUSTOMERS -> CustomersKey
    TopLevelTab.TEMPLATES -> TemplatesKey
}

/**
 * One back stack per [TopLevelTab] and the tab that is selected (05-UI-SPEC Navigation).
 *
 * Selecting a tab shows that tab's own stack as it was left, so a customer opened under Clientes is still open when
 * the user comes back to it. Back follows the usual rule for a bottom bar: it pops the selected tab's stack, from the
 * root of Clientes or Plantillas it goes to Facturas, and from the root of Facturas it reports that nothing is left
 * so the caller can leave the app.
 *
 * The class is plain Kotlin over lists, so the rules are tested without a composition; [rememberTopLevelBackStacks]
 * supplies stacks that survive a configuration change and the process being recreated.
 */
class TopLevelBackStacks internal constructor(
    private val stacks: Map<TopLevelTab, MutableList<NavKey>>,
    private val selectedState: MutableState<TopLevelTab>,
) {

    /** A holder with each tab on its root, Facturas selected and nothing saved (for tests). */
    constructor() : this(
        TopLevelTab.entries.associateWith { mutableStateListOf(it.root()) },
        mutableStateOf(TopLevelTab.INVOICES),
    )

    /** The selected tab. */
    var selected: TopLevelTab
        get() = selectedState.value
        private set(value) {
            selectedState.value = value
        }

    /** Shows [tab] with the stack it had; selecting the selected tab changes nothing. */
    fun select(tab: TopLevelTab) {
        selected = tab
    }

    /** Opens [key] on top of the selected tab's stack. */
    fun push(key: NavKey) {
        stacks.getValue(selected).add(key)
    }

    /**
     * Opens [key] unless it is already on top of the selected tab's stack, so a fast double tap, which can send the
     * same event twice, leaves one copy of the screen.
     */
    fun pushSingleTop(key: NavKey) {
        if (stacks.getValue(selected).last() != key) push(key)
    }

    /** Swaps the destination on top of the selected tab's stack for [key], so the one it replaces is not kept under it. */
    fun replaceTop(key: NavKey) {
        val stack = stacks.getValue(selected)
        stack[stack.lastIndex] = key
    }

    /**
     * Goes back one step: pops the selected tab's stack, or from the root of Clientes or Plantillas selects
     * Facturas. Returns `false` at the root of Facturas, where there is nothing left to go back to.
     */
    fun pop(): Boolean {
        val stack = stacks.getValue(selected)
        return when {
            stack.size > 1 -> {
                stack.removeAt(stack.lastIndex)
                true
            }
            selected != TopLevelTab.INVOICES -> {
                selected = TopLevelTab.INVOICES
                true
            }
            else -> false
        }
    }

    /**
     * What the navigation display shows, bottom first: Facturas' own stack when it is selected, otherwise Facturas'
     * root followed by the selected tab's stack, so back from a tab's root lands on Facturas.
     */
    fun visible(): List<NavKey> {
        val invoices = stacks.getValue(TopLevelTab.INVOICES)
        return if (selected == TopLevelTab.INVOICES) {
            invoices.toList()
        } else {
            listOf(invoices.first()) + stacks.getValue(selected)
        }
    }
}

/**
 * Remembers a [TopLevelBackStacks] whose three stacks and selected tab are saved across a configuration change and
 * the process being recreated. Keys carry ids only, so what is saved holds no personal data (T-05-54).
 */
@Composable
fun rememberTopLevelBackStacks(): TopLevelBackStacks {
    val invoices = rememberNavBackStack(TopLevelTab.INVOICES.root())
    val customers = rememberNavBackStack(TopLevelTab.CUSTOMERS.root())
    val templates = rememberNavBackStack(TopLevelTab.TEMPLATES.root())
    val selected = rememberSaveable { mutableStateOf(TopLevelTab.INVOICES) }
    return TopLevelBackStacks(
        stacks = mapOf(
            TopLevelTab.INVOICES to invoices,
            TopLevelTab.CUSTOMERS to customers,
            TopLevelTab.TEMPLATES to templates,
        ),
        selectedState = selected,
    )
}
