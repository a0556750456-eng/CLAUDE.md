package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.Bundle
import android.os.UserManager

internal enum class SettingRestrictionSource(val preferenceKey: String) {
    MANUAL("setting_policy_manual"),
    PRESET("setting_policy_preset"),
}

internal val presetSettingRestrictionOptions = listOf(
    UserManager.DISALLOW_CONFIG_WIFI to "Wi-Fi settings",
    UserManager.DISALLOW_CONFIG_BLUETOOTH to "Bluetooth settings",
    UserManager.DISALLOW_CONFIG_DATE_TIME to "Date and time settings",
)

internal object SettingPolicyEnforcementManager {
    private const val TAG = "ManulSettingPolicy"
    private const val INITIALIZED_KEY = "setting_policy_initialized"
    private const val MANAGED_KEY = "setting_policy_managed"

    @Synchronized
    fun setManualRestriction(context: Context, restriction: String, enabled: Boolean) {
        require(restriction.isNotBlank())
        val app = context.applicationContext as ManulApplication
        val preferences = app.securePreferences
        initialize(context, preferences)
        val manual = sourceRestrictions(preferences, SettingRestrictionSource.MANUAL).toMutableSet()
        if (enabled) manual += restriction else manual -= restriction
        setSourceRestrictions(context, SettingRestrictionSource.MANUAL, manual)
    }

    @Synchronized
    fun setSourceRestrictions(context: Context, source: SettingRestrictionSource, restrictions: Set<String>) {
        require(restrictions.none(String::isBlank))
        val app = context.applicationContext as ManulApplication
        val preferences = app.securePreferences
        initialize(context, preferences)
        check(preferences.edit().putStringSet(source.preferenceKey, restrictions.toSet()).commit()) {
            "Could not persist ${source.name} setting restrictions."
        }
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!dpm.isDeviceOwnerApp(context.packageName)) {
            if (restrictions.isNotEmpty()) app.recordLog("ERROR", "הגבלות הגדרות במסלולים דורשות הרשאת Device Owner.")
            return
        }
        reconcile(context, preferences)
    }

    @Synchronized
    private fun reconcile(context: Context, preferences: android.content.SharedPreferences) {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!dpm.isDeviceOwnerApp(context.packageName)) return
        val admin = manulAdminComponent(context)
        initialize(context, preferences)
        val desired = resolveMostRestrictiveRestrictions(
            SettingRestrictionSource.values().map { sourceRestrictions(preferences, it) },
        )
        val managed = preferences.getStringSet(MANAGED_KEY, emptySet()).orEmpty().toMutableSet()
        managed += desired
        for (restriction in managed) {
            val enabled = restriction in desired
            val current = dpm.getUserRestrictions(admin).getBoolean(restriction, false)
            if (current != enabled) {
                if (enabled) dpm.addUserRestriction(admin, restriction)
                else dpm.clearUserRestriction(admin, restriction)
            }
            check(dpm.getUserRestrictions(admin).getBoolean(restriction, false) == enabled) {
                "Android did not apply setting restriction $restriction."
            }
        }
        check(preferences.edit().putStringSet(MANAGED_KEY, managed).commit()) {
            "Could not persist managed setting restrictions."
        }
    }

    private fun initialize(context: Context, preferences: android.content.SharedPreferences) {
        if (preferences.getBoolean(INITIALIZED_KEY, false)) return
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!dpm.isDeviceOwnerApp(context.packageName)) return
        val existing = enabledRestrictions(dpm.getUserRestrictions(manulAdminComponent(context)))
        val manual = existing + sourceRestrictions(preferences, SettingRestrictionSource.MANUAL)
        val managed = existing + SettingRestrictionSource.values()
            .flatMap { sourceRestrictions(preferences, it) }
        check(
            preferences.edit()
                .putStringSet(SettingRestrictionSource.MANUAL.preferenceKey, manual)
                .putStringSet(MANAGED_KEY, managed)
                .putBoolean(INITIALIZED_KEY, true)
                .commit(),
        ) { "Could not initialize setting restriction ownership." }
    }

    private fun sourceRestrictions(
        preferences: android.content.SharedPreferences,
        source: SettingRestrictionSource,
    ): Set<String> = preferences.getStringSet(source.preferenceKey, emptySet()).orEmpty().toSet()

    private fun enabledRestrictions(bundle: Bundle): Set<String> =
        bundle.keySet().filterTo(mutableSetOf()) { bundle.getBoolean(it, false) }
}
