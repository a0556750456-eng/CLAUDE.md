package com.manul.home

import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * Floating side menu inside other apps. Only runs after the user
 * grants "display over other apps" to Manul Home; without that
 * permission Android does not allow any side handle over other apps.
 * Long drag inward from the physical edge opens the chosen apps.
 */
class SideMenuOverlayService : Service() {
    private var windowManager: WindowManager? = null
    private var handle: TextView? = null
    private var panel: LinearLayout? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return START_NOT_STICKY }
        val prefs = getSharedPreferences("manul_home", MODE_PRIVATE)
        if (!prefs.getBoolean("poco_side_menu", true)) { stopSelf(); return START_NOT_STICKY }
        if (handle == null) showHandle(prefs.getBoolean("poco_side_menu_right", true))
        return START_STICKY
    }

    private fun params(width: Int, height: Int, right: Boolean): WindowManager.LayoutParams {
        val type = if (android.os.Build.VERSION.SDK_INT >= 26) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        }
        return WindowManager.LayoutParams(
            width, height, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.CENTER_VERTICAL or if (right) Gravity.END else Gravity.START
        }
    }

    private fun showHandle(right: Boolean) {
        val wm = getSystemService(WindowManager::class.java)
        windowManager = wm
        val density = resources.displayMetrics.density
        val view = TextView(this).apply {
            text = if (right) "‹" else "›"
            textSize = 20f
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0x59000000)
            gravity = Gravity.CENTER
        }
        var downX = 0f
        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { downX = event.rawX; true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val inward = if (right) dx < -110f else dx > 110f
                    if (inward && panel == null) showPanel(right)
                    true
                }
                else -> true
            }
        }
        handle = view
        runCatching {
            wm.addView(view, params((26 * density).toInt(), (260 * density).toInt(), right))
        }
    }

    private fun showPanel(right: Boolean) {
        val wm = windowManager ?: return
        val prefs = getSharedPreferences("manul_home", MODE_PRIVATE)
        val packages = prefs.getString("poco_side_apps", "").orEmpty()
            .split(",").filter { it.isNotBlank() }.take(8)
        val density = resources.displayMetrics.density
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xC7000000.toInt())
            setPadding(16, 24, 16, 24)
        }
        fun close() {
            panel?.let { runCatching { wm.removeView(it) } }
            panel = null
        }
        for (pkg in packages) {
            val icon = runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull()
                ?: continue
            val image = ImageView(this).apply {
                setImageDrawable(icon)
                layoutParams = LinearLayout.LayoutParams(
                    (52 * density).toInt(), (52 * density).toInt(),
                ).apply { bottomMargin = (14 * density).toInt() }
                setOnClickListener {
                    close()
                    packageManager.getLaunchIntentForPackage(pkg)?.let {
                        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(it)
                    }
                }
            }
            column.addView(image)
        }
        val closeView = TextView(this).apply {
            text = "✕"; textSize = 20f; setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            setOnClickListener { close() }
        }
        column.addView(closeView)
        panel = column
        runCatching {
            wm.addView(
                column,
                params(
                    (88 * density).toInt(),
                    WindowManager.LayoutParams.WRAP_CONTENT, right,
                ),
            )
        }
    }

    override fun onDestroy() {
        val wm = windowManager
        handle?.let { runCatching { wm?.removeView(it) } }
        panel?.let { runCatching { wm?.removeView(it) } }
        handle = null; panel = null
        super.onDestroy()
    }
}
