package com.manul.lock

import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.kosherjava.zmanim.hebrewcalendar.HebrewDateFormatter
import com.kosherjava.zmanim.hebrewcalendar.JewishCalendar
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale

private const val CONSOLE_PINNED = "stage9_pinned_apps"

@Composable
internal fun ManulHomeScreen(
    preferences: SharedPreferences,
    hebrew: Boolean,
    mode: String,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val strings = StageNineStrings(hebrew)
    var shadeOpen by remember { mutableStateOf(false) }
    var flashlightOn by remember { mutableStateOf(false) }
    val androidTv = preferences.getBoolean("stage9_android_tv_mode", false)
    val flashlightPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) flashlightOn = setFlashlight(context, true, strings)
    }
    DisposableEffect(flashlightOn) {
        onDispose { if (flashlightOn) setFlashlight(context, false, strings) }
    }
    val singleTarget = preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_TARGET, null).orEmpty()
    val singleUrl = preferences.getString(ManulHomeLauncher.SINGLE_KIOSK_WEBSITE, null).orEmpty()
    var openUrl by remember {
        mutableStateOf(if (mode == "single" && singleTarget.isBlank() && validLockedUrl(singleUrl)) singleUrl else null)
    }
    BackHandler(enabled = shadeOpen || (openUrl != null && mode != "single")) {
        if (shadeOpen) shadeOpen = false else openUrl = null
    }


    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .pointerInput(preferences) {
                var taps = 0
                var lastTap = 0L
                detectTapGestures { point ->
                    val inTopCorner = point.y < size.height * 0.09f &&
                        (point.x < size.width * 0.12f || point.x > size.width * 0.88f)
                    if (inTopCorner && preferences.getBoolean("stage9_triple_tap_shade", false)) {
                        val now = System.currentTimeMillis()
                        taps = if (now - lastTap < 700L) taps + 1 else 1
                        lastTap = now
                        if (taps >= 3) {
                            shadeOpen = true
                            taps = 0
                        }
                    }
                }
            },
    ) {
        val url = openUrl
        when {
            url != null -> LockedWebTile(
                url = url,
                hebrew = hebrew,
                showHeader = false,
                onBack = { if (mode != "single") openUrl = null },
            )
            mode == "single" -> SingleKioskBody(singleTarget, androidTv, strings)
            mode == "multi_home" -> MultiHome(preferences, hebrew, androidTv, strings) { openUrl = it }
            else -> ConsoleHome(preferences, hebrew, androidTv, strings)
        }
        if (url != null && mode != "single") {
            Text(
                "✕",
                Modifier.align(Alignment.BottomEnd).padding(16.dp)
                    .background(Color(0xAA000000), RoundedCornerShape(24.dp))
                    .clickable { openUrl = null }.padding(horizontal = 16.dp, vertical = 8.dp),
                color = Color.White,
            )
        }
        if (preferences.getBoolean("stage9_left_edge_shade", false)) {
            Box(
                Modifier.align(Alignment.CenterStart).width(18.dp).fillMaxHeight()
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
        }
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
            )
        }
    }
}

