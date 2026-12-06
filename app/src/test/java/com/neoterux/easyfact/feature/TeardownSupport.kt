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

package com.neoterux.easyfact.feature

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** How long a teardown waits for a cancelled state holder to finish before failing instead of hanging. */
const val TEARDOWN_TIMEOUT_MS = 10_000L

/**
 * Cancels and then JOINS every state holder's scope. Call it before the database closes and before Main is reset:
 * a state holder collecting a Room flow finishes its producer on a worker thread and resumes its parent on Main, and
 * resetting Main first leaves that completion to throw into whichever test class runs next, reported there as
 * `UncaughtExceptionsBeforeTest`. A scope that never finishes (a pending test-dispatcher job) fails the teardown
 * after [TEARDOWN_TIMEOUT_MS] rather than hanging the run.
 */
fun joinViewModelScopes(viewModels: Iterable<ViewModel?>) = runBlocking {
    withTimeout(TEARDOWN_TIMEOUT_MS) {
        viewModels.forEach { it?.viewModelScope?.coroutineContext?.get(Job)?.cancelAndJoin() }
    }
}
