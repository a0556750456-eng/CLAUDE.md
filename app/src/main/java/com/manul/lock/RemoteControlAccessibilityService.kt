package com.manul.lock

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/**
 * Touch injection for remote control, and nothing else. It observes no
 * window content (see res/xml/remote_control_accessibility_service.xml) and
 * [inject] is a no-op unless [RemoteControlManager.isInputAllowed] — i.e. a
 * session the device user explicitly approved is connected and unexpired.
 * Enabling this service in Android settings grants no standing remote access.
 */
class RemoteControlAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        // Touch injection needs no events at all; do not let Android
        // wake this service for window changes it would only discard.
        serviceInfo = serviceInfo?.apply { eventTypes = 0 }
        instance = this
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    private fun displaySize(): Pair<Int, Int> {
        val windowManager = getSystemService(WindowManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && windowManager != null) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            return bounds.width().coerceAtLeast(1) to bounds.height().coerceAtLeast(1)
        }
        val metrics = resources.displayMetrics
        return metrics.widthPixels.coerceAtLeast(1) to metrics.heightPixels.coerceAtLeast(1)
    }

    private fun dispatch(points: List<Pair<Float, Float>>, durationMs: Long) {
        if (points.isEmpty()) return
        val (width, height) = displaySize()
        val path = Path().apply {
            moveTo(points.first().first * width, points.first().second * height)
            points.drop(1).forEach { lineTo(it.first * width, it.second * height) }
            // A zero-length path may be dropped by some OEMs; nudge taps.
            if (points.size == 1) lineTo(points.first().first * width + 1f, points.first().second * height + 1f)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(1L, 2_000L)))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun perform(event: RemoteInputEvent) {
        when (event) {
            is RemoteInputEvent.Tap -> dispatch(listOf(event.x to event.y), 60L)
            is RemoteInputEvent.LongPress -> dispatch(listOf(event.x to event.y), 600L)
            is RemoteInputEvent.Swipe ->
                dispatch(listOf(event.x1 to event.y1, event.x2 to event.y2), event.durationMs)
            is RemoteInputEvent.GlobalAction -> performGlobalAction(
                when (event.action) {
                    "back" -> GLOBAL_ACTION_BACK
                    "home" -> GLOBAL_ACTION_HOME
                    "recents" -> GLOBAL_ACTION_RECENTS
                    "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
                    else -> return
                },
            )
        }
    }

    companion object {
        @Volatile private var instance: RemoteControlAccessibilityService? = null

        internal fun inject(event: RemoteInputEvent) {
            if (!RemoteControlManager.isInputAllowed()) return
            instance?.perform(event)
        }
    }
}
