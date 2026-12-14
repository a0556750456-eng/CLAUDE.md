package com.manul.lock

import android.content.SharedPreferences

internal const val OWNER_HIDE_SETTINGS = "guard_settings_owner_hidden"

internal fun statusBarDisabled(
    preferences: SharedPreferences,
    changedKey: String,
    enabled: Boolean,
): Boolean = listOf("guard_status_bar", "stage9_status_bar_disabled", OWNER_HIDE_SETTINGS).any { key ->
    if (key == changedKey) enabled else preferences.getBoolean(key, false)
}
