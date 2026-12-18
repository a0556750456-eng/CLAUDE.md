package com.manul.lock.security

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

/**
 * One-time, time-limited QR gate tokens ("סיסמה ב־QR").
 *
 * Security invariants (do not weaken):
 * - The QR contains NO password and NO reusable secret. It carries only a
 *   scope (master/kiosk), an expiry, a random one-time nonce, and an
 *   HMAC-SHA256 signature over those fields.
 * - The signing key lives in the Android Keystore and never leaves the
 *   device, so a QR minted on this device is worthless on any other
 *   device, and nobody can forge one from a photographed QR.
 * - A token is accepted only if this device issued it (its nonce hash is
 *   in the issued set), it has not expired, and the signature matches.
 *   On first successful use the nonce is burned: the same QR — even a
 *   perfect photo of it — can never be used again.
 * - Until it is used or expires, a QR is a bearer token: anyone holding
 *   a photo of it can use it once. The UI says so, TTL is capped at
 *   [MAX_TTL_MINUTES], and all outstanding tokens can be revoked at once.
 * - Failed verifications are rate-limited with the same lockout shape as
 *   password attempts, so scanning forged codes cannot brute-force.
 * - Removing the master password revokes every token; removing the kiosk
 *   PIN revokes kiosk-scope tokens (wired in PasswordUi).
 */
