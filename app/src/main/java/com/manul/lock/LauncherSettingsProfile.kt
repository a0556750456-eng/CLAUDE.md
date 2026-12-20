package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.SharedPreferences

/**
 * Separate launcher settings profile.
 *
 * A protection/guard changed while a launcher/kiosk mode is active is
 * saved as a launcher-only override (stage9_profile_*) and never
 * overwrites the regular setting. Entering a launcher mode applies
 * the overrides; leaving every launcher mode restores the regular
 * settings exactly as they were. With no override, the regular
 * setting is inherited inside the launcher unchanged.
 *
 * Covered: generic user-restriction protections (for example Block
 * Autofill and Block Assist content sharing), preference-only
 * protections/guards whose services read the preference, and the
 * status-bar shade (launcher toggle vs. the regular guard).
 * Protections with their own platform side effects (Wi-Fi, camera,
 * capture, rotation, time, keyguard, backup, FRP, watermark, calls,
 * microphone, NFC radio, app-stop) stay regular settings in both
 * places, because their snapshots cannot be swapped safely.
 */
internal object LauncherSettingsProfile {
    private const val OVERRIDE_PREFIX = "stage9_profile_"
    private const val REGULAR_PREFIX = "stage9_profile_regular_"
    private const val LAUNCHER_STATUS_BAR = "stage9_status_bar_disabled"
    private const val REGULAR_STATUS_BAR = "guard_status_bar"

    private val specialRestrictionIds = setOf(
        "wifi_lock", "mobile_networks", "nfc", "auto_rotate",
        "lockscreen_notifications", "microphone", "block_app_stop_settings",
    )

    private val preferenceOnlyIds = setOf(
        "disable_archive", "force_stop_clear", "open_app",
        ParentalControlPreferences.WHATSAPP_CHANNELS,
        ParentalControlPreferences.WHATSAPP_STATUS,
        ParentalControlPreferences.WEBVIEW,
        ParentalControlPreferences.VIDEO,
        ParentalControlPreferences.EXTERNAL_VIDEO,
        ParentalControlPreferences.SHORTS,
        ParentalControlPreferences.REELS,
    )

    fun isGenericRestriction(protection: Protection): Boolean =
        protection.restriction != null && protection.id !in specialRestrictionIds

    fun isPreferenceOnly(protection: Protection): Boolean =
        protection.id in preferenceOnlyIds

    fun isProfiled(protection: Protection): Boolean =
        isGenericRestriction(protection) || isPreferenceOnly(protection)

    fun overrideKey(id: String): String = OVERRIDE_PREFIX + id

    fun override(preferences: SharedPreferences, id: String): Boolean? =
        if (preferences.contains(overrideKey(id))) {
            preferences.getBoolean(overrideKey(id), false)
        } else {
            null
        }

    /**
     * Saves [enabled] as the launcher-only value for [id], remembering
     * the regular value the first time so exit can restore it.
     */
    fun saveOverride(
        preferences: SharedPreferences,
        id: String,
        enabled: Boolean,
        regularValue: Boolean,
    ) {
        val editor = preferences.edit().putBoolean(overrideKey(id), enabled)
        if (!preferences.contains(REGULAR_PREFIX + id)) {
            editor.putBoolean(REGULAR_PREFIX + id, regularValue)
        }
        editor.commitChecked("Could not save the launcher profile setting.")
    }

    /**
     * Factory-reset block is one switch (Device Owner restriction +
     * Accessibility guard), so its launcher profile is one value too:
     * both overrides and both regular snapshots always move together.
     */
    fun saveFactoryResetOverride(preferences: SharedPreferences, enabled: Boolean) {
        val regular = regularFactoryResetValue(preferences)
        saveOverride(preferences, FactoryResetBlockSync.PROTECTION_KEY, enabled, regular)
        saveOverride(preferences, FactoryResetBlockSync.GUARD_KEY, enabled, regular)
    }

    private fun regularFactoryResetValue(preferences: SharedPreferences): Boolean =
        regularValue(
            preferences, FactoryResetBlockSync.PROTECTION_KEY,
            preferences.getBoolean(FactoryResetBlockSync.PROTECTION_KEY, false),
        ) || regularValue(
            preferences, FactoryResetBlockSync.GUARD_KEY,
            preferences.getBoolean(FactoryResetBlockSync.GUARD_KEY, false),
        ) || FactoryResetBlockSync.RESTRICTION in preferences.getStringSet(
            SettingRestrictionSource.REMOTE_PROTECTION.preferenceKey, emptySet(),
        ).orEmpty()

