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
    private var handleRight: Boolean? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return START_NOT_STICKY }
        val prefs = getSharedPreferences("manul_home", MODE_PRIVATE)
        if (!prefs.getBoolean("poco_side_menu", true)) { stopSelf(); return START_NOT_STICKY }
        val right = prefs.getBoolean("poco_side_menu_right", true)
        // Rebuild when the chosen side changed: the old code kept the
        // first handle forever, so switching left/right (or an update
        // that restarted the service with new prefs) left a dead or
        // wrong-side strip.
        if (handle == null || handleRight != right) {
            panel?.let { runCatching { windowManager?.removeView(it) } }; panel = null
            handle?.let { runCatching { windowManager?.removeView(it) } }; handle = null
            showHandle(right)
        }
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
            // Physical side, never RTL-relative: Gravity.END is the
            // LEFT edge in a Hebrew locale, so a right-side menu was
            // drawn on the left and waited for a leftward drag there.
            gravity = Gravity.CENTER_VERTICAL or if (right) Gravity.RIGHT else Gravity.LEFT
        }
    }

    private fun showHandle(right: Boolean) {
        val wm = getSystemService(WindowManager::class.java)
        windowManager = wm
        val density = resources.displayMetrics.density
        val view = TextView(this).apply {
            text = ""
            textSize = 20f
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0x00000000)
            gravity = Gravity.CENTER
        }
        var downX = 0f
        val threshold = 52f * density
        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { downX = event.rawX; true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val inward = if (right) dx < -threshold else dx > threshold
                    if (inward && panel == null) showPanel(right)
                    true
                }
                else -> true
            }
        }
        handle = view
        handleRight = right
        runCatching {
            wm.addView(view, params((34 * density).toInt(), (300 * density).toInt(), right))
        }
        // Keep the system back-gesture off this strip (small screens).
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            view.post {
                runCatching {
                    view.systemGestureExclusionRects = listOf(
                        android.graphics.Rect(0, 0, view.width, view.height),
                    )
                }
            }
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
        // No X anywhere: drag the panel back out to its edge to close.
        var panelDownX = 0f
        val closeThreshold = 44f * density
        column.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { panelDownX = event.rawX; true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - panelDownX
                    val outward = if (right) dx > closeThreshold else dx < -closeThreshold
                    if (outward) close()
                    true
                }
                else -> true
            }
        }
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
        handle = null; panel = null; handleRight = null
        super.onDestroy()
    }
}
