package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.SharedPreferences
import android.os.UserManager

/**
 * Reversible block against stopping/disabling Manul from Android Settings
 * (App Info / running-apps screens).
 *
 * Two enforcement layers, either is enough to turn the switch on:
 *  - Device Owner: [UserManager.DISALLOW_APPS_CONTROL] through the manual
 *    restriction ledger, so turning the switch off releases only Manul's
 *    own source and never a restriction set by a schedule, remote manager
 *    or another administrator. Android applies this restriction to app
 *    management in Settings generally, not only to Manul.
 *  - Settings Accessibility service: per-app App Info rules for Manul's own
 *    package (force stop, disable, clear data), best effort like the other
 *    App Info guards.
 *
 * Turning the switch off is always allowed, even if Device Owner or the
 * Accessibility service is gone by then, and restores Manul's own App Info
 * rules to exactly what they were before the block was enabled.
 */
internal object AppStopBlock {

    const val PREF = "block_app_stop_settings"
    private const val RESTORE_ACTIONS_PREF = "block_app_stop_restore_actions"

    /** App Info actions guarded for Manul's own package. */
    private val guardedActions = setOf("force_stop", "disable", "clear_data")

    fun isEnabled(preferences: SharedPreferences): Boolean =
        preferences.getBoolean(PREF, false)

    /** Truly active only when an enforcement layer is actually present. */
    fun isActive(context: Context, preferences: SharedPreferences): Boolean {
        if (!isEnabled(preferences)) return false
        return SettingPolicyEnforcementManager.isManualRestrictionEnabled(
            context,
            UserManager.DISALLOW_APPS_CONTROL,
        ) || isManulAccessibilityServiceEnabled(
            context,
            SettingsAndShadeAccessibilityService::class.java,
        )
    }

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
        if (enabled && !deviceOwner && !accessibility) {
            throw IllegalStateException(
                if (hebrew) {
                    "יש להפעיל את שירות הנגישות של ההגדרות, או להגדיר את מנעול כבעלת המכשיר, לפני הפעלת החסימה."
                } else {
                    "Enable the Settings Accessibility service, or make Manul the Device Owner, before using this block."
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
        try {
            if (enabled && !preferences.contains(RESTORE_ACTIONS_PREF)) {
                // Snapshot once, so disabling restores the exact prior rules
                // instead of clearing rules that existed before this block.
                check(
                    preferences.edit()
                        .putStringSet(RESTORE_ACTIONS_PREF, previousOwnActions)
                        .commit(),
                ) { "Could not remember the previous App Info rules." }
            }
            val targetOwnActions = if (enabled) {
                previousOwnActions + guardedActions
            } else {
                preferences.getStringSet(RESTORE_ACTIONS_PREF, emptySet())
                    .orEmpty()
                    .intersect(guardedActions)
            }
            writeOwnActions(context, preferences, targetOwnActions)
            if (deviceOwner) {
                SettingPolicyEnforcementManager.setManualRestriction(
                    context,
                    UserManager.DISALLOW_APPS_CONTROL,
                    enabled,
                )
                check(
                    SettingPolicyEnforcementManager.isManualRestrictionEnabled(
                        context,
                        UserManager.DISALLOW_APPS_CONTROL,
                    ) == enabled,
                ) {
                    if (hebrew) "Android לא אישר את שינוי חסימת ניהול האפליקציות."
                    else "Android did not apply the app-control restriction."
                }
            }
            check(preferences.edit().putBoolean(PREF, enabled).commit()) {
                "Could not save the app-stop block state."
            }
            if (!enabled) {
                preferences.edit().remove(RESTORE_ACTIONS_PREF).apply()
            }
        } catch (failure: Exception) {
            // Roll back to the exact previous state; never report a block
            // that is only half applied.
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
                preferences.edit().putBoolean(PREF, previousEnabled).commit()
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
