package com.manul.lock

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import android.provider.Settings
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal enum class HotspotToggleResult {
    SUCCESS,
    BLOCKED_BY_RESTRICTION,
    MISSING_WRITE_SETTINGS,
    DENIED,
}

/**
 * Best-effort hotspot toggle for the launcher/floating shade.
 *
 * Android has no public tethering toggle for ordinary apps before the
 * API 36 TetheringManager surface, and even that can be rejected by
 * carrier/OEM policy. The old tile called the hidden WifiManager method
 * and read the AP state back immediately: starting an AP is asynchronous
 * (it commonly takes seconds), so a request Android had accepted was
 * reported as "Android denied toggling the hotspot from here" and the
 * tile stayed stale because the AP-state broadcast was not listened to.
 *
 * This helper therefore tries, in order, the API 36 TetheringManager
 * (reflectively, so the app still compiles/runs on older releases), the
 * hidden WifiManager call OEM panels use, and the legacy global setting
 * when Manul holds WRITE_SECURE_SETTINGS. If turning the hotspot on is
 * refused while Wi-Fi station mode is on (older radios cannot do both),
 * it retries once with Wi-Fi off and restores Wi-Fi if that still fails.
 * Success is only reported after polling the real AP state to the target.
 *
 * A DISALLOW_CONFIG_TETHERING user restriction (Manul's own hotspot
 * guard / lock-hotspot-settings protection, or another admin) is never
 * bypassed: it is reported as its own result so the UI can say exactly
 * which protection to turn off.
 */
internal object HotspotToggle {

    // WifiManager.WIFI_AP_STATE_* values (hidden constants).
    private const val AP_STATE_DISABLING = 10
    private const val AP_STATE_DISABLED = 11
    private const val AP_STATE_ENABLING = 12
    private const val AP_STATE_ENABLED = 13

    private const val POLL_INTERVAL_MILLIS = 250L
    private const val POLL_TIMEOUT_MILLIS = 8_000L

    fun read(context: Context): Boolean? {
        val wifi = wifiManager(context) ?: return null
        runCatching {
            wifi.javaClass.getMethod("isWifiApEnabled").invoke(wifi) as? Boolean
        }.getOrNull()?.let { return it }
        return when (apState(wifi)) {
            AP_STATE_ENABLED, AP_STATE_ENABLING -> true
            AP_STATE_DISABLED, AP_STATE_DISABLING -> false
            else -> null
        }
    }

    /** Runs off the UI thread; [onResult] is delivered on the main thread. */
    fun toggle(context: Context, target: Boolean, onResult: (HotspotToggleResult) -> Unit) {
        val appContext = context.applicationContext
        Thread({
            val result = runCatching { toggleBlocking(appContext, target) }
                .getOrDefault(HotspotToggleResult.DENIED)
            Handler(Looper.getMainLooper()).post { onResult(result) }
        }, "manul-hotspot-toggle").apply { isDaemon = true }.start()
    }

    private fun toggleBlocking(context: Context, target: Boolean): HotspotToggleResult {
        if (read(context) == target) return HotspotToggleResult.SUCCESS

        val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager
        if (userManager?.hasUserRestriction(UserManager.DISALLOW_CONFIG_TETHERING) == true ||
            userManager?.hasUserRestriction("no_wifi_tethering") == true
        ) {
            QuickTileSupport.logFailure(
                context, "נקודה חמה", target,
                "DISALLOW_CONFIG_TETHERING פעיל (הגנת מנעול או מנהל אחר)",
            )
            return HotspotToggleResult.BLOCKED_BY_RESTRICTION
        }
        // setWifiApEnabled / TetheringManager enforce the
        // WRITE_SETTINGS app-op (user-granted on Android's Modify
        // system settings screen, or set by the installer; an owner
        // cannot grant it). Try once even when it reads missing --
        // some OEM paths accept the request anyway -- but never run
        // the whole attempt twice: the old code started tethering,
        // waited, then started it again, and mislabelled every
        // failure as the missing grant.
        val canWrite = QuickTileSupport.ensureWriteSettings(context)
        if (attempt(context, target) && awaitState(context, target)) {
            return HotspotToggleResult.SUCCESS
        }
        if (read(context) == target) return HotspotToggleResult.SUCCESS
        if (!canWrite) {
            QuickTileSupport.logFailure(
                context, "נקודה חמה", target,
                "חסרה הרשאת שינוי הגדרות מערכת (WRITE_SETTINGS)",
            )
            return HotspotToggleResult.MISSING_WRITE_SETTINGS
        }
        // The request may have been accepted but still be transitioning;
        // awaitState already waited, so only retry paths remain.
        if (read(context) == target) return HotspotToggleResult.SUCCESS

        if (target) {
            val wifi = wifiManager(context)
            if (wifi != null && wifi.isWifiEnabled) {
                // Older radios cannot run station Wi-Fi and the AP at the
                // same time; OEM panels turn Wi-Fi off first. Retry once
                // that way, and restore Wi-Fi if the hotspot still refuses.
                @Suppress("DEPRECATION")
                val wifiTurnedOff = runCatching { wifi.setWifiEnabled(false) }.getOrDefault(false)
                if (wifiTurnedOff) {
                    Thread.sleep(1_000L)
                    if (attempt(context, target) && awaitState(context, target)) {
                        return HotspotToggleResult.SUCCESS
                    }
                    if (read(context) == target) return HotspotToggleResult.SUCCESS
                    @Suppress("DEPRECATION")
                    runCatching { wifi.setWifiEnabled(true) }
                }
            }
        }
        if (read(context) == target) return HotspotToggleResult.SUCCESS
        QuickTileSupport.logFailure(
            context, "נקודה חמה", target,
            "כל נתיבי ההפעלה נדחו או לא שינו את מצב ה־AP (ייתכן חסימת ספק/יצרן)",
        )
        return HotspotToggleResult.DENIED
    }

