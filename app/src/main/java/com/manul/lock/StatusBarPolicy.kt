package com.manul.lock

import android.content.SharedPreferences

internal const val OWNER_HIDE_SETTINGS = "guard_settings_owner_hidden"

internal fun statusBarDisabled(
    preferences: SharedPreferences,
    changedKey: String,
    enabled: Boolean,
): Boolean = listOf(
    "guard_status_bar", "stage9_status_bar_disabled", OWNER_HIDE_SETTINGS,
    // An active kiosk/console/regular launcher mode always keeps the
    // system shade closed; opening Manul through the gate must not
    // reopen it underneath the kiosk.
    "stage9_single_kiosk_active", "stage9_multi_kiosk_active",
    "stage9_console_enabled", "stage9_regular_launcher_active",
).any { key ->
    if (key == changedKey) enabled else preferences.getBoolean(key, false)
}
