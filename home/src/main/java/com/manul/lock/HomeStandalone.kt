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
        LauncherApp(
            info.loadLabel(context.packageManager).toString(),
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
    val intent = context.packageManager.getLaunchIntentForPackage(packageName)
    if (intent == null) {
        Toast.makeText(context, strings.appLaunchUnavailable, Toast.LENGTH_LONG).show()
        return
    }
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }.onFailure {
        Toast.makeText(context, strings.appLaunchUnavailable, Toast.LENGTH_LONG).show()
    }
}
