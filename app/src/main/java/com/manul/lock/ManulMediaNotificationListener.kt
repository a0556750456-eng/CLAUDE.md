package com.manul.lock

import android.service.notification.NotificationListenerService

/**
 * Declares the user-grantable notification-listener capability required by
 * MediaSessionManager.getActiveSessions(). Manul reads active media metadata
 * only while the custom control shade is visible.
 */
class ManulMediaNotificationListener : NotificationListenerService()
