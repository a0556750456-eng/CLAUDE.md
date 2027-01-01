package com.manul.lock

import android.content.Context
import android.net.wifi.WifiManager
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
 * TETHER_ERROR_NO_ACCESS_TETHERING_PERMISSION (13) /
 * TETHER_ERROR_NO_CHANGE_TETHERING_PERMISSION (14): Android 16+
 * enforces TETHER_PRIVILEGED (signature|privileged) for the public
 * TetheringManager API, so an ordinary / Device Owner app is refused
 * with one of these. Retrying with Wi-Fi off cannot change that; the
 * honest path is the system hotspot settings (outside Lock Task).
 */
internal fun hotspotDenialIsPermission(errorCode: Int): Boolean =
    errorCode == 13 || errorCode == 14

/**
 * Best-effort hotspot toggle for the launcher/floating shade.
 *
 * Root cause of issues #175-#177 (still failing on 1535, SDK 35,
 * Device Owner, WRITE_SETTINGS granted): the only real request path
 * was gated to API 36+, and the pre-36 fallback looked up a callback
 * class that does not exist (`TetheringManager$OnStartTetheringCallback`;
 * the legacy callback is `ConnectivityManager$OnStartTetheringCallback`,
 * an abstract class a dynamic Proxy cannot implement), then fell
 * through to `WifiManager.setWifiApEnabled`, which modern Android
 * removed. Every path was dead before it started, and each dead path
 * logged its own error.
 *
 * The working request surface on Android 15 and below is the same
 * TetheringManager start/stop API that became public in API 36: it
 * existed as a system API before, its callbacks are interfaces (so a
 * Proxy can implement them), and the tethering service accepted a
 * WRITE_SETTINGS holder. It is therefore tried reflectively on every
 * release, not only API 36+. On API 36+ the service enforces
 * TETHER_PRIVILEGED and refuses with error 13/14; that is reported
 * honestly and the UI opens the system hotspot settings instead of
 * leaving a dead button (never from Lock Task).
 *
 * Fallbacks after TetheringManager: ConnectivityManager.stopTethering
 * for turning off, the hidden WifiManager call on old OEM builds, and
 * the legacy global setting with WRITE_SECURE_SETTINGS. Intermediate
 * unavailable paths are collected into one final log line instead of
 * one error report per dead path. If turning on is refused (but not
 * for permission) while Wi-Fi station mode is on, it retries once
 * with Wi-Fi off and restores Wi-Fi if that still fails. Success is
 * only reported after polling the real AP state to the target.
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
        val reasons = mutableListOf<String>()
        if (attempt(context, target, reasons) && awaitState(context, target)) {
            return HotspotToggleResult.SUCCESS
        }
        if (read(context) == target) return HotspotToggleResult.SUCCESS
        if (!canWrite) {
            QuickTileSupport.logFailure(
                context, "נקודה חמה", target,
                "חסרה הרשאת שינוי הגדרות מערכת (WRITE_SETTINGS); " +
                    reasons.joinToString("; "),
            )
            return HotspotToggleResult.MISSING_WRITE_SETTINGS
        }
        if (read(context) == target) return HotspotToggleResult.SUCCESS

        // A permission refusal (API 36+ TETHER_PRIVILEGED) cannot be
        // fixed by turning Wi-Fi off; do not disturb the radio for it.
        if (target && !hotspotDenialIsPermission(lastTetheringErrorCode)) {
            val wifi = wifiManager(context)
            if (wifi != null && wifi.isWifiEnabled) {
                // Older radios cannot run station Wi-Fi and the AP at the
                // same time; OEM panels turn Wi-Fi off first. Retry once
                // that way, and restore Wi-Fi if the hotspot still refuses.
                @Suppress("DEPRECATION")
                val wifiTurnedOff = runCatching { wifi.setWifiEnabled(false) }.getOrDefault(false)
                if (wifiTurnedOff) {
                    Thread.sleep(1_000L)
                    if (attempt(context, target, reasons) && awaitState(context, target)) {
                        return HotspotToggleResult.SUCCESS
                    }
                    if (read(context) == target) return HotspotToggleResult.SUCCESS
                    @Suppress("DEPRECATION")
                    runCatching { wifi.setWifiEnabled(true) }
                }
            }
        }
        if (read(context) == target) return HotspotToggleResult.SUCCESS
        // One log line naming every path that was tried and why it
        // failed, instead of one error report per dead path (#175-177).
        QuickTileSupport.logFailure(
            context, "נקודה חמה", target,
            "כל נתיבי ההפעלה נדחו או לא שינו את מצב ה־AP: " +
                reasons.distinct().joinToString("; ").ifBlank { "אין פרטים" },
        )
        return HotspotToggleResult.DENIED
    }

    // Last TetheringManager callback error, for the permission check
    // above. Written on the toggle thread only.
    @Volatile private var lastTetheringErrorCode: Int = Int.MIN_VALUE

    /** One round of every available request path. True if any was accepted. */
    private fun attempt(
        context: Context,
        target: Boolean,
        reasons: MutableList<String>,
    ): Boolean {
        // TetheringManager start/stop on every release: public from
        // API 36, the same system API (interface callbacks) before it.
        // Gating this to 36+ left Android 15 with only dead fallbacks.
        if (requestViaTetheringManager(context, target, reasons)) return true
        if (!target && requestViaConnectivityManagerStop(context, reasons)) return true
        if (requestViaWifiManager(context, target, reasons)) return true
        return requestViaGlobalSetting(context, target)
    }

    /**
     * Turning off only: ConnectivityManager.stopTethering(int) needs no
     * callback instance. (The matching startTethering needs an instance
     * of the abstract ConnectivityManager$OnStartTetheringCallback, which
     * a Proxy cannot implement; TetheringManager above is that path.)
     */
    private fun requestViaConnectivityManagerStop(
        context: Context,
        reasons: MutableList<String>,
    ): Boolean =
        runCatching {
            val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE)
                ?: return false
            manager.javaClass.getMethod("stopTethering", Int::class.javaPrimitiveType)
                .invoke(manager, 0)
            true
        }.onFailure { error ->
            reasons += "ConnectivityManager.stopTethering לא זמין " +
                "(${error.javaClass.simpleName})"
        }.getOrDefault(false)

    private fun requestViaTetheringManager(
        context: Context,
        target: Boolean,
        reasons: MutableList<String>,
    ): Boolean =
        runCatching {
            val manager = context.getSystemService("tethering") ?: return false
            val builderClass = Class.forName("android.net.TetheringManager\$TetheringRequest\$Builder")
            // TetheringManager.TETHERING_WIFI == 0. No custom
            // SoftApConfiguration is supplied: setting one requires
            // TETHER_PRIVILEGED. Android therefore uses the persistent
            // hotspot configuration, and carrier/OEM provisioning can
            // still reject the request. Show the carrier entitlement UI
            // only outside Lock Task, where it is not an escape hatch;
            // inside, a provisioning refusal is reported as-is.
            val request = builderClass.getConstructor(Int::class.javaPrimitiveType)
                .newInstance(0)
                .let { builder ->
                    if (target && !QuickTileSupport.isLockTaskActive(context)) {
                        runCatching {
                            builderClass.getMethod(
                                "setShouldShowEntitlementUi",
                                Boolean::class.javaPrimitiveType,
                            ).invoke(builder, true)
                        }
                    }
                    builderClass.getMethod("build").invoke(builder)
                }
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
                    lastTetheringErrorCode = errorCode.get()
                    reasons += "TetheringManager דחה את הבקשה " +
                        "(קוד שגיאה ${errorCode.get()})"
                    false
                }
                read(context) == target -> true
                else -> {
                    reasons += "TetheringManager לא החזיר callback תוך 3 שניות"
                    false
                }
            }
        }.onFailure { error ->
            // Unwrap reflection so the log names the real refusal
            // (SecurityException / hidden-API block), not the wrapper.
            val cause = (error as? java.lang.reflect.InvocationTargetException)
                ?.targetException ?: error
            reasons += "TetheringManager לא זמין או דחה את הקריאה " +
                "(${cause.javaClass.simpleName}: ${cause.message})"
        }.getOrDefault(false)

    private fun requestViaWifiManager(
        context: Context,
        target: Boolean,
        reasons: MutableList<String>,
    ): Boolean {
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
            // Removed on modern Android (NoSuchMethodException): a
            // collected reason, not its own error report (#176).
            reasons += "setWifiApEnabled לא זמין (${error.javaClass.simpleName})"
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
