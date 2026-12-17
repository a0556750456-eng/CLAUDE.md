package com.manul.lock.security

import org.junit.Assert.*
import org.junit.Test

class PasswordManagerTest {
    private class MemoryStore : PasswordStore {
        val values = mutableMapOf<String, String>()
        override fun getString(key: String) = values[key]
        override fun getBoolean(key: String) = values[key] == "true"
        override fun putStrings(values: Map<String, String>) { this.values.putAll(values) }
        override fun putBoolean(key: String, value: Boolean) { values[key] = value.toString() }
        override fun removeMasterCredential() {
            listOf("master_salt", "master_hash", "master_kdf_version", "kiosk_salt", "kiosk_hash", "kiosk_kdf_version").forEach(values::remove)
            values["settings_locked"] = "false"
            values["app_center_access"] = AppCenterAccess.OPEN.name
            values["protection_list_requires_password"] = "false"
        }
        override fun removeKioskCredential() {
            listOf("kiosk_salt", "kiosk_hash", "kiosk_kdf_version").forEach(values::remove)
        }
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
    }

    @Test fun legacySha256CredentialMigratesAfterSuccessfulVerification() {
        val salt = ByteArray(32) { it.toByte() }
        val legacyHash = java.security.MessageDigest.getInstance("SHA-256").run {
            update(salt)
            digest("old-secret".toByteArray(Charsets.UTF_8))
        }.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        store.values["master_salt"] = salt.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        store.values["master_hash"] = legacyHash

        assertTrue(manager.verifyMasterPassword("old-secret"))
        assertEquals("2", store.values["master_kdf_version"])
        assertNotEquals(legacyHash, store.values["master_hash"])
        assertTrue(manager.verifyMasterPassword("old-secret"))
        assertFalse(manager.verifyMasterPassword("wrong"))
    }

    @Test fun deletingMasterPasswordAlsoDeletesKioskPinAndReleasesLocks() {
        manager.setMasterPassword("master", "master")
        manager.setKioskPin("1234", "1234")
        manager.setSettingsLocked(true)
        manager.setAppCenterAccess(AppCenterAccess.LOCKED)

        manager.removeMasterPassword()

        assertFalse(manager.hasMasterPassword)
        assertFalse(manager.hasKioskPin)
        assertFalse(manager.settingsLocked)
        assertEquals(AppCenterAccess.OPEN, manager.appCenterAccess)
        assertFalse(manager.verifyKioskPin("1234"))
        assertFalse(manager.verifyMasterPassword("master"))
    }

    @Test fun deletingKioskPinLeavesMasterPasswordAndLocksUntouched() {
        manager.setMasterPassword("master", "master")
        manager.setKioskPin("1234", "1234")
        manager.setSettingsLocked(true)
        manager.setAppCenterAccess(AppCenterAccess.UPDATES_ONLY)

        manager.removeKioskPin()

        assertTrue(manager.hasMasterPassword)
        assertFalse(manager.hasKioskPin)
        assertTrue(manager.settingsLocked)
        assertEquals(AppCenterAccess.UPDATES_ONLY, manager.appCenterAccess)
        assertTrue(manager.verifyMasterPassword("master"))
    }

    @Test fun invalidStoredCredentialFailsClosed() {
        manager.setMasterPassword("secret", "secret")
        store.values["master_hash"] = "not-hex"
        assertFalse(manager.verifyMasterPassword("secret"))
        store.values.remove("master_salt")
        assertFalse(manager.verifyMasterPassword("secret"))
    }
}
