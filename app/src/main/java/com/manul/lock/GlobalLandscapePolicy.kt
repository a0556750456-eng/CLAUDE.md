package com.manul.lock

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import android.util.Log
import android.view.Surface

/**
 * Applies the optional system-wide landscape preference for the console profile.
 *
 * The original user rotation settings are captured once and retained until both
 * values have been restored successfully. This makes repeated reconciliation
 * (including boot and schedule changes) idempotent and avoids overwriting the
 * user's original settings with the already-forced landscape values.
 */
internal object GlobalLandscapePolicy {
    const val ENABLED = "stage9_global_landscape"
    private const val ORIGINAL_AUTO_ROTATE = "stage9_original_auto_rotate"
    private const val ORIGINAL_USER_ROTATION = "stage9_original_user_rotation"
    private const val TAG = "ManulRotation"

    fun apply(context: Context, preferences: SharedPreferences): Boolean {
        if (!preferences.getBoolean(ENABLED, false)) return restore(context, preferences)
        if (!Settings.System.canWrite(context)) {
            Log.w(TAG, "Global landscape requested, but WRITE_SETTINGS access is unavailable.")
            return false
        }

        val hasAutoRotate = preferences.contains(ORIGINAL_AUTO_ROTATE)
        val hasUserRotation = preferences.contains(ORIGINAL_USER_ROTATION)
        if (hasAutoRotate != hasUserRotation) {
            Log.e(TAG, "Saved rotation snapshot is incomplete; refusing to overwrite it.")
            return false
        }
        if (!hasAutoRotate) {
            val originalAutoRotate = Settings.System.getInt(
                context.contentResolver,
                Settings.System.ACCELEROMETER_ROTATION,
                1,
            )
            val originalUserRotation = Settings.System.getInt(
                context.contentResolver,
                Settings.System.USER_ROTATION,
                Surface.ROTATION_0,
            )
            if (!preferences.edit()
                    .putInt(ORIGINAL_AUTO_ROTATE, originalAutoRotate)
                    .putInt(ORIGINAL_USER_ROTATION, originalUserRotation)
                    .commit()
            ) {
                Log.e(TAG, "Could not persist the original rotation settings.")
                return false
            }
        }

        return try {
            val autoRotateDisabled = Settings.System.putInt(
                context.contentResolver,
                Settings.System.ACCELEROMETER_ROTATION,
                0,
            )
            val landscapeApplied = Settings.System.putInt(
                context.contentResolver,
                Settings.System.USER_ROTATION,
                Surface.ROTATION_90,
            )
            if (autoRotateDisabled && landscapeApplied) {
                true
            } else {
                Log.e(TAG, "Android did not accept both global landscape settings; restoring the saved values.")
                restore(context, preferences)
                false
            }
        } catch (failure: SecurityException) {
            Log.e(TAG, "Android denied global landscape settings.", failure)
            restore(context, preferences)
            false
        } catch (failure: RuntimeException) {
            Log.e(TAG, "Could not apply global landscape settings.", failure)
            restore(context, preferences)
            false
        }
    }

    fun restore(context: Context, preferences: SharedPreferences): Boolean {
        val hasAutoRotate = preferences.contains(ORIGINAL_AUTO_ROTATE)
        val hasUserRotation = preferences.contains(ORIGINAL_USER_ROTATION)
        if (!hasAutoRotate && !hasUserRotation) return true
        if (hasAutoRotate != hasUserRotation) {
            Log.e(TAG, "Saved rotation snapshot is incomplete; keeping it for manual recovery.")
            return false
        }
        if (!Settings.System.canWrite(context)) {
            Log.w(TAG, "Cannot restore original rotation settings without WRITE_SETTINGS access.")
            return false
        }

        return try {
            val autoRotateRestored = Settings.System.putInt(
                context.contentResolver,
                Settings.System.ACCELEROMETER_ROTATION,
                preferences.getInt(ORIGINAL_AUTO_ROTATE, 1),
            )
            val userRotationRestored = Settings.System.putInt(
                context.contentResolver,
                Settings.System.USER_ROTATION,
                preferences.getInt(ORIGINAL_USER_ROTATION, Surface.ROTATION_0),
            )
            if (!autoRotateRestored || !userRotationRestored) {
                Log.e(TAG, "Android did not accept restoration of both original rotation settings.")
                false
            } else {
                preferences.edit()
                    .remove(ORIGINAL_AUTO_ROTATE)
                    .remove(ORIGINAL_USER_ROTATION)
                    .commit()
            }
        } catch (failure: SecurityException) {
            Log.e(TAG, "Android denied restoration of original rotation settings.", failure)
            false
        } catch (failure: RuntimeException) {
            Log.e(TAG, "Could not restore original rotation settings.", failure)
            false
        }
    }
}
