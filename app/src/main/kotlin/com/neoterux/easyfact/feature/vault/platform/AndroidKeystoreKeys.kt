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

import android.app.KeyguardManager
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.feature.vault.domain.PasswordSealing
import com.neoterux.easyfact.feature.vault.domain.VaultError
import com.neoterux.easyfact.feature.vault.domain.VaultKeys
import com.neoterux.easyfact.feature.vault.domain.VaultStage
import com.neoterux.easyfact.invoicing.result.Outcome
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.GeneralSecurityException
import java.security.InvalidAlgorithmParameterException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The vault's Android Keystore keys (D-07, D-08, SETUP-08).
 *
 * The inner key needs the phone's biometric or lock-screen credential for every single use: its parameters give
 * a timeout of zero, never the deprecated validity-duration path, which would also drop the device-credential
 * option. The outer key needs no authentication and exists so a copy of the app data alone cannot be opened (owner
 * decision Q2). Both prefer StrongBox and fall back to the trusted environment when StrongBox is missing or fails.
 *
 * This is the only class that sees a platform key exception: the one for a permanently invalidated key is caught
 * in [decryptCipher] and returned as [VaultError.KeyInvalidated]. Logging names the security level of a new key and
 * the stage that failed, never an alias, a key or any bytes (DIAG-04).
 */
@Singleton
class AndroidKeystoreKeys @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val logger: Logger,
) : VaultKeys {

    override fun generateInner(alias: String): Outcome<SecretKey, VaultError> {
        if (!isDeviceSecure()) return Outcome.Err(VaultError.NoSecureLockScreen)
        return when (val made = generate(alias, authBound = true)) {
            is Outcome.Ok -> {
                logSecurityLevel(made.value)
                made
            }
            is Outcome.Err -> made
        }
    }

    override fun generateOuter(alias: String): Outcome<SecretKey, VaultError> {
        val first = when (val made = generate(alias, authBound = false)) {
            is Outcome.Ok -> made.value
            is Outcome.Err -> return made
        }
        if (sealsAndOpens(first)) {
            logSecurityLevel(first)
            return Outcome.Ok(first)
        }
        // A key that was created but cannot seal and open is a device quirk (research A5): drop it and use the
        // trusted environment, which every supported phone implements.
        logger.warn(TAG, "a new key failed its self-test, regenerating it in the trusted environment")
        delete(alias)
        val second = try {
            create(alias, authBound = false, strongBox = false)
        } catch (e: Exception) {
            logger.warn(TAG, "the fallback key could not be created", e)
            return Outcome.Err(VaultError.StorageFailed(VaultStage.KEY_GENERATION))
        }
        if (!sealsAndOpens(second)) {
            delete(alias)
            return Outcome.Err(VaultError.StorageFailed(VaultStage.KEY_GENERATION))
        }
        logSecurityLevel(second)
        return Outcome.Ok(second)
    }

    override fun key(alias: String): SecretKey? = try {
        lookup(alias)
    } catch (_: GeneralSecurityException) {
        null
    } catch (_: ProviderException) {
        null
    }

    override fun decryptCipher(alias: String, iv: ByteArray): Outcome<Cipher, VaultError> = try {
        val key = lookup(alias) ?: return Outcome.Err(VaultError.StorageFailed(VaultStage.UNSEAL))
        Outcome.Ok(Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv)) })
    } catch (_: KeyPermanentlyInvalidatedException) {
        Outcome.Err(VaultError.KeyInvalidated)
    } catch (_: GeneralSecurityException) {
        Outcome.Err(VaultError.StorageFailed(VaultStage.UNSEAL))
    } catch (_: ProviderException) {
        Outcome.Err(VaultError.StorageFailed(VaultStage.UNSEAL))
    }

    override fun delete(alias: String) {
        try {
            keyStore().deleteEntry(alias)
        } catch (e: GeneralSecurityException) {
            logger.warn(TAG, "a key could not be deleted", e)
        } catch (e: ProviderException) {
            logger.warn(TAG, "a key could not be deleted", e)
        }
    }

    override fun aliases(): Set<String> = try {
        keyStore().aliases().toList().filter { PasswordSealing.isVaultAlias(it) }.toSet()
    } catch (_: GeneralSecurityException) {
        emptySet()
    } catch (_: ProviderException) {
        emptySet()
    }

    private fun isDeviceSecure(): Boolean = context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun lookup(alias: String): SecretKey? = keyStore().getKey(alias, null) as? SecretKey

    private fun spec(alias: String, authBound: Boolean, strongBox: Boolean): KeyGenParameterSpec {
        val builder = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(KEY_BITS)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        if (authBound) {
            builder.setUserAuthenticationRequired(true)
            builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
        }
        if (strongBox) builder.setIsStrongBoxBacked(true)
        return builder.build()
    }

    /** Creates the key in StrongBox or, with [strongBox] `false`, in the trusted environment. Throws on failure. */
    private fun create(alias: String, authBound: Boolean, strongBox: Boolean): SecretKey =
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            .apply { init(spec(alias, authBound, strongBox)) }
            .generateKey()

    /** StrongBox first; any failure there (the platform's own exception for a phone without it included) retries once without it. */
    private fun generate(alias: String, authBound: Boolean): Outcome<SecretKey, VaultError> {
        val key = try {
            create(alias, authBound, strongBox = true)
        } catch (_: Exception) {
            try {
                create(alias, authBound, strongBox = false)
            } catch (e: Exception) {
                logger.warn(TAG, "key generation failed", e)
                // The only reason a key that needs the credential cannot be made, once the lock screen is known to
                // exist, is the platform refusing its parameters; the vault treats that as "no secure lock screen".
                val refused = authBound && (e is InvalidAlgorithmParameterException || e is IllegalStateException)
                return Outcome.Err(if (refused) VaultError.NoSecureLockScreen else VaultError.StorageFailed(VaultStage.KEY_GENERATION))
            }
        }
        return Outcome.Ok(key)
    }

    /** Seals and opens a few bytes with [key]; `false` when either step throws or the bytes differ. */
    private fun sealsAndOpens(key: SecretKey): Boolean = try {
        val probe = ByteArray(PROBE_BYTES) { it.toByte() }
        val aad = PROBE_AAD.toByteArray(Charsets.UTF_8)
        val sealed = PasswordSealing.seal(PasswordSealing.encryptCipher(key), probe, aad)
        PasswordSealing.open(PasswordSealing.decryptCipher(key, sealed.iv), sealed, aad).contentEquals(probe)
    } catch (_: GeneralSecurityException) {
        false
    } catch (_: ProviderException) {
        false
    }

    private fun logSecurityLevel(key: SecretKey) {
        val level = try {
            val info = SecretKeyFactory.getInstance(key.algorithm, ANDROID_KEYSTORE).getKeySpec(key, KeyInfo::class.java) as KeyInfo
            when (info.securityLevel) {
                KeyProperties.SECURITY_LEVEL_STRONGBOX -> "STRONGBOX"
                KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "TRUSTED_ENVIRONMENT"
                KeyProperties.SECURITY_LEVEL_SOFTWARE -> "SOFTWARE"
                KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE -> "UNKNOWN_SECURE"
                else -> "UNKNOWN"
            }
        } catch (_: GeneralSecurityException) {
            "UNREADABLE"
        } catch (_: ProviderException) {
            "UNREADABLE"
        }
        logger.info(TAG, "vault key security level: $level")
    }

    private companion object {
        const val TAG = "VaultKeys"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_BITS = 256
        const val TAG_BITS = 128
        const val PROBE_BYTES = 16
        const val PROBE_AAD = "easyfact.vault.selftest"
    }
}
