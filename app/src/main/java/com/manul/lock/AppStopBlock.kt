package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.SharedPreferences
import android.os.UserManager

/**
 * Protects Manul's own App Info screen only.
 *
 * DISALLOW_APPS_CONTROL is deliberately not enabled here: Android applies it
 * to app management globally, which also prevents managing unrelated apps.
 * The Settings Accessibility service supplies the package-scoped guard.
 *
 * Older versions could own a global DISALLOW_APPS_CONTROL restriction. When
 * this block is next enabled or disabled, release only that legacy restriction
 * if the ownership ledger proves that Manul added it. Other policy sources are
 * left untouched.
 */
internal object AppStopBlock {

    const val PREF = "block_app_stop_settings"
    private const val RESTORE_ACTIONS_PREF = "block_app_stop_restore_actions"
    private const val ADDED_ACTIONS_PREF = "block_app_stop_added_actions"
    private const val RESTRICTION_OWNED_PREF = "block_app_stop_restriction_owned"

    /** App Info actions guarded for Manul's own package. */
    private val guardedActions = setOf("force_stop", "disable", "clear_data")

    fun isEnabled(preferences: SharedPreferences): Boolean =
        preferences.getBoolean(PREF, false)

    /** Active only when the package-scoped Accessibility guard is available. */
    fun isActive(context: Context, preferences: SharedPreferences): Boolean =
        isEnabled(preferences) && isManulAccessibilityServiceEnabled(
            context,
            SettingsAndShadeAccessibilityService::class.java,
        )

    fun setEnabled(
        context: Context,
        preferences: SharedPreferences,
        enabled: Boolean,
        hebrew: Boolean = false,
    ) {
        val devicePolicyManager =
            context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val deviceOwner = devicePolicyManager.isDeviceOwnerApp(context.packageName)
        val accessibility = isManulAccessibilityServiceEnabled(
            context,
            SettingsAndShadeAccessibilityService::class.java,
        )
        if (enabled && !accessibility) {
            throw IllegalStateException(
                if (hebrew) {
                    "כדי להגן על מנעול בלבד, יש להפעיל את שירות הנגישות של ההגדרות. לא תופעל חסימה כללית של ניהול אפליקציות."
                } else {
                    "Enable the Settings Accessibility service to protect Manul only. A global app-management restriction will not be enabled."
                },
            )
        }

        val previousEnabled = isEnabled(preferences)
        val previousOwnActions = ownActions(context, preferences)
        val previousManualRestriction = deviceOwner &&
            SettingPolicyEnforcementManager.isManualRestrictionEnabled(
                context,
                UserManager.DISALLOW_APPS_CONTROL,
            )
        val previousAdded = preferences.getStringSet(ADDED_ACTIONS_PREF, null)
            ?.intersect(guardedActions)
        val previousRestrictionOwned =
            preferences.getBoolean(RESTRICTION_OWNED_PREF, false)
        val previousLegacySnapshot = preferences.getStringSet(RESTORE_ACTIONS_PREF, null)

        try {
            if (enabled) {
                // Preserve the original snapshot across repeated enable calls.
                val added = if (previousEnabled && previousAdded != null) {
                    previousAdded
                } else {
                    guardedActions - previousOwnActions
                }
                writeOwnActions(context, preferences, previousOwnActions + guardedActions)

                // Migrate old installations: release only the global policy
                // that an earlier version explicitly recorded as its own.
                var restrictionOwned = previousRestrictionOwned
                if (restrictionOwned && deviceOwner) {
                    SettingPolicyEnforcementManager.setManualRestriction(
                        context,
                        UserManager.DISALLOW_APPS_CONTROL,
                        false,
                    )
                    check(
                        !SettingPolicyEnforcementManager.isManualRestrictionEnabled(
                            context,
                            UserManager.DISALLOW_APPS_CONTROL,
                        ),
                    ) {
                        if (hebrew) "לא ניתן לשחרר את חסימת ניהול האפליקציות הכללית הישנה."
                        else "Could not release the legacy global app-management restriction."
                    }
                    restrictionOwned = false
                }

                check(
                    preferences.edit()
                        .putStringSet(ADDED_ACTIONS_PREF, added)
                        .putBoolean(RESTRICTION_OWNED_PREF, restrictionOwned)
                        .putBoolean(PREF, true)
                        .commit(),
                ) { "Could not save the app-stop block state." }
            } else {
                // Remove only the rules this block added. Rules that existed
                // before it, or were added manually later, remain untouched.
                val added = previousAdded
                    ?: (guardedActions - previousLegacySnapshot.orEmpty())
                writeOwnActions(context, preferences, previousOwnActions - added)

                // Release an old global restriction only when this feature's
                // ledger proves ownership. Never clear another admin/source.
                var restrictionOwned = previousRestrictionOwned
                if (restrictionOwned && deviceOwner) {
                    SettingPolicyEnforcementManager.setManualRestriction(
                        context,
                        UserManager.DISALLOW_APPS_CONTROL,
                        false,
                    )
                    check(
                        !SettingPolicyEnforcementManager.isManualRestrictionEnabled(
                            context,
                            UserManager.DISALLOW_APPS_CONTROL,
                        ),
                    ) {
                        if (hebrew) "לא ניתן לשחרר את חסימת ניהול האפליקציות הכללית הישנה."
                        else "Could not release the legacy global app-management restriction."
                    }
                    restrictionOwned = false
                }

                check(
                    preferences.edit()
                        .putBoolean(PREF, false)
                        .remove(ADDED_ACTIONS_PREF)
                        .remove(RESTORE_ACTIONS_PREF)
                        .putBoolean(RESTRICTION_OWNED_PREF, restrictionOwned)
                        .commit(),
                ) { "Could not save the app-stop block state." }
            }
        } catch (failure: Exception) {
            // Restore this feature's exact previous state if any step fails.
            runCatching { writeOwnActions(context, preferences, previousOwnActions) }
            if (deviceOwner) {
                runCatching {
                    SettingPolicyEnforcementManager.setManualRestriction(
                        context,
                        UserManager.DISALLOW_APPS_CONTROL,
                        previousManualRestriction,
                    )
                }
            }
            runCatching {
                val editor = preferences.edit()
                    .putBoolean(PREF, previousEnabled)
                    .putBoolean(RESTRICTION_OWNED_PREF, previousRestrictionOwned)
                if (previousAdded == null) editor.remove(ADDED_ACTIONS_PREF)
                else editor.putStringSet(ADDED_ACTIONS_PREF, previousAdded)
                if (previousLegacySnapshot == null) editor.remove(RESTORE_ACTIONS_PREF)
                else editor.putStringSet(RESTORE_ACTIONS_PREF, previousLegacySnapshot)
                editor.commit()
            }
            throw failure
        }
    }

    private fun ownActions(context: Context, preferences: SharedPreferences): Set<String> =
        guardedActions.filterTo(mutableSetOf()) { action ->
            context.packageName in preferences
                .getStringSet(ParentalControlPreferences.SETTINGS_PREFIX + action, emptySet())
                .orEmpty()
        }

    private fun writeOwnActions(
        context: Context,
        preferences: SharedPreferences,
        ownActions: Set<String>,
    ) {
        val editor = preferences.edit()
        guardedActions.forEach { action ->
            val key = ParentalControlPreferences.SETTINGS_PREFIX + action
            val packages = preferences.getStringSet(key, emptySet()).orEmpty().toMutableSet()
            if (action in ownActions) packages += context.packageName
            else packages -= context.packageName
            editor.putStringSet(key, packages)
        }
        check(editor.commit()) { "Could not save the App Info rules." }
    }
}
