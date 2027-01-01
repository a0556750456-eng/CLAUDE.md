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

/**
 * Iterative, bounded depth-first traversal. Accessibility trees come
 * from other apps and can be arbitrarily deep/wide (a hostile or buggy
 * WebView tree overflowed the recursive walk, and StackOverflowError
 * is an Error the event handler's Exception catch cannot contain, so
 * the whole guard service died). No recursion here: depth and total
 * node count are hard-capped, [children] receives the remaining node
 * budget so it never materializes more nodes than will be visited,
 * and [onExit] runs for every entered node (including on failure) so
 * callers can recycle exactly what they obtained.
 */
internal fun <T> boundedDepthFirst(
    root: T,
    maxDepth: Int,
    maxNodes: Int,
    children: (node: T, depth: Int, remainingNodes: Int) -> List<T>,
    action: (node: T, depth: Int) -> Unit,
    onExit: (node: T, depth: Int) -> Unit = { _, _ -> },
) {
    require(maxDepth >= 0 && maxNodes > 0)
    class Frame(val node: T, val depth: Int) {
        var kids: List<T>? = null
        var nextChild = 0
    }
    val stack = ArrayDeque<Frame>()
    var visited = 0
    fun enter(node: T, depth: Int) {
        visited++
        stack.addLast(Frame(node, depth))
        action(node, depth)
    }
    try {
        enter(root, 0)
        while (stack.isNotEmpty()) {
            val frame = stack.last()
            val kids = frame.kids ?: run {
                val remaining = maxNodes - visited
                val found = if (frame.depth >= maxDepth || remaining <= 0) {
                    emptyList()
                } else {
                    children(frame.node, frame.depth, remaining)
                }
                // Defensive: a children provider that over-delivers
                // must not leak the excess nodes.
                if (found.size > remaining) {
                    found.drop(remaining.coerceAtLeast(0)).forEach { extra ->
                        runCatching { onExit(extra, frame.depth + 1) }
                    }
                    found.take(remaining.coerceAtLeast(0))
                } else {
                    found
                }.also { frame.kids = it }
            }
            if (visited >= maxNodes && frame.nextChild < kids.size) {
                // Budget exhausted by siblings entered since this
                // frame collected its kids: release the rest instead
                // of entering past the cap.
                kids.drop(frame.nextChild).forEach { extra ->
                    runCatching { onExit(extra, frame.depth + 1) }
                }
                frame.nextChild = kids.size
            } else if (frame.nextChild < kids.size) {
                val child = kids[frame.nextChild++]
                enter(child, frame.depth + 1)
            } else {
                stack.removeLast()
                onExit(frame.node, frame.depth)
            }
        }
    } catch (error: Throwable) {
        while (stack.isNotEmpty()) {
            val frame = stack.removeLast()
            runCatching { onExit(frame.node, frame.depth) }
        }
        throw error
    }
}

object ParentalControlPreferences {
    const val WHATSAPP_FILTER = "parental_whatsapp_filter"
    const val WHATSAPP_CHANNELS = "stage7_whatsapp_channels"
    const val WHATSAPP_STATUS = "stage7_whatsapp_status"
    const val WEBVIEW = "stage7_webview"
    const val VIDEO = "stage7_video"
    const val EXTERNAL_VIDEO = "stage7_external_video"
    const val SHORTS = "stage7_shorts"
    const val REELS = "stage7_reels"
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

abstract class ManulGuardAccessibilityService : AccessibilityService() {
    protected abstract val scope: GuardScope

    protected enum class GuardScope { SETTINGS, WHATSAPP, MEDIA }

    private val handler = Handler(Looper.getMainLooper())
    private var preferences: SharedPreferences? = null
    private var blockOverlay: View? = null
    private var overlayDismiss: Runnable? = null
    private var lastBlockAt = 0L
    private var settingsRulesByPackage: Map<String, Set<String>> = emptyMap()
    private var restrictedMediaPackages: Set<String> = emptySet()
    private var whatsappFilterEnabled = false
    private var channelsEnabled = false
    private var statusEnabled = false
    private var webViewEnabled = false
    private var videoEnabled = false
    private var externalVideoEnabled = false
    private var shortsEnabled = false
    private var reelsEnabled = false
    private var hebrewEnabled = true
    private var keywordGuardEnabled = false
    private var globalDisableArchive = false
    private var globalForceStopClear = false
    private var globalOpenApp = false
    private var settingsGuardEnabled = false
    private var legacySettingsGuardEnabled = false
    private var systemUiTreeGuardEnabled = false
    private var enabledSections: Set<String> = emptySet()
    private var kioskEdgeOverlay: KioskEdgeOverlay? = null

    private val preferenceListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            refreshRules()
            handler.post { kioskEdgeOverlay?.refresh() }
        }

