package com.manul.lock

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager

/**
 * Accurate enabled-check for Manul's three dedicated Accessibility services
 * (Settings/shade, WhatsApp, Media/keyword). Each service is approved
 * separately in Android's Accessibility settings; approving one does not
 * approve the others.
 *
 * Why not compare the raw Settings.Secure string to
 * ComponentName.flattenToString()? Android and OEM Settings apps write the
 * enabled-services list in two forms: the long form
 * "com.manul.lock/com.manul.lock.SettingsAndShadeAccessibilityService" and
 * the short form "com.manul.lock/.SettingsAndShadeAccessibilityService".
 * An exact string comparison against only the long form reports a service
 * the user just approved as inactive ("לא פעיל"/"כבוי"). Parsing every
 * entry back into a ComponentName accepts both forms.
 *
 * The AccessibilityManager list is checked as well: it is the system's own
 * record of enabled services and stays correct even if the secure setting
 * string is formatted unexpectedly.
 */
fun isManulAccessibilityServiceEnabled(
    context: Context,
    serviceClass: Class<out AccessibilityService>,
): Boolean {
    val component = ComponentName(context, serviceClass)
    // Do not gate on ACCESSIBILITY_ENABLED first: some OEM builds leave
    // that global flag at 0 (or flip it during an app update) while the
    // service is still listed/enabled, which made an approved service
    // suddenly read as "מושבת". The manager list and the enabled-services
    // list below are the authoritative records.
    val enabledServices = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
    ).orEmpty()
    val listedInSettings = enabledServices.split(':').any { entry ->
        val parsed = ComponentName.unflattenFromString(entry.trim())
        parsed == component ||
            entry.trim().equals(component.flattenToString(), ignoreCase = true) ||
            entry.trim().equals(component.flattenToShortString(), ignoreCase = true)
    }
    val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
    val enabledInManager = manager
        ?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        ?.any { info ->
            val id = info.id ?: return@any false
            ComponentName.unflattenFromString(id) == component ||
                id.equals(component.flattenToString(), ignoreCase = true) ||
                id.equals(component.flattenToShortString(), ignoreCase = true)
        } == true
    val globalEnabled = Settings.Secure.getInt(
        context.contentResolver,
        Settings.Secure.ACCESSIBILITY_ENABLED,
        0,
    ) == 1
    if (enabledInManager || (listedInSettings && globalEnabled)) {
        rememberAccessibilityServiceEnabled(context, component)
        return true
    }
    // Recovery: Android/OEM builds sometimes drop an approved service
    // from the enabled list (or clear the global flag) when the app is
    // updated. If this service was seen enabled before the last app
    // update and Manul holds WRITE_SECURE_SETTINGS (grantable via ADB /
    // provisioning), restore exactly this component, preserving every
    // other enabled service, and verify by re-reading. Without that
    // permission no app may re-enable accessibility itself, so this
    // returns false and the UI sends the user to Android settings.
    // A service the user deliberately turned off after the update is
    // not restored: its last-seen-enabled time is after the update.
    if (restoreAccessibilityServiceAfterUpdate(context, component, enabledServices)) {
        rememberAccessibilityServiceEnabled(context, component)
        return true
    }
    return false
}

private const val ACCESSIBILITY_STATUS_PREFS = "manul_accessibility_status"

@Volatile private var cachedLastUpdateTime: Long = -1L

private fun rememberAccessibilityServiceEnabled(context: Context, component: ComponentName) {
    runCatching {
        val prefs = context.getSharedPreferences(ACCESSIBILITY_STATUS_PREFS, Context.MODE_PRIVATE)
        val key = "enabled_at_${component.className}"
        val stored = prefs.getLong(key, 0L)
        val now = System.currentTimeMillis()
        if (cachedLastUpdateTime < 0L) {
            cachedLastUpdateTime = runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
            }.getOrDefault(0L)
        }
        // This check runs from screens and every remote sync; writing a
        // timestamp each time is needless disk work. Refresh only when
        // stale or when it predates the last app update (the recovery
        // logic compares against that boundary).
        if (stored > 0L && now - stored < 24 * 60 * 60_000L &&
            stored >= cachedLastUpdateTime
        ) {
            return
        }
        prefs.edit().putLong(key, now).apply()
    }
}

private fun restoreAccessibilityServiceAfterUpdate(
    context: Context,
    component: ComponentName,
    currentEnabledServices: String,
): Boolean {
    if (context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) !=
        PackageManager.PERMISSION_GRANTED
    ) {
        return false
    }
    val lastSeenEnabled = context
        .getSharedPreferences(ACCESSIBILITY_STATUS_PREFS, Context.MODE_PRIVATE)
        .getLong("enabled_at_${component.className}", 0L)
    if (lastSeenEnabled <= 0L) return false
    val lastUpdate = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
    }.getOrDefault(0L)
    if (lastUpdate <= 0L || lastSeenEnabled >= lastUpdate) return false
    return runCatching {
        val entries = currentEnabledServices.split(':')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toMutableList()
        val flat = component.flattenToString()
        if (entries.none {
                ComponentName.unflattenFromString(it) == component ||
                    it.equals(component.flattenToShortString(), ignoreCase = true)
            }
        ) {
            entries += flat
        }
        val wroteList = Settings.Secure.putString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            entries.joinToString(":"),
        )
        val wroteGlobal = Settings.Secure.putInt(
            context.contentResolver,
            Settings.Secure.ACCESSIBILITY_ENABLED,
            1,
        )
        wroteList && wroteGlobal &&
            Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ).orEmpty().split(':').any {
                ComponentName.unflattenFromString(it.trim()) == component
            }
    }.getOrDefault(false)
}

/** True when at least one of Manul's three dedicated services is enabled. */
fun isAnyManulAccessibilityServiceEnabled(context: Context): Boolean =
    listOf(
        SettingsAndShadeAccessibilityService::class.java,
        WhatsAppGuardAccessibilityService::class.java,
        MediaAndKeywordAccessibilityService::class.java,
    ).any { isManulAccessibilityServiceEnabled(context, it) }
