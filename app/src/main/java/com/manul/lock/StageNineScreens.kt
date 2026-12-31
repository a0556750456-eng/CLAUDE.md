@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.manul.lock

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.Context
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
import androidx.compose.foundation.Image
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
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Menu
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.layout.ContentScale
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
// Single source for the large-tiles key, shared with ManulHomeScreen.
internal const val TV_TILES = "stage9_tv_tiles"
private const val NOTCH_SPACER = "stage9_notch_spacer"
private const val STATUS_BAR_DISABLED = "stage9_status_bar_disabled"
internal const val LEFT_EDGE_SHADE = "stage9_left_edge_shade"
internal const val TRIPLE_TAP_SHADE = "stage9_triple_tap_shade"
internal const val TOP_EDGE_SHADE = "stage9_top_edge_shade"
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
private const val MULTI_EDGE_APP_ENABLED = "stage9_multi_edge_app_enabled"
private const val MULTI_EDGE_APP_PACKAGE = "stage9_multi_edge_app_package"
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

// The two launcher categories exist in the console launcher only:
// filter 0 = All shows only apps assigned "all", filter 1 = Games shows
// only apps assigned "games", and apps assigned "none" are hidden from
// both console menus, including console search/drawer: search only
// finds apps already assigned to the current menu. Multi-app kiosk,
// single-app kiosk and locked website show their own approved list.
internal fun launcherCategoryMatches(assignment: String, filter: Int): Boolean =
    if (filter == 1) assignment == "games" else assignment == "all"

@Composable
internal fun LauncherCategoryTabs(
    hebrew: Boolean,
    filter: Int,
    onFilter: (Int) -> Unit,
) {
    // Small clean pills on the physical left, forced LTR so the two
    // categories stay put in Hebrew too.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            listOf(0 to if (hebrew) "הכול" else "All", 1 to if (hebrew) "משחקים" else "Games")
                .forEach { (value, label) ->
                    Text(
                        label,
                        color = if (filter == value) ManulPalette.text
                        else ManulPalette.text.copy(alpha = 0.45f),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (filter == value) FontWeight.SemiBold else FontWeight.Light,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (filter == value) ManulPalette.text.copy(alpha = 0.16f)
                                else Color.Transparent,
                            )
                            .controllerActivation { onFilter(value) }
                            .stageNineFocusRing()
                            .clickable { onFilter(value) }
                            .focusable()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                }
        }
    }
}