    override fun onServiceConnected() {
        super.onServiceConnected()
        // Rebinds call this again on the same instance: unregister
        // from the previous preferences first so the listener is
        // registered exactly once and never leaks onto a stale store.
        preferences?.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        preferences = (application as ManulApplication).securePreferences.also {
            it.registerOnSharedPreferenceChangeListener(preferenceListener)
        }
        if (scope == GuardScope.SETTINGS) {
            kioskEdgeOverlay?.destroy()
            kioskEdgeOverlay = KioskEdgeOverlay(this, requireNotNull(preferences)).also { it.refresh() }
        }
        refreshRules()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // One unexpected failure in a single event must never kill the
        // guard service and with it all enforcement.
        try {
            handleAccessibilityEvent(event)
        } catch (error: StackOverflowError) {
            // Defense in depth: tree walks are bounded, but a stack
            // overflow anywhere in event handling must not kill the
            // guard service and every protection with it.
            android.util.Log.e("ManulGuard", "Accessibility event overflowed", error)
        } catch (error: Exception) {
            android.util.Log.e("ManulGuard", "Accessibility event failed", error)
            runCatching {
                (applicationContext as? ManulApplication)?.recordLog(
                    "ERROR",
                    "אירוע נגישות של ההגנות נכשל: ${error.message}",
                )
            }
        }
    }

