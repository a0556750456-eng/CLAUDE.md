package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.UserManager

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (
            intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_LOCKED_BOOT_COMPLETED
        ) return

        val preferences = (context.applicationContext as ManulApplication).securePreferences
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val admin = ComponentName(context, ManulDeviceAdminReceiver::class.java)
        if (!dpm.isDeviceOwnerApp(context.packageName)) return

        val restrictions = mapOf(
            "wifi_lock" to UserManager.DISALLOW_CONFIG_WIFI,
            "physical_media" to UserManager.DISALLOW_MOUNT_PHYSICAL_MEDIA,
            "usb_file_transfer" to UserManager.DISALLOW_USB_FILE_TRANSFER,
            "developer_options" to UserManager.DISALLOW_DEBUGGING_FEATURES,
            "safe_mode" to UserManager.DISALLOW_SAFE_BOOT,
            "outgoing_calls" to UserManager.DISALLOW_OUTGOING_CALLS,
            "sms" to UserManager.DISALLOW_SMS,
        )
        restrictions.forEach { (preferenceKey, restriction) ->
            runCatching {
                dpm.addUserRestriction(admin, restriction)
                if (!preferences.getBoolean(preferenceKey, false)) {
                    dpm.clearUserRestriction(admin, restriction)
                }
            }
        }
    }
}
