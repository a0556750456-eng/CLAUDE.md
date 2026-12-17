package com.manul.lock.security

import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class PasswordManagerTest {
    private class MemoryStore : PasswordStore {
        val values = mutableMapOf<String, String>()
        override fun getString(key: String) = values[key]
        override fun getBoolean(key: String) = values[key] == "true"
        override fun putStrings(values: Map<String, String>) { this.values.putAll(values) }
        override fun putBoolean(key: String, value: Boolean) { values[key] = value.toString() }
    }

    private val store = MemoryStore()
    private val manager = PasswordManager(store)

    @Test fun defaultsAreUnprotectedAndHaveNoPassword() {
        assertFalse(manager.settingsLocked)
        assertEquals(AppCenterAccess.OPEN, manager.appCenterAccess)
        assertFalse(manager.hasMasterPassword)
        assertFalse(manager.hasKioskPin)
        assertFalse(manager.verifyMasterPassword("0000"))
        assertFalse(manager.verifyKioskPin("0000"))
        assertThrows(IllegalArgumentException::class.java) { manager.setSettingsLocked(true) }
        assertThrows(IllegalArgumentException::class.java) { manager.setAppCenterAccess(AppCenterAccess.UPDATES_ONLY) }
    }

    @Test fun masterRequiresDoubleEntryAndRejectsWrongPassword() {
        assertThrows(IllegalArgumentException::class.java) { manager.setMasterPassword("admin", "different") }
        assertThrows(IllegalArgumentException::class.java) { manager.setMasterPassword("", "") }
        manager.setMasterPassword("secret", "secret")
        assertTrue(manager.verifyMasterPassword("secret"))
        assertFalse(manager.verifyMasterPassword("wrong"))
        assertFalse(store.values.values.contains("secret"))
        assertEquals("2", store.values["master_kdf_version"])
        assertEquals(32, store.values["master_salt"]?.hexBytes()?.size)
        assertEquals(32, store.values["master_hash"]?.hexBytes()?.size)
        val oldSalt = store.values["master_salt"]
        manager.setMasterPassword("secret", "secret")
        assertNotEquals(oldSalt, store.values["master_salt"])
        manager.setSettingsLocked(true)
        manager.setAppCenterAccess(AppCenterAccess.LOCKED)
        assertTrue(PasswordManager(store).settingsLocked)
        assertEquals(AppCenterAccess.LOCKED, PasswordManager(store).appCenterAccess)
    }

    @Test fun kioskPinIsSeparateAndMustBeAtLeastFourDigits() {
        listOf("", "123", "12a4", "１２３４").forEach { pin ->
            assertThrows(IllegalArgumentException::class.java) { manager.setKioskPin(pin, pin) }
        }
        assertThrows(IllegalArgumentException::class.java) { manager.setKioskPin("1234", "4321") }
        manager.setMasterPassword("master", "master")
        manager.setKioskPin("1234", "1234")
        assertTrue(manager.verifyKioskPin("1234"))
        assertFalse(manager.verifyKioskPin("4321"))
        assertFalse(manager.verifyMasterPassword("1234"))
        assertFalse(manager.verifyKioskPin("master"))
        assertEquals("2", store.values["kiosk_kdf_version"])
    }

    @Test fun validLegacySha256CredentialMigratesAfterSuccessfulVerification() {
        val salt = ByteArray(32) { it.toByte() }
        store.values["master_salt"] = salt.toHexString()
        store.values["master_hash"] = legacyDigest(salt, "legacy-secret").toHexString()

        assertTrue(manager.verifyMasterPassword("legacy-secret"))

        assertEquals("2", store.values["master_kdf_version"])
        assertTrue(manager.verifyMasterPassword("legacy-secret"))
        assertFalse(manager.verifyMasterPassword("incorrect"))
    }

    @Test fun failedLegacyVerificationDoesNotRewriteCredential() {
        val salt = ByteArray(32) { (it + 1).toByte() }
        val oldHash = legacyDigest(salt, "correct-secret").toHexString()
        store.values["master_salt"] = salt.toHexString()
        store.values["master_hash"] = oldHash

        assertFalse(manager.verifyMasterPassword("wrong-secret"))
        assertNull(store.values["master_kdf_version"])
        assertEquals(oldHash, store.values["master_hash"])
    }

    @Test fun unsupportedKdfVersionFailsClosed() {
        manager.setMasterPassword("secret", "secret")
        store.values["master_kdf_version"] = "999"
        assertFalse(manager.verifyMasterPassword("secret"))
    }

    @Test fun invalidStoredCredentialFailsClosed() {
        manager.setMasterPassword("secret", "secret")
        store.values["master_hash"] = "not-hex"
        assertFalse(manager.verifyMasterPassword("secret"))
        store.values.remove("master_salt")
        assertFalse(manager.verifyMasterPassword("secret"))
    }

    private fun legacyDigest(salt: ByteArray, secret: String): ByteArray =
        MessageDigest.getInstance("SHA-256").run {
            update(salt)
            digest(secret.toByteArray(Charsets.UTF_8))
        }

    private fun ByteArray.toHexString(): String =
        joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun String.hexBytes(): ByteArray =
        chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
