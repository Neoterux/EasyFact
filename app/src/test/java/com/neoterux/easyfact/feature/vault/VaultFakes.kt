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

package com.neoterux.easyfact.feature.vault

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.neoterux.easyfact.core.log.LogLevel
import com.neoterux.easyfact.core.log.LogSink
import com.neoterux.easyfact.core.log.Logger
import com.neoterux.easyfact.data.local.AppDatabase
import com.neoterux.easyfact.data.local.issuer.IssuerProfileEntity
import com.neoterux.easyfact.data.local.vault.CertificateVaultDao
import com.neoterux.easyfact.feature.vault.domain.AuthPurpose
import com.neoterux.easyfact.feature.vault.domain.AuthResult
import com.neoterux.easyfact.feature.vault.domain.CertificateFiles
import com.neoterux.easyfact.feature.vault.domain.CertificateVault
import com.neoterux.easyfact.feature.vault.domain.DeviceAuthenticator
import com.neoterux.easyfact.feature.vault.domain.DeviceSecurity
import com.neoterux.easyfact.feature.vault.domain.PinPolicy
import com.neoterux.easyfact.feature.vault.domain.VaultError
import com.neoterux.easyfact.feature.vault.domain.VaultKeys
import com.neoterux.easyfact.feature.vault.domain.VaultStage
import com.neoterux.easyfact.invoicing.result.Outcome
import com.neoterux.easyfact.testing.Pkcs12Encoding
import com.neoterux.easyfact.testing.Pkcs12Entry
import com.neoterux.easyfact.testing.RucPlacement
import com.neoterux.easyfact.testing.SyntheticCertificates
import com.neoterux.easyfact.testing.SyntheticIdNumbers
import com.neoterux.easyfact.testing.SyntheticIdentity
import java.security.GeneralSecurityException
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * A software Keystore: real AES-256 keys held in memory, so sealing and opening run for real on the JVM. The
 * switches make the failures a phone can produce happen on demand.
 */
class SoftwareVaultKeys : VaultKeys {

    private val store = ConcurrentHashMap<String, SecretKey>()
    private val invalidated = ConcurrentHashMap.newKeySet<String>()

    /** When set, [generateInner] fails with this error and stores nothing. */
    @Volatile var innerGenerationFailure: VaultError? = null

    /** When set, [generateOuter] fails with this error and stores nothing. */
    @Volatile var outerGenerationFailure: VaultError? = null

    private fun newKey(alias: String): SecretKey {
        val key = KeyGenerator.getInstance("AES").apply { init(AES_BITS) }.generateKey()
        store[alias] = key
        return key
    }

    override fun generateInner(alias: String): Outcome<SecretKey, VaultError> =
        innerGenerationFailure?.let { Outcome.Err(it) } ?: Outcome.Ok(newKey(alias))

    override fun generateOuter(alias: String): Outcome<SecretKey, VaultError> =
        outerGenerationFailure?.let { Outcome.Err(it) } ?: Outcome.Ok(newKey(alias))

    override fun key(alias: String): SecretKey? = store[alias]

    override fun decryptCipher(alias: String, iv: ByteArray): Outcome<Cipher, VaultError> {
        if (alias in invalidated) return Outcome.Err(VaultError.KeyInvalidated)
        val key = store[alias] ?: return Outcome.Err(VaultError.StorageFailed(VaultStage.UNSEAL))
        return try {
            Outcome.Ok(Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv)) })
        } catch (_: GeneralSecurityException) {
            Outcome.Err(VaultError.StorageFailed(VaultStage.UNSEAL))
        }
    }

    override fun delete(alias: String) {
        store.remove(alias)
        invalidated.remove(alias)
    }

    override fun aliases(): Set<String> = store.keys.toSet()

    /** Makes [decryptCipher] report [VaultError.KeyInvalidated] for [alias], as the platform does after a lock change. */
    fun invalidate(alias: String) {
        invalidated.add(alias)
    }

    /** Plants a key nobody references, as a crash between key generation and the pointer commit would leave. */
    fun plant(alias: String) {
        newKey(alias)
    }

    private companion object {
        const val AES_BITS = 256
        const val TAG_BITS = 128
    }
}

/** What the fake device prompt does the next time it is shown. */
enum class PromptBehaviour { APPROVE, CANCEL, LOCK_OUT, UNAVAILABLE }

/** A device prompt that answers as told and remembers why it was shown. */
class ApprovingAuthenticator : DeviceAuthenticator {

    @Volatile var behaviour: PromptBehaviour = PromptBehaviour.APPROVE

    /** The purpose of every prompt shown, in order. */
    val purposes: MutableList<AuthPurpose> = CopyOnWriteArrayList()

    override suspend fun authenticate(cipher: Cipher, purpose: AuthPurpose): AuthResult {
        purposes.add(purpose)
        return when (behaviour) {
            PromptBehaviour.APPROVE -> AuthResult.Authenticated(cipher)
            PromptBehaviour.CANCEL -> AuthResult.Cancelled
            PromptBehaviour.LOCK_OUT -> AuthResult.LockedOut
            PromptBehaviour.UNAVAILABLE -> AuthResult.Unavailable
        }
    }
}

/** The certificate directory in memory. */
class MemoryCertificateFiles : CertificateFiles {

    private val files = ConcurrentHashMap<String, ByteArray>()

    /** When `true`, [writeAtomically] stores nothing and reports failure. */
    @Volatile var failWrites: Boolean = false

    override fun writeAtomically(name: String, bytes: ByteArray): Boolean {
        if (failWrites) return false
        files[name] = bytes.copyOf()
        return true
    }