internal data class LauncherApp(
    val label: String,
    val packageName: String,
    val category: Int,
    val system: Boolean = false,
    val hidden: Boolean = false,
)
internal const val MANUL_WALLPAPER_COUNT = 8
private val wallpaperBaseColors = listOf(
    Color(0xFF2A2370), Color(0xFF123A6E), Color(0xFF11614A), Color(0xFF8A3D1C),
    Color(0xFF1B3A7A), Color(0xFF7A2E12), Color(0xFF4A3410), Color(0xFF5E2452),
)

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
    val legacyLauncherOptionsVisible = remember(preferences) { preferences.getBoolean(LAUNCHER_MODE_OPTIONS_VISIBLE, true) }
    val consoleModeOptionVisible = remember(preferences) { preferences.getBoolean(CONSOLE_MODE_OPTION_VISIBLE, legacyLauncherOptionsVisible) }
    val multiKioskOptionVisible = remember(preferences) { preferences.getBoolean(MULTI_KIOSK_OPTION_VISIBLE, legacyLauncherOptionsVisible) }
    val singleKioskOptionVisible = remember(preferences) { preferences.getBoolean(SINGLE_KIOSK_OPTION_VISIBLE, legacyLauncherOptionsVisible) }
    val lifecycleOwner = LocalLifecycleOwner.current
    // A restricted kiosk-PIN session lives in kiosk settings only: it
    // starts there and is clamped there, so overview/drawer/console are
    // unreachable even if a caller passes another initial page.
    var page by remember(initialPage, kioskSettingsOnly) {
        mutableStateOf(if (kioskSettingsOnly) "settings" else initialPage)
    }
    LaunchedEffect(kioskSettingsOnly, page) {
        if (kioskSettingsOnly && page !in setOf("settings", "app_assignments", "console_editor")) {
            page = "settings"
        }
    }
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
    var openWebsite by remember(initialPage, homeLauncher, kioskSettingsOnly) {
        mutableStateOf(
            !kioskSettingsOnly && homeLauncher && initialPage == "single" &&
                preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_TARGET, null).isNullOrBlank() &&
                validLockedUrl(preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_WEBSITE, null).orEmpty()),
        )
    }
    var floatingExpandRequest by remember { mutableIntStateOf(0) }
    var floatingExitRequest by remember { mutableIntStateOf(0) }
    // Persistent notice after a refused Home-role request: a toast
    // alone left the user outside with no idea where the setting is.
    var homeRoleNotice by remember { mutableStateOf(false) }
    var homeStatusRevision by remember { mutableIntStateOf(0) }
    // Settle a pending Home-role request when returning from the system
    // dialog: confirmed if Manul became Home, rolled back if refused.
    // The first ON_RESUME is skipped because it fires before any dialog.
    DisposableEffect(lifecycleOwner, preferences) {
        var resumedOnce = false
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                homeStatusRevision++
                if (!resumedOnce) {
                    resumedOnce = true
                } else if (ManulHomeLauncher.hasPendingHome(preferences)) {
                    if (ManulHomeLauncher.resolvePendingHome(context, preferences)) {
                        homeRoleNotice = true
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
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
    var multiEdgeAppEnabled by remember { mutableStateOf(preferences.getBoolean(MULTI_EDGE_APP_ENABLED, false)) }
    var multiEdgeAppPackage by remember { mutableStateOf(preferences.getString(MULTI_EDGE_APP_PACKAGE, "").orEmpty()) }
    var kioskFolders by remember(preferences) { mutableStateOf(loadKioskFolders(preferences)) }
    var newFolder by remember { mutableStateOf("") }
    var multiGrid by remember { mutableStateOf(preferences.getBoolean("stage9_multi_grid", true)) }
    var multiColumns by remember { mutableIntStateOf(preferences.getInt("stage9_multi_columns", 3).coerceIn(2, 4)) }
    val savedWebTiles = remember(preferences) {
        preferences.getStringSet(WEB_TILES, emptySet())?.toSet().orEmpty()
    }
    var webTiles by remember { mutableStateOf(savedWebTiles) }
    var newSite by remember { mutableStateOf("") }
    var selectedWallpaper by remember { mutableIntStateOf(Math.floorMod(preferences.getInt("stage9_wallpaper", 0), MANUL_WALLPAPER_COUNT)) }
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
        // Single-app kiosk has no All/Games categories (console only):
        // the locked app or locked website always opens as selected,
        // regardless of any console menu assignment.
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

    // Keyed on Unit, not flashlightOn: keying on the state re-ran onDispose
    // with the old "on" value right after the user switched the flashlight
    // off, issuing a redundant torch-off that some devices reject with an
    // error. Only leaving the screen turns a still-lit flashlight off.
    val flashlightOnNow by rememberUpdatedState(flashlightOn)
    DisposableEffect(Unit) {
        onDispose {
            if (flashlightOnNow) setFlashlight(context, false, strings)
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

    BackHandler(enabled = kioskSettingsOnly || openWebsite || page != "overview") {
        when {
            // Restricted session: Back closes it (a settings subpage
            // returns to settings first); it never escapes to overview.
            kioskSettingsOnly -> {
                if (page == "app_assignments" || page == "console_editor") page = "settings"
                else onBack()
            }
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

    var autoConsoleOpened by remember { mutableStateOf(false) }
    DisposableEffect(preferences, page, consoleEnabled, settingsRevision, kioskSettingsOnly) {
        val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager
        val listener = object : android.hardware.display.DisplayManager.DisplayListener {
            private fun update() {
                val externalDisplayConnected = displayManager.displays.any {
                    it.displayId != android.view.Display.DEFAULT_DISPLAY &&
                        it.state != android.view.Display.STATE_OFF
                }
                if (!kioskSettingsOnly && preferences.getBoolean(AUTO_CONSOLE_ENABLED, false)) {
                    if (externalDisplayConnected && page == "overview" &&
                        preferences.getBoolean(CONSOLE_ENABLED, false)
                    ) {
                        autoConsoleOpened = true
                        page = "console"
                    } else if (!externalDisplayConnected && page == "console" && autoConsoleOpened) {
                        // Only leave the console automatically if this
                        // feature opened it; a manually opened console
                        // stays put when a display disconnects.
                        autoConsoleOpened = false
                        page = "overview"
                    }
                } else if (!externalDisplayConnected) {
                    autoConsoleOpened = false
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
        // Locked website: no All/Games categories here (console only).
        LockedWebTile(
            url = websiteUrl,
            hebrew = hebrew,
            onBack = {
                openWebsite = false
                page = if (kioskSettingsOnly) "settings" else "overview"
                stopKioskLock(activity, strings) { error = it }
            },
        )
        return
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .pointerInput(preferences, page, kioskSettingsOnly, settingsRevision, homeLauncher, multiApps, multiEdgeAppEnabled, multiEdgeAppPackage) {
                // Right-edge app shortcut exists only in the active multi-app Home launcher.
                // A leftward swipe beginning at the physical right edge launches its selected approved app.
                if (kioskSettingsOnly || !homeLauncher || page != "multi_home" ||
                    !multiEdgeAppEnabled || multiEdgeAppPackage !in multiApps
                ) return@pointerInput
                var edgeStartX = 0f
                var edgeDrag = 0f
                detectHorizontalDragGestures(
                    onDragStart = { point ->
                        edgeStartX = point.x
                        edgeDrag = 0f
                    },
                    onHorizontalDrag = { change, amount ->
                        val edgeWidth = 36.dp.toPx()
                        if (edgeStartX >= size.width - edgeWidth) {
                            edgeDrag += amount
                            change.consume()
                        }
                    },
                    onDragEnd = {
                        val edgeWidth = 36.dp.toPx()
                        if (edgeStartX >= size.width - edgeWidth && edgeDrag <= -72.dp.toPx() &&
                            multiEdgeAppPackage in multiApps
                        ) {
                            multiSelectedPackage = multiEdgeAppPackage
                            recordLastLaunched(preferences, multiEdgeAppPackage)
                            launchApp(context, multiEdgeAppPackage, preferences.getBoolean("stage9_android_tv_mode", false), strings)
                        }
                    },
                    onDragCancel = { edgeDrag = 0f },
                )
            }
            .pointerInput(preferences, page, kioskSettingsOnly, settingsRevision) {
                // Only install the tap detector when the triple-tap shade is on;
                // an always-on detector on the root Box can swallow tile clicks.
                // It opens the floating menu only, and never in a restricted
                // kiosk-PIN session.
                if (kioskSettingsOnly || !preferences.getBoolean(TRIPLE_TAP_SHADE, false)) return@pointerInput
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
                            floatingExpandRequest++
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
                // Restricted kiosk-PIN session: SELECT/MODE/L1/R1 are
                // consumed and do nothing -- no drawer, no floating shade,
                // no category switching out of kiosk settings.
                if (kioskSettingsOnly && event.nativeKeyEvent.keyCode in setOf(
                        KeyEvent.KEYCODE_BUTTON_SELECT,
                        KeyEvent.KEYCODE_BUTTON_MODE,
                        KeyEvent.KEYCODE_BUTTON_L1,
                        KeyEvent.KEYCODE_BUTTON_R1,
                    )
                ) return@onPreviewKeyEvent true
                when (event.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_BUTTON_MODE -> {
                        // Only the floating menu (password-gated settings/
                        // exit); the legacy control shade is gone.
                        floatingExpandRequest++
                        true
                    }
                    KeyEvent.KEYCODE_BUTTON_B -> {
                        if (kioskSettingsOnly) {
                            if (page == "app_assignments" || page == "console_editor") {
                                page = "settings"
                            } else {
                                onBack()
                            }
                            true
                        } else {
                            if (page == "multi_home") stopKioskLock(activity, strings) { error = it }
                            if (page != "overview") {
                                page = "overview"
                                true
                            } else {
                                false
                            }
                        }
                    }
                    // All/Games categories exist only in the console
                    // launcher; L1/R1 switch them there and nowhere else
                    // (multi-app kiosk is just a list of approved apps).
                    KeyEvent.KEYCODE_BUTTON_L1 -> {
                        if (page == "console") filter = (filter - 1).coerceAtLeast(0)
                        true
                    }
                    KeyEvent.KEYCODE_BUTTON_R1 -> {
                        if (page == "console") filter = (filter + 1).coerceAtMost(1)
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
        // Real built-in wallpaper image behind every launcher mode,
        // including the multi-app kiosk home; settings pages stay plain.
        if (page == "console" || page == "drawer" || page == "multi_home") {
            ScenicWallpaper(selectedWallpaper, Modifier.fillMaxSize())
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        listOf(
                            ManulPalette.navyDeep.copy(alpha = 0.08f),
                            ManulPalette.navyDeep.copy(alpha = 0.22f),
                        ),
                    ),
                ),
            )
        }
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
                // Console home top row lives in ConsoleLauncherLayout:
                // only All/Games, search, settings and Google account.
            } else if (homeLauncher) {
                // No category top row outside the console: the All/Games
                // categories belong to the console launcher only. The
                // multi-app kiosk shows just its approved apps list (and
                // the single-app kiosk its one app); settings are reached
                // through the floating gear / floating menu.
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    when {
                        // Restricted session: Back closes it (subpage ->
                        // settings first), never overview.
                        kioskSettingsOnly -> {
                            if (page == "app_assignments" || page == "console_editor") {
                                page = "settings"
                            } else {
                                onBack()
                            }
                        }
                        page == "overview" -> onBack()
                        else -> {
                            if (page == "multi_home") stopKioskLock(activity, strings) { error = it }
                            page = "overview"
                        }
                    }
                }) { Text(strings.back) }
                if (page != "settings") {
                    IconButton(onClick = { page = "settings" }, modifier = Modifier.stageNineFocusRing().focusable()) {
                        Icon(Icons.Default.Settings, contentDescription = if (hebrew) "הגדרות לאונצ׳ר" else "Launcher settings")
                    }
                }
                }
            }
            when (page) {
                "console", "drawer" -> {
                    // No category tabs in the drawer, but it searches
                    // only the current console menu's assigned apps.
                    if (page == "drawer") {
                        Column(
                            Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    if (hebrew) "אפליקציות" else "Apps",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = ManulPalette.text,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedButton(onClick = { page = "console"; tileQuery = "" }) {
                                    Text(if (hebrew) "סגירה" else "Close")
                                }
                            }
                            OutlinedTextField(
                                value = tileQuery,
                                onValueChange = { tileQuery = it },
                                modifier = Modifier.fillMaxWidth().stageNineFocusRing().focusable(),
                                label = { Text(strings.searchApps) },
                                singleLine = true,
                            )
                            val drawerApps = apps.filter { app ->
                                val assignment = appAssignments[app.packageName] ?: "all"
                                !app.hidden && launcherCategoryMatches(assignment, filter) &&
                                    app.packageName in pinnedApps &&
                                    (tileQuery.isBlank() || app.label.contains(tileQuery, ignoreCase = true))
                            }
                            if (drawerApps.isEmpty()) {
                                Text(strings.noApps, color = ManulPalette.secondary)
                            } else {
                                LazyColumn(
                                    Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    items(drawerApps, key = { it.packageName }) { app ->
                                        Row(
                                            Modifier.fillMaxWidth()
                                                .clip(ManulShapes.medium)
                                                .background(ManulPalette.navyDeep.copy(alpha = 0.72f))
                                                .clickable { launchApp(context, app.packageName, preferences.getBoolean("stage9_android_tv_mode", false), strings) }
                                                .padding(horizontal = 14.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            LauncherAppIcon(app, Modifier.size(40.dp))
                                            Spacer(Modifier.width(14.dp))
                                            Text(
                                                app.label,
                                                color = ManulPalette.text,
                                                style = MaterialTheme.typography.bodyLarge,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    val visibleApps = apps.filter { app ->
                            val assignment = appAssignments[app.packageName] ?: "all"
                            !app.hidden && launcherCategoryMatches(assignment, filter) &&
                                app.packageName in pinnedApps &&
                                (tileQuery.isBlank() || app.label.contains(tileQuery, ignoreCase = true))
                        }
                    val launchSelectedApp: (LauncherApp) -> Unit = { app ->
                            consoleSelectedPackage = app.packageName
                            preferences.edit().putString(CONSOLE_SELECTED_APP, app.packageName).apply()
                            recordLastLaunched(preferences, app.packageName)
                            launchApp(context, app.packageName, preferences.getBoolean("stage9_android_tv_mode", false), strings)
                        }
                    // Focus alone is the console selection: persist it so
                    // re-entering the console returns to the same app.
                    val selectConsoleApp: (LauncherApp) -> Unit = { app ->
                            if (consoleSelectedPackage != app.packageName) {
                                consoleSelectedPackage = app.packageName
                                preferences.edit().putString(CONSOLE_SELECTED_APP, app.packageName).apply()
                            }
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
                            onOpenDrawer = { page = "drawer"; tileQuery = "" },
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
                            usePlayStationGlyphs = preferences.getBoolean(SYMBOL_STYLE, false),
                            onLaunch = launchSelectedApp,
                            onPin = togglePinnedApp,
                            onSelect = selectConsoleApp,
                            strings = strings,
                        )
                    } else if (page != "drawer") {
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
                            usePlayStationGlyphs = preferences.getBoolean(SYMBOL_STYLE, false),
                            onLaunch = launchSelectedApp,
                            onPin = togglePinnedApp,
                            hebrew = hebrew,
                            onEmpty = { notice = strings.noApps },
                        )
                    }
                }
                "single" -> {
                    SingleKioskPanel(
                        preferences = preferences,
                        checkboxMode = checkboxMode,
                        controlsOnRight = controlsOnRight,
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
                                // Lock Task belongs to the foreground layer:
                                // stop it only when no layer underneath
                                // (scheduled/manual) is still foreground.
                                if (ManulHomeLauncher.isActive(preferences) ||
                                    ManulHomeLauncher.stopLockTaskVerified(context)
                                ) {
                                    notice = strings.lockTaskEnded
                                } else {
                                    error = strings.policyFailed(
                                        if (hebrew) "ההצמדה עדיין פעילה." else "Screen pinning is still active.",
                                    )
                                }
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
                        onSelectedApps = { updated ->
                            // Approving here is an explicit choice to
                            // put the app on Home; unapproving removes
                            // it. A schedule hide/release never changes
                            // Home membership by itself.
                            val added = updated - multiApps
                            val removed = multiApps - updated
                            val initialized = preferences.getBoolean(MULTI_HOME_INITIALIZED, false)
                            val currentHome = resolveHomeMembership(
                                initialized = initialized,
                                savedHomeApps = preferences.getStringSet(MULTI_HOME_APPS, emptySet()).orEmpty(),
                                approvedApps = multiApps,
                                drawerOnlyApps = preferences.getStringSet("stage9_multi_drawer_only", emptySet()).orEmpty(),
                                folderMembers = kioskFolders.values.flatten().toSet(),
                                dockApps = preferences.getStringSet("stage9_multi_dock_apps", emptySet()).orEmpty(),
                            )
                            multiApps = updated
                            preferences.edit()
                                .putStringSet(MULTI_APPS, updated)
                                .putStringSet(MULTI_HOME_APPS, (currentHome + added) - removed)
                                .putBoolean(MULTI_HOME_INITIALIZED, true)
                                .apply()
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
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        // Multi-app kiosk: just the approved-apps list.
                        // No All/Games categories here (console only),
                        // and console assignments never hide an approved
                        // app from this list.
                        val approvedAppRows = apps.filter {
                            !it.hidden && it.packageName in multiApps
                        }
                            .let { approved -> if (multiGrid) approved.chunked(multiColumns) else approved.map { listOf(it) } }
                        approvedAppRows.forEach { rowApps ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                rowApps.forEach { app ->
                                    OutlinedButton(
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = ManulPalette.surface.copy(alpha = 0.72f),
                                            contentColor = ManulPalette.text,
                                        ),
                                        onClick = {
                                            multiSelectedPackage = app.packageName
                                            recordLastLaunched(preferences, app.packageName)
                                            launchApp(context, app.packageName, preferences.getBoolean("stage9_android_tv_mode", false), strings)
                                        },
                                        modifier = Modifier.weight(1f)
                                            .controllerActivation {
                                                multiSelectedPackage = app.packageName
                                                recordLastLaunched(preferences, app.packageName)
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
                                !it.hidden && it.packageName in members && it.packageName in multiApps
                            }
                            if (folderApps.isEmpty()) return@forEach
                            Text(folderName, color = ManulPalette.text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            folderApps.forEach { app ->
                                OutlinedButton(
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = ManulPalette.surface.copy(alpha = 0.72f),
                                        contentColor = ManulPalette.text,
                                    ),
                                    onClick = {
                                        multiSelectedPackage = app.packageName
                                        recordLastLaunched(preferences, app.packageName)
                                        launchApp(context, app.packageName, preferences.getBoolean("stage9_android_tv_mode", false), strings)
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                        .controllerActivation {
                                            multiSelectedPackage = app.packageName
                                            recordLastLaunched(preferences, app.packageName)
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
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = ManulPalette.surface.copy(alpha = 0.72f),
                                    contentColor = ManulPalette.text,
                                ),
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
                        if (approvedAppRows.isEmpty() && webTiles.isEmpty()) {
                            Text(strings.noKioskTiles, color = ManulPalette.text)
                        }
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
                        multiEdgeAppSettingsVisible = multiApps.isNotEmpty() && resolvedMode !in setOf(ManulHomeLauncher.MODE_SINGLE, ManulHomeLauncher.MODE_CONSOLE),
                        approvedMultiApps = apps.filter { !it.hidden && it.packageName in multiApps },
                        restricted = kioskSettingsOnly,
                        onEditHomeApps = { page = "console_editor" },
                        onOpenAppAssignments = { page = "app_assignments" },
                        onConsoleEnabled = { enabled ->
                            try {
                                ManulHomeLauncher.setMode(
                                    context, preferences,
                                    ManulHomeLauncher.CONSOLE_ENABLED, enabled,
                                )
                                consoleEnabled =
                                    preferences.getBoolean(CONSOLE_ENABLED, false)
                            } catch (failure: SecurityException) {
                                consoleEnabled =
                                    preferences.getBoolean(CONSOLE_ENABLED, false)
                                error = strings.policyFailed(failure.localizedMessage.orEmpty())
                            } catch (failure: IllegalStateException) {
                                consoleEnabled =
                                    preferences.getBoolean(CONSOLE_ENABLED, false)
                                error = strings.policyFailed(failure.localizedMessage.orEmpty())
                            }
                        },
                        selectedWallpaper = selectedWallpaper,
                        onWallpaper = {
                            selectedWallpaper = it
                            customWallpaperUri = null
                            preferences.edit()
                                .putInt("stage9_wallpaper", it)
                                .remove("stage9_custom_wallpaper_uri")
                                .apply()
                        },
                        customWallpaperUri = customWallpaperUri,
                        onCustomWallpaper = { uri ->
                            customWallpaperUri = uri
                            val editor = preferences.edit()
                            if (uri == null) {
                                editor.remove("stage9_custom_wallpaper_uri")
                            } else {
                                editor.putString("stage9_custom_wallpaper_uri", uri)
                            }
                            editor.apply()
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
                            if (hebrew) "אפליקציות במסך הבית של הקונסולה" else "Apps on the console Home screen",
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
                                if (app.hidden) HiddenAppBadge(hebrew)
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
                        // The Home role, visible and grantable right here:
                        // the console/kiosk only replaces the Home button
                        // when Manul is the default Home app. Without
                        // Device Owner Android requires this approval;
                        // it is not a runtime permission buried in
                        // Android settings.
                        val homeIsManul = remember(homeStatusRevision, resolvedMode) {
                            ManulHomeLauncher.isDefaultHome(context)
                        }
                        Card(
                            Modifier.fillMaxWidth(),
                            shape = ManulShapes.extraLarge,
                            colors = manulCardColors(),
                        ) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    if (hebrew) "מסך בית (לאונצ'ר)" else "Home app (launcher)",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    when {
                                        homeIsManul && resolvedMode == null && hebrew ->
                                            "מנעול עדיין אפליקציית הבית אבל שום מצב לא פעיל. בחרו את מסך הבית הרגיל כדי לבטל את ברירת המחדל."
                                        homeIsManul && resolvedMode == null ->
                                            "Manul is still the Home app but no mode is on. Choose the normal Home app to undo the default."
                                        homeIsManul && hebrew -> "מנעול היא אפליקציית הבית. לחיצה על בית פותחת את המצב הפעיל."
                                        homeIsManul -> "Manul is the Home app. Pressing Home opens the active mode."
                                        hebrew -> "מנעול עדיין לא אפליקציית הבית, ולכן לחיצה על בית חוזרת למסך הבית הרגיל. " +
                                            "הקונסולה דורשת אישור זה כדי להחליף את כפתור הבית; בלי בעלות מכשיר אנדרואיד דורש אישור ידני."
                                        else -> "Manul is not the Home app yet, so Home returns to the stock launcher. " +
                                            "The console needs this approval to replace the Home button; without Device Owner Android requires manual approval."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (!homeIsManul || resolvedMode == null) {
                                    Button(
                                        onClick = {
                                            try {
                                                if (homeIsManul) {
                                                    ManulHomeLauncher.openNormalHomeSelection(context)
                                                } else {
                                                    ManulHomeLauncher.requestHomeRole(context)
                                                }
                                            } catch (failure: IllegalStateException) {
                                                error = strings.policyFailed(failure.localizedMessage.orEmpty())
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            when {
                                                homeIsManul && hebrew -> "בחירת מסך הבית הרגיל"
                                                homeIsManul -> "Choose the normal Home app"
                                                hebrew -> "אישור מנעול כמסך בית"
                                                else -> "Approve Manul as Home app"
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        // Regular launcher: part of Manul, but the Home
                        // screen is the separate Manul Home app. No full
                        // internal launcher division inside Manul.
                        Card(
                            Modifier.fillMaxWidth(),
                            shape = ManulShapes.extraLarge,
                            colors = manulCardColors(),
                        ) {
                            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            if (hebrew) "לאונצ׳ר רגיל" else "Regular launcher",
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                        Text(
                                            if (hebrew) "מסך הבית של מנעול כמסך בית רגיל, בלי קיוסק ובלי חלוקה מלאה בתוך מנעול"
                                            else "Manul Home as a regular Home screen, no kiosk",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Switch(
                                        checked = ManulHomeLauncher.regularSwitchOn(preferences),
                                        colors = manulSwitchColors(),
                                        onCheckedChange = { checked ->
                                            try {
                                                ManulHomeLauncher.setRegularLauncher(context, preferences, checked)
                                            } catch (failure: SecurityException) {
                                                error = strings.policyFailed(failure.localizedMessage.orEmpty())
                                            } catch (failure: IllegalStateException) {
                                                error = strings.policyFailed(failure.localizedMessage.orEmpty())
                                            }
                                        },
                                    )
                                }
                                // Optional only: downloading/installing the
                                // separate launcher is the user's choice,
                                // never automatic and never required.
                                var homeUpdateMessage by remember { mutableStateOf("") }
                                var homeUpdateChecked by remember { mutableStateOf("") }
                                LaunchedEffect(Unit) {
                                    // Automatic update check for Manul
                                    // Home, only if it is installed.
                                    val installed = HomeUpdater.installedHomeVersion(context)
                                    if (installed != null && HomeUpdater.homeIsStale(context)) {
                                        // Manul was updated alone: Home is
                                        // still the old build, so its side
                                        // menu/drawer are old code. Say so
                                        // plainly; the button below updates
                                        // Home itself inside the phone.
                                        homeUpdateChecked = if (hebrew) {
                                            "מסך הבית בגרסה ישנה ($installed) ולא התעדכן עם מנעול. לחצו על הורדת מסך הבית כדי לעדכן גם אותו."
                                        } else {
                                            "Manul Home is an older build ($installed) and did not update with Manul. Use the Manul Home download button to update it too."
                                        }
                                    } else if (installed != null) {
                                        val latest = kotlinx.coroutines.withContext(
                                            kotlinx.coroutines.Dispatchers.IO,
                                        ) { HomeUpdater.latest() }
                                        homeUpdateChecked = when {
                                            latest == null -> if (hebrew) {
                                                "מסך הבית מותקן ($installed); לא נמצא עדכון."
                                            } else "Manul Home $installed; no update found."
                                            latest.tag.substringAfterLast('.') ==
                                                installed.substringAfterLast('.') ->
                                                if (hebrew) "מסך הבית מעודכן ($installed)."
                                                else "Manul Home is up to date ($installed)."
                                            else -> if (hebrew) {
                                                "יש עדכון למסך הבית: ${latest.tag} (מותקן $installed)."
                                            } else "Manul Home update: ${latest.tag}."
                                        }
                                    }
                                }
                                if (homeUpdateChecked.isNotBlank()) {
                                    Text(homeUpdateChecked, style = MaterialTheme.typography.bodySmall)
                                }
                                if (homeUpdateMessage.isNotBlank()) {
                                    Text(homeUpdateMessage, style = MaterialTheme.typography.bodySmall)
                                }
                                val homeScope = rememberCoroutineScope()
                                OutlinedButton(
                                    onClick = {
                                        // Download + install inside the
                                        // phone; never opens GitHub.
                                        homeUpdateMessage = if (hebrew) {
                                            "מוריד את מסך הבית בתוך הטלפון…"
                                        } else "Downloading Manul Home…"
                                        homeScope.launch {
                                            homeUpdateMessage = kotlinx.coroutines.withContext(
                                                kotlinx.coroutines.Dispatchers.IO,
                                            ) { HomeUpdater.downloadAndInstall(context, hebrew) }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        if (hebrew) "הורדת לאונצ׳ר מסך הבית (אופציה)"
                                        else "Download Manul Home launcher (optional)",
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        try {
                                            ManulHomeLauncher.uninstallSeparateHome(context, preferences)
                                        } catch (failure: Exception) {
                                            error = strings.policyFailed(failure.localizedMessage.orEmpty())
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        if (hebrew) "הסרת מסך הבית בלבד (אישור מערכת)"
                                        else "Remove Manul Home only (system confirmation)",
                                    )
                                }
                            }
                        }
                        // Second space base-plus: clearly explained here
                        // inside Manul; outside, a neutral system user
                        // with an ordinary, unrevealing exit.
                        Card(
                            Modifier.fillMaxWidth(),
                            shape = ManulShapes.extraLarge,
                            colors = manulCardColors(),
                        ) {
                            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                                val secondSpaceScope = rememberCoroutineScope()
                                var secondSpaceTick by remember { mutableIntStateOf(0) }
                                var secondSpaceMessage by remember { mutableStateOf("") }
                                var confirmDeleteSecondSpace by remember { mutableStateOf(false) }
                                var secondSpacePassword by remember { mutableStateOf("") }
                                var confirmRecreateSecondSpace by remember { mutableStateOf(false) }
                                val secondSpace = remember(secondSpaceTick) {
                                    SecondSpace.status(context, preferences, adminComponent, hebrew)
                                }
                                Text(
                                    if (hebrew) "מרחב שני" else "Second space",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    secondSpace.message,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                if (secondSpaceMessage.isNotBlank()) {
                                    Text(secondSpaceMessage, style = MaterialTheme.typography.bodySmall)
                                }
                                if (secondSpace.currentUserId != 0) {
                                    Button(
                                        onClick = {
                                            secondSpaceMessage = SecondSpace.repairInside(
                                                context, adminComponent, hebrew,
                                            )
                                            secondSpaceTick++
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(if (hebrew) "התקנת מנעול ומסך בית כאן מבפנים" else "Install Manul and Home here from inside")
                                    }
                                    Button(
                                        onClick = {
                                            // switchBack sleeps between
                                            // logout retries: never on the
                                            // main thread.
                                            secondSpaceScope.launch {
                                                secondSpaceMessage =
                                                    kotlinx.coroutines.withContext(
                                                        kotlinx.coroutines.Dispatchers.IO,
                                                    ) {
                                                        SecondSpace.switchBack(
                                                            context, adminComponent, hebrew,
                                                        )
                                                    }
                                                secondSpaceTick++
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(if (hebrew) "חזרה למרחב הראשון" else "Back to first space")
                                    }
                                } else if (!secondSpace.exists) {
                                    Button(
                                        onClick = {
                                            secondSpaceScope.launch {
                                            secondSpaceMessage = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { SecondSpace.create(
                                                context, preferences, adminComponent, hebrew,
                                            ) }
                                            secondSpaceTick++
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(if (hebrew) "יצירת מרחב שני" else "Create second space")
                                    }
                                } else if (secondSpace.kind != SecondSpace.Kind.MANAGED) {
                                    // Legacy or unverified space: no entry
                                    // button at all, so nobody can walk
                                    // back into the trap. Data is left
                                    // untouched unless the user explicitly
                                    // confirms delete-and-recreate below.
                                    Button(
                                        onClick = { confirmRecreateSecondSpace = true },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            if (hebrew) "מחיקת הישן ויצירת מרחב מנוהל"
                                            else "Delete old and create managed space",
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { confirmDeleteSecondSpace = true },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(if (hebrew) "מחיקת המרחב השני בלבד" else "Delete second space only")
                                    }
                                } else {
                                    OutlinedTextField(
                                        value = secondSpacePassword,
                                        onValueChange = { secondSpacePassword = it },
                                        label = {
                                            Text(
                                                if (SecondSpace.hasPassword(preferences)) {
                                                    if (hebrew) "סיסמת המרחב השני" else "Second space password"
                                                } else if (hebrew) "קביעת סיסמה למרחב השני" else "Set second space password",
                                            )
                                        },
                                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    // Clear password flow: a separate
                                    // save/confirm button with success
                                    // or error, then entry. Entry is
                                    // never hidden behind install state:
                                    // Manul is already the manager
                                    // inside, with a return button, and
                                    // Home installs from inside.
                                    OutlinedButton(
                                        onClick = {
                                            // PBKDF2 hashing is IO/CPU work:
                                            // run it off the main thread.
                                            val entered = secondSpacePassword
                                            secondSpaceScope.launch {
                                                secondSpaceMessage =
                                                    kotlinx.coroutines.withContext(
                                                        kotlinx.coroutines.Dispatchers.IO,
                                                    ) {
                                                        when {
                                                            entered.length < 4 ->
                                                                if (hebrew) "הסיסמה קצרה מדי: לפחות 4 תווים." else "Password too short: at least 4 characters."
                                                            !SecondSpace.hasPassword(preferences) -> {
                                                                SecondSpace.setPassword(preferences, entered)
                                                                if (hebrew) "הסיסמה נשמרה. עכשיו לחץ מעבר למרחב השני." else "Password saved. Now tap switch."
                                                            }
                                                            SecondSpace.checkPassword(preferences, entered) ->
                                                                if (hebrew) "הסיסמה נכונה. עכשיו לחץ מעבר למרחב השני." else "Password correct. Now tap switch."
                                                            else ->
                                                                if (hebrew) "סיסמת המרחב השני שגויה." else "Wrong second space password."
                                                        }
                                                    }
                                                secondSpaceTick++
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            if (SecondSpace.hasPassword(preferences)) {
                                                if (hebrew) "אישור סיסמה" else "Confirm password"
                                            } else if (hebrew) "שמירת סיסמה" else "Save password",
                                        )
                                    }
                                    Button(
                                        onClick = {
                                            // One password check, on IO
                                            // (PBKDF2), then the switch on
                                            // IO too. Before, the main
                                            // thread hashed twice per tap.
                                            val entered = secondSpacePassword
                                            secondSpaceScope.launch {
                                                val verdict =
                                                    kotlinx.coroutines.withContext(
                                                        kotlinx.coroutines.Dispatchers.IO,
                                                    ) {
                                                        when {
                                                            entered.length < 4 -> false to
                                                                if (hebrew) "הסיסמה קצרה מדי: לפחות 4 תווים." else "Password too short: at least 4 characters."
                                                            !SecondSpace.hasPassword(preferences) -> {
                                                                SecondSpace.setPassword(preferences, entered)
                                                                true to
                                                                    if (hebrew) "הסיסמה נשמרה, עוברים למרחב השני להתקנה מבפנים…" else "Password saved, switching…"
                                                            }
                                                            !SecondSpace.checkPassword(preferences, entered) ->
                                                                false to
                                                                    if (hebrew) "סיסמת המרחב השני שגויה." else "Wrong second space password."
                                                            else -> true to
                                                                if (hebrew) "הסיסמה נכונה, עוברים למרחב השני…" else "Password correct, switching…"
                                                        }
                                                    }
                                                secondSpaceMessage = verdict.second
                                                if (verdict.first) {
                                                    secondSpaceMessage =
                                                        kotlinx.coroutines.withContext(
                                                            kotlinx.coroutines.Dispatchers.IO,
                                                        ) {
                                                            SecondSpace.switchTo(
                                                                context, preferences,
                                                                adminComponent, hebrew,
                                                            )
                                                        }
                                                }
                                                secondSpaceTick++
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            if (secondSpace.ready) {
                                                if (hebrew) "מעבר למרחב השני" else "Switch to second space"
                                            } else if (hebrew) "מעבר למרחב השני להתקנה מבפנים"
                                            else "Enter second space to install from inside",
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { confirmDeleteSecondSpace = true },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(if (hebrew) "מחיקת המרחב השני" else "Delete second space")
                                    }
                                }
                                if (confirmRecreateSecondSpace) {
                                    AlertDialog(
                                        onDismissRequest = { confirmRecreateSecondSpace = false },
                                        title = {
                                            Text(
                                                if (hebrew) "למחוק את המרחב הישן וליצור מנוהל?"
                                                else "Delete the old space and create a managed one?",
                                            )
                                        },
                                        text = {
                                            Text(
                                                if (hebrew) {
                                                    "כל האפליקציות, החשבונות והקבצים שבמרחב השני הישן " +
                                                        "יימחקו לצמיתות, ואי אפשר לבטל. המשתמש הראשי לא " +
                                                        "ייפגע. רק אם בטוח שאין שם שום דבר שצריך, לאשר. " +
                                                        "במקומו ייווצר מרחב שני חדש שבו מנעול היא המנהלת " +
                                                        "ויש כפתור חזרה."
                                                } else {
                                                    "Everything in the old second space will be permanently " +
                                                        "deleted. The primary user is not affected. A new " +
                                                        "managed space with a return button will be created."
                                                },
                                            )
                                        },
                                        confirmButton = {
                                            Button(onClick = {
                                                confirmRecreateSecondSpace = false
                                                secondSpaceScope.launch {
                                                secondSpaceMessage = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { SecondSpace.deleteAndRecreateManaged(
                                                    context, preferences, adminComponent, hebrew,
                                                ) }
                                                secondSpaceTick++
                                                }
                                            }) {
                                                Text(if (hebrew) "מחיקה ויצירה מחדש" else "Delete and recreate")
                                            }
                                        },
                                        dismissButton = {
                                            OutlinedButton(onClick = { confirmRecreateSecondSpace = false }) {
                                                Text(if (hebrew) "ביטול" else "Cancel")
                                            }
                                        },
                                    )
                                }
                                if (confirmDeleteSecondSpace) {
                                    AlertDialog(
                                        onDismissRequest = { confirmDeleteSecondSpace = false },
                                        title = {
                                            Text(if (hebrew) "למחוק את המרחב השני?" else "Delete second space?")
                                        },
                                        text = {
                                            Text(
                                                if (hebrew) {
                                                    "כל האפליקציות, החשבונות והקבצים שבמרחב השני יימחקו. " +
                                                        "המשתמש הראשי לא ייפגע. אי אפשר לבטל אחרי המחיקה."
                                                } else {
                                                    "Everything in the second space will be deleted."
                                                },
                                            )
                                        },
                                        confirmButton = {
                                            Button(onClick = {
                                                confirmDeleteSecondSpace = false
                                                secondSpaceScope.launch {
                                                secondSpaceMessage = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { SecondSpace.delete(
                                                    context, preferences, adminComponent, hebrew,
                                                ) }
                                                secondSpaceTick++
                                                }
                                            }) {
                                                Text(if (hebrew) "מחיקה" else "Delete")
                                            }
                                        },
                                        dismissButton = {
                                            OutlinedButton(onClick = { confirmDeleteSecondSpace = false }) {
                                                Text(if (hebrew) "ביטול" else "Cancel")
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        // Every mode is a separate switch (regular
                        // launcher above included): turning one on or
                        // off never cancels another. The foreground is
                        // the scheduled mode, else the last manual mode
                        // turned on; turning it off returns underneath.
                        val modes = buildList {
                            if (consoleModeOptionVisible) add(Triple(ManulHomeLauncher.CONSOLE_ENABLED, if (hebrew) "מצב קונסולה (Manul Console)" else "Console mode", ManulHomeLauncher.MODE_CONSOLE))
                            if (singleKioskOptionVisible) add(Triple(ManulHomeLauncher.SINGLE_KIOSK_ACTIVE, if (hebrew) "קיוסק לאפליקציה או אתר בודד" else "Single-app or website kiosk", ManulHomeLauncher.MODE_SINGLE))
                            if (multiKioskOptionVisible) add(Triple(ManulHomeLauncher.MULTI_KIOSK_ACTIVE, if (hebrew) "קיוסק לכמה אפליקציות" else "Multi-app kiosk", ManulHomeLauncher.MODE_MULTI))
                        }
                        modes.forEach { (key, title, modeName) ->
                            // Each switch shows its own mode only: its
                            // manual flag, or this mode running from
                            // time management. Another mode being
                            // foreground does not turn this switch off.
                            val scheduledMode = preferences.getString(
                                ManulHomeLauncher.SCHEDULED_HOME_MODE, null,
                            )
                            val scheduledName = when (modeName) {
                                ManulHomeLauncher.MODE_SINGLE -> "SINGLE_KIOSK"
                                ManulHomeLauncher.MODE_MULTI -> "MULTI_KIOSK"
                                else -> "CONSOLE"
                            }
                            // Switch = this manual mode only. A scheduled
                            // layer above it is shown as its own note and
                            // is never cancelled by this switch.
                            val enabled = preferences.getBoolean(key, false)
                            val scheduledActive = scheduledMode == scheduledName
                            // Tapping the mode card itself (not just the
                            // button below) opens that mode's options
                            // menu: floating-menu icons, wallpapers and
                            // apps. The switch still only turns the mode
                            // on/off and consumes its own taps.
                            val openModeOptions = {
                                page = when (key) {
                                    ManulHomeLauncher.CONSOLE_ENABLED -> "settings"
                                    ManulHomeLauncher.SINGLE_KIOSK_ACTIVE -> "single"
                                    else -> "multi"
                                }
                            }
                            Card(
                                Modifier.fillMaxWidth()
                                    .clickable { openModeOptions() }
                                    .controllerActivation { openModeOptions() }
                                    .stageNineFocusRing().focusable(),
                                shape = ManulShapes.extraLarge,
                                colors = manulCardColors(),
                            ) {
                                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(title, style = MaterialTheme.typography.titleMedium)
                                            Text(
                                                when {
                                                scheduledActive && hebrew -> "פעיל עכשיו מניהול זמנים"
                                                scheduledActive -> "Now active from time management"
                                                hebrew -> "לחץ לפתיחת אפשרויות המצב"
                                                else -> "Tap to open this mode's options"
                                            },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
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
                                    OutlinedButton(
                                        onClick = { openModeOptions() },
                                        modifier = Modifier.fillMaxWidth()
                                            .controllerActivation { openModeOptions() }
                                            .stageNineFocusRing().focusable(),
                                    ) { Text(label) }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Edge/top gestures open only the floating menu (below), never a
        // legacy shade with direct settings/exit. In a restricted
        // kiosk-PIN session there are no shade gestures at all.
        if (!kioskSettingsOnly && preferences.getBoolean(LEFT_EDGE_SHADE, false)) {
            Box(
                Modifier.align(Alignment.CenterStart).width(18.dp).fillMaxHeight()
                    .pointerInput(settingsRevision) {
                        var dragAmount = 0f
                        detectHorizontalDragGestures(
                            onHorizontalDrag = { _, amount -> dragAmount += amount },
                            onDragEnd = {
                                if (dragAmount > 44f) floatingExpandRequest++
                                dragAmount = 0f
                            },
                            onDragCancel = { dragAmount = 0f },
                        )
                    },
            )
        }
        if (!kioskSettingsOnly && preferences.getBoolean(TOP_EDGE_SHADE, true)) {
            Box(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().height(14.dp)
                    .pointerInput(settingsRevision) {
                        var dragAmount = 0f
                        detectVerticalDragGestures(
                            onVerticalDrag = { _, amount -> dragAmount += amount },
                            onDragEnd = {
                                if (dragAmount > 44f) floatingExpandRequest++
                                dragAmount = 0f
                            },
                            onDragCancel = { dragAmount = 0f },
                        )
                    },
            )
        }
        if (!kioskSettingsOnly) {
            // Admin menu is ALWAYS composed here, even if every edge
            // gesture is off: gestures are shortcuts, never the only
            // way for an admin to reach Settings/Safe-exit.
            KioskFloatingMenu(
                preferences = preferences,
                hebrew = hebrew,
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
                onWifi = { radioPanel = "wifi" },
                onBluetooth = { radioPanel = "bluetooth" },
                onOpenKioskSettings = { page = "settings" },
                onOpenMainSettings = onOpenSettings,
                showTopSettingsGear = true,
                showFloatingPill = true,
                expandRequest = floatingExpandRequest,
                exitRequest = floatingExitRequest,
            )
        }
        when (radioPanel) {
            "wifi" -> ManulWifiPopupDialog(preferences, hebrew, onClose = { radioPanel = null }, onSafeExit = { radioPanel = null; floatingExitRequest++ })
            "bluetooth" -> ManulBluetoothPopupDialog(
                hebrew,
                onClose = { radioPanel = null },
                onSafeExit = { radioPanel = null; floatingExitRequest++ },
            )
        }
        ManulPairingPrompt(hebrew)
        error?.let { message ->
            AlertDialog(
                onDismissRequest = { error = null },
                title = { Text(strings.errorTitle) },
                text = { Text(message) },
                confirmButton = { TextButton(onClick = { error = null }) { Text(strings.close) } },
            )
        }
        if (homeRoleNotice) {
            AlertDialog(
                onDismissRequest = { homeRoleNotice = false },
                title = { Text(if (hebrew) "נדרש אישור מסך בית" else "Home app approval needed") },
                text = {
                    Text(
                        if (hebrew) {
                            "מנעול לא אושרה כאפליקציית הבית, ולכן המצב לא הופעל. " +
                                "אפשר לאשר עכשיו, או בכל זמן בהגדרות > לאונצ'ר ומצבי קיוסק > בחירת מנעול כמסך בית, " +
                                "וגם בהגדרות > כל ההרשאות והגדרות החובה > מסך בית (לאונצ'ר)."
                        } else {
                            "Manul was not approved as the Home app, so the mode stayed off. " +
                                "Approve now, or any time in Settings > Launcher & kiosk modes > Choose Manul as Home app, " +
                                "or Settings > All required permissions & settings > Home app (launcher)."
                        },
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        homeRoleNotice = false
                        try {
                            ManulHomeLauncher.requestHomeRole(context)
                        } catch (failure: IllegalStateException) {
                            error = strings.policyFailed(failure.localizedMessage.orEmpty())
                        }
                    }) { Text(if (hebrew) "אישור מנעול כמסך בית" else "Approve Manul as Home") }
                },
                dismissButton = {
                    TextButton(onClick = { homeRoleNotice = false }) { Text(strings.close) }
                },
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
    filter: Int,
    onFilter: (Int) -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
    googleAccountEmail: String = "",
    onConnectGoogleAccount: () -> Unit = {},
    showCategories: Boolean = true,
) {
    // Clean, small console top row (physical sides, forced LTR so it stays
    // put in Hebrew too): left = only the two categories All / Games;
    // right, from the edge inward = Google account, settings, search.
    // Nothing else lives up here: Wi-Fi, Bluetooth and every other control
    // belong in Settings and in the floating menu only. The drawer hides
    // the categories (showCategories = false): just the app list there.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp).focusGroup(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showCategories) LauncherCategoryTabs(strings.hebrew, filter, onFilter)
            Spacer(Modifier.weight(1f))
            Icon(
                Icons.Default.Search,
                contentDescription = strings.searchApps,
                tint = ManulPalette.text.copy(alpha = 0.75f),
                modifier = Modifier.size(22.dp).clip(CircleShape)
                    .controllerActivation(onSearch).stageNineFocusRing()
                    .clickable { onSearch() }.focusable(),
            )
            Spacer(Modifier.width(16.dp))
            Icon(
                Icons.Default.Settings,
                contentDescription = if (strings.hebrew) "הגדרות" else "Settings",
                tint = ManulPalette.text.copy(alpha = 0.75f),
                modifier = Modifier.size(22.dp).clip(CircleShape)
                    .controllerActivation(onSettings).stageNineFocusRing()
                    .clickable { onSettings() }.focusable(),
            )
            Spacer(Modifier.width(16.dp))
            // Google account at the right edge: avatar initial when
            // connected, "G" to connect otherwise.
            Box(
                Modifier.size(30.dp).clip(CircleShape)
                    .background(
                        if (googleAccountEmail.isNotBlank()) ManulPalette.steelLight
                        else ManulPalette.text.copy(alpha = 0.16f),
                    )
                    .controllerActivation(onConnectGoogleAccount).stageNineFocusRing()
                    .clickable { onConnectGoogleAccount() }.focusable(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    googleAccountEmail.firstOrNull()?.uppercase() ?: "G",
                    color = ManulPalette.text,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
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
                border = BorderStroke(1.5.dp, ManulPalette.border),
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
                        "${if (app.packageName in pinnedApps) "★" else "☆"} ${if (usePlayStationGlyphs) "△" else "Y"}",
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
            if (hebrew) "בחר לכל אפליקציה היכן היא תופיע בלאונצ׳ר הקונסולה בלבד: בתפריט הכול, בתפריט משחקים, או בכלום (מוסתרת משני התפריטים). ברירת המחדל היא הכול. חיפוש הקונסולה מחפש רק בתפריט הנוכחי. מצבי הקיוסק אינם מושפעים."
            else "Choose where each app appears in the console launcher only: the All menu, the Games menu, or None (hidden from both). Default is All. Console search searches only the current menu. Kiosk modes are not affected.",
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
                        modifier = Modifier.weight(1f),
                    )
                    if (app.hidden) HiddenAppBadge(hebrew)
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
    onOpenDrawer: () -> Unit = {},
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
    onSelect: (LauncherApp) -> Unit = {},
    strings: StageNineStrings,
) {
    // Console home: real wallpaper image behind (drawn by the caller),
    // one horizontal row of large rounded
    // tiles with the apps' real icons. Top bar (physical sides): left =
    // only the two menus "All" / "Games"; right, from the edge inward =
    // Google account, settings, search. Nothing else up top: Wi-Fi,
    // Bluetooth and the rest live in Settings and the floating menu.
    var focusedPackage by remember(selectedPackage) { mutableStateOf(selectedPackage) }
    val featured = apps.firstOrNull { it.packageName == focusedPackage }
        ?: apps.firstOrNull { it.packageName == selectedPackage }
        ?: apps.firstOrNull()
    Box(modifier.fillMaxSize()) {
        // Top bar. Forced LTR so the physical sides stay as specified in
        // Hebrew too: menus on the left, Google/settings/search on the right.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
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
                        style = MaterialTheme.typography.titleSmall,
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
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Spacer(Modifier.weight(1f))
                // Standard app-drawer affordance; app ordering is managed
                // only from the dedicated assignments list, never here.
                Icon(
                    Icons.Default.Menu,
                    contentDescription = if (hebrew) "מגירת אפליקציות" else "App drawer",
                    tint = ManulPalette.text.copy(alpha = 0.85f),
                    modifier = Modifier.size(24.dp).clip(CircleShape)
                        .clickable { onOpenDrawer() }.focusable(),
                )
                Spacer(Modifier.width(14.dp))
                // Right, from the edge inward: Google, settings, search.
                Icon(
                    Icons.Default.Search,
                    contentDescription = if (hebrew) "חיפוש אפליקציות" else "Search apps",
                    tint = if (searchOpen) ManulPalette.text else ManulPalette.text.copy(alpha = 0.75f),
                    modifier = Modifier.size(22.dp)
                        .clip(CircleShape).clickable { onToggleSearch() }.focusable(),
                )
                Spacer(Modifier.width(16.dp))
                // Google account, same connection as the Updates Center:
                // avatar initial when connected, "G" to connect otherwise.
                Box(
                    Modifier.size(30.dp).clip(CircleShape)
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
                                            onSelect(app)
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
                            Spacer(Modifier.height(6.dp))
                            if (focused) {
                                Button(
                                    onClick = { onLaunch(app) },
                                    modifier = Modifier.height(36.dp).focusable(),
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 18.dp, vertical = 4.dp),
                                ) { Text(if (hebrew) "כניסה" else "Enter") }
                            } else {
                                Spacer(Modifier.height(36.dp))
                            }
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
    // Keyed by package: produceState does not reset its value when keys
    // change, so a reused list slot kept the previous app's icon (and the
    // null check then never loaded the new one) — wrong icons sometimes.
    var icon by remember(app.packageName) {
        mutableStateOf(launcherIconBitmapCache[app.packageName])
    }
    LaunchedEffect(app.packageName) {
        if (icon == null) {
            icon = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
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
    preferences: SharedPreferences,
    checkboxMode: Boolean,
    controlsOnRight: Boolean,
    apps: List<LauncherApp>,
    selectedPackage: String,
    onSelectApp: (String) -> Unit,
    websiteUrl: String,
    onWebsiteUrl: (String) -> Unit,
    onStartWebsite: () -> Unit,
    onStartApp: () -> Unit,
    onEndLockTask: () -> Unit,
    hebrew: Boolean,
    strings: StageNineStrings,
) {
    var appSearch by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(strings.singleKiosk, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        // No All/Games categories in single-app kiosk (console only):
        // the picker below is just the full searchable app list.
        Text(strings.kioskDisclosure, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            if (hebrew) {
                "בקיוסק אפליקציה אחת יש רק את האפליקציה שנבחרה ואת הלחצנים שנבחרו למצב הזה. שום אפליקציה אחרת לא מוסתרת ולא מושבתת בגלל המצב; חסימות רגילות ממשיכות כרגיל."
            } else {
                "Single-app kiosk contains only the chosen app and the buttons chosen for this mode. No other app is hidden or disabled by the mode; regular blocks continue as usual."
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
        var showSingleFloatingIcons by remember { mutableStateOf(false) }
        var singleFloatingRevision by remember { mutableIntStateOf(0) }
        val singleFloatingCount = remember(singleFloatingRevision) {
            enabledKioskFloatingIcons(preferences, ManulHomeLauncher.MODE_SINGLE).size
        }
        OutlinedButton(
            onClick = { showSingleFloatingIcons = true },
            modifier = Modifier.fillMaxWidth().stageNineFocusRing().focusable(),
        ) {
            Text(
                if (hebrew) "כפתורים בתוך קיוסק אפליקציה אחת ($singleFloatingCount פעילים)"
                else "Buttons inside single-app kiosk ($singleFloatingCount on)",
            )
        }
        if (showSingleFloatingIcons) {
            FloatingIconsDraftDialog(
                preferences = preferences,
                hebrew = hebrew,
                checkboxMode = checkboxMode,
                controlsOnRight = controlsOnRight,
                detail = if (hebrew) "יופיע רק בתוך קיוסק אפליקציה אחת."
                else "Appears only inside single-app kiosk.",
                onDismiss = { showSingleFloatingIcons = false },
                onCommitted = { singleFloatingRevision++ },
                mode = ManulHomeLauncher.MODE_SINGLE,
            )
        }
        Text(
            if (hebrew) "בחירת האפליקציה לקיוסק" else "Choose the kiosk app",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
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
                    if (app.hidden) {
                        Spacer(Modifier.width(6.dp))
                        HiddenAppBadge(hebrew)
                    }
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
    var showApprovedApps by remember { mutableStateOf(false) }
    var selectedWallpaper by remember(preferences) {
        mutableIntStateOf(
            if (preferences.getString("stage9_custom_wallpaper_uri", null).isNullOrBlank()) {
                Math.floorMod(preferences.getInt("stage9_wallpaper", 0), MANUL_WALLPAPER_COUNT)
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
        // Approved apps are chosen here, at the top of this mode's panel:
        // only apps switched on in this list appear in the multi-app
        // kiosk. (Console assignment and single-app choice live in their
        // own panels and do not affect this list.)
        Text(
            if (hebrew) "אפליקציות מאושרות לקיוסק" else "Approved apps for this kiosk",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        OutlinedButton(
            onClick = { showApprovedApps = true },
            modifier = Modifier.fillMaxWidth().controllerActivation { showApprovedApps = true }
                .stageNineFocusRing().focusable(),
        ) {
            Text(
                if (hebrew) "הוספת אפליקציות מאושרות (${selectedApps.size} נבחרו)"
                else "Add approved apps (${selectedApps.size} selected)",
            )
        }
        if (showApprovedApps) {
            AlertDialog(
                onDismissRequest = { showApprovedApps = false },
                title = { Text(if (hebrew) "אפליקציות מאושרות" else "Approved apps") },
                text = {
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 560.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            if (hebrew) "רק אפליקציה שהופעלה כאן תופיע בקיוסק לכמה אפליקציות."
                            else "Only apps switched on here appear in the multi-app kiosk.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        OutlinedTextField(
                            value = appSearch,
                            onValueChange = { appSearch = it },
                            label = { Text(strings.searchApps) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        apps.filter {
                            it.label.contains(appSearch, true) ||
                                it.packageName.contains(appSearch, true)
                        }.forEach { app ->
                            MultiAppChoice(
                                app = app,
                                checked = app.packageName in selectedApps,
                                checkboxMode = checkboxMode,
                                modifier = Modifier.fillMaxWidth(),
                                hebrew = hebrew,
                                onCheckedChange = { checked ->
                                    onSelectedApps(
                                        if (checked) selectedApps + app.packageName
                                        else selectedApps - app.packageName,
                                    )
                                },
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showApprovedApps = false }) {
                        Text(if (hebrew) "סיום" else "Done")
                    }
                },
            )
        }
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
        // Floating-menu icons for this mode: chosen here, before entering
        // the multi-app kiosk. Only icons switched ON appear in the
        // floating menu inside the mode.
        var showFloatingIcons by remember { mutableStateOf(false) }
        var floatingIconsRevision by remember { mutableIntStateOf(0) }
        val enabledFloatingCount = remember(floatingIconsRevision) {
            enabledKioskFloatingIcons(preferences, ManulHomeLauncher.MODE_MULTI).size
        }
        Text(
            if (hebrew) "אייקונים בתפריט הצף" else "Floating-menu icons",
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            if (hebrew) "רק אייקון שהופעל כאן ייכנס אוטומטית לתפריט הצף בתוך מצב הקיוסק. מה שלא הופעל לא יופיע."
            else "Only icons switched on here are added automatically to the floating menu inside the kiosk. Anything left off never appears.",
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
            FloatingIconsDraftDialog(
                preferences = preferences,
                hebrew = hebrew,
                checkboxMode = checkboxMode,
                controlsOnRight = true,
                detail = strings.quickTileVisibilityDetail,
                onDismiss = { showFloatingIcons = false },
                onCommitted = { floatingIconsRevision++ },
                mode = ManulHomeLauncher.MODE_MULTI,
            )
        }
        Text(if (hebrew) "טפטים מובנים" else "Built-in wallpapers", style = MaterialTheme.typography.titleMedium)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items((0 until MANUL_WALLPAPER_COUNT).toList()) { index ->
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
        if (selectedWallpaper == -1) {
            OutlinedButton(
                onClick = {
                    preferences.edit().remove("stage9_custom_wallpaper_uri").apply()
                    selectedWallpaper = Math.floorMod(
                        preferences.getInt("stage9_wallpaper", 0), MANUL_WALLPAPER_COUNT,
                    )
                },
                modifier = Modifier.fillMaxWidth().stageNineFocusRing().focusable(),
            ) {
                Text(
                    if (hebrew) "הסרת תמונת הרקע המותאמת"
                    else "Remove custom wallpaper image",
                )
            }
        }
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
                    hebrew = hebrew,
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


/**
 * Floating-menu icon picker as a draft: toggles change only local state
 * until Done commits them in one editor transaction; dismissing the
 * dialog discards the draft instead of half-applying it.
 */
@Composable
internal fun FloatingIconsDraftDialog(
    preferences: SharedPreferences,
    hebrew: Boolean,
    checkboxMode: Boolean,
    controlsOnRight: Boolean,
    detail: String,
    onDismiss: () -> Unit,
    onCommitted: () -> Unit = {},
    mode: String? = null,
) {
    val context = LocalContext.current
    var draft by remember(preferences, mode) {
        mutableStateOf(
            kioskFloatingIcons.associate {
                it.key to isKioskFloatingIconEnabled(preferences, mode, it.key)
            },
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (hebrew) "אייקונים בתפריט הצף" else "Floating-menu icons")
        },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    if (hebrew) "הפעילו רק את מה שיופיע בתפריט הצף בתוך המצב. השינויים חלים רק באישור."
                    else "Switch on only what should appear in the floating menu inside the mode. Changes apply only on Done.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                // Grant pre-check, before entering the kiosk: tiles
                // Android would refuse are warned about here and stay
                // hidden in the shade until the grant exists.
                val tileGrants = remember(context) { readKioskTileGrants(context) }
                if (kioskFloatingIcons.any {
                        kioskTileMissingGrant(it.key, tileGrants) ==
                            KioskTileGrant.INSTALLER_WRITE_SECURE
                    }
                ) {
                    Text(
                        kioskTileInstallerHint(hebrew),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                kioskFloatingIcons.forEach { item ->
                    val checked = draft[item.key] == true
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { draft = draft + (item.key to !checked) }
                            .stageNineFocusRing().focusable()
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (controlsOnRight) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    if (hebrew) item.titleHe else item.titleEn,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                kioskTileMissingGrant(item.key, tileGrants)?.let { grant ->
                                    Text(
                                        "⚠ " + kioskTileGrantLabel(grant, hebrew) +
                                            if (kioskTileHiddenInShade(grant)) {
                                                if (hebrew) " — לא יופיע בתפריט" else " — hidden in the menu"
                                            } else {
                                                ""
                                            },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                        val onChange: (Boolean) -> Unit = { draft = draft + (item.key to it) }
                        if (checkboxMode) {
                            Checkbox(
                                checked, onChange,
                                modifier = Modifier.stageNineFocusRing().focusable(),
                            )
                        } else {
                            Switch(
                                checked, onChange,
                                modifier = Modifier.stageNineFocusRing().focusable(),
                                colors = manulSwitchColors(),
                            )
                        }
                        if (!controlsOnRight) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    if (hebrew) item.titleHe else item.titleEn,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                kioskTileMissingGrant(item.key, tileGrants)?.let { grant ->
                                    Text(
                                        "⚠ " + kioskTileGrantLabel(grant, hebrew) +
                                            if (kioskTileHiddenInShade(grant)) {
                                                if (hebrew) " — לא יופיע בתפריט" else " — hidden in the menu"
                                            } else {
                                                ""
                                            },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val editor = preferences.edit()
                draft.forEach { (key, enabled) ->
                    editor.putBoolean(kioskFloatingIconKey(mode, key), enabled)
                }
                if (editor.commit()) {
                    onCommitted()
                    onDismiss()
                } else {
                    android.widget.Toast.makeText(
                        context,
                        if (hebrew) "לא ניתן לשמור את האייקונים." else "Could not save the icons.",
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                }
            }) {
                Text(if (hebrew) "סיום" else "Done")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (hebrew) "ביטול" else "Cancel")
            }
        },
    )
}

@Composable
private fun MultiAppChoice(
    app: LauncherApp,
    checked: Boolean,
    checkboxMode: Boolean,
    modifier: Modifier,
    hebrew: Boolean = true,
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
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(app.label, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            if (app.hidden) HiddenAppBadge(hebrew)
        }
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
    multiEdgeAppSettingsVisible: Boolean = false,
    approvedMultiApps: List<LauncherApp> = emptyList(),
    // Restricted kiosk-PIN session: mode switches are hidden entirely,
    // not merely disabled, so the PIN can never change the mode.
    restricted: Boolean = false,
    onEditHomeApps: () -> Unit,
    onOpenAppAssignments: () -> Unit = {},
    onConsoleEnabled: (Boolean) -> Unit,
    selectedWallpaper: Int,
    onWallpaper: (Int) -> Unit,
    customWallpaperUri: String?,
    onCustomWallpaper: (String?) -> Unit,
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
    var statusDisabled by remember { mutableStateOf(preferences.getBoolean(STATUS_BAR_DISABLED, false)) }
    var showMultiEdgeAppPicker by remember { mutableStateOf(false) }
    var multiEdgeAppEnabled by remember { mutableStateOf(preferences.getBoolean(MULTI_EDGE_APP_ENABLED, false)) }
    var multiEdgeAppPackage by remember { mutableStateOf(preferences.getString(MULTI_EDGE_APP_PACKAGE, "").orEmpty()) }
    val audio = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
    val maxVolume = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    var volume by remember {
        mutableFloatStateOf(audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) * 100f / maxVolume)
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(strings.kioskSettings, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (multiEdgeAppSettingsVisible && !restricted) {
            Text(
                if (hebrew) "מחווה מהצד הימני" else "Right-edge gesture",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                if (hebrew) "החלקה פנימה מהקצה הימני במסך הקיוסק מרובה האפליקציות תפתח את האפליקציה שנבחרה." else "Swipe inward from the right edge in the multi-app kiosk to open the selected app.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (hebrew) "הפעלת מחווה" else "Enable gesture", Modifier.weight(1f))
                StageNineToggleControl(multiEdgeAppEnabled, checkboxMode) { enabled ->
                    multiEdgeAppEnabled = enabled
                    preferences.edit().putBoolean(MULTI_EDGE_APP_ENABLED, enabled).apply()
                    onFeatureChanged()
                }
            }
            OutlinedButton(
                onClick = { showMultiEdgeAppPicker = true },
                enabled = approvedMultiApps.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                val selectedLabel = approvedMultiApps.firstOrNull { it.packageName == multiEdgeAppPackage }?.label
                Text(
                    selectedLabel?.let { if (hebrew) "אפליקציה למחווה: $it" else "Gesture app: $it" }
                        ?: if (hebrew) "בחירת אפליקציה למחווה" else "Choose gesture app",
                )
            }
            if (showMultiEdgeAppPicker) {
                AlertDialog(
                    onDismissRequest = { showMultiEdgeAppPicker = false },
                    title = { Text(if (hebrew) "בחירת אפליקציה למחווה" else "Choose gesture app") },
                    text = {
                        Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                            approvedMultiApps.forEach { app ->
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable {
                                            multiEdgeAppPackage = app.packageName
                                            preferences.edit().putString(MULTI_EDGE_APP_PACKAGE, app.packageName).apply()
                                            showMultiEdgeAppPicker = false
                                            onFeatureChanged()
                                        }
                                        .padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    LauncherAppIcon(app, Modifier.size(32.dp))
                                    Text(app.label, Modifier.weight(1f))
                                    if (multiEdgeAppPackage == app.packageName) Text("✓", color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { showMultiEdgeAppPicker = false }) {
                            Text(if (hebrew) "סגירה" else "Close")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            multiEdgeAppPackage = ""
                            preferences.edit().remove(MULTI_EDGE_APP_PACKAGE).apply()
                            showMultiEdgeAppPicker = false
                            onFeatureChanged()
                        }) { Text(if (hebrew) "ביטול בחירה" else "Clear selection") }
                    },
                )
            }
        }
        // Console apps live here, inside the console/kiosk settings panel
        // (not duplicated in general Settings): assignment to the console
        // menus, and which apps are pinned to the console Home row.
        Text(
            if (hebrew) "אפליקציות במצב קונסולה" else "Apps in console mode",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        OutlinedButton(onClick = onOpenAppAssignments, modifier = Modifier.fillMaxWidth()) {
            Text(
                if (hebrew) "הוספת אפליקציות ושיוך להכול / משחקים / כלום"
                else "Add apps and assign to All / Games / None",
            )
        }
        Text(
            if (hebrew) "סידור האפליקציות בתפריטי הקונסולה בלבד: הכול, משחקים או כלום."
            else "Arrange apps in the console menus only: All, Games, or None.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedButton(onClick = onEditHomeApps, modifier = Modifier.fillMaxWidth()) {
            Text(
                if (hebrew) "בחירת אפליקציות למסך הבית של הקונסולה"
                else "Choose apps for the console Home screen",
            )
        }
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
            enabledKioskFloatingIcons(preferences, ManulHomeLauncher.MODE_CONSOLE).size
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
            FloatingIconsDraftDialog(
                preferences = preferences,
                hebrew = hebrew,
                checkboxMode = checkboxMode,
                controlsOnRight = controlsOnRight,
                detail = strings.quickTileVisibilityDetail,
                onDismiss = { showFloatingIcons = false },
                onCommitted = { floatingIconsRevision++; onFeatureChanged() },
                mode = ManulHomeLauncher.MODE_CONSOLE,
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
        KioskToggle(
            preferences,
            checkboxMode,
            controlsOnRight,
            TOP_EDGE_SHADE,
            if (hebrew) "פתיחת התפריט הצף מהקצה העליון" else "Open floating menu from top edge",
            if (hebrew) "גרירה מהקצה העליון פותחת את התפריט הצף." else "Dragging from the top edge opens the floating menu.",
            default = true,
            onChanged = onFeatureChanged,
        )
        if (!restricted) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(strings.consoleEnabled, Modifier.weight(1f))
                StageNineToggleControl(consoleEnabled, checkboxMode, onConsoleEnabled)
            }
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
                    if (!enabled) {
                        // Turning the local switch off must always work,
                        // even after Device Owner was lost; otherwise the
                        // preference is stuck on forever. (Android's own
                        // shade state can then only be restored by an
                        // owner, which the disclosure already states.)
                        statusDisabled = false
                        preferences.edit().putBoolean(STATUS_BAR_DISABLED, false).apply()
                    } else {
                        onError(strings.ownerRequired)
                    }
                } else {
                    try {
                        // Launcher-only switch: save it, and apply it
                        // only while a launcher mode is active. Outside
                        // the launcher the regular status-bar guard
                        // governs, so this never disables the shade in
                        // regular use.
                        check(
                            preferences.edit()
                                .putBoolean(STATUS_BAR_DISABLED, enabled)
                                .commit(),
                        ) { "Could not save the status bar setting." }
                        statusDisabled = enabled
                        LauncherSettingsProfile.applyStatusBar(
                            context, preferences,
                            ManulHomeLauncher.isActive(preferences),
                        )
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
            items((0 until MANUL_WALLPAPER_COUNT).toList()) { index ->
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
        customWallpaperUri?.let {
            Text(strings.customWallpaperSelected, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(
                onClick = { onCustomWallpaper(null) },
                modifier = Modifier.fillMaxWidth().stageNineFocusRing().focusable(),
            ) {
                Text(
                    if (hebrew) "הסרת תמונת הרקע המותאמת"
                    else "Remove custom wallpaper image",
                )
            }
        }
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
            ManulHomeLauncher.exitForeground(context, preferences)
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
        Text(if (hebrew) "צא מהמצב הנוכחי וחזור למצב שמתחתיו" else "Exit current mode and return to the one underneath")
    }
}

@Composable
internal fun LockedWebTile(url: String, hebrew: Boolean, showHeader: Boolean = true, onBack: () -> Unit) {
    val context = LocalContext.current
    val strings = StageNineStrings(hebrew)
    // Live clock/battery header instead of values frozen at first
    // composition.
    var headerNow by remember { mutableStateOf(Date()) }
    var batteryLabel by remember { mutableStateOf("—") }
    DisposableEffect(context) {
        fun update(intent: Intent?) {
            headerNow = Date()
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            batteryLabel = if (level >= 0 && scale > 0) "${level * 100 / scale}%" else "—"
        }
        update(
            context.registerReceiver(
                null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ),
        )
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_BATTERY_CHANGED) update(intent)
                else headerNow = Date()
            }
        }
        val filter = android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
        }
        androidx.core.content.ContextCompat.registerReceiver(
            context, receiver, filter,
            androidx.core.content.ContextCompat.RECEIVER_EXPORTED,
        )
        onDispose { context.unregisterReceiver(receiver) }
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (showHeader) Row(
            Modifier.fillMaxWidth().padding(10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(url, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${DateFormat.getTimeInstance(DateFormat.SHORT).format(headerNow)} · $batteryLabel",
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
                    tag = url
                }
            },
            update = { webView ->
                // Without update, changing the locked URL kept showing
                // (and allowing) the previous site.
                if (webView.tag != url) {
                    val allowedOrigin = Uri.parse(url)
                    webView.webViewClient = object : WebViewClient() {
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
                    webView.tag = url
                    webView.loadUrl(url)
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

/** Internal vendor/system services are not user apps: keep them out of
 *  the drawer/search while keeping useful system apps (Settings,
 *  Phone, Camera, Gallery, Clock, Files, Play, browser...). */
internal fun isInternalSystemService(
    packageName: String,
    label: String,
    system: Boolean,
    category: Int,
): Boolean {
    if (!system) return false
    val pkg = packageName.lowercase()
    val useful = listOf(
        "com.android.settings", "com.android.dialer", "com.google.android.dialer",
        "com.android.contacts", "com.google.android.contacts", "com.android.camera",
        "com.google.android.googlecamera", "com.android.gallery", "com.google.android.apps.photos",
        "com.android.deskclock", "com.google.android.deskclock", "com.android.calendar",
        "com.google.android.calendar", "com.android.calculator", "com.google.android.calculator",
        "com.android.documentsui", "com.google.android.documentsui", "com.android.chrome",
        "com.android.vending", "com.android.mms", "com.google.android.apps.messaging",
        "com.miui.gallery", "com.android.camera2", "com.sec.android.app.camera",
        "com.samsung.android.dialer", "com.samsung.android.contacts",
        "com.android.soundrecorder", "com.android.fmradio", "com.android.browser",
        "com.google.android.apps.maps", "com.google.android.youtube",
        "com.android.stk", "com.android.simtoolkit",
    )
    if (useful.any { pkg == it || pkg.startsWith("$it.") }) return false
    val internalPrefixes = listOf(
        "com.mediatek.", "com.mtk.", "vendor.", "com.qualcomm.", "com.qti.",
        "com.android.internal", "com.sec.factory", "com.samsung.android.service.",
        "com.miui.analytics", "com.xiaomi.joyose", "com.android.cts",
        "com.android.shell", "com.android.providers.", "com.android.server.",
        "org.codeaurora.", "com.spreadtrum.", "com.unisoc.", "com.transsion.",
    )
    if (internalPrefixes.any { pkg.startsWith(it) }) return true
    val cleanLabel = label.trim()
    // Never hide a real launchable app for a short/uppercase label or
    // a missing label: only known vendor service names are internal.
    if (cleanLabel in setOf("MTK", "STNFC", "DTI", "NFC Service")) return true
    val internalWords = listOf(
        "factory", "engineer", "nvram", "cit test", "hardware test",
        "mmi test", "aging test", "debug logger", "log service",
    )
    if (internalWords.any { cleanLabel.lowercase().contains(it) }) return true
    return false
}


internal fun launcherApps(context: Context): List<LauncherApp> {
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    // MATCH_ALL keeps Device-Owner-hidden apps in Manul's own settings
    // catalog (marked hidden); actual Home/kiosk surfaces filter them out.
    val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.packageManager.queryIntentActivities(
            intent,
            PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()),
        )
    } else {
        @Suppress("DEPRECATION")
        context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
    }
    val hiddenRecords = manulHiddenAppRecords(context)
    val hiddenPackages = hiddenRecords.mapTo(mutableSetOf()) { it.packageName }
    val resolvedApps = resolved.mapNotNull { info ->
        val packageName = info.activityInfo?.packageName ?: return@mapNotNull null
        if (packageName == context.packageName) return@mapNotNull null
        val label = info.loadLabel(context.packageManager).toString()
        val appInfo = info.activityInfo.applicationInfo
        if (isInternalSystemService(
                packageName, label,
                appInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0,
                appInfo.category,
            )
        ) return@mapNotNull null
        LauncherApp(
            label,
            packageName,
            info.activityInfo.applicationInfo.category,
            info.activityInfo.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0,
            hidden = packageName in hiddenPackages,
        )
    }
    // Synthetic ledger rows keep launcher/kiosk settings able to show
    // and unhide an app even when PackageManager returns nothing for
    // it. Actual Home/console/kiosk surfaces filter hidden apps out.
    val hiddenApps = hiddenRecords.map { record ->
        LauncherApp(record.label, record.packageName, 0, false, hidden = true)
    }
    return (resolvedApps + hiddenApps)
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase(Locale.getDefault()) }
}

private fun stopKioskLock(
    activity: Activity?,
    strings: StageNineStrings,
    onError: (String) -> Unit,
) {
    if (activity == null) return
    if (!ManulHomeLauncher.stopLockTaskVerified(activity)) {
        onError(
            strings.policyFailed(
                if (strings.hebrew) "ההצמדה עדיין פעילה." else "Screen pinning is still active.",
            ),
        )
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
    // Settings must open the main system Settings screen, like the
    // shade gear does. Querying MAIN/LAUNCHER in com.android.settings
    // and taking firstOrNull can land on a sub-screen alias (Safety &
    // Emergency / emergency menu) instead of the app itself.
    // No setPackage: on Xiaomi the package-scoped ACTION_SETTINGS can
    // resolve to a sub-screen alias (Safety & Emergency). Unscoped, the
    // system resolves it exactly like the shade gear to main Settings.
    // CLEAR_TASK also drops a Settings task left on a sub-screen, which
    // SINGLE_TOP reuse kept bringing back as the "emergency menu".
    val settingsIntent = if (packageName == "com.android.settings" ||
        packageName.endsWith(".settings")
    ) {
        // Real main Settings component, never the first MAIN/LAUNCHER
        // alias (Safety & Emergency on some makers). Verify the
        // component exists and is enabled before using it.
        val candidates = listOf(
            ComponentName(packageName, "$packageName.Settings"),
            ComponentName(packageName, "$packageName.MainSettings"),
            ComponentName("com.android.settings", "com.android.settings.Settings"),
        )
        val mainComponent = candidates.firstOrNull { candidate ->
            runCatching {
                context.packageManager.getActivityInfo(candidate, 0).enabled
            }.getOrDefault(false)
        }
        if (mainComponent != null) {
            Intent(Intent.ACTION_MAIN).setComponent(mainComponent)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        } else {
            Intent(android.provider.Settings.ACTION_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
    } else null
    // Prefer Android's own launch intent (the real main activity);
    // the explicit query is only a fallback for alias-only apps.
    val launchIntent = settingsIntent
        ?: context.packageManager.getLaunchIntentForPackage(packageName)
        ?: explicit
        ?: (if (androidTvMode) context.packageManager.getLeanbackLaunchIntentForPackage(packageName) else null)
    if (launchIntent == null) { unavailable(); return }
    if (settingsIntent != null) {
        // flags already set above; do not add SINGLE_TOP task reuse
    } else if (context is Activity) {
        // Approved app opened from the launcher/settings foreground joins
        // that task where Android allows, so Back at its root returns to
        // Manul instead of escaping to the stock Home. Single-task apps
        // still get their own task; there the verified default-Home role
        // is what brings Home/gesture back to Manul.
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
    } else {
        launchIntent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED,
        )
    }
    try {
        val preferences = (context.applicationContext as? ManulApplication)?.securePreferences
        val lockTaskOptions = if (
            context is Activity && preferences != null &&
            ManulHomeLauncher.isActive(preferences) &&
            ManulHomeLauncher.isOwner(context)
        ) {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE)
                as android.app.admin.DevicePolicyManager
            if (packageName in dpm.getLockTaskPackages(manulAdminComponent(context))) {
                android.app.ActivityOptions.makeBasic()
                    .setLockTaskEnabled(true)
                    .toBundle()
            } else {
                null
            }
        } else {
            null
        }
        if (lockTaskOptions != null) {
            context.startActivity(launchIntent, lockTaskOptions)
        } else {
            context.startActivity(launchIntent)
        }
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

/**
 * Sets the torch and returns the resulting flashlight state, so callers can
 * assign the result directly: [enabled] on success, the previous state
 * (![enabled]) on failure. Returning plain `true` on success previously left
 * the UI state stuck "on" after switching the flashlight off, so the next tap
 * tried to switch it off again instead of on and some devices then reported
 * the flashlight as unavailable.
 */
internal fun setFlashlight(context: Context, enabled: Boolean, strings: StageNineStrings): Boolean {
    if (enabled && androidx.core.content.ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.CAMERA,
        ) != android.content.pm.PackageManager.PERMISSION_GRANTED
    ) {
        // Device/Profile Owner grants CAMERA silently; without ownership
        // the host screen requests it in context before calling here.
        runCatching { grantRuntimePermissionsIfOwner(context) }
    }
    val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
    // Prefer the rear flash; a front camera with a flash unit must not win
    // just because it is listed first.
    val flashCameraIds = cameraManager.cameraIdList.filter { id ->
        cameraManager.getCameraCharacteristics(id)
            .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
    }
    val cameraId = flashCameraIds.firstOrNull { id ->
        cameraManager.getCameraCharacteristics(id)
            .get(android.hardware.camera2.CameraCharacteristics.LENS_FACING) ==
            android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK
    } ?: flashCameraIds.firstOrNull() ?: run {
        if (enabled) {
            android.widget.Toast.makeText(context, strings.flashlightUnavailable, android.widget.Toast.LENGTH_LONG).show()
        }
        return !enabled
    }
    // A quick on/off/on can transiently fail with CAMERA_IN_USE while the
    // camera service releases the torch; retry once after a short pause
    // instead of reporting the flashlight as unavailable.
    var lastFailure: Exception? = null
    for (attempt in 0..1) {
        try {
            cameraManager.setTorchMode(cameraId, enabled)
            return enabled
        } catch (security: SecurityException) {
            lastFailure = security
            break
        } catch (cameraFailure: android.hardware.camera2.CameraAccessException) {
            lastFailure = cameraFailure
            val transient = cameraFailure.reason ==
                android.hardware.camera2.CameraAccessException.CAMERA_IN_USE ||
                cameraFailure.reason ==
                android.hardware.camera2.CameraAccessException.MAX_CAMERAS_IN_USE
            if (transient && attempt == 0) {
                try {
                    Thread.sleep(250)
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            } else {
                break
            }
        } catch (invalid: IllegalArgumentException) {
            lastFailure = invalid
            break
        }
    }
    QuickTileSupport.logFailure(
        context, "פנס", enabled,
        "setTorchMode נכשל (הרשאת מצלמה/מצלמה תפוסה/אין פלאש)",
        lastFailure,
    )
    if (enabled) {
        android.widget.Toast.makeText(
            context,
            strings.flashlightUnavailable,
            android.widget.Toast.LENGTH_LONG,
        ).show()
    }
    return !enabled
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
    "Aurora Lake", "Silk Waves", "Forest Waterfall", "Sunset Beach",
    "Snowy Mountain Night", "Autumn Lake", "Night Gold", "Rose Mist",
)
private val hebrewWallpaperNames = listOf(
    "אגם הזוהר", "גלי משי", "מפל ביער", "שקיעה בחוף",
    "הר מושלג בלילה", "אגם סתיו", "זהב לילה", "ורוד ערפל",
)

internal fun wallpaperName(index: Int, hebrew: Boolean = false): String {
    val names = if (hebrew) hebrewWallpaperNames else wallpaperNames
    return names[Math.floorMod(index, names.size)]
}

private fun wallpaperColor(index: Int): Color =
    wallpaperBaseColors[Math.floorMod(index, wallpaperBaseColors.size)]

// Eight built-in wallpapers, each a different colour family: six real
// images (aurora, silk, waterfall, sunset, snowy mountain, autumn) and
// two code gradients (night gold, rose mist). Legacy indices wrap by count.
// The photos ship as Base64 text assets (assets/wallpapers/*.b64.txt,
// JPEG 1024px) instead of binary drawable resources, so they can be
// pushed through text-only tooling; they are decoded once and cached.
private val wallpaperAssetNames = listOf(
    "manul_wallpaper_aurora_lake",
    "manul_wallpaper_silk_waves",
    "manul_wallpaper_waterfall",
    "manul_wallpaper_sunset_beach",
    "manul_wallpaper_snowy_mountain",
    "manul_wallpaper_autumn_lake",
)

private val wallpaperBitmapCache = HashMap<String, android.graphics.Bitmap?>()

private fun loadWallpaperBitmap(context: Context, assetName: String): android.graphics.Bitmap? =
    synchronized(wallpaperBitmapCache) {
        if (wallpaperBitmapCache.containsKey(assetName)) {
            wallpaperBitmapCache[assetName]
        } else {
            val bitmap = runCatching {
                val encoded = context.assets.open("wallpapers/$assetName.b64.txt")
                    .bufferedReader().use { it.readText() }
                val bytes = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT)
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()
            wallpaperBitmapCache[assetName] = bitmap
            bitmap
        }
    }

@Composable
internal fun ScenicWallpaper(index: Int, modifier: Modifier = Modifier) {
    val normalized = Math.floorMod(index, MANUL_WALLPAPER_COUNT)
    val context = LocalContext.current
    // Decode off the main thread: synchronous Base64/JPEG decode in
    // composition delayed the first launcher frame after boot. The
    // gradient below is the immediate placeholder.
    val bitmap by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(
        initialValue = null,
        normalized,
    ) {
        value = if (normalized < wallpaperAssetNames.size) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                loadWallpaperBitmap(context, wallpaperAssetNames[normalized])
            }
        } else {
            null
        }
    }
    val currentBitmap = bitmap
    if (currentBitmap != null) {
        Image(
            bitmap = currentBitmap.asImageBitmap(),
            contentDescription = null,
            modifier = modifier,
            contentScale = ContentScale.Crop,
        )
    } else {
        // Code gradients for indices 6/7, and a graceful fallback if a
        // photo asset ever fails to decode.
        val colors = when (normalized) {
            6 -> listOf(Color(0xFF2A2118), Color(0xFF4A3410), Color(0xFFB98A2E), Color(0xFF3A2A12))
            7 -> listOf(Color(0xFF3A1A4A), Color(0xFF7A3568), Color(0xFFD98AA6), Color(0xFFF2C4CE))
            else -> listOf(wallpaperColor(normalized), Color(0xFF1B2748))
        }
        Box(modifier.background(Brush.linearGradient(colors)))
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
    val leftEdge get() = if (hebrew) "פתיחת התפריט הצף מקצה שמאל" else "Open floating menu from left edge"
    val leftEdgeDetail get() = if (hebrew) "המחווה מופעלת רק כאשר ההגדרה פעילה." else "Enable the left-edge gesture."
    val tripleTap get() = if (hebrew) "הקשה משולשת בפינה העליונה" else "Triple-tap top corner"
    val tripleTapDetail get() = if (hebrew) "פותחת את התפריט הצף." else "Opens the floating menu."
    val consoleEnabled get() = if (hebrew) "הפעלת מצב קונסולה" else "Enable console mode"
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
    val wifi get() = if (hebrew) "Wi-Fi" else "Wi-Fi"
    val cellular get() = if (hebrew) "רשת סלולרית" else "Cellular"
    val location get() = if (hebrew) "מיקום" else "Location"
    val brightness get() = if (hebrew) "בהירות" else "Brightness"
    val killApp get() = if (hebrew) "סגירת אפליקציה" else "Kill app"
    val powerMenu get() = if (hebrew) "כיבוי / אתחול" else "Power / reboot"
    val doNotDisturb get() = if (hebrew) "נא לא להפריע" else "Do Not Disturb"
    val flashlightOn get() = if (hebrew) "הפעלת הפנס" else "Turn flashlight on"
    val flashlightOff get() = if (hebrew) "כיבוי הפנס" else "Turn flashlight off"
    val flashlightLabel get() = if (hebrew) "פנס" else "Flashlight"
    val flashlightUnavailable get() = if (hebrew) "לא ניתן להפעיל פנס במכשיר זה." else "Could not control the flashlight on this device."
    val flashlightPermissionDenied get() = if (hebrew) "נדרשת הרשאת מצלמה כדי להפעיל את הפנס." else "Camera permission is required to use the flashlight."
    val signalPermissionDenied get() = if (hebrew) "נדרשת הרשאת מצב הטלפון להצגת עוצמת האות הסלולרי." else "Phone permission is required to show cellular signal strength."
    val cellularLabel get() = if (hebrew) "סלולר" else "Cell"
    val ramCleaner get() = if (hebrew) "ניקוי RAM ואפליקציות רקע" else "RAM cleaner and background apps"
    val ramCleanerUnavailable get() = if (hebrew) "ניקוי RAM אינו זמין ללא הרשאות מערכת." else "RAM cleaning unavailable without system privileges."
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
    val quickTileVisibilityDetail get() = if (hebrew) "יופיע בתפריט הצף בתוך המצב." else "Appears in the floating menu inside the mode."
    val noApps get() = if (hebrew) "אין אפליקציות זמינות." else "No apps available."
    val pinned get() = if (hebrew) "נוסף למועדפים." else "Pinned."
    val unpinned get() = if (hebrew) "הוסר מהמועדפים." else "Unpinned."
    val selectedApp: (String) -> String = { "${selectedAppLabel}: $it" }
}