    /** One round of every available request path. True if any was accepted. */
    private fun attempt(context: Context, target: Boolean): Boolean {
        if (Build.VERSION.SDK_INT >= 36 && requestViaTetheringManager(context, target)) {
            return true
        }
        // Official AOSP path is TetheringManager.startTethering; before
        // API 36 it is hidden, so call the legacy signature reflectively
        // (startTethering(type, showProvisioningUi, callback, handler)).
        if (requestViaLegacyTetheringManager(context, target)) return true
        if (requestViaWifiManager(context, target)) return true
        return requestViaGlobalSetting(context, target)
    }

    private fun requestViaLegacyTetheringManager(context: Context, target: Boolean): Boolean =
        runCatching {
            val manager = context.getSystemService("tethering") ?: return false
            if (!target) {
                manager.javaClass.getMethod("stopTethering", Int::class.javaPrimitiveType)
                    .invoke(manager, 0)
                return true
            }
            val callbackClass = Class.forName(
                "android.net.TetheringManager\$OnStartTetheringCallback",
            )
            val completed = CountDownLatch(1)
            val succeeded = AtomicBoolean(false)
            val callback = Proxy.newProxyInstance(
                callbackClass.classLoader, arrayOf(callbackClass),
            ) { proxy, method, _ ->
                when (method.name) {
                    "onTetheringStarted" -> { succeeded.set(true); completed.countDown(); null }
                    "onTetheringFailed" -> { completed.countDown(); null }
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> false
                    "toString" -> "ManulLegacyTetheringCallback"
                    else -> null
                }
            }
            manager.javaClass.getMethod(
                "startTethering",
                Int::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
                callbackClass,
                Handler::class.java,
            ).invoke(manager, 0, false, callback, Handler(Looper.getMainLooper()))
            val arrived = completed.await(5, TimeUnit.SECONDS)
            if (arrived && succeeded.get()) true
            else if (read(context) == true) true
            else {
                QuickTileSupport.logFailure(
                    context, "נקודה חמה", target,
                    "TetheringManager (legacy) דחה או לא אישר את ההפעלה",
                )
                false
            }
        }.onFailure { error ->
            QuickTileSupport.logFailure(
                context, "נקודה חמה", target,
                "TetheringManager (legacy) לא זמין", error,
            )
        }.getOrDefault(false)

