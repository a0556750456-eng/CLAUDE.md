@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.manul.lock

import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kosherjava.zmanim.hebrewcalendar.HebrewDateFormatter
import com.kosherjava.zmanim.hebrewcalendar.JewishCalendar
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val CONSOLE_PINNED = "stage9_pinned_apps"


/**
 * Merge a reorder of currently visible apps into the saved home/drawer
 * order without dropping apps that are temporarily invisible (hidden or
 * suspended by a time schedule): each invisible app keeps its saved slot,
 * so it returns to exactly its place when the schedule releases it.
 * Drawer-only / dock / folder membership live in their own sets and are
 * likewise untouched by a schedule.
 */
internal fun mergeHomeOrderPreservingInvisible(
    savedOrder: List<String>,
    visibleReordered: List<String>,
): List<String> {
    val visible = visibleReordered.distinct()
    val visibleSet = visible.toSet()
    val queue = ArrayDeque(visible)
    val merged = savedOrder.distinct().map { pkg ->
        if (pkg in visibleSet) queue.removeFirst() else pkg
    }.toMutableList()
    merged += queue
    return merged
}

internal const val MULTI_HOME_APPS = "stage9_multi_home_apps"
internal const val MULTI_HOME_INITIALIZED = "stage9_multi_home_initialized"

/**
 * Explicit Home membership for the multi-app kiosk. An approved app is
 * on Home only if it was put there; being approved, hidden by a
 * schedule and released again, or reordered around never adds it.
 * Before this membership existed, Home was "approved minus drawer-only,
 * folder and dock", so the first run seeds membership from exactly
 * that set and preserves the existing layout.
 */
internal fun resolveHomeMembership(
    initialized: Boolean,
    savedHomeApps: Set<String>,
    approvedApps: Set<String>,
    drawerOnlyApps: Set<String>,
    folderMembers: Set<String>,
    dockApps: Set<String>,
): Set<String> = if (initialized) {
    savedHomeApps intersect approvedApps
} else {
    approvedApps - drawerOnlyApps - folderMembers - dockApps
}

@Composable
internal fun ManulHomeScreen(
    preferences: SharedPreferences,
    hebrew: Boolean,
    mode: String,
    // Settings/exit are reachable only through the floating menu's
    // password gate, which calls these after verification. There is no
    // direct onOpenSettings path from the launcher any more.
    onOpenKioskSettings: (restricted: Boolean) -> Unit,
    onOpenMainSettings: () -> Unit,
) {
    val context = LocalContext.current
    val layoutDirection = LocalLayoutDirection.current
    val strings = StageNineStrings(hebrew)
    var floatingExpandRequest by remember { mutableIntStateOf(0) }
    var floatingExpanded by remember { mutableStateOf(false) }
    var settingsRequest by remember { mutableIntStateOf(0) }
    var exitRequest by remember { mutableIntStateOf(0) }
    var radioPanel by remember { mutableStateOf<String?>(null) }
    var flashlightOn by remember { mutableStateOf(false) }
    val androidTv = preferences.getBoolean("stage9_android_tv_mode", false)
    var flashlightError by remember { mutableStateOf<String?>(null) }
    val flashlightPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            flashlightOn = setFlashlight(context, true, strings)
            if (!flashlightOn) flashlightError = strings.flashlightUnavailable
        } else {
            // A refusal must be visible, not a silent no-op.
            flashlightOn = false
            flashlightError = strings.flashlightPermissionDenied
        }
    }
    // Keyed on Unit, not flashlightOn: keying on the state re-ran onDispose
    // with the old "on" value right after the user switched the flashlight
    // off, issuing a redundant torch-off that some devices reject with an
    // error. Only leaving the screen turns a still-lit flashlight off.
    val flashlightOnNow by rememberUpdatedState(flashlightOn)
    DisposableEffect(Unit) {
        onDispose { if (flashlightOnNow) setFlashlight(context, false, strings) }
    }
    var homeSettingsRevision by remember { mutableIntStateOf(0) }
    DisposableEffect(preferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            homeSettingsRevision++
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val singleTarget = remember(homeSettingsRevision) {
        ManulHomeLauncher.effectiveSingleKioskTarget(preferences)
    }
    val singleUrl = remember(homeSettingsRevision) {
        preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_WEBSITE, null).orEmpty()
    }
    var openUrl by remember {
        mutableStateOf(if (mode == "single" && singleTarget.isBlank() && validLockedUrl(singleUrl)) singleUrl else null)
    }
    // The two categories (All / Games) exist in the console launcher
    // only, including its search drawer. Single-app kiosk, multi-app
    // kiosk and a locked website show their own approved list.
    // In single-app mode the locked website follows the saved selection;
    // in the other launchers openUrl is only a tile the user opened there.
    LaunchedEffect(mode, singleTarget, singleUrl) {
        if (mode == "single") {
            openUrl = if (singleTarget.isBlank() && validLockedUrl(singleUrl)) singleUrl else null
        }
    }
    BackHandler(enabled = openUrl != null && mode != "single") {
        openUrl = null
    }
    // System Back must not finish the Home activity and drop the user at
    // the stock Android home screen in any launcher mode. The multi-app
    // kiosk previously had no handler here (only the console did), so Back
    // escaped straight to the normal launcher even while the mode was on.
    // Back opens the floating menu's password gate instead of settings
    // directly; leaving still requires the master/kiosk password there.
    BackHandler(enabled = openUrl == null) {
        settingsRequest++
    }
    // Single locked website: Back must open the password gate, never
    // finish the Home activity and escape to the stock launcher.
    BackHandler(enabled = openUrl != null && mode == "single") {
        settingsRequest++
    }


    Box(
        Modifier.fillMaxSize().background(ManulPalette.navyDeep)
            .onPreviewKeyEvent { event ->
                if (event.nativeKeyEvent.action == android.view.KeyEvent.ACTION_DOWN &&
                    event.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_BUTTON_MODE
                ) {
                    floatingExpandRequest++
                    true
                } else false
            }
            .pointerInput(preferences, homeSettingsRevision) {
                // Gestures follow their settings here too: triple-tap
                // only when enabled in kiosk settings.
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
                            floatingExpandRequest++
                            taps = 0
                        }
                    }
                }
            }
            .pointerInput(preferences, homeSettingsRevision) {
                // The top-edge gesture is always available in launcher mode.
                var downwardDistance = 0f
                detectVerticalDragGestures(
                    onDragStart = { downwardDistance = 0f },
                    onVerticalDrag = { change, dragAmount ->
                        if (dragAmount > 0f) {
                            downwardDistance += dragAmount
                            if (downwardDistance >= 56.dp.toPx()) {
                                floatingExpandRequest++
                                downwardDistance = 0f
                            }
                            change.consume()
                        }
                    },
                    onDragEnd = { downwardDistance = 0f },
                    onDragCancel = { downwardDistance = 0f },
                )
            },
    ) {
        // In multi-app launcher mode the Poco layer draws our wallpaper
        // itself (or steps aside for the phone wallpaper in system mode).
        if (mode != "multi_home") HomeWallpaper(preferences)
        val url = openUrl
        Box(
            Modifier.fillMaxSize()
                .padding(top = if ((mode == "single" && url == null) || mode == "multi_home") 0.dp else 42.dp),
        ) {
        when {
            url != null -> LockedWebTile(
                url = url,
                hebrew = hebrew,
                showHeader = false,
                onBack = { if (mode != "single") openUrl = null },
            )
            mode == "single" -> SingleKioskBody(
                preferences, singleTarget, androidTv, strings, hebrew,
                onSettingsRequest = { settingsRequest++ },
                suppressRelaunch = floatingExpanded,
                websiteMode = singleTarget.isBlank() && validLockedUrl(singleUrl),
            )
            mode == "multi_home" -> PocoFullLauncher(
                preferences = preferences,
                hebrew = hebrew,
                androidTv = androidTv,
                strings = strings,
                onShade = { floatingExpandRequest++ },
                onSettingsRequest = { settingsRequest++ },
                onOpenUrl = { openUrl = it },
                // Kiosk surface, not the regular Home: approved apps
                // only everywhere, layout/settings locked. Rendering
                // the unrestricted regular launcher here was the
                // stacking the user saw.
                multiKiosk = true,
            )
            else -> ConsoleHome(
                preferences,
                hebrew,
                androidTv,
                strings,
                { radioPanel = it },
                { floatingExpandRequest++ },
                { settingsRequest++ },
            )
        }
        }
        if (url != null && mode != "single") {
            Text(
                "✕",
                Modifier.align(Alignment.BottomEnd).padding(16.dp)
                    .background(ManulPalette.navyDeep.copy(alpha = 0.67f), ManulShapes.large)
                    .clickable { openUrl = null }.padding(horizontal = 16.dp, vertical = 8.dp),
                color = ManulPalette.text,
            )
        }
        // No extra edge strip in multi kiosk: Poco's own side panel
        // owns both edges there, and this strip sat on top of it.
        if (mode != "multi_home") Box(
                Modifier.align(if (layoutDirection == LayoutDirection.Rtl) Alignment.CenterEnd else Alignment.CenterStart)
                    // Single-app kiosk: hug the extreme edge so the
                    // locked app's own edge buttons stay tappable.
                    .width(if (mode == "single") 7.dp else 18.dp).fillMaxHeight()
                    .pointerInput(homeSettingsRevision) {
                        var drag = 0f
                        detectHorizontalDragGestures(
                            onHorizontalDrag = { _, amount -> drag += amount },
                            onDragEnd = {
                                if (drag > 44f) floatingExpandRequest++
                                drag = 0f
                            },
                            onDragCancel = { drag = 0f },
                        )
                    },
        )
        if (mode != "multi_home") Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .height(if (mode == "single") 7.dp else 14.dp)
                .pointerInput(homeSettingsRevision) {
                    var drag = 0f
                    detectVerticalDragGestures(
                        onVerticalDrag = { _, amount -> drag += amount },
                        onDragEnd = {
                            if (drag > 44f) floatingExpandRequest++
                            drag = 0f
                        },
                        onDragCancel = { drag = 0f },
                    )
                },
        )
        // Floating quick-settings shade plus a top settings gear over every
        // launcher (console, single-app, multi-app). This is the only
        // shade: every edge/triple-tap/MODE/START gesture routes here via
        // expandRequest. The gear and shade settings/exit actions are
        // password-gated: master chooses kiosk or main settings and may
        // exit; kiosk PIN reaches only restricted kiosk settings, never
        // main settings or exit.
        if (mode != "multi_home") ManulStatusIndicators(
            hebrew = hebrew,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 6.dp),
        )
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
                    val target = !flashlightOn
                    flashlightOn = setFlashlight(context, target, strings)
                    if (flashlightOn != target) flashlightError = strings.flashlightUnavailable
                }
            },
            onWifi = { radioPanel = "wifi" },
            onBluetooth = { radioPanel = "bluetooth" },
            onOpenKioskSettings = onOpenKioskSettings,
            onOpenMainSettings = onOpenMainSettings,
            // Console top row already carries a small settings icon wired
            // to this same password gate, so no extra floating gear there.
            showTopSettingsGear = false,
            showFloatingPill = false,
            settingsRequest = settingsRequest,
            exitRequest = exitRequest,
            expandRequest = floatingExpandRequest,
            onExpandedChanged = { floatingExpanded = it },
        )
        when (radioPanel) {
            "wifi" -> ManulWifiPopupDialog(preferences, hebrew, onClose = { radioPanel = null }, onSafeExit = { radioPanel = null; exitRequest++ })
            "bluetooth" -> ManulBluetoothPopupDialog(
                hebrew,
                onClose = { radioPanel = null },
                onSafeExit = { radioPanel = null; exitRequest++ },
            )
        }
        flashlightError?.let { message ->
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { flashlightError = null },
                title = { Text(strings.errorTitle) },
                text = { Text(message) },
                confirmButton = {
                    TextButton(onClick = { flashlightError = null }) { Text(strings.close) }
                },
            )
        }
        ManulPairingPrompt(hebrew)
    }
}

