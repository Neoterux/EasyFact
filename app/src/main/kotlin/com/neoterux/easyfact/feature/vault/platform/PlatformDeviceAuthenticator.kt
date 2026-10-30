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

import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import androidx.activity.ComponentActivity
import com.neoterux.easyfact.R
import com.neoterux.easyfact.feature.vault.domain.AuthPurpose
import com.neoterux.easyfact.feature.vault.domain.AuthResult
import com.neoterux.easyfact.feature.vault.domain.DeviceAuthenticator
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * The activity the device prompt is shown over, held weakly so the prompt can never keep a destroyed activity alive.
 *
 * The activity attaches itself in `onStart` and detaches in `onStop`. Detaching cancels the prompt in flight, so a
 * prompt never outlives the screen it was started from (research Pitfall 9); the cancelled prompt then reports the
 * user-dismissed outcome. With no activity attached the authenticator reports that the prompt is unavailable.
 */
@Singleton
class AuthenticatorHost @Inject constructor() {

    private var activity: WeakReference<ComponentActivity>? = null
    private var inFlight: CancellationSignal? = null

    @Synchronized
    fun attach(activity: ComponentActivity) {
        this.activity = WeakReference(activity)
    }

    @Synchronized
    fun detach() {
        activity = null
        inFlight?.cancel()
        inFlight = null
    }

    @Synchronized
    internal fun current(): ComponentActivity? = activity?.get()

    /** Registers [signal] as the prompt in flight; `false` (and nothing registered) when no activity is attached. */
    @Synchronized
    internal fun begin(signal: CancellationSignal): Boolean {
        if (activity?.get() == null) return false
        inFlight = signal
        return true
    }

    @Synchronized
    internal fun end(signal: CancellationSignal) {
        if (inFlight === signal) inFlight = null
    }
}

/**
 * The platform prompt behind [DeviceAuthenticator] (D-07, D-08): `android.hardware.biometrics.BiometricPrompt`
 * with a strong biometric or the lock-screen credential, bound to the cipher through a `CryptoObject`. There is no
 * AndroidX biometric library and no negative button: the device-credential choice replaces it, and adding one
 * next to it is an error. The allowed authenticators match the ones the inner key was generated with.
 *
 * One prompt serves one cipher. A wrong attempt keeps the prompt waiting; only a dismissal, a lockout or a platform
 * refusal ends it.
 */
class PlatformDeviceAuthenticator @Inject constructor(private val host: AuthenticatorHost) : DeviceAuthenticator {

    override suspend fun authenticate(cipher: Cipher, purpose: AuthPurpose): AuthResult {
        val activity = host.current() ?: return AuthResult.Unavailable
        val title = activity.getString(
            when (purpose) {
                AuthPurpose.SEAL_PASSWORD -> R.string.vault_prompt_seal_title
                AuthPurpose.UNLOCK_FOR_SIGNING -> R.string.vault_prompt_unlock_title
            },
        )
        val prompt = try {
            BiometricPrompt.Builder(activity)
                .setTitle(title)
                .setSubtitle(activity.getString(R.string.vault_prompt_subtitle))
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                .build()
        } catch (_: RuntimeException) {
            return AuthResult.Unavailable
        }
        return suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            val finished = AtomicBoolean(false)

            fun finish(result: AuthResult) {
                host.end(signal)
                if (finished.compareAndSet(false, true)) continuation.resume(result)
            }

            continuation.invokeOnCancellation {
                finished.set(true)
                host.end(signal)
                signal.cancel()
            }
            val callback = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val unlocked = result.cryptoObject?.cipher
                    finish(if (unlocked != null) AuthResult.Authenticated(unlocked) else AuthResult.Unavailable)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    finish(
                        when (errorCode) {
                            BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED,
                            BiometricPrompt.BIOMETRIC_ERROR_CANCELED,
                            -> AuthResult.Cancelled
                            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT,
                            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT,
                            -> AuthResult.LockedOut
                            else -> AuthResult.Unavailable
                        },
                    )
                }

                // A wrong finger or credential: the platform shows its own message and the prompt keeps waiting.
                override fun onAuthenticationFailed() = Unit
            }
            if (!host.begin(signal)) {
                finish(AuthResult.Unavailable)
                return@suspendCancellableCoroutine
            }
            try {
                prompt.authenticate(BiometricPrompt.CryptoObject(cipher), signal, activity.mainExecutor, callback)
            } catch (_: RuntimeException) {
                finish(AuthResult.Unavailable)
            }
        }
    }
}