    override fun read(name: String): ByteArray? = files[name]?.copyOf()

    override fun delete(name: String) {
        files.remove(name)
    }

    override fun list(): Set<String> = files.keys.toSet()

    /** Plants a file nobody references, as a crash between the file write and the pointer commit would leave. */
    fun plant(name: String, bytes: ByteArray = byteArrayOf(1, 2, 3)) {
        files[name] = bytes
    }
}

/** The phone's lock screen: set [secure] to `false` for a phone without one. */
class FakeDeviceSecurity(@Volatile var secure: Boolean = true) : DeviceSecurity {
    override fun isDeviceSecure(): Boolean = secure
}

/** A clock a test moves by hand, starting at [VaultFixtures.now]. */
class MutableClock(@Volatile var current: Instant = VaultFixtures.now) : Clock() {

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = this

    override fun instant(): Instant = current

    /** Moves the clock forward by [amount]. */
    fun advance(amount: java.time.Duration) {
        current = current.plus(amount)
    }
}

/** Collects what reaches the log, so a test can prove a secret did not. */
class CapturingLogSink : LogSink {
    val lines: MutableList<String> = CopyOnWriteArrayList()

    override fun write(level: LogLevel, tag: String, message: String) {
        lines.add("$tag $message")
    }
}

/** Synthetic certificate stores and an issuer row, minted once per test run. */
object VaultFixtures {

    val issuerRuc: String = SyntheticIdNumbers.privateRuc(9)
    const val HOLDER: String = "Test Holder"
    const val PASSWORD: String = SyntheticCertificates.DEFAULT_PASSWORD

    val now: Instant = Instant.parse("2026-06-01T12:00:00Z")
    val clock: Clock = Clock.fixed(now, ZoneOffset.UTC)

    private val notBefore: Instant = Instant.parse("2025-01-01T00:00:00Z")
    private val notAfter: Instant = Instant.parse("2030-01-01T00:00:00Z")

    private fun identity(holder: String, ruc: String): SyntheticIdentity =
        SyntheticCertificates.signingIdentity(holder, ruc, RucPlacement.SUBJECT_SERIAL_NUMBER, notBefore, notAfter)

    /** A store of three key entries; only `second` carries the issuer's RUC. */
    class ThreeEntries(val store: ByteArray, val second: SyntheticIdentity)

    val threeEntries: ThreeEntries by lazy {
        val first = identity("Other One", SyntheticIdNumbers.privateRuc(1))
        val second = identity(HOLDER, issuerRuc)
        val third = identity("Other Three", SyntheticIdNumbers.privateRuc(3))
        val store = SyntheticCertificates.pkcs12(
            listOf(Pkcs12Entry.Key("first", first), Pkcs12Entry.Key("second", second), Pkcs12Entry.Key("third", third)),
            PASSWORD.toCharArray(),
            Pkcs12Encoding.LEGACY_PBE,
        )
        ThreeEntries(store, second)
    }

    /** A one-entry store for the issuer's RUC under [holder]; a fresh identity on every call. */
    fun singleEntry(holder: String = HOLDER, alias: String = "signing"): Pair<ByteArray, SyntheticIdentity> {
        val identity = identity(holder, issuerRuc)
        val store = SyntheticCertificates.pkcs12(
            listOf(Pkcs12Entry.Key(alias, identity)),
            PASSWORD.toCharArray(),
            Pkcs12Encoding.LEGACY_PBE,
        )
        return store to identity
    }

    fun issuerRow(ruc: String = issuerRuc) = IssuerProfileEntity(
        ruc = ruc,
        legalName = "Test Issuer S.A.",
        tradeName = null,
        headOfficeAddress = "1 Example Street",
        establishment = "001",
        emissionPoint = "001",
        accountingRequired = false,
        specialTaxpayerNumber = null,
        rimpeLegend = "NONE",
        withholdingAgentNumber = null,
        updatedAt = 1_700_000_000_000,
    )
}

/**
 * A vault wired to an in-memory database and the fakes above. The phone has a lock screen unless [security] says
 * otherwise, and [pinPolicy] defaults to few PBKDF2 rounds so a test does not wait for the shipped 600,000.
 */
class VaultRig(
    val security: FakeDeviceSecurity = FakeDeviceSecurity(secure = true),
    val clock: MutableClock = MutableClock(),
    val pinPolicy: PinPolicy = PinPolicy(iterations = FAST_PIN_ITERATIONS),
    wrapDao: (CertificateVaultDao) -> CertificateVaultDao = { it },
) {

    val db: AppDatabase = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
    val keys = SoftwareVaultKeys()
    val authenticator = ApprovingAuthenticator()
    val files = MemoryCertificateFiles()
    val log = CapturingLogSink()
    val dao: CertificateVaultDao = db.certificateVaultDao()
    val vault = CertificateVault(wrapDao(dao), db.issuerProfileDao(), keys, authenticator, files, security, pinPolicy, clock, Logger(log))

    fun close() = db.close()
}

/** PBKDF2 rounds used by tests: enough to exercise the derivation, few enough to stay in milliseconds. */
const val FAST_PIN_ITERATIONS: Int = 1_000

/** `true` when [needle] occurs as a contiguous run inside [haystack]. */
fun containsRun(haystack: ByteArray, needle: ByteArray): Boolean {
    if (needle.isEmpty() || needle.size > haystack.size) return false
    for (start in 0..haystack.size - needle.size) {
        var matches = true
        for (offset in needle.indices) {
            if (haystack[start + offset] != needle[offset]) {
                matches = false
                break
            }
        }
        if (matches) return true
    }
    return false
}
