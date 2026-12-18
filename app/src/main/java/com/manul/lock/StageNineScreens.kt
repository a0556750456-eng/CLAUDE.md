@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.manul.lock

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.media.session.PlaybackState
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.media.session.MediaController
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import android.view.KeyEvent
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale

private const val CONSOLE_ENABLED = "stage9_console_enabled"
private const val AUTO_CONSOLE_ENABLED = "stage9_auto_console_enabled"
private const val GLOBAL_LANDSCAPE = "stage9_global_landscape"
private const val TV_TILES = "stage9_tv_tiles"
private const val NOTCH_SPACER = "stage9_notch_spacer"
private const val ALLOW_POWER_OFF = "stage9_allow_power_off"
private const val STATUS_BAR_DISABLED = "stage9_status_bar_disabled"
private const val LEFT_EDGE_SHADE = "stage9_left_edge_shade"
private const val TRIPLE_TAP_SHADE = "stage9_triple_tap_shade"
// Each launcher keeps its own app selection. They used to share one
// "stage9_selected_app" key: launching an app in the console/minimal
// launcher overwrote the single-app kiosk selection and choosing the
// kiosk app overwrote the console's featured app, so every launcher
// ended up pointing at the same app. The legacy key is only read once
// as a fallback for the single-app draft and is never written again.
private const val LEGACY_SELECTED_APP = "stage9_selected_app"
private const val CONSOLE_SELECTED_APP = "stage9_console_selected_package"
private const val SINGLE_SELECTED_APP = "stage9_single_selected_package"
private const val WEBSITE_URL = "stage9_website_url"
private const val MULTI_APPS = "stage9_multi_apps"
private const val WEB_TILES = "stage9_web_tiles"
private const val PINNED_APPS = "stage9_pinned_apps"
private const val KIOSK_FOLDERS = "stage9_kiosk_folders"
private const val AUTO_RELAUNCH_KIOSK = "stage9_auto_relaunch_kiosk"
private const val ISRAEL_CALENDAR = "stage9_israel_calendar"
private const val CONSOLE_LAUNCH_BUTTON = "stage9_console_launch_button"
private const val SYMBOL_STYLE = "stage9_button_symbols"
private const val LAUNCHER_APP_CATEGORIES = "stage9_launcher_app_categories"

// App assignment for the two PS5 menus, shared with Settings (MainActivity):
// encoded "value|package"; "all" is the default and is not stored, "games"
// shows only in the Games menu, "none" hides the app from both menus.
// Legacy "tools"/"media" values are treated as "all".
internal fun launcherAppAssignments(preferences: SharedPreferences): Map<String, String> =
    preferences.getStringSet(LAUNCHER_APP_CATEGORIES, emptySet()).orEmpty()
        .mapNotNull { entry ->
            val separator = entry.indexOf('|')
            if (separator <= 0) null
            else entry.substring(separator + 1) to entry.substring(0, separator)
                .let { if (it == "games" || it == "none") it else "all" }
        }.toMap()

internal fun saveLauncherAppAssignment(
    preferences: SharedPreferences,
    packageName: String,
    value: String,
) {
    val updated = launcherAppAssignments(preferences).toMutableMap()
    if (value == "all") updated.remove(packageName) else updated[packageName] = value
    preferences.edit()
        .putStringSet(
            LAUNCHER_APP_CATEGORIES,
            updated.map { (pkg, assigned) -> "$assigned|$pkg" }.toSet(),
        ).apply()
}

internal data class LauncherApp(
    val label: String,
    val packageName: String,
    val category: Int,
    val system: Boolean = false,
)
private val wallpaperBaseColors = listOf(Color(0xFF0A1B5C), Color(0xFF122A7A), Color(0xFF1B2A7A), Color(0xFF2A2A7A), Color(0xFF3B2A7A), Color(0xFF0A2A6B), Color(0xFF16265E), Color(0xFF241B5C))

