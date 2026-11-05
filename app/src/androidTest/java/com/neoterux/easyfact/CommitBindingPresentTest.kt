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

import com.neoterux.easyfact.feature.invoicing.domain.CommitError
import com.neoterux.easyfact.feature.invoicing.domain.CommitInvoice
import com.neoterux.easyfact.feature.invoicing.domain.DraftId
import com.neoterux.easyfact.invoicing.result.Outcome
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.components.SingletonComponent
import java.util.Optional
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * The optional binding becomes present when a module supplies one (D-12). The supplying module is nested in this
 * class, so Hilt installs it for this test alone; a global test-install module would bind a fake into every device
 * test, which is what D-12 forbids.
 */
@HiltAndroidTest
class CommitBindingPresentTest {

    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Inject
    lateinit var commit: Optional<CommitInvoice>

    @Before
    fun inject() {
        hiltRule.inject()
    }

    @Test
    fun theOptionalCommitBindingIsPresentAndAnswersThroughTheContract() {
        assertTrue("the test-local binding was not picked up", commit.isPresent)

        val outcome = runBlocking { commit.get().commit(DraftId(1L)) }

        assertEquals(Outcome.Err(CommitError.NotReady), outcome)
    }

    /** Test-local: installed only for [CommitBindingPresentTest]. */
    @Module
    @InstallIn(SingletonComponent::class)
    object NotReadyCommitModule {

        @Provides
        fun commitInvoice(): CommitInvoice = CommitInvoice { Outcome.Err(CommitError.NotReady) }
    }
}
