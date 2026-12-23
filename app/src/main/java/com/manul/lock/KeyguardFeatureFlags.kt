package com.manul.lock

/**
 * Updates only the lockscreen notification flags and preserves every
 * unrelated keyguard-disabled feature bit owned by Android or another policy.
 *
 * Both secure and unredacted notification flags are required: setting only
 * KEYGUARD_DISABLE_SECURE_NOTIFICATIONS can leave notifications visible on
 * a lockscreen that is not considered secure by the current device policy.
 */
internal fun lockscreenNotificationFlags(): Int =
    android.app.admin.DevicePolicyManager.KEYGUARD_DISABLE_SECURE_NOTIFICATIONS or
        android.app.admin.DevicePolicyManager.KEYGUARD_DISABLE_UNREDACTED_NOTIFICATIONS

internal fun resolveKeyguardDisabledFeatures(
    currentFlags: Int,
    notificationFlags: Int,
    blocked: Boolean,
): Int = if (blocked) {
    currentFlags or notificationFlags
} else {
    currentFlags and notificationFlags.inv()
}