@Composable
private fun SingleKioskBody(target: String, androidTv: Boolean, strings: StageNineStrings) {
    val context = LocalContext.current
    LaunchedEffect(target) {
        if (target.isNotBlank()) launchApp(context, target, androidTv, strings)
    }
    if (target.isNotBlank()) {
        Box(
            Modifier.fillMaxSize().clickable { launchApp(context, target, androidTv, strings) },
            contentAlignment = Alignment.Center,
        ) {
            LauncherAppIcon(LauncherApp("", target, 0), Modifier.size(96.dp))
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
    onOpenUrl: (String) -> Unit,
) {
    val context = LocalContext.current
    val approved = remember(preferences) {
        preferences.getStringSet("stage9_multi_apps", emptySet()).orEmpty()
    }
    val apps = remember(context, approved) { launcherApps(context).filter { it.packageName in approved } }
    val tiles = remember(preferences) {
        preferences.getStringSet("stage9_web_tiles", emptySet()).orEmpty().filter(::validLockedUrl).sorted()
    }
    val grid = preferences.getBoolean("stage9_multi_grid", true)
    val columns = preferences.getInt("stage9_multi_columns", 3).coerceIn(2, 5)
    val parsha = remember(hebrew) {
        weeklyTorahPortion(
            LocalDate.now(),
            preferences.getBoolean("stage9_israel_calendar", Locale.getDefault().country.equals("IL", true)),
            hebrew,
        )
    }
    val entries = apps.map { HomeEntry(it.label, it.packageName, null) } +
        tiles.map { HomeEntry(Uri.parse(it).host.orEmpty().removePrefix("www.").ifBlank { it }, null, it) }
    val open: (HomeEntry) -> Unit = { entry ->
        if (entry.url != null) onOpenUrl(entry.url) else launchApp(context, entry.packageName.orEmpty(), androidTv, strings)
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(top = 28.dp)) {
        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(clockText(), style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Light, color = Color.White)
            Text(hebrewDate(hebrew), color = Color(0xFFB0BEC5))
            parsha?.let {
                Text(
                    "${if (hebrew) "פרשת השבוע" else "Parashat HaShavua"}: $it",
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        if (entries.isEmpty()) {
            Text(strings.noKioskTiles, Modifier.fillMaxWidth().padding(24.dp), textAlign = TextAlign.Center, color = Color.White)
        } else if (grid) {
            LazyVerticalGrid(
                GridCells.Fixed(columns),
                Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(entries, key = { it.key }) { entry ->
                    Column(
                        Modifier.clickable { open(entry) }.padding(6.dp).stageNineFocusRing().focusable(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        HomeEntryIcon(entry, Modifier.size(56.dp))
                        Text(entry.label, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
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
                        Text(entry.label, color = Color.White, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}

private data class HomeEntry(val label: String, val packageName: String?, val url: String?) {
    val key get() = packageName ?: url.orEmpty()
}

@Composable
private fun HomeEntryIcon(entry: HomeEntry, modifier: Modifier) {
    if (entry.packageName != null) {
        LauncherAppIcon(LauncherApp(entry.label, entry.packageName, 0), modifier)
    } else {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
            Text("🌐")
        }
    }
}

@Composable
private fun ConsoleHome(
    preferences: SharedPreferences,
    hebrew: Boolean,
    androidTv: Boolean,
    strings: StageNineStrings,
) {
    val context = LocalContext.current
    var filter by remember { mutableIntStateOf(0) }
    val pinned = remember(preferences) { preferences.getStringSet(CONSOLE_PINNED, emptySet()).orEmpty() }
    val allApps = remember(context) { launcherApps(context) }
    val apps = allApps.filter { app ->
        (pinned.isEmpty() || app.packageName in pinned) && when (filter) {
            1 -> app.category == ApplicationInfo.CATEGORY_GAME
            2 -> app.category != ApplicationInfo.CATEGORY_GAME
            3 -> app.category in setOf(
                ApplicationInfo.CATEGORY_PRODUCTIVITY, ApplicationInfo.CATEGORY_MAPS,
                ApplicationInfo.CATEGORY_NEWS, ApplicationInfo.CATEGORY_SOCIAL, ApplicationInfo.CATEGORY_UNDEFINED,
            )
            else -> true
        }
    }
    val large = preferences.getBoolean("stage9_tv_tiles", false)
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp)) {
        ConsoleHud(
            strings = strings,
            page = "overview",
            filter = filter,
            onFilter = { filter = it },
            onBack = {},
            onQuickSettings = {},
            onSearch = {},
        )
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (apps.isEmpty()) {
                Text(strings.noApps, color = Color.White)
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(apps, key = { it.packageName }) { app ->
                        Card(
                            Modifier.width(if (large) 220.dp else 170.dp).height(if (large) 300.dp else 240.dp)
                                .clickable { launchApp(context, app.packageName, androidTv, strings) }
                                .stageNineFocusRing().focusable(),
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        ) {
                            Column(
                                Modifier.fillMaxSize().padding(14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    LauncherAppIcon(app, Modifier.size(if (large) 120.dp else 88.dp))
                                }
                                Text(app.label, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }
}
