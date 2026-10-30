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
package com.neoterux.easyfact.invoicing.certificate

import com.neoterux.easyfact.invoicing.identification.IdentificationValidator
import com.neoterux.easyfact.invoicing.identification.IdentificationVerdict
import java.security.cert.X509Certificate

/**
 * Finds the identification number a certificate carries, wherever it was put (decision D-13).
 *
 * Nothing authoritative says where an Ecuadorian certificate authority stores the RUC of its
 * holder (research assumption A1 and open question Q5; owner-run register item 23 collects real
 * layouts). So this does not look at a named field or a named extension of any authority. It reads
 * the string leaves of the subject name and of every extension value, through [Der.stringLeaves],
 * and takes every maximal run of ASCII digits from them. The extension OIDs are never named: a
 * layout this code had learned would silently stop matching the day an authority changed it.
 *
 * What counts as a RUC is strict, because the answer decides whether signing is allowed (T-04-07):
 *  - a run of exactly 13 digits that [IdentificationValidator] accepts as type `04`, or
 *  - a run of exactly 10 digits that it accepts as type `05` (a cedula), which stands for the RUC
 *    of that natural person, the cedula followed by `001`.
 *
 * A run of any other length is ignored, so thirteen digits inside a longer run (a serial number,
 * a timestamp) are not a candidate, and neither is a run whose check digit fails. There is no
 * partial match and no override.
 *
 * Nothing here holds or prints an identification: the result is a set of candidates and the caller
 * decides what to log.
 */
object RucInCertificate {

    private const val RUC_LENGTH = 13
    private const val CEDULA_LENGTH = 10
    private const val NATURAL_PERSON_SUFFIX = "001"

    /** Every RUC the certificate carries; empty when it carries none. */
    fun candidates(certificate: X509Certificate): Set<String> {
        val found = LinkedHashSet<String>()
        Der.stringLeaves(certificate.subjectX500Principal.encoded)?.forEach { collect(it, found) }
        val oids = certificate.criticalExtensionOIDs.orEmpty() + certificate.nonCriticalExtensionOIDs.orEmpty()
        for (oid in oids) {
            val value = certificate.getExtensionValue(oid) ?: continue
            Der.stringLeaves(value)?.forEach { collect(it, found) }
        }
        return found
    }

    /** `true` only when [issuerRuc] is one of [candidates]. A certificate with no candidate never matches. */
    fun matches(candidates: Set<String>, issuerRuc: String): Boolean = issuerRuc in candidates

    private fun collect(text: String, into: MutableSet<String>) {
        var start = -1
        for (index in 0..text.length) {
            val isDigit = index < text.length && text[index] in '0'..'9'
            if (isDigit) {
                if (start < 0) start = index
            } else if (start >= 0) {
                accept(text.substring(start, index), into)
                start = -1
            }
        }
    }

    private fun accept(run: String, into: MutableSet<String>) {
        when (run.length) {
            RUC_LENGTH ->
                if (IdentificationValidator.validate("04", run) == IdentificationVerdict.Valid) into.add(run)
            CEDULA_LENGTH ->
                if (IdentificationValidator.validate("05", run) == IdentificationVerdict.Valid) into.add(run + NATURAL_PERSON_SUFFIX)
        }
    }
}
