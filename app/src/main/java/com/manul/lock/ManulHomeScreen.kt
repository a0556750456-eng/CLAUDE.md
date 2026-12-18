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
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

@Composable
internal fun ManulHomeScreen(
    preferences: SharedPreferences,
    hebrew: Boolean,
    mode: String,
    onOpenSettings: () -> Unit,
    onOpenKioskSettings: (restricted: Boolean) -> Unit = { onOpenSettings() },
    onOpenMainSettings: () -> Unit = onOpenSettings,
) {
    val context = LocalContext.current
    val layoutDirection = LocalLayoutDirection.current
    val strings = StageNineStrings(hebrew)
    var shadeOpen by remember { mutableStateOf(false) }
    var radioPanel by remember { mutableStateOf<String?>(null) }
    var flashlightOn by remember { mutableStateOf(false) }
    val androidTv = preferences.getBoolean("stage9_android_tv_mode", false)
    val flashlightPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) flashlightOn = setFlashlight(context, true, strings)
    }
    DisposableEffect(flashlightOn) {
        onDispose { if (flashlightOn) setFlashlight(context, false, strings) }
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
        preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_TARGET, null).orEmpty()
    }
    val singleUrl = remember(homeSettingsRevision) {
        preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_WEBSITE, null).orEmpty()
    }
    var openUrl by remember {
        mutableStateOf(if (mode == "single" && singleTarget.isBlank() && validLockedUrl(singleUrl)) singleUrl else null)
    }
    // In single-app mode the locked website follows the saved selection;
    // in the other launchers openUrl is only a tile the user opened there.
    LaunchedEffect(mode, singleTarget, singleUrl) {
        if (mode == "single") {
            openUrl = if (singleTarget.isBlank() && validLockedUrl(singleUrl)) singleUrl else null
        }
    }
    BackHandler(enabled = shadeOpen || (openUrl != null && mode != "single")) {
        if (shadeOpen) shadeOpen = false else openUrl = null
    }
    // The console's system Back action must open Manul's own settings instead of
    // finishing the Home activity and dropping the user at the Android home screen.
    BackHandler(enabled = mode == "console" && !shadeOpen && openUrl == null) {
        onOpenSettings()
    }


    Box(
        Modifier.fillMaxSize().background(ManulPalette.navyDeep).statusBarsPadding()
            .onPreviewKeyEvent { event ->
                if (event.nativeKeyEvent.action == android.view.KeyEvent.ACTION_DOWN &&
                    event.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_BUTTON_MODE
                ) {
                    shadeOpen = true
                    true
                } else false
            }
            .pointerInput(preferences) {
                var taps = 0
                var lastTap = 0L
                detectTapGestures { point ->
                    val inTopCorner = point.y < size.height * 0.09f &&
                        (point.x < size.width * 0.12f || point.x > size.width * 0.88f)
                    if (inTopCorner) {
                        val now = System.currentTimeMillis()
                        taps = if (now - lastTap < 700L) taps + 1 else 1
                        lastTap = now
                        if (taps >= 3) {
                            shadeOpen = true
                            taps = 0
                        }
                    }
                }
            }
            .pointerInput(shadeOpen) {
                var downwardDistance = 0f
                detectVerticalDragGestures(
                    onDragStart = { downwardDistance = 0f },
                    onVerticalDrag = { change, dragAmount ->
                        if (!shadeOpen && dragAmount > 0f) {
                            downwardDistance += dragAmount
                            if (downwardDistance >= 56.dp.toPx()) {
                                shadeOpen = true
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
        HomeWallpaper(preferences)
        val url = openUrl
        when {
            url != null -> LockedWebTile(
                url = url,
                hebrew = hebrew,
                showHeader = false,
                onBack = { if (mode != "single") openUrl = null },
            )
            mode == "single" -> SingleKioskBody(singleTarget, androidTv, strings, hebrew, onOpenSettings)
            mode == "multi_home" -> MultiHome(preferences, hebrew, androidTv, strings, { radioPanel = it }, { shadeOpen = true }) { openUrl = it }
            else -> ConsoleHome(
                preferences,
                hebrew,
                androidTv,
                strings,
                { radioPanel = it },
                { shadeOpen = true },
                onOpenSettings,
            )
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
        Box(
                Modifier.align(if (layoutDirection == LayoutDirection.Rtl) Alignment.CenterEnd else Alignment.CenterStart)
                    .width(18.dp).fillMaxHeight()
                    .pointerInput(Unit) {
                        var drag = 0f
                        detectHorizontalDragGestures(
                            onHorizontalDrag = { _, amount -> drag += amount },
                            onDragEnd = {
                                if (drag > 44f) shadeOpen = true
                                drag = 0f
                            },
                            onDragCancel = { drag = 0f },
                        )
                    },
        )
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(14.dp)
                .pointerInput(Unit) {
                    var drag = 0f
                    detectVerticalDragGestures(
                        onVerticalDrag = { _, amount -> drag += amount },
                        onDragEnd = {
                            if (drag > 44f) shadeOpen = true
                            drag = 0f
                        },
                        onDragCancel = { drag = 0f },
                    )
                },
        )
        // Floating kiosk-mode menu over every launcher (console, single-app,
        // multi-app). Master password: mode switch, safe exit, and a choice
        // of kiosk or main settings. Kiosk PIN: mode switch and restricted
        // kiosk settings only, never main settings or exit. The control
        // shade and radio panels stay above it.
        KioskFloatingMenu(
            preferences = preferences,
            hebrew = hebrew,
            currentMode = mode,
            onOpenKioskSettings = onOpenKioskSettings,
            onOpenMainSettings = onOpenMainSettings,
            onFloatingIcon = { key ->
                when (key) {
                    "wifi" -> radioPanel = "wifi"
                    "bluetooth" -> radioPanel = "bluetooth"
                    "flashlight" -> {
                        if (!flashlightOn &&
                            ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) !=
                            PackageManager.PERMISSION_GRANTED
                        ) {
                            flashlightPermission.launch(android.Manifest.permission.CAMERA)
                        } else {
                            flashlightOn = setFlashlight(context, !flashlightOn, strings)
                        }
                    }
                    // Location/cellular/DND/brightness/volume/media live in
                    // the control shade, which shows only enabled icons.
                    else -> shadeOpen = true
                }
            },
        )
        if (shadeOpen) {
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
                        flashlightOn = setFlashlight(context, !flashlightOn, strings)
                    }
                },
                onOpenSettings = { shadeOpen = false; onOpenSettings() },
                onKioskSettings = { shadeOpen = false; onOpenSettings() },
                onClose = { shadeOpen = false },
                onWifi = { shadeOpen = false; radioPanel = "wifi" },
                onBluetooth = { shadeOpen = false; radioPanel = "bluetooth" },
            )
        }
        when (radioPanel) {
            "wifi" -> ManulWifiPopupDialog(preferences, hebrew) { radioPanel = null }
            "bluetooth" -> ManulBluetoothPopupDialog(hebrew) { radioPanel = null }
        }
        LauncherPairingPrompt(hebrew)
    }
}

