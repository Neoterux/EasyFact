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
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The certificate directory on the device's no-backup storage (D-19, AGENTS.md section 6.4).
 *
 * A write goes to `<name>.tmp`, is flushed to the disk with `fsync`, and is then renamed over `<name>` in one
 * atomic step, so a reader and a crash both see either the previous file or the complete new one, never a
 * truncated one. A crash before the rename leaves a `.tmp` file, which the vault's sweep removes.
 *
 * The directory is a constructor argument: the application binds it under the no-backup directory and a device
 * test binds a sub-directory of its own, so a test never touches a real install's certificate. Nothing here logs:
 * a file name carries only a generation number, and its bytes are key material.
 */
class NoBackupCertificateFiles(private val directory: File) : CertificateFiles {

    override fun writeAtomically(name: String, bytes: ByteArray): Boolean {
        if (!isPlainName(name)) return false
        val target = File(directory, name)
        val temporary = File(directory, name + TEMPORARY_SUFFIX)
        return try {
            if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) return false
            FileOutputStream(temporary).use { out ->
                out.write(bytes)
                out.flush()
                out.fd.sync()
            }
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            true
        } catch (_: IOException) {
            temporary.delete()
            false
        }
    }

    override fun read(name: String): ByteArray? {
        if (!isPlainName(name)) return null
        val file = File(directory, name)
        return try {
            if (file.isFile) file.readBytes() else null
        } catch (_: IOException) {
            null
        }
    }

    override fun delete(name: String) {
        if (!isPlainName(name)) return
        File(directory, name).delete()
    }

    override fun list(): Set<String> = directory.list().orEmpty().toSet()

    /** `true` for a bare file name: no separator and no relative component can climb out of [directory]. */
    private fun isPlainName(name: String): Boolean = name.isNotEmpty() && name != "." && name != ".." && File(name).name == name

    private companion object {
        const val TEMPORARY_SUFFIX = ".tmp"
    }
}
