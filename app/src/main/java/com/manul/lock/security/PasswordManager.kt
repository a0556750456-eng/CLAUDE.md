package com.manul.lock.security

import java.security.MessageDigest
import java.security.SecureRandom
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

class PasswordManager(private val store: PasswordStore) {
    private val random = SecureRandom()

    private companion object {
        const val KDF_VERSION = "2"
        const val PBKDF2_ITERATIONS = 120_000
        const val HASH_BYTES = 32
    }

    val hasMasterPassword: Boolean get() = store.getString("master_salt") != null && store.getString("master_hash") != null
    val hasKioskPin: Boolean get() = store.getString("kiosk_salt") != null && store.getString("kiosk_hash") != null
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

    fun verifyMasterPassword(password: String): Boolean = verify("master", password)
    fun verifyKioskPin(pin: String): Boolean = verify("kiosk", pin)

    /** Removes only the master credential and releases every feature that depends on it. */
    fun removeMasterPassword() {
        store.removeStrings(setOf("master_salt", "master_hash", "master_kdf_version"))
        store.putBoolean("settings_locked", false)
        store.putStrings(mapOf("app_center_access" to AppCenterAccess.OPEN.name))
    }

    /** Removes only the kiosk PIN; the master credential remains untouched. */
    fun removeKioskPin() {
        store.removeStrings(setOf("kiosk_salt", "kiosk_hash", "kiosk_kdf_version"))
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
        store.putStrings(
            mapOf(
                "${prefix}_salt" to salt.toHex(),
                "${prefix}_hash" to deriveKey(salt, secret).toHex(),
                "${prefix}_kdf_version" to KDF_VERSION,
            ),
        )
    }

    private fun verify(prefix: String, secret: String): Boolean {
        val salt = store.getString("${prefix}_salt")?.fromHex() ?: return false
        val expected = store.getString("${prefix}_hash")?.fromHex() ?: return false
        if (salt.size != 32 || expected.size != HASH_BYTES) return false
        val version = store.getString("${prefix}_kdf_version")
        val verified = when (version) {
            KDF_VERSION -> MessageDigest.isEqual(expected, deriveKey(salt, secret))
            null -> MessageDigest.isEqual(expected, legacyDigest(salt, secret))
            else -> false
        }
        // Migrate a valid legacy SHA-256 credential immediately after successful verification.
        if (verified && version == null) save(prefix, secret)
        return verified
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
