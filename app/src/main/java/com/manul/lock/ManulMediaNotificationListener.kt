package com.manul.lock

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * User-granted notification access. The kiosk notification center reads only
 * the currently active notifications; Manul does not persist notification
 * contents or send them to any remote service.
 */
class ManulMediaNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        // activeNotifications is queried on demand by the kiosk UI.
    }

    companion object {
        @Volatile private var instance: ManulMediaNotificationListener? = null

        fun activeSnapshot(): List<StatusBarNotification> =
            runCatching { instance?.activeNotifications?.toList().orEmpty() }.getOrDefault(emptyList())

        fun hasAccess(context: android.content.Context): Boolean =
            runCatching {
                android.provider.Settings.Secure.getString(
                    context.contentResolver,
                    "enabled_notification_listeners",
                )?.contains(context.packageName) == true
            }.getOrDefault(false)
    }
}
