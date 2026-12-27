package com.manul.lock

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteManagementSafetyTest {

    @Test
    fun connectivityAndAccountProtectionsCannotBeEnabledRemotely() {
        listOf(
            "wifi_lock", "wifi_allowlist", "mobile_data", "mobile_networks",
            "vpn", "private_dns", "modify_accounts", "remove_user",
            "remove_work_profile", "credentials", "frp",
        ).forEach { key ->
            assertTrue(key, RemoteManagementSafety.protectionEnableBlocked(key, enabled = true))
            // Turning an already-enabled restriction off is the rescue path.
            assertFalse(key, RemoteManagementSafety.protectionEnableBlocked(key, enabled = false))
            assertNotNull(
                key,
                RemoteManagementSafety.stagedCommandRefusal(
                    "protection_toggle",
                    JSONObject().put("key", key).put("enabled", true),
                    hebrew = true,
                ),
            )
            assertNull(
                key,
                RemoteManagementSafety.stagedCommandRefusal(
                    "protection_toggle",
                    JSONObject().put("key", key).put("enabled", false),
                    hebrew = true,
                ),
            )
        }
    }

    @Test
    fun networkMirrorSettingsCannotBeEnabledRemotely() {
        listOf("dns_master", "dns_full_traffic", "dns_strict_netfree", "dns_always_on")
            .forEach { settingId ->
                assertTrue(settingId, RemoteManagementSafety.mirrorEnableBlocked(settingId, true))
                assertFalse(settingId, RemoteManagementSafety.mirrorEnableBlocked(settingId, false))
                assertNotNull(
                    settingId,
                    RemoteManagementSafety.stagedCommandRefusal(
                        "setting_value",
                        JSONObject().put("setting_id", settingId).put("value", true),
                        hebrew = false,
                    ),
                )
            }
        // SafeSearch / hotspot filtering do not cut the device's own
        // management connection and stay editable.
        assertFalse(RemoteManagementSafety.mirrorEnableBlocked("dns_safe_search", true))
        assertFalse(RemoteManagementSafety.mirrorEnableBlocked("dns_block_hotspot", true))
    }

    @Test
    fun disconnectAndDeleteCommandsAreRefusedBeforeStaging() {
        listOf(
            "unlink_approve", "unlink", "sign_out", "delete_account",
            "delete_device", "remote_service_stop", "wipe_device",
        ).forEach { command ->
            assertNotNull(
                command,
                RemoteManagementSafety.stagedCommandRefusal(command, JSONObject(), hebrew = true),
            )
        }
        assertNotNull(
            RemoteManagementSafety.stagedCommandRefusal(
                "restriction",
                JSONObject().put("value", "wifi:block"),
                hebrew = true,
            ),
        )
        assertNull(
            RemoteManagementSafety.stagedCommandRefusal(
                "restriction",
                JSONObject().put("value", "wifi:allow"),
                hebrew = true,
            ),
        )
    }

    @Test
    fun essentialAppsCannotBeHiddenOrSuspendedRemotely() {
        listOf("com.manul.lock", "com.android.settings", "com.google.android.gms")
            .forEach { packageName ->
                assertNotNull(
                    packageName,
                    RemoteManagementSafety.stagedCommandRefusal(
                        "app_control",
                        JSONObject().put("package_name", packageName).put("operation", "hide"),
                        hebrew = false,
                    ),
                )
                assertNull(
                    packageName,
                    RemoteManagementSafety.stagedCommandRefusal(
                        "app_control",
                        JSONObject().put("package_name", packageName).put("operation", "unhide"),
                        hebrew = false,
                    ),
                )
            }
    }

    @Test
    fun mirrorCategoriesMatchOriginalSettingsOrderAndKeepFrpOffHome() {
        assertEquals(
            listOf(
                "network", "dns", "system", "accessibility", "communications",
                "apps", "kiosk", "protection", "schedules",
            ),
            remoteMirrorCategories.map { it.id },
        )
        assertTrue(remoteMirrorCategories.none { it.id == "frp" })
        assertEquals("category:system", RemoteMirrorDestination.category("system"))
        assertEquals("system", RemoteMirrorDestination.categoryId("category:system"))
        assertNull(RemoteMirrorDestination.categoryId(RemoteMirrorDestination.HOME))
    }
}
