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
    // Ownership ledger: exactly the guarded actions this block itself
    // added (not ones that already existed or were added manually
    // while it was on), and whether this block itself turned the manual
    // DISALLOW_APPS_CONTROL restriction on. Turning off releases only
    // what the ledger says this block owns, so a manual change made
    // while the block was on, or Device Owner gained/lost meanwhile,
    // never makes disabling wipe somebody else's restriction.
    private const val ADDED_ACTIONS_PREF = "block_app_stop_added_actions"
    private const val RESTRICTION_OWNED_PREF = "block_app_stop_restriction_owned"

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
        val previousAdded = preferences.getStringSet(ADDED_ACTIONS_PREF, null)
            ?.intersect(guardedActions)
        val previousRestrictionOwned =
            preferences.getBoolean(RESTRICTION_OWNED_PREF, false)
        val previousLegacySnapshot = preferences.getStringSet(RESTORE_ACTIONS_PREF, null)
        try {
            if (enabled) {
                // Re-enabling an already-on block keeps the original
                // ledger; only a fresh enable records what it adds.
                val added = if (previousEnabled && previousAdded != null) {
                    previousAdded
                } else {
                    guardedActions - previousOwnActions
                }
                val restrictionOwned = if (previousEnabled && previousAdded != null) {
                    previousRestrictionOwned || (deviceOwner && !previousManualRestriction)
                } else {
                    deviceOwner && !previousManualRestriction
                }
                check(
                    preferences.edit()
                        .putStringSet(ADDED_ACTIONS_PREF, added)
                        .putBoolean(RESTRICTION_OWNED_PREF, restrictionOwned)
                        .commit(),
                ) { "Could not remember the app-stop block ownership." }
                writeOwnActions(context, preferences, previousOwnActions + guardedActions)
                if (deviceOwner) {
                    SettingPolicyEnforcementManager.setManualRestriction(
                        context,
                        UserManager.DISALLOW_APPS_CONTROL,
                        true,
                    )
                    check(
                        SettingPolicyEnforcementManager.isManualRestrictionEnabled(
                            context,
                            UserManager.DISALLOW_APPS_CONTROL,
                        ),
                    ) {
                        if (hebrew) "Android לא אישר את שינוי חסימת ניהול האפליקציות."
                        else "Android did not apply the app-control restriction."
                    }
                }
                check(preferences.edit().putBoolean(PREF, true).commit()) {
                    "Could not save the app-stop block state."
                }
            } else {
                // Remove only the actions this block added. Actions the
                // user added manually while it was on (or that existed
                // before) stay. Legacy installs have only the old
                // pre-enable snapshot: what the block added then is
                // guarded-minus-snapshot.
                val added = previousAdded
                    ?: (guardedActions - previousLegacySnapshot.orEmpty())
                writeOwnActions(context, preferences, previousOwnActions - added)
                // Release the manual restriction only if this block
                // turned it on. If Device Owner was gained meanwhile,
                // the restriction may belong to the user/remote manager;
                // if it was lost, turning off still succeeds and the
                // ownership flag is kept so a later restore can release
                // it if ownership returns.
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
                        if (hebrew) "Android לא אישר את הסרת חסימת ניהול האפליקציות."
                        else "Android did not release the app-control restriction."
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
            // Roll back to the exact previous state, ledger included;
            // never report a block that is only half applied, and never
            // leave a stale ledger for the next enable to inherit.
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
