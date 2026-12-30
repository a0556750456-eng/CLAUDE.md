package com.manul.lock

import android.app.admin.DeviceAdminService
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger

/**
 * Runs inside the managed second space, where Manul is profile owner.
 * The Device Owner in the first space binds here with
 * bindDeviceAdminServiceAsUser; from inside, the public
 * installExistingPackage(admin, package) installs into this user,
 * which is exactly what the first space cannot do for another user.
 */
class ManulSecondSpaceAdminService : DeviceAdminService() {
    private val messenger = Messenger(Handler(Looper.getMainLooper()) { msg ->
        if (msg.what == MSG_INSTALL) {
            val manager = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val admin = manulAdminComponent(this)
            runCatching {
                val existing = runCatching { manager.getAffiliationIds(admin) }
                    .getOrDefault(emptySet())
                manager.setAffiliationIds(admin, existing + AFFILIATION_ID)
            }
            val results = Bundle()
            for (pkg in listOf("com.manul.lock", "com.manul.home")) {
                val ok = runCatching { manager.installExistingPackage(admin, pkg) }
                    .getOrDefault(false)
                results.putBoolean(pkg, ok)
            }
            runCatching {
                val reply = Message.obtain(null, MSG_INSTALL)
                reply.data = results
                msg.replyTo?.send(reply)
            }
            true
        } else false
    })

    override fun onBind(intent: android.content.Intent?): IBinder = messenger.binder

    companion object {
        const val MSG_INSTALL = 1
        const val AFFILIATION_ID = "manul-second-space-affiliation-v1"
    }
}
