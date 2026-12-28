package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context

internal fun manulAdminComponent(context: Context): ComponentName {
    // The admin receiver may have been activated by Android provisioning or
    // ADB rather than by Manul's onboarding screen. Always use the component
    // Android actually reports as active; never infer ownership from who
    // initiated activation.
    return activeManulAdminComponent(context)
        ?: ComponentName(context, ManulDeviceAdminReceiver::class.java)
}

/** Returns only a receiver that Android currently reports as an active administrator. */
internal fun activeManulAdminComponent(context: Context): ComponentName? {
    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    val candidates = listOf(
        ComponentName(context, com.manul.lock.admin.ManulDeviceAdminReceiver::class.java),
        ComponentName(context, ManulDeviceAdminReceiver::class.java),
    )
    return candidates.firstOrNull(dpm::isAdminActive)
}
