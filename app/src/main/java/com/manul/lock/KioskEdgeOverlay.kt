package com.manul.lock

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.PixelFormat
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlin.math.abs

internal class KioskEdgeOverlay(
    private val service: AccessibilityService,
    private val preferences: SharedPreferences,
) {
    private val manager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val strips = mutableListOf<View>()
    private var drawerVisible = false
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            drawerVisible = intent.getBooleanExtra(EXTRA_DRAWER_VISIBLE, false)
            refresh()
        }
    }

    init {
        ContextCompat.registerReceiver(
            service, receiver, IntentFilter(ACTION_DRAWER_VISIBILITY), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    fun refresh() {
        val target = ManulHomeLauncher.effectiveSingleKioskTarget(preferences)
        // Overlay additions only over a verified kiosk foreground:
        // a mode flag without Manul really holding HOME must not
        // leave edge strips on the outside launcher.
        val needed = ManulHomeLauncher.isSingleMode(preferences) && target.isNotBlank() &&
            !drawerVisible && ManulHomeLauncher.isDefaultHome(service)
        if (!needed) {
            removeStrips()
        } else if (strips.isEmpty()) {
            try {
                addStrip(top = true)
                addStrip(top = false)
            } catch (failure: RuntimeException) {
                removeStrips()
                Log.e("ManulKiosk", "Could not attach kiosk edge overlays", failure)
                Toast.makeText(service, "לא ניתן להפעיל מחוות קצה בקיוסק.", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun destroy() {
        removeStrips()
        service.unregisterReceiver(receiver)
    }

    private fun addStrip(top: Boolean) {
        // An overlay strip swallows every touch inside it -- there is
        // no pass-through to the app below once the window is the
        // touch target -- so it must hug the extreme edge only.
        // At 18dp it covered the locked app's own edge buttons
        // (back/menu at the top and side) and they could not be
        // pressed at all; 7dp still catches a deliberate edge swipe
        // (finger centroid at the screen edge) while leaving app
        // controls, which are inset further, fully tappable.
        val thickness = (7 * service.resources.displayMetrics.density + 0.5f).toInt()
        val threshold = 48 * service.resources.displayMetrics.density
        val view = View(service)
        var startX = 0f
        var startY = 0f
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val dx = event.rawX - startX
                    val dy = event.rawY - startY
                    if ((top && dy > threshold && dy > abs(dx)) ||
                        (!top && dx > threshold && dx > abs(dy))
                    ) {
                        try {
                            service.startActivity(
                                Intent(service, KioskQuickDrawerActivity::class.java)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                            )
                        } catch (failure: RuntimeException) {
                            Log.e("ManulKiosk", "Could not open kiosk quick drawer", failure)
                            Toast.makeText(service, "לא ניתן לפתוח את ההגדרות המהירות.", Toast.LENGTH_LONG).show()
                        }
                    }
                    true
                }
                else -> true
            }
        }
        val params = WindowManager.LayoutParams(
            if (top) WindowManager.LayoutParams.MATCH_PARENT else thickness,
            if (top) thickness else WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = if (top) Gravity.TOP or Gravity.LEFT else Gravity.LEFT or Gravity.TOP
            setTitle(if (top) "Manul kiosk top edge" else "Manul kiosk left edge")
        }
        manager.addView(view, params)
        strips.add(view)
    }

    private fun removeStrips() {
        strips.forEach { view ->
            try {
                manager.removeViewImmediate(view)
            } catch (failure: IllegalArgumentException) {
                Log.w("ManulKiosk", "Kiosk edge overlay was already removed", failure)
            }
        }
        strips.clear()
    }

    companion object {
        const val ACTION_DRAWER_VISIBILITY = "com.manul.lock.action.KIOSK_DRAWER_VISIBILITY"
        const val EXTRA_DRAWER_VISIBLE = "visible"
    }
}
