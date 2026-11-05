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

import com.neoterux.easyfact.feature.invoicing.domain.CommitInvoice
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.util.Optional
import javax.inject.Inject
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * The production-shaped graph has no commit implementation (D-12, T-05-07): the optional binding is empty, so
 * **Emitir factura** stays disabled until Phase 6 binds a real one. Nothing here installs a binding.
 */
@HiltAndroidTest
class CommitBindingAbsentTest {

    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Inject
    lateinit var commit: Optional<CommitInvoice>

    @Before
    fun inject() {
        hiltRule.inject()
    }

    @Test
    fun theOptionalCommitBindingIsEmpty() {
        assertFalse("a commit implementation is bound in the production-shaped graph", commit.isPresent)
    }
}
