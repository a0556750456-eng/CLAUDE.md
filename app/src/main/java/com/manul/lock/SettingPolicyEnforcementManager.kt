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
    LOCATION_ZONES("setting_policy_location_zones"),

    // Automatic while Manul's VPN filtering tunnel is wanted: the
    // VPN profile cannot be deleted or changed in Android Settings
    // behind the filter's back. It is a separate source, so turning
    // filtering off releases only this claim — a manual/remote
    // "Lock VPN configuration" switch, or a restriction another
    // administrator already had on, stays exactly as it was (the
    // ownership ledger never adopts a pre-existing restriction).
    VPN_FILTERING("setting_policy_vpn_filtering"),
}

/** Restrictions the VPN-filtering source claims while filtering is on. */
internal fun vpnFilteringRestrictions(filteringEnabled: Boolean): Set<String> =
    if (filteringEnabled) {
        setOf(UserManager.DISALLOW_CONFIG_VPN)
    } else {
        emptySet()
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

    /**
     * Keys older versions recorded that are not real Android user
     * restrictions: the Private DNS lock used no_config_private_dns
     * instead of UserManager.DISALLOW_CONFIG_PRIVATE_DNS
     * (disallow_config_private_dns), so addUserRestriction rejected it
     * and the switch could never turn on; no_rotate,
     * no_lock_screen_notifications and no_password_change never existed
     * as restrictions either. They are filtered out of every source and
     * ownership ledger so a stale entry cannot poison reconcile and
     * break every other restriction toggle.
     */
    private val legacyInvalidRestrictions = setOf(
        "no_config_private_dns",
        "no_rotate",
        "no_lock_screen_notifications",
        "no_password_change",
    )

    @Synchronized
    fun setManualRestriction(context: Context, restriction: String, enabled: Boolean) {
        require(restriction.isNotBlank())
        val app = context.applicationContext as ManulApplication
        val preferences = app.securePreferences
        initialize(context, preferences)
        val manual = sourceRestrictions(preferences, SettingRestrictionSource.MANUAL).toMutableSet()
        if (enabled) {
            manual += restriction
        } else {
            manual -= restriction
            // Turning the manual switch off is explicit admin intent to
            // release this restriction. If no other Manul source still
            // wants it but Android still enforces it, adopt ownership
            // before reconciling so reconcile actually calls
            // clearUserRestriction even when an older version applied
            // the restriction before the ownership ledger existed
            // (otherwise plan.clear stays empty and the restriction —
            // e.g. factory-reset block — sticks on forever).
            val wantedElsewhere = SettingRestrictionSource.values()
                .filter { it != SettingRestrictionSource.MANUAL }
                .any { restriction in sourceRestrictions(preferences, it) }
            if (!wantedElsewhere) adoptOwnershipIfEnforced(context, preferences, restriction)
        }
        setSourceRestrictions(context, SettingRestrictionSource.MANUAL, manual)
    }

    /**
     * Force-release [restriction] from every Manul source and from
     * Android. Used by the "turn restriction off" action shown when the
     * manual switch is already off but the restriction is still active:
     * the admin explicitly asks to cancel it, so a stale remote/preset
     * source or a legacy un-owned application must not keep it alive.
     * A restriction another administrator (not Manul) enforces cannot be
     * cleared here; reconcile logs that instead of trapping the switch.
     */
    @Synchronized
    fun clearRestrictionFromAllManulSources(context: Context, restriction: String) {
        require(restriction.isNotBlank())
        val app = context.applicationContext as ManulApplication
        val preferences = app.securePreferences
        initialize(context, preferences)
        adoptOwnershipIfEnforced(context, preferences, restriction)
        for (source in SettingRestrictionSource.values()) {
            val current = sourceRestrictions(preferences, source)
            if (restriction in current) {
                setSourceRestrictions(context, source, current - restriction)
            }
        }
        // No source contained it (legacy application): reconcile once so
        // the adopted ownership is actually cleared in Android.
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (dpm.isDeviceOwnerApp(context.packageName) ||
            dpm.isProfileOwnerApp(context.packageName)
        ) {
            reconcile(context, preferences)
        }
    }

    private fun adoptOwnershipIfEnforced(
        context: Context,
        preferences: android.content.SharedPreferences,
        restriction: String,
    ) {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!dpm.isDeviceOwnerApp(context.packageName) && !dpm.isProfileOwnerApp(context.packageName)) return
        val enforced = runCatching {
            dpm.getUserRestrictions(manulAdminComponent(context))
                .getBoolean(restriction, false)
        }.getOrDefault(false)
        if (!enforced) return
        val owned = preferences.getStringSet(MANAGED_KEY, emptySet()).orEmpty()
            .toSet() - legacyInvalidRestrictions
        if (restriction !in owned) {
            check(
                preferences.edit()
                    .putStringSet(MANAGED_KEY, owned + restriction)
                    .commit(),
            ) { "Could not adopt ownership of the enforced setting restriction." }
        }
    }

    /** True when any Manul policy source (manual/preset/remote) requests it. */
    fun isRestrictionRequested(context: Context, restriction: String): Boolean {
        val app = context.applicationContext as ManulApplication
        return SettingRestrictionSource.values().any { source ->
            restriction in sourceRestrictions(app.securePreferences, source)
        }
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
        if (!dpm.isDeviceOwnerApp(context.packageName) && !dpm.isProfileOwnerApp(context.packageName)) return false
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
        val isOwner = dpm.isDeviceOwnerApp(context.packageName) || dpm.isProfileOwnerApp(context.packageName)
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

    /**
     * Sync the automatic VPN-settings lock with filtering state.
     * Reconcile makes Manul the always-on VPN before adding
     * DISALLOW_CONFIG_VPN (see [reconcile]), so the restriction can
     * never lock Manul's own tunnel out; without Device/Profile
     * Owner Android cannot enforce it and the desired state is only
     * recorded, to apply if ownership is granted later.
     */
    @Synchronized
    fun setVpnFilteringRestriction(context: Context, filteringEnabled: Boolean) {
        val desired = vpnFilteringRestrictions(filteringEnabled)
        val preferences = (context.applicationContext as ManulApplication).securePreferences
        if (sourceRestrictions(preferences, SettingRestrictionSource.VPN_FILTERING) == desired) {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE)
                as DevicePolicyManager
            val isOwner = dpm.isDeviceOwnerApp(context.packageName) ||
                dpm.isProfileOwnerApp(context.packageName)
            // Already recorded and nothing Android can enforce (or
            // release) without ownership: do not log the same
            // "requires Device Owner" error on every tunnel start.
            // With ownership, fall through so reconcile self-heals a
            // restriction that is recorded but not actually enforced.
            if (!isOwner) return
        }
        setSourceRestrictions(context, SettingRestrictionSource.VPN_FILTERING, desired)
    }

    @Synchronized
    fun adoptLegacyRestrictions(context: Context, migrationKey: String, restrictions: Set<String>) {
        require(migrationKey.isNotBlank())
        require(restrictions.none(String::isBlank))
        val app = context.applicationContext as ManulApplication
        val preferences = app.securePreferences
        if (preferences.getBoolean(migrationKey, false)) return
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!dpm.isDeviceOwnerApp(context.packageName) && !dpm.isProfileOwnerApp(context.packageName)) return
        initialize(context, preferences)
        val admin = manulAdminComponent(context)
        val currentlyEnabled = enabledRestrictions(dpm.getUserRestrictions(admin))
        val legacyOwned = restrictions intersect currentlyEnabled
        val owned = preferences.getStringSet(MANAGED_KEY, emptySet()).orEmpty()
            .toSet() - legacyInvalidRestrictions
        check(
            preferences.edit()
                .putStringSet(MANAGED_KEY, owned + legacyOwned)
                .putBoolean(migrationKey, true)
                .commit(),
        ) { "Could not migrate legacy setting restriction ownership." }
    }

    @Synchronized
    fun setSourceRestrictions(
        context: Context,
        source: SettingRestrictionSource,
        requestedRestrictions: Set<String>,
    ) {
        require(requestedRestrictions.none(String::isBlank))
        val restrictions = requestedRestrictions - legacyInvalidRestrictions
        val app = context.applicationContext as ManulApplication
        val preferences = app.securePreferences
        initialize(context, preferences)
        val previous = sourceRestrictions(preferences, source)
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val isOwner = dpm.isDeviceOwnerApp(context.packageName) || dpm.isProfileOwnerApp(context.packageName)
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
                    val owned = preferences.getStringSet(MANAGED_KEY, emptySet()).orEmpty()
            .toSet() - legacyInvalidRestrictions
                    check(preferences.edit().putStringSet(MANAGED_KEY, owned + newlyApplied).commit()) {
                        "Could not record partially applied setting restrictions."
                    }
                }
            } catch (ownershipError: Exception) {
                app.recordLog("ERROR", "לא ניתן היה לתעד שינויי מדיניות חלקיים: ${ownershipError.message}")
                error.addSuppressed(ownershipError)
            }
            // Removal-only changes are never rolled back: restoring the
            // previous selection would resurrect a restriction the admin
            // just turned off and trap its switch on. The removal stays
            // recorded; a later reconcile retries the Android clear.
            val attemptedDesired = resolveMostRestrictiveRestrictions(
                SettingRestrictionSource.values().map { sourceRestrictions(preferences, it) },
            )
            if (attemptedDesired.all { it in previousDesired }) {
                app.recordLog(
                    "ERROR",
                    "ניקוי הגבלת ${source.name} לא הושלם באנדרואיד; הכיבוי נשמר ולא יוחזר: ${error.message}",
                )
                return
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

    fun reconcileNow(context: Context) {
        val app = context.applicationContext as ManulApplication
        reconcile(context, app.securePreferences)
    }

    @Synchronized
    private fun reconcile(context: Context, preferences: android.content.SharedPreferences) {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!dpm.isDeviceOwnerApp(context.packageName) && !dpm.isProfileOwnerApp(context.packageName)) return
        val admin = manulAdminComponent(context)
        initialize(context, preferences)
        val desired = resolveMostRestrictiveRestrictions(
            SettingRestrictionSource.values().map { sourceRestrictions(preferences, it) },
        )
        val owned = preferences.getStringSet(MANAGED_KEY, emptySet()).orEmpty()
            .toSet() - legacyInvalidRestrictions
        val currentlyEnabled = enabledRestrictions(dpm.getUserRestrictions(admin))
        val plan = resolveSettingRestrictionOwnership(desired, owned, currentlyEnabled)

        val updatedOwned = owned.toMutableSet()
        for (restriction in plan.add) {
            if (restriction == android.os.UserManager.DISALLOW_CONFIG_VPN &&
                ManulVpnLockSupport.tunnelWanted(preferences)
            ) {
                // Locking VPN settings must not kill Manul's own VPN:
                // make Manul the Device Owner always-on VPN first
                // (the one path Android exempts from the restriction).
                check(ManulVpnLockSupport.ensureCanStart(context, preferences, force = true)) {
                    "נעילת הגדרות VPN לא הופעלה כי מנעול לא הצליחה להפוך ל-Always-on VPN."
                }
            }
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
        // A clear that Android still reports as enforced is held by
        // another administrator/source outside Manul's ownership: we
        // already called clearUserRestriction and dropped ownership, so
        // failing here would roll the source selection back and trap
        // the switch on (the factory-reset block could never be turned
        // off). Log it and keep the removal; the UI shows the real
        // active state separately. Add failures still fail: a
        // protection that did not turn on must not report success.
        val stillEnforced = plan.clear.filter { it in verified }
        if (stillEnforced.isNotEmpty()) {
            val app = context.applicationContext as ManulApplication
            app.recordLog(
                "ERROR",
                "ההגבלה ${stillEnforced.joinToString()} עדיין פעילה ממקור חיצוני לאחר ניקוי מנעול.",
            )
        }
        check(plan.add.all { it in verified }) {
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
        if (!dpm.isDeviceOwnerApp(context.packageName) && !dpm.isProfileOwnerApp(context.packageName)) return
        check(preferences.edit().putBoolean(INITIALIZED_KEY, true).commit()) {
            "Could not initialize setting restriction ownership."
        }
    }

    private fun sourceRestrictions(
        preferences: android.content.SharedPreferences,
        source: SettingRestrictionSource,
    ): Set<String> = preferences.getStringSet(source.preferenceKey, emptySet()).orEmpty()
        .toSet() - legacyInvalidRestrictions

    private fun enabledRestrictions(bundle: Bundle): Set<String> =
        bundle.keySet().filterTo(mutableSetOf()) { bundle.getBoolean(it, false) }
}
