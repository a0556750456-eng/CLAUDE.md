package com.manul.lock

/**
 * Updates only Manul's secure-notifications keyguard flag and preserves
 * every unrelated keyguard-disabled feature bit owned by Android or another policy.
 */
internal fun resolveKeyguardDisabledFeatures(
    currentFlags: Int,
    secureNotificationsFlag: Int,
    blocked: Boolean,
): Int = if (blocked) {
    currentFlags or secureNotificationsFlag
} else {
    currentFlags and secureNotificationsFlag.inv()
}
