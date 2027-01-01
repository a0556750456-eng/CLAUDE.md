package com.manul.lock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsBackupTest {
    @Test
    fun sensitiveKeysAreNeverBackedUp() {
        listOf(
            "master_password_hash",
            "supabase_access_token",
            "gplay_account_aas_token",
            "gplay_account_email",
            "remote_management_key",
            "manul_remote_chat",
            "frp",
            "frp_snapshot_accounts",
            "camera_restore_disabled",
            "adb_private_key",
            "app_lock_enabled",
            "app_lock_packages",
            "password_settings_locked",
            "protection_list_requires_password",
            "self_protection_consent",
            "guard_settings_apps",
            "setting_policy_manual",
        ).forEach { assertTrue(it, isSensitiveBackupKey(it)) }
    }

    @Test
    fun ordinarySettingsAreBackedUp() {
        listOf(
            "dark_mode",
            "hebrew",
            "watermark_text",
            "dns_filter_keywords",
            "guard_keywords",
            "pinned_apps",
            "camera",
            "bluetooth",
            "app_lock_unlock_mode",
            "app_lock_unlock_timer_minutes",
        ).forEach { assertFalse(it, isSensitiveBackupKey(it)) }
    }

    @Test
    fun oversizedBackupIsRejectedNotTruncated() {
        assertThrows(IllegalArgumentException::class.java) {
            readBackupTextLimited("x".repeat(101).byteInputStream(), maxChars = 100)
        }
        assertEquals(
            "abc",
            readBackupTextLimited("abc".byteInputStream(), maxChars = 100),
        )
        assertThrows(IllegalArgumentException::class.java) {
            decryptSettingsBackup("x".repeat(MAX_BACKUP_CHARS + 1), "password")
        }
    }
}