@Composable
internal fun StageNineScreen(
    preferences: SharedPreferences,
    hebrew: Boolean,
    checkboxMode: Boolean,
    controlsOnRight: Boolean,
    devicePolicyManager: DevicePolicyManager,
    adminComponent: android.content.ComponentName,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    // Opens the Google account connection (same flow as the Updates
    // Center). Wired by MainActivity to the app center screen.
    onConnectGoogleAccount: () -> Unit = onOpenSettings,
    initialPage: String = "overview",
    homeLauncher: Boolean = false,
    // Restricted kiosk-PIN session from the floating menu: kiosk settings
    // only. Safe exit and main settings are hidden here as well as blocked
    // by the callbacks, so there is no path outside.
    kioskSettingsOnly: Boolean = false,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val lifecycleOwner = LocalLifecycleOwner.current
    var page by remember(initialPage) { mutableStateOf(initialPage) }
    var consoleEnabled by remember { mutableStateOf(preferences.getBoolean(CONSOLE_ENABLED, false)) }
    // The mode that actually opens (scheduled overlay included), so the
    // overview switches below never claim a launcher is on while another
    // one is the one that comes up.
    var resolvedMode by remember { mutableStateOf(ManulHomeLauncher.currentMode(preferences)) }
    DisposableEffect(preferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            consoleEnabled = preferences.getBoolean(CONSOLE_ENABLED, false)
            resolvedMode = ManulHomeLauncher.currentMode(preferences)
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    var consoleSelectedPackage by remember {
        mutableStateOf(preferences.getString(CONSOLE_SELECTED_APP, null).orEmpty())
    }
    var singleSelectedPackage by remember {
        mutableStateOf(
            preferences.getString(SINGLE_SELECTED_APP, null)
                ?: preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_TARGET, null)
                ?: preferences.getString(LEGACY_SELECTED_APP, null).orEmpty(),
        )
    }
    // Minimal-launcher launches are not a persistent selection at all.
    var multiSelectedPackage by remember { mutableStateOf("") }
    var websiteUrl by remember { mutableStateOf(preferences.getString(WEBSITE_URL, "").orEmpty()) }
    var openWebsite by remember(initialPage, homeLauncher) {
        mutableStateOf(
            homeLauncher && initialPage == "single" &&
                preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_TARGET, null).isNullOrBlank() &&
                validLockedUrl(preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_WEBSITE, null).orEmpty()),
        )
    }
    var openControlShade by remember { mutableStateOf(false) }
    var radioPanel by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var tileQuery by remember { mutableStateOf("") }
    var consoleSearchOpen by remember { mutableStateOf(false) }
    var appAssignments by remember(preferences) {
        mutableStateOf(launcherAppAssignments(preferences))
    }
    var filter by remember { mutableIntStateOf(0) }
    val apps = remember(context) { launcherApps(context) }
    val savedMultiApps = remember(preferences) {
        preferences.getStringSet(MULTI_APPS, emptySet())?.toSet().orEmpty()
    }
    var multiApps by remember { mutableStateOf(savedMultiApps) }
    var kioskFolders by remember(preferences) { mutableStateOf(loadKioskFolders(preferences)) }
    var newFolder by remember { mutableStateOf("") }
    var multiGrid by remember { mutableStateOf(preferences.getBoolean("stage9_multi_grid", true)) }
    var multiColumns by remember { mutableIntStateOf(preferences.getInt("stage9_multi_columns", 3).coerceIn(2, 4)) }
    val savedWebTiles = remember(preferences) {
        preferences.getStringSet(WEB_TILES, emptySet())?.toSet().orEmpty()
    }
    var webTiles by remember { mutableStateOf(savedWebTiles) }
    var newSite by remember { mutableStateOf("") }
    var selectedWallpaper by remember { mutableIntStateOf(preferences.getInt("stage9_wallpaper", 0)) }
    var settingsRevision by remember { mutableIntStateOf(0) }
    val torahPortion = remember(settingsRevision, hebrew) {
        weeklyTorahPortion(
            LocalDate.now(),
            preferences.getBoolean(ISRAEL_CALENDAR, Locale.getDefault().country.equals("IL", ignoreCase = true)),
            hebrew,
        )
    }
    var customWallpaperUri by remember {
        mutableStateOf(preferences.getString("stage9_custom_wallpaper_uri", null))
    }
    var startButtonHeld by remember { mutableStateOf(false) }
    var selectButtonHeld by remember { mutableStateOf(false) }
    var flashlightOn by remember { mutableStateOf(false) }
    val strings = StageNineStrings(hebrew)
    if (homeLauncher && initialPage == "single") {
        LaunchedEffect(initialPage) {
            val target = preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_TARGET, null).orEmpty()
            if (target.isNotBlank()) {
                launchApp(context, target, preferences.getBoolean("stage9_android_tv_mode", false), strings)
            } else {
                val url = preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_WEBSITE, null).orEmpty()
                if (validLockedUrl(url)) {
                    websiteUrl = url
                    openWebsite = true
                }
            }
        }
    }
    val flashlightPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            flashlightOn = setFlashlight(context, true, strings)
            if (!flashlightOn) error = strings.flashlightUnavailable
        } else {
            error = strings.flashlightPermissionDenied
        }
    }

    DisposableEffect(flashlightOn) {
        onDispose {
            if (flashlightOn) setFlashlight(context, false, strings)
        }
    }

    DisposableEffect(lifecycleOwner, page, multiSelectedPackage, multiApps, preferences) {
        val lifecycle = lifecycleOwner.lifecycle
        var externalAppWasOpened = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    if (page == "multi_home" ||
                        (page == "single" &&
                            !preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_TARGET, null)
                                .isNullOrBlank())
                    ) {
                        externalAppWasOpened = true
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (homeLauncher && externalAppWasOpened && preferences.getBoolean(AUTO_RELAUNCH_KIOSK, false)) {
                        externalAppWasOpened = false
                        // Auto-relaunch returns to the app of the mode
                        // that is actually running: the saved single-app
                        // target, or the last approved minimal-launcher
                        // app -- never another launcher's selection.
                        val relaunchPackage = when (page) {
                            "multi_home" -> multiSelectedPackage
                                .takeIf { it in multiApps }.orEmpty()
                            "single" -> preferences
                                .getString(ManulHomeLauncher.SINGLE_KIOSK_TARGET, null)
                                .orEmpty()
                            else -> ""
                        }
                        if (relaunchPackage.isNotBlank()) {
                            launchApp(
                                context,
                                relaunchPackage,
                                preferences.getBoolean("stage9_android_tv_mode", false),
                                strings,
                            )
                        }
                    }
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    BackHandler(enabled = openControlShade || openWebsite || page != "overview") {
        when {
            openControlShade -> openControlShade = false
            openWebsite -> {
                openWebsite = false
                page = if (homeLauncher) initialPage else "overview"
                stopKioskLock(activity, strings) { error = it }
            }
            page == "app_assignments" -> page = "settings"
            homeLauncher && page == initialPage -> Unit
            homeLauncher -> page = initialPage
            page != "overview" -> {
                if (page == "multi_home") stopKioskLock(activity, strings) { error = it }
                page = "overview"
            }
        }
    }

    val globalLandscapeRequested = preferences.getBoolean(GLOBAL_LANDSCAPE, false)
    DisposableEffect(page, consoleEnabled, activity, globalLandscapeRequested) {
        val previousOrientation = activity?.requestedOrientation
        var globalLandscapeApplied = false
        if (page == "console" && consoleEnabled && activity != null) {
            activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            if (globalLandscapeRequested) {
                globalLandscapeApplied = GlobalLandscapePolicy.apply(context, preferences)
                if (!globalLandscapeApplied) {
                    android.widget.Toast.makeText(
                        context,
                        strings.rotationNotApplied,
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                }
            }
        } else {
            GlobalLandscapePolicy.restore(context, preferences)
        }
        onDispose {
            if (globalLandscapeApplied) {
                GlobalLandscapePolicy.restore(context, preferences)
            }
            if (activity != null && previousOrientation != null) {
                activity.requestedOrientation = previousOrientation
            }
        }
    }

    DisposableEffect(preferences, page, consoleEnabled, settingsRevision) {
        val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager
        val listener = object : android.hardware.display.DisplayManager.DisplayListener {
            private fun update() {
                val externalDisplayConnected = displayManager.displays.any {
                    it.displayId != android.view.Display.DEFAULT_DISPLAY &&
                        it.state != android.view.Display.STATE_OFF
                }
                if (preferences.getBoolean(AUTO_CONSOLE_ENABLED, false)) {
                    if (externalDisplayConnected && page == "overview" &&
                        preferences.getBoolean(CONSOLE_ENABLED, false)
                    ) {
                        page = "console"
                    } else if (!externalDisplayConnected && page == "console") {
                        page = "overview"
                    }
                }
            }

            override fun onDisplayAdded(displayId: Int) = update()
            override fun onDisplayRemoved(displayId: Int) = update()
            override fun onDisplayChanged(displayId: Int) = update()
        }
        displayManager.registerDisplayListener(listener, android.os.Handler(context.mainLooper))
        displayManager.displays
            .filter { it.displayId != android.view.Display.DEFAULT_DISPLAY && it.state != android.view.Display.STATE_OFF }
            .forEach { listener.onDisplayAdded(it.displayId) }
        onDispose { displayManager.unregisterDisplayListener(listener) }
    }

    var pinnedApps by remember(preferences) {
        mutableStateOf(preferences.getStringSet(PINNED_APPS, emptySet())?.toSet().orEmpty())
    }

    if (openWebsite) {
        LockedWebTile(
            url = websiteUrl,
            hebrew = hebrew,
            onBack = {
                openWebsite = false
                page = "overview"
                stopKioskLock(activity, strings) { error = it }
            },
        )
        return
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .pointerInput(preferences, page) {
                // Only install the tap detector when the triple-tap shade is on;
                // an always-on detector on the root Box can swallow tile clicks.
                if (!preferences.getBoolean(TRIPLE_TAP_SHADE, false)) return@pointerInput
                var taps = 0
                var lastTap = 0L
                detectTapGestures { point ->
                    val inTopCorner = point.y < size.height * 0.09f &&
                        (point.x < size.width * 0.12f || point.x > size.width * 0.88f)
                    if (inTopCorner && preferences.getBoolean(TRIPLE_TAP_SHADE, false)) {
                        val now = System.currentTimeMillis()
                        taps = if (now - lastTap < 700L) taps + 1 else 1
                        lastTap = now
                        if (taps >= 3) {
                            openControlShade = true
                            taps = 0
                        }
                    }
                }
            }
            .onPreviewKeyEvent { event ->
                if (event.nativeKeyEvent.action == KeyEvent.ACTION_UP) {
                    if (event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_BUTTON_START) startButtonHeld = false
                    if (event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_BUTTON_SELECT) selectButtonHeld = false
                    return@onPreviewKeyEvent false
                }
                if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                when (event.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_BUTTON_MODE -> {
                        openControlShade = true
                        true
                    }
                    KeyEvent.KEYCODE_BUTTON_B -> {
                        if (page == "multi_home") stopKioskLock(activity, strings) { error = it }
                        if (page != "overview") {
                            page = "overview"
                            true
                        } else {
                            false
                        }
                    }
                    KeyEvent.KEYCODE_BUTTON_L1 -> {
                        filter = (filter - 1).coerceAtLeast(0)
                        true
                    }
                    KeyEvent.KEYCODE_BUTTON_R1 -> {
                        filter = (filter + 1).coerceAtMost(1)
                        true
                    }
                    KeyEvent.KEYCODE_BUTTON_START -> {
                        if (selectButtonHeld) {
                            notice = strings.forceStopUnavailable
                            selectButtonHeld = false
                        } else startButtonHeld = true
                        true
                    }
                    KeyEvent.KEYCODE_BUTTON_SELECT -> {
                        if (startButtonHeld) {
                            notice = strings.forceStopUnavailable
                            startButtonHeld = false
                        } else {
                            page = "drawer"
                            selectButtonHeld = true
                        }
                        true
                    }
                    else -> false
                }
            },
    ) {
        Column(
            Modifier.fillMaxSize().focusGroup()
                .padding(top = if (page != "console" && preferences.getBoolean(NOTCH_SPACER, false)) 14.dp else 0.dp)
                .padding(
                    horizontal = if (page == "console") 0.dp else 16.dp,
                    vertical = if (page == "console") 0.dp else 10.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(if (page == "console") 0.dp else 12.dp),
        ) {
            if (page == "console") {
                // PS5 home: nothing on top except the small clock inside
                // ConsoleLauncherLayout. No branding, filters, search,
                // Wi-Fi/Bluetooth/settings buttons or disclaimer text.
            } else if (homeLauncher) {
                ConsoleHud(
                    strings = strings,
                    page = page,
                    filter = filter,
                    onFilter = { filter = it },
                    onBack = {
                        if (page == "multi_home") stopKioskLock(activity, strings) { error = it }
                        page = "overview"
                    },
                    onQuickSettings = { openControlShade = true },
                    onSearch = { page = "drawer" },
                    onWifi = { radioPanel = "wifi" },
                    onBluetooth = { radioPanel = "bluetooth" },
                )
            } else {
                OutlinedButton(onClick = {
                    if (page == "overview") {
                        onBack()
                    } else {
                        if (page == "multi_home") stopKioskLock(activity, strings) { error = it }
                        page = "overview"
                    }
                }) { Text(strings.back) }
            }
            when (page) {
                "console", "drawer" -> {
                    if (page == "drawer") {
                        OutlinedTextField(
                            value = tileQuery,
                            onValueChange = { tileQuery = it },
                            modifier = Modifier.fillMaxWidth().stageNineFocusRing().focusable(),
                            label = { Text(strings.searchApps) },
                            singleLine = true,
                        )
                    }
                    val visibleApps = apps.filter { app ->
                            val assignment = appAssignments[app.packageName] ?: "all"
                            (page != "console" || assignment != "none") &&
                                (page != "console" || pinnedApps.isEmpty() || app.packageName in pinnedApps) &&
                                (tileQuery.isBlank() || app.label.contains(tileQuery, ignoreCase = true)) &&
                                when (filter) {
                                    // Games menu: only apps assigned to Games.
                                    1 -> assignment == "games"
                                    // All menu: everything not hidden and not
                                    // moved to Games.
                                    else -> assignment == "all"
                                }
                        }
                    val launchSelectedApp: (LauncherApp) -> Unit = { app ->
                            consoleSelectedPackage = app.packageName
                            preferences.edit().putString(CONSOLE_SELECTED_APP, app.packageName).apply()
                            launchApp(context, app.packageName, preferences.getBoolean("stage9_android_tv_mode", false), strings)
                        }
                    val togglePinnedApp: (LauncherApp) -> Unit = { app ->
                            val wasPinned = app.packageName in pinnedApps
                            val changed = if (wasPinned) pinnedApps - app.packageName
                            else pinnedApps + app.packageName
                            pinnedApps = changed
                            preferences.edit().putStringSet(PINNED_APPS, changed).apply()
                            notice = if (wasPinned) strings.unpinned else strings.pinned
                        }
                    if (page == "console") {
                        ConsoleLauncherLayout(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            apps = visibleApps,
                            hebrew = hebrew,
                            menu = filter,
                            onMenu = { filter = it },
                            searchOpen = consoleSearchOpen,
                            searchQuery = tileQuery,
                            onSearchQuery = { tileQuery = it },
                            onToggleSearch = {
                                consoleSearchOpen = !consoleSearchOpen
                                if (!consoleSearchOpen) tileQuery = ""
                            },
                            onOpenLauncherSettings = { page = "settings" },
                            googleAccountEmail = preferences
                                .getString(UpdateCenterManager.GOOGLE_ACCOUNT_EMAIL, null)
                                .orEmpty(),
                            onConnectGoogleAccount = onConnectGoogleAccount,
                            selectedPackage = consoleSelectedPackage,
                            selectedWallpaper = selectedWallpaper,
                            launchButtonCode = preferences.getInt(
                                CONSOLE_LAUNCH_BUTTON,
                                KeyEvent.KEYCODE_BUTTON_A,
                            ),
                            largeTiles = preferences.getBoolean(TV_TILES, false),
                            usePlayStationGlyphs = false,
                            onLaunch = launchSelectedApp,
                            onPin = togglePinnedApp,
                            strings = strings,
                        )
                    } else {
                        BoxWithConstraintsForTiles(
                            apps = visibleApps,
                            selectedPackage = consoleSelectedPackage,
                            selectedWallpaper = selectedWallpaper,
                            launchButtonCode = preferences.getInt(
                                CONSOLE_LAUNCH_BUTTON,
                                KeyEvent.KEYCODE_BUTTON_A,
                            ),
                            pinnedApps = pinnedApps,
                            largeTiles = preferences.getBoolean(TV_TILES, false),
                            usePlayStationGlyphs = false,
                            onLaunch = launchSelectedApp,
                            onPin = togglePinnedApp,
                            hebrew = hebrew,
                            onEmpty = { notice = strings.noApps },
                        )
                    }
                }
                "single" -> {
                    SingleKioskPanel(
                        apps = apps,
                        selectedPackage = singleSelectedPackage,
                        onSelectApp = {
                            singleSelectedPackage = it
                            preferences.edit().putString(SINGLE_SELECTED_APP, it).apply()
                        },
                        websiteUrl = websiteUrl,
                        onWebsiteUrl = {
                            websiteUrl = it
                            preferences.edit().putString(WEBSITE_URL, it).apply()
                        },
                        onStartWebsite = {
                            if (validLockedUrl(websiteUrl)) {
                                try {
                                    check(preferences.edit()
                                        .remove(ManulHomeLauncher.SINGLE_KIOSK_TARGET)
                                        .remove(SINGLE_SELECTED_APP)
                                        .putString(ManulHomeLauncher.SINGLE_KIOSK_WEBSITE, websiteUrl)
                                        .commit()) { "Could not save the selected kiosk website." }
                                    singleSelectedPackage = ""
                                    ManulHomeLauncher.setMode(context, preferences, ManulHomeLauncher.SINGLE_KIOSK_ACTIVE, true)
                                } catch (security: SecurityException) {
                                    error = strings.policyFailed(security.localizedMessage.orEmpty())
                                } catch (failure: IllegalStateException) {
                                    error = strings.policyFailed(failure.localizedMessage.orEmpty())
                                }
                            } else error = strings.invalidUrl
                        },
                        onStartApp = {
                            try {
                                if (singleSelectedPackage.isNotBlank()) {
                                    check(preferences.edit()
                                        .putString(ManulHomeLauncher.SINGLE_KIOSK_TARGET, singleSelectedPackage)
                                        .remove(ManulHomeLauncher.SINGLE_KIOSK_WEBSITE)
                                        .commit()) { "Could not save the selected kiosk app." }
                                    ManulHomeLauncher.setMode(context, preferences, ManulHomeLauncher.SINGLE_KIOSK_ACTIVE, true)
                                } else {
                                    error = strings.chooseApp
                                }
                            } catch (security: SecurityException) {
                                error = strings.policyFailed(security.localizedMessage.orEmpty())
                            } catch (failure: IllegalStateException) {
                                error = strings.policyFailed(failure.localizedMessage.orEmpty())
                            }
                        },
                        onEndLockTask = {
                            try {
                                ManulHomeLauncher.setMode(context, preferences, ManulHomeLauncher.SINGLE_KIOSK_ACTIVE, false)
                                try {
                                    (context as? Activity)?.stopLockTask()
                                } catch (_: IllegalStateException) {}
                                notice = strings.lockTaskEnded
                            } catch (security: SecurityException) {
                                error = strings.policyFailed(security.localizedMessage.orEmpty())
                            } catch (failure: IllegalStateException) {
                                error = strings.policyFailed(failure.localizedMessage.orEmpty())
                            }
                        },
                        strings = strings,
                    )
                }
                "multi" -> {
                    MultiKioskPanel(
                        preferences = preferences,
                        apps = apps,
                        selectedApps = multiApps,
                        checkboxMode = checkboxMode,
                        grid = multiGrid,
                        onGrid = {
                            multiGrid = it
                            preferences.edit().putBoolean("stage9_multi_grid", it).apply()
                        },
                        columns = multiColumns,
                        onColumns = {
                            multiColumns = it.coerceIn(2, 4)
                            preferences.edit().putInt("stage9_multi_columns", multiColumns).apply()
                        },
                        onSelectedApps = {
                            multiApps = it
                            preferences.edit().putStringSet(MULTI_APPS, it).apply()
                        },
                        folders = kioskFolders,
                        newFolder = newFolder,
                        onNewFolder = { newFolder = it },
                        onFolders = {
                            kioskFolders = it
                            saveKioskFolders(preferences, it)
                        },
                        webTiles = webTiles,
                        onWebTiles = {
                            webTiles = it
                            preferences.edit().putStringSet(WEB_TILES, it).apply()
                        },
                        newSite = newSite,
                        onNewSite = { newSite = it },
                        torahPortion = torahPortion,
                        onAddSite = {
                            if (validLockedUrl(newSite)) {
                                webTiles = webTiles + newSite.trim()
                                preferences.edit().putStringSet(WEB_TILES, webTiles).apply()
                                newSite = ""
                            } else {
                                error = strings.invalidUrl
                            }
                        },
                        onOpenWebsite = {
                            websiteUrl = it
                            openWebsite = true
                        },
                        onOpenKiosk = {
                            try {
                                ManulHomeLauncher.setMode(context, preferences, ManulHomeLauncher.MULTI_KIOSK_ACTIVE, true)
                            } catch (security: SecurityException) {
                                error = strings.policyFailed(security.localizedMessage.orEmpty())
                            } catch (failure: IllegalStateException) {
                                error = strings.policyFailed(failure.localizedMessage.orEmpty())
                            }
                        },
                        hebrew = hebrew,
                        strings = strings,
                    )
                }
                "multi_home" -> {
                    val exitKiosk = {
                        try {
                            ManulHomeLauncher.setMode(
                                context,
                                preferences,
                                ManulHomeLauncher.MULTI_KIOSK_ACTIVE,
                                false,
                            )
                        } catch (failure: SecurityException) {
                            error = strings.policyFailed(failure.localizedMessage.orEmpty())
                        } catch (failure: IllegalStateException) {
                            error = strings.policyFailed(failure.localizedMessage.orEmpty())
                        }
                        Unit
                    }
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = exitKiosk,
                            modifier = Modifier.controllerActivation(exitKiosk).stageNineFocusRing().focusable(),
                        ) {
                            Text(if (hebrew) "יציאה מהלאונצ'ר המינימלי" else "Exit minimal launcher")
                        }
                        Text(strings.multiKiosk, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(
                            DateFormat.getDateInstance(DateFormat.FULL, if (hebrew) Locale.forLanguageTag("he-IL") else Locale.getDefault()).format(Date()),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(torahPortion?.let { strings.parsha(it) } ?: strings.noParsha, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(strings.approvedApps)
                        val approvedAppRows = apps.filter { it.packageName in multiApps }
                            .let { approved -> if (multiGrid) approved.chunked(multiColumns) else approved.map { listOf(it) } }
                        approvedAppRows.forEach { rowApps ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                rowApps.forEach { app ->
                                    OutlinedButton(
                                        onClick = {
                                            multiSelectedPackage = app.packageName
                                            launchApp(context, app.packageName, preferences.getBoolean("stage9_android_tv_mode", false), strings)
                                        },
                                        modifier = Modifier.weight(1f)
                                            .controllerActivation {
                                                multiSelectedPackage = app.packageName
                                                launchApp(context, app.packageName, preferences.getBoolean("stage9_android_tv_mode", false), strings)
                                            }.stageNineFocusRing().focusable(),
                                    ) {
                                        LauncherAppIcon(app, Modifier.size(32.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(app.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                repeat((if (multiGrid) multiColumns else 1) - rowApps.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                        kioskFolders.toSortedMap().forEach { (folderName, members) ->
                            val folderApps = apps.filter {
                                it.packageName in members && it.packageName in multiApps
                            }
                            Text(folderName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            folderApps.forEach { app ->
                                OutlinedButton(
                                    onClick = {
                                        multiSelectedPackage = app.packageName
                                        launchApp(context, app.packageName, preferences.getBoolean("stage9_android_tv_mode", false), strings)
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                        .controllerActivation {
                                            multiSelectedPackage = app.packageName
                                            launchApp(context, app.packageName, preferences.getBoolean("stage9_android_tv_mode", false), strings)
                                        }.stageNineFocusRing().focusable(),
                                ) {
                                    LauncherAppIcon(app, Modifier.size(32.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        webTiles.sorted().forEach { url ->
                            OutlinedButton(
                                onClick = {
                                    websiteUrl = url
                                    openWebsite = true
                                },
                                modifier = Modifier.fillMaxWidth()
                                    .controllerActivation {
                                        websiteUrl = url
                                        openWebsite = true
                                    }.stageNineFocusRing().focusable(),
                            ) { Text(url, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                        if (multiApps.isEmpty() && webTiles.isEmpty()) Text(strings.noKioskTiles)
                    }
                }
                "settings" -> {
                    KioskSettingsPanel(
                        preferences = preferences,
                        hebrew = hebrew,
                        checkboxMode = checkboxMode,
                        controlsOnRight = controlsOnRight,
                        devicePolicyManager = devicePolicyManager,
                        adminComponent = adminComponent,
                        context = context,
                        consoleEnabled = consoleEnabled,
                        onEditHomeApps = { page = "console_editor" },
                        onOpenAppAssignments = { page = "app_assignments" },
                        onConsoleEnabled = {
                            consoleEnabled = it
                            ManulHomeLauncher.setMode(context, preferences, ManulHomeLauncher.CONSOLE_ENABLED, it)
                        },
                        selectedWallpaper = selectedWallpaper,
                        onWallpaper = {
                            selectedWallpaper = it
                            preferences.edit().putInt("stage9_wallpaper", it).apply()
                        },
                        customWallpaperUri = customWallpaperUri,
                        onCustomWallpaper = {
                            customWallpaperUri = it
                            preferences.edit().putString("stage9_custom_wallpaper_uri", it).apply()
                        },
                        strings = strings,
                        onFeatureChanged = { settingsRevision += 1 },
                        onError = { error = it },
                        showExit = !kioskSettingsOnly,
                    )
                }
                "app_assignments" -> {
                    // Opened only from the "Apps" button inside launcher
                    // settings; the long list is not shown inline there.
                    LauncherAppAssignmentsPanel(
                        apps = apps,
                        assignments = appAssignments,
                        hebrew = hebrew,
                        strings = strings,
                        onBack = { page = "settings" },
                        onAssign = { app, value ->
                            saveLauncherAppAssignment(preferences, app.packageName, value)
                            appAssignments = launcherAppAssignments(preferences)
                        },
                    )
                }
                "console_editor" -> {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(onClick = { page = "settings" }) { Text(strings.back) }
                        Text(
                            if (hebrew) "עריכת מסך הבית ואפליקציות מאושרות" else "Edit Home screen & approved apps",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            if (hebrew) "רק אפליקציות שנבחרו כאן יוצגו במסך הקונסולה." else
                                "Only apps selected here appear on the Console Home screen.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        apps.forEach { app ->
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    val updated = if (app.packageName in pinnedApps) {
                                        pinnedApps - app.packageName
                                    } else {
                                        pinnedApps + app.packageName
                                    }
                                    pinnedApps = updated
                                    preferences.edit().putStringSet(PINNED_APPS, updated).apply()
                                }.padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(app.label, Modifier.weight(1f))
                                Checkbox(
                                    checked = app.packageName in pinnedApps,
                                    onCheckedChange = { checked ->
                                        val updated = if (checked) pinnedApps + app.packageName
                                        else pinnedApps - app.packageName
                                        pinnedApps = updated
                                        preferences.edit().putStringSet(PINNED_APPS, updated).apply()
                                    },
                                )
                            }
                        }
                    }
                }
                else -> {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (!kioskSettingsOnly) ExitKioskButton(context, preferences, hebrew)
                        // Exactly one switch can be on: the resolved mode.
                        // A scheduled mode therefore shows as the active
                        // launcher instead of hiding behind the manual
                        // flags, and turning it off here returns to the
                        // manual launcher underneath (or stock Home).
                        val modes = listOf(
                            Triple(ManulHomeLauncher.CONSOLE_ENABLED, if (hebrew) "מצב קונסולה (Manul Console)" else "Console mode", ManulHomeLauncher.MODE_CONSOLE),
                            Triple(ManulHomeLauncher.SINGLE_KIOSK_ACTIVE, if (hebrew) "קיוסק לאפליקציה או אתר בודד" else "Single-app or website kiosk", ManulHomeLauncher.MODE_SINGLE),
                            Triple(ManulHomeLauncher.MULTI_KIOSK_ACTIVE, if (hebrew) "קיוסק לכמה אפליקציות" else "Multi-app kiosk", ManulHomeLauncher.MODE_MULTI),
                        )
                        modes.forEach { (key, title, modeName) ->
                            val enabled = resolvedMode == modeName
                            Card(Modifier.fillMaxWidth(), shape = ManulShapes.extraLarge, colors = manulCardColors()) {
                                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                        Switch(checked = enabled, colors = manulSwitchColors(), onCheckedChange = { checked ->
                                            if (checked && key == ManulHomeLauncher.SINGLE_KIOSK_ACTIVE &&
                                                singleSelectedPackage.isBlank() &&
                                                preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_TARGET, null).isNullOrBlank() &&
                                                !validLockedUrl(preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_WEBSITE, "").orEmpty())
                                            ) {
                                                page = "single"
                                            } else {
                                                try {
                                                    if (checked &&
                                                        key == ManulHomeLauncher.SINGLE_KIOSK_ACTIVE &&
                                                        singleSelectedPackage.isNotBlank()
                                                    ) {
                                                        // Apply the app chosen in
                                                        // the single-app panel.
                                                        check(preferences.edit()
                                                            .putString(
                                                                ManulHomeLauncher.SINGLE_KIOSK_TARGET,
                                                                singleSelectedPackage,
                                                            )
                                                            .remove(ManulHomeLauncher.SINGLE_KIOSK_WEBSITE)
                                                            .commit()) {
                                                            "Could not save the selected kiosk app."
                                                        }
                                                    }
                                                    ManulHomeLauncher.setMode(context, preferences, key, checked)
                                                } catch (failure: SecurityException) {
                                                    error = strings.policyFailed(failure.localizedMessage.orEmpty())
                                                } catch (failure: IllegalStateException) {
                                                    error = strings.policyFailed(failure.localizedMessage.orEmpty())
                                                }
                                            }
                                        })
                                    }
                                    val label = when (key) {
                                        ManulHomeLauncher.CONSOLE_ENABLED -> if (hebrew) "בחירת משחקים/אפליקציות והגדרות קונסולה" else "Choose apps and console settings"
                                        ManulHomeLauncher.SINGLE_KIOSK_ACTIVE -> if (hebrew) "בחירת אפליקציה או כתובת אתר" else "Choose app or website"
                                        else -> if (hebrew) "בחירת אפליקציות, אתרים ורקע" else "Choose apps, websites and wallpaper"
                                    }
                                    OutlinedButton(onClick = {
                                        page = when (key) {
                                            ManulHomeLauncher.CONSOLE_ENABLED -> "settings"
                                            ManulHomeLauncher.SINGLE_KIOSK_ACTIVE -> "single"
                                            else -> "multi"
                                        }
                                    }, modifier = Modifier.fillMaxWidth()) { Text(label) }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (preferences.getBoolean(LEFT_EDGE_SHADE, false)) {
            Box(
                Modifier.align(Alignment.CenterStart).width(18.dp).fillMaxHeight()
                    .pointerInput(openControlShade) {
                        var dragAmount = 0f
                        detectHorizontalDragGestures(
                            onHorizontalDrag = { _, amount -> dragAmount += amount },
                            onDragEnd = {
                                if (dragAmount > 44f) openControlShade = true
                                dragAmount = 0f
                            },
                            onDragCancel = { dragAmount = 0f },
                        )
                    },
            )
        }
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(14.dp)
                .pointerInput(openControlShade) {
                    var dragAmount = 0f
                    detectVerticalDragGestures(
                        onVerticalDrag = { _, amount -> dragAmount += amount },
                        onDragEnd = {
                            if (dragAmount > 44f) openControlShade = true
                            dragAmount = 0f
                        },
                        onDragCancel = { dragAmount = 0f },
                    )
                },
        )
        if (openControlShade) {
            ControlShade(
                strings = strings,
                context = context,
                preferences = preferences,
                flashlightOn = flashlightOn,
                onToggleFlashlight = {
                    if (!flashlightOn &&
                        ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) !=
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        flashlightPermission.launch(android.Manifest.permission.CAMERA)
                    } else {
                        val enabled = !flashlightOn
                        flashlightOn = setFlashlight(context, enabled, strings)
                        if (flashlightOn != enabled) error = strings.flashlightUnavailable
                    }
                },
                onOpenSettings = onOpenSettings,
                onKioskSettings = { page = "settings"; openControlShade = false },
                kioskSettingsOnly = kioskSettingsOnly,
                onClose = { openControlShade = false },
                onWifi = { openControlShade = false; radioPanel = "wifi" },
                onBluetooth = { openControlShade = false; radioPanel = "bluetooth" },
            )
        }
        when (radioPanel) {
            "wifi" -> ManulWifiPopupDialog(preferences, hebrew) { radioPanel = null }
            "bluetooth" -> ManulBluetoothPopupDialog(hebrew) { radioPanel = null }
        }
        error?.let { message ->
            AlertDialog(
                onDismissRequest = { error = null },
                title = { Text(strings.errorTitle) },
                text = { Text(message) },
                confirmButton = { TextButton(onClick = { error = null }) { Text(strings.close) } },
            )
        }
        notice?.let { message ->
            AlertDialog(
                onDismissRequest = { notice = null },
                title = { Text(strings.noticeTitle) },
                text = { Text(message) },
                confirmButton = { TextButton(onClick = { notice = null }) { Text(strings.close) } },
            )
        }
    }
}

@Composable
internal fun ConsoleHud(
    strings: StageNineStrings,
    page: String,
    filter: Int,
    onFilter: (Int) -> Unit,
    onBack: () -> Unit,
    onQuickSettings: () -> Unit,
    onSearch: () -> Unit,
    onWifi: () -> Unit,
    onBluetooth: () -> Unit,
    consoleMode: Boolean = false,
    onSettings: (() -> Unit)? = null,
    onExit: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    var statusLabel by remember {
        val status = context.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = status?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = status?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val charging = status?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) in
            listOf(BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_STATUS_FULL)
        mutableStateOf(if (level < 0 || scale <= 0) "—" else "${level * 100 / scale}%${if (charging) " ⚡" else ""}")
    }
    var clock by remember { mutableStateOf(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())) }
    DisposableEffect(context) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_BATTERY_CHANGED) {
                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                    val charging = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1) in
                        listOf(BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_STATUS_FULL)
                    statusLabel = if (level < 0 || scale <= 0) "—" else "${level * 100 / scale}%${if (charging) " ⚡" else ""}"
                } else {
                    clock = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
                }
            }
        }
        val filter = android.content.IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    var wifiConnected by remember { mutableStateOf(false) }
    DisposableEffect(context) {
        val connectivityManager =
            context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val wifiRequest = android.net.NetworkRequest.Builder()
            .addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        fun hasWifiNetwork(): Boolean = connectivityManager.allNetworks.any { network ->
            connectivityManager.getNetworkCapabilities(network)
                ?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true
        }
        val callback = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) {
                wifiConnected = true
            }

            override fun onLost(network: android.net.Network) {
                wifiConnected = hasWifiNetwork()
            }
        }
        connectivityManager.registerNetworkCallback(
            wifiRequest,
            callback,
            android.os.Handler(context.mainLooper),
        )
        wifiConnected = hasWifiNetwork()
        onDispose { connectivityManager.unregisterNetworkCallback(callback) }
    }
    var gamepadConnected by remember {
        mutableStateOf(android.view.InputDevice.getDeviceIds().any { id ->
            android.view.InputDevice.getDevice(id)?.let { device ->
                device.supportsSource(android.view.InputDevice.SOURCE_GAMEPAD) ||
                    device.supportsSource(android.view.InputDevice.SOURCE_JOYSTICK)
            } ?: false
        })
    }
    var cellularConnected by remember { mutableStateOf(false) }
    DisposableEffect(context) {
        val connectivityManager =
            context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val cellularRequest = android.net.NetworkRequest.Builder()
            .addTransportType(android.net.NetworkCapabilities.TRANSPORT_CELLULAR)
            .build()
        fun hasCellularNetwork(): Boolean = connectivityManager.allNetworks.any { network ->
            connectivityManager.getNetworkCapabilities(network)
                ?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) == true
        }
        val callback = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) {
                cellularConnected = true
            }

            override fun onLost(network: android.net.Network) {
                cellularConnected = hasCellularNetwork()
            }
        }
        connectivityManager.registerNetworkCallback(
            cellularRequest,
            callback,
            android.os.Handler(context.mainLooper),
        )
        cellularConnected = hasCellularNetwork()
        onDispose { connectivityManager.unregisterNetworkCallback(callback) }
    }
    var hasPhoneStatePermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_PHONE_STATE) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var cellularSignalLevel by remember { mutableIntStateOf(-1) }
    val phoneStatePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasPhoneStatePermission = granted
        if (!granted) {
            android.widget.Toast.makeText(context, strings.signalPermissionDenied, android.widget.Toast.LENGTH_LONG).show()
        }
    }
    LaunchedEffect(Unit) {
        if (!hasPhoneStatePermission) {
            phoneStatePermissionLauncher.launch(android.Manifest.permission.READ_PHONE_STATE)
        }
    }
    DisposableEffect(context, hasPhoneStatePermission) {
        if (hasPhoneStatePermission) {
            val telephonyManager =
                context.getSystemService(Context.TELEPHONY_SERVICE) as android.telephony.TelephonyManager
            val listener = object : android.telephony.PhoneStateListener() {
                override fun onSignalStrengthsChanged(signalStrength: android.telephony.SignalStrength) {
                    cellularSignalLevel = signalStrength.level
                }
            }
            try {
                telephonyManager.listen(listener, android.telephony.PhoneStateListener.LISTEN_SIGNAL_STRENGTHS)
                onDispose { telephonyManager.listen(listener, android.telephony.PhoneStateListener.LISTEN_NONE) }
            } catch (security: SecurityException) {
                hasPhoneStatePermission = false
                onDispose { }
            }
        } else {
            cellularSignalLevel = -1
            onDispose { }
        }
    }
    DisposableEffect(context) {
        val inputManager = context.getSystemService(Context.INPUT_SERVICE) as android.hardware.input.InputManager
        fun refreshGamepadState() {
            gamepadConnected = android.view.InputDevice.getDeviceIds().any { id ->
                android.view.InputDevice.getDevice(id)?.let { device ->
                    device.supportsSource(android.view.InputDevice.SOURCE_GAMEPAD) ||
                        device.supportsSource(android.view.InputDevice.SOURCE_JOYSTICK)
                } ?: false
            }
        }
        val listener = object : android.hardware.input.InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) = refreshGamepadState()
            override fun onInputDeviceRemoved(deviceId: Int) = refreshGamepadState()
            override fun onInputDeviceChanged(deviceId: Int) = refreshGamepadState()
        }
        inputManager.registerInputDeviceListener(listener, android.os.Handler(context.mainLooper))
        onDispose {
            inputManager.unregisterInputDeviceListener(listener)
        }
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).focusGroup(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(strings.branding, modifier = Modifier.padding(horizontal = 6.dp), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        if (consoleMode) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(clock, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(statusLabel, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(if (wifiConnected) "Wi-Fi ●" else "Wi-Fi ○", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    if (cellularConnected) {
                        if (cellularSignalLevel >= 0) "Cellular ${"▮".repeat((cellularSignalLevel + 1).coerceIn(1, 4))}" else "Cellular ●"
                    } else "Cellular ○",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val bluetoothOn = android.bluetooth.BluetoothAdapter.getDefaultAdapter()?.isEnabled == true
                Text(if (bluetoothOn) "Bluetooth ●" else "Bluetooth ○", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(if (gamepadConnected) "Controller ●" else "Controller ○", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = onSearch, modifier = Modifier.controllerActivation(onSearch).stageNineFocusRing().focusable()) {
                Text(strings.searchApps)
            }
            onSettings?.let { action ->
                TextButton(onClick = action, modifier = Modifier.controllerActivation(action).stageNineFocusRing().focusable()) {
                    Text(strings.deviceSettings)
                }
            }
            onExit?.let { action ->
                TextButton(onClick = action, modifier = Modifier.controllerActivation(action).stageNineFocusRing().focusable()) {
                    Text(strings.exitKiosk)
                }
            }
            if (page != "overview") {
                TextButton(onClick = onBack, modifier = Modifier.controllerActivation(onBack).stageNineFocusRing().focusable()) {
                    Text(strings.back)
                }
            }
        } else {
            listOf(strings.all, strings.games, if (strings.hebrew) "כלים" else "Tools").forEachIndexed { index, label ->
                TextButton(
                    onClick = { onFilter(index) },
                    modifier = Modifier.controllerActivation { onFilter(index) }.stageNineFocusRing().focusable(),
                ) {
                    Text(if (filter == index) "• $label" else label)
                }
            }
            TextButton(onClick = onSearch, modifier = Modifier.controllerActivation(onSearch).stageNineFocusRing().focusable()) {
                Text(strings.searchApps)
            }
            TextButton(
                onClick = { openSystemSettings(context, Intent(Settings.ACTION_SETTINGS), strings) },
                modifier = Modifier.controllerActivation {
                    openSystemSettings(context, Intent(Settings.ACTION_SETTINGS), strings)
                }.stageNineFocusRing().focusable(),
            ) { Text(strings.deviceSettings) }
            TextButton(
                onClick = { openSystemSettings(context, Intent(Settings.ACTION_SYNC_SETTINGS), strings) },
                modifier = Modifier.controllerActivation {
                    openSystemSettings(context, Intent(Settings.ACTION_SYNC_SETTINGS), strings)
                }.stageNineFocusRing().focusable(),
            ) { Text(strings.linkedAccount) }
            TextButton(onClick = onBluetooth, modifier = Modifier.controllerActivation(onBluetooth).stageNineFocusRing().focusable()) {
                Text(strings.bluetooth)
            }
            TextButton(onClick = onWifi, modifier = Modifier.controllerActivation(onWifi).stageNineFocusRing().focusable()) {
                Text(if (wifiConnected) "Wi-Fi ✓" else "Wi-Fi")
            }
            TextButton(onClick = onQuickSettings, modifier = Modifier.controllerActivation(onQuickSettings).stageNineFocusRing().focusable()) {
                Text("⚙")
            }
            if (page != "overview") {
                TextButton(onClick = onBack, modifier = Modifier.controllerActivation(onBack).stageNineFocusRing().focusable()) {
                    Text(strings.back)
                }
            }
        }
    }
}

@Composable
private fun BoxWithConstraintsForTiles(
    apps: List<LauncherApp>,
    selectedPackage: String,
    selectedWallpaper: Int,
    launchButtonCode: Int,
    pinnedApps: Set<String>,
    largeTiles: Boolean,
    usePlayStationGlyphs: Boolean,
    onLaunch: (LauncherApp) -> Unit,
    onPin: (LauncherApp) -> Unit,
    hebrew: Boolean,
    onEmpty: () -> Unit,
) {
    if (apps.isEmpty()) {
        LaunchedEffect(Unit) { onEmpty() }
        Text(if (hebrew) "לא נמצאו אפליקציות להצגה." else "No apps to show.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    LazyRow(
        modifier = Modifier.fillMaxWidth().heightIn(min = 260.dp, max = 560.dp).focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(apps, key = { it.packageName }) { app ->
            var focused by remember { mutableStateOf(false) }
            val bringIntoView = remember { BringIntoViewRequester() }
            val scope = rememberCoroutineScope()
            Card(
                modifier = Modifier
                    .width(if (largeTiles) 210.dp else 150.dp)
                    .fillParentMaxHeight()
                    .then(if (focused) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, ManulShapes.medium) else Modifier)
                    .clickable { onLaunch(app) }
                    .onFocusChanged {
                        focused = it.isFocused
                        if (it.isFocused) scope.launch { bringIntoView.bringIntoView() }
                    }
                    .bringIntoViewRequester(bringIntoView)
                    .onPreviewKeyEvent { event ->
                        if (event.nativeKeyEvent.action == KeyEvent.ACTION_DOWN &&
                            event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_BUTTON_Y
                        ) {
                            onPin(app)
                            true
                        } else if (event.nativeKeyEvent.action == KeyEvent.ACTION_DOWN &&
                            (event.nativeKeyEvent.keyCode == launchButtonCode ||
                                event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                                event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_ENTER)
                        ) {
                            onLaunch(app)
                            true
                        } else false
                    }
                    .focusable(),
                colors = CardDefaults.cardColors(containerColor = wallpaperColor(selectedWallpaper)),
                shape = ManulShapes.medium,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    Modifier.fillMaxSize().padding(12.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.fillMaxWidth().weight(1f).background(
                            MaterialTheme.colorScheme.surfaceVariant,
                            ManulShapes.extraSmall,
                        ),
                        contentAlignment = Alignment.Center,
                    ) {
                        LauncherAppIcon(app, Modifier.size(72.dp))
                    }
                    Text(
                        app.label,
                        modifier = Modifier.padding(top = 8.dp),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "${if (app.packageName in pinnedApps) "★" else "☆"} ${if (usePlayStationGlyphs) "Y" else "Y"}",
                        color = if (app.packageName == selectedPackage) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun LauncherAppAssignmentsPanel(
    apps: List<LauncherApp>,
    assignments: Map<String, String>,
    hebrew: Boolean,
    strings: StageNineStrings,
    onBack: () -> Unit,
    onAssign: (LauncherApp, String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedButton(onClick = onBack) { Text(strings.back) }
        Text(
            if (hebrew) "אפליקציות" else "Apps",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        Text(
            if (hebrew) "בחר לכל אפליקציה היכן היא תופיע בלאונצ׳ר: בתפריט הכול, בתפריט משחקים, או בכלום (מוסתרת משני התפריטים). ברירת המחדל היא הכול."
            else "Choose where each app appears in the launcher: the All menu, the Games menu, or None (hidden from both). Default is All.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(strings.searchApps) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        val sorted = apps
            .filter { query.isBlank() || it.label.contains(query, ignoreCase = true) }
            .sortedBy { it.label.lowercase(Locale.ROOT) }
        Text(
            if (hebrew) "כל האפליקציות (${sorted.size})" else "All apps (${sorted.size})",
            style = MaterialTheme.typography.titleSmall,
        )
        sorted.forEach { app ->
            val assignment = assignments[app.packageName] ?: "all"
            Column(
                Modifier.fillMaxWidth().padding(vertical = 5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LauncherAppIcon(app, Modifier.size(36.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        app.label,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    listOf(
                        "all" to if (hebrew) "הכול" else "All",
                        "games" to if (hebrew) "משחקים" else "Games",
                        "none" to if (hebrew) "כלום" else "None",
                    ).forEach { (value, label) ->
                        Button(
                            onClick = { onAssign(app, value) },
                            modifier = Modifier.weight(1f).heightIn(min = 36.dp).focusable(),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                horizontal = 4.dp, vertical = 4.dp,
                            ),
                            colors = if (assignment == value) ButtonDefaults.buttonColors()
                            else ButtonDefaults.outlinedButtonColors(),
                        ) { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConsoleLauncherLayout(
    modifier: Modifier = Modifier,
    apps: List<LauncherApp>,
    hebrew: Boolean = true,
    menu: Int = 0,
    onMenu: (Int) -> Unit = {},
    searchOpen: Boolean = false,
    searchQuery: String = "",
    onSearchQuery: (String) -> Unit = {},
    onToggleSearch: () -> Unit = {},
    onOpenLauncherSettings: () -> Unit = {},
    googleAccountEmail: String = "",
    onConnectGoogleAccount: () -> Unit = {},
    selectedPackage: String,
    selectedWallpaper: Int,
    launchButtonCode: Int,
    largeTiles: Boolean,
    usePlayStationGlyphs: Boolean,
    onLaunch: (LauncherApp) -> Unit,
    onPin: (LauncherApp) -> Unit,
    strings: StageNineStrings,
) {
    // PS5 home: clean dark backdrop, one horizontal row of large rounded
    // tiles with the apps' real icons. Top bar (physical sides, like PS5):
    // left = the two menus "All" / "Games"; right, from the edge inward =
    // Google account, launcher settings, app search, then the small clock.
    var focusedPackage by remember(selectedPackage) { mutableStateOf(selectedPackage) }
    val featured = apps.firstOrNull { it.packageName == focusedPackage }
        ?: apps.firstOrNull { it.packageName == selectedPackage }
        ?: apps.firstOrNull()
    var clock by remember {
        mutableStateOf(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date()))
    }
    val clockContext = LocalContext.current
    DisposableEffect(clockContext) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                clock = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
            }
        }
        val clockFilter = android.content.IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(
            clockContext, receiver, clockFilter, ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { clockContext.unregisterReceiver(receiver) }
    }
    Box(
        modifier.fillMaxSize().background(
            Brush.verticalGradient(
                listOf(ManulPalette.primaryContainer, ManulPalette.navy, ManulPalette.navyDeep),
            ),
        ),
    ) {
        // Top bar. Forced LTR so the physical sides stay as specified in
        // Hebrew too: menus on the left, Google/settings/search on the right.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .padding(horizontal = 28.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Left: the two menus.
                listOf(
                    0 to if (hebrew) "הכול" else "All",
                    1 to if (hebrew) "משחקים" else "Games",
                ).forEach { (value, label) ->
                    Text(
                        label,
                        color = if (menu == value) ManulPalette.text
                        else ManulPalette.text.copy(alpha = 0.45f),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (menu == value) FontWeight.SemiBold
                        else FontWeight.Light,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (menu == value) ManulPalette.text.copy(alpha = 0.16f)
                                else Color.Transparent,
                            )
                            .clickable { onMenu(value) }
                            .focusable()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Spacer(Modifier.weight(1f))
                // Right, from the edge inward: Google, settings, search.
                Text(
                    clock,
                    color = ManulPalette.text.copy(alpha = 0.75f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Light,
                )
                Spacer(Modifier.width(18.dp))
                Icon(
                    Icons.Default.Search,
                    contentDescription = if (hebrew) "חיפוש אפליקציות" else "Search apps",
                    tint = if (searchOpen) ManulPalette.text else ManulPalette.text.copy(alpha = 0.75f),
                    modifier = Modifier.size(26.dp)
                        .clip(CircleShape).clickable { onToggleSearch() }.focusable(),
                )
                Spacer(Modifier.width(18.dp))
                Icon(
                    Icons.Default.Settings,
                    contentDescription = if (hebrew) "הגדרות הלאונצ׳ר" else "Launcher settings",
                    tint = ManulPalette.text.copy(alpha = 0.75f),
                    modifier = Modifier.size(26.dp)
                        .clip(CircleShape).clickable { onOpenLauncherSettings() }.focusable(),
                )
                Spacer(Modifier.width(18.dp))
                // Google account, same connection as the Updates Center:
                // avatar initial when connected, "G" to connect otherwise.
                Box(
                    Modifier.size(34.dp).clip(CircleShape)
                        .background(
                            if (googleAccountEmail.isNotBlank()) ManulPalette.steelLight
                            else ManulPalette.text.copy(alpha = 0.16f),
                        )
                        .clickable { onConnectGoogleAccount() }.focusable(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        googleAccountEmail.firstOrNull()?.uppercase() ?: "G",
                        color = ManulPalette.text,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            if (searchOpen) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onSearchQuery,
                    label = { Text(if (hebrew) "חיפוש אפליקציות" else "Search apps") },
                    singleLine = true,
                    modifier = Modifier.align(Alignment.TopCenter)
                        .padding(top = 72.dp, start = 40.dp, end = 40.dp)
                        .fillMaxWidth(),
                )
            }
        }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 40.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                featured?.label ?: strings.noApps,
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Light,
                color = ManulPalette.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(30.dp))
            if (apps.isEmpty()) {
                Text(strings.noApps, color = ManulPalette.secondary)
            } else {
                LazyRow(
                    Modifier.fillMaxWidth().focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items(apps, key = { it.packageName }) { app ->
                        var focused by remember { mutableStateOf(false) }
                        val bringIntoView = remember { BringIntoViewRequester() }
                        val scope = rememberCoroutineScope()
                        val tile = if (largeTiles) 136.dp else 104.dp
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                Modifier.size(tile)
                                    .graphicsLayer {
                                        val scale = if (focused) 1.14f else 1f
                                        scaleX = scale; scaleY = scale
                                        alpha = if (focused) 1f else 0.72f
                                        shadowElevation = if (focused) 24f else 0f
                                        shape = ManulShapes.large
                                        clip = true
                                    }
                                    .clip(ManulShapes.large)
                                    .then(
                                        if (focused) {
                                            Modifier.border(2.dp, ManulPalette.text, ManulShapes.large)
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .clickable { onLaunch(app) }
                                    .onFocusChanged {
                                        focused = it.isFocused
                                        if (it.isFocused) {
                                            focusedPackage = app.packageName
                                            scope.launch { bringIntoView.bringIntoView() }
                                        }
                                    }
                                    .bringIntoViewRequester(bringIntoView)
                                    .onPreviewKeyEvent { event ->
                                        if (event.nativeKeyEvent.action == KeyEvent.ACTION_DOWN &&
                                            event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_BUTTON_Y
                                        ) { onPin(app); true }
                                        else if (event.nativeKeyEvent.action == KeyEvent.ACTION_DOWN &&
                                            event.nativeKeyEvent.keyCode in listOf(
                                                launchButtonCode, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                                            )
                                        ) { onLaunch(app); true } else false
                                    }
                                    .focusable(),
                            ) {
                                // The app's real icon, full-bleed: no padding,
                                // no coloured box behind it, no letter glyph.
                                LauncherAppIcon(app, Modifier.fillMaxSize())
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(
                                if (focused) app.label else "",
                                color = ManulPalette.text,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.width(tile + 28.dp).height(20.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }
}

// Real, high-resolution app icons, rendered full-bleed. Adaptive icons are
// drawn from their background+foreground layers scaled past the safe zone so
// the artwork fills the whole tile (like PS5 game tiles) instead of sitting
// small inside an ugly system mask shape. Results are cached per package.
private val launcherIconBitmapCache =
    java.util.Collections.synchronizedMap(
        object : java.util.LinkedHashMap<String, android.graphics.Bitmap>(96, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, android.graphics.Bitmap>,
            ): Boolean = size > 96
        },
    )

private fun loadRealAppIcon(context: Context, packageName: String): android.graphics.Bitmap? {
    launcherIconBitmapCache[packageName]?.let { return it }
    val sizePx = 288
    val drawable = runCatching {
        val pm = context.packageManager
        // Prefer the launcher activity's own icon (aliases included), then the
        // application icon. Both are the app's real artwork, not a placeholder.
        val probe = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setPackage(packageName)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(probe, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION") pm.queryIntentActivities(probe, 0)
        }
        resolved.firstOrNull()?.loadIcon(pm) ?: pm.getApplicationIcon(packageName)
    }.getOrNull() ?: return null
    val bitmap = runCatching {
        val result = android.graphics.Bitmap.createBitmap(
            sizePx, sizePx, android.graphics.Bitmap.Config.ARGB_8888,
        )
        val canvas = android.graphics.Canvas(result)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            drawable is android.graphics.drawable.AdaptiveIconDrawable
        ) {
            // Adaptive layers live on a 108dp canvas with a 72dp safe zone.
            // Scaling by 108/72 and centring crops the mask margins away so
            // the icon fills the tile edge to edge.
            val inset = (sizePx * (1f - 108f / 72f) / 2f).toInt()
            listOfNotNull(drawable.background, drawable.foreground).forEach { layer ->
                layer.setBounds(inset, inset, sizePx - inset, sizePx - inset)
                layer.draw(canvas)
            }
        } else {
            drawable.setBounds(0, 0, sizePx, sizePx)
            drawable.draw(canvas)
        }
        result
    }.getOrNull() ?: return null
    launcherIconBitmapCache[packageName] = bitmap
    return bitmap
}

@Composable
internal fun LauncherAppIcon(app: LauncherApp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val icon by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(
        initialValue = launcherIconBitmapCache[app.packageName],
        context, app.packageName,
    ) {
        if (value == null) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                loadRealAppIcon(context, app.packageName)
            }
        }
    }
    if (icon == null) {
        // Only while loading / if the app truly has no icon: a quiet navy
        // tile, no big letter glyph.
        Box(modifier.clip(RoundedCornerShape(percent = 24)).background(ManulPalette.primaryContainer))
    } else {
        androidx.compose.foundation.Image(
            bitmap = icon!!.asImageBitmap(),
            contentDescription = app.label,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = modifier.clip(RoundedCornerShape(percent = 24)),
        )
    }
}

@Composable
private fun SingleKioskPanel(
    apps: List<LauncherApp>,
    selectedPackage: String,
    onSelectApp: (String) -> Unit,
    websiteUrl: String,
    onWebsiteUrl: (String) -> Unit,
    onStartWebsite: () -> Unit,
    onStartApp: () -> Unit,
    onEndLockTask: () -> Unit,
    strings: StageNineStrings,
) {
    var appSearch by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(strings.singleKiosk, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(strings.kioskDisclosure, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(strings.selectedApp(apps.firstOrNull { it.packageName == selectedPackage }?.label ?: strings.none))
        OutlinedTextField(
            value = appSearch,
            onValueChange = { appSearch = it },
            label = { Text(strings.searchApps) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(apps.filter {
                it.label.contains(appSearch, true) || it.packageName.contains(appSearch, true)
            }, key = { it.packageName }) { app ->
                OutlinedButton(
                    onClick = { onSelectApp(app.packageName) },
                    modifier = Modifier.controllerActivation { onSelectApp(app.packageName) }.stageNineFocusRing().focusable(),
                ) {
                    LauncherAppIcon(app, Modifier.size(28.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (app.packageName == selectedPackage) "✓ ${app.label}" else app.label,
                        maxLines = 1,
                    )
                }
            }
        }
        Button(onClick = onStartApp, modifier = Modifier.controllerActivation(onStartApp).stageNineFocusRing().focusable()) {
            Text(strings.startKiosk)
        }
        OutlinedButton(
            onClick = onEndLockTask,
            modifier = Modifier.controllerActivation(onEndLockTask).stageNineFocusRing().focusable(),
        ) { Text(strings.stopKiosk) }
        OutlinedTextField(
            value = websiteUrl,
            onValueChange = onWebsiteUrl,
            modifier = Modifier.fillMaxWidth().stageNineFocusRing().focusable(),
            label = { Text(strings.lockedUrl) },
            singleLine = true,
        )
        Text(strings.webTileDisclosure, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(
            onClick = onStartWebsite,
            modifier = Modifier.controllerActivation(onStartWebsite).stageNineFocusRing().focusable(),
        ) { Text(strings.openLockedSite) }
    }
}

@Composable
private fun MultiKioskPanel(
    preferences: SharedPreferences,
    apps: List<LauncherApp>,
    selectedApps: Set<String>,
    checkboxMode: Boolean,
    grid: Boolean,
    onGrid: (Boolean) -> Unit,
    columns: Int,
    onColumns: (Int) -> Unit,
    onSelectedApps: (Set<String>) -> Unit,
    folders: Map<String, Set<String>>,
    newFolder: String,
    onNewFolder: (String) -> Unit,
    onFolders: (Map<String, Set<String>>) -> Unit,
    webTiles: Set<String>,
    onWebTiles: (Set<String>) -> Unit,
    newSite: String,
    onNewSite: (String) -> Unit,
    torahPortion: String?,
    onAddSite: () -> Unit,
    onOpenWebsite: (String) -> Unit,
    onOpenKiosk: () -> Unit,
    hebrew: Boolean,
    strings: StageNineStrings,
) {
    val context = LocalContext.current
    var appSearch by remember { mutableStateOf("") }
    var selectedWallpaper by remember(preferences) {
        mutableIntStateOf(
            if (preferences.getString("stage9_custom_wallpaper_uri", null).isNullOrBlank()) {
                preferences.getInt("stage9_wallpaper", 0).coerceIn(0, 7)
            } else {
                -1
            },
        )
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                selectedWallpaper = -1
                preferences.edit().putString("stage9_custom_wallpaper_uri", uri.toString()).apply()
            } catch (security: SecurityException) {
                android.widget.Toast.makeText(context, strings.imagePermissionFailure, android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(strings.multiKiosk, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(
            "${DateFormat.getDateInstance(DateFormat.FULL, if (hebrew) Locale.forLanguageTag("he-IL") else Locale.getDefault()).format(Date())} · " +
                DateFormat.getDateInstance(DateFormat.LONG, Locale.forLanguageTag("he-IL-u-ca-hebrew")).format(Date()),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(torahPortion?.let { strings.parsha(it) } ?: strings.noParsha, color = MaterialTheme.colorScheme.onSurfaceVariant)
        KioskToggle(
            preferences, checkboxMode, true,
            "stage9_minimal_hide_app_names",
            if (hebrew) "הסתר שמות אפליקציות" else "Hide app names",
            if (hebrew) "הצג סמלים בלבד במסך הבית." else "Show app icons without labels.",
            default = false,
        )
        KioskToggle(
            preferences, checkboxMode, true,
            "stage9_minimal_show_clock",
            if (hebrew) "הצג שעון" else "Show clock",
            if (hebrew) "הצגת השעה בחלק העליון." else "Show the clock at the top.",
            default = true,
        )
        KioskToggle(
            preferences, checkboxMode, true,
            "stage9_minimal_show_date",
            if (hebrew) "הצג תאריך" else "Show date",
            if (hebrew) "הצגת תאריך עברי ולועזי." else "Show Hebrew and Gregorian dates.",
            default = true,
        )
        KioskToggle(
            preferences, checkboxMode, true,
            "stage9_minimal_show_battery",
            if (hebrew) "הצג אחוזי סוללה" else "Show battery percentage",
            if (hebrew) "הצגת מצב הסוללה בכותרת." else "Show battery status in the header.",
            default = true,
        )
        KioskToggle(
            preferences, checkboxMode, true,
            "stage9_minimal_amoled_black",
            if (hebrew) "רקע שחור מוחלט (AMOLED)" else "Pure black AMOLED background",
            if (hebrew) "מחליף את הטפט ברקע שחור." else "Replaces the wallpaper with pure black.",
            default = false,
        )
        KioskToggle(
            preferences, checkboxMode, true,
            "stage9_minimal_dim_overlay",
            if (hebrew) "הכהיית טפט עדינה" else "Dim wallpaper overlay",
            if (hebrew) "מכהה תמונות רקע לשיפור הקריאות." else "Dims scenic wallpapers for readability.",
            default = true,
        )
        Text(if (hebrew) "טפטים מובנים" else "Built-in wallpapers", style = MaterialTheme.typography.titleMedium)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items((0..7).toList()) { index ->
                Column(
                    Modifier.width(116.dp).clickable {
                        selectedWallpaper = index
                        preferences.edit().putInt("stage9_wallpaper", index).remove("stage9_custom_wallpaper_uri").apply()
                    }.stageNineFocusRing().focusable(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.fillMaxWidth().height(68.dp).clip(ManulShapes.extraSmall)
                        .border(if (selectedWallpaper == index) 3.dp else 1.dp,
                            if (selectedWallpaper == index) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                            ManulShapes.extraSmall)) {
                        ScenicWallpaper(index, Modifier.fillMaxSize())
                    }
                    Text(wallpaperName(index, hebrew), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        OutlinedButton(
            onClick = { imagePicker.launch(arrayOf("image/*")) },
            modifier = Modifier.fillMaxWidth().stageNineFocusRing().focusable(),
        ) { Text(if (hebrew) "בחר תמונה מהמכשיר" else "Choose image from device") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { onGrid(true) },
                modifier = Modifier.controllerActivation { onGrid(true) }.stageNineFocusRing().focusable(),
            ) { Text(strings.grid) }
            OutlinedButton(
                onClick = { onGrid(false) },
                modifier = Modifier.controllerActivation { onGrid(false) }.stageNineFocusRing().focusable(),
            ) { Text(strings.list) }
            if (grid) {
                OutlinedButton(
                    onClick = { onColumns(columns - 1) },
                    modifier = Modifier.controllerActivation { onColumns(columns - 1) }.stageNineFocusRing().focusable(),
                ) { Text("−") }
                Text("$columns")
                OutlinedButton(
                    onClick = { onColumns(columns + 1) },
                    modifier = Modifier.controllerActivation { onColumns(columns + 1) }.stageNineFocusRing().focusable(),
                ) { Text("+") }
            }
        }
        Text(strings.approvedApps)
        OutlinedTextField(
            value = appSearch,
            onValueChange = { appSearch = it },
            label = { Text(strings.searchApps) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        val matchingApps = apps.filter {
            it.label.contains(appSearch, true) || it.packageName.contains(appSearch, true)
        }
        val appRows = if (grid) matchingApps.chunked(columns) else matchingApps.map { listOf(it) }
        appRows.forEach { rowApps ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowApps.forEach { app ->
                    MultiAppChoice(
                        app = app,
                        checked = app.packageName in selectedApps,
                        checkboxMode = checkboxMode,
                        modifier = Modifier.weight(1f),
                        onCheckedChange = { checked ->
                            onSelectedApps(
                                if (checked) selectedApps + app.packageName
                                else selectedApps - app.packageName,
                            )
                        },
                    )
                }
                repeat((if (grid) columns else 1) - rowApps.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Text(strings.folders, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                newFolder,
                onNewFolder,
                modifier = Modifier.weight(1f).stageNineFocusRing().focusable(),
                label = { Text(strings.folderName) },
                singleLine = true,
            )
            Button(
                onClick = {
                    val name = newFolder.trim()
                    if (name.isNotEmpty() && name !in folders) {
                        onFolders(folders + (name to emptySet()))
                        onNewFolder("")
                    }
                },
                enabled = newFolder.isNotBlank() && newFolder.trim() !in folders,
                modifier = Modifier.align(Alignment.CenterVertically)
                    .controllerActivation {
                        val name = newFolder.trim()
                        if (name.isNotEmpty() && name !in folders) {
                            onFolders(folders + (name to emptySet()))
                            onNewFolder("")
                        }
                    }.stageNineFocusRing().focusable(),
            ) { Text(strings.createFolder) }
        }
        folders.toSortedMap().forEach { (folderName, members) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(folderName, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                TextButton(
                    onClick = { onFolders(folders - folderName) },
                    modifier = Modifier.controllerActivation { onFolders(folders - folderName) }.stageNineFocusRing().focusable(),
                ) { Text(strings.remove) }
            }
            apps.filter { it.packageName in selectedApps }.forEach { app ->
                val checked = app.packageName in members
                MultiAppChoice(
                    app = app,
                    checked = checked,
                    checkboxMode = checkboxMode,
                    modifier = Modifier.fillMaxWidth(),
                    onCheckedChange = { enabled ->
                        val updatedMembers = if (enabled) members + app.packageName else members - app.packageName
                        onFolders(folders + (folderName to updatedMembers))
                    },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                newSite,
                onNewSite,
                modifier = Modifier.weight(1f).stageNineFocusRing().focusable(),
                label = { Text(strings.website) },
                singleLine = true,
            )
            Button(
                onClick = onAddSite,
                modifier = Modifier.align(Alignment.CenterVertically)
                    .controllerActivation(onAddSite).stageNineFocusRing().focusable(),
            ) {
                Text(strings.addSite)
            }
        }
        webTiles.sorted().forEach { url ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { onOpenWebsite(url) },
                    modifier = Modifier.weight(1f).stageNineFocusRing().focusable(),
                ) { Text(url, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                TextButton(
                    onClick = { onWebTiles(webTiles - url) },
                    modifier = Modifier.controllerActivation { onWebTiles(webTiles - url) }.stageNineFocusRing().focusable(),
                ) {
                    Text(strings.remove)
                }
            }
        }
        Button(
            onClick = onOpenKiosk,
            modifier = Modifier.controllerActivation(onOpenKiosk).stageNineFocusRing().focusable(),
        ) {
            Text(strings.openMultiKiosk)
        }
    }
}

@Composable
private fun MultiAppChoice(
    app: LauncherApp,
    checked: Boolean,
    checkboxMode: Boolean,
    modifier: Modifier,
    onCheckedChange: (Boolean) -> Unit,
) {
    Column(
        modifier.fillMaxWidth().clickable { onCheckedChange(!checked) }
            .controllerActivation { onCheckedChange(!checked) }.stageNineFocusRing().focusable().padding(vertical = 3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LauncherAppIcon(app, Modifier.size(32.dp))
            if (checkboxMode) {
                Checkbox(
                    checked,
                    onCheckedChange,
                    modifier = Modifier.controllerActivation { onCheckedChange(!checked) }.stageNineFocusRing().focusable(),
                )
            } else {
                Switch(
                    checked,
                    onCheckedChange,
                    modifier = Modifier.controllerActivation { onCheckedChange(!checked) }.stageNineFocusRing().focusable(),
                    colors = manulSwitchColors(),
                )
            }
        }
        Text(app.label, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun KioskSettingsPanel(
    preferences: SharedPreferences,
    hebrew: Boolean,
    checkboxMode: Boolean,
    controlsOnRight: Boolean,
    devicePolicyManager: DevicePolicyManager,
    adminComponent: android.content.ComponentName,
    context: Context,
    consoleEnabled: Boolean,
    onEditHomeApps: () -> Unit,
    onOpenAppAssignments: () -> Unit = {},
    onConsoleEnabled: (Boolean) -> Unit,
    selectedWallpaper: Int,
    onWallpaper: (Int) -> Unit,
    customWallpaperUri: String?,
    onCustomWallpaper: (String) -> Unit,
    strings: StageNineStrings,
    onFeatureChanged: () -> Unit,
    onError: (String) -> Unit,
    showExit: Boolean = true,
) {
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
                onCustomWallpaper(uri.toString())
            } catch (security: SecurityException) {
                onError(strings.imagePermissionFailure)
            }
        }
    }
    var allowPower by remember { mutableStateOf(preferences.getBoolean(ALLOW_POWER_OFF, false)) }
    var statusDisabled by remember { mutableStateOf(preferences.getBoolean(STATUS_BAR_DISABLED, false)) }
    val audio = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
    val maxVolume = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    var volume by remember {
        mutableFloatStateOf(audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) * 100f / maxVolume)
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedButton(onClick = onEditHomeApps, modifier = Modifier.fillMaxWidth()) {
            Text(if (hebrew) "עריכת מסך הבית ואפליקציות מאושרות" else "Edit Home screen & approved apps")
        }
        // "Apps" entry: opens the full app list where each app is assigned
        // to All / Games / None. The list itself is not shown here.
        OutlinedButton(onClick = onOpenAppAssignments, modifier = Modifier.fillMaxWidth()) {
            Text(if (hebrew) "אפליקציות" else "Apps")
        }
        Text(
            if (hebrew) "סידור האפליקציות בתפריטי הלאונצ׳ר: הכול, משחקים או כלום."
            else "Arrange apps in the launcher menus: All, Games, or None.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
        Text(strings.kioskSettings, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (showExit) ExitKioskButton(context, preferences, hebrew)
        KioskToggle(
            preferences,
            checkboxMode,
            controlsOnRight,
            AUTO_CONSOLE_ENABLED,
            strings.autoConsole,
            strings.autoConsoleDetail,
            default = false,
            onChanged = onFeatureChanged,
        )
        KioskToggle(
            preferences,
            checkboxMode,
            controlsOnRight,
            AUTO_RELAUNCH_KIOSK,
            strings.autoRelaunch,
            strings.autoRelaunchDetail,
            default = false,
            onChanged = onFeatureChanged,
        )
        KioskToggle(
            preferences,
            checkboxMode,
            controlsOnRight,
            ISRAEL_CALENDAR,
            strings.israelCalendar,
            strings.israelCalendarDetail,
            default = Locale.getDefault().country.equals("IL", ignoreCase = true),
            onChanged = onFeatureChanged,
        )
        // Floating-menu icons: chosen here, before entering console/kiosk
        // mode. Only icons switched ON are added automatically to the
        // floating menu inside the mode; anything left off never appears.
        var showFloatingIcons by remember { mutableStateOf(false) }
        var floatingIconsRevision by remember { mutableIntStateOf(0) }
        val enabledFloatingCount = remember(floatingIconsRevision) {
            enabledKioskFloatingIcons(preferences).size
        }
        Text(strings.quickTileVisibility, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            if (hebrew) {
                "רק אייקון שהופעל כאן ייכנס אוטומטית לתפריט הצף בתוך מצב קונסולה/קיוסק. מה שלא הופעל לא יופיע."
            } else {
                "Only icons switched on here are added automatically to the floating menu inside console/kiosk mode. Anything left off never appears."
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedButton(
            onClick = { showFloatingIcons = true },
            modifier = Modifier.fillMaxWidth().controllerActivation { showFloatingIcons = true }
                .stageNineFocusRing().focusable(),
        ) {
            Text(
                if (hebrew) "הוספת אייקונים לתפריט הצף ($enabledFloatingCount פעילים)"
                else "Add icons to the floating menu ($enabledFloatingCount on)",
            )
        }
        if (showFloatingIcons) {
            AlertDialog(
                onDismissRequest = { showFloatingIcons = false },
                title = { Text(if (hebrew) "אייקונים בתפריט הצף" else "Floating-menu icons") },
                text = {
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 520.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            if (hebrew) "הפעילו רק את מה שיופיע בתפריט הצף בתוך המצב."
                            else "Switch on only what should appear in the floating menu inside the mode.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        kioskFloatingIcons.forEach { item ->
                            KioskToggle(
                                preferences,
                                checkboxMode,
                                controlsOnRight,
                                "stage9_qs_tile_${item.key}",
                                if (hebrew) item.titleHe else item.titleEn,
                                strings.quickTileVisibilityDetail,
                                default = false,
                                onChanged = { floatingIconsRevision++; onFeatureChanged() },
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showFloatingIcons = false }) {
                        Text(if (hebrew) "סיום" else "Done")
                    }
                },
            )
        }
        var globalLandscape by remember {
            mutableStateOf(preferences.getBoolean(GLOBAL_LANDSCAPE, false))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text(strings.globalLandscape, fontWeight = FontWeight.SemiBold)
                Text(strings.globalLandscapeDetail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StageNineToggleControl(globalLandscape, checkboxMode) { enabled ->
                if (enabled && !Settings.System.canWrite(context)) {
                    openSystemSettings(
                        context,
                        Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}")),
                        strings,
                    )
                    onError(strings.brightnessPermission)
                } else {
                    globalLandscape = enabled
                    preferences.edit().putBoolean(GLOBAL_LANDSCAPE, enabled).apply()
                    onFeatureChanged()
                }
            }
        }
        KioskToggle(
            preferences,
            checkboxMode,
            controlsOnRight,
            TV_TILES,
            strings.largeTvTiles,
            strings.largeTvTilesDetail,
            default = false,
            onChanged = onFeatureChanged,
        )
        KioskToggle(
            preferences,
            checkboxMode,
            controlsOnRight,
            "stage9_android_tv_mode",
            strings.androidTvMode,
            strings.androidTvModeDetail,
            default = false,
            onChanged = onFeatureChanged,
        )
        KioskToggle(
            preferences,
            checkboxMode,
            controlsOnRight,
            NOTCH_SPACER,
            strings.notchSpacer,
            strings.notchSpacerDetail,
            default = false,
            onChanged = onFeatureChanged,
        )
        KioskToggle(
            preferences,
            checkboxMode,
            controlsOnRight,
            LEFT_EDGE_SHADE,
            strings.leftEdge,
            strings.leftEdgeDetail,
            default = false,
            onChanged = onFeatureChanged,
        )
        KioskToggle(
            preferences,
            checkboxMode,
            controlsOnRight,
            TRIPLE_TAP_SHADE,
            strings.tripleTap,
            strings.tripleTapDetail,
            default = false,
            onChanged = onFeatureChanged,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(strings.consoleEnabled, Modifier.weight(1f))
            StageNineToggleControl(consoleEnabled, checkboxMode, onConsoleEnabled)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(strings.buttonGlyphs, Modifier.weight(1f))
            TextButton(
                onClick = {
                    preferences.edit().putBoolean(SYMBOL_STYLE, false).apply()
                    onFeatureChanged()
                },
                modifier = Modifier.controllerActivation {
                    preferences.edit().putBoolean(SYMBOL_STYLE, false).apply()
                    onFeatureChanged()
                }.stageNineFocusRing().focusable(),
            ) { Text("A/B/X/Y") }
            TextButton(
                onClick = {
                    preferences.edit().putBoolean(SYMBOL_STYLE, true).apply()
                    onFeatureChanged()
                },
                modifier = Modifier.controllerActivation {
                    preferences.edit().putBoolean(SYMBOL_STYLE, true).apply()
                    onFeatureChanged()
                }.stageNineFocusRing().focusable(),
            ) { Text("✕/○/□/△") }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(strings.launchButton, Modifier.weight(1f))
            val launchButton = preferences.getInt(CONSOLE_LAUNCH_BUTTON, KeyEvent.KEYCODE_BUTTON_A)
            listOf(
                KeyEvent.KEYCODE_BUTTON_A to "A",
                KeyEvent.KEYCODE_BUTTON_X to "X",
            ).forEach { (keyCode, label) ->
                TextButton(
                    onClick = {
                        preferences.edit().putInt(CONSOLE_LAUNCH_BUTTON, keyCode).apply()
                        onFeatureChanged()
                    },
                    modifier = Modifier.controllerActivation {
                        preferences.edit().putInt(CONSOLE_LAUNCH_BUTTON, keyCode).apply()
                        onFeatureChanged()
                    }.stageNineFocusRing().focusable(),
                ) { Text(if (launchButton == keyCode) "✓ $label" else label) }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text(strings.disableSystemShade, fontWeight = FontWeight.SemiBold)
                Text(strings.systemShadeDisclosure, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StageNineToggleControl(statusDisabled, checkboxMode, { enabled ->
                if (!devicePolicyManager.isDeviceOwnerApp(context.packageName)) {
                    onError(strings.ownerRequired)
                } else {
                    try {
                        val applied = devicePolicyManager.setStatusBarDisabled(
                            adminComponent, statusBarDisabled(preferences, STATUS_BAR_DISABLED, enabled),
                        )
                        if (applied) {
                            statusDisabled = enabled
                            preferences.edit().putBoolean(STATUS_BAR_DISABLED, enabled).apply()
                        }
                        if (!applied) onError(strings.policyNotApplied)
                    } catch (security: SecurityException) {
                        onError(strings.policyFailed(security.localizedMessage.orEmpty()))
                    } catch (failure: IllegalStateException) {
                        onError(strings.policyFailed(failure.localizedMessage.orEmpty()))
                    }
                }
            })
        }
        Text(strings.consoleControlsDisclosure, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(strings.volume)
        Slider(
            value = volume,
            onValueChange = {
                volume = it
                audio.setStreamVolume(
                    android.media.AudioManager.STREAM_MUSIC,
                    (it * maxVolume / 100f).toInt().coerceIn(0, maxVolume),
                    0,
                )
            },
            valueRange = 0f..100f,
            modifier = Modifier.stageNineFocusRing().focusable(),
        )
        Text(strings.wallpaperLabel)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items((0..4).toList()) { index ->
                Box(
                    Modifier.size(112.dp, 72.dp).clip(ManulShapes.small)
                        .border(if (index == selectedWallpaper) 3.dp else 1.dp,
                            if (index == selectedWallpaper) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outlineVariant, ManulShapes.small)
                        .clickable { onWallpaper(index) }
                        .controllerActivation { onWallpaper(index) }
                        .stageNineFocusRing().focusable(),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    ScenicWallpaper(index, Modifier.fillMaxSize())
                    Text(
                        wallpaperName(index, hebrew),
                        color = ManulPalette.text,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        modifier = Modifier.fillMaxWidth().background(ManulPalette.background.copy(alpha = 0.67f)).padding(4.dp),
                    )
                }
            }
        }
        OutlinedButton(
            onClick = { imagePicker.launch(arrayOf("image/*")) },
            modifier = Modifier.controllerActivation { imagePicker.launch(arrayOf("image/*")) }.stageNineFocusRing().focusable(),
        ) { Text(strings.chooseWallpaper) }
        customWallpaperUri?.let { Text(strings.customWallpaperSelected, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun StageNineToggleControl(
    checked: Boolean,
    checkboxMode: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    if (checkboxMode) {
        Checkbox(
            checked,
            onCheckedChange,
            modifier = Modifier.controllerActivation { onCheckedChange(!checked) }.stageNineFocusRing().focusable(),
        )
    } else {
        Switch(
            checked,
            onCheckedChange,
            modifier = Modifier.controllerActivation { onCheckedChange(!checked) }.stageNineFocusRing().focusable(),
            colors = manulSwitchColors(),
        )
    }
}

@Composable
private fun KioskToggle(
    preferences: SharedPreferences,
    checkboxMode: Boolean,
    controlsOnRight: Boolean,
    key: String,
    title: String,
    detail: String,
    default: Boolean,
    onChanged: () -> Unit = {},
) {
    var checked by remember(key) { mutableStateOf(preferences.getBoolean(key, default)) }
    Row(
        Modifier.fillMaxWidth().clickable {
            checked = !checked
            preferences.edit().putBoolean(key, checked).apply()
            onChanged()
        }.stageNineFocusRing().focusable().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (controlsOnRight) {
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val onChange: (Boolean) -> Unit = {
                checked = it
                preferences.edit().putBoolean(key, it).apply()
                onChanged()
            }
        if (checkboxMode) {
            Checkbox(checked, onChange, modifier = Modifier.stageNineFocusRing().focusable())
        } else {
            Switch(checked, onChange, modifier = Modifier.stageNineFocusRing().focusable(), colors = manulSwitchColors())
        }
        if (!controlsOnRight) {
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ExitKioskButton(context: Context, preferences: SharedPreferences, hebrew: Boolean) {
    val exit = {
        try {
            ManulHomeLauncher.exitAll(context, preferences)
        } catch (failure: SecurityException) {
            android.widget.Toast.makeText(context, failure.localizedMessage ?: "Unable to exit kiosk.", android.widget.Toast.LENGTH_LONG).show()
        } catch (failure: IllegalStateException) {
            android.widget.Toast.makeText(context, failure.localizedMessage ?: "Unable to exit kiosk.", android.widget.Toast.LENGTH_LONG).show()
        } catch (failure: android.content.ActivityNotFoundException) {
            android.widget.Toast.makeText(context, failure.localizedMessage ?: "No Home app is available.", android.widget.Toast.LENGTH_LONG).show()
        }
    }
    Button(
        onClick = exit,
        modifier = Modifier.fillMaxWidth().controllerActivation(exit).stageNineFocusRing().focusable(),
    ) {
        Text(if (hebrew) "צא מקיוסק וחזור למסך הבית הרגיל" else "Exit kiosk and return to normal Home")
    }
}

@Composable
internal fun ControlShade(
    strings: StageNineStrings,
    context: Context,
    preferences: SharedPreferences,
    flashlightOn: Boolean,
    onToggleFlashlight: () -> Unit,
    onOpenSettings: () -> Unit,
    onKioskSettings: () -> Unit,
    kioskSettingsOnly: Boolean = false,
    onClose: () -> Unit,
    onWifi: () -> Unit,
    onBluetooth: () -> Unit,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val mediaComponent = remember(context) {
        ComponentName(context, ManulMediaNotificationListener::class.java)
    }
    var mediaAccess by remember(mediaComponent) {
        mutableStateOf(hasMediaListenerAccess(context, mediaComponent))
    }
    var mediaController by remember { mutableStateOf<MediaController?>(null) }
    var mediaRevision by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner, mediaComponent) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                mediaAccess = hasMediaListenerAccess(context, mediaComponent)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(context, mediaAccess, mediaComponent) {
        if (!mediaAccess) {
            mediaController = null
            onDispose { }
        } else {
            val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            var registered = false
            val listener = MediaSessionManager.OnActiveSessionsChangedListener { sessions ->
                mediaController = sessions
                    ?.firstOrNull {
                        val state = it.playbackState?.state
                        state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING
                    }
                    ?: sessions?.firstOrNull()
            }
            try {
                manager.addOnActiveSessionsChangedListener(listener, mediaComponent)
                registered = true
                mediaController = manager.getActiveSessions(mediaComponent).firstOrNull()
            } catch (security: SecurityException) {
                mediaAccess = false
                mediaController = null
            }
            onDispose {
                if (registered) manager.removeOnActiveSessionsChangedListener(listener)
            }
        }
    }
    DisposableEffect(mediaController) {
        val controller = mediaController
        val callback = object : MediaController.Callback() {
            override fun onMetadataChanged(metadata: MediaMetadata?) { mediaRevision++ }
            override fun onPlaybackStateChanged(state: PlaybackState?) { mediaRevision++ }
        }
        controller?.registerCallback(callback)
        onDispose { controller?.unregisterCallback(callback) }
    }
    val activeMediaTitle = remember(mediaController, mediaRevision) {
        mediaController?.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
    }
    val activeMediaArtist = remember(mediaController, mediaRevision) {
        mediaController?.metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
    }

    val audio = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
    val maxVolume = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    var volume by remember {
        mutableFloatStateOf(audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) * 100f / maxVolume)
    }
    var brightness by remember {
        mutableFloatStateOf(
            runCatching {
                Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) * 100f / 255f
            }.getOrDefault(50f),
        )
    }
    Box(
        Modifier.fillMaxSize().background(ManulPalette.background.copy(alpha = 0.80f)).clickable(onClick = onClose),
        contentAlignment = Alignment.TopCenter,
    ) {
        Card(
            Modifier.fillMaxWidth().heightIn(max = 680.dp).clickable(onClick = {}).padding(10.dp),
            shape = ManulShapes.medium,
            colors = manulCardColors(),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(strings.controlShade, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                if (!kioskSettingsOnly) {
                    ExitKioskButton(context, preferences, strings.hebrew)
                    Button(
                        onClick = onOpenSettings,
                        modifier = Modifier.fillMaxWidth().controllerActivation(onOpenSettings).stageNineFocusRing().focusable(),
                    ) {
                        Text(strings.manulSettings)
                    }
                }
                OutlinedButton(
                    onClick = onKioskSettings,
                    modifier = Modifier.fillMaxWidth().controllerActivation(onKioskSettings).stageNineFocusRing().focusable(),
                ) { Text(strings.kioskManagement) }

                if (kioskFloatingIconEnabled(preferences, "media")) {
                    Card(
                        Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(if (strings.hebrew) "נגן מדיה" else "Media player", fontWeight = FontWeight.SemiBold)
                            if (!mediaAccess) {
                                Text(
                                    if (strings.hebrew) "כדי להציג שם שיר ולשלוט בנגן, יש לאשר גישה למדיה."
                                    else "Allow media access to show track details and control playback.",
                                )
                                OutlinedButton(
                                    onClick = {
                                        openSystemSettings(
                                            context,
                                            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
                                            strings,
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth().stageNineFocusRing().focusable(),
                                ) { Text(if (strings.hebrew) "אישור גישה למדיה" else "Allow media access") }
                            } else {
                                val controller = mediaController
                                if (controller == null) {
                                    Text(if (strings.hebrew) "אין כרגע נגן פעיל." else "No active media session.")
                                } else {
                                    Text(
                                        activeMediaTitle.ifBlank { if (strings.hebrew) "ניגון פעיל" else "Now playing" },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (activeMediaArtist.isNotBlank()) {
                                        Text(
                                            activeMediaArtist,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    val playing = controller.playbackState?.state == PlaybackState.STATE_PLAYING
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceEvenly,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        OutlinedButton(onClick = {
                                            runCatching { controller.transportControls.skipToPrevious() }
                                        }) { Text("⏮") }
                                        OutlinedButton(onClick = {
                                            runCatching {
                                                if (playing) controller.transportControls.pause()
                                                else controller.transportControls.play()
                                            }
                                        }) { Text(if (playing) "⏸" else "▶") }
                                        OutlinedButton(onClick = {
                                            runCatching { controller.transportControls.skipToNext() }
                                        }) { Text("⏭") }
                                    }
                                }
                            }
                        }
                    }
                }
                if (kioskFloatingIconEnabled(preferences, "flashlight")) {
                    OutlinedButton(
                        onClick = onToggleFlashlight,
                        modifier = Modifier.fillMaxWidth().controllerActivation(onToggleFlashlight).stageNineFocusRing().focusable(),
                    ) { Text(if (flashlightOn) strings.flashlightOff else strings.flashlightOn) }
                }
                listOf(
                    Triple("wifi", strings.wifi, Settings.Panel.ACTION_WIFI),
                    Triple("bluetooth", strings.bluetooth, Settings.ACTION_BLUETOOTH_SETTINGS),
                    Triple("cellular", strings.cellular, Settings.ACTION_DATA_ROAMING_SETTINGS),
                    Triple("location", strings.location, Settings.ACTION_LOCATION_SOURCE_SETTINGS),
                    Triple("dnd", strings.doNotDisturb, Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS),
                ).filter { (tile, _, _) -> kioskFloatingIconEnabled(preferences, tile) }
                    .forEach { (tile, label, action) ->
                    val open = {
                        when {
                            tile == "wifi" -> onWifi()
                            tile == "bluetooth" -> onBluetooth()
                            else -> openSystemSettings(context, Intent(action), strings)
                        }
                    }
                    OutlinedButton(
                        onClick = open,
                        modifier = Modifier.fillMaxWidth()
                            .controllerActivation(open).stageNineFocusRing().focusable(),
                    ) { Text(label) }
                }
                if (kioskFloatingIconEnabled(preferences, "volume")) {
                    Text(strings.volume)
                    Slider(
                        value = volume,
                        onValueChange = {
                            volume = it
                            audio.setStreamVolume(
                                android.media.AudioManager.STREAM_MUSIC,
                                (it * maxVolume / 100f).toInt().coerceIn(0, maxVolume),
                                0,
                            )
                        },
                        valueRange = 0f..100f,
                        modifier = Modifier.stageNineFocusRing().focusable(),
                    )
                }
                if (kioskFloatingIconEnabled(preferences, "brightness")) {
                    Text(strings.brightness)
                    if (!Settings.System.canWrite(context)) {
                        OutlinedButton(
                            onClick = {
                                openSystemSettings(
                                    context,
                                    Intent(
                                        Settings.ACTION_MANAGE_WRITE_SETTINGS,
                                        Uri.parse("package:${context.packageName}"),
                                    ),
                                    strings,
                                )
                            },
                            modifier = Modifier.fillMaxWidth().stageNineFocusRing().focusable(),
                        ) { Text(strings.grantBrightnessAccess) }
                    }
                    Slider(
                        value = brightness,
                        onValueChange = { value ->
                            if (Settings.System.canWrite(context)) {
                                try {
                                    val written = Settings.System.putInt(
                                        context.contentResolver,
                                        Settings.System.SCREEN_BRIGHTNESS,
                                        (value * 255f / 100f).toInt().coerceIn(0, 255),
                                    )
                                    check(written) { strings.policyNotApplied }
                                    brightness = value
                                } catch (security: SecurityException) {
                                    android.widget.Toast.makeText(
                                        context,
                                        security.localizedMessage ?: strings.policyNotApplied,
                                        android.widget.Toast.LENGTH_LONG,
                                    ).show()
                                } catch (failure: IllegalStateException) {
                                    android.widget.Toast.makeText(
                                        context,
                                        failure.localizedMessage ?: strings.policyNotApplied,
                                        android.widget.Toast.LENGTH_LONG,
                                    ).show()
                                }
                            }
                        },
                        enabled = Settings.System.canWrite(context),
                        valueRange = 0f..100f,
                        modifier = Modifier.stageNineFocusRing().focusable(),
                    )
                }
                Text(strings.flashlightDisclosure, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(strings.ramDisclosure, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(strings.brightnessDisclosure, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun LockedWebTile(url: String, hebrew: Boolean, showHeader: Boolean = true, onBack: () -> Unit) {
    val context = LocalContext.current
    val strings = StageNineStrings(hebrew)
    val batteryStatus = remember {
        context.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    }
    val batteryLevel = batteryStatus?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val batteryScale = batteryStatus?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
    val batteryLabel = if (batteryLevel >= 0 && batteryScale > 0) "${batteryLevel * 100 / batteryScale}%" else "—"
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (showHeader) Row(
            Modifier.fillMaxWidth().padding(10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(url, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())} · $batteryLabel",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(
                onClick = onBack,
                modifier = Modifier.controllerActivation(onBack).stageNineFocusRing().focusable(),
            ) { Text("⚙ ${strings.exitKiosk}") }
        }
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = false
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.domStorageEnabled = false
                    settings.setSupportMultipleWindows(false)
                    setDownloadListener { _, _, _, _, _ ->
                        android.widget.Toast.makeText(
                            context,
                            if (hebrew) "הורדות חסומות במצב קיוסק." else "Downloads are blocked in kiosk mode.",
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    }
                    val allowedOrigin = Uri.parse(url)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                            !isWithinLockedWebDomain(allowedOrigin.toString(), request.url.toString())

                        @Suppress("DEPRECATION")
                        override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                            !isWithinLockedWebDomain(allowedOrigin.toString(), url)

                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                            if (!isWithinLockedWebDomain(allowedOrigin.toString(), request.url.toString())) {
                                return WebResourceResponse(
                                    "text/plain",
                                    "utf-8",
                                    403,
                                    "Blocked by Manul kiosk",
                                    emptyMap(),
                                    java.io.ByteArrayInputStream(ByteArray(0)),
                                )
                            }
                            return super.shouldInterceptRequest(view, request)
                        }
                    }
                    loadUrl(url)
                }
            },
        )
    }
}

internal fun validLockedUrl(value: String): Boolean =
    isWithinLockedWebDomain(value.trim(), value.trim())

private fun kioskFolderPreferenceKey(name: String): String =
    KIOSK_FOLDERS + "_" + android.util.Base64.encodeToString(
        name.toByteArray(Charsets.UTF_8),
        android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP,
    )

internal fun loadKioskFolders(preferences: SharedPreferences): Map<String, Set<String>> {
    val names = preferences.getStringSet(KIOSK_FOLDERS, emptySet())?.toSet().orEmpty()
    return names.associateWith { name ->
        preferences.getStringSet(kioskFolderPreferenceKey(name), emptySet())?.toSet().orEmpty()
    }
}

private fun saveKioskFolders(preferences: SharedPreferences, folders: Map<String, Set<String>>) {
    val previousNames = preferences.getStringSet(KIOSK_FOLDERS, emptySet())?.toSet().orEmpty()
    val editor = preferences.edit().putStringSet(KIOSK_FOLDERS, folders.keys.toSet())
    (previousNames - folders.keys).forEach { editor.remove(kioskFolderPreferenceKey(it)) }
    folders.forEach { (name, members) ->
        editor.putStringSet(kioskFolderPreferenceKey(name), members)
    }
    editor.apply()
}

internal fun launcherApps(context: Context): List<LauncherApp> {
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.packageManager.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION")
        context.packageManager.queryIntentActivities(intent, 0)
    }
    return resolved.mapNotNull { info ->
        val packageName = info.activityInfo?.packageName ?: return@mapNotNull null
        if (packageName == context.packageName) return@mapNotNull null
        LauncherApp(
            info.loadLabel(context.packageManager).toString(),
            packageName,
            info.activityInfo.applicationInfo.category,
            info.activityInfo.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0,
        )
    }.distinctBy { it.packageName }.sortedBy { it.label.lowercase(Locale.getDefault()) }
}

private fun hasMediaListenerAccess(context: Context, component: ComponentName): Boolean {
    val enabled = Settings.Secure.getString(
        context.contentResolver,
        "enabled_notification_listeners",
    ).orEmpty()
    return enabled.split(':').any { ComponentName.unflattenFromString(it) == component }
}

private fun stopKioskLock(
    activity: Activity?,
    strings: StageNineStrings,
    onError: (String) -> Unit,
) {
    try {
        activity?.stopLockTask()
    } catch (security: SecurityException) {
        onError(strings.policyFailed(security.localizedMessage.orEmpty()))
    } catch (failure: IllegalStateException) {
        onError(strings.policyFailed(failure.localizedMessage.orEmpty()))
    }
}

internal fun launchApp(
    context: Context,
    packageName: String,
    androidTvMode: Boolean,
    strings: StageNineStrings,
) {
    fun unavailable() = android.widget.Toast.makeText(
        context, strings.appLaunchUnavailable, android.widget.Toast.LENGTH_LONG,
    ).show()
    // A suspended/disabled app silently refuses to start; say so instead of doing nothing.
    val appInfo = runCatching { context.packageManager.getApplicationInfo(packageName, 0) }.getOrNull()
    if (appInfo == null || !appInfo.enabled) { unavailable(); return }
    // Resolve the launcher activity explicitly: getLaunchIntentForPackage can return
    // null for apps whose MAIN/LAUNCHER activity is an alias, which made taps do nothing.
    val explicit = runCatching {
        val probe = Intent(Intent.ACTION_MAIN)
            .addCategory(if (androidTvMode) Intent.CATEGORY_LEANBACK_LAUNCHER else Intent.CATEGORY_LAUNCHER)
            .setPackage(packageName)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.queryIntentActivities(probe, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION") context.packageManager.queryIntentActivities(probe, 0)
        }
        resolved.firstOrNull()?.activityInfo?.let { info ->
            Intent(Intent.ACTION_MAIN)
                .addCategory(if (androidTvMode) Intent.CATEGORY_LEANBACK_LAUNCHER else Intent.CATEGORY_LAUNCHER)
                .setComponent(ComponentName(info.packageName, info.name))
        }
    }.getOrNull()
    val launchIntent = explicit
        ?: (if (androidTvMode) context.packageManager.getLeanbackLaunchIntentForPackage(packageName) else null)
        ?: context.packageManager.getLaunchIntentForPackage(packageName)
    if (launchIntent == null) { unavailable(); return }
    launchIntent.addFlags(
        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED,
    )
    try {
        context.startActivity(launchIntent)
    } catch (missing: android.content.ActivityNotFoundException) {
        unavailable()
    } catch (security: SecurityException) {
        android.widget.Toast.makeText(
            context, security.localizedMessage ?: strings.appLaunchUnavailable,
            android.widget.Toast.LENGTH_LONG,
        ).show()
    }
}

private fun openSystemSettings(context: Context, intent: Intent, strings: StageNineStrings) {
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (missing: android.content.ActivityNotFoundException) {
        android.widget.Toast.makeText(context, strings.systemSettingsUnavailable, android.widget.Toast.LENGTH_LONG).show()
    } catch (security: SecurityException) {
        android.widget.Toast.makeText(
            context,
            security.localizedMessage ?: strings.systemSettingsUnavailable,
            android.widget.Toast.LENGTH_LONG,
        ).show()
    }
}

internal fun setFlashlight(context: Context, enabled: Boolean, strings: StageNineStrings): Boolean {
    val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
    return try {
        val cameraId = cameraManager.cameraIdList.firstOrNull { id ->
            cameraManager.getCameraCharacteristics(id)
                .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return false
        cameraManager.setTorchMode(cameraId, enabled)
        true
    } catch (security: SecurityException) {
        android.widget.Toast.makeText(context, security.localizedMessage ?: strings.flashlightUnavailable, android.widget.Toast.LENGTH_LONG).show()
        false
    } catch (cameraFailure: android.hardware.camera2.CameraAccessException) {
        android.widget.Toast.makeText(context, cameraFailure.localizedMessage ?: strings.flashlightUnavailable, android.widget.Toast.LENGTH_LONG).show()
        false
    }
}

private fun restoreGlobalLandscape(
    context: Context,
    preferences: SharedPreferences,
    strings: StageNineStrings,
): Boolean {
    if (!preferences.contains("stage9_original_auto_rotate")) return true
    if (!Settings.System.canWrite(context)) {
        android.widget.Toast.makeText(context, strings.rotationRestoreFailed, android.widget.Toast.LENGTH_LONG).show()
        return false
    }
    return try {
        val autoRotateRestored = Settings.System.putInt(
            context.contentResolver,
            Settings.System.ACCELEROMETER_ROTATION,
            preferences.getInt("stage9_original_auto_rotate", 1),
        )
        val rotationRestored = Settings.System.putInt(
            context.contentResolver,
            Settings.System.USER_ROTATION,
            preferences.getInt("stage9_original_user_rotation", android.view.Surface.ROTATION_0),
        )
        check(autoRotateRestored && rotationRestored) { strings.rotationRestoreFailed }
        preferences.edit().remove("stage9_original_auto_rotate").remove("stage9_original_user_rotation").apply()
        true
    } catch (security: SecurityException) {
        android.widget.Toast.makeText(context, security.localizedMessage ?: strings.rotationRestoreFailed, android.widget.Toast.LENGTH_LONG).show()
        false
    } catch (failure: IllegalStateException) {
        android.widget.Toast.makeText(context, failure.localizedMessage ?: strings.rotationRestoreFailed, android.widget.Toast.LENGTH_LONG).show()
        false
    }
}

private val wallpaperNames = listOf(
    "Jerusalem Hills Sunrise",
    "Starry Lake Night",
    "Misty Pine Forest",
    "Mountain Peaks Sunset",
    "Calm Desert Dunes",
    "Green Valley",
    "Ocean Coast",
    "Golden Meadow",
)
private val hebrewWallpaperNames = listOf(
    "זריחה בהרי ירושלים",
    "ליל אגם זרוע כוכבים",
    "יער אורנים בערפל",
    "שקיעה בפסגות ההרים",
    "דיונות מדבר שקטות",
    "עמק ירוק",
    "חוף ים",
    "אחו זהוב",
)

internal fun wallpaperName(index: Int, hebrew: Boolean = false): String {
    val names = if (hebrew) hebrewWallpaperNames else wallpaperNames
    return names[Math.floorMod(index, names.size)]
}

private fun wallpaperColor(index: Int): Color =
    wallpaperBaseColors[Math.floorMod(index, wallpaperBaseColors.size)]

@Composable
internal fun ScenicWallpaper(index: Int, modifier: Modifier = Modifier) {
    val scene = Math.floorMod(index, wallpaperNames.size)
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val palettes = listOf(
            listOf(ManulPalette.steel, ManulPalette.secondary, ManulPalette.steelLight, ManulPalette.steel),
            listOf(ManulPalette.navy, ManulPalette.steel, ManulPalette.primaryContainer, ManulPalette.primaryContainer),
            listOf(ManulPalette.steelLight, ManulPalette.secondary, ManulPalette.steelLight, ManulPalette.steel),
            listOf(ManulPalette.steel, ManulPalette.secondary, ManulPalette.steelLight, ManulPalette.steel),
            listOf(ManulPalette.steel, ManulPalette.secondary, ManulPalette.steelLight, ManulPalette.steel),
            listOf(ManulPalette.steel, ManulPalette.secondary, ManulPalette.steelLight, ManulPalette.steel),
            listOf(ManulPalette.steel, ManulPalette.secondary, ManulPalette.steelLight, ManulPalette.primaryContainer),
            listOf(ManulPalette.steel, ManulPalette.secondary, ManulPalette.steelLight, ManulPalette.steel),
        )[scene]
        drawRect(Brush.verticalGradient(listOf(palettes[0], palettes[1]), 0f, h * 0.78f))

        if (scene == 1) {
            val stars = listOf(
                .08f to .12f, .18f to .22f, .31f to .10f, .43f to .18f, .57f to .09f,
                .68f to .25f, .81f to .13f, .91f to .19f, .26f to .34f, .74f to .39f,
            )
            stars.forEach { (x, y) -> drawCircle(ManulPalette.secondaryText, size.minDimension * .006f, Offset(w * x, h * y)) }
            drawCircle(ManulPalette.secondaryText, size.minDimension * .055f, Offset(w * .77f, h * .22f))
            drawCircle(palettes[0], size.minDimension * .05f, Offset(w * .79f, h * .20f))
        } else {
            drawCircle(
                if (scene == 4) ManulPalette.secondary else ManulPalette.secondaryText,
                size.minDimension * if (scene == 2) .07f else .09f,
                Offset(w * if (scene == 3) .72f else .24f, h * if (scene == 0) .43f else .30f),
            )
        }

        fun ridge(points: List<Pair<Float, Float>>, color: Color) {
            val path = Path().apply {
                moveTo(0f, h * points.first().second)
                points.forEach { (x, y) -> lineTo(w * x, h * y) }
                lineTo(w, h)
                lineTo(0f, h)
                close()
            }
            drawPath(path, color)
        }

        when (scene) {
            0 -> {
                ridge(listOf(0f to .65f, .17f to .58f, .34f to .66f, .53f to .55f, .73f to .63f, 1f to .56f), ManulPalette.steelLight)
                ridge(listOf(0f to .76f, .22f to .68f, .48f to .75f, .72f to .66f, 1f to .73f), palettes[2])
                for (i in 0..8) {
                    val x = w * (.12f + i * .095f)
                    val top = h * (.70f + ((i * 13) % 7) * .006f)
                    drawRect(ManulPalette.secondary, Offset(x, top), androidx.compose.ui.geometry.Size(w * .035f, h * .13f))
                    drawRect(ManulPalette.steelLight, Offset(x, top), androidx.compose.ui.geometry.Size(w * .035f, h * .012f))
                }
            }
            1 -> {
                ridge(listOf(0f to .60f, .18f to .39f, .32f to .59f, .52f to .34f, .71f to .58f, .86f to .43f, 1f to .61f), ManulPalette.primaryContainer)
                ridge(listOf(0f to .68f, 1f to .67f), ManulPalette.steel)
                for (i in 0..9) {
                    val y = h * (.72f + i * .025f)
                    drawLine(ManulPalette.background.copy(alpha = 0.33f), Offset(w * .38f, y), Offset(w * (.62f - i * .018f), y), size.minDimension * .003f)
                }
            }
            2 -> {
                ridge(listOf(0f to .60f, .25f to .34f, .49f to .61f, .70f to .39f, 1f to .62f), ManulPalette.steelLight)
                ridge(listOf(0f to .72f, .24f to .55f, .54f to .76f, .78f to .53f, 1f to .71f), ManulPalette.steelLight)
                for (i in 0..8) {
                    val x = w * (i / 8f)
                    val base = h * (.89f - (i % 3) * .035f)
                    val top = base - h * (.23f + (i % 4) * .025f)
                    val tree = Path().apply {
                        moveTo(x, top)
                        lineTo(x - w * .045f, base)
                        lineTo(x + w * .045f, base)
                        close()
                    }
                    drawPath(tree, if (i % 2 == 0) ManulPalette.steel else ManulPalette.steel)
                }
            }
            3 -> {
                ridge(listOf(0f to .70f, .18f to .49f, .37f to .65f, .57f to .34f, .79f to .62f, 1f to .42f), ManulPalette.steel)
                ridge(listOf(0f to .82f, .22f to .64f, .43f to .81f, .68f to .60f, 1f to .78f), ManulPalette.steel)
                ridge(listOf(0f to .91f, .30f to .78f, .63f to .89f, 1f to .75f), ManulPalette.primaryContainer)
            }
            4 -> {
                ridge(listOf(0f to .69f, .18f to .60f, .38f to .70f, .61f to .57f, .81f to .68f, 1f to .56f), ManulPalette.steelLight)
                ridge(listOf(0f to .82f, .24f to .68f, .48f to .81f, .75f to .65f, 1f to .78f), ManulPalette.steelLight)
                ridge(listOf(0f to .92f, .27f to .80f, .60f to .91f, 1f to .79f), ManulPalette.steel)
            }
            5 -> {
                ridge(listOf(0f to .65f, .16f to .43f, .34f to .62f, .52f to .37f, .73f to .61f, 1f to .42f), ManulPalette.steelLight)
                ridge(listOf(0f to .79f, .24f to .62f, .48f to .82f, .72f to .61f, 1f to .78f), ManulPalette.steelLight)
                ridge(listOf(0f to .94f, .25f to .80f, .55f to .92f, .79f to .78f, 1f to .90f), ManulPalette.steel)
            }
            6 -> {
                ridge(listOf(0f to .67f, .20f to .54f, .40f to .66f, .64f to .53f, .82f to .65f, 1f to .55f), ManulPalette.steelLight)
                ridge(listOf(0f to .77f, .25f to .72f, .50f to .78f, .75f to .71f, 1f to .77f), ManulPalette.steel)
                ridge(listOf(0f to .90f, .25f to .84f, .50f to .90f, .75f to .83f, 1f to .90f), ManulPalette.steel)
            }
            else -> {
                ridge(listOf(0f to .69f, .18f to .60f, .38f to .70f, .61f to .57f, .81f to .68f, 1f to .56f), ManulPalette.steelLight)
                ridge(listOf(0f to .82f, .24f to .68f, .48f to .81f, .75f to .65f, 1f to .78f), ManulPalette.steelLight)
                ridge(listOf(0f to .92f, .27f to .80f, .60f to .91f, 1f to .79f), ManulPalette.steel)
            }
        }
    }
}

@Composable
internal fun Modifier.stageNineFocusRing(): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val bringIntoView = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    val focusColor = MaterialTheme.colorScheme.primary
    this.pointerHoverIcon(PointerIcon.Hand)
        .bringIntoViewRequester(bringIntoView)
        .onFocusChanged {
            focused = it.isFocused
            if (it.isFocused) scope.launch { bringIntoView.bringIntoView() }
        }
        .then(
            Modifier.drawWithContent {
                drawContent()
                if (focused) {
                    drawRoundRect(
                        color = focusColor,
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }
            },
        )
}

internal data class StageNineStrings(val hebrew: Boolean) {
    val all get() = if (hebrew) "הכל" else "All"
    val games get() = if (hebrew) "משחקים" else "Games"
    val apps get() = if (hebrew) "אפליקציות" else "Apps"
    val tools get() = if (hebrew) "כלים" else "Tools"
    val back get() = if (hebrew) "חזרה" else "Back"
    val console get() = if (hebrew) "מצב קונסולה" else "Console"
    val branding get() = if (hebrew) "מנעול · MANUL" else "MANUL"
    val singleKiosk get() = if (hebrew) "קיוסק לאפליקציה או אתר בודד" else "Single app or website kiosk"
    val multiKiosk get() = if (hebrew) "קיוסק לכמה אפליקציות" else "Multi-app kiosk"
    val openMultiKiosk get() = if (hebrew) "פתח לאונצ'ר מינימלי" else "Open minimal launcher"
    val noKioskTiles get() = if (hebrew) "לא נבחרו אפליקציות או אתרים." else "No apps or websites have been approved."
    val kioskSettings get() = if (hebrew) "הגדרות קיוסק" else "Kiosk settings"
    val heroTitle get() = if (hebrew) "הקונסולה שלך. בדרך שלך." else "Your console. Your way."
    val launch get() = if (hebrew) "הפעל" else "Launch"
    val enableConsoleFirst get() = if (hebrew) "יש להפעיל תחילה את מצב הקונסולה בהגדרות הקיוסק." else "Enable Console Mode in Kiosk settings first."
    val deviceSettings get() = if (hebrew) "הגדרות מכשיר" else "Device settings"
    val appLaunchUnavailable get() = if (hebrew) "לא ניתן להפעיל את האפליקציה שנבחרה." else "Could not launch the selected app."
    val systemSettingsUnavailable get() = if (hebrew) "מסך ההגדרות המבוקש אינו זמין במכשיר." else "The requested system settings screen is unavailable."
    val linkedAccount get() = if (hebrew) "חשבון מקושר" else "Linked account"
    val bluetooth get() = if (hebrew) "Bluetooth" else "Bluetooth"
    val searchApps get() = if (hebrew) "חיפוש אפליקציות" else "Search apps"
    val selectedAppLabel get() = if (hebrew) "אפליקציה נבחרת" else "Selected app"
    val none get() = if (hebrew) "לא נבחרה" else "None selected"
    val strictLock get() = if (hebrew) "הגבלה מחמירה" else "Strict kiosk lock"
    val strictLockDescription get() = if (hebrew) "מפעיל נעילת משימות רק באישור Device Owner." else "Enables Lock Task only with Device Owner authorization."
    val kioskDisclosure get() = if (hebrew) "הצמדה רגילה עשויה להציג אישור מערכת; נעילה הרמטית זמינה רק לאחר Device Owner והגדרת חבילות מותרות." else "Screen pinning may require system confirmation; hermetic Lock Task requires Device Owner and an allowlist."
    val webTileDisclosure get() = if (hebrew) "אתרים נפתחים ב-WebView ללא שורת כתובת, JavaScript או הורדות. קישורים חיצוניים נחסמים לפי תחום האתר." else "Sites open in a WebView without an address bar, JavaScript, or downloads. External links are blocked by domain."
    val consoleDisclaimer get() = if (hebrew) "הכיוון האופקי חל על מסך מנעול בלבד; Android אינו מאפשר לאפליקציה רגילה לכפות כיוון לכל אפליקציה." else "Landscape applies to Manul only; Android does not let a regular app force orientation for every app."
    val forceStopUnavailable get() = if (hebrew) "Android אינו חושף Force Stop כללי לאפליקציות אחרות. Start+Select לא יסיים תהליכים." else "Android does not expose general force-stop for other apps. Start+Select will not terminate processes."
    val lockTaskEnabled get() = if (hebrew) "הופעלה מדיניות Lock Task עם Device Owner." else "Lock Task policy was enabled with Device Owner."
    val screenPinningOnly get() = if (hebrew) "הופעלה הצמדה רגילה; המערכת עשויה לבקש אישור או להציג אפשרות יציאה." else "Started ordinary screen pinning; the system may request confirmation or offer an exit."
    val lockTaskEnded get() = if (hebrew) "מצב ההצמדה הסתיים." else "Screen pinning ended."
    val chooseApp get() = if (hebrew) "יש לבחור אפליקציה תחילה." else "Choose an app first."
    val invalidUrl get() = if (hebrew) "נדרשת כתובת HTTPS תקינה." else "Enter a valid HTTPS URL."
    val policyNotApplied get() = if (hebrew) "Android לא אישר את שינוי המדיניות." else "Android did not apply the requested policy."
    val ownerRequired get() = if (hebrew) "פעולה זו דורשת הרשאת Device Owner." else "This action requires Device Owner."
    val strictPolicyRequired get() = ownerRequired
    val policyFailed: (String) -> String = { if (hebrew) "המדיניות נכשלה: $it" else "Policy failed: $it" }
    val errorTitle get() = if (hebrew) "לא ניתן להשלים" else "Could not complete"
    val noticeTitle get() = if (hebrew) "מידע" else "Notice"
    val close get() = if (hebrew) "סגירה" else "Close"
    val startKiosk get() = if (hebrew) "התחל קיוסק לאפליקציה" else "Start app kiosk"
    val stopKiosk get() = if (hebrew) "יציאה מהצמדה" else "Exit pinning"
    val lockedUrl get() = if (hebrew) "כתובת HTTPS נעולה" else "Locked HTTPS URL"
    val openLockedSite get() = if (hebrew) "פתח אתר נעול" else "Open locked site"
    val autoConsole get() = if (hebrew) "הפעלת קונסולה במסך חיצוני" else "Auto-console on external display"
    val autoRelaunch get() = if (hebrew) "הפעלה מחדש של אפליקציית הקיוסק" else "Auto-relaunch kiosk app"
    val autoRelaunchDetail get() = if (hebrew) "מפעיל מחדש אפליקציה מאושרת כאשר Manul חוזר לחזית; כבוי כברירת מחדל." else "Relaunches the selected approved app when Manul returns to foreground; off by default."
    val globalLandscape get() = if (hebrew) "נעילת סיבוב המכשיר לרוחב בקונסולה" else "Lock device rotation to landscape in Console"
    val globalLandscapeDetail get() = if (hebrew) "דורש הרשאת שינוי הגדרות מערכת; הערכים המקוריים נשמרים ומשוחזרים ביציאה." else "Requires Modify System Settings access; original values are restored on exit."
    val rotationNotApplied get() = if (hebrew) "Android לא אישר את שינוי כיוון המכשיר." else "Android did not apply the device rotation change."
    val rotationRestoreFailed get() = if (hebrew) "לא ניתן לשחזר אוטומטית את כיוון המכשיר; בדקו את הגדרות התצוגה." else "Could not restore the device rotation; check Display settings."
    val brightnessPermission get() = if (hebrew) "יש לאשר גישה לשינוי הגדרות מערכת." else "Grant Modify System Settings access."
    val autoConsoleDetail get() = if (hebrew) "ניטור אירועי DisplayManager; כבוי כברירת מחדל." else "Uses DisplayManager events; off by default."
    val largeTvTiles get() = if (hebrew) "אריחים גדולים לטלוויזיה" else "Large TV tiles"
    val largeTvTilesDetail get() = if (hebrew) "מגדיל את אריחי האפליקציות." else "Enlarges app tiles."
    val androidTvMode get() = if (hebrew) "פתיחת אפליקציות במצב Android TV" else "Open apps in Android TV mode"
    val androidTvModeDetail get() = if (hebrew) "משתמש בכוונת Leanback כשהאפליקציה מספקת אחת." else "Uses a Leanback launch intent when the app provides one."
    val notchSpacer get() = if (hebrew) "ריווח למצלמה קדמית" else "Notch spacer"
    val notchSpacerDetail get() = if (hebrew) "שומר ריווח עליון במסך הקונסולה." else "Adds spacing above the console content."
    val leftEdge get() = if (hebrew) "פתיחה מקצה שמאל" else "Open shade from left edge"
    val leftEdgeDetail get() = if (hebrew) "המחווה מופעלת רק כאשר ההגדרה פעילה." else "Enable the left-edge gesture."
    val tripleTap get() = if (hebrew) "הקשה משולשת בפינה העליונה" else "Triple-tap top corner"
    val tripleTapDetail get() = if (hebrew) "פותחת את תריס השליטה המותאם." else "Opens the custom control shade."
    val consoleEnabled get() = if (hebrew) "הפעלת מצב קונסולה" else "Enable console mode"
    val allowPowerOff get() = if (hebrew) "אפשר כיבוי המכשיר" else "Allow device power-off"
    val powerMenuDisclosure get() = if (hebrew) "Android ויצרן המכשיר שולטים בתפריט הכיבוי; מתג זה הוא העדפה בלבד." else "Android and the device maker control the power menu; this switch is a preference only."
    val buttonGlyphs get() = if (hebrew) "סמלי כפתורים" else "Button glyphs"
    val launchButton get() = if (hebrew) "כפתור הפעלה" else "Launch button"
    val disableSystemShade get() = if (hebrew) "השבתת תריס המערכת" else "Disable system status shade"
    val systemShadeDisclosure get() = if (hebrew) "דורש Device Owner; ניתן לשחזר באמצעות כיבוי המתג." else "Requires Device Owner; turn the switch off to restore it."
    val consoleControlsDisclosure get() = if (hebrew) "קיצורי חומרה, RAM ופעולות מערכת מוגבלים על ידי Android והרשאות היצרן. הפעולות שאינן זמינות מוצגות כהפניה להגדרות." else "Hardware shortcuts, RAM, and system actions are restricted by Android and OEM permissions; unavailable actions link to Settings."
    val volume get() = if (hebrew) "עוצמת שמע" else "Volume"
    val wallpaperLabel get() = if (hebrew) "רקע סטטי" else "Static wallpaper"
    val chooseWallpaper get() = if (hebrew) "בחירת תמונה מהמכשיר" else "Choose an image from device"
    val customWallpaperSelected get() = if (hebrew) "תמונת רקע מותאמת נשמרה." else "Custom wallpaper image saved."
    val imagePermissionFailure get() = if (hebrew) "לא ניתן לשמור גישה לתמונה שנבחרה." else "Could not retain access to the selected image."
    val startLockTask get() = if (hebrew) "התחל הצמדה" else "Start screen pinning"
    val controlShade get() = if (hebrew) "תריס שליטה מותאם אישית" else "Custom control shade"
    val manulSettings get() = if (hebrew) "הגדרות מנעול" else "Manul settings"
    val kioskManagement get() = if (hebrew) "הגדרות קיוסק" else "Kiosk settings"
    val wifi get() = if (hebrew) "Wi-Fi" else "Wi-Fi"
    val cellular get() = if (hebrew) "רשת סלולרית" else "Cellular"
    val location get() = if (hebrew) "מיקום" else "Location"
    val brightness get() = if (hebrew) "בהירות" else "Brightness"
    val killApp get() = if (hebrew) "סגירת אפליקציה" else "Kill app"
    val powerMenu get() = if (hebrew) "כיבוי / אתחול" else "Power / reboot"
    val grantBrightnessAccess get() = if (hebrew) "אפשר גישה לשינוי בהירות" else "Allow brightness access"
    val doNotDisturb get() = if (hebrew) "נא לא להפריע" else "Do Not Disturb"
    val flashlightDisclosure get() = if (hebrew) "פנס דורש הרשאת מצלמה; לא הופעלה הרשאה אוטומטית." else "Flashlight requires camera permission; none is granted automatically."
    val flashlightOn get() = if (hebrew) "הפעלת הפנס" else "Turn flashlight on"
    val flashlightOff get() = if (hebrew) "כיבוי הפנס" else "Turn flashlight off"
    val flashlightLabel get() = if (hebrew) "פנס" else "Flashlight"
    val flashlightUnavailable get() = if (hebrew) "לא ניתן להפעיל פנס במכשיר זה." else "Could not control the flashlight on this device."
    val flashlightPermissionDenied get() = if (hebrew) "נדרשת הרשאת מצלמה כדי להפעיל את הפנס." else "Camera permission is required to use the flashlight."
    val signalPermissionDenied get() = if (hebrew) "נדרשת הרשאת מצב הטלפון להצגת עוצמת האות הסלולרי." else "Phone permission is required to show cellular signal strength."
    val cellularLabel get() = if (hebrew) "סלולר" else "Cell"
    val ramDisclosure get() = if (hebrew) "ניקוי RAM/עצירת אפליקציות אחרות אינו זמין לאפליקציה רגילה." else "RAM cleaning and force-stopping other apps are unavailable to regular apps."
    val ramCleaner get() = if (hebrew) "ניקוי RAM ואפליקציות רקע" else "RAM cleaner and background apps"
    val ramCleanerUnavailable get() = if (hebrew) "ניקוי RAM אינו זמין ללא הרשאות מערכת." else "RAM cleaning unavailable without system privileges."
    val brightnessDisclosure get() = if (hebrew) "בהירות דורשת הרשאה לשינוי הגדרות מערכת." else "Brightness control requires Modify System Settings access."
    val exitKiosk get() = if (hebrew) "יציאה" else "Exit"
    val noParsha get() = if (hebrew) "לא נקבעה פרשה לקריאה בתאריך זה." else "No weekly portion is scheduled for this date."
    val parsha: (String) -> String = { if (hebrew) "פרשת השבוע: $it" else "Weekly Torah portion: $it" }
    val israelCalendar get() = if (hebrew) "לוח פרשות ישראל" else "Israel Torah-reading schedule"
    val israelCalendarDetail get() = if (hebrew) "קובע את לוח הפרשות לפי מנהג ישראל או חוץ לארץ; ברירת המחדל לפי אזור המכשיר." else "Selects the Israel or diaspora schedule; defaults from the device locale."
    val grid get() = if (hebrew) "רשת" else "Grid"
    val list get() = if (hebrew) "רשימה" else "List"
    val approvedApps get() = if (hebrew) "אפליקציות מאושרות (כבויות כברירת מחדל)" else "Approved apps (off by default)"
    val website get() = if (hebrew) "אתר HTTPS" else "HTTPS website"
    val addSite get() = if (hebrew) "+ הוסף אתר" else "+ Add site"
    val remove get() = if (hebrew) "הסר" else "Remove"
    val folders get() = if (hebrew) "תיקיות מותאמות אישית" else "Custom folders"
    val folderName get() = if (hebrew) "שם התיקייה" else "Folder name"
    val createFolder get() = if (hebrew) "יצירת תיקייה" else "Create folder"
    val quickTileVisibility get() = if (hebrew) "אייקונים בתפריט הצף" else "Floating-menu icons"
    val quickTileVisibilityDetail get() = if (hebrew) "יופיע בתפריט הצף ובתריס בתוך המצב." else "Appears in the floating menu and shade inside the mode."
    val noApps get() = if (hebrew) "אין אפליקציות זמינות." else "No apps available."
    val pinned get() = if (hebrew) "נוסף למועדפים." else "Pinned."
    val unpinned get() = if (hebrew) "הוסר מהמועדפים." else "Unpinned."
    val selectedApp: (String) -> String = { "${selectedAppLabel}: $it" }
}
