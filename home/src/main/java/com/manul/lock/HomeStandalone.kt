package com.manul.lock

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.util.LruCache
import android.widget.Toast
import java.util.Locale

/**
 * Standalone implementations for the separate Manul Home app
 * (com.manul.home). The shared launcher screen calls the same names
 * Manul provides internally; here they work without Manul installed,
 * and merge Manul's blocked state when Manul is present.
 */

internal data class LauncherApp(
    val label: String,
    val packageName: String,
    val category: Int,
    val system: Boolean = false,
    val hidden: Boolean = false,
)

internal data class StageNineStrings(val hebrew: Boolean) {
    val appLaunchUnavailable: String
        get() = if (hebrew) "לא ניתן להפעיל את האפליקציה שנבחרה."
        else "Could not launch the selected app."
}

internal object StageTenAutomation {
    const val PREF_SCHEDULED_LAUNCHER_MODE = "stage10_scheduled_launcher_mode"
    const val PREF_SCHEDULED_LAUNCHER_APPS = "stage10_scheduled_launcher_apps"
}

internal enum class ScheduledHomeMode { NORMAL, CONSOLE, MULTI_KIOSK, SINGLE_KIOSK }

internal const val MULTI_HOME_APPS = "stage9_multi_home_apps"
internal const val MULTI_HOME_INITIALIZED = "stage9_multi_home_initialized"
internal const val MULTI_WIDGETS_KEY = "stage9_multi_widgets"

internal fun resolveHomeMembership(
    initialized: Boolean,
    savedHomeApps: Set<String>,
    approvedApps: Set<String>,
    drawerOnlyApps: Set<String>,
    folderMembers: Set<String>,
    dockApps: Set<String>,
): Set<String> = if (initialized) {
    savedHomeApps intersect approvedApps
} else {
    approvedApps - drawerOnlyApps - folderMembers - dockApps
}

internal fun loadKioskFolders(preferences: SharedPreferences): Map<String, Set<String>> =
    emptyMap()

internal fun validLockedUrl(value: String): Boolean =
    value.startsWith("https://") || value.startsWith("http://")

internal fun recordLastLaunched(preferences: SharedPreferences, packageName: String) {
    preferences.edit().putString("last_launched_package", packageName).apply()
}

internal fun manulAdminComponent(context: Context): ComponentName =
    ComponentName("com.manul.lock", "com.manul.lock.ManulDeviceAdminReceiver")

internal object ManulMediaNotificationListener {
    @Volatile
    private var instance: android.service.notification.NotificationListenerService? = null

    fun register(service: android.service.notification.NotificationListenerService) {
        instance = service
    }

    fun unregister(service: android.service.notification.NotificationListenerService) {
        if (instance === service) instance = null
    }

    fun activeSnapshot(): List<android.service.notification.StatusBarNotification> =
        runCatching { instance?.activeNotifications?.toList().orEmpty() }
            .getOrDefault(emptyList())
}

internal object LauncherIconCache {
    private val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun load(context: Context, packageName: String): Bitmap? {
        val pm = context.packageManager
        return try {
            @Suppress("DEPRECATION")
            val version = pm.getPackageInfo(packageName, 0).lastUpdateTime
            val size = (96 * context.resources.displayMetrics.density).toInt().coerceIn(192, 384)
            val key = "$packageName:$version:$size"
            cache.get(key) ?: pm.getApplicationIcon(packageName).mutate().let { drawable ->
                val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                drawable.setBounds(0, 0, size, size)
                drawable.draw(Canvas(bitmap))
                cache.put(key, bitmap)
                bitmap
            }
        } catch (error: PackageManager.NameNotFoundException) {
            null
        }
    }
}

/**
 * Blocked packages reported by Manul through its signature-protected
 * provider. Empty when Manul is not installed or not reachable: the
 * Home app then works standalone. Compatibility: provider protocol
 * version is read first; unknown major versions are ignored safely.
 */
internal fun manulBlockedPackages(context: Context): Set<String> {
    if (context.packageName == "com.manul.lock") return emptySet()
    return runCatching {
        val uri = android.net.Uri.parse("content://com.manul.lock.home_state/blocked")
        val blocked = mutableSetOf<String>()
        context.contentResolver.query(uri, arrayOf("package", "protocol"), null, null, null)
            ?.use { cursor ->
                val pkgIndex = cursor.getColumnIndex("package")
                val protocolIndex = cursor.getColumnIndex("protocol")
                while (cursor.moveToNext()) {
                    val protocol = if (protocolIndex >= 0) cursor.getInt(protocolIndex) else 1
                    if (protocol != 1) return@runCatching emptySet()
                    if (pkgIndex >= 0) cursor.getString(pkgIndex)?.let { blocked += it }
                }
            }
        blocked
    }.getOrDefault(emptySet())
}