internal class QrGateTokenManager(
    private val preferences: SharedPreferences,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    internal sealed interface Result {
        data class Granted(val credential: PasswordCredential) : Result
        /** Valid token, but minted for the other gate; not consumed. */
        data class WrongScope(val credential: PasswordCredential) : Result
        data class Rejected(val reason: Reason) : Result
    }

    internal enum class Reason { MALFORMED, BAD_SIGNATURE, EXPIRED, UNKNOWN_OR_USED, LOCKED_OUT }

    private val random = SecureRandom()

    /** Mints a QR payload for [credential], valid [ttlMinutes] (capped). */
    @Synchronized
    fun issue(credential: PasswordCredential, ttlMinutes: Int): Issued {
        val ttl = ttlMinutes.coerceIn(1, MAX_TTL_MINUTES)
        val expiresAt = nowMillis() + ttl * 60_000L
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val scope = scopeName(credential)
        val signature = sign(scope, expiresAt, nonce)
        val issued = loadIssued().toMutableSet()
        issued += record(scope, expiresAt, nonce)
        saveIssued(prune(issued))
        val payload = "manul://gate/v1?s=$scope&e=$expiresAt" +
            "&n=${b64(nonce)}&g=${b64(signature)}"
        return Issued(payload = payload, credential = credential, expiresAtEpochMs = expiresAt)
    }

    internal data class Issued(
        val payload: String,
        val credential: PasswordCredential,
        val expiresAtEpochMs: Long,
    ) {
        override fun toString(): String =
            "QrGateIssued(credential=$credential, expiresAtEpochMs=$expiresAtEpochMs, redacted)"
    }

    /**
     * Verifies a scanned payload and, on success, burns its nonce so it
     * can never be replayed. [allowed] restricts which scope this gate
     * accepts; a valid token for the other scope is reported as
     * [Result.WrongScope] and is NOT consumed.
     */
    @Synchronized
    fun verifyAndConsume(payload: String, allowed: Set<PasswordCredential>): Result {
        if (lockRemainingMillis() > 0L) return Result.Rejected(Reason.LOCKED_OUT)
        val parsed = parse(payload) ?: return fail(Reason.MALFORMED)
        val now = nowMillis()
        if (parsed.expiresAt <= now || parsed.expiresAt > now + (MAX_TTL_MINUTES + 1) * 60_000L) {
            return fail(Reason.EXPIRED)
        }
        val expected = sign(parsed.scope, parsed.expiresAt, parsed.nonce)
        if (!MessageDigest.isEqual(expected, parsed.signature)) {
            return fail(Reason.BAD_SIGNATURE)
        }
        val credential = if (parsed.scope == SCOPE_MASTER) {
            PasswordCredential.MASTER
        } else {
            PasswordCredential.KIOSK
        }
        val issued = loadIssued().toMutableSet()
        val record = record(parsed.scope, parsed.expiresAt, parsed.nonce)
        if (record !in issued) return fail(Reason.UNKNOWN_OR_USED)
        if (credential !in allowed) return Result.WrongScope(credential)
        // Burn the nonce before granting: one QR, one use, even if the
        // caller crashes immediately after this returns.
        issued -= record
        saveIssued(prune(issued))
        resetFailures()
        return Result.Granted(credential)
    }

    /** Outstanding (issued, unexpired, unused) tokens, optionally per scope. */
    @Synchronized
    fun activeCount(credential: PasswordCredential? = null): Int {
        val now = nowMillis()
        return loadIssued().count { entry ->
            val parts = entry.split('|')
            parts.size == 3 &&
                (parts[1].toLongOrNull() ?: 0L) > now &&
                (credential == null || parts[0] == scopeName(credential))
        }
    }

    @Synchronized
    fun revokeAll() {
        preferences.edit().remove(KEY_ISSUED).commit()
    }

    @Synchronized
    fun revokeScope(credential: PasswordCredential) {
        val scope = scopeName(credential)
        saveIssued(loadIssued().filterNot { it.startsWith("$scope|") }.toSet())
    }

    fun lockRemainingMillis(): Long {
        val until = preferences.getLong(KEY_LOCKED_UNTIL, 0L)
        return (until - nowMillis()).coerceAtLeast(0L)
    }

    // -- internals -------------------------------------------------------

    private data class Parsed(
        val scope: String,
        val expiresAt: Long,
        val nonce: ByteArray,
        val signature: ByteArray,
    )

    private fun parse(payload: String): Parsed? {
        val trimmed = payload.trim()
        if (!trimmed.startsWith(PREFIX)) return null
        val params = mutableMapOf<String, String>()
        for (pair in trimmed.removePrefix(PREFIX).split('&')) {
            val name = pair.substringBefore('=', "")
            val value = pair.substringAfter('=', "")
            if (name.isEmpty() || value.isEmpty() || params.put(name, value) != null) return null
        }
        val scope = params["s"]?.takeIf { it == SCOPE_MASTER || it == SCOPE_KIOSK } ?: return null
        val expiresAt = params["e"]?.toLongOrNull() ?: return null
        val nonce = unb64(params["n"])?.takeIf { it.size == NONCE_BYTES } ?: return null
        val signature = unb64(params["g"])?.takeIf { it.size == SIGNATURE_BYTES } ?: return null
        return Parsed(scope, expiresAt, nonce, signature)
    }

    private fun fail(reason: Reason): Result {
        val failures = preferences.getInt(KEY_FAILURES, 0) + 1
        val editor = preferences.edit().putInt(KEY_FAILURES, failures)
        if (failures >= MAX_FREE_ATTEMPTS) {
            val shift = (failures - MAX_FREE_ATTEMPTS).coerceAtMost(10)
            val lock = (BASE_LOCK_MILLIS shl shift).coerceAtMost(MAX_LOCK_MILLIS)
            editor.putLong(KEY_LOCKED_UNTIL, nowMillis() + lock)
        }
        editor.commit()
        return Result.Rejected(reason)
    }

    private fun resetFailures() {
        preferences.edit().remove(KEY_FAILURES).remove(KEY_LOCKED_UNTIL).commit()
    }

    private fun record(scope: String, expiresAt: Long, nonce: ByteArray): String =
        "$scope|$expiresAt|${sha256Hex(nonce)}"

    private fun loadIssued(): Set<String> =
        preferences.getStringSet(KEY_ISSUED, emptySet())?.toSet() ?: emptySet()

    private fun saveIssued(issued: Set<String>) {
        check(preferences.edit().putStringSet(KEY_ISSUED, issued).commit()) {
            "Could not save QR gate tokens."
        }
    }

    private fun prune(issued: Set<String>): Set<String> {
        val now = nowMillis()
        return issued.filter { entry ->
            (entry.split('|').getOrNull(1)?.toLongOrNull() ?: 0L) > now
        }.toSet()
    }

    private fun sign(scope: String, expiresAt: Long, nonce: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(signingKey())
        mac.update("manul-qr-gate-v1|$scope|$expiresAt|".toByteArray(Charsets.UTF_8))
        return mac.doFinal(nonce)
    }

    private fun signingKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                .setDigests(KeyProperties.DIGEST_SHA256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun scopeName(credential: PasswordCredential): String =
        if (credential == PasswordCredential.MASTER) SCOPE_MASTER else SCOPE_KIOSK

    private fun b64(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    private fun unb64(value: String?): ByteArray? = try {
        value?.let { Base64.decode(it, Base64.URL_SAFE or Base64.NO_WRAP) }
    } catch (error: IllegalArgumentException) {
        null
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    internal companion object {
        const val MAX_TTL_MINUTES = 60
        private const val PREFIX = "manul://gate/v1?"
        private const val SCOPE_MASTER = "master"
        private const val SCOPE_KIOSK = "kiosk"
        private const val NONCE_BYTES = 16
        private const val SIGNATURE_BYTES = 32
        private const val KEY_ALIAS = "manul_qr_gate_hmac"
        private const val KEY_ISSUED = "qr_gate_issued"
        private const val KEY_FAILURES = "qr_gate_failures"
        private const val KEY_LOCKED_UNTIL = "qr_gate_locked_until"
        private const val MAX_FREE_ATTEMPTS = 5
        private const val BASE_LOCK_MILLIS = 30_000L
        private const val MAX_LOCK_MILLIS = 15 * 60_000L
    }
}