    private fun normalizeFactoryResetOverrides(preferences: SharedPreferences) {
        val mainOverride = override(preferences, FactoryResetBlockSync.PROTECTION_KEY)
        val guardOverride = override(preferences, FactoryResetBlockSync.GUARD_KEY)
        if (mainOverride == null && guardOverride == null) return
        val unifiedOverride = (mainOverride ?: false) || (guardOverride ?: false)
        val unifiedRegular = regularFactoryResetValue(preferences)
        val editor = preferences.edit()
            .putBoolean(overrideKey(FactoryResetBlockSync.PROTECTION_KEY), unifiedOverride)
            .putBoolean(overrideKey(FactoryResetBlockSync.GUARD_KEY), unifiedOverride)
            .putBoolean(
                REGULAR_PREFIX + FactoryResetBlockSync.PROTECTION_KEY, unifiedRegular,
            )
            .putBoolean(REGULAR_PREFIX + FactoryResetBlockSync.GUARD_KEY, unifiedRegular)
        runCatching {
            editor.commitChecked("Could not align the factory-reset launcher profile.")
        }
    }

    private fun regularValue(preferences: SharedPreferences, id: String, fallback: Boolean): Boolean =
        if (preferences.contains(REGULAR_PREFIX + id)) {
            preferences.getBoolean(REGULAR_PREFIX + id, fallback)
        } else {
            fallback
        }

    /**
     * Applies the launcher profile ([launcherActive] true) or restores
     * the regular settings (false). Idempotent; called from
     * [ManulHomeLauncher.reconcile] so manual, scheduled, exit and
     * rollback paths all stay consistent.
     */
    fun applyForMode(context: Context, preferences: SharedPreferences, launcherActive: Boolean) {
        normalizeFactoryResetOverrides(preferences)
        // Generic user restrictions: swap the manual restriction source.
        devicePolicyProtections.filter(::isGenericRestriction).forEach { protection ->
            val override = override(preferences, protection.id) ?: return@forEach
            val restriction = protection.restriction ?: return@forEach
            val desired = if (launcherActive) {
                override
            } else {
                regularValue(
                    preferences, protection.id,
                    preferences.getBoolean(protection.id, false),
                )
            }
            SettingPolicyEnforcementManager.setManualRestriction(context, restriction, desired)
            check(
                SettingPolicyEnforcementManager.isManualRestrictionEnabled(
                    context, restriction,
                ) == desired,
            ) { "Android did not apply the launcher profile restriction $restriction." }
        }
        // Preference-only protections and guards: their services read
        // the regular preference key, so swap its value in/out. The
        // regular value itself is kept in the snapshot key.
        val preferenceKeys = preferenceOnlyIds +
            stageFiveGuardRules.map { it.preferenceKey }
        val editor = preferences.edit()
        var dirty = false
        preferenceKeys.forEach { key ->
            val override = override(preferences, key) ?: return@forEach
            val desired = if (launcherActive) {
                override
            } else {
                regularValue(preferences, key, preferences.getBoolean(key, false))
            }
            if (preferences.getBoolean(key, false) != desired ||
                !preferences.contains(key)
            ) {
                editor.putBoolean(key, desired)
                dirty = true
            }
        }
        if (dirty) {
            editor.commitChecked("Could not apply the launcher profile settings.")
        }
        applyStatusBar(context, preferences, launcherActive)
    }

    /**
     * The status shade has two switches: the launcher one and the
     * regular guard. Inside a launcher mode the launcher switch (or a
     * profile override of the guard) governs; outside, only the
     * regular guard does. Turning the launcher switch on therefore
     * never disables the shade in regular use after exit, and the
     * regular guard can still be enabled for regular use.
     */
    fun applyStatusBar(context: Context, preferences: SharedPreferences, launcherActive: Boolean) {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE)
            as DevicePolicyManager
        if (!dpm.isDeviceOwnerApp(context.packageName)) return
        if (preferences.getBoolean(OWNER_HIDE_SETTINGS, false)) return
        val regularGuard = regularValue(
            preferences, REGULAR_STATUS_BAR,
            preferences.getBoolean(REGULAR_STATUS_BAR, false),
        )
        // Kiosk/console always hides the regular status bar while a
        // Manul mode is active, regardless of the old toggle. Exit
        // restores exactly the regular guard.
        val desired = if (launcherActive) true else regularGuard
        check(dpm.setStatusBarDisabled(manulAdminComponent(context), desired)) {
            "Android did not apply the Manul status-bar policy."
        }
    }

    /** Drops every launcher override (full restore). */
    fun clear(preferences: SharedPreferences) {
        val editor = preferences.edit()
        preferences.all.keys
            .filter { it.startsWith(OVERRIDE_PREFIX) }
            .forEach { editor.remove(it) }
        runCatching {
            editor.commitChecked("Could not clear the launcher profile settings.")
        }
    }
}