@Composable
private fun SingleKioskBody(
    preferences: SharedPreferences,
    target: String,
    androidTv: Boolean,
    strings: StageNineStrings,
    hebrew: Boolean,
    // Choosing an app goes through the floating menu's password gate,
    // never straight to settings.
    onSettingsRequest: () -> Unit,
    suppressRelaunch: Boolean = false,
    websiteMode: Boolean = false,
) {
    val context = LocalContext.current
    // No All/Games categories in single-app kiosk (console only): the
    // locked app or website opens as selected, whatever its console
    // menu assignment is.
    val matches = websiteMode || target.isNotBlank()
    LaunchedEffect(target, matches) {
        if (matches) {
            // Actually pin the kiosk: start Lock Task and verify Android
            // entered it. Without an allowlist this is screen pinning
            // and Android asks the user first, so "not verified" there
            // is reported instead of claiming a hermetic lock.
            val activity = context as? android.app.Activity
            if (activity != null && !ManulHomeLauncher.startLockTaskVerified(activity)) {
                android.widget.Toast.makeText(
                    context,
                    if (hebrew) {
                        "הצמדת המסך לא אומתה; ייתכן ש-Android ממתין לאישור הצמדה."
                    } else {
                        "Screen pinning was not verified; Android may be waiting for pin confirmation."
                    },
                    android.widget.Toast.LENGTH_LONG,
                ).show()
            }
            if (target.isNotBlank()) {
                recordLastLaunched(preferences, target)
                // Overlay first, then the locked app underneath it.
                // Opening the shade later never leaves that app.
                SingleKioskOverlayService.startIfNeeded(context, preferences)
                launchApp(context, target, androidTv, strings)
            }
        }
    }
    // Pressing Home from the kiosk app returns to this already-composed
    // screen, so LaunchedEffect does not run again and the user was left
    // on a blank wallpaper with no way back into the app. Relaunch the
    // kiosk app on every return; switching to another launcher recreates
    // this activity in that mode instead (ManulHomeActivity), so this
    // never traps the console/minimal launchers on the kiosk app.
    val lifecycleOwner = LocalLifecycleOwner.current
    val suppressRelaunchNow by rememberUpdatedState(suppressRelaunch)
    DisposableEffect(lifecycleOwner, target, androidTv, matches) {
        var wasPaused = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> wasPaused = true
                Lifecycle.Event.ON_RESUME -> {
                    if (wasPaused) {
                        // Manul is in front again (Home/settings): the
                        // overlay handle must not float over Manul itself.
                        SingleKioskOverlayService.stop(context)
                        // While the floating shade/gate is open in Manul,
                        // returning here must not immediately relaunch
                        // the locked app and make the menu vanish.
                        if (matches && target.isNotBlank() && !suppressRelaunchNow) {
                            wasPaused = false
                            SingleKioskOverlayService.startIfNeeded(context, preferences)
                            launchApp(context, target, androidTv, strings)
                        }
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp)) {
        // No category top row here; the settings gear floats in the
        // top corner. Only explain when nothing was selected, instead
        // of a blank screen that looks like every launcher is broken.
        if (!matches) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (hebrew) "לא נבחרה אפליקציה למצב אפליקציה אחת." else
                            "No app is selected for single-app mode.",
                        color = ManulPalette.text,
                        textAlign = TextAlign.Center,
                    )
                    Button(onClick = onSettingsRequest, modifier = Modifier.padding(top = 16.dp)) {
                        Text(if (hebrew) "בחירת אפליקציה" else "Choose an app")
                    }
                }
            }
        }
    }
}