@Composable
private fun SingleKioskBody(
    target: String,
    androidTv: Boolean,
    strings: StageNineStrings,
    hebrew: Boolean,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    LaunchedEffect(target) {
        if (target.isNotBlank()) launchApp(context, target, androidTv, strings)
    }
    // Pressing Home from the kiosk app returns to this already-composed
    // screen, so LaunchedEffect does not run again and the user was left
    // on a blank wallpaper with no way back into the app. Relaunch the
    // kiosk app on every return; switching to another launcher recreates
    // this activity in that mode instead (ManulHomeActivity), so this
    // never traps the console/minimal launchers on the kiosk app.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, target, androidTv) {
        var wasPaused = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> wasPaused = true
                Lifecycle.Event.ON_RESUME -> {
                    if (wasPaused && target.isNotBlank()) {
                        wasPaused = false
                        launchApp(context, target, androidTv, strings)
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    if (target.isBlank()) {
        // No app/website chosen yet: say so and offer Settings instead of
        // a blank screen that looks like every launcher is broken.
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (hebrew) "לא נבחרה אפליקציה למצב אפליקציה אחת." else
                        "No app is selected for single-app mode.",
                    color = ManulPalette.text,
                    textAlign = TextAlign.Center,
                )
                Button(onClick = onOpenSettings, modifier = Modifier.padding(top = 16.dp)) {
                    Text(if (hebrew) "בחירת אפליקציה" else "Choose an app")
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
    onOpenUrl: (String) -> Unit,
) {
    val context = LocalContext.current
    var settingsRevision by remember { mutableIntStateOf(0) }
    DisposableEffect(preferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> settingsRevision++ }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val hideNames = remember(settingsRevision) { preferences.getBoolean("stage9_minimal_hide_app_names", false) }
    val showClock = remember(settingsRevision) { preferences.getBoolean("stage9_minimal_show_clock", true) }
    val showDate = remember(settingsRevision) { preferences.getBoolean("stage9_minimal_show_date", true) }
    val showBattery = remember(settingsRevision) { preferences.getBoolean("stage9_minimal_show_battery", true) }
    val approved = remember(settingsRevision) {
        preferences.getStringSet("stage9_multi_apps", emptySet()).orEmpty()
    }
    val apps by androidx.compose.runtime.produceState(initialValue = emptyList<LauncherApp>(), context, approved) {
        value = withContext(Dispatchers.IO) { launcherApps(context).filter { it.packageName in approved } }
    }
    val tiles = remember(settingsRevision) {
        preferences.getStringSet("stage9_web_tiles", emptySet()).orEmpty().filter(::validLockedUrl).sorted()
    }
    val grid = remember(settingsRevision) { preferences.getBoolean("stage9_multi_grid", true) }
    val columns = remember(settingsRevision) { preferences.getInt("stage9_multi_columns", 3).coerceIn(2, 4) }
    val folders = remember(settingsRevision) { loadKioskFolders(preferences) }
    val entries = apps.map { HomeEntry(it.label, it.packageName, null) } +
        tiles.map { HomeEntry(Uri.parse(it).host.orEmpty().removePrefix("www.").ifBlank { it }, null, it) }
    val open: (HomeEntry) -> Unit = { entry ->
        if (entry.url != null) onOpenUrl(entry.url) else launchApp(context, entry.packageName.orEmpty(), androidTv, strings)
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp).padding(top = 12.dp)) {
        HomeHeader(hebrew, preferences, onRadio, onShade, showClock, showDate, showBattery)
        if (entries.isEmpty()) {
            Text(strings.noKioskTiles, Modifier.fillMaxWidth().padding(24.dp), textAlign = TextAlign.Center, color = ManulPalette.text)
        } else if (grid) {
            LazyVerticalGrid(
                GridCells.Fixed(columns),
                Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(entries, key = { it.key }) { entry ->
                    Card(
                        Modifier.fillMaxWidth().stageNineFocusRing().clickable { open(entry) }.focusable(),
                        shape = ManulShapes.medium,
                        border = BorderStroke(1.dp, ManulPalette.border),
                        colors = manulCardColors(),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            HomeEntryIcon(entry, Modifier.size(60.dp))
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
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(entries, key = { it.key }) { entry ->
                    Row(
                        Modifier.fillMaxWidth().clickable { open(entry) }.padding(10.dp).stageNineFocusRing().focusable(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        HomeEntryIcon(entry, Modifier.size(44.dp))
                        if (!hideNames) Text(entry.label, color = ManulPalette.text, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}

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
    val bitmap by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(initialValue = null, uri) {
        value = if (uri == null) null else withContext(Dispatchers.IO) {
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
            }
        }
    }
    val wallpaper = remember(wallpaperRevision) { preferences.getInt("stage9_wallpaper", 0) }
    val amoledBlack = remember(wallpaperRevision) { preferences.getBoolean("stage9_minimal_amoled_black", false) }
    val dimOverlay = remember(wallpaperRevision) { preferences.getBoolean("stage9_minimal_dim_overlay", true) }
    Box(Modifier.fillMaxSize()) {
        if (amoledBlack) Box(Modifier.fillMaxSize().background(ManulPalette.navyDeep))
        else ScenicWallpaper(wallpaper, Modifier.fillMaxSize())
        if (!amoledBlack) {
            bitmap?.let {
                Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            if (dimOverlay) {
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(ManulPalette.navyDeep.copy(alpha = 0.6f), ManulPalette.navyDeep.copy(alpha = 0.8f)))))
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
    val context = LocalContext.current
    var status by remember { mutableStateOf("") }
    DisposableEffect(context, showBattery) {
        fun update() {
            val battery = context.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = battery?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = battery?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
            val connectivity = context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val transports = connectivity.allNetworks.mapNotNull(connectivity::getNetworkCapabilities)
            val wifi = transports.any { it.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) }
            val mobile = transports.any { it.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) }
            val parts = buildList {
                if (showBattery) add(if (level >= 0 && scale > 0) "${level * 100 / scale}%" else "—")
                add("Wi-Fi ${if (wifi) "✓" else "—"}")
                add("${if (hebrew) "סלולרי" else "Mobile"} ${if (mobile) "✓" else "—"}")
            }
            status = parts.joinToString(" · ")
        }
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context, intent: Intent) = update()
        }
        ContextCompat.registerReceiver(context, receiver, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply {
            addAction(android.net.ConnectivityManager.CONNECTIVITY_ACTION)
        }, ContextCompat.RECEIVER_EXPORTED)
        update()
        onDispose { context.unregisterReceiver(receiver) }
    }
    val time = clockText()
    val parsha = remember(time, hebrew) {
        weeklyTorahPortion(LocalDate.now(), preferences.getBoolean("stage9_israel_calendar", Locale.getDefault().country.equals("IL", true)), hebrew)
    }
    Card(
        Modifier.fillMaxWidth().padding(bottom = 8.dp),
        shape = ManulShapes.medium,
        border = BorderStroke(1.dp, ManulPalette.border),
        colors = CardDefaults.cardColors(containerColor = ManulPalette.surface.copy(alpha = 0.9f)),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    if (showClock) Text(time, color = ManulPalette.text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    if (showDate) Text("${hebrewDate(hebrew)} · ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date())}", color = ManulPalette.secondary, style = MaterialTheme.typography.labelSmall)
                    if (parsha != null) Text("${if (hebrew) "פרשת" else "Parashat"} $parsha", color = ManulPalette.primary, style = MaterialTheme.typography.labelSmall)
                }
                HomeHudButton("Wi-Fi") { onRadio("wifi") }
                HomeHudButton("BT") { onRadio("bluetooth") }
                HomeHudButton("⚙", onShade)
            }
            Text(status, color = ManulPalette.secondary, style = MaterialTheme.typography.labelSmall)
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
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            consoleSettingsRevision++
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    // Same All/Games/None assignments as the console in Settings
    // (launcherAppAssignments): "none" is hidden from both menus and the
    // Games menu shows only Games apps. This screen previously used its
    // own legacy parsing, so the Home console showed different apps than
    // the Settings console for the same selection.
    val categoryAssignments = remember(consoleSettingsRevision) {
        launcherAppAssignments(preferences)
    }
    val pinnedPackages = remember(consoleSettingsRevision) {
        preferences.getStringSet(CONSOLE_PINNED, emptySet()).orEmpty()
    }
    val allApps by androidx.compose.runtime.produceState(initialValue = emptyList<LauncherApp>(), context) {
        value = withContext(Dispatchers.IO) { launcherApps(context) }
    }
    val apps = allApps.filter { app ->
        val assigned = categoryAssignments[app.packageName] ?: "all"
        (pinnedPackages.isEmpty() || app.packageName in pinnedPackages) &&
            when (filter) {
                1 -> assigned == "games"
                else -> assigned == "all"
            } &&
            (query.isBlank() || app.label.contains(query, ignoreCase = true) || app.packageName.contains(query, ignoreCase = true))
    }
    LaunchedEffect(allApps, apps, selectedPackage) {
        // Do not touch the saved console selection while the app list is
        // still loading: the empty initial list used to reset it to the
        // first app on every entry, so the console always opened on the
        // same app. The console selection is its own key and is never
        // written by single-app or minimal-launcher use.
        if (allApps.isNotEmpty() && apps.isNotEmpty() &&
            apps.none { it.packageName == selectedPackage }
        ) {
            selectConsoleApp(apps.first().packageName)
        }
    }
    val large = preferences.getBoolean("stage9_tv_tiles", false)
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
                    android.view.KeyEvent.KEYCODE_BUTTON_SELECT -> { drawer = true; filter = 0; true }
                    android.view.KeyEvent.KEYCODE_BUTTON_Y,
                    android.view.KeyEvent.KEYCODE_BUTTON_START -> { onShade(); true }
                    else -> false
                }
            }
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        ConsoleHud(
            strings = strings,
            page = if (drawer) "drawer" else "overview",
            filter = filter,
            onFilter = { filter = it },
            onBack = { drawer = false; query = "" },
            onQuickSettings = onShade,
            onSearch = { drawer = true; filter = 0 },
            onWifi = { onRadio("wifi") },
            onBluetooth = { onRadio("bluetooth") },
            consoleMode = true,
            onSettings = onSettings,
            onExit = onSettings,
        )
        if (drawer) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(if (hebrew) "חיפוש אפליקציה" else "Search apps") },
                modifier = Modifier.fillMaxWidth().stageNineFocusRing(),
                singleLine = true,
            )
        }
        if (selected == null) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(strings.noApps, color = ManulPalette.text)
            }
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(apps, key = { it.packageName }) { app ->
                        val isSelected = app.packageName == selected?.packageName
                        Card(
                            Modifier.width(if (large) 140.dp else 110.dp).height(if (large) 138.dp else 112.dp)
                                .onFocusChanged { if (it.isFocused) selectConsoleApp(app.packageName) }
                                .clickable { selectConsoleApp(app.packageName) }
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
                        }
                    }
                }
            }
            Card(
                Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp),
                shape = ManulShapes.large,
                border = BorderStroke(1.dp, ManulPalette.steel),
                colors = manulCardColors(),
            ) {
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.linearGradient(
                            listOf(ManulPalette.primaryContainer, ManulPalette.surface, ManulPalette.navy)
                        )
                    )
                ) {
                    Box(
                        Modifier.align(Alignment.TopEnd).size(220.dp)
                            .background(ManulPalette.primary.copy(alpha = 0.13f), RoundedCornerShape(110.dp))
                    )
                    Row(
                        Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(22.dp),
                    ) {
                        Box(
                            Modifier.size(if (large) 116.dp else 92.dp)
                                .background(ManulPalette.primary.copy(alpha = 0.33f), ManulShapes.large)
                                .border(1.dp, ManulPalette.primary.copy(alpha = 0.4f), ManulShapes.large),
                            contentAlignment = Alignment.Center,
                        ) {
                            LauncherAppIcon(selected, Modifier.size(if (large) 88.dp else 68.dp))
                        }
                        Column(
                            Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                if (hebrew) "מוכן להפעלה" else "READY TO PLAY",
                                color = ManulPalette.primary,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                selected.label,
                                color = ManulPalette.text,
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                if (hebrew) "לחץ להפעלה · בחר משחק אחר מהשורה למטה" else "Press launch · Choose another title below",
                                color = ManulPalette.secondaryText,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Button(
                                onClick = { launchApp(context, selected.packageName, androidTv, strings) },
                                modifier = Modifier.stageNineFocusRing(),
                            ) {
                                Text(if (hebrew) "▶  הפעל עכשיו" else "▶  PLAY NOW")
                            }
                        }
                    }
                }
            }

        }
    }
}
