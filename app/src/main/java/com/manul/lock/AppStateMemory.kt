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
    private const val HISTORY_KEY = "app_action_history_v1"
    private const val ORIGINAL_STATE_KEY = "app_action_original_state_v1"

    /**
     * Saves the exact Android/source state before Manul first enables one control.
     * The first value is kept until that specific control is turned off successfully.
     */
    @Synchronized
    fun rememberOriginalValue(
        preferences: SharedPreferences,
        packageName: String,
        action: String,
        value: String,
    ) {
        require(packageName.isNotBlank() && action.isNotBlank())
        val root = runCatching {
            JSONObject(preferences.getString(ORIGINAL_STATE_KEY, "{}") ?: "{}")
        }.getOrElse { JSONObject() }
        val packageEntry = root.optJSONObject(packageName) ?: JSONObject()
        if (!packageEntry.has(action)) {
            packageEntry.put(action, value)
            root.put(packageName, packageEntry)
            check(preferences.edit().putString(ORIGINAL_STATE_KEY, root.toString()).commit()) {
                "Could not save the original $action state for $packageName."
            }
        }
    }

    @Synchronized
    fun originalValue(
        preferences: SharedPreferences,
        packageName: String,
        action: String,
    ): String? = runCatching {
        JSONObject(preferences.getString(ORIGINAL_STATE_KEY, "{}") ?: "{}")
            .optJSONObject(packageName)
            ?.takeIf { it.has(action) }
            ?.getString(action)
    }.getOrNull()

    @Synchronized
    fun clearOriginalValue(
        preferences: SharedPreferences,
        packageName: String,
        action: String,
    ) {
        val root = runCatching {
            JSONObject(preferences.getString(ORIGINAL_STATE_KEY, "{}") ?: "{}")
        }.getOrElse { JSONObject() }
        val packageEntry = root.optJSONObject(packageName) ?: return
        packageEntry.remove(action)
        if (packageEntry.length() == 0) root.remove(packageName)
        check(preferences.edit().putString(ORIGINAL_STATE_KEY, root.toString()).commit()) {
            "Could not clear the original $action state for $packageName."
        }
    }
    private const val MAX_HISTORY = 100

    data class State(
        val hidden: Boolean?,
        val disabled: Boolean?,
        val uninstallBlocked: Boolean?,
        val manuallySuspended: Boolean?,
        val remoteSuspended: Boolean?,
    )

    @Synchronized
    fun read(preferences: SharedPreferences, packageName: String): State? {
        val entry = runCatching {
            JSONObject(preferences.getString(KEY, "{}") ?: "{}").optJSONObject(packageName)
        }.getOrNull() ?: return null
        return State(
            hidden = if (entry.has("hidden")) entry.optBoolean("hidden") else null,
            disabled = if (entry.has("disabled")) entry.optBoolean("disabled") else null,
            uninstallBlocked = if (entry.has("uninstallBlocked")) entry.optBoolean("uninstallBlocked") else null,
            manuallySuspended = if (entry.has("manuallySuspended")) entry.optBoolean("manuallySuspended") else null,
            remoteSuspended = if (entry.has("remoteSuspended")) entry.optBoolean("remoteSuspended") else null,
        )
    }

    @Synchronized
    fun setHidden(preferences: SharedPreferences, packageName: String, value: Boolean, previousValue: Boolean? = null) =
        update(preferences, packageName, "hidden", previousValue, value) { it.put("hidden", value) }

    @Synchronized
    fun setDisabled(preferences: SharedPreferences, packageName: String, value: Boolean, previousValue: Boolean? = null) =
        update(preferences, packageName, "disabled", previousValue, value) { it.put("disabled", value) }

    @Synchronized
    fun setUninstallBlocked(preferences: SharedPreferences, packageName: String, value: Boolean, previousValue: Boolean? = null) =
        update(preferences, packageName, "uninstallBlocked", previousValue, value) { it.put("uninstallBlocked", value) }

    @Synchronized
    fun setManuallySuspended(preferences: SharedPreferences, packageName: String, value: Boolean, previousValue: Boolean? = null) =
        update(preferences, packageName, "manuallySuspended", previousValue, value) { it.put("manuallySuspended", value) }

    @Synchronized
    fun setRemoteSuspended(preferences: SharedPreferences, packageName: String, value: Boolean, previousValue: Boolean? = null) =
        update(preferences, packageName, "remoteSuspended", previousValue, value) { it.put("remoteSuspended", value) }

    @Synchronized
    private fun update(
        preferences: SharedPreferences,
        packageName: String,
        action: String,
        before: Boolean?,
        after: Boolean,
        change: (JSONObject) -> Unit,
    ) {
        require(packageName.isNotBlank())
        val root = runCatching {
            JSONObject(preferences.getString(KEY, "{}") ?: "{}")
        }.getOrElse { JSONObject() }
        val entry = root.optJSONObject(packageName) ?: JSONObject()
        change(entry)
        root.put(packageName, entry)

        val history = runCatching {
            org.json.JSONArray(preferences.getString(HISTORY_KEY, "[]") ?: "[]")
        }.getOrElse { org.json.JSONArray() }
        if (before != null && before != after) {
            history.put(
                JSONObject()
                    .put("id", java.util.UUID.randomUUID().toString())
                    .put("package_name", packageName)
                    .put("action", action)
                    .put("before", before)
                    .put("after", after)
                    .put("created_at", System.currentTimeMillis()),
            )
        }
        val boundedHistory = org.json.JSONArray()
        for (index in (history.length() - MAX_HISTORY).coerceAtLeast(0) until history.length()) {
            boundedHistory.put(history.getJSONObject(index))
        }
        check(
            preferences.edit()
                .putString(KEY, root.toString())
                .putString(HISTORY_KEY, boundedHistory.toString())
                .commit(),
        ) {
            "Could not save app state and action history for $packageName."
        }
    }

    @Synchronized
    fun recentActions(preferences: SharedPreferences): org.json.JSONArray =
        runCatching { org.json.JSONArray(preferences.getString(HISTORY_KEY, "[]") ?: "[]") }
            .getOrElse { org.json.JSONArray() }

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
        val originalHidden = originalValue(preferences, packageName, "hidden")?.toBooleanStrictOrNull()
        (originalHidden ?: state.hidden)?.let { hidden ->
            check(dpm.setApplicationHidden(admin, packageName, hidden)) {
                "Android rejected restoring hidden state for $packageName."
            }
            check(dpm.isApplicationHidden(admin, packageName) == hidden) {
                "Android did not confirm restored hidden state for $packageName."
            }
        }
        val originalEnabledSetting = originalValue(preferences, packageName, "disabled")?.toIntOrNull()
        if (originalEnabledSetting != null || state.disabled != null) {
            context.packageManager.setApplicationEnabledSetting(
                packageName,
                originalEnabledSetting ?: if (state.disabled == true) {
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
                } else {
                    PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                },
                0,
            )
            if (originalEnabledSetting != null) {
                check(context.packageManager.getApplicationEnabledSetting(packageName) == originalEnabledSetting) {
                    "Android did not confirm restored enabled setting for $packageName."
                }
            }
        }
        val originalUninstallBlocked = originalValue(preferences, packageName, "uninstall_blocked")?.toBooleanStrictOrNull()
        (originalUninstallBlocked ?: state.uninstallBlocked)?.let { blocked ->
            dpm.setUninstallBlocked(admin, packageName, blocked)
            check(dpm.isUninstallBlocked(admin, packageName) == blocked) {
                "Android rejected restoring uninstall protection for $packageName."
            }
        }

        val originalManual = originalValue(preferences, packageName, "manual_suspended")?.toBooleanStrictOrNull()
        (originalManual ?: state.manuallySuspended)?.let { suspended ->
            val manual = PolicyEnforcementManager.sourcePackages(preferences, RestrictionSource.MANUAL)
            PolicyEnforcementManager.setSourcePackages(
                context,
                RestrictionSource.MANUAL,
                if (suspended) manual + packageName else manual - packageName,
            )
        }
        val originalRemote = originalValue(preferences, packageName, "remote_suspended")?.toBooleanStrictOrNull()
        if (originalRemote != null) {
            val remote = PolicyEnforcementManager.sourcePackages(preferences, RestrictionSource.REMOTE)
            PolicyEnforcementManager.setSourcePackages(
                context,
                RestrictionSource.REMOTE,
                if (originalRemote) remote + packageName else remote - packageName,
            )
        } else if (state.remoteSuspended != null) {
            val remote = PolicyEnforcementManager.sourcePackages(preferences, RestrictionSource.REMOTE)
            PolicyEnforcementManager.setSourcePackages(
                context,
                RestrictionSource.REMOTE,
                if (state.remoteSuspended) remote + packageName else remote - packageName,
            )
        }
        PolicyEnforcementManager.reconcile(context, preferences)
        return true
    }
}