    private fun handleAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val sourcePackage = event.packageName?.toString() ?: return
        if ((scope == GuardScope.MEDIA || scope == GuardScope.WHATSAPP) &&
            !isUserAppPackage(this, sourcePackage)
        ) return
        when (scope) {
            GuardScope.SETTINGS -> if (
                !settingsGuardEnabled ||
                (sourcePackage !in settingsPackages && sourcePackage != SYSTEM_UI_PACKAGE) ||
                event.eventType !in settingsEventTypes
            ) return
            GuardScope.WHATSAPP -> if (
                sourcePackage !in whatsappPackages ||
                !(whatsappFilterEnabled || channelsEnabled || statusEnabled) ||
                event.eventType !in contentEventTypes
            ) return
            GuardScope.MEDIA -> if (
                (!keywordGuardEnabled && sourcePackage !in restrictedMediaPackages &&
                    !webViewEnabled && !videoEnabled && !externalVideoEnabled &&
                    !(shortsEnabled && sourcePackage == "com.google.android.youtube") &&
                    !(reelsEnabled && sourcePackage == "com.instagram.android")) ||
                event.eventType !in mediaEventTypes
            ) return
        }
        if (scope == GuardScope.SETTINGS) {
            guardSettingsEvent(event, sourcePackage)
            return
        }
        val root = rootInActiveWindow ?: return
        try {
            when (scope) {
                GuardScope.SETTINGS -> Unit
                GuardScope.WHATSAPP -> guardWhatsApp(event, root)
                GuardScope.MEDIA -> {
                    if (keywordGuardEnabled) guardKeywords(root)
                    if (sourcePackage in restrictedMediaPackages) guardEmbeddedMedia(sourcePackage, event, root)
                    if (sourcePackage != packageName) guardStageSeven(sourcePackage, event, root)
                }
            }
        } finally {
            root.recycle()
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        // Unbind without destroy must not leave the listener (and the
        // overlay it refreshes) alive on a dead service instance.
        preferences?.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        kioskEdgeOverlay?.destroy()
        kioskEdgeOverlay = null
        dismissOverlay()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        preferences?.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        preferences = null
        kioskEdgeOverlay?.destroy()
        kioskEdgeOverlay = null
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
                rulesByPackage[action].orEmpty()
                    .filter { isUserAppPackage(this, it) }
                    .map { packageName -> packageName to action }
            }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, actions) -> actions.toSet() }
        restrictedMediaPackages =
            preferences.getStringSet(ParentalControlPreferences.MEDIA_PACKAGES, emptySet()).orEmpty()
                .filterTo(mutableSetOf()) { isUserAppPackage(this, it) }
        whatsappFilterEnabled =
            preferences.getBoolean(ParentalControlPreferences.WHATSAPP_FILTER, false)
        channelsEnabled = preferences.getBoolean(ParentalControlPreferences.WHATSAPP_CHANNELS, false)
        statusEnabled = preferences.getBoolean(ParentalControlPreferences.WHATSAPP_STATUS, false)
        webViewEnabled = preferences.getBoolean(ParentalControlPreferences.WEBVIEW, false)
        videoEnabled = preferences.getBoolean(ParentalControlPreferences.VIDEO, false)
        externalVideoEnabled = preferences.getBoolean(ParentalControlPreferences.EXTERNAL_VIDEO, false)
        shortsEnabled = preferences.getBoolean(ParentalControlPreferences.SHORTS, false)
        reelsEnabled = preferences.getBoolean(ParentalControlPreferences.REELS, false)
        hebrewEnabled = preferences.getBoolean(ParentalControlPreferences.KEY_HEBREW, true)
        keywordGuardEnabled = preferences.getBoolean("guard_on_screen_keyword", false) &&
            preferences.getStringSet("guard_keywords", emptySet()).orEmpty().isNotEmpty()
        globalDisableArchive = preferences.getBoolean("disable_archive", false)
        globalForceStopClear = preferences.getBoolean("force_stop_clear", false)
        globalOpenApp = preferences.getBoolean("open_app", false)
        enabledSections = settingsSections.mapNotNull { (id, _) ->
            id.takeIf { preferences.getBoolean("guard_settings_$id", false) }
        }.toSet()
        legacySettingsGuardEnabled = settingsRulesByPackage.isNotEmpty() || globalDisableArchive ||
            globalForceStopClear || globalOpenApp || preferences.getBoolean("guard_anti_tamper", false)
        systemUiTreeGuardEnabled = listOf(
            "mobile_data", "guard_quick_settings_edit", "guard_status_bar",
            "guard_hardware_power", "guard_hardware_screenshot",
        ).any { preferences.getBoolean(it, false) }
        settingsGuardEnabled = enabledSections.isNotEmpty() || legacySettingsGuardEnabled ||
            systemUiTreeGuardEnabled || listOf("nfc", "guard_reset_options", "guard_quick_settings_gear")
                .any { preferences.getBoolean(it, false) }
        // Battery: a guard whose protections are all off receives no
        // accessibility events at all until a preference turns it back on.
        when (scope) {
            GuardScope.SETTINGS -> {
                val info = serviceInfo
                info.eventTypes = if (settingsGuardEnabled) {
                    settingsEventTypes.reduce { accumulated, eventType -> accumulated or eventType }
                } else {
                    0
                }
                setServiceInfo(info)
            }
            GuardScope.WHATSAPP -> {
                val info = serviceInfo
                info.eventTypes = if (whatsappFilterEnabled || channelsEnabled || statusEnabled) {
                    contentEventTypes.reduce { accumulated, eventType -> accumulated or eventType }
                } else {
                    0
                }
                setServiceInfo(info)
            }
            GuardScope.MEDIA -> Unit
        }
        if (scope == GuardScope.MEDIA) {
            val info = serviceInfo
            info.packageNames = when {
                keywordGuardEnabled || webViewEnabled || videoEnabled || externalVideoEnabled -> null
                else -> (restrictedMediaPackages +
                    (if (shortsEnabled) setOf("com.google.android.youtube") else emptySet()) +
                    (if (reelsEnabled) setOf("com.instagram.android") else emptySet()))
                    .ifEmpty { setOf(packageName) }.toTypedArray()
            }
            info.eventTypes = if (keywordGuardEnabled || restrictedMediaPackages.isNotEmpty() ||
                webViewEnabled || videoEnabled || externalVideoEnabled || shortsEnabled || reelsEnabled) {
                mediaEventTypes.reduce { accumulated, eventType -> accumulated or eventType }
            } else {
                0
            }
            setServiceInfo(info)
        }
    }

    private fun guardSettingsEvent(event: AccessibilityEvent, sourcePackage: String) {
        val prefs = preferences ?: return
        val eventClass = event.className?.toString().orEmpty()
        val classSection = if (sourcePackage == "com.android.settings") {
            settingsActivitySections[eventClass.substringAfterLast('.').substringAfterLast('$')]
        } else {
            null
        }
        val searchActivity = sourcePackage == "com.android.settings" &&
            eventClass.substringAfterLast('.').contains("SearchActivity", ignoreCase = true)
        val nfcActivity = sourcePackage == "com.android.settings" &&
            eventClass.substringAfterLast('.').contains("Nfc", ignoreCase = true) &&
            prefs.getBoolean("nfc", false) && android.os.Build.VERSION.SDK_INT < 35
        if ((classSection != null && classSection in enabledSections) ||
            ("search" in enabledSections && (sourcePackage == SETTINGS_INTELLIGENCE_PACKAGE || searchActivity)) ||
            nfcActivity) {
            performGlobalAction(GLOBAL_ACTION_BACK)
            showBlockOverlay("המסך חסום לפי הגדרות מנעול", "This Settings screen is blocked.")
            return
        }
        if (sourcePackage == SETTINGS_INTELLIGENCE_PACKAGE) return
        val clicked = event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED
        if (sourcePackage == SYSTEM_UI_PACKAGE && !clicked && !systemUiTreeGuardEnabled) return
        val source = event.source
        val sourceLabels = mutableListOf<String>()
        val sourceIds = mutableListOf<String>()
        val sourceClasses = mutableListOf<String>()
        var sourceClickable = false
        var ancestor: AccessibilityNodeInfo? = source
        var ancestorDepth = 0
        while (ancestor != null && ancestorDepth < 4) {
            sourceLabels += nodeText(ancestor)
            ancestor.viewIdResourceName?.let(sourceIds::add)
            ancestor.className?.toString()?.let(sourceClasses::add)
            sourceClickable = sourceClickable || ancestor.isClickable
            val parent = ancestor.parent
            if (ancestor !== source) ancestor.recycle()
            ancestor = parent
            ancestorDepth++
        }
        val labels = buildList {
            addAll(event.text.map(CharSequence::toString))
            event.contentDescription?.let { add(it.toString()) }
            source?.let { node ->
                addAll(nodeText(node))
                for (i in 0 until minOf(node.childCount, 12)) {
                    node.getChild(i)?.let { child ->
                        addAll(nodeText(child))
                        child.recycle()
                    }
                }
            }
        }
        val sourceId = source?.viewIdResourceName.orEmpty().substringAfterLast('/').lowercase()
        val sourceClass = source?.className?.toString().orEmpty()
        val sourceEditable = source?.isEditable == true
        source?.recycle()
        if (sourcePackage == SYSTEM_UI_PACKAGE) {
            val gear = shouldBlockSettingsGear(
                enabled = prefs.getBoolean("guard_quick_settings_gear", false),
                clicked = clicked,
                sourceIds = sourceIds,
                sourceClasses = sourceClasses,
                sourceLabels = sourceLabels,
                clickable = sourceClickable,
            )
            val quickSettingsEdit = shouldBlockQuickSettingsEdit(
                enabled = prefs.getBoolean("guard_quick_settings_edit", false),
                clicked = clicked,
                sourceIds = sourceIds,
                sourceLabels = sourceLabels,
                windowClass = event.className?.toString().orEmpty(),
                screenText = "",
                viewIds = emptyList(),
            )
            if (gear || quickSettingsEdit) {
                performGlobalAction(GLOBAL_ACTION_BACK)
                showBlockOverlay("הפעולה חסומה לפי הגדרות מנעול", "This action is blocked by Manul.")
                return
            }
            if (clicked && prefs.getBoolean("nfc", false) && android.os.Build.VERSION.SDK_INT < 35 &&
                labels.any(::isNfcControlLabel)) {
                performGlobalAction(GLOBAL_ACTION_BACK)
                showBlockOverlay("הפעולה חסומה לפי הגדרות מנעול", "This action is blocked by Manul.")
                return
            }
            if (systemUiTreeGuardEnabled) {
                val root = rootInActiveWindow ?: return
                try {
                    if (root.packageName?.toString() == sourcePackage) guardSystemUi(event, root)
                } finally {
                    root.recycle()
                }
            }
            return
        }

        val searchEnabled = "search" in enabledSections
        val searchNode = sourceId.contains("search") || labels.any { label ->
            settingsSections.first().second.any { label.matchesControlLabel(it) }
        }
        val searchEntered = shouldBlockSettingsSearch(
            enabled = searchEnabled,
            intelligencePackage = sourcePackage == SETTINGS_INTELLIGENCE_PACKAGE,
            searchActivity = searchActivity,
            clicked = clicked,
            focused = event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED,
            searchNode = searchNode,
            editable = sourceEditable || sourceClass.endsWith("EditText") || sourceClass.endsWith("SearchView"),
        )
        if (searchEntered) {
            performGlobalAction(GLOBAL_ACTION_BACK)
            showBlockOverlay("המסך חסום לפי הגדרות מנעול", "This Settings screen is blocked.")
            return
        }
        val sectionClicked = sourcePackage == "com.android.settings" && clicked && settingsSections.any { (id, names) ->
            id != "search" && id in enabledSections &&
                labels.any { label -> matchesSettingsSection(label, names) }
        }
        val resetClicked = clicked && prefs.getBoolean("guard_reset_options", false) &&
            labels.any { label -> resetLabels.any { label.matchesControlLabel(it) } }
        val nfcClicked = clicked && prefs.getBoolean("nfc", false) &&
            android.os.Build.VERSION.SDK_INT < 35 && labels.any(::isNfcControlLabel)
        if (sectionClicked || resetClicked || nfcClicked) {
            performGlobalAction(GLOBAL_ACTION_BACK)
            showBlockOverlay("המסך חסום לפי הגדרות מנעול", "This Settings screen is blocked.")
            return
        }

        val needsTitle = sourcePackage == "com.android.settings" &&
            (enabledSections.any { it != "search" } || prefs.getBoolean("guard_reset_options", false) ||
                (prefs.getBoolean("nfc", false) && android.os.Build.VERSION.SDK_INT < 35))
        val needsRoot = needsTitle || legacySettingsGuardEnabled || prefs.getBoolean("mobile_data", false)
        if (!needsRoot) return
        val root = rootInActiveWindow ?: return
        try {
            if (root.packageName?.toString() != sourcePackage) return
            if (needsTitle) {
                val title = findToolbarTitle(root)
                val blockedTitle = title != null && (
                    settingsSections.any { (id, names) ->
                        id != "search" && id in enabledSections && matchesSettingsSection(title, names)
                    } || (prefs.getBoolean("guard_reset_options", false) &&
                        resetLabels.any { title.matchesControlLabel(it) }) ||
                        (prefs.getBoolean("nfc", false) && android.os.Build.VERSION.SDK_INT < 35 &&
                            isNfcControlLabel(title))
                    )
                if (blockedTitle) {
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    showBlockOverlay("המסך חסום לפי הגדרות מנעול", "This Settings screen is blocked.")
                    return
                }
            }
            enforceVisibleMobileDataSwitch(event, root)
            if (legacySettingsGuardEnabled) guardSettingsActions(event, root)
        } finally {
            root.recycle()
        }
    }

    private fun findToolbarTitle(
        node: AccessibilityNodeInfo,
        depth: Int = 0,
        inToolbar: Boolean = false,
        remaining: IntArray = intArrayOf(100),
    ): String? {
        if (depth > 5 || node.isScrollable || remaining[0]-- <= 0) return null
        val id = node.viewIdResourceName.orEmpty().substringAfterLast('/')
        val toolbar = inToolbar || id in setOf("action_bar", "toolbar", "action_bar_container") ||
            node.className?.toString()?.endsWith("Toolbar") == true
        if (toolbar && (id == "action_bar_title" || id == "title" ||
                node.className?.toString()?.endsWith("TextView") == true)) {
            node.text?.toString()?.takeIf(String::isNotBlank)?.let { return it }
        }
        for (i in 0 until minOf(node.childCount, 20)) {
            val child = node.getChild(i) ?: continue
            val title = try { findToolbarTitle(child, depth + 1, toolbar, remaining) } finally { child.recycle() }
            if (title != null) return title
        }
        return null
    }

    private fun guardSettingsActions(event: AccessibilityEvent, root: AccessibilityNodeInfo) {
        val screenText = collectText(root).joinToString(" ").normalizeControlText()
        val viewIds = collectViewIds(root)
        val source = event.source
        val eventSourceId = source?.viewIdResourceName.orEmpty()
        val clickedLabels = buildList {
            addAll(event.text.map(CharSequence::toString))
            event.contentDescription?.let { add(it.toString()) }
            source?.let { node ->
                node.text?.let { add(it.toString()) }
                node.contentDescription?.let { add(it.toString()) }
                node.viewIdResourceName?.let { add(it) }
                node.recycle()
            }
        }
        val clickedText = clickedLabels.joinToString(" ").normalizeControlText()
        val combinedText = "$screenText $clickedText"

        if (preferences?.getBoolean("guard_anti_tamper", false) == true) {
            val ownLabel = applicationLabel(packageName)?.normalizeControlText()
            val ownAppInfo = ownLabel != null &&
                combinedText.contains(ownLabel) &&
                isAppInfoScreen(screenText, viewIds + eventSourceId)
            val accessibilityEntry = event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED &&
                matchesAny(clickedText, listOf("מנעול", "Manul", "parental controls"))
            if (ownAppInfo || accessibilityEntry) {
                performGlobalAction(GLOBAL_ACTION_BACK)
                showBlockOverlay("הגדרות מנעול מוגנות", "Manul settings are protected.")
                return
            }
        }

        val actionFromClick = settingsActionLabels.firstOrNull { (id, labels) ->
            labels.any { clickedText.contains(it.normalizeControlText()) } ||
                resourceIdsForAction[id].orEmpty().any { eventSourceId.endsWith(":id/$it") }
        }?.first

        val appInfoScreen = isAppInfoScreen(screenText, viewIds + eventSourceId)
        if (!appInfoScreen) return
        val globalActionBlocked =
            event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED && (
                (globalDisableArchive && actionFromClick in setOf("disable", "archive")) ||
                    (globalForceStopClear && actionFromClick in setOf("force_stop", "clear_data", "clear_cache")) ||
                    (globalOpenApp && actionFromClick == "open")
                )
        if (globalActionBlocked) {
            val key = "settings:global:${actionFromClick ?: "app_info"}"
            if (!isRecentBlock(key)) {
                performGlobalAction(GLOBAL_ACTION_BACK)
                showBlockOverlay("פעולה זו חסומה על ידי מנעול", "This action is blocked by Manul.")
            }
            return
        }
        val matchingPackages = settingsRulesByPackage.filterKeys { packageName ->
            isUserAppPackage(this, packageName) && (
                packageName.normalizeControlText() in screenText ||
                    applicationLabel(packageName)
                        ?.normalizeControlText()
                        ?.let(screenText::contains) == true
                )
        }
        if (matchingPackages.isEmpty()) return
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

    private fun guardWhatsApp(event: AccessibilityEvent, root: AccessibilityNodeInfo) {
        val channels = whatsappFilterEnabled || channelsEnabled
        val status = whatsappFilterEnabled || statusEnabled
        val restrictedTabs = buildList {
            if (channels) addAll(listOf("Updates", "Channels", "עדכונים", "ערוצים"))
            if (status) addAll(listOf("Status", "סטטוס"))
        }

        val clickedRestrictedTab = event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED &&
            (eventText(event).any { text -> restrictedTabs.any { text.matchesControlLabel(it) } } ||
                event.source?.let { source ->
                    val id = source.viewIdResourceName.orEmpty().substringAfterLast('/').lowercase()
                    source.recycle()
                    (channels && id in setOf("updates_tab", "channels_tab")) ||
                        (status && id == "status_tab")
                } == true)
        var selectedRestrictedTab = false
        var statusViewer = status && isWhatsAppStatusViewerId(event.className?.toString().orEmpty())
        visitNodes(root) { node ->
            if (
                !selectedRestrictedTab && (node.isSelected || node.isChecked) &&
                (nodeText(node).any { text -> restrictedTabs.any { text.matchesControlLabel(it) } } ||
                    node.viewIdResourceName.orEmpty().substringAfterLast('/').lowercase().let { id ->
                        (channels && id in setOf("updates_tab", "channels_tab")) ||
                            (status && id == "status_tab")
                    })
            ) {
                selectedRestrictedTab = true
            }
            val id = node.viewIdResourceName.orEmpty().lowercase()
            if (status && node.isVisibleToUser &&
                (isWhatsAppStatusViewerId(id) || isWhatsAppStatusViewerId(node.className?.toString().orEmpty()))) statusViewer = true
        }
        if (!clickedRestrictedTab && !selectedRestrictedTab && !statusViewer) return
        if (isRecentBlock("whatsapp")) return

        if (clickChatsTab(root) || performGlobalAction(GLOBAL_ACTION_BACK)) {
            showBlockOverlay("תוכן WhatsApp חסום.", "WhatsApp content is blocked.")
        } else {
            android.util.Log.w("ManulStage7", "Could not return from WhatsApp content")
            Toast.makeText(this, if (hebrewEnabled) "לא ניתן לחזור ממסך WhatsApp" else "Could not leave the WhatsApp screen", Toast.LENGTH_SHORT).show()
        }
    }

    private fun guardStageSeven(pkg: String, event: AccessibilityEvent, root: AccessibilityNodeInfo) {
        if (event.eventType !in contentEventTypes || root.packageName?.toString() != pkg) return
        val eventClass = event.className?.toString().orEmpty()
        var web = eventClass.contains("CustomTab", true) || eventClass.contains(".cct.", true)
        var video = eventClass.contains("VideoPlayer", true) || eventClass.contains("VideoPlayback", true)
        var videoSurface = false
        var playbackControl = false
        var shortForm = if (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            event.source?.let { source ->
                val id = source.viewIdResourceName.orEmpty().substringAfterLast('/').lowercase()
                val labels = nodeText(source)
                source.recycle()
                (pkg == "com.google.android.youtube" && shortsEnabled &&
                    (id in setOf("shorts_tab", "shorts_button") ||
                        labels.any { it.matchesControlLabel("Shorts") })) ||
                    (pkg == "com.instagram.android" && reelsEnabled &&
                        (id in setOf("reels_tab", "clips_tab") ||
                            labels.any { it.matchesControlLabel("Reels") || it.matchesControlLabel("רילס") }))
            } == true
        } else {
            false
        }
        val evidence = eventText(event).toMutableList()
        evidence.add(eventClass)
        visitNodes(root) { node ->
            if (!node.isVisibleToUser) return@visitNodes
            val cls = node.className?.toString().orEmpty()
            val id = node.viewIdResourceName.orEmpty().lowercase()
            val labels = nodeText(node)
            if (cls == "android.webkit.WebView" || cls.contains("CustomTab", true) ||
                cls.contains(".cct.", true) || id.contains(":id/cct_")) web = true
            if (cls.contains("VideoView", true) || cls.contains("PlayerView", true) ||
                cls.contains("VideoPlayer", true) || id.endsWith(":id/exo_player_view")) video = true
            if (cls.contains("SurfaceView", true) || cls.contains("TextureView", true)) {
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                val screenArea = resources.displayMetrics.widthPixels.toLong() * resources.displayMetrics.heightPixels
                if (screenArea > 0 && bounds.width().toLong() * bounds.height() * 100 >= screenArea * 60) {
                    videoSurface = true
                }
            }
            if (id.endsWith(":id/exo_pause") || id.endsWith(":id/video_pause") ||
                labels.any { it.matchesControlLabel("Pause video") || it.matchesControlLabel("השהיית וידאו") }) {
                playbackControl = true
            }
            evidence.addAll(labels)
            val selected = node.isSelected || node.isChecked
            if (pkg == "com.google.android.youtube" && shortsEnabled &&
                ((selected && labels.any { it.matchesControlLabel("Shorts") }) ||
                    id.contains("shorts_player") || id.contains("reel_watch"))) shortForm = true
            if (pkg == "com.instagram.android" && reelsEnabled &&
                ((selected && labels.any { it.matchesControlLabel("Reels") || it.matchesControlLabel("רילס") }) ||
                    id.contains("clips_viewer") || id.contains("reels_viewer"))) shortForm = true
        }
        video = video || (videoSurface && playbackControl)
        val content = evidence.joinToString(" ")
        val external = externalVideoEnabled && video && isExternalVideoEvidence(content)
        val reason = when {
            external -> "external"
            videoEnabled && video -> "video"
            webViewEnabled && web -> "web"
            shortForm -> "short"
            else -> return
        }
        if (isRecentBlock("stage7:$pkg:$reason")) return
        if (!performGlobalAction(GLOBAL_ACTION_BACK)) {
            android.util.Log.w("ManulStage7", "Android rejected back action")
            Toast.makeText(this, if (hebrewEnabled) "לא ניתן לסגור את המסך" else "Could not close the screen", Toast.LENGTH_SHORT).show()
            return
        }
        val message = when (reason) {
            "external" -> if (hebrewEnabled) "הפעלת וידאו מאחסון חיצוני חסומה" else "Video playback from external storage is blocked"
            "video" -> if (hebrewEnabled) "ניגון וידאו חסום במכשיר" else "Video playback is blocked on this device"
            "web" -> if (hebrewEnabled) "דפדפן פנימי חסום" else "In-app browser blocked"
            else -> if (hebrewEnabled) "סרטונים קצרים חסומים" else "Short videos are blocked"
        }
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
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

    private fun guardSystemUi(event: AccessibilityEvent, root: AccessibilityNodeInfo) {
        enforceVisibleMobileDataSwitch(event, root)
        val eventLabels = eventText(event)
        val text = (collectText(root) + eventLabels).joinToString(" ").normalizeControlText()
        val prefs = preferences ?: return
        val blocked = when {
            shouldBlockQuickSettingsEdit(
                enabled = prefs.getBoolean("guard_quick_settings_edit", false),
                clicked = false,
                sourceIds = emptyList(),
                sourceLabels = emptyList(),
                windowClass = event.className?.toString().orEmpty(),
                screenText = text,
                viewIds = collectViewIds(root),
            ) -> true
            (prefs.getBoolean("guard_status_bar", false) ||
                ManulHomeLauncher.isActive(prefs)) &&
                matchesAny(text, shadeLabels) -> true
            prefs.getBoolean("guard_hardware_power", false) &&
                matchesAny(text, powerMenuLabels) -> true
            prefs.getBoolean("guard_hardware_screenshot", false) &&
                matchesAny(text, screenshotLabels) -> true
            else -> false
        }
        if (blocked && !isRecentBlock("systemui:$text")) {
            performGlobalAction(GLOBAL_ACTION_BACK)
            showBlockOverlay("הפעולה חסומה לפי הגדרות מנעול", "This action is blocked by Manul.")
        }
    }

    private fun enforceVisibleMobileDataSwitch(event: AccessibilityEvent, root: AccessibilityNodeInfo) {
        if (preferences?.getBoolean("mobile_data", false) != true ||
            event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED ||
            event.packageName?.toString() !in setOf("com.android.settings", SYSTEM_UI_PACKAGE) ||
            root.packageName?.toString() != event.packageName?.toString()
        ) return
        var attempted = false
        visitNodes(root) { node ->
            if (attempted || !node.isCheckable || !node.refresh() || !node.isVisibleToUser ||
                !node.isEnabled || !node.isChecked || !nodeText(node).any(::isExplicitMobileDataLabel)
            ) return@visitNodes
            attempted = true
            if (isRecentBlock("mobile_data")) return@visitNodes
            if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                Toast.makeText(
                    this,
                    if (hebrewEnabled) "התבקשה כיבוי נתונים סלולריים; יש לוודא את המצב." else
                        "Requested mobile data off; verify the result.",
                    Toast.LENGTH_SHORT,
                ).show()
            } else {
                android.util.Log.w("ManulMobileData", "Could not activate the visible mobile data switch")
                (application as ManulApplication).recordLog("ERROR", "לא ניתן לכבות נתונים סלולריים דרך הנגישות.")
            }
        }
    }

    private fun guardKeywords(root: AccessibilityNodeInfo) {
        val phrases = preferences?.getStringSet("guard_keywords", emptySet()).orEmpty()
            .map { it.normalizeControlText() }
            .filter(String::isNotEmpty)
        if (phrases.isEmpty()) return
        var matched = false
        var cleared = false
        visitNodes(root) { node ->
            if (matched) return@visitNodes
            val text = nodeText(node).joinToString(" ").normalizeControlText()
            if (phrases.any(text::contains)) {
                matched = true
                if (node.isEditable) {
                    val args = android.os.Bundle().apply {
                        putCharSequence(
                            AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                            "",
                        )
                    }
                    cleared = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                }
            }
        }
        if (!matched || isRecentBlock("keyword")) return
        if (!cleared) performGlobalAction(GLOBAL_ACTION_BACK)
        showBlockOverlay("התוכן חסום לפי מילת מפתח", "This content is blocked by a keyword rule.")
    }

    private fun matchesAny(text: String, labels: List<String>): Boolean {
        val normalized = text.normalizeControlText()
        return labels.any { label ->
            val candidate = label.normalizeControlText()
            candidate.isNotEmpty() && normalized.contains(candidate)
        }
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
        // Bounded iterative walk: a deep/wide tree from another app
        // must never overflow the stack or exhaust memory and kill
        // the guard service. The root stays owned by the caller;
        // every obtained child is recycled on exit, even on failure.
        boundedDepthFirst(
            root = root,
            maxDepth = MAX_TREE_DEPTH,
            maxNodes = MAX_TREE_NODES,
            children = { node, _, remaining ->
                buildList {
                    val count = minOf(node.childCount, remaining, MAX_CHILDREN_PER_NODE)
                    for (index in 0 until count) {
                        node.getChild(index)?.let(::add)
                    }
                }
            },
            action = { node, _ -> action(node) },
            onExit = { node, depth -> if (depth > 0) node.recycle() },
        )
    }

    private fun clickChatsTab(root: AccessibilityNodeInfo): Boolean {
        var clicked = false
        visitNodes(root) { node ->
            if (!clicked && nodeText(node).any { text -> chatsTabLabels.any { text.matchesControlLabel(it) } }) {
                // Bounded ancestor climb: a cyclic/deep parent chain
                // from another app must not loop forever.
                var candidate: AccessibilityNodeInfo? = node
                var ancestorDepth = 0
                while (candidate != null && !clicked && ancestorDepth < MAX_ANCESTOR_DEPTH) {
                    ancestorDepth++
                    if (candidate.isClickable) {
                        clicked = candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    }
                    val current = candidate
                    candidate = if (clicked) null else current.parent
                    if (current !== node) current.recycle()
                }
                if (candidate != null && candidate !== node) candidate.recycle()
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
        const val SYSTEM_UI_PACKAGE = "com.android.systemui"
        const val SETTINGS_INTELLIGENCE_PACKAGE = "com.android.settings.intelligence"
        const val BLOCK_DEBOUNCE_MS = 1_500L
        // Accessibility-tree walk bounds (see boundedDepthFirst).
        const val MAX_TREE_DEPTH = 64
        const val MAX_TREE_NODES = 2_500
        const val MAX_CHILDREN_PER_NODE = 500
        const val MAX_ANCESTOR_DEPTH = 32
        const val OVERLAY_DURATION_MS = 2_000L
        val settingsPackages = setOf(
            "com.android.settings",
            SETTINGS_INTELLIGENCE_PACKAGE,
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
        )
        val whatsappPackages = setOf("com.whatsapp", "com.whatsapp.w4b")
        val settingsEventTypes = setOf(
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
        )
        val contentEventTypes = setOf(
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
        )
        val mediaEventTypes = setOf(
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_CLICKED,
        )
        val quickSettingsEditLabels = listOf("edit tiles", "edit", "עריכת אריחים", "עריכה")
        val settingsActivitySections = mapOf(
            "NetworkDashboardActivity" to "network", "ConnectedDeviceDashboardActivity" to "connected",
            "AppDashboardActivity" to "apps", "NotificationStationActivity" to "notifications",
            "PowerUsageSummaryActivity" to "battery", "StorageDashboardActivity" to "storage",
            "SoundSettingsActivity" to "sound", "DisplaySettingsActivity" to "display",
            "WallpaperSettingsActivity" to "wallpaper", "AccessibilitySettingsActivity" to "accessibility",
            "SecuritySettingsActivity" to "security", "LocationSettingsActivity" to "location",
            "SafetyCenterActivity" to "emergency", "AccountDashboardActivity" to "accounts",
            "DigitalWellbeingActivity" to "wellbeing", "GoogleSettingsActivity" to "google",
            "SystemDashboardActivity" to "system", "DeviceInfoSettingsActivity" to "about",
        )
        val shadeLabels = listOf("internet", "bluetooth", "do not disturb", "אינטרנט", "בלוטות")
        val powerMenuLabels = listOf("power menu", "power off", "restart", "כיבוי", "הפעלה מחדש")
        val screenshotLabels = listOf("screenshot", "screen captured", "צילום מסך")
        val resetLabels = listOf("reset options", "factory reset", "network reset", "איפוס", "אפשרויות איפוס")
        val settingsSections = listOf(
            "search" to listOf("search settings", "search", "חיפוש בהגדרות", "חיפוש"),
            "network" to listOf("network & internet", "network and internet", "רשת ואינטרנט"),
            "connected" to listOf("connected devices", "מכשירים מחוברים"),
            "apps" to listOf("apps", "אפליקציות"),
            "notifications" to listOf("notifications", "התראות"),
            "battery" to listOf("battery", "סוללה"),
            "storage" to listOf("storage", "אחסון"),
            "sound" to listOf("sound & vibration", "sound and vibration", "צליל ורטט"),
            "display" to listOf("display", "תצוגה"),
            "wallpaper" to listOf("wallpaper & style", "wallpaper and style", "טפט וסגנון"),
            "accessibility" to listOf("accessibility", "נגישות"),
            "security" to listOf("security & privacy", "security and privacy", "אבטחה ופרטיות"),
            "location" to listOf("location", "מיקום"),
            "emergency" to listOf("safety & emergency", "safety and emergency", "בטיחות וחירום"),
            "accounts" to listOf("passwords & accounts", "passwords and accounts", "סיסמאות וחשבונות"),
            "wellbeing" to listOf("digital wellbeing", "רווחה דיגיטלית"),
            "google" to listOf("google", "גוגל"),
            "system" to listOf("system", "מערכת"),
            "about" to listOf("about phone", "about device", "מידע על הטלפון"),
            "scheduled_power" to listOf("scheduled power on/off", "scheduled power", "הפעלה וכיבוי מתוזמנים"),
            "smart_key" to listOf("smart key", "מקש חכם"),
            "smart_assistant" to listOf("smart assistant", "עוזר חכם"),
            "smart_controls" to listOf("smart controls", "בקרות חכמות"),
            "memory_expansion" to listOf("memory expansion", "הרחבת זיכרון"),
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
        val chatsTabLabels = listOf("Chats", "צ'אטים", "שיחות")
    }

}

class SettingsAndShadeAccessibilityService : ManulGuardAccessibilityService() {
    protected override val scope = GuardScope.SETTINGS
}

class WhatsAppGuardAccessibilityService : ManulGuardAccessibilityService() {
    protected override val scope = GuardScope.WHATSAPP
}

class MediaAndKeywordAccessibilityService : ManulGuardAccessibilityService() {
    protected override val scope = GuardScope.MEDIA
}

fun isParentalControlServiceEnabled(context: Context): Boolean {
    return listOf(
        SettingsAndShadeAccessibilityService::class.java,
        WhatsAppGuardAccessibilityService::class.java,
        MediaAndKeywordAccessibilityService::class.java,
    ).any { isAccessibilityServiceEnabled(context, it) }
}

fun isAccessibilityServiceEnabled(
    context: Context,
    serviceClass: Class<out AccessibilityService>,
): Boolean {
    if (Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) != 1) {
        return false
    }
    val component = ComponentName(context, serviceClass).flattenToString()
    val enabledServices = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
    ).orEmpty()
    return enabledServices.split(':').any { it.equals(component, ignoreCase = true) }
}
