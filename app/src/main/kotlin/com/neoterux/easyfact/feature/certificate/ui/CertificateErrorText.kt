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

package com.neoterux.easyfact.feature.certificate.ui

import androidx.annotation.StringRes
import com.neoterux.easyfact.feature.vault.domain.VaultError
import com.neoterux.easyfact.invoicing.certificate.CertificateError
import java.time.Instant

/** The string for a vault failure. Declared so the tests compile; the mapping follows. */
@StringRes
fun vaultErrorText(error: VaultError): Int = 0

/** The string for a certificate refusal. Declared so the tests compile; the mapping follows. */
@StringRes
fun certificateErrorText(error: CertificateError): Int = 0

/** The date a message names, when it names one. Declared so the tests compile; the mapping follows. */
fun certificateErrorDate(error: VaultError): Instant? = null
