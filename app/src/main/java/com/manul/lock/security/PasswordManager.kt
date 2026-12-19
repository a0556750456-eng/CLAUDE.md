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
}

enum class AppCenterAccess { OPEN, UPDATES_ONLY, LOCKED }

/** Which credential matched, for gates where master and kiosk have different rights. */
enum class PasswordCredential { MASTER, KIOSK }

class PasswordManager(
    private val store: PasswordStore,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val random = SecureRandom()

    private companion object {
        const val KDF_VERSION = "2"
        const val PBKDF2_ITERATIONS = 120_000
        const val HASH_BYTES = 32
        const val MAX_FREE_ATTEMPTS = 5
        const val BASE_LOCK_MILLIS = 30_000L
        const val MAX_LOCK_MILLIS = 15 * 60_000L
    }

    val hasMasterPassword: Boolean get() = store.getString("master_salt") != null && store.getString("master_hash") != null
    val hasKioskPin: Boolean get() = store.getString("kiosk_salt") != null && store.getString("kiosk_hash") != null
    val hasAppLockPassword: Boolean get() = store.getString("applock_salt") != null && store.getString("applock_hash") != null
    val settingsLocked: Boolean get() = store.getBoolean("settings_locked")
    val appCenterAccess: AppCenterAccess
        get() = when (store.getString("app_center_access")) {
            null, AppCenterAccess.OPEN.name -> AppCenterAccess.OPEN
            AppCenterAccess.UPDATES_ONLY.name -> AppCenterAccess.UPDATES_ONLY
            else -> AppCenterAccess.LOCKED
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
        if (hasMasterPassword && masterLockRemainingMillis() == 0L) recordFailedAttempt("master")
        if (hasKioskPin && kioskLockRemainingMillis() == 0L) recordFailedAttempt("kiosk")
        return null
    }

    /** Milliseconds until master-password attempts are accepted again (0 = not locked). */
    fun masterLockRemainingMillis(): Long = lockRemainingMillis("master")

    /** Milliseconds until kiosk-PIN attempts are accepted again (0 = not locked). */
    fun kioskLockRemainingMillis(): Long = lockRemainingMillis("kiosk")

    fun clearMasterPassword() {
        // Spec: deleting the master password also deletes the kiosk PIN (not vice versa).
        store.removeStrings(credentialKeys("master") + credentialKeys("kiosk"))
        store.putBoolean("settings_locked", false)
        store.putStrings(mapOf("app_center_access" to AppCenterAccess.OPEN.name))
    }

    fun clearKioskPin() {
        store.removeStrings(credentialKeys("kiosk"))
    }

    private fun credentialKeys(prefix: String): Set<String> = setOf(
        "${prefix}_salt", "${prefix}_hash", "${prefix}_kdf_version",
        "${prefix}_failed_attempts", "${prefix}_locked_until",
    )

    private fun lockRemainingMillis(prefix: String): Long {
        val until = store.getString("${prefix}_locked_until")?.toLongOrNull() ?: return 0L
        return (until - nowMillis()).coerceAtLeast(0L)
    }

    private fun recordFailedAttempt(prefix: String) {
        val failures = (store.getString("${prefix}_failed_attempts")?.toIntOrNull() ?: 0) + 1
        val values = mutableMapOf("${prefix}_failed_attempts" to failures.toString())
        if (failures >= MAX_FREE_ATTEMPTS) {
            val shift = (failures - MAX_FREE_ATTEMPTS).coerceAtMost(10)
            val lock = (BASE_LOCK_MILLIS shl shift).coerceAtMost(MAX_LOCK_MILLIS)
            values["${prefix}_locked_until"] = (nowMillis() + lock).toString()
        }
        store.putStrings(values)
    }

    private fun resetAttempts(prefix: String) {
        store.removeStrings(setOf("${prefix}_failed_attempts", "${prefix}_locked_until"))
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
        resetAttempts(prefix)
        val salt = ByteArray(32).also(random::nextBytes)
        store.putStrings(
            mapOf(
                "${prefix}_salt" to salt.toHex(),
                "${prefix}_hash" to deriveKey(salt, secret).toHex(),
                "${prefix}_kdf_version" to KDF_VERSION,
            ),
        )
    }

    private fun verify(prefix: String, secret: String): Boolean {
        // An empty secret can never be valid (setMasterPassword/setKioskPin reject
        // it) and PBKDF2 throws InvalidKeySpecException("password empty") for it,
        // which crashed the app when Confirm was tapped with an empty field
        // (issue #73). Fail closed without counting it as a failed attempt, so an
        // accidental empty tap cannot lock the user out.
        if (secret.isEmpty()) return false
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
        val salt = store.getString("${prefix}_salt")?.fromHex() ?: return false
        val expected = store.getString("${prefix}_hash")?.fromHex() ?: return false
        if (salt.size != 32 || expected.size != HASH_BYTES) return false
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
        if (length % 2 != 0 || any { it !in '0'..'9' && it !in 'a'..'f' }) return null
        return ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}
