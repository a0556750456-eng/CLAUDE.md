package com.manul.lock

import android.content.Context
import android.content.SharedPreferences
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The auto-rotate protection is a continuing block, not a one-time
 * "turn the setting off" action.
 *
 * Android has no UserManager restriction for auto-rotate. Manul therefore
 * owns the desired state in [PREF_DESIRED], snapshots the value that was
 * present immediately before the block was enabled, writes
 * ACCELEROMETER_ROTATION=0, and observes that setting while the Manul
 * process is alive. If Quick Settings, Android Settings, the floating
 * menu, Console landscape restore, or another app turns it back on, the
 * observer turns it off again. Turning the protection off restores the
 * snapshot exactly; the snapshot is removed only after that restore is
 * read back successfully.
 */
internal object AutoRotateBlock {
    const val PREF_DESIRED = "auto_rotate"
    const val PREF_RESTORE_VALUE = "auto_rotate_restore_value"

    private val observerRegistered = AtomicBoolean(false)

    fun desired(preferences: SharedPreferences): Boolean =
        preferences.getBoolean(PREF_DESIRED, false)

    fun systemValue(context: Context): Int = Settings.System.getInt(
        context.contentResolver,
        Settings.System.ACCELEROMETER_ROTATION,
        1,
    )

    /**
     * "Active" means Manul's block is desired and Android's setting is
     * really off. A phone whose owner manually turned auto-rotate off is
     * not reported as protected by Manul.
     */
    fun isActive(context: Context, preferences: SharedPreferences): Boolean =
        desired(preferences) && systemValue(context) == 0

    /**
     * Enables the block. The caller is responsible for first obtaining
     * Modify System Settings access; this returns false without changing
     * the desired state when Android rejects the write.
     */
    fun enable(context: Context, preferences: SharedPreferences): Boolean {
        if (!Settings.System.canWrite(context)) return false
        val current = systemValue(context)
        val snapshot = when {
            // A fresh non-zero value is the exact state to restore later,
            // even if an older failed restore left a stale snapshot.
            current != 0 -> current
            preferences.contains(PREF_RESTORE_VALUE) ->
                preferences.getInt(PREF_RESTORE_VALUE, 0)
            else -> 0
        }
        if (!preferences.edit()
                .putInt(PREF_RESTORE_VALUE, snapshot)
                .commit()
        ) {
            return false
        }
        if (!writeSystemValue(context, 0)) return false
        return preferences.edit().putBoolean(PREF_DESIRED, true).commit()
    }

    data class DisableResult(
        val desiredCleared: Boolean,
        val restored: Boolean,
    )

    /**
     * Disabling always clears Manul's desired state, even without write
     * access, so the switch can never become trapped. If the previous
     * value cannot be restored yet, its snapshot is kept for Full Restore
     * or a later retry. A legacy desired state with no snapshot is
     * treated as Manul having turned rotation off, so it restores to on
     * instead of silently leaving the phone locked in portrait/landscape.
     */
    fun disable(context: Context, preferences: SharedPreferences): DisableResult {
        val target = if (preferences.contains(PREF_RESTORE_VALUE)) {
            preferences.getInt(PREF_RESTORE_VALUE, 1)
        } else {
            1
        }
        // Clear desired first: otherwise the observer would see the
        // restore write while the block is still desired and immediately
        // turn rotation back off.
        val desiredCleared = preferences.edit()
            .putBoolean(PREF_DESIRED, false)
            .commit()
        if (!desiredCleared) {
            return DisableResult(desiredCleared = false, restored = false)
        }
        val restored = Settings.System.canWrite(context) &&
            writeSystemValue(context, target)
        if (restored) {
            preferences.edit().remove(PREF_RESTORE_VALUE).commit()
        }
        return DisableResult(
            desiredCleared = true,
            restored = restored,
        )
    }

    /** Re-applies the block after an external change, when permitted. */
    fun enforce(context: Context, preferences: SharedPreferences): Boolean {
        if (!desired(preferences)) return true
        if (systemValue(context) == 0) return true
        if (!Settings.System.canWrite(context)) return false
        return writeSystemValue(context, 0)
    }

    /**
     * Registers one process-wide, event-driven observer. This is not
     * polling and does no work unless the rotation setting changes.
     */
    fun startObserving(context: Context, preferences: SharedPreferences) {
        if (!observerRegistered.compareAndSet(false, true)) {
            enforce(context, preferences)
            return
        }
        val appContext = context.applicationContext
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                enforce(appContext, preferences)
            }
        }
        runCatching {
            appContext.contentResolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION),
                false,
                observer,
            )
        }.onFailure {
            observerRegistered.set(false)
        }
        enforce(appContext, preferences)
    }

    private fun writeSystemValue(context: Context, value: Int): Boolean =
        runCatching {
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.ACCELEROMETER_ROTATION,
                value,
            ) && systemValue(context) == value
        }.getOrDefault(false)
}
