package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.Bundle
import android.os.UserManager

internal enum class SettingRestrictionSource(val preferenceKey: String) {
    MANUAL("setting_policy_manual"),
    PRESET("setting_policy_preset"),
    REMOTE("setting_policy_remote"),
    REMOTE_PROTECTION("setting_policy_remote_protections"),
    HOTSPOT("setting_policy_hotspot"),
}

internal val presetSettingRestrictionOptions = listOf(
    UserManager.DISALLOW_CONFIG_WIFI to "Wi-Fi settings",
    UserManager.DISALLOW_CONFIG_BLUETOOTH to "Bluetooth settings",
    UserManager.DISALLOW_CONFIG_DATE_TIME to "Date and time settings",
)

internal fun isManualRestrictionApplied(
    manualSelected: Boolean,
    isDeviceOwner: Boolean,
    enforcedByManul: Boolean,
): Boolean = manualSelected && isDeviceOwner && enforcedByManul

internal object SettingPolicyEnforcementManager {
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

    /** True only when a Manul policy source requests the restriction and Android confirms it is enforced. */
    fun isRestrictionEnabled(context: Context, restriction: String): Boolean {
        require(restriction.isNotBlank())
        val app = context.applicationContext as ManulApplication
        val requestedByManul = SettingRestrictionSource.values().any { source ->
            restriction in sourceRestrictions(app.securePreferences, source)
        }
        if (!requestedByManul) return false

        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!dpm.isDeviceOwnerApp(context.packageName)) return false
        return try {
            dpm.getUserRestrictions(manulAdminComponent(context)).getBoolean(restriction, false)
        } catch (error: SecurityException) {
            app.recordLog("ERROR", "לא ניתן לאמת את אכיפת ההגבלה $restriction: ${error.message}")
            false
        }
    }

    fun isManualRestrictionEnabled(context: Context, restriction: String): Boolean {
        require(restriction.isNotBlank())
        val app = context.applicationContext as ManulApplication
        val selected = restriction in sourceRestrictions(app.securePreferences, SettingRestrictionSource.MANUAL)
        if (!selected) return false

        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val isOwner = dpm.isDeviceOwnerApp(context.packageName)
        if (!isOwner) return isManualRestrictionApplied(selected, false, false)

        val enforced = try {
            dpm.getUserRestrictions(manulAdminComponent(context)).getBoolean(restriction, false)
        } catch (error: SecurityException) {
            app.recordLog("ERROR", "לא ניתן לאמת את אכיפת ההגבלה $restriction: ${error.message}")
            false
        }
        return isManualRestrictionApplied(selected, isOwner, enforced)
    }

    @Synchronized
    fun setHotspotRestriction(context: Context, enabled: Boolean, netFree: Boolean) {
        val preferences = (context.applicationContext as ManulApplication).securePreferences
        adoptLegacyRestrictions(
            context,
            "setting_policy_hotspot_legacy_migrated",
            if (preferences.getBoolean(DnsFilterPolicy.PREF_BLOCK_HOTSPOT, false)) {
                setOf(UserManager.DISALLOW_CONFIG_TETHERING)
            } else {
                emptySet()
            },
        )
        setSourceRestrictions(
            context,
            SettingRestrictionSource.HOTSPOT,
            if (enabled && !netFree) setOf(UserManager.DISALLOW_CONFIG_TETHERING) else emptySet(),
        )
    }

    @Synchronized
    fun adoptLegacyRestrictions(context: Context, migrationKey: String, restrictions: Set<String>) {
        require(migrationKey.isNotBlank())
        require(restrictions.none(String::isBlank))
        val app = context.applicationContext as ManulApplication
        val preferences = app.securePreferences
        if (preferences.getBoolean(migrationKey, false)) return
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!dpm.isDeviceOwnerApp(context.packageName)) return
        initialize(context, preferences)
        val admin = manulAdminComponent(context)
        val currentlyEnabled = enabledRestrictions(dpm.getUserRestrictions(admin))
        val legacyOwned = restrictions intersect currentlyEnabled
        val owned = preferences.getStringSet(MANAGED_KEY, emptySet()).orEmpty().toSet()
        check(
            preferences.edit()
                .putStringSet(MANAGED_KEY, owned + legacyOwned)
                .putBoolean(migrationKey, true)
                .commit(),
        ) { "Could not migrate legacy setting restriction ownership." }
    }

    @Synchronized
    fun setSourceRestrictions(context: Context, source: SettingRestrictionSource, restrictions: Set<String>) {
        require(restrictions.none(String::isBlank))
        val app = context.applicationContext as ManulApplication
        val preferences = app.securePreferences
        initialize(context, preferences)
        val previous = sourceRestrictions(preferences, source)
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val isOwner = dpm.isDeviceOwnerApp(context.packageName)
        val admin = if (isOwner) manulAdminComponent(context) else null
        val previousDesired = resolveMostRestrictiveRestrictions(
            SettingRestrictionSource.values().map { sourceRestrictions(preferences, it) },
        )
        val previouslyEnabled = admin?.let { enabledRestrictions(dpm.getUserRestrictions(it)) }.orEmpty()
        check(preferences.edit().putStringSet(source.preferenceKey, restrictions.toSet()).commit()) {
            "Could not persist ${source.name} setting restrictions."
        }
        if (!isOwner) {
            if (restrictions.isNotEmpty()) app.recordLog("ERROR", "הגבלות הגדרות במסלולים דורשות הרשאת Device Owner.")
            return
        }
        try {
            reconcile(context, preferences)
        } catch (error: Exception) {
            try {
                val attemptedDesired = resolveMostRestrictiveRestrictions(
                    SettingRestrictionSource.values().map { sourceRestrictions(preferences, it) },
                )
                val currentlyEnabled = enabledRestrictions(dpm.getUserRestrictions(requireNotNull(admin)))
                val newlyApplied = (attemptedDesired - previousDesired) intersect (currentlyEnabled - previouslyEnabled)
                if (newlyApplied.isNotEmpty()) {
                    val owned = preferences.getStringSet(MANAGED_KEY, emptySet()).orEmpty().toSet()
                    check(preferences.edit().putStringSet(MANAGED_KEY, owned + newlyApplied).commit()) {
                        "Could not record partially applied setting restrictions."
                    }
                }
            } catch (ownershipError: Exception) {
                app.recordLog("ERROR", "לא ניתן היה לתעד שינויי מדיניות חלקיים: ${ownershipError.message}")
                error.addSuppressed(ownershipError)
            }
            if (!preferences.edit().putStringSet(source.preferenceKey, previous).commit()) {
                error.addSuppressed(IllegalStateException("Could not restore the previous ${source.name} restriction selection."))
                throw error
            }
            try {
                reconcile(context, preferences)
            } catch (rollbackError: Exception) {
                app.recordLog(
                    "ERROR",
                    "שחזור מדיניות ${source.name} לאחר כשל לא הושלם: ${rollbackError.message}",
                )
                error.addSuppressed(rollbackError)
            }
            throw error
        }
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
        val owned = preferences.getStringSet(MANAGED_KEY, emptySet()).orEmpty().toSet()
        val currentlyEnabled = enabledRestrictions(dpm.getUserRestrictions(admin))
        val plan = resolveSettingRestrictionOwnership(desired, owned, currentlyEnabled)

        val updatedOwned = owned.toMutableSet()
        for (restriction in plan.add) {
            dpm.addUserRestriction(admin, restriction)
            updatedOwned += restriction
            check(preferences.edit().putStringSet(MANAGED_KEY, updatedOwned.toSet()).commit()) {
                "Could not persist ownership of the newly applied setting restriction."
            }
        }
        for (restriction in plan.clear) {
            dpm.clearUserRestriction(admin, restriction)
            updatedOwned -= restriction
            check(preferences.edit().putStringSet(MANAGED_KEY, updatedOwned.toSet()).commit()) {
                "Could not persist release of the setting restriction."
            }
        }

        val verified = enabledRestrictions(dpm.getUserRestrictions(admin))
        check(plan.add.all { it in verified } && plan.clear.none { it in verified }) {
            "Android did not apply the requested setting restriction changes."
        }
    }

    /**
     * Normal initialization never adopts pre-existing restrictions.
     * The explicit legacy migration path may adopt only restrictions previously recorded
     * by a Manul feature that directly applied them before source ownership was introduced.
     */
    private fun initialize(context: Context, preferences: android.content.SharedPreferences) {
        if (preferences.getBoolean(INITIALIZED_KEY, false)) return
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!dpm.isDeviceOwnerApp(context.packageName)) return
        check(preferences.edit().putBoolean(INITIALIZED_KEY, true).commit()) {
            "Could not initialize setting restriction ownership."
        }
    }

    private fun sourceRestrictions(
        preferences: android.content.SharedPreferences,
        source: SettingRestrictionSource,
    ): Set<String> = preferences.getStringSet(source.preferenceKey, emptySet()).orEmpty().toSet()

    private fun enabledRestrictions(bundle: Bundle): Set<String> =
        bundle.keySet().filterTo(mutableSetOf()) { bundle.getBoolean(it, false) }
}