@Composable
private fun clockText(): String {
    val context = LocalContext.current
    var now by remember { mutableStateOf(Date()) }
    DisposableEffect(context) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: Intent) { now = Date() }
        }
        val filter = android.content.IntentFilter(Intent.ACTION_TIME_TICK).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    return DateFormat.getTimeInstance(DateFormat.SHORT).format(now)
}

private fun hebrewDate(hebrew: Boolean): String {
    val calendar = JewishCalendar()
    return HebrewDateFormatter().apply { setHebrewFormat(hebrew) }.format(calendar)
}

@Composable
private fun MultiHome(
    preferences: SharedPreferences,
    hebrew: Boolean,
    androidTv: Boolean,
    strings: StageNineStrings,
    onRadio: (String) -> Unit,
    onShade: () -> Unit,
    onSettingsRequest: () -> Unit = {},
    onOpenUrl: (String) -> Unit,
) {
    val context = LocalContext.current
    var settingsRevision by remember { mutableIntStateOf(0) }
    var searchOpen by remember { mutableStateOf(false) }
    var drawerOpen by remember { mutableStateOf(false) }
    var openedFolder by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf(false) }
    var selectedEntry by remember { mutableStateOf<HomeEntry?>(null) }
    var draggedPackage by remember { mutableStateOf<String?>(null) }
    var dragDistance by remember { mutableStateOf(0f) }
    var query by remember { mutableStateOf("") }
    // Back closes an open search first; the parent handler then keeps
    // Back inside the kiosk (password gate) instead of escaping Home.
    BackHandler(enabled = searchOpen) {
        searchOpen = false
        query = ""
    }
    DisposableEffect(preferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> settingsRevision++ }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val hideNames = remember(settingsRevision) { preferences.getBoolean("stage9_minimal_hide_app_names", false) }
    val showClock = remember(settingsRevision) { preferences.getBoolean("stage9_minimal_show_clock", true) }
    val showDate = remember(settingsRevision) { preferences.getBoolean("stage9_minimal_show_date", true) }
    val showBattery = remember(settingsRevision) { preferences.getBoolean("stage9_minimal_show_battery", true) }
    // While a scheduled launcher is active, its own app list (chosen
    // inside time management) replaces the permanent approved list.
    val scheduledLauncherApps = remember(settingsRevision) {
        if (preferences.getString(StageTenAutomation.PREF_SCHEDULED_LAUNCHER_MODE, null) ==
            ScheduledHomeMode.MULTI_KIOSK.name
        ) {
            preferences.getStringSet(
                StageTenAutomation.PREF_SCHEDULED_LAUNCHER_APPS, emptySet(),
            ).orEmpty()
        } else null
    }
    val approved = remember(settingsRevision) {
        scheduledLauncherApps
            ?: preferences.getStringSet("stage9_multi_apps", emptySet()).orEmpty()
    }
    val apps by androidx.compose.runtime.produceState(initialValue = emptyList<LauncherApp>(), context, approved) {
        value = withContext(Dispatchers.IO) { launcherApps(context).filter { !it.hidden && it.packageName in approved } }
    }
    val tiles = remember(settingsRevision) {
        preferences.getStringSet("stage9_web_tiles", emptySet()).orEmpty().filter(::validLockedUrl).sorted()
    }
    val drawerOnly = remember(settingsRevision) {
        preferences.getStringSet("stage9_multi_drawer_only", emptySet()).orEmpty()
    }
    val dockApps = remember(settingsRevision, apps) {
        val order = preferences.getString("stage9_multi_home_order", "").orEmpty()
            .split("|").filter { it.isNotBlank() }
        preferences.getStringSet("stage9_multi_dock_apps", emptySet()).orEmpty()
            .filter { pkg -> apps.any { it.packageName == pkg } }
            .mapNotNull { pkg -> apps.firstOrNull { it.packageName == pkg } }
            .sortedWith(compareBy<LauncherApp> { app ->
                val index = order.indexOf(app.packageName)
                if (index < 0) Int.MAX_VALUE else index
            }.thenBy { it.label.lowercase() })
            .take(5)
    }
    val savedOrder = remember(settingsRevision) {
        preferences.getString("stage9_multi_home_order", "").orEmpty().split("|").filter { it.isNotBlank() }
    }
    val orderedApps = remember(apps, savedOrder) {
        apps.sortedWith(compareBy<LauncherApp> { app ->
            val index = savedOrder.indexOf(app.packageName)
            if (index < 0) Int.MAX_VALUE else index
        }.thenBy { it.label.lowercase() })
    }
    val grid = remember(settingsRevision) { preferences.getBoolean("stage9_multi_grid", true) }
    val columns = remember(settingsRevision) { preferences.getInt("stage9_multi_columns", 3).coerceIn(2, 4) }
    val folders = remember(settingsRevision) { loadKioskFolders(preferences) }
    val iconScale = remember(settingsRevision) {
        preferences.getInt("stage9_multi_icon_scale", 100).coerceIn(75, 125) / 100f
    }
    val gridSpacing = remember(settingsRevision) {
        preferences.getInt("stage9_multi_grid_spacing", 10).coerceIn(6, 20)
    }
    val folderMembers = folders.values.flatten().toSet()
    // Explicit Home membership: an app that was only in the drawer (or
    // never put on Home) does not return to Home after a schedule hides
    // and releases it. First run seeds membership from the old layout.
    val homeApps = remember(settingsRevision, approved, drawerOnly, folders) {
        val initialized = preferences.getBoolean(MULTI_HOME_INITIALIZED, false)
        val resolved = resolveHomeMembership(
            initialized = initialized,
            savedHomeApps = preferences.getStringSet(MULTI_HOME_APPS, emptySet()).orEmpty(),
            approvedApps = approved,
            drawerOnlyApps = drawerOnly,
            folderMembers = folderMembers,
            dockApps = preferences.getStringSet("stage9_multi_dock_apps", emptySet()).orEmpty(),
        )
        if (!initialized) {
            preferences.edit()
                .putStringSet(MULTI_HOME_APPS, resolved)
                .putBoolean(MULTI_HOME_INITIALIZED, true)
                .apply()
        }
        resolved
    }
    // Multi-app kiosk is just the approved-apps list: no All/Games
    // categories (console only), and console assignments never hide
    // an approved app or web tile here. Apps assigned to a folder are
    // opened through that folder instead of being duplicated on Home.
    val entries = (orderedApps.filter {
        // Scheduled launcher: its list is already the inside list, so
        // permanent Home/drawer membership does not filter it again.
        (scheduledLauncherApps != null ||
            (it.packageName in homeApps && it.packageName !in drawerOnly)) &&
            it.packageName !in folderMembers &&
            dockApps.none { dock -> dock.packageName == it.packageName }
    }.map { HomeEntry(it.label, it.packageName, null) } +
        tiles.map {
            HomeEntry(Uri.parse(it).host.orEmpty().removePrefix("www.").ifBlank { it }, null, it)
        })
        .filter { query.isBlank() || it.label.contains(query, ignoreCase = true) }
    // Keep the drag coroutine alive while order preferences trigger recomposition.
    // The latest lists are read on every pointer event without restarting the gesture.
    val latestEntries by rememberUpdatedState(entries)
    val latestOrderedApps by rememberUpdatedState(orderedApps.filter { it.packageName in homeApps })
    val open: (HomeEntry) -> Unit = { entry ->
        if (entry.url != null) {
            onOpenUrl(entry.url)
        } else {
            recordLastLaunched(preferences, entry.packageName.orEmpty())
            launchApp(context, entry.packageName.orEmpty(), androidTv, strings)
        }
    }
    val bottomEdgePx = with(androidx.compose.ui.platform.LocalDensity.current) { 72.dp.toPx() }
    Column(
        Modifier.fillMaxSize()
            .pointerInput(drawerOpen) {
                var startedAtBottom = false
                var upwardDistance = 0f
                detectVerticalDragGestures(
                    onDragStart = { start ->
                        startedAtBottom = start.y >= size.height - bottomEdgePx
                        upwardDistance = 0f
                    },
                    onVerticalDrag = { change, dragAmount ->
                        if (startedAtBottom && !drawerOpen && dragAmount < 0f) {
                            upwardDistance += -dragAmount
                            if (upwardDistance >= 48.dp.toPx()) drawerOpen = true
                        }
                        change.consume()
                    },
                    onDragEnd = {
                        startedAtBottom = false
                        upwardDistance = 0f
                    },
                    onDragCancel = {
                        startedAtBottom = false
                        upwardDistance = 0f
                    },
                )
            }
            .padding(horizontal = 12.dp).padding(top = 12.dp)
    ) {
        // Clean, small top row (physical sides, forced LTR): no
        // categories or settings shortcuts in the multi-app kiosk.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f))
                IconButton(
                    onClick = { editing = !editing },
                    modifier = Modifier.size(30.dp).stageNineFocusRing().focusable(),
                ) { Text(if (editing) "✓" else "✎", color = ManulPalette.text) }
                if (showClock) {
                    Text(
                        clockText(),
                        color = ManulPalette.text.copy(alpha = 0.75f),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Box(Modifier.width(14.dp))
                }
                Text(
                    "▦",
                    color = ManulPalette.text.copy(alpha = 0.82f),
                    modifier = Modifier.padding(end = 12.dp).clickable { drawerOpen = true }.focusable(),
                    style = MaterialTheme.typography.titleLarge,
                )
                Icon(
                    Icons.Default.Search,
                    contentDescription = strings.searchApps,
                    tint = ManulPalette.text.copy(alpha = 0.75f),
                    modifier = Modifier.size(22.dp).clip(CircleShape)
                        .clickable {
                            searchOpen = !searchOpen
                            if (!searchOpen) query = ""
                        }.focusable(),
                )
                Box(Modifier.width(14.dp))
                val googleEmail = preferences
                    .getString(UpdateCenterManager.GOOGLE_ACCOUNT_EMAIL, null).orEmpty()
                Box(
                    Modifier.size(30.dp).clip(CircleShape)
                        .background(
                            if (googleEmail.isNotBlank()) ManulPalette.steelLight
                            else ManulPalette.text.copy(alpha = 0.16f),
                        )
                        .clickable { onSettingsRequest() }.focusable(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        googleEmail.firstOrNull()?.uppercase() ?: "G",
                        color = ManulPalette.text,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        // Date/battery toggles are enforced here (the clock already
        // lives in the top row above).
        HomeHeader(
            hebrew = hebrew,
            preferences = preferences,
            onRadio = onRadio,
            onShade = onShade,
            showClock = false,
            showDate = showDate,
            showBattery = showBattery,
        )
        if (editing) {
            Text(
                if (hebrew) "מצב עריכה פעיל · לחיצה על אפליקציה לפתיחת פעולות" else "Edit mode · select an app for actions",
                color = ManulPalette.secondaryText,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                textAlign = TextAlign.Center,
            )
        }
        // Home-screen feel, not a restriction list: a calm title and a
        // one-tap continue shelf for the last opened approved app.
        if (!searchOpen && !editing) {
            Text(
                if (hebrew) "האפליקציות שלי" else "My apps",
                color = ManulPalette.text,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp),
            )
            val lastEntry = entries.firstOrNull {
                it.packageName != null &&
                    it.packageName == preferences.getString(LAST_LAUNCHED_PACKAGE, null)
            }
            if (lastEntry != null) {
                Card(
                    Modifier.fillMaxWidth().padding(bottom = 10.dp)
                        .stageNineFocusRing().clickable { open(lastEntry) }.focusable(),
                    shape = ManulShapes.medium,
                    colors = manulCardColors(),
                    border = BorderStroke(1.5.dp, ManulPalette.border),
                ) {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        HomeEntryIcon(lastEntry, Modifier.size(44.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (hebrew) "המשך מאיפה שעצרת" else "Continue where you left off",
                                color = ManulPalette.secondaryText,
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Text(
                                lastEntry.label,
                                color = ManulPalette.text,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text("›", color = ManulPalette.secondaryText, style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
        }
        if (folders.isNotEmpty()) {
            LazyRow(
                Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(folders.keys.sorted(), key = { it }) { folderName ->
                    val count = folders[folderName].orEmpty().count { pkg -> apps.any { it.packageName == pkg } }
                    Card(
                        Modifier.stageNineFocusRing().clickable { openedFolder = folderName }.focusable(),
                        shape = ManulShapes.medium,
                        colors = manulCardColors(),
                        border = BorderStroke(1.5.dp, ManulPalette.border),
                    ) {
                        Column(
                            Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text("▣", color = ManulPalette.text, style = MaterialTheme.typography.titleLarge)
                            Text(folderName, color = ManulPalette.text, style = MaterialTheme.typography.labelMedium)
                            Text("$count", color = ManulPalette.secondaryText, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
        if (searchOpen) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(if (hebrew) "חיפוש אפליקציה" else "Search apps") },
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                    .launcherSearchAutoFocus(),
                singleLine = true,
            )
        }
        if (entries.isEmpty()) {
            Text(strings.noKioskTiles, Modifier.fillMaxWidth().padding(24.dp), textAlign = TextAlign.Center, color = ManulPalette.text)
        } else if (grid) {
            LazyVerticalGrid(
                GridCells.Fixed(columns),
                Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(gridSpacing.dp),
                verticalArrangement = Arrangement.spacedBy((gridSpacing + 2).dp),
            ) {
                items(entries, key = { it.key }) { entry ->
                    Card(
                        Modifier.fillMaxWidth().stageNineFocusRing()
                            .pointerInput(entry.key) {
                                var dragX = 0f
                                var dragY = 0f
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { draggedPackage = entry.packageName; dragX = 0f; dragY = 0f },
                                    onDragEnd = { draggedPackage = null; dragX = 0f; dragY = 0f },
                                    onDragCancel = { draggedPackage = null; dragX = 0f; dragY = 0f },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        val pkg = entry.packageName ?: return@detectDragGesturesAfterLongPress
                                        dragX += amount.x
                                        dragY += amount.y
                                        val threshold = 42.dp.toPx()
                                        if (kotlin.math.abs(dragX) >= threshold || kotlin.math.abs(dragY) >= threshold) {
                                            val currentEntries = latestEntries
                                            val currentIndex = currentEntries.indexOfFirst { it.packageName == pkg }
                                            val step = if (kotlin.math.abs(dragX) > kotlin.math.abs(dragY)) {
                                                if (dragX > 0f) 1 else -1
                                            } else if (dragY > 0f) columns else -columns
                                            val targetIndex = (currentIndex + step).coerceIn(0, currentEntries.lastIndex)
                                            val targetPkg = currentEntries.getOrNull(targetIndex)?.packageName
                                            if (currentIndex >= 0 && targetPkg != null && targetPkg != pkg) {
                                                val reordered = latestOrderedApps.map { it.packageName }.toMutableList()
                                                val from = reordered.indexOf(pkg)
                                                val to = reordered.indexOf(targetPkg)
                                                if (from >= 0 && to >= 0) {
                                                    val moved = reordered.removeAt(from)
                                                    reordered.add(to, moved)
                                                    preferences.edit().putString(
                                                        "stage9_multi_home_order",
                                                        mergeHomeOrderPreservingInvisible(
                                                            preferences.getString("stage9_multi_home_order", "").orEmpty()
                                                                .split("|").filter { it.isNotBlank() },
                                                            reordered,
                                                        ).joinToString("|"),
                                                    ).apply()
                                                }
                                            }
                                            dragX = 0f
                                            dragY = 0f
                                        }
                                    },
                                )
                            }
                            .combinedClickable(
                                onClick = { if (editing) selectedEntry = entry else open(entry) },
                            ).focusable(),
                        shape = ManulShapes.medium,
                        border = BorderStroke(1.5.dp, ManulPalette.border),
                        colors = manulCardColors(),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            HomeEntryIcon(entry, Modifier.size((60f * iconScale).dp))
                            if (!hideNames) {
                                Text(entry.label, color = ManulPalette.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
                                folders.entries.firstOrNull { entry.packageName != null && entry.packageName in it.value }?.let {
                                    Text("▣ ${it.key}", color = ManulPalette.secondary, maxLines = 1, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(entries, key = { it.key }) { entry ->
                    Row(
                        Modifier.fillMaxWidth()
                            .pointerInput(entry.key) {
                                var dragDistance = 0f
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { draggedPackage = entry.packageName; dragDistance = 0f },
                                    onDragEnd = { draggedPackage = null; dragDistance = 0f },
                                    onDragCancel = { draggedPackage = null; dragDistance = 0f },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        val pkg = entry.packageName ?: return@detectDragGesturesAfterLongPress
                                        dragDistance += amount.y
                                        val threshold = 48.dp.toPx()
                                        if (kotlin.math.abs(dragDistance) >= threshold) {
                                            val currentEntries = latestEntries
                                            val currentIndex = currentEntries.indexOfFirst { it.packageName == pkg }
                                            val targetIndex = (currentIndex + if (dragDistance > 0f) 1 else -1)
                                                .coerceIn(0, currentEntries.lastIndex)
                                            val targetPkg = currentEntries.getOrNull(targetIndex)?.packageName
                                            if (currentIndex >= 0 && targetPkg != null && targetPkg != pkg) {
                                                val reordered = latestOrderedApps.map { it.packageName }.toMutableList()
                                                val from = reordered.indexOf(pkg)
                                                val to = reordered.indexOf(targetPkg)
                                                if (from >= 0 && to >= 0) {
                                                    val moved = reordered.removeAt(from)
                                                    reordered.add(to, moved)
                                                    preferences.edit().putString(
                                                        "stage9_multi_home_order",
                                                        mergeHomeOrderPreservingInvisible(
                                                            preferences.getString("stage9_multi_home_order", "").orEmpty()
                                                                .split("|").filter { it.isNotBlank() },
                                                            reordered,
                                                        ).joinToString("|"),
                                                    ).apply()
                                                }
                                            }
                                            dragDistance = 0f
                                        }
                                    },
                                )
                            }
                            .combinedClickable(
                                onClick = { if (editing) selectedEntry = entry else open(entry) },
                            ).padding(10.dp).stageNineFocusRing().focusable(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        HomeEntryIcon(entry, Modifier.size(44.dp))
                        if (!hideNames) Text(entry.label, color = ManulPalette.text, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
        if (dockApps.isNotEmpty()) {
            LazyRow(
                Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(dockApps, key = { "dock:" + it.packageName }) { app ->
                    Column(
                        Modifier.width(62.dp).stageNineFocusRing()
                            .clickable {
                                recordLastLaunched(preferences, app.packageName)
                                launchApp(context, app.packageName, androidTv, strings)
                            }
                            .focusable(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        LauncherAppIcon(app, Modifier.size(42.dp))
                        if (!hideNames) Text(
                            app.label,
                            color = ManulPalette.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }
    }
    selectedEntry?.let { entry ->
        AlertDialog(
            onDismissRequest = { selectedEntry = null },
            title = { Text(entry.label, color = ManulPalette.text) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (entry.packageName != null) {
                        TextButton(onClick = {
                            val current = preferences.getStringSet("stage9_multi_dock_apps", emptySet()).orEmpty().toMutableSet()
                            if (entry.packageName in current) current.remove(entry.packageName)
                            else if (current.size < 5) current.add(entry.packageName)
                            preferences.edit().putStringSet("stage9_multi_dock_apps", current).apply()
                            selectedEntry = null
                        }) { Text(if (entry.packageName in preferences.getStringSet("stage9_multi_dock_apps", emptySet()).orEmpty()) {
                            if (hebrew) "הסר מהמועדפים" else "Remove from favorites"
                        } else if (hebrew) "הוסף למועדפים" else "Add to favorites") }
                        if (entry.packageName in homeApps) {
                            TextButton(onClick = {
                                val nextDrawer = drawerOnly.toMutableSet().apply { add(entry.packageName) }
                                val nextHome = homeApps.toMutableSet().apply { remove(entry.packageName) }
                                preferences.edit()
                                    .putStringSet("stage9_multi_drawer_only", nextDrawer)
                                    .putStringSet(MULTI_HOME_APPS, nextHome)
                                    .putBoolean(MULTI_HOME_INITIALIZED, true)
                                    .apply()
                                selectedEntry = null
                            }) { Text(if (hebrew) "העבר למגירה בלבד" else "Move to drawer only") }
                        } else {
                            TextButton(onClick = {
                                val nextDrawer = drawerOnly.toMutableSet().apply { remove(entry.packageName) }
                                val nextHome = homeApps.toMutableSet().apply { add(entry.packageName) }
                                preferences.edit()
                                    .putStringSet("stage9_multi_drawer_only", nextDrawer)
                                    .putStringSet(MULTI_HOME_APPS, nextHome)
                                    .putBoolean(MULTI_HOME_INITIALIZED, true)
                                    .apply()
                                selectedEntry = null
                            }) { Text(if (hebrew) "הוסף למסך הבית" else "Add to Home") }
                        }
                    }
                    TextButton(onClick = {
                        val next = (iconScale * 100).toInt()
                        val value = if (next >= 125) 75 else next + 25
                        preferences.edit().putInt("stage9_multi_icon_scale", value).apply()
                        selectedEntry = null
                    }) { Text(if (hebrew) "שנה גודל סמלים" else "Change icon size") }
                    TextButton(onClick = {
                        val value = when (gridSpacing) { in 6..9 -> 12; in 10..13 -> 16; else -> 8 }
                        preferences.edit().putInt("stage9_multi_grid_spacing", value).apply()
                        selectedEntry = null
                    }) { Text(if (hebrew) "שנה ריווח סמלים" else "Change icon spacing") }
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedEntry = null }) { Text(if (hebrew) "סגירה" else "Close") }
            },
        )
    }
    openedFolder?.let { folderName ->
        val folderApps = orderedApps.filter { it.packageName in folders[folderName].orEmpty() }
        AlertDialog(
            onDismissRequest = { openedFolder = null },
            title = { Text(folderName, color = ManulPalette.text) },
            text = {
                if (folderApps.isEmpty()) {
                    Text(
                        if (hebrew) "אין בתיקייה אפליקציות מאושרות. אפשר לערוך את התיקייה בהגדרות מנעול."
                        else "This folder has no approved apps. Edit it in Manul settings.",
                        color = ManulPalette.secondaryText,
                    )
                } else {
                    Column(Modifier.fillMaxWidth()) {
                        folderApps.forEach { app ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .stageNineFocusRing()
                                    .clickable {
                                        openedFolder = null
                                        recordLastLaunched(preferences, app.packageName)
                                        launchApp(context, app.packageName, androidTv, strings)
                                    }
                                    .focusable()
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                LauncherAppIcon(app, Modifier.size(38.dp))
                                Text(app.label, color = ManulPalette.text)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { openedFolder = null }) {
                    Text(if (hebrew) "סגירה" else "Close")
                }
            },
        )
    }
    if (drawerOpen) {
        AlertDialog(
            onDismissRequest = { drawerOpen = false; query = "" },
            title = { Text(if (hebrew) "כל האפליקציות" else "All apps", color = ManulPalette.text) },
            text = {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(orderedApps, key = { "drawer:" + it.packageName }) { app ->
                        Column(
                            Modifier.fillMaxWidth()
                                .clip(ManulShapes.medium)
                                .combinedClickable(
                                    onClick = {
                                        drawerOpen = false
                                        query = ""
                                        recordLastLaunched(preferences, app.packageName)
                                        launchApp(context, app.packageName, androidTv, strings)
                                    },
                                    onLongClick = {
                                        // Long press in the drawer: add to
                                        // Home or move back to drawer only.
                                        selectedEntry = HomeEntry(app.label, app.packageName, null)
                                    },
                                )
                                .focusable()
                                .padding(vertical = 10.dp, horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            LauncherAppIcon(app, Modifier.size(48.dp))
                            Text(
                                app.label,
                                color = ManulPalette.text,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { drawerOpen = false; query = "" }) {
                    Text(if (hebrew) "סגירה" else "Close")
                }
            },
        )
    }}

@Composable
private fun HomeWallpaper(preferences: SharedPreferences) {
    val context = LocalContext.current
    var wallpaperRevision by remember { mutableIntStateOf(0) }
    DisposableEffect(preferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> wallpaperRevision++ }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val uri = remember(wallpaperRevision) { preferences.getString("stage9_custom_wallpaper_uri", null) }
    val amoledBlack = remember(wallpaperRevision) { preferences.getBoolean("stage9_minimal_amoled_black", false) }
    val bitmap by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(initialValue = null, uri, amoledBlack) {
        // AMOLED replaces the wallpaper, so do not decode (and hold in
        // memory) a full-size custom bitmap that will never be shown.
        value = if (uri == null || amoledBlack) null else withContext(Dispatchers.IO) {
            try {
                val parsed = Uri.parse(uri)
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(parsed)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
                var sample = 1
                while (bounds.outWidth / sample > 1920 || bounds.outHeight / sample > 1920) sample *= 2
                val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                context.contentResolver.openInputStream(parsed)?.use { android.graphics.BitmapFactory.decodeStream(it, null, options) }
            } catch (error: java.io.IOException) {
                android.util.Log.w("ManulHome", "Could not read wallpaper", error)
                null
            } catch (error: SecurityException) {
                android.util.Log.w("ManulHome", "Wallpaper access denied", error)
                null
            } catch (error: OutOfMemoryError) {
                // A huge/corrupt custom wallpaper must not crash Home.
                android.util.Log.w("ManulHome", "Wallpaper too large to decode", error)
                null
            }
        }
    }
    val wallpaper = remember(wallpaperRevision) { preferences.getInt("stage9_wallpaper", 0) }
    val dimOverlay = remember(wallpaperRevision) { preferences.getBoolean("stage9_minimal_dim_overlay", true) }
    Box(Modifier.fillMaxSize()) {
        // The setting promises pure black AMOLED; navyDeep (#03051A)
        // still lights pixels and is not AMOLED black.
        if (amoledBlack) Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black))
        else ScenicWallpaper(wallpaper, Modifier.fillMaxSize())
        if (!amoledBlack) {
            bitmap?.let {
                Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            if (dimOverlay) {
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(ManulPalette.navyDeep.copy(alpha = 0.08f), ManulPalette.navyDeep.copy(alpha = 0.22f)))))
            }
        }
    }
}

@Composable
private fun HomeHeader(
    hebrew: Boolean,
    preferences: SharedPreferences,
    onRadio: (String) -> Unit,
    onShade: () -> Unit,
    showClock: Boolean,
    showDate: Boolean,
    showBattery: Boolean,
) {
    // Clean, small top row for the multi-app kiosk too: one slim glass
    // pill with clock/date (and battery only if enabled in kiosk
    // settings). No Wi-Fi/mobile status or other clutter up top; those
    // live in Settings and in the floating menu. End padding leaves
    // room for the floating settings gear in the top corner.
    val context = LocalContext.current
    var batteryText by remember { mutableStateOf("") }
    DisposableEffect(context, showBattery) {
        if (!showBattery) {
            batteryText = ""
            return@DisposableEffect onDispose { }
        }
        fun update() {
            val battery = context.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = battery?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = battery?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
            batteryText = if (level >= 0 && scale > 0) "${level * 100 / scale}%" else ""
        }
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context, intent: Intent) = update()
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_EXPORTED,
        )
        update()
        onDispose { context.unregisterReceiver(receiver) }
    }
    val time = clockText()
    val parsha = remember(time, hebrew) {
        weeklyTorahPortion(LocalDate.now(), preferences.getBoolean("stage9_israel_calendar", Locale.getDefault().country.equals("IL", true)), hebrew)
    }
    val details = buildList {
        if (showDate) add("${hebrewDate(hebrew)} · ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date())}")
        if (parsha != null) add("${if (hebrew) "פרשת" else "Parashat"} $parsha")
    }.joinToString(" · ")
    if (!showClock && details.isBlank() && batteryText.isBlank()) return
    Row(
        Modifier.fillMaxWidth().padding(bottom = 8.dp, end = 52.dp)
            .background(ManulPalette.surface.copy(alpha = 0.55f), ManulShapes.large)
            .border(1.dp, ManulPalette.border, ManulShapes.large)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (showClock) {
            Text(time, color = ManulPalette.text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        if (details.isNotBlank()) {
            Text(
                details,
                color = ManulPalette.secondaryText,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        } else {
            Box(Modifier.weight(1f))
        }
        if (batteryText.isNotBlank()) {
            Text(batteryText, color = ManulPalette.secondaryText, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun HomeHudButton(label: String, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.padding(start = 4.dp).size(40.dp)
            .background(ManulPalette.secondary, ManulShapes.small)
            .border(1.dp, ManulPalette.secondaryBorder, ManulShapes.small).stageNineFocusRing(),
    ) {
        Text(label, color = ManulPalette.text, style = MaterialTheme.typography.labelSmall)
    }
}

private data class HomeEntry(val label: String, val packageName: String?, val url: String?) {
    val key get() = packageName ?: url.orEmpty()
}

@Composable
private fun HomeEntryIcon(entry: HomeEntry, modifier: Modifier) {
    if (entry.packageName != null) {
        Box(modifier.background(ManulPalette.surfaceSecondary, ManulShapes.small), contentAlignment = Alignment.Center) {
            LauncherAppIcon(LauncherApp(entry.label, entry.packageName, 0), Modifier.fillMaxSize().padding(5.dp))
        }
    } else {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant, ManulShapes.small), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Public, contentDescription = entry.label, tint = ManulPalette.primary, modifier = Modifier.size(38.dp))
        }
    }
}

@Composable
private fun ConsoleHome(
    preferences: SharedPreferences,
    hebrew: Boolean,
    androidTv: Boolean,
    strings: StageNineStrings,
    onRadio: (String) -> Unit,
    onShade: () -> Unit,
    onSettings: () -> Unit,
) {
    val context = LocalContext.current
    var filter by remember { mutableIntStateOf(0) }
    var drawer by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var selectedPackage by remember { mutableStateOf(preferences.getString("stage9_console_selected_package", null)) }
    fun selectConsoleApp(packageName: String) {
        selectedPackage = packageName
        preferences.edit().putString("stage9_console_selected_package", packageName).apply()
    }
    var consoleSettingsRevision by remember { mutableIntStateOf(0) }
    DisposableEffect(preferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            // Selection/last-launched writes must not reload the whole
            // catalog; every other change (hide/block/schedule/pin)
            // must, or the frozen list keeps showing a hidden app.
            if (key != "stage9_console_selected_package" &&
                key != LAST_LAUNCHED_PACKAGE
            ) {
                consoleSettingsRevision++
            }
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    // Returning to the console (from an app or from Manul settings
    // where an app was just hidden) reloads the catalog too: hiding
    // may not touch these preferences at all.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) consoleSettingsRevision++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // Same All/Games/None assignments as the console in Settings
    // (launcherAppAssignments): "none" is hidden from both menus and the
    // Games menu shows only Games apps. This screen previously used its
    // own legacy parsing, so the Home console showed different apps than
    // the Settings console for the same selection.
    val categoryAssignments = remember(consoleSettingsRevision) {
        launcherAppAssignments(preferences)
    }
    val scheduledLauncherApps = remember(consoleSettingsRevision) {
        if (preferences.getString(StageTenAutomation.PREF_SCHEDULED_LAUNCHER_MODE, null) ==
            ScheduledHomeMode.CONSOLE.name
        ) {
            preferences.getStringSet(
                StageTenAutomation.PREF_SCHEDULED_LAUNCHER_APPS, emptySet(),
            ).orEmpty()
        } else null
    }
    val pinnedPackages = remember(consoleSettingsRevision) {
        scheduledLauncherApps
            ?: preferences.getStringSet(CONSOLE_PINNED, emptySet()).orEmpty()
    }
    val allApps by androidx.compose.runtime.produceState(
        initialValue = emptyList<LauncherApp>(), context, consoleSettingsRevision,
    ) {
        value = withContext(Dispatchers.IO) { launcherApps(context) }
    }
    val apps = allApps.filter { app ->
        val assigned = categoryAssignments[app.packageName] ?: "all"
        // Console row and search drawer share the same approved set:
        // assigned to the current All/Games menu (never "none") and
        // pinned to the console Home selection. An empty pinned set
        // shows nothing, not everything. Search must never surface
        // unapproved apps.
        !app.hidden && app.packageName in pinnedPackages &&
            when (filter) {
                1 -> assigned == "games"
                // Scheduled launcher list is explicit: a "none"
                // category assignment does not remove it again.
                else -> scheduledLauncherApps != null || assigned == "all"
            } &&
            (query.isBlank() || app.label.contains(query, ignoreCase = true) || app.packageName.contains(query, ignoreCase = true))
    }
    LaunchedEffect(allApps, apps, selectedPackage, query) {
        // Do not touch the saved console selection while the app list is
        // still loading: the empty initial list used to reset it to the
        // first app on every entry, so the console always opened on the
        // same app. The console selection is its own key and is never
        // written by single-app or minimal-launcher use.
        // Searching (or switching All/Games, or the selected app being
        // temporarily hidden) must not overwrite the saved selection
        // either: the row merely falls back to the first visible app
        // for display. Only a selection that is gone for good
        // (uninstalled / never set) is replaced, and never mid-search.
        val selectionGone = selectedPackage == null ||
            allApps.none { it.packageName == selectedPackage }
        if (allApps.isNotEmpty() && apps.isNotEmpty() && query.isBlank() &&
            selectionGone
        ) {
            selectConsoleApp(apps.first().packageName)
        }
    }
    BackHandler(enabled = drawer) {
        drawer = false
        query = ""
    }
    val large = preferences.getBoolean(TV_TILES, false)
    val selected = apps.firstOrNull { it.packageName == selectedPackage } ?: apps.firstOrNull()
    Column(
        Modifier.fillMaxSize().focusGroup()
            .onPreviewKeyEvent { event ->
                val key = event.nativeKeyEvent
                if (key.action != android.view.KeyEvent.ACTION_DOWN || key.repeatCount != 0) {
                    false
                } else if (drawer) {
                    when (key.keyCode) {
                        android.view.KeyEvent.KEYCODE_BUTTON_B,
                        android.view.KeyEvent.KEYCODE_ESCAPE,
                        android.view.KeyEvent.KEYCODE_BACK -> {
                            drawer = false
                            query = ""
                            true
                        }
                        else -> false
                    }
                } else when (key.keyCode) {
                    android.view.KeyEvent.KEYCODE_BUTTON_A,
                    android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                    android.view.KeyEvent.KEYCODE_ENTER,
                    android.view.KeyEvent.KEYCODE_NUMPAD_ENTER,
                    android.view.KeyEvent.KEYCODE_SPACE -> {
                        (apps.firstOrNull { it.packageName == selectedPackage } ?: apps.firstOrNull())?.let {
                            selectConsoleApp(it.packageName)
                            recordLastLaunched(preferences, it.packageName)
                            launchApp(context, it.packageName, androidTv, strings)
                        }
                        true
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT,
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (apps.isEmpty()) {
                            true
                        } else {
                            val current = apps.indexOfFirst { it.packageName == selectedPackage }.let { if (it < 0) 0 else it }
                            val delta = if (key.keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1
                            val next = (current + delta).coerceIn(0, apps.lastIndex)
                            selectConsoleApp(apps[next].packageName)
                            true
                        }
                    }
                    android.view.KeyEvent.KEYCODE_BUTTON_B,
                    android.view.KeyEvent.KEYCODE_ESCAPE,
                    android.view.KeyEvent.KEYCODE_BACK -> false
                    android.view.KeyEvent.KEYCODE_BUTTON_L1,
                    android.view.KeyEvent.KEYCODE_BUTTON_L2 -> { filter = (filter - 1).coerceAtLeast(0); true }
                    android.view.KeyEvent.KEYCODE_BUTTON_R1,
                    android.view.KeyEvent.KEYCODE_BUTTON_R2 -> { filter = (filter + 1).coerceAtMost(1); true }
                    android.view.KeyEvent.KEYCODE_BUTTON_X,
                    android.view.KeyEvent.KEYCODE_BUTTON_SELECT -> { drawer = true; true }
                    android.view.KeyEvent.KEYCODE_BUTTON_Y,
                    android.view.KeyEvent.KEYCODE_BUTTON_START -> { onShade(); true }
                    else -> false
                }
            }
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        ConsoleHud(
            strings = strings,
            filter = filter,
            onFilter = { filter = it },
            onSearch = {
                drawer = !drawer
                if (!drawer) query = ""
            },
            showCategories = !drawer,
            // Settings in the top row goes through the floating menu's
            // password gate (master: kiosk or main; kiosk PIN: kiosk only).
            onSettings = onSettings,
            googleAccountEmail = preferences
                .getString(UpdateCenterManager.GOOGLE_ACCOUNT_EMAIL, null)
                .orEmpty(),
            onConnectGoogleAccount = onSettings,
        )
        if (drawer) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(if (hebrew) "חיפוש אפליקציה" else "Search apps") },
                modifier = Modifier.fillMaxWidth().stageNineFocusRing(), // drawer: no auto keyboard
                singleLine = true,
            )
        }
        if (selected == null) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(strings.noApps, color = ManulPalette.text)
            }
        } else {
            // Console hero: the focused app large, like emulator
            // frontends (Daijisho/ES-DE), with one clear next action.
            // No Sony mark and no PS5 wording, per the approved style.
            if (!drawer) {
                val lastLaunched = preferences.getString(LAST_LAUNCHED_PACKAGE, null)
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 14.dp)
                        .clickable {
                            recordLastLaunched(preferences, selected.packageName)
                            launchApp(context, selected.packageName, androidTv, strings)
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Box(
                        Modifier.size(96.dp).background(ManulPalette.surfaceSecondary, ManulShapes.large),
                        contentAlignment = Alignment.Center,
                    ) { LauncherAppIcon(selected, Modifier.size(80.dp)) }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            selected.label,
                            color = ManulPalette.text,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            when {
                                selected.packageName == lastLaunched ->
                                    if (hebrew) "המשך מאיפה שעצרת" else "Continue where you left off"
                                filter == 1 -> if (hebrew) "משחקים" else "Games"
                                else -> if (hebrew) "הכול" else "All"
                            },
                            color = ManulPalette.secondaryText,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            if (hebrew) "לחץ כאן או על הכרטיס או Enter לכניסה · חצים למעבר"
                            else "Press here, the card, or Enter to open · arrows to move",
                            color = ManulPalette.secondaryText,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 6.dp),
            ) {
                    items(apps, key = { it.packageName }) { app ->
                        val isSelected = app.packageName == selected?.packageName
                        Card(
                            Modifier.width(
                                when {
                                    large && isSelected -> 156.dp
                                    large -> 140.dp
                                    isSelected -> 128.dp
                                    else -> 110.dp
                                },
                            ).height(
                                when {
                                    large && isSelected -> 192.dp
                                    large -> 176.dp
                                    isSelected -> 168.dp
                                    else -> 150.dp
                                },
                            )
                                .onFocusChanged { if (it.isFocused) selectConsoleApp(app.packageName) }
                                .clickable {
                                    if (isSelected) {
                                        recordLastLaunched(preferences, app.packageName)
                                        launchApp(context, app.packageName, androidTv, strings)
                                    } else selectConsoleApp(app.packageName)
                                }
                                .stageNineFocusRing().focusable(),
                            shape = ManulShapes.medium,
                            border = BorderStroke(if (isSelected) 2.dp else 1.dp,
                                if (isSelected) ManulPalette.primary else ManulPalette.border),
                            colors = CardDefaults.cardColors(
                                containerColor = if (isSelected) ManulPalette.primaryContainer else ManulPalette.surface
                            ),
                        ) {
                            Column(
                                Modifier.fillMaxSize().padding(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    Box(
                                        Modifier.size(if (large) 72.dp else 64.dp).background(ManulPalette.surfaceSecondary, ManulShapes.medium),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        LauncherAppIcon(app, Modifier.size(if (large) 64.dp else 56.dp))
                                    }
                                }
                                Text(
                                    app.label,
                                    color = if (isSelected) ManulPalette.primary else ManulPalette.secondaryText,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                )
                                if (isSelected) {
                                    Button(
                                        onClick = {
                                            recordLastLaunched(preferences, app.packageName)
                                            launchApp(context, app.packageName, androidTv, strings)
                                        },
                                        modifier = Modifier.stageNineFocusRing(),
                                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                                    ) { Text(if (hebrew) "כניסה" else "Enter") }
                                }
                        }
                    }
                }
            }
        }
    }
}
