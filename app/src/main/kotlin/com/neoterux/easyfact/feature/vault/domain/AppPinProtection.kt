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
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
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

/**
 * The app PIN as a protection for the certificate password on a phone without a secure lock screen (D-10).
 *
 * A PIN of at least six ASCII digits is stretched with PBKDF2-HMAC-SHA256 into an AES-256 key, which seals the
 * `.p12` password. That blob is sealed a second time under a non-authenticated Android Keystore key (owner
 * decision Q2), so a copy of the database and files taken off the phone cannot be attacked offline: the outer layer
 * can only be opened on this phone.
 *
 * **Residual risk, stated plainly (the same text goes into AGENTS.md section 6.4 with plan 04-20).** A six-digit PIN
 * has a million possibilities. The outer Keystore key stops an off-device attacker, but it does not stop an
 * attacker who can run code as this app on this phone, because that code can open the outer layer and then test
 * PINs offline at the cost of 600,000 rounds each. The 10-attempt limit and the escalating delays are enforced
 * only on the phone, by the app, and a changed device clock shortens the delays. Protection is therefore strong
 * against a stolen backup or file copy and weak against a compromised, unlocked phone. A secure lock screen
 * (device-credential mode) is the stronger choice and is the one offered whenever the phone has one.
 */
object AppPinProtection {

    private const val KDF = "PBKDF2WithHmacSHA256"
    private const val KEY_BITS = 256
    private const val AES = "AES"

    /** `true` when [pin] is at least `policy.minDigits` characters, every one an ASCII digit `0` to `9`. */
    fun validate(pin: CharArray, policy: PinPolicy): Boolean = pin.size >= policy.minDigits && pin.all { it in '0'..'9' }

    /**
     * The AES-256 key for [pin], [salt] and [iterations]. The PBE spec holding a copy of the PIN is cleared before
     * this returns, and so is the intermediate key bytes. Throws when the inputs are unusable (an empty salt or a
     * non-positive iteration count): the caller treats that as a storage fault, never as a wrong PIN.
     */
    fun deriveKey(pin: CharArray, salt: ByteArray, iterations: Int): SecretKey {
        val spec = PBEKeySpec(pin, salt, iterations, KEY_BITS)
        try {
            val encoded = SecretKeyFactory.getInstance(KDF).generateSecret(spec).encoded
            try {
                return SecretKeySpec(encoded, AES)
            } finally {
                encoded.fill(0)
            }
        } finally {
            spec.clearPassword()
        }
    }

    /**
     * How long to wait after [failures] failed attempts before the next one is accepted: none for 0 to 4, then
     * 30 seconds, 1, 5, 15 and 60 minutes after the 5th to the 9th failure.
     */
    fun delayAfter(failures: Int): Duration = when {
        failures <= 4 -> Duration.ZERO
        failures == 5 -> Duration.ofSeconds(30)
        failures == 6 -> Duration.ofMinutes(1)
        failures == 7 -> Duration.ofMinutes(5)
        failures == 8 -> Duration.ofMinutes(15)
        else -> Duration.ofMinutes(60)
    }
}
