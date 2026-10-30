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

package com.neoterux.easyfact.feature.certificate.platform

import android.content.Context
import android.net.Uri
import com.neoterux.easyfact.core.di.IoDispatcher
import com.neoterux.easyfact.feature.certificate.domain.ImportReadError
import com.neoterux.easyfact.feature.certificate.domain.ImportSource
import com.neoterux.easyfact.invoicing.certificate.CertificateInspector
import com.neoterux.easyfact.invoicing.result.Outcome
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Reads the document the user chose in the system file picker through the content resolver (SETUP-05, research
 * Pattern 4). The picker grants read access to that one document, so the app needs no storage permission.
 *
 * At most [CertificateInspector.MAX_STORE_BYTES] plus one byte is read: one more than the cap is enough to know the
 * file is too large, and nothing larger is ever held in memory (T-04-31). Failures are typed and carry neither the
 * address nor the exception text, because both can identify the user.
 */
class ContentResolverImportSource @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
) : ImportSource {

    override suspend fun read(uri: String): Outcome<ByteArray, ImportReadError> = withContext(io) {
        try {
            val stream = context.contentResolver.openInputStream(Uri.parse(uri))
                ?: return@withContext Outcome.Err(ImportReadError.UNREADABLE)
            stream.use { readCapped(it, CertificateInspector.MAX_STORE_BYTES) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            Outcome.Err(ImportReadError.UNREADABLE)
        } catch (_: SecurityException) {
            Outcome.Err(ImportReadError.UNREADABLE)
        } catch (_: IllegalArgumentException) {
            Outcome.Err(ImportReadError.UNREADABLE)
        }
    }
}

/**
 * The whole of [stream] when it has at most [cap] bytes, [ImportReadError.TOO_LARGE] when it has more. Never reads
 * more than `cap + 1` bytes, and uses no API newer than Android 12 (`readNBytes` is Android 13).
 */
internal fun readCapped(stream: InputStream, cap: Int): Outcome<ByteArray, ImportReadError> {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(BUFFER_BYTES)
    var total = 0
    while (total <= cap) {
        val wanted = minOf(buffer.size, cap + 1 - total)
        val count = stream.read(buffer, 0, wanted)
        if (count < 0) break
        out.write(buffer, 0, count)
        total += count
    }
    return if (total > cap) Outcome.Err(ImportReadError.TOO_LARGE) else Outcome.Ok(out.toByteArray())
}

private const val BUFFER_BYTES = 8 * 1024
