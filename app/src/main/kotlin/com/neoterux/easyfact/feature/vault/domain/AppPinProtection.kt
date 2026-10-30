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

package com.neoterux.easyfact.feature.vault.domain

import java.time.Duration
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * The PIN rules of D-10. The shipped values are the defaults; a test may lower [iterations] to stay fast.
 *
 * @property iterations PBKDF2 rounds for a new PIN. Each stored row keeps the count it was sealed with, so
 *   changing this value never makes an existing row unreadable.
 * @property saltBytes length of the per-install random salt.
 * @property minDigits shortest accepted PIN.
 * @property maxAttempts failed attempts after which the PIN-sealed copy is discarded.
 */
data class PinPolicy(
    val iterations: Int = 600_000,
    val saltBytes: Int = 16,
    val minDigits: Int = 6,
    val maxAttempts: Int = 10,
)

/** Placeholder: the real rules arrive with the next commit. */
object AppPinProtection {

    fun validate(pin: CharArray, policy: PinPolicy): Boolean = false

    fun deriveKey(pin: CharArray, salt: ByteArray, iterations: Int): SecretKey = SecretKeySpec(ByteArray(32), "AES")

    fun delayAfter(failures: Int): Duration = Duration.ZERO
}
