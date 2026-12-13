package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context

internal fun manulAdminComponent(context: Context): ComponentName {
    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    val current = ComponentName(context, com.manul.lock.admin.ManulDeviceAdminReceiver::class.java)
    return if (dpm.isAdminActive(current)) current else ComponentName(context, ManulDeviceAdminReceiver::class.java)
}
