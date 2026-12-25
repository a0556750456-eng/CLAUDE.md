package com.manul.lock

import org.junit.Assert.assertFalse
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
        ).forEach { assertFalse(it, isSensitiveBackupKey(it)) }
    }
}
