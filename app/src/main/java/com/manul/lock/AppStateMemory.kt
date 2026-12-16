package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import org.json.JSONObject

/**
 * Remembers user-selected per-package management state across uninstall/reinstall.
 * Package names are stable identifiers; display labels are deliberately not used as keys.
 */
internal object AppStateMemory {
    private const val KEY = "app_state_memory_v1"

    data class State(
        val hidden: Boolean = false,
        val disabled: Boolean = false,
        val uninstallBlocked: Boolean = false,
        val manuallySuspended: Boolean = false,
    )

    @Synchronized
    fun read(preferences: SharedPreferences, packageName: String): State? {
        val entry = runCatching {
            JSONObject(preferences.getString(KEY, "{}") ?: "{}").optJSONObject(packageName)
        }.getOrNull() ?: return null
        return State(
            hidden = entry.optBoolean("hidden", false),
            disabled = entry.optBoolean("disabled", false),
            uninstallBlocked = entry.optBoolean("uninstallBlocked", false),
            manuallySuspended = entry.optBoolean("manuallySuspended", false),
        )
    }

    @Synchronized
    fun setHidden(preferences: SharedPreferences, packageName: String, value: Boolean) =
        update(preferences, packageName) { it.put("hidden", value) }

    @Synchronized
    fun setDisabled(preferences: SharedPreferences, packageName: String, value: Boolean) =
        update(preferences, packageName) { it.put("disabled", value) }

    @Synchronized
    fun setUninstallBlocked(preferences: SharedPreferences, packageName: String, value: Boolean) =
        update(preferences, packageName) { it.put("uninstallBlocked", value) }

    @Synchronized
    fun setManuallySuspended(preferences: SharedPreferences, packageName: String, value: Boolean) =
        update(preferences, packageName) { it.put("manuallySuspended", value) }

    @Synchronized
    private fun update(
        preferences: SharedPreferences,
        packageName: String,
        change: (JSONObject) -> Unit,
    ) {
        require(packageName.isNotBlank())
        val root = runCatching {
            JSONObject(preferences.getString(KEY, "{}") ?: "{}")
        }.getOrElse { JSONObject() }
        val entry = root.optJSONObject(packageName) ?: JSONObject()
        change(entry)
        root.put(packageName, entry)
        check(preferences.edit().putString(KEY, root.toString()).commit()) {
            "Could not save app state for $packageName."
        }
    }

    /**
     * Reapply only the four app-management settings explicitly remembered by Manul.
     * Other policy sources (schedules, quotas, watchdog, etc.) remain owned by their
     * existing coordinators and are reconciled separately.
     */
    fun restore(context: Context, preferences: SharedPreferences, packageName: String): Boolean {
        val state = read(preferences, packageName) ?: return false
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!dpm.isDeviceOwnerApp(context.packageName)) return false
        if (packageName == context.packageName || isEssentialPackage(context, packageName)) return false

        val info = try {
            context.packageManager.getApplicationInfo(packageName, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return false
        }
        if (info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0 &&
            info.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0
        ) return false

        val admin = manulAdminComponent(context)
        check(dpm.setApplicationHidden(admin, packageName, state.hidden)) {
            "Android rejected restoring hidden state for $packageName."
        }
        context.packageManager.setApplicationEnabledSetting(
            packageName,
            if (state.disabled) {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
            },
            0,
        )
        dpm.setUninstallBlocked(admin, packageName, state.uninstallBlocked)
        check(dpm.isUninstallBlocked(admin, packageName) == state.uninstallBlocked) {
            "Android rejected restoring uninstall protection for $packageName."
        }

        val manual = PolicyEnforcementManager.sourcePackages(preferences, RestrictionSource.MANUAL)
        PolicyEnforcementManager.setSourcePackages(
            context,
            RestrictionSource.MANUAL,
            if (state.manuallySuspended) manual + packageName else manual - packageName,
        )
        PolicyEnforcementManager.reconcile(context, preferences)
        return true
    }
}
