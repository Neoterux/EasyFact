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

package com.neoterux.easyfact.data.remote

import com.neoterux.easyfact.core.di.IoDispatcher
import com.neoterux.easyfact.core.log.Logger
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher

/** Skeleton: answers the same failure for everything until the tracer is implemented. */
class HttpRucLookup @Inject constructor(
    @IoDispatcher private val io: CoroutineDispatcher,
    private val logger: Logger,
) : RucLookup {

    internal var endpoint: String = LOOKUP_ENDPOINT
    internal var connectTimeoutMs: Int = 5_000
    internal var readTimeoutMs: Int = 8_000

    override suspend fun lookup(ruc: String): LookupResult = LookupResult.Failed(LookupFailure.UNEXPECTED_BODY)

    companion object {
        const val LOOKUP_ENDPOINT =
            "https://srienlinea.sri.gob.ec/sri-catastro-sujeto-servicio-internet/rest/ConsolidadoContribuyente/obtenerPorNumerosRuc?&ruc="
    }
}
