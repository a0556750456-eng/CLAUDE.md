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
        override fun removeStrings(keys: Set<String>) { keys.forEach(values::remove) }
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
        // Updates are never password-gated: legacy LOCKED is stored and
        // read back as UPDATES_ONLY (only management stays protected).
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

    @Test fun removingMasterPasswordAlsoClearsKioskPinAndResetsPasswordGates() {
        manager.setMasterPassword("master", "master")
        manager.setKioskPin("1234", "1234")
        manager.setSettingsLocked(true)
        manager.setAppCenterAccess(AppCenterAccess.LOCKED)

        manager.clearMasterPassword()

        assertFalse(manager.hasMasterPassword)
        assertFalse(manager.hasKioskPin)
        assertFalse(manager.settingsLocked)
        assertEquals(AppCenterAccess.OPEN, manager.appCenterAccess)
        assertFalse(manager.verifyMasterPassword("master"))
        assertFalse(manager.verifyKioskPin("1234"))
    }

    @Test fun repeatedFailuresLockAttemptsWithBackoffAndSuccessResets() {
        var now = 1_000_000L
        var elapsed = 500_000L
        val timed = PasswordManager(store, { now }, { elapsed })
        timed.setMasterPassword("secret", "secret")
        repeat(5) { assertFalse(timed.verifyMasterPassword("wrong")) }
        assertTrue(timed.masterLockRemainingMillis() > 0L)
        assertFalse(timed.verifyMasterPassword("secret"))
        elapsed += 31_000L
        assertEquals(0L, timed.masterLockRemainingMillis())
        assertTrue(timed.verifyMasterPassword("secret"))
        repeat(4) { assertFalse(timed.verifyMasterPassword("wrong")) }
        assertEquals(0L, timed.masterLockRemainingMillis())
        assertTrue(timed.verifyMasterPassword("secret"))
    }

    @Test fun wallClockJumpDoesNotEndLockout() {
        var now = 1_000_000L
        var elapsed = 500_000L
        val timed = PasswordManager(store, { now }, { elapsed })
        timed.setMasterPassword("secret", "secret")
        repeat(5) { assertFalse(timed.verifyMasterPassword("wrong")) }
        // Attacker advances the phone clock by a day: still locked,
        // because only monotonic elapsed time counts.
        now += 24 * 60 * 60_000L
        assertTrue(timed.masterLockRemainingMillis() > 0L)
        assertFalse(timed.verifyMasterPassword("secret"))
        // Moving it backwards must not stretch the lock either.
        now -= 48 * 60 * 60_000L
        assertTrue(timed.masterLockRemainingMillis() in 1L..30_000L)
        elapsed += 31_000L
        assertEquals(0L, timed.masterLockRemainingMillis())
        assertTrue(timed.verifyMasterPassword("secret"))
    }

    @Test fun rebootReanchorsFullLockoutInsteadOfClearingIt() {
        var now = 1_000_000L
        var elapsed = 900_000L
        val timed = PasswordManager(store, { now }, { elapsed })
        timed.setMasterPassword("secret", "secret")
        repeat(5) { assertFalse(timed.verifyMasterPassword("wrong")) }
        // Reboot: elapsedRealtime restarts near zero and the wall clock
        // may also have been moved. The lock restarts in full.
        elapsed = 10_000L
        now += 24 * 60 * 60_000L
        assertEquals(30_000L, timed.masterLockRemainingMillis())
        assertFalse(timed.verifyMasterPassword("secret"))
        elapsed += 31_000L
        assertEquals(0L, timed.masterLockRemainingMillis())
        assertTrue(timed.verifyMasterPassword("secret"))
    }

    @Test fun legacyWallClockLockMigratesToMonotonicAnchor() {
        var now = 1_000_000L
        var elapsed = 500_000L
        val timed = PasswordManager(store, { now }, { elapsed })
        timed.setMasterPassword("secret", "secret")
        // Simulate a lock written by an older build: wall deadline only.
        store.values["master_locked_until"] = (now + 30_000L).toString()
        assertEquals(30_000L, timed.masterLockRemainingMillis())
        now += 24 * 60 * 60_000L
        assertTrue(timed.masterLockRemainingMillis() > 0L)
        elapsed += 31_000L
        assertEquals(0L, timed.masterLockRemainingMillis())
    }

    @Test fun removingKioskPinLeavesMasterPasswordIntact() {
        manager.setMasterPassword("master", "master")
        manager.setKioskPin("1234", "1234")

        manager.clearKioskPin()

        assertTrue(manager.hasMasterPassword)
        assertFalse(manager.hasKioskPin)
        assertTrue(manager.verifyMasterPassword("master"))
        assertFalse(manager.verifyKioskPin("1234"))
    }

    @Test fun invalidStoredCredentialFailsClosed() {
        manager.setMasterPassword("secret", "secret")
        store.values["master_hash"] = "not-hex"
        assertFalse(manager.verifyMasterPassword("secret"))
        store.values.remove("master_salt")
        assertFalse(manager.verifyMasterPassword("secret"))
    }

    @Test fun newCredentialsUseVersionedPbkdf2Storage() {
        manager.setMasterPassword("secret", "secret")

        assertEquals("2", store.values["master_kdf_version"])
        assertEquals(32, store.values["master_salt"]?.hexBytes()?.size)
        assertEquals(32, store.values["master_hash"]?.hexBytes()?.size)
        assertTrue(manager.verifyMasterPassword("secret"))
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

    private fun legacyDigest(salt: ByteArray, secret: String): ByteArray =
        java.security.MessageDigest.getInstance("SHA-256").run {
            update(salt)
            digest(secret.toByteArray(Charsets.UTF_8))
        }

    private fun ByteArray.toHexString(): String =
        joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun String.hexBytes(): ByteArray =
        chunked(2).map { it.toInt(16).toByte() }.toByteArray()

}
