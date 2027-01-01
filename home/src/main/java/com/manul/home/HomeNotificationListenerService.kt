package com.manul.home

import android.service.notification.NotificationListenerService
import com.manul.lock.ManulMediaNotificationListener

/**
 * Live badge counts for the separate Manul Home app. Active only after
 * the user grants notification access; the launcher reads active
 * notification counts on demand and persists no notification content.
 */
class HomeNotificationListenerService : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        ManulMediaNotificationListener.register(this)
    }

    override fun onListenerDisconnected() {
        ManulMediaNotificationListener.unregister(this)
        super.onListenerDisconnected()
    }
}
