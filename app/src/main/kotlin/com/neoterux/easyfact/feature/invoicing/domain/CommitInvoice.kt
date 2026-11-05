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

package com.neoterux.easyfact.feature.invoicing.domain

import com.neoterux.easyfact.invoicing.result.Outcome

/** The identity of a draft invoice: the id of its invoice row. */
@JvmInline
value class DraftId(val value: Long)

/** What a successful commit hands back. Phase 6 may add variants. */
sealed interface CommitOutcome {

    /** The draft was frozen and handed to the issuing pipeline as document [documentId]. */
    data class Committed(val documentId: Long) : CommitOutcome
}

/**
 * Why a commit did not happen. The screen maps this with an exhaustive `when` and no `else` branch, so a variant
 * added in Phase 6 cannot reach the user unhandled. Phase 6 may add variants here.
 */
sealed interface CommitError {

    /** Readiness has a hard block (D-07): the issuer, certificate or sequence is not set up. */
    data object NotReady : CommitError

    /** No draft exists with the given identity. */
    data object DraftNotFound : CommitError

    /** A quantity or the total is still empty. */
    data object DraftIncomplete : CommitError

    /** The total exceeds the cap the core guard enforces for a final consumer (CUST-08). */
    data object ConsumidorFinalCapExceeded : CommitError

    /** The core mapper refused the resolved draft. */
    data object MappingFailed : CommitError
}

/**
 * The headless "commit this reviewed draft" contract between Phase 5 and Phase 6 (D-12).
 *
 * Phase 5 defines it and shows **Emitir factura** disabled; Phase 6 implements it with exactly one binding. The
 * input is only the draft's identity: the implementation re-resolves the draft and freezes its snapshot at commit
 * time (D-10), so the screen cannot hand over stale figures. No UI is needed to call it.
 */
fun interface CommitInvoice {
    suspend fun commit(draft: DraftId): Outcome<CommitOutcome, CommitError>
}
