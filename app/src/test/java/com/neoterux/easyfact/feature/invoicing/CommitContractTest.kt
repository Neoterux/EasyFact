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

package com.neoterux.easyfact.feature.invoicing

import com.neoterux.easyfact.feature.invoicing.domain.CommitError
import com.neoterux.easyfact.feature.invoicing.domain.CommitInvoice
import com.neoterux.easyfact.feature.invoicing.domain.CommitOutcome
import com.neoterux.easyfact.feature.invoicing.domain.DraftId
import com.neoterux.easyfact.invoicing.result.Outcome
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** The commit contract's shape: the identity round trip, and a compile-time exhaustive error mapping. */
class CommitContractTest {

    @Test
    fun aDraftIdentityRoundTripsThroughACommit() = runTest {
        val commit = CommitInvoice { draft -> Outcome.Ok(CommitOutcome.Committed(draft.value)) }

        assertEquals(Outcome.Ok(CommitOutcome.Committed(42L)), commit.commit(DraftId(42L)))
    }

    @Test
    fun aDraftIdWrapsItsRowId() {
        assertEquals(7L, DraftId(7L).value)
    }

    @Test
    fun everyErrorVariantIsMappedByAnExhaustiveWhen() {
        val variants = listOf(
            CommitError.NotReady,
            CommitError.DraftNotFound,
            CommitError.DraftIncomplete,
            CommitError.ConsumidorFinalCapExceeded,
            CommitError.MappingFailed,
        )

        // No else branch: a variant added without a mapping here fails to compile.
        val labels = variants.map { error ->
            when (error) {
                CommitError.NotReady -> "not-ready"
                CommitError.DraftNotFound -> "not-found"
                CommitError.DraftIncomplete -> "incomplete"
                CommitError.ConsumidorFinalCapExceeded -> "cap"
                CommitError.MappingFailed -> "mapping"
            }
        }

        assertEquals(variants.size, labels.toSet().size)
    }

    @Test
    fun anErrorTravelsThroughTheOutcome() = runTest {
        val commit = CommitInvoice { Outcome.Err(CommitError.DraftNotFound) }

        assertEquals(Outcome.Err(CommitError.DraftNotFound), commit.commit(DraftId(1L)))
    }
}
