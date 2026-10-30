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

import com.neoterux.easyfact.invoicing.mapping.Environment
import java.net.URL

/**
 * The one address the device-clock check may contact (D-05, D-25).
 *
 * D-05: the clock is read from the `Date` header of the active environment's host. The host root answers
 * without a `Date` header (measured 2026-10-29); the web-service context path answers with one even on a
 * 404, so that path is the probe target.
 *
 * D-25: the production environment has no probe and no host string anywhere in shipping source until the
 * Phase 8 sign-off. That absence is the lock, not an omission: no build before then can reach the
 * production host, and a source-scan test and the release-dex host gate both keep it that way.
 */
object SriProbeHosts {

    /** The SRI test host's web-service context path. */
    const val TEST_PROBE_URL: String = "https://celcer.sri.gob.ec/comprobantes-electronicos-ws/"

    /** The probe address for [environment], or `null` when that environment must never be contacted. */
    fun probeUrl(environment: Environment): URL? = when (environment) {
        Environment.TEST -> URL(TEST_PROBE_URL)
        Environment.PRODUCTION -> null
    }
}