    private fun requestViaTetheringManager(context: Context, target: Boolean): Boolean =
        runCatching {
            val manager = context.getSystemService("tethering") ?: return false
            val builderClass = Class.forName("android.net.TetheringManager\$TetheringRequest\$Builder")
            // TetheringManager.TETHERING_WIFI == 0. No custom
            // SoftApConfiguration is supplied: setting one requires
            // TETHER_PRIVILEGED, while the public API 36 start/stop
            // request itself accepts WRITE_SETTINGS. Android therefore
            // uses the persistent hotspot configuration, and carrier/OEM
            // provisioning can still reject the request.
            val request = builderClass.getConstructor(Int::class.javaPrimitiveType)
                .newInstance(0)
                .let { builder -> builderClass.getMethod("build").invoke(builder) }
            val callbackClass = Class.forName(
                if (target) {
                    "android.net.TetheringManager\$StartTetheringCallback"
                } else {
                    "android.net.TetheringManager\$StopTetheringCallback"
                },
            )
            val completed = CountDownLatch(1)
            val succeeded = AtomicBoolean(false)
            val errorCode = AtomicInteger(Int.MIN_VALUE)
            val callback = Proxy.newProxyInstance(
                callbackClass.classLoader,
                arrayOf(callbackClass),
            ) { proxy, method, args ->
                when (method.name) {
                    "onTetheringStarted", "onStopTetheringSucceeded" -> {
                        succeeded.set(true)
                        completed.countDown()
                        null
                    }
                    "onTetheringFailed", "onStopTetheringFailed" -> {
                        errorCode.set((args?.firstOrNull() as? Int) ?: -1)
                        completed.countDown()
                        null
                    }
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args?.firstOrNull()
                    "toString" -> "ManulTetheringCallback(target=$target)"
                    else -> when (method.returnType) {
                        java.lang.Boolean.TYPE -> false
                        Integer.TYPE -> 0
                        java.lang.Long.TYPE -> 0L
                        else -> null
                    }
                }
            }
            val executor = Executor { command -> command.run() }
            manager.javaClass.getMethod(
                if (target) "startTethering" else "stopTethering",
                request.javaClass,
                Executor::class.java,
                callbackClass,
            ).invoke(manager, request, executor, callback)

            // The old code ignored this callback and treated merely
            // invoking startTethering as acceptance, so a provisioning
            // failure blocked every fallback path for eight seconds.
            // Wait briefly for the real callback; on failure return
            // false immediately so WifiManager/global-setting fallbacks
            // still run. On timeout, only claim acceptance if the AP
            // state already reached the target.
            val callbackArrived = completed.await(3, TimeUnit.SECONDS)
            when {
                callbackArrived && succeeded.get() -> true
                callbackArrived -> {
                    QuickTileSupport.logFailure(
                        context, "נקודה חמה", target,
                        "TetheringManager דחה את הבקשה (קוד שגיאה ${errorCode.get()})",
                    )
                    false
                }
                read(context) == target -> true
                else -> {
                    QuickTileSupport.logFailure(
                        context, "נקודה חמה", target,
                        "TetheringManager לא החזיר callback תוך 3 שניות; מנסה נתיב גיבוי",
                    )
                    false
                }
            }
        }.onFailure { error ->
            QuickTileSupport.logFailure(
                context, "נקודה חמה", target,
                "TetheringManager לא זמין או דחה את הקריאה", error,
            )
        }.getOrDefault(false)

    private fun requestViaWifiManager(context: Context, target: Boolean): Boolean {
        val wifi = wifiManager(context) ?: return false
        return runCatching {
            val config = runCatching {
                wifi.javaClass.getMethod("getWifiApConfiguration").invoke(wifi)
                    as? android.net.wifi.WifiConfiguration
            }.getOrNull()
            val result = wifi.javaClass.getMethod(
                "setWifiApEnabled",
                android.net.wifi.WifiConfiguration::class.java,
                Boolean::class.javaPrimitiveType,
            ).invoke(wifi, config, target)
            // Older builds return Boolean; newer ones return void, which
            // reflection surfaces as null. Treating null as rejection
            // reported accepted requests as denied.
            result == null || result == true
        }.onFailure { error ->
            QuickTileSupport.logFailure(
                context, "נקודה חמה", target,
                "setWifiApEnabled נדחה", error,
            )
        }.getOrDefault(false)
    }

    private fun requestViaGlobalSetting(context: Context, target: Boolean): Boolean =
        runCatching {
            // Legacy OEM-observed switch; only writable with
            // WRITE_SECURE_SETTINGS (granted by the installer / ADB).
            Settings.Global.putInt(
                context.contentResolver,
                "wifi_ap_on",
                if (target) 1 else 0,
            )
        }.getOrDefault(false)

    private fun awaitState(context: Context, target: Boolean): Boolean {
        val deadline = System.currentTimeMillis() + POLL_TIMEOUT_MILLIS
        while (System.currentTimeMillis() < deadline) {
            if (read(context) == target) return true
            Thread.sleep(POLL_INTERVAL_MILLIS)
        }
        return read(context) == target
    }

    private fun apState(wifi: WifiManager): Int? = runCatching {
        wifi.javaClass.getMethod("getWifiApState").invoke(wifi) as? Int
    }.getOrNull()

    private fun wifiManager(context: Context): WifiManager? =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
}
