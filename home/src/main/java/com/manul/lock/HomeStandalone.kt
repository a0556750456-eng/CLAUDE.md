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
import android.graphics.drawable.Drawable
import android.graphics.drawable.AdaptiveIconDrawable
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


/** Standalone stand-in for Manul's generated BuildConfig, used by the
 * shared PermanentHttps copy in the Home app. */
internal object BuildConfig {
    const val SUPABASE_URL = "https://gzhtftejgothblhahkqo.supabase.co"
    const val VERSION_NAME = "home"
}


/** Standalone stand-in: the Home app runs no VPN of its own. Manul's
 * tunnel is DNS-only, so the shared PermanentHttps manual path still
 * reaches the network directly from here. */
internal object ManulVpnService {
    fun isTunnelActive(): Boolean = false
    fun protectInfrastructureSocket(socket: java.net.Socket): Boolean = false
    fun infrastructureNetwork(): android.net.Network? = null
}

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

/**
 * The standalone Home app has no master-password store of its own
 * (Manul's lives in Manul's private data), so there is nothing to
 * verify here -- same rule as a Manul install with no master
 * password set. Inside Manul, the real check runs against Manul's
 * preferences before a legacy plain backup is accepted.
 */
internal fun freshAdminPasswordOk(
    preferences: SharedPreferences,
    password: String,
): Boolean = true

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
    private val cache = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val versions = HashMap<String, Long>()

    fun peek(packageName: String): Bitmap? = cache.get(packageName)

    fun load(context: Context, packageName: String): Bitmap? {
        val pm = context.packageManager
        val version = runCatching {
            @Suppress("DEPRECATION") pm.getPackageInfo(packageName, 0).lastUpdateTime
        }.getOrDefault(0L)
        synchronized(versions) {
            cache.get(packageName)?.let { cached ->
                if (versions[packageName] == version) return cached
            }
        }
        val drawable = loadDrawable(context, packageName) ?: return null
        val bitmap = runCatching { render(drawable, 192) }.getOrNull() ?: return null
        synchronized(versions) { versions[packageName] = version }
        cache.put(packageName, bitmap)
        return bitmap
    }

    private fun loadDrawable(context: Context, packageName: String): Drawable? {
        val pm = context.packageManager
        // 1) The launcher activity's own icon (aliases included).
        runCatching {
            val probe = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER).setPackage(packageName)
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    probe,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(probe, PackageManager.MATCH_ALL)
            }
            resolved.firstOrNull()?.loadIcon(pm)
        }.getOrNull()?.let { return it }
        // 2) Application icon.
        runCatching { pm.getApplicationIcon(packageName) }.getOrNull()?.let { return it }
        // 3) ApplicationInfo icon (MATCH_ALL sees hidden/disabled too).
        runCatching {
            pm.getApplicationInfo(packageName, PackageManager.MATCH_ALL).loadIcon(pm)
        }.getOrNull()?.let { return it }
        return null
    }

    private fun render(drawable: Drawable, size: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val icon = drawable.mutate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && icon is AdaptiveIconDrawable) {
            val inset = (size * (1f - 108f / 72f) / 2f).toInt()
            listOfNotNull(icon.background, icon.foreground).forEach { layer ->
                layer.setBounds(inset, inset, size - inset, size - inset)
                layer.draw(canvas)
            }
        } else {
            icon.setBounds(0, 0, size, size)
            icon.draw(canvas)
        }
        return bitmap
    }
}

/**
 * Blocked packages reported by Manul through its signature-protected
 * provider. Empty when Manul is not installed or not reachable: the
 * Home app then works standalone. Compatibility: provider protocol
 * version is read first; unknown major versions are ignored safely.
 */
internal fun manulBlockedPackages(context: Context): Set<String>? {
    if (context.packageName == "com.manul.lock") return emptySet()
    val manulInstalled = runCatching {
        context.packageManager.getPackageInfo("com.manul.lock", 0)
    }.isSuccess
    if (!manulInstalled) return emptySet()
    val cache = context.getSharedPreferences("manul_home_blocked_cache", Context.MODE_PRIVATE)
    val result = runCatching {
        val uri = android.net.Uri.parse("content://com.manul.lock.home_state/blocked")
        val blocked = mutableSetOf<String>()
        val cursor = context.contentResolver.query(
            uri, arrayOf("package", "protocol"), null, null, null,
        ) ?: error("Manul provider returned no cursor")
        cursor.use {
            val pkgIndex = it.getColumnIndex("package")
            val protocolIndex = it.getColumnIndex("protocol")
            check(pkgIndex >= 0 && protocolIndex >= 0) { "Manul provider protocol missing" }
            while (it.moveToNext()) {
                check(it.getInt(protocolIndex) == 1) { "Unknown Manul provider protocol" }
                it.getString(pkgIndex)?.let { pkg -> blocked += pkg }
            }
        }
        blocked
    }
    return result.fold(
        onSuccess = { blocked ->
            cache.edit().putStringSet("blocked", blocked).apply()
            blocked
        },
        // Fail closed with the last known blocked set; with no cache
        // yet, null tells the catalog to show nothing rather than
        // reveal disabled/suspended/hidden apps by name and icon.
        onFailure = { cache.getStringSet("blocked", null)?.toSet() },
    )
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
    val blocked = manulBlockedPackages(context) ?: return emptyList()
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
