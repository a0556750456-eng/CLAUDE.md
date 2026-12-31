package com.manul.home

import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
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

    // Changing the chosen side or switching the menu off in Home
    // settings closes any open panel and moves/removes the handle
    // at once. Without this the old-side panel stayed on screen
    // next to the new-side one (two panels, left AND right).
    private val prefsListener =
        SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
            if (key == "poco_side_menu" || key == "poco_side_menu_right") {
                closePanel()
                if (!prefs.getBoolean("poco_side_menu", true)) {
                    removeHandle()
                    stopSelf()
                } else {
                    val right = prefs.getBoolean("poco_side_menu_right", true)
                    if (handleRight != right) {
                        removeHandle()
                        showHandle(right)
                    }
                }
            }
        }

    override fun onCreate() {
        super.onCreate()
        getSharedPreferences("manul_home", MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(prefsListener)
    }

    private fun closePanel() {
        panel?.let { runCatching { windowManager?.removeView(it) } }
        panel = null
    }

    private fun removeHandle() {
        handle?.let { runCatching { windowManager?.removeView(it) } }
        handle = null
        handleRight = null
    }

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
        // Every (re)start begins closed: a panel left open in the
        // previous app / previous side never carries over.
        closePanel()
        if (handle == null || handleRight != right) {
            removeHandle()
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
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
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

    /** Chosen side apps, else the dock apps (same fallback as the
     *  in-launcher panel), parsed from the stored launcher state. */
    private fun sidePackages(): List<String> {
        val prefs = getSharedPreferences("manul_home", MODE_PRIVATE)
        val chosen = prefs.getString("poco_side_apps", "").orEmpty()
            .split(",").filter { it.isNotBlank() }
        if (chosen.isNotEmpty()) return chosen.take(8)
        return runCatching {
            val root = org.json.JSONObject(
                prefs.getString("poco_launcher_state_v1", "{}").orEmpty(),
            )
            val items = root.optJSONArray("items") ?: return@runCatching emptyList()
            val dock = mutableListOf<Pair<Int, String>>()
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                if (item.optString("surface") == "DOCK") {
                    val pkg = item.optString("packageName")
                    if (pkg.isNotBlank()) dock += item.optInt("column") to pkg
                }
            }
            dock.sortedBy { it.first }.map { it.second }.distinct().take(8)
        }.getOrDefault(emptyList())
    }

    private fun showPanel(right: Boolean) {
        if (panel != null) return // one panel only, never a second
        val wm = windowManager ?: return
        val packages = sidePackages()
        val density = resources.displayMetrics.density
        // Rounded translucent panel, never a bare black rectangle.
        val background = android.graphics.drawable.GradientDrawable().apply {
            setColor(0xC7000000.toInt())
            cornerRadius = 24f * density
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackground(background)
            setPadding(
                (10 * density).toInt(), (14 * density).toInt(),
                (10 * density).toInt(), (14 * density).toInt(),
            )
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
        if (column.childCount == 0) {
            // Nothing chosen and an empty dock: a single clear plus
            // that opens Manul Home, never an empty black rectangle.
            val plus = TextView(this).apply {
                text = "+"; textSize = 26f
                setTextColor(0xFFFFFFFF.toInt())
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    (52 * density).toInt(), (52 * density).toInt(),
                )
                setOnClickListener {
                    close()
                    runCatching {
                        startActivity(
                            Intent(this@SideMenuOverlayService, HomeActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
            }
            column.addView(plus)
        }
        // No X anywhere: drag the panel back out to its edge, or tap
        // outside it, to close.
        var panelDownX = 0f
        val closeThreshold = 44f * density
        column.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_OUTSIDE -> { close(); true }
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
        runCatching {
            getSharedPreferences("manul_home", MODE_PRIVATE)
                .unregisterOnSharedPreferenceChangeListener(prefsListener)
        }
        closePanel()
        removeHandle()
        super.onDestroy()
    }
}
