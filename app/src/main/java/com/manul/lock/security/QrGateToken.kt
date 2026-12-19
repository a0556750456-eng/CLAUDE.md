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
 *   The nonce is burned by consume() once the gate accepted the
 *   credential: the same QR — even a perfect photo of it — can never be
 *   used again, and a gate-side refusal does not waste the code.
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
        /**
         * Verified but NOT yet burned. The caller must call
         * [QrGateTokenManager.consume] only after the gate actually
         * accepted the credential; if the gate refuses it for another
         * reason, the one-time code must survive for a correct retry.
         * [record] is the issued-set entry consume() burns.
         */
        data class Granted(val credential: PasswordCredential, val record: String) : Result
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
        val issued = prune(loadIssued()).toMutableSet()
        check(issued.size < MAX_OUTSTANDING) {
            "Too many outstanding QR codes; revoke some before issuing more."
        }
        issued += record(scope, expiresAt, nonce)
        saveIssued(issued)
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
     * Verifies a scanned payload WITHOUT burning it. [allowed] restricts
     * which scope this gate accepts; a valid token for the other scope is
     * reported as [Result.WrongScope] and is NOT consumed. On
     * [Result.Granted] the caller first lets the gate accept or refuse the
     * credential, and only on acceptance calls [consume] — a gate-side
     * refusal must not burn a still-valid one-time code.
     */
    @Synchronized
    fun verify(payload: String, allowed: Set<PasswordCredential>): Result {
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
        return Result.Granted(credential, record)
    }

    /**
     * Burns a previously verified token after the gate accepted it.
     * Returns false when the token is no longer outstanding (already
     * consumed or revoked in between) or the burn could not be saved;
     * the caller must then treat the unlock as not granted by QR.
     */
    @Synchronized
    fun consume(granted: Result.Granted): Boolean {
        val issued = loadIssued().toMutableSet()
        if (!issued.remove(granted.record)) return false
        return try {
            saveIssued(prune(issued))
            resetFailures()
            true
        } catch (error: IllegalStateException) {
            false
        }
    }

    /** Verify and immediately burn; only for gates with no refusal path. */
    @Synchronized
    fun verifyAndConsume(payload: String, allowed: Set<PasswordCredential>): Result =
        when (val result = verify(payload, allowed)) {
            is Result.Granted ->
                if (consume(result)) result else Result.Rejected(Reason.UNKNOWN_OR_USED)
            else -> result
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
        // Checked commit: a silent save failure would leave supposedly
        // revoked bearer codes usable after master-password deletion.
        check(preferences.edit().remove(KEY_ISSUED).commit()) {
            "Could not revoke QR gate tokens."
        }
    }

    @Synchronized
    fun revokeScope(credential: PasswordCredential) {
        val scope = scopeName(credential)
        saveIssued(loadIssued().filterNot { it.startsWith("$scope|") }.toSet())
    }

    fun lockRemainingMillis(): Long {
        val until = runCatching { preferences.getLong(KEY_LOCKED_UNTIL, 0L) }.getOrDefault(0L)
        // Cap at the maximum lock duration so a backwards wall clock or a
        // corrupt stored value cannot stretch the lockout without bound.
        return (until - nowMillis()).coerceIn(0L, MAX_LOCK_MILLIS)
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
        if (trimmed.length > MAX_PAYLOAD_LENGTH || !trimmed.startsWith(PREFIX)) return null
        val params = mutableMapOf<String, String>()
        for (pair in trimmed.removePrefix(PREFIX).split('&')) {
            val name = pair.substringBefore('=', "")
            val value = pair.substringAfter('=', "")
            if (name.isEmpty() || value.isEmpty() || params.put(name, value) != null) return null
        }
        // Exactly the four issued fields; extra parameters are not a
        // token this device minted, however valid the signature looks.
        if (params.keys != setOf("s", "e", "n", "g")) return null
        val scope = params["s"]?.takeIf { it == SCOPE_MASTER || it == SCOPE_KIOSK } ?: return null
        val expiresAt = params["e"]?.toLongOrNull() ?: return null
        val nonce = unb64(params["n"])?.takeIf { it.size == NONCE_BYTES } ?: return null
        val signature = unb64(params["g"])?.takeIf { it.size == SIGNATURE_BYTES } ?: return null
        return Parsed(scope, expiresAt, nonce, signature)
    }

    private fun fail(reason: Reason): Result {
        val failures = (runCatching { preferences.getInt(KEY_FAILURES, 0) }.getOrDefault(0)
            .coerceIn(0, 1_000)) + 1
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
        runCatching { preferences.getStringSet(KEY_ISSUED, emptySet())?.toSet() }
            .getOrNull() ?: emptySet()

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
        private const val MAX_OUTSTANDING = 50
        private const val MAX_PAYLOAD_LENGTH = 512
        private const val MAX_FREE_ATTEMPTS = 5
        private const val BASE_LOCK_MILLIS = 30_000L
        private const val MAX_LOCK_MILLIS = 15 * 60_000L
    }
}
