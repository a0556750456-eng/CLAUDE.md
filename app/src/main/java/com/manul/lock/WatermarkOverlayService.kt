package com.manul.lock

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.os.IBinder
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView

class WatermarkOverlayService : Service() {
    private var view: TextView? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val preferences = (application as ManulApplication).securePreferences
        if (!preferences.getBoolean("watermark", false)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (view == null) {
            val text = preferences.getString("watermark_text", "מנעול")
                .orEmpty()
                .ifBlank { "מנעול" }
            val size = preferences.getInt("watermark_size", 18).coerceIn(10, 72).toFloat()
            val opacity = preferences.getInt("watermark_opacity", 35).coerceIn(5, 100)
            val position = preferences.getString("watermark_position", "center")
            val gravity = when (position) {
                "top" -> Gravity.TOP or Gravity.CENTER_HORIZONTAL
                "bottom" -> Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                else -> Gravity.CENTER
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                android.graphics.PixelFormat.TRANSLUCENT,
            ).apply {
                this.gravity = gravity
                x = 0
                y = preferences.getInt("watermark_y", 0)
            }
            val textView = TextView(this).apply {
                this.text = text
                textSize = size
                setTextColor(Color.argb((opacity * 255 / 100), 248, 250, 252))
                setShadowLayer(6f, 0f, 0f, Color.BLACK)
                setPadding(24, 12, 24, 12)
            }
            view = textView
            (getSystemService(WINDOW_SERVICE) as WindowManager).addView(textView, params)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        view?.let {
            (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it)
        }
        view = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
