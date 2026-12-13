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
import android.widget.Toast
import android.widget.TextView
import android.widget.Toast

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
    private var settingsRulesByPackage: Map<String, Set<String>> = emptyMap()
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
        when {
            isSettingsPackage(sourcePackage) -> if (
                settingsRulesByPackage.isEmpty() ||
                event.eventType !in settingsEventTypes
            ) return
            sourcePackage == WHATSAPP_PACKAGE || sourcePackage == WHATSAPP_BUSINESS_PACKAGE -> if (
                !whatsappFilterEnabled ||
                event.eventType != AccessibilityEvent.TYPE_VIEW_CLICKED &&
                event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                event.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            ) return
            sourcePackage in restrictedMediaPackages -> if (
                event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                event.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
                event.eventType != AccessibilityEvent.TYPE_VIEW_SCROLLED
            ) return
            else -> return
        }
        val root = rootInActiveWindow ?: return
        try {
            when {
                isSettingsPackage(sourcePackage) -> guardSettingsActions(event, root)
                sourcePackage == WHATSAPP_PACKAGE || sourcePackage == WHATSAPP_BUSINESS_PACKAGE ->
                    guardWhatsApp(event, root)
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
        settingsRulesByPackage = ParentalControlPreferences.settingsActions
            .flatMap { action ->
                rulesByPackage[action].orEmpty().map { packageName -> packageName to action }
            }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, actions) -> actions.toSet() }
        restrictedMediaPackages =
            preferences.getStringSet(ParentalControlPreferences.MEDIA_PACKAGES, emptySet()).orEmpty().toSet()
        whatsappFilterEnabled =
            preferences.getBoolean(ParentalControlPreferences.WHATSAPP_FILTER, false)
        hebrewEnabled = preferences.getBoolean(ParentalControlPreferences.KEY_HEBREW, true)
    }

    private fun guardSettingsActions(event: AccessibilityEvent, root: AccessibilityNodeInfo) {
        val screenText = collectText(root).joinToString(" ").normalizeControlText()
        val viewIds = collectViewIds(root)
        val source = event.source
        val eventSourceId = source?.viewIdResourceName.orEmpty()
        val clickedText = buildList {
            addAll(event.text.map(CharSequence::toString))
            event.contentDescription?.let { add(it.toString()) }
            source?.let { node ->
                node.text?.let { add(it.toString()) }
                node.contentDescription?.let { add(it.toString()) }
                node.viewIdResourceName?.let { add(it) }
                node.recycle()
            }
        }.joinToString(" ").normalizeControlText()
        val actionFromClick = settingsActionLabels.firstOrNull { (id, labels) ->
            labels.any { clickedText.contains(it.normalizeControlText()) } ||
                resourceIdsForAction[id].orEmpty().any { eventSourceId.endsWith(":id/$it") }
        }?.first

        val matchingPackages = settingsRulesByPackage.filterKeys { packageName ->
            packageName.normalizeControlText() in screenText ||
                applicationLabel(packageName)
                    ?.normalizeControlText()
                    ?.let(screenText::contains) == true
        }
        if (matchingPackages.isEmpty()) return

        val appInfoScreen = isAppInfoScreen(screenText, viewIds + eventSourceId)
        if (!appInfoScreen) return
        val blockedPackage = matchingPackages.entries.firstOrNull { (_, actions) ->
            if (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
                actionFromClick != null && actionFromClick in actions
            } else {
                actions.isNotEmpty()
            }
        } ?: return
        val key = "settings:${blockedPackage.key}:${actionFromClick ?: "app_info"}"
        if (!isRecentBlock(key)) {
            performGlobalAction(GLOBAL_ACTION_BACK)
            showBlockOverlay("פעולה זו חסומה על ידי מנעול", "This action is blocked by Manul.")
        }
    }

    private fun collectSettingsNodes(root: AccessibilityNodeInfo): List<SettingsNode> =
        buildList {
            visitNodes(root) { node ->
                val text = nodeText(node)
                val ids = node.viewIdResourceName?.let(::listOf).orEmpty()
                    .map { it.substringAfterLast('/') }
                    .map { it.normalizeControlText() }
                add(SettingsNode(text, ids))
            }
        }

    private fun isAppInfoControlId(viewId: String): Boolean =
        settingsResourceIds.values.flatten().any { viewId.contains(it.normalizeControlText()) }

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

    private fun collectViewIds(root: AccessibilityNodeInfo): List<String> = buildList {
        visitNodes(root) { node -> node.viewIdResourceName?.let(::add) }
    }

    private fun isAppInfoScreen(screenText: String, viewIds: List<String>): Boolean {
        val hasAppInfoLabel = listOf("App info", "פרטי אפליקציה", "מידע על האפליקציה")
            .any { screenText.contains(it.normalizeControlText()) }
        val matchingIds = viewIds.count { id ->
            appInfoResourceIds.any { id.endsWith(":id/$it") }
        }
        val actionButtons = viewIds.count { id ->
            resourceIdsForAction.values.flatten().any { id.endsWith(":id/$it") }
        }
        return hasAppInfoLabel || matchingIds > 0 || actionButtons >= 2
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
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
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
        const val WHATSAPP_PACKAGE = "com.whatsapp"
        const val WHATSAPP_BUSINESS_PACKAGE = "com.whatsapp.w4b"
        const val BLOCK_DEBOUNCE_MS = 1_500L
        const val OVERLAY_DURATION_MS = 2_000L
        val settingsEventTypes = setOf(
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_CLICKED,
        )
        val appInfoResourceIds = setOf(
            "app_info",
            "app_info_title",
            "app_header",
            "entity_header_title",
            "app_name",
            "app_details",
            "app_details_title",
        )
        val resourceIdsForAction = mapOf(
            "open" to setOf("launch_button", "app_launch_button", "open_button", "launch_application_button"),
            "uninstall" to setOf("uninstall_button", "uninstall_all_users_button", "uninstall"),
            "disable" to setOf("disable_button", "disable_app_button", "disable"),
            "archive" to setOf("archive_button", "archive_app_button"),
            "force_stop" to setOf("force_stop_button", "force_stop"),
            "clear_data" to setOf("clear_data_button", "clear_data", "clear_storage_button", "clear_storage", "storage_button"),
            "clear_cache" to setOf("clear_cache_button", "clear_cache", "storage_button"),
        )

        val settingsActionLabels = listOf(
            "open" to listOf("Open", "פתיחה", "פתח"),
            "uninstall" to listOf("Uninstall", "הסר התקנה", "הסרה"),
            "disable" to listOf("Disable", "השבתה", "השבת"),
            "archive" to listOf("Archive", "ארכיון", "העבר לארכיון", "העברה לארכיון"),
            "force_stop" to listOf("Force stop", "אילוץ עצירה", "כפה עצירה", "כפיית עצירה", "עצירה כפויה"),
            "clear_data" to listOf("Clear data", "Clear storage", "נקה נתונים", "נקה אחסון", "ניקוי נתונים", "מחיקת נתונים"),
            "clear_cache" to listOf("Clear cache", "נקה מטמון", "ניקוי מטמון", "מחיקת מטמון"),
        )
        val restrictedWhatsAppTabs = listOf(
            "Updates", "Status", "Channels", "עדכונים", "סטטוס", "ערוצים",
        )
        val chatsTabLabels = listOf("Chats", "צ'אטים", "שיחות")
    }

    private fun isSettingsPackage(packageName: String): Boolean =
        packageName == "com.android.settings" ||
            packageName == "com.google.android.packageinstaller" ||
            packageName == "com.android.packageinstaller" ||
            packageName.contains("permissioncontroller", ignoreCase = true) ||
            packageName.contains("securitycenter", ignoreCase = true) ||
            packageName.contains("settings", ignoreCase = true) ||
            packageName.contains("packageinstaller", ignoreCase = true) ||
            packageName.startsWith("com.samsung.") ||
            packageName.startsWith("com.huawei.") ||
            packageName.startsWith("com.coloros.") ||
            packageName.startsWith("com.oplus.") ||
            packageName.startsWith("com.vivo.")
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
