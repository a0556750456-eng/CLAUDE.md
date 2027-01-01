package com.manul.lock.security

import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.InvalidKeySpecException
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

interface PasswordStore {
    fun getString(key: String): String?
    fun getBoolean(key: String): Boolean
    fun putStrings(values: Map<String, String>)
    fun putBoolean(key: String, value: Boolean)
    fun removeStrings(keys: Set<String>)

    /**
     * One atomic update: string writes, boolean writes and removals land
     * together or not at all, so a crash mid-delete can never leave e.g.
     * settings locked with no master password left to open them. The
     * default is sequential (for simple test stores); the real encrypted
     * store overrides it with a single committed editor.
     */
    fun updateAtomically(
        strings: Map<String, String> = emptyMap(),
        booleans: Map<String, Boolean> = emptyMap(),
        removals: Set<String> = emptySet(),
    ) {
        if (removals.isNotEmpty()) removeStrings(removals)
        if (strings.isNotEmpty()) putStrings(strings)
        booleans.forEach { (key, value) -> putBoolean(key, value) }
    }
}

enum class AppCenterAccess { OPEN, UPDATES_ONLY, LOCKED }

/** Which credential matched, for gates where master and kiosk have different rights. */
enum class PasswordCredential { MASTER, KIOSK }

class PasswordManager(
    private val store: PasswordStore,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    /**
     * Monotonic clock (Android elapsedRealtime: includes sleep, never
     * jumps when the wall clock is moved). Attempt lockout is measured
     * on this clock, so advancing the phone clock cannot end a lockout
     * early. Injectable for tests; the default reads SystemClock
     * reflectively so this file stays unit-testable off-device.
     */
    private val elapsedMillis: () -> Long = { defaultElapsedMillis() },
) {
    private val random = SecureRandom()

    private companion object {
        const val KDF_VERSION = "2"
        const val PBKDF2_ITERATIONS = 120_000
        const val HASH_BYTES = 32
        const val MAX_FREE_ATTEMPTS = 5
        const val BASE_LOCK_MILLIS = 30_000L
        const val MAX_LOCK_MILLIS = 15 * 60_000L

        private val elapsedRealtimeMethod by lazy {
            runCatching {
                Class.forName("android.os.SystemClock").getMethod("elapsedRealtime")
            }.getOrNull()
        }

        fun defaultElapsedMillis(): Long {
            val method = elapsedRealtimeMethod
            if (method != null) {
                runCatching { return method.invoke(null) as Long }
            }
            // Off-device (unit tests) only: still monotonic per process.
            return System.nanoTime() / 1_000_000L
        }
    }

    val hasMasterPassword: Boolean get() = store.getString("master_salt") != null && store.getString("master_hash") != null
    val hasKioskPin: Boolean get() = store.getString("kiosk_salt") != null && store.getString("kiosk_hash") != null
    val hasAppLockPassword: Boolean get() = store.getString("applock_salt") != null && store.getString("applock_hash") != null
    val settingsLocked: Boolean get() = store.getBoolean("settings_locked")

    /**
     * Updates are never password-gated: entering Manul and checking or
     * installing updates must work without the master password. Only
     * App Center management (Google account, ignored apps, block &
     * uninstall) may stay protected, which is what UPDATES_ONLY means.
     * A legacy stored LOCKED value therefore reads as UPDATES_ONLY, so
     * devices configured before this rule are not trapped out of updates.
     */
    val appCenterAccess: AppCenterAccess
        get() = when (store.getString("app_center_access")) {
            AppCenterAccess.UPDATES_ONLY.name -> AppCenterAccess.UPDATES_ONLY
            AppCenterAccess.LOCKED.name -> AppCenterAccess.LOCKED
            else -> AppCenterAccess.OPEN
        }

    fun setMasterPassword(password: String, confirmation: String) {
        require(password.isNotBlank()) { "Password must not be empty." }
        require(password == confirmation) { "Passwords do not match." }
        save("master", password)
    }

    fun setKioskPin(pin: String, confirmation: String) {
        require(pin.length >= 4 && pin.all { it in '0'..'9' }) { "PIN must contain at least four digits." }
        require(pin == confirmation) { "PINs do not match." }
        save("kiosk", pin)
    }

    /** Separate credential for app lock; independent of master/kiosk. */
    fun setAppLockPassword(password: String, confirmation: String) {
        require(password.isNotBlank()) { "Password must not be empty." }
        require(password == confirmation) { "Passwords do not match." }
        save("applock", password)
    }

    fun verifyAppLockPassword(password: String): Boolean = verify("applock", password)

    /**
     * App-lock gate: the separate app-lock password opens it, and the
     * master (admin) password always opens it too — including when the
     * app-lock password was forgotten or is in attempt lockout. A correct
     * secret for one credential never counts as a failed attempt on the
     * other; failures are recorded only when it matches neither, for each
     * credential that is not locked out. Master lockout still applies to
     * master guesses, so "always" cannot be brute-forced.
     */
    fun verifyAppLockOrMaster(secret: String): Boolean {
        if (secret.isEmpty()) return false
        if (hasMasterPassword && masterLockRemainingMillis() == 0L && matches("master", secret)) {
            accept("master", secret)
            return true
        }
        if (hasAppLockPassword && appLockLockRemainingMillis() == 0L && matches("applock", secret)) {
            accept("applock", secret)
            return true
        }
        // Correct secret for a credential that is currently locked out:
        // refuse (lockout still applies) but do not count it as a failed
        // attempt on the other credential, or typing the right master
        // password during its lockout would lock the app-lock password too.
        if (hasMasterPassword && masterLockRemainingMillis() > 0L && matches("master", secret)) return false
        if (hasAppLockPassword && appLockLockRemainingMillis() > 0L && matches("applock", secret)) return false
        if (hasMasterPassword && masterLockRemainingMillis() == 0L) recordFailedAttempt("master")
        if (hasAppLockPassword && appLockLockRemainingMillis() == 0L) recordFailedAttempt("applock")
        return false
    }

    fun appLockLockRemainingMillis(): Long = lockRemainingMillis("applock")

    fun clearAppLockPassword() {
        store.removeStrings(credentialKeys("applock"))
    }

    fun verifyMasterPassword(password: String): Boolean = verify("master", password)
    fun verifyKioskPin(pin: String): Boolean = verify("kiosk", pin)

    /**
     * Verifies a secret against both credentials and reports which one matched.
     * Master wins when the same secret is set for both, so an admin is never
     * downgraded to kiosk rights. A correct kiosk PIN does not count as a
     * failed master attempt (and vice versa): failures are recorded only
     * when the secret matches neither credential, for each unlocked one.
     * Locked credentials are skipped, so one lockout cannot block the other.
     */
    fun verifyMasterOrKiosk(secret: String): PasswordCredential? {
        if (secret.isEmpty()) return null
        if (hasMasterPassword && masterLockRemainingMillis() == 0L && matches("master", secret)) {
            accept("master", secret)
            return PasswordCredential.MASTER
        }
        if (hasKioskPin && kioskLockRemainingMillis() == 0L && matches("kiosk", secret)) {
            accept("kiosk", secret)
            return PasswordCredential.KIOSK
        }
        // Same lockout rule as the app-lock gate: the correct secret for a
        // locked credential is refused but never counts against the other.
        if (hasMasterPassword && masterLockRemainingMillis() > 0L && matches("master", secret)) return null
        if (hasKioskPin && kioskLockRemainingMillis() > 0L && matches("kiosk", secret)) return null
        if (hasMasterPassword && masterLockRemainingMillis() == 0L) recordFailedAttempt("master")
        if (hasKioskPin && kioskLockRemainingMillis() == 0L) recordFailedAttempt("kiosk")
        return null
    }

    /** Milliseconds until master-password attempts are accepted again (0 = not locked). */
    fun masterLockRemainingMillis(): Long = lockRemainingMillis("master")

    /** Milliseconds until kiosk-PIN attempts are accepted again (0 = not locked). */
    fun kioskLockRemainingMillis(): Long = lockRemainingMillis("kiosk")

    fun clearMasterPassword() {
        // Spec: deleting the master password also deletes the kiosk PIN
        // (not vice versa). One atomic update: a crash between separate
        // writes could leave settings/App Center locked with no master
        // password left to open them.
        store.updateAtomically(
            strings = mapOf("app_center_access" to AppCenterAccess.OPEN.name),
            booleans = mapOf("settings_locked" to false),
            removals = credentialKeys("master") + credentialKeys("kiosk"),
        )
    }

    fun clearKioskPin() {
        store.removeStrings(credentialKeys("kiosk"))
    }

    private fun lockKeys(prefix: String): Set<String> = setOf(
        "${prefix}_failed_attempts", "${prefix}_locked_until",
        "${prefix}_lock_duration_ms", "${prefix}_lock_elapsed_start",
        "${prefix}_lock_elapsed_deadline",
    )

    private fun credentialKeys(prefix: String): Set<String> = setOf(
        "${prefix}_salt", "${prefix}_hash", "${prefix}_kdf_version",
    ) + lockKeys(prefix)

    /** Persists one lockout anchored on the monotonic clock. */
    private fun anchorLock(prefix: String, durationMillis: Long) {
        val elapsed = elapsedMillis()
        store.putStrings(
            mapOf(
                // Wall deadline kept only as a legacy/display value;
                // enforcement below never trusts it once an elapsed
                // anchor exists.
                "${prefix}_locked_until" to (nowMillis() + durationMillis).toString(),
                "${prefix}_lock_duration_ms" to durationMillis.toString(),
                "${prefix}_lock_elapsed_start" to elapsed.toString(),
                "${prefix}_lock_elapsed_deadline" to (elapsed + durationMillis).toString(),
            ),
        )
    }

    private fun lockRemainingMillis(prefix: String): Long {
        val duration = store.getString("${prefix}_lock_duration_ms")
            ?.toLongOrNull()?.takeIf { it > 0L }?.coerceAtMost(MAX_LOCK_MILLIS)
        val start = store.getString("${prefix}_lock_elapsed_start")?.toLongOrNull()
        val deadline = store.getString("${prefix}_lock_elapsed_deadline")?.toLongOrNull()
        if (duration != null && start != null && deadline != null) {
            val elapsed = elapsedMillis()
            if (elapsed < start) {
                // elapsedRealtime resets at reboot, so a smaller value
                // than the stored start means the device restarted (or
                // the monotonic origin changed). Time powered off
                // cannot be proven, so fail closed: re-anchor the full
                // lock duration from now. Rebooting therefore never
                // shortens a lockout; at worst a legitimate user waits
                // the same capped duration again (max 15 minutes).
                anchorLock(prefix, duration)
                return duration
            }
            // Wall-clock moves in either direction are irrelevant here.
            return (deadline - elapsed).coerceIn(0L, duration)
        }
        // Legacy lock written before monotonic anchoring: only a wall
        // deadline exists. Cap it, then migrate it to an elapsed anchor
        // on first sight so later clock moves cannot end it early.
        val raw = store.getString("${prefix}_locked_until") ?: return 0L
        val until = raw.toLongOrNull() ?: return 0L
        val remaining = (until - nowMillis()).coerceIn(0L, MAX_LOCK_MILLIS)
        if (remaining > 0L) anchorLock(prefix, remaining)
        return remaining
    }

    private fun recordFailedAttempt(prefix: String) {
        val failures = ((store.getString("${prefix}_failed_attempts")?.toIntOrNull() ?: 0)
            .coerceIn(0, 1_000)) + 1
        store.putStrings(mapOf("${prefix}_failed_attempts" to failures.toString()))
        if (failures >= MAX_FREE_ATTEMPTS) {
            val shift = (failures - MAX_FREE_ATTEMPTS).coerceAtMost(10)
            val lock = (BASE_LOCK_MILLIS shl shift).coerceAtMost(MAX_LOCK_MILLIS)
            anchorLock(prefix, lock)
        }
    }

    private fun resetAttempts(prefix: String) {
        store.removeStrings(lockKeys(prefix))
    }

    fun setSettingsLocked(enabled: Boolean) {
        require(!enabled || hasMasterPassword) { "Set a master password first." }
        store.putBoolean("settings_locked", enabled)
    }

    fun setAppCenterAccess(access: AppCenterAccess) {
        require(access == AppCenterAccess.OPEN || hasMasterPassword) { "Set a master password first." }
        store.putStrings(mapOf("app_center_access" to access.name))
    }

    private fun save(prefix: String, secret: String) {
        val salt = ByteArray(32).also(random::nextBytes)
        // New hash and cleared attempt counters land atomically: resetting
        // attempts first in a separate write would reopen guessing against
        // the old credential if the process died before the new hash saved.
        store.updateAtomically(
            strings = mapOf(
                "${prefix}_salt" to salt.toHex(),
                "${prefix}_hash" to deriveKey(salt, secret).toHex(),
                "${prefix}_kdf_version" to KDF_VERSION,
            ),
            removals = lockKeys(prefix),
        )
    }

    private fun hasCredential(prefix: String): Boolean =
        store.getString("${prefix}_salt") != null && store.getString("${prefix}_hash") != null

    /**
     * True when a stored credential exists but its format is unusable
     * (bad hex, wrong lengths, unknown KDF version). Such a credential
     * can never match; counting guesses against it would only add a
     * pointless lockout on top of a format problem the user cannot wait out.
     */
    private fun credentialMalformed(prefix: String): Boolean {
        val salt = store.getString("${prefix}_salt")?.fromHex() ?: return hasCredential(prefix)
        val expected = store.getString("${prefix}_hash")?.fromHex() ?: return true
        if (salt.size !in 16..64 || expected.size != HASH_BYTES) return true
        val version = store.getString("${prefix}_kdf_version")
        return version != null && version != KDF_VERSION
    }

    private fun verify(prefix: String, secret: String): Boolean {
        // An empty secret can never be valid (setMasterPassword/setKioskPin reject
        // it) and PBKDF2 throws InvalidKeySpecException("password empty") for it,
        // which crashed the app when Confirm was tapped with an empty field
        // (issue #73). Fail closed without counting it as a failed attempt, so an
        // accidental empty tap cannot lock the user out.
        if (secret.isEmpty()) return false
        // No credential set: nothing to guess against, and recording
        // failures would pre-lock a credential that does not exist yet.
        if (!hasCredential(prefix) || credentialMalformed(prefix)) return false
        if (lockRemainingMillis(prefix) > 0L) return false
        val verified = matches(prefix, secret)
        if (verified) {
            accept(prefix, secret)
        } else {
            recordFailedAttempt(prefix)
        }
        return verified
    }

    /** Hash comparison only: no attempt recording, no lockout handling. */
    private fun matches(prefix: String, secret: String): Boolean {
        if (secret.isEmpty()) return false
        val salt = store.getString("${prefix}_salt")?.fromHex() ?: return false
        val expected = store.getString("${prefix}_hash")?.fromHex() ?: return false
        // Legacy salts were not always 32 bytes; rejecting them here would
        // lock out a credential that verified fine before the KDF upgrade.
        if (salt.size !in 16..64 || expected.size != HASH_BYTES) return false
        return try {
            when (store.getString("${prefix}_kdf_version")) {
                KDF_VERSION -> MessageDigest.isEqual(expected, deriveKey(salt, secret))
                null -> MessageDigest.isEqual(expected, legacyDigest(salt, secret))
                else -> false
            }
        } catch (error: InvalidKeySpecException) {
            // Any other PBKDF2 rejection must fail closed, never crash the caller.
            false
        }
    }

    private fun accept(prefix: String, secret: String) {
        resetAttempts(prefix)
        // Migrate a valid legacy SHA-256 credential immediately after successful verification.
        if (store.getString("${prefix}_kdf_version") == null) save(prefix, secret)
    }

    private fun deriveKey(salt: ByteArray, secret: String): ByteArray {
        val spec = PBEKeySpec(secret.toCharArray(), salt, PBKDF2_ITERATIONS, HASH_BYTES * 8)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun legacyDigest(salt: ByteArray, secret: String): ByteArray =
        MessageDigest.getInstance("SHA-256").run {
            update(salt)
            digest(secret.toByteArray(Charsets.UTF_8))
        }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun String.fromHex(): ByteArray? {
        // Accept uppercase hex too: a credential written by another build
        // or restored from backup must not become permanently unverifiable.
        if (length % 2 != 0 || any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
        return ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}
