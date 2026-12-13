package com.manul.lock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_LOCKED_BOOT_COMPLETED) {
            Log.i("ManulBoot", "Locked boot completed; waiting for user unlock.")
            return
        }
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val preferences = (context.applicationContext as ManulApplication).securePreferences
        if (preferences.getBoolean("boot_message", false)) {
            val message = if (preferences.getBoolean("hebrew", true)) {
                "מנעול הופעלה לאחר אתחול המכשיר."
            } else {
                "Manul started after the device rebooted."
            }
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }
}
