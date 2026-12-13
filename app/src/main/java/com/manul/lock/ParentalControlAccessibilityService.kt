package com.manul.lock

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView

object ParentalControlPreferences {
    const val WHATSAPP_FILTER = "parental_whatsapp_filter"
    const val MEDIA_PACKAGES = "parental_media_packages"
    const val SETTINGS_PREFIX = "parental_settings_"
    const val KEY_HEBREW = "hebrew"

    val settingsActions = listOf(
        "open",
        "uninstall",
        "disable",
        "archive",
        "force_stop",
        "clear_data",
        "clear_cache",
    )
}

class ParentalControlAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var preferences: SharedPreferences? = null
    private var blockOverlay: View? = null
    private var overlayDismiss: Runnable? = null
    private var lastBlockAt = 0L
    private var settingsRulesByLabel: Map<String, Set<String>> = emptyMap()
    private var restrictedMediaPackages: Set<String> = emptySet()
    private var whatsappFilterEnabled = false
    private var hebrewEnabled = true

    private val preferenceListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refreshRules() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        preferences = (application as ManulApplication).securePreferences.also {
            it.registerOnSharedPreferenceChangeListener(preferenceListener)
        }
        refreshRules()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val sourcePackage = event.packageName?.toString() ?: return
        when (sourcePackage) {
            SETTINGS_PACKAGE -> if (
                settingsRulesByLabel.isEmpty() ||
                event.eventType != AccessibilityEvent.TYPE_VIEW_CLICKED
            ) return
            WHATSAPP_PACKAGE, WHATSAPP_BUSINESS_PACKAGE -> if (
                !whatsappFilterEnabled ||
                event.eventType != AccessibilityEvent.TYPE_VIEW_CLICKED &&
                event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                event.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            ) return
            else -> if (sourcePackage !in restrictedMediaPackages) return
        }
        val root = rootInActiveWindow ?: return
        try {
            when (sourcePackage) {
                SETTINGS_PACKAGE -> guardSettingsActions(event, root)
                WHATSAPP_PACKAGE, WHATSAPP_BUSINESS_PACKAGE -> guardWhatsApp(event, root)
                else -> guardEmbeddedMedia(sourcePackage, event, root)
            }
        } finally {
            root.recycle()
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        preferences?.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        dismissOverlay()
        super.onDestroy()
    }

    private fun refreshRules() {
        val preferences = preferences ?: return
        val rulesByPackage = ParentalControlPreferences.settingsActions.associateWith { action ->
            preferences.getStringSet(ParentalControlPreferences.SETTINGS_PREFIX + action, emptySet()).orEmpty()
        }
        settingsRulesByLabel = rulesByPackage.flatMap { (action, packages) ->
            packages.mapNotNull { packageName ->
                applicationLabel(packageName)
                    ?.normalizeControlText()
                    ?.takeIf { it.isNotBlank() }
                    ?.let { label -> label to action }
            }
        }.groupBy({ it.first }, { it.second })
            .mapValues { (_, actions) -> actions.toSet() }
        restrictedMediaPackages =
            preferences.getStringSet(ParentalControlPreferences.MEDIA_PACKAGES, emptySet()).orEmpty().toSet()
        whatsappFilterEnabled =
            preferences.getBoolean(ParentalControlPreferences.WHATSAPP_FILTER, false)
        hebrewEnabled = preferences.getBoolean(ParentalControlPreferences.KEY_HEBREW, true)
    }

    private fun settingsActionsFor(screenText: String): Set<String> =
        settingsRulesByLabel.entries
            .filter { (label, _) -> screenText.contains(label) }
            .flatMapTo(mutableSetOf()) { it.value }

    private fun guardSettingsActions(event: AccessibilityEvent, root: AccessibilityNodeInfo) {
        if (event.eventType != AccessibilityEvent.TYPE_VIEW_CLICKED) return
        val screenText = collectText(root).joinToString(" ").normalizeControlText()
        val restrictedActions = settingsActionsFor(screenText)
        if (restrictedActions.isEmpty()) return

        val clickedText = buildList {
            addAll(event.text.map(CharSequence::toString))
            event.contentDescription?.let { add(it.toString()) }
            event.source?.let { node ->
                node.text?.let { add(it.toString()) }
                node.contentDescription?.let { add(it.toString()) }
                node.recycle()
            }
        }.joinToString(" ").normalizeControlText()

        val restrictedAction = settingsActionLabels.firstOrNull { (id, labels) ->
            id in restrictedActions &&
                labels.any { clickedText.contains(it.normalizeControlText()) }
        }
        if (restrictedAction != null && !isRecentBlock("settings:$restrictedAction")) {
            performGlobalAction(GLOBAL_ACTION_BACK)
            showBlockOverlay("הפעולה חסומה לפי הגדרות ההורה.", "This action is blocked by a parent rule.")
        }
    }

    private fun guardWhatsApp(event: AccessibilityEvent, root: AccessibilityNodeInfo) {
        if (!whatsappFilterEnabled) return

        val clickedRestrictedTab = event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED &&
            eventText(event).any { text -> restrictedWhatsAppTabs.any { text.matchesControlLabel(it) } }
        var selectedRestrictedTab = false
        visitNodes(root) { node ->
            if (
                !selectedRestrictedTab && (node.isSelected || node.isChecked) &&
                nodeText(node).any { text -> restrictedWhatsAppTabs.any { text.matchesControlLabel(it) } }
            ) {
                selectedRestrictedTab = true
            }
        }
        if (!clickedRestrictedTab && !selectedRestrictedTab) return
        if (isRecentBlock("whatsapp")) return

        if (!clickChatsTab(root)) performGlobalAction(GLOBAL_ACTION_BACK)
        showBlockOverlay("תוכן עדכונים וערוצים חסום.", "Updates and Channels are blocked.")
    }

    private fun guardEmbeddedMedia(
        packageName: String,
        event: AccessibilityEvent,
        root: AccessibilityNodeInfo,
    ) {
        if (packageName !in restrictedMediaPackages) return
        if (
            event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_VIEW_SCROLLED
        ) return
        if (!containsRestrictedMediaNode(root)) return
        if (isRecentBlock("media:$packageName")) return

        performGlobalAction(GLOBAL_ACTION_BACK)
        showBlockOverlay("תוכן מדיה זה חסום לפי הגדרות ההורה.", "This media is blocked by a parent rule.")
    }

    private fun applicationLabel(packageName: String): String? = try {
        packageManager.getApplicationInfo(packageName, 0).let(packageManager::getApplicationLabel).toString()
    } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
        null
    }

    private fun eventText(event: AccessibilityEvent): List<String> = buildList {
        addAll(event.text.map(CharSequence::toString))
        event.contentDescription?.let { add(it.toString()) }
        event.source?.let { node ->
            nodeText(node).forEach(::add)
            node.recycle()
        }
    }

    private fun collectText(root: AccessibilityNodeInfo): List<String> = buildList {
        visitNodes(root) { node -> nodeText(node).forEach(::add) }
    }

    private fun nodeText(node: AccessibilityNodeInfo): List<String> = buildList {
        node.text?.let { add(it.toString()) }
        node.contentDescription?.let { add(it.toString()) }
    }

    private fun visitNodes(root: AccessibilityNodeInfo, action: (AccessibilityNodeInfo) -> Unit) {
        action(root)
        for (index in 0 until root.childCount) {
            root.getChild(index)?.let { child ->
                visitNodes(child, action)
                child.recycle()
            }
        }
    }

    private fun clickChatsTab(root: AccessibilityNodeInfo): Boolean {
        var clicked = false
        visitNodes(root) { node ->
            if (!clicked && nodeText(node).any { text -> chatsTabLabels.any { text.matchesControlLabel(it) } }) {
                var candidate: AccessibilityNodeInfo? = node
                while (candidate != null && !clicked) {
                    if (candidate.isClickable) clicked = candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    if (clicked) {
                        if (candidate !== node) candidate.recycle()
                        candidate = null
                    } else {
                        val parent = candidate.parent
                        if (candidate !== node) candidate.recycle()
                        candidate = parent
                    }
                }
            }
        }
        return clicked
    }

    private fun containsRestrictedMediaNode(root: AccessibilityNodeInfo): Boolean {
        val screenArea = resources.displayMetrics.widthPixels.toLong() * resources.displayMetrics.heightPixels
        var found = false
        visitNodes(root) { node ->
            if (found) return@visitNodes
            val className = node.className?.toString().orEmpty()
            if (className.contains("WebView", ignoreCase = true)) {
                found = true
            } else if (
                className.contains("VideoView", ignoreCase = true) ||
                className.contains("PlayerView", ignoreCase = true) ||
                className.contains("VideoPlayer", ignoreCase = true)
            ) {
                found = true
            } else if (className.contains("SurfaceView", ignoreCase = true)) {
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                val area = bounds.width().toLong() * bounds.height()
                found = screenArea > 0 && area * 100 >= screenArea * 70
            }
        }
        return found
    }

    private fun isRecentBlock(key: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (key == lastBlockKey && now - lastBlockAt < BLOCK_DEBOUNCE_MS) return true
        lastBlockKey = key
        lastBlockAt = now
        return false
    }

    private var lastBlockKey: String = ""

    private fun showBlockOverlay(hebrewMessage: String, englishMessage: String) {
        val manager = getSystemService(WINDOW_SERVICE) as WindowManager
        dismissOverlay()
        val message = if (hebrewEnabled) hebrewMessage else englishMessage
        val view = TextView(this).apply {
            text = message
            textSize = 17f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            setPadding(28, 20, 28, 20)
            background = GradientDrawable().apply {
                setColor(0xFF090D12.toInt())
                cornerRadius = 24f
                setStroke(2, 0xFF38BDF8.toInt())
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.CENTER
            setTitle("Manul parental control notice")
        }
        try {
            manager.addView(view, params)
            blockOverlay = view
            overlayDismiss = Runnable { dismissOverlay() }.also {
                handler.postDelayed(it, OVERLAY_DURATION_MS)
            }
        } catch (_: WindowManager.BadTokenException) {
            blockOverlay = null
        }
    }

    private fun dismissOverlay() {
        overlayDismiss?.let(handler::removeCallbacks)
        overlayDismiss = null
        blockOverlay?.let { view ->
            try {
                (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(view)
            } catch (_: IllegalArgumentException) {
                // The system may already have removed the accessibility overlay.
            }
        }
        blockOverlay = null
    }

    private fun String.normalizeControlText(): String =
        lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")

    private fun String.matchesControlLabel(label: String): Boolean =
        normalizeControlText() == label.normalizeControlText()

    private companion object {
        const val SETTINGS_PACKAGE = "com.android.settings"
        const val WHATSAPP_PACKAGE = "com.whatsapp"
        const val WHATSAPP_BUSINESS_PACKAGE = "com.whatsapp.w4b"
        const val BLOCK_DEBOUNCE_MS = 1_500L
        const val OVERLAY_DURATION_MS = 2_000L

        val settingsActionLabels = listOf(
            "open" to listOf("Open", "פתיחה", "פתח"),
            "uninstall" to listOf("Uninstall", "הסר התקנה", "הסרה"),
            "disable" to listOf("Disable", "השבתה", "השבת"),
            "archive" to listOf("Archive", "ארכיון", "העברה לארכיון"),
            "force_stop" to listOf("Force stop", "כפיית עצירה", "עצירה כפויה"),
            "clear_data" to listOf("Clear data", "ניקוי נתונים", "מחיקת נתונים"),
            "clear_cache" to listOf("Clear cache", "ניקוי מטמון", "מחיקת מטמון"),
        )
        val restrictedWhatsAppTabs = listOf(
            "Updates", "Status", "Channels", "עדכונים", "סטטוס", "ערוצים",
        )
        val chatsTabLabels = listOf("Chats", "צ'אטים", "שיחות")
    }
}

fun isParentalControlServiceEnabled(context: Context): Boolean {
    val component = ComponentName(context, ParentalControlAccessibilityService::class.java)
        .flattenToString()
    val enabledServices = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
    ).orEmpty()
    return enabledServices.split(':').any { it.equals(component, ignoreCase = true) }
}
