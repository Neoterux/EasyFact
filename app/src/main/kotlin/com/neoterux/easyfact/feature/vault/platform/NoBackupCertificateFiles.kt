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

package com.neoterux.easyfact.feature.vault.platform

import com.neoterux.easyfact.feature.vault.domain.CertificateFiles
import java.io.File

/** The certificate directory on the device's no-backup storage. Placeholder: stores nothing yet. */
class NoBackupCertificateFiles(private val directory: File) : CertificateFiles {

    override fun writeAtomically(name: String, bytes: ByteArray): Boolean = false

    override fun read(name: String): ByteArray? = null

    override fun delete(name: String) = Unit

    override fun list(): Set<String> = emptySet()
}
