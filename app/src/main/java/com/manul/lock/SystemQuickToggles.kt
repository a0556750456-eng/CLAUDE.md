package com.manul.lock

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.UserManager
import android.provider.Settings
import android.app.admin.DevicePolicyManager

internal enum class QuickToggleResult {
    SUCCESS,
    BLOCKED_BY_RESTRICTION,
    DENIED,
}

/**
 * Best-effort airplane-mode / battery-saver toggles for the quick shade.
 *
 * Neither has a public API for ordinary apps:
 *  - Airplane mode: the old tile wrote Settings.Global.AIRPLANE_MODE_ON
 *    from the UI thread and immediately read it back. Without
 *    WRITE_SECURE_SETTINGS (granted by the installer / ADB) the write is
 *    silently refused, and even a successful write needs the system to
 *    react. As Device/Profile Owner, DevicePolicyManager.setGlobalSetting
 *    is the supported path for AIRPLANE_MODE_ON.
 *  - Battery saver: the old tile only tried the hidden
 *    PowerManager.setPowerSaveModeEnabled reflection, which is blocked by
 *    hidden-API enforcement and needs the signature DEVICE_POWER
 *    permission, so it always reported "Android denied". The system
 *    itself observes Settings.Global "low_power" (the same setting the
 *    shell/QS path flips), writable with WRITE_SECURE_SETTINGS.
 *
 * Both therefore try every path Android/OEMs expose, run off the UI
 * thread, and only report success after polling the real state to the
 * target. Manul's own airplane lock (DISALLOW_AIRPLANE_MODE) is never
 * bypassed; it is reported separately so the UI can say what to turn off.
 */
internal object SystemQuickToggles {

    private const val POLL_INTERVAL_MILLIS = 250L
    private const val POLL_TIMEOUT_MILLIS = 8_000L

    fun readAirplane(context: Context): Boolean? = runCatching {
        Settings.Global.getInt(
            context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, -1,
        ).takeIf { it >= 0 }?.let { it != 0 }
    }.getOrNull()

    fun readBatterySaver(context: Context): Boolean? = runCatching {
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isPowerSaveMode
    }.getOrNull()

    fun toggleAirplane(
        context: Context,
        target: Boolean,
        onResult: (QuickToggleResult) -> Unit,
    ) = runAsync(onResult) { toggleAirplaneBlocking(context.applicationContext, target) }

    fun toggleBatterySaver(
        context: Context,
        target: Boolean,
        onResult: (QuickToggleResult) -> Unit,
    ) = runAsync(onResult) { toggleBatterySaverBlocking(context.applicationContext, target) }

    private fun runAsync(
        onResult: (QuickToggleResult) -> Unit,
        work: () -> QuickToggleResult,
    ) {
        Thread({
            val result = runCatching(work).getOrDefault(QuickToggleResult.DENIED)
            Handler(Looper.getMainLooper()).post { onResult(result) }
        }, "manul-quick-toggle").apply { isDaemon = true }.start()
    }

    private fun toggleAirplaneBlocking(context: Context, target: Boolean): QuickToggleResult {
        if (readAirplane(context) == target) return QuickToggleResult.SUCCESS

        val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager
        if (userManager?.hasUserRestriction(UserManager.DISALLOW_AIRPLANE_MODE) == true) {
            return QuickToggleResult.BLOCKED_BY_RESTRICTION
        }

        // Supported owner path first, then the secure-settings write the
        // installer-granted WRITE_SECURE_SETTINGS allows.
        if (writeAirplaneViaOwner(context, target) && awaitAirplane(context, target)) {
            return QuickToggleResult.SUCCESS
        }
        if (writeAirplaneViaSetting(context, target) && awaitAirplane(context, target)) {
            return QuickToggleResult.SUCCESS
        }
        return if (readAirplane(context) == target) {
            QuickToggleResult.SUCCESS
        } else {
            QuickToggleResult.DENIED
        }
    }

