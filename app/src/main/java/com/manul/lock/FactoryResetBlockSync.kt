package com.manul.lock

import android.content.Context
import android.content.SharedPreferences
import android.os.UserManager

/**
 * The factory-reset block is one switch with two enforcement layers:
 * the Device Owner user restriction (`factory_reset`) and the
 * Accessibility reset-options guard (`guard_reset_options`). Every
 * toggle path (regular settings, Accessibility guards, favorites,
 * launcher profile and remote management) writes both preference keys
 * together through here, so pressing either switch always moves the
 * other one with it.
 */
internal object FactoryResetBlockSync {
    const val PROTECTION_KEY = "factory_reset"
    const val GUARD_KEY = "guard_reset_options"
    val RESTRICTION: String = UserManager.DISALLOW_FACTORY_RESET

    /**
     * Unified desired state. Legacy installs could leave the two keys
     * (or a restriction source) disagreeing — for example the main
     * switch turned off while the Accessibility guard stayed on. The
     * stronger "on" wins until the admin toggles either switch, at
     * which point both are written to the same value.
     */
    fun desired(context: Context, preferences: SharedPreferences): Boolean =
        preferences.getBoolean(PROTECTION_KEY, false) ||
            preferences.getBoolean(GUARD_KEY, false) ||
            restrictionRequested(preferences, SettingRestrictionSource.MANUAL) ||
            restrictionRequested(preferences, SettingRestrictionSource.REMOTE_PROTECTION)

    fun desired(preferences: SharedPreferences): Boolean =
        preferences.getBoolean(PROTECTION_KEY, false) ||
            preferences.getBoolean(GUARD_KEY, false) ||
            restrictionRequested(preferences, SettingRestrictionSource.MANUAL) ||
            restrictionRequested(preferences, SettingRestrictionSource.REMOTE_PROTECTION)

    private fun restrictionRequested(
        preferences: SharedPreferences,
        source: SettingRestrictionSource,
    ): Boolean = RESTRICTION in preferences
        .getStringSet(source.preferenceKey, emptySet()).orEmpty()

    /** Writes both switch keys atomically; throws if the commit fails. */
    fun saveDesired(preferences: SharedPreferences, enabled: Boolean) {
        preferences.edit()
            .putBoolean(PROTECTION_KEY, enabled)
            .putBoolean(GUARD_KEY, enabled)
            .commitChecked("Could not save the factory-reset block state.")
    }

    /**
     * Aligns legacy divergent keys to the unified desired state.
     * Returns the unified value. Restriction sources are left alone:
     * they are enforcement, and the next toggle rewrites them.
     */
    fun reconcileLegacyKeys(
        context: Context,
        preferences: SharedPreferences,
    ): Boolean {
        val unified = desired(context, preferences)
        if (preferences.getBoolean(PROTECTION_KEY, false) != unified ||
            preferences.getBoolean(GUARD_KEY, false) != unified ||
            !preferences.contains(PROTECTION_KEY) ||
            !preferences.contains(GUARD_KEY)
        ) {
            runCatching { saveDesired(preferences, unified) }
        }
        return unified
    }

    fun accessibilityActive(context: Context): Boolean =
        isManulAccessibilityServiceEnabled(
            context, SettingsAndShadeAccessibilityService::class.java,
        )
}
