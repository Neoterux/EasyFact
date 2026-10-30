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

package com.neoterux.easyfact.feature.certificate.domain

import com.neoterux.easyfact.invoicing.result.Outcome

/** Why the file the user picked could not be read as a candidate certificate. */
enum class ImportReadError {
    /** The file is larger than a certificate store can be (more than 1 MiB). It was not read in full. */
    TOO_LARGE,

    /** The file could not be opened or read. */
    UNREADABLE,
}

/**
 * Reads the file the user picked with the system file picker (SETUP-05, T-04-31). The platform side opens a content
 * address; a test supplies the bytes directly. No variant of the result carries the address or the file name,
 * because either may identify the user.
 */
fun interface ImportSource {

    /** The bytes behind [uri], or why they cannot be read. At most 1 MiB plus one byte is ever read. */
    suspend fun read(uri: String): Outcome<ByteArray, ImportReadError>
}