    private fun writeAirplaneViaOwner(context: Context, target: Boolean): Boolean =
        runCatching {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE)
                as DevicePolicyManager
            if (!dpm.isDeviceOwnerApp(context.packageName) &&
                !dpm.isProfileOwnerApp(context.packageName)
            ) {
                return false
            }
            dpm.setGlobalSetting(
                adminComponent(context),
                Settings.Global.AIRPLANE_MODE_ON,
                if (target) "1" else "0",
            )
            true
        }.getOrDefault(false)

    private fun writeAirplaneViaSetting(context: Context, target: Boolean): Boolean {
        val wrote = runCatching {
            Settings.Global.putInt(
                context.contentResolver,
                Settings.Global.AIRPLANE_MODE_ON,
                if (target) 1 else 0,
            )
        }.getOrDefault(false)
        if (wrote) {
            // Protected broadcast: system apps only, but some OEM builds
            // accept it from WRITE_SECURE_SETTINGS holders. Best effort.
            runCatching {
                context.sendBroadcast(
                    Intent(Intent.ACTION_AIRPLANE_MODE_CHANGED)
                        .putExtra("state", target),
                )
            }
        }
        return wrote
    }

    private fun toggleBatterySaverBlocking(
        context: Context,
        target: Boolean,
    ): QuickToggleResult {
        if (readBatterySaver(context) == target) return QuickToggleResult.SUCCESS

        // The system observes the low_power global setting; this is the
        // path that actually flips battery saver with
        // WRITE_SECURE_SETTINGS. Turning off must also clear the sticky
        // flag, or the system re-enables saver on its own.
        if (writeLowPowerViaOwner(context, target) && awaitBatterySaver(context, target)) {
            return QuickToggleResult.SUCCESS
        }
        if (writeLowPowerSetting(context, target) && awaitBatterySaver(context, target)) {
            return QuickToggleResult.SUCCESS
        }
        if (requestViaPowerManagerReflection(context, target) &&
            awaitBatterySaver(context, target)
        ) {
            return QuickToggleResult.SUCCESS
        }
        return if (readBatterySaver(context) == target) {
            QuickToggleResult.SUCCESS
        } else {
            QuickToggleResult.DENIED
        }
    }

    private fun writeLowPowerViaOwner(context: Context, target: Boolean): Boolean =
        runCatching {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE)
                as DevicePolicyManager
            if (!dpm.isDeviceOwnerApp(context.packageName) &&
                !dpm.isProfileOwnerApp(context.packageName)
            ) {
                return false
            }
            if (!target) {
                runCatching {
                    dpm.setGlobalSetting(adminComponent(context), "low_power_sticky", "0")
                }
            }
            dpm.setGlobalSetting(
                adminComponent(context), "low_power", if (target) "1" else "0",
            )
            true
        }.getOrDefault(false)

    private fun writeLowPowerSetting(context: Context, target: Boolean): Boolean =
        runCatching {
            if (!target) {
                Settings.Global.putInt(context.contentResolver, "low_power_sticky", 0)
            }
            Settings.Global.putInt(
                context.contentResolver,
                "low_power",
                if (target) 1 else 0,
            )
        }.getOrDefault(false)

    private fun requestViaPowerManagerReflection(
        context: Context,
        target: Boolean,
    ): Boolean = runCatching {
        val powerManager =
            context.getSystemService(Context.POWER_SERVICE) as PowerManager
        powerManager.javaClass
            .getMethod("setPowerSaveModeEnabled", Boolean::class.javaPrimitiveType)
            .invoke(powerManager, target)
        true
    }.getOrDefault(false)

    private fun awaitAirplane(context: Context, target: Boolean): Boolean =
        awaitState(target) { readAirplane(context) }

    private fun awaitBatterySaver(context: Context, target: Boolean): Boolean =
        awaitState(target) { readBatterySaver(context) }

    private fun awaitState(target: Boolean, read: () -> Boolean?): Boolean {
        val deadline = System.currentTimeMillis() + POLL_TIMEOUT_MILLIS
        while (System.currentTimeMillis() < deadline) {
            if (read() == target) return true
            Thread.sleep(POLL_INTERVAL_MILLIS)
        }
        return read() == target
    }

    private fun adminComponent(context: Context): ComponentName =
        manulAdminComponent(context)
}