/** Internal vendor/system services are not user apps: keep them out of
 *  the drawer/search while keeping useful system apps (Settings,
 *  Phone, Camera, Gallery, Clock, Files, Play, browser...). */
internal fun isInternalSystemService(
    packageName: String,
    label: String,
    system: Boolean,
    category: Int,
): Boolean {
    if (!system) return false
    val pkg = packageName.lowercase()
    val useful = listOf(
        "com.android.settings", "com.android.dialer", "com.google.android.dialer",
        "com.android.contacts", "com.google.android.contacts", "com.android.camera",
        "com.google.android.googlecamera", "com.android.gallery", "com.google.android.apps.photos",
        "com.android.deskclock", "com.google.android.deskclock", "com.android.calendar",
        "com.google.android.calendar", "com.android.calculator", "com.google.android.calculator",
        "com.android.documentsui", "com.google.android.documentsui", "com.android.chrome",
        "com.android.vending", "com.android.mms", "com.google.android.apps.messaging",
        "com.miui.gallery", "com.android.camera2", "com.sec.android.app.camera",
        "com.samsung.android.dialer", "com.samsung.android.contacts",
        "com.android.soundrecorder", "com.android.fmradio", "com.android.browser",
        "com.google.android.apps.maps", "com.google.android.youtube",
        "com.android.stk", "com.android.simtoolkit",
    )
    if (useful.any { pkg == it || pkg.startsWith("$it.") }) return false
    val internalPrefixes = listOf(
        "com.mediatek.", "com.mtk.", "vendor.", "com.qualcomm.", "com.qti.",
        "com.android.internal", "com.sec.factory", "com.samsung.android.service.",
        "com.miui.analytics", "com.xiaomi.joyose", "com.android.cts",
        "com.android.shell", "com.android.providers.", "com.android.server.",
        "org.codeaurora.", "com.spreadtrum.", "com.unisoc.", "com.transsion.",
    )
    if (internalPrefixes.any { pkg.startsWith(it) }) return true
    val cleanLabel = label.trim()
    if (cleanLabel.isBlank() || cleanLabel == packageName) return true
    // Vendor acronym services (MTK..., STNFC, DTI) with no app category.
    val acronym = cleanLabel.replace(" ", "").let {
        it.length in 2..8 && it.all { c -> c.isUpperCase() || c.isDigit() }
    }
    if (acronym && category == ApplicationInfo.CATEGORY_UNDEFINED) return true
    val internalWords = listOf(
        "factory", "engineer", "nvram", "cit test", "hardware test",
        "mmi test", "aging test", "debug logger", "log service",
    )
    if (internalWords.any { cleanLabel.lowercase().contains(it) }) return true
    return false
}


internal fun launcherApps(context: Context): List<LauncherApp> {
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.packageManager.queryIntentActivities(
            intent,
            PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()),
        )
    } else {
        @Suppress("DEPRECATION")
        context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
    }
    val blocked = manulBlockedPackages(context)
    return resolved.mapNotNull { info ->
        val packageName = info.activityInfo?.packageName ?: return@mapNotNull null
        if (packageName == context.packageName) return@mapNotNull null
        val label = info.loadLabel(context.packageManager).toString()
        val appInfo = info.activityInfo.applicationInfo
        if (isInternalSystemService(
                packageName, label,
                appInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                appInfo.category,
            )
        ) return@mapNotNull null
        LauncherApp(
            label,
            packageName,
            info.activityInfo.applicationInfo.category,
            info.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0,
            hidden = packageName in blocked,
        )
    }.distinctBy { it.packageName }
        .sortedBy { it.label.lowercase(Locale.getDefault()) }
}

internal fun launchApp(
    context: Context,
    packageName: String,
    androidTvMode: Boolean,
    strings: StageNineStrings,
) {
    val appInfo = runCatching {
        context.packageManager.getApplicationInfo(packageName, 0)
    }.getOrNull()
    if (appInfo == null || !appInfo.enabled) {
        Toast.makeText(context, strings.appLaunchUnavailable, Toast.LENGTH_LONG).show()
        return
    }
    // Settings: main screen only, never Safety & Emergency (the
    // launch intent resolves to that alias on some vendor builds).
    val intent = if (isMainSettingsPackage(packageName)) {
        mainSettingsIntent(context)
    } else {
        context.packageManager.getLaunchIntentForPackage(packageName)
    }
    if (intent == null) {
        Toast.makeText(context, strings.appLaunchUnavailable, Toast.LENGTH_LONG).show()
        return
    }
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }.onFailure {
        Toast.makeText(context, strings.appLaunchUnavailable, Toast.LENGTH_LONG).show()
    }
}
