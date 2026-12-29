package com.manul.lock

import android.content.Context
import android.content.Intent
import android.app.admin.DevicePolicyManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.UserManager
import android.provider.Settings

internal enum class QuickToggleResult {
    SUCCESS,
    BLOCKED_BY_RESTRICTION,
    MISSING_WRITE_SECURE_SETTINGS,
    DENIED,
}

/**
 * Airplane-mode / battery-saver toggles for the quick shade.
 *
 * Official Android research (2026-12-21):
 *  - DevicePolicyManager.setGlobalSetting is mostly deprecated and its
 *    whitelist does not include Settings.Global.AIRPLANE_MODE_ON or
 *    "low_power", so Device/Profile Owner alone cannot flip either tile.
 *  - Settings.Global is read-only for ordinary apps. The installer/ADB
 *    WRITE_SECURE_SETTINGS grant is therefore the working path: Android
 *    observes AIRPLANE_MODE_ON, and BatterySaverStateMachine observes
 *    low_power / low_power_sticky.
 *
 * When that grant is missing, return immediately with the exact missing
 * grant instead of trying a doomed owner/reflection path and polling for
 * eight seconds. Manul's own airplane restriction is never bypassed.
 * Success is reported only after polling the real state to the target.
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
            QuickTileSupport.logFailure(
                context, "מצב טיסה", target,
                "DISALLOW_AIRPLANE_MODE פעיל (הגנת מנעול או מנהל אחר)",
            )
            return QuickToggleResult.BLOCKED_BY_RESTRICTION
        }

        // Turning airplane mode OFF has a real owner path that needs
        // no installer grant: adding DISALLOW_AIRPLANE_MODE makes
        // Android itself clear AIRPLANE_MODE_ON and send the protected
        // ACTION_AIRPLANE_MODE_CHANGED broadcast the radios obey
        // (AOSP UserRestrictionsUtils), then the restriction is
        // cleared again so nothing stays locked. The restriction was
        // verified absent above, so this never touches Manul's own
        // airplane protection. Writing the setting alone (the ON
        // path below) only flips the stored value/UI on AOSP; the
        // radios follow the protected broadcast, which no app may
        // send, so ON still needs the installer grant and OEMs that
        // observe the setting.
        if (!target && turnAirplaneOffAsOwner(context) &&
            awaitAirplane(context, false)
        ) {
            return QuickToggleResult.SUCCESS
        }
        if (!target && readAirplane(context) == false) {
            return QuickToggleResult.SUCCESS
        }

        val blocker = secureSettingTileBlocker(
            QuickTileSupport.ensureWriteSecureSettings(context), false,
        )
        if (blocker != null) {
            QuickTileSupport.logFailure(context, "מצב טיסה", target, blocker)
            return QuickToggleResult.MISSING_WRITE_SECURE_SETTINGS
        }

        if (writeAirplaneViaSetting(context, target) && awaitAirplane(context, target)) {
            return QuickToggleResult.SUCCESS
        }
        if (readAirplane(context) == target) return QuickToggleResult.SUCCESS
        QuickTileSupport.logFailure(
            context, "מצב טיסה", target,
            "Android לא שינתה את מצב הטיסה אחרי כתיבת AIRPLANE_MODE_ON עם WRITE_SECURE_SETTINGS",
        )
        return QuickToggleResult.DENIED
    }

    private fun turnAirplaneOffAsOwner(context: Context): Boolean {
        if (!QuickTileSupport.isOwner(context)) return false
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE)
            as? DevicePolicyManager ?: return false
        val admin = manulAdminComponent(context)
        return runCatching {
            dpm.addUserRestriction(admin, UserManager.DISALLOW_AIRPLANE_MODE)
            try {
                Thread.sleep(500L)
            } finally {
                dpm.clearUserRestriction(admin, UserManager.DISALLOW_AIRPLANE_MODE)
            }
            true
        }.getOrDefault(false)
    }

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
            // accept it from WRITE_SECURE_SETTINGS holders. Best effort;
            // the setting write above is the actual request.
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

        val blocker = secureSettingTileBlocker(
            QuickTileSupport.ensureWriteSecureSettings(context), false,
        )
        if (blocker != null) {
            QuickTileSupport.logFailure(context, "חיסכון סוללה", target, blocker)
            return QuickToggleResult.MISSING_WRITE_SECURE_SETTINGS
        }

        if (writeLowPowerSetting(context, target) && awaitBatterySaver(context, target)) {
            return QuickToggleResult.SUCCESS
        }
        if (readBatterySaver(context) == target) return QuickToggleResult.SUCCESS
        QuickTileSupport.logFailure(
            context, "חיסכון סוללה", target,
            "Android לא שינתה את חיסכון הסוללה אחרי כתיבת low_power עם WRITE_SECURE_SETTINGS",
        )
        return QuickToggleResult.DENIED
    }

    private fun writeLowPowerSetting(context: Context, target: Boolean): Boolean =
        runCatching {
            if (!target) {
                // Clear sticky first, or BatterySaverStateMachine can
                // turn saver back on by itself.
                Settings.Global.putInt(context.contentResolver, "low_power_sticky", 0)
            }
            Settings.Global.putInt(
                context.contentResolver,
                "low_power",
                if (target) 1 else 0,
            )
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
}
