@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)

package com.manul.lock

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.zIndex
import java.text.DateFormat
import java.util.Date
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val POCO_STATE_KEY = "poco_launcher_state_v1"
private const val POCO_HIDDEN_KEY = "poco_launcher_hidden_apps"
private const val POCO_CATEGORIES_KEY = "poco_launcher_custom_categories"
private const val POCO_RECENT_KEY = "poco_launcher_recent_apps"
private const val POCO_KNOWN_PACKAGES_KEY = "poco_known_packages"
private const val POCO_WIDGET_HOST_ID = 0x504f434f

/**
 * The one AppWidgetHost for this app process. Every widget view,
 * allocation, bind, configure and delete goes through this same
 * listening host: views created by a fresh non-listening host render
 * the cached RemoteViews once and then never receive updates or
 * clicks, which is exactly "shows a widget but does not run it".
 */
internal object PocoWidgetHost {
    private var host: AppWidgetHost? = null
    private var listeners = 0

    @Synchronized
    fun get(context: Context): AppWidgetHost {
        val existing = host
        if (existing != null) return existing
        return AppWidgetHost(context.applicationContext, POCO_WIDGET_HOST_ID)
            .also { host = it }
    }

    @Synchronized
    fun acquire(context: Context): AppWidgetHost {
        val current = get(context)
        if (listeners == 0) runCatching { current.startListening() }
        listeners++
        return current
    }

    @Synchronized
    fun release() {
        listeners = (listeners - 1).coerceAtLeast(0)
        if (listeners == 0) host?.let { runCatching { it.stopListening() } }
    }
}

/** Asks a bound widget's provider for a fresh RemoteViews update. */
internal fun requestPocoWidgetUpdate(context: Context, widgetId: Int) {
    val manager = AppWidgetManager.getInstance(context)
    val info = manager.getAppWidgetInfo(widgetId) ?: return
    runCatching {
        context.sendBroadcast(
            Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                .setComponent(info.provider)
                .putExtra(
                    AppWidgetManager.EXTRA_APPWIDGET_IDS,
                    intArrayOf(widgetId),
                ),
        )
    }
}

/**
 * Main system Settings, never Safety & Emergency. A raw
 * ACTION_SETTINGS or getLaunchIntentForPackage("com.android.settings")
 * resolves to the emergency sub-screen alias on some vendor builds,
 * so the verified main component is named explicitly and the task
 * is cleared of any sub-screen left on top.
 */
internal fun mainSettingsIntent(context: Context): Intent {
    val pm = context.packageManager
    val candidates = mutableListOf<Pair<String, String>>()
    listOf(
        "com.android.settings" to "com.android.settings.Settings",
        "com.android.settings" to "com.android.settings.MainSettings",
        "com.android.settings" to "com.android.settings.SettingsActivity",
    ).forEach { candidate ->
        val enabled = runCatching {
            pm.getActivityInfo(ComponentName(candidate.first, candidate.second), 0)
                .let { it.enabled && it.applicationInfo.enabled }
        }.getOrDefault(false)
        if (enabled) candidates += candidate
    }
    runCatching {
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(
            Intent(Settings.ACTION_SETTINGS), PackageManager.MATCH_ALL,
        )
    }.getOrDefault(emptyList()).forEach { resolved ->
        val info = resolved.activityInfo ?: return@forEach
        if (info.enabled) candidates += info.packageName to info.name
    }
    val chosen = chooseMainSettingsComponent(candidates.distinct())
    return if (chosen != null) {
        Intent(Intent.ACTION_MAIN)
            .setComponent(ComponentName(chosen.first, chosen.second))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    } else {
        Intent(Settings.ACTION_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }
}

internal fun isMainSettingsPackage(packageName: String): Boolean =
    packageName == "com.android.settings" || packageName.endsWith(".settings")

/**
 * Bumped by ManulHomeActivity on every HOME intent. The full launcher
 * observes it and resets to the default page with drawer, folder,
 * search and edit closed, like the stock launcher. Recents and the
 * gesture input consumer stay with the system recents component:
 * Android only allows the app named in config_recentsComponentName
 * (or a privileged INPUT_CONSUMER holder) to own them, so Manul does
 * not fake a Recents screen.
 */
internal object PocoHomePressSignal {
    var count by mutableIntStateOf(0)
}

/** A system flow (widget bind/configure, file picker, role request)
 * is waiting for its result: hosts must not close the dialog that
 * owns the result launcher on ON_PAUSE/ON_STOP, or the result is lost. */
internal object ExternalResultPending {
    @Volatile var active: Boolean = false
}

internal fun pocoShouldCloseOverlaysOnPause(externalResultPending: Boolean): Boolean =
    !externalResultPending

/**
 * Keyboard autofocus is ONLY for an explicit tap on Search on the
 * Home screen. Opening the drawer (swipe up / drawer button), the
 * widget picker or any other surface must never raise the keyboard:
 * the user asked for the apps, not for typing. Those fields focus
 * only when the user taps inside them.
 */
@Composable
internal fun Modifier.launcherSearchAutoFocus(): Modifier {
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(focusRequester) {
        // One frame for the drawer/dialog to place the field; asking
        // before placement can drop the request (and the keyboard).
        androidx.compose.runtime.withFrameNanos { }
        runCatching { focusRequester.requestFocus() }
        keyboard?.show()
    }
    DisposableEffect(focusRequester) {
        // Closing the search takes the keyboard with it.
        onDispose { keyboard?.hide() }
    }
    return this.focusRequester(focusRequester)
}

/**
 * Keep the system back-gesture from eating edge drags on this view
 * (small screens especially: the gesture inset covers a large share
 * of a narrow display, so a side-menu handle at the physical edge
 * never saw the drag). API 29+; older versions keep the wider handle.
 */
@Composable
internal fun Modifier.edgeGestureExclusion(): Modifier {
    val view = LocalView.current
    return this.onGloballyPositioned { coordinates ->
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val pos = coordinates.positionInWindow()
            view.systemGestureExclusionRects = listOf(
                android.graphics.Rect(
                    pos.x.toInt(), pos.y.toInt(),
                    (pos.x + coordinates.size.width).toInt(),
                    (pos.y + coordinates.size.height).toInt(),
                ),
            )
        }
    }
}

/** The provider's original/default span (see [pocoWidgetDefaultSpan]). */
private fun pocoOriginalWidgetSpan(
    info: AppWidgetProviderInfo,
    maxColumns: Int = Int.MAX_VALUE,
    maxRows: Int = Int.MAX_VALUE,
): Pair<Int, Int> = pocoWidgetDefaultSpan(
    minWidthDp = info.minWidth,
    minHeightDp = info.minHeight,
    targetCellWidth = if (android.os.Build.VERSION.SDK_INT >= 31) info.targetCellWidth else 0,
    targetCellHeight = if (android.os.Build.VERSION.SDK_INT >= 31) info.targetCellHeight else 0,
    maxColumns = maxColumns,
    maxRows = maxRows,
)

private data class PocoSettings(
    val columns: Int = 4,
    val rows: Int = 6,
    val iconScale: Float = 1f,
    val showLabels: Boolean = true,
    val showBadges: Boolean = true,
    val lockLayout: Boolean = false,
    val fillGaps: Boolean = false,
    val drawerCategories: Boolean = false,
    val drawerDark: Boolean = true,
    val doubleTapLock: Boolean = true,
    val swipeDownShade: Boolean = true,
    val swipeUpDrawer: Boolean = true,
    val pinchEdit: Boolean = true,
    val transition: Int = 0,
    val theme: Int = 0,
    val iconPack: String = "",
    val alphabetIndex: Boolean = true,
    val suggestedApps: Boolean = false,
    val vaultEnabled: Boolean = true,
    val autoGrid: Boolean = true,
    val textScale: Float = 1f,
    val spacingScale: Float = 1f,
    val cornerRadius: Int = 24,
    val dockOpacity: Float = 0.28f,
    val animations: Boolean = true,
    val drawerColumns: Int = 0,
    val folderColumns: Int = 4,
    val searchBar: Boolean = true,
    val swipeUpAction: Int = 0, // 0 drawer, 1 search, 2 vault
    val drawerTransparency: Float = 0.95f,
    val iconBackground: Int = 0,
    val dockColumns: Int = 5,
    val animationSpeed: Float = 1f,
    val language: Int = 0, // 0 Hebrew (default), 1 English
    val wallpaperPalette: Boolean = false,
    val pressLight: Boolean = true,
    val folderGlass: Boolean = true,
    val hideOwnIcon: Boolean = false,
    val homeMode: Int = 1, // POCO 8: 0 classic, 1 with drawer, 2 lite
    val addNewAppsToHome: Boolean = true,
    val labelMode: Int = 0, // 0 show, 1 hide everywhere, 2 widgets only
    val drawerBackground: Int = 0, // 0 auto, 1 light, 2 dark
    val iconStyle: Int = 0, // 0 system, 1 classic, 2 boundless
    val sideMenu: Boolean = true,
    val sideMenuRight: Boolean = true,
)

private fun loadPocoSettings(p: SharedPreferences): PocoSettings {
    // 1371 defaulted wallpaper colors on and painted the whole drawer
    // with the wallpaper accent (red on the device). One-time reset to
    // the neutral POCO-like drawer; the user can turn it back on.
    if (!p.getBoolean("poco_wallpaper_palette_v2", false)) {
        p.edit().putBoolean("poco_wallpaper_palette", false)
            .putBoolean("poco_wallpaper_palette_v2", true).apply()
    }
    return PocoSettings(
    columns = p.getInt("poco_columns", 4).coerceIn(3, 6),
    rows = p.getInt("poco_rows", 6).coerceIn(4, 9),
    iconScale = p.getInt("poco_icon_scale", 100).coerceIn(75, 130) / 100f,
    showLabels = p.getInt("poco_label_mode", 0) == 0 && p.getBoolean("poco_show_labels", true),
    showBadges = p.getBoolean("poco_show_badges", true),
    lockLayout = p.getBoolean("poco_lock_layout", false),
    fillGaps = p.getBoolean("poco_fill_gaps", false),
    drawerCategories = false,
    drawerDark = p.getBoolean("poco_drawer_dark", true),
    doubleTapLock = p.getBoolean("poco_double_tap_lock", true),
    swipeDownShade = p.getBoolean("poco_swipe_down_shade", true),
    swipeUpDrawer = p.getBoolean("poco_swipe_up_drawer", true),
    pinchEdit = p.getBoolean("poco_pinch_edit", true),
    transition = p.getInt("poco_transition", 0).coerceIn(0, 3),
    theme = p.getInt("poco_theme", 0).coerceIn(0, 2),
    iconPack = p.getString("poco_icon_pack", "").orEmpty(),
    alphabetIndex = p.getBoolean("poco_alphabet_index", true),
    suggestedApps = false,
    vaultEnabled = p.getBoolean("poco_vault_enabled", true),
    autoGrid = p.getBoolean("poco_auto_grid", true),
    textScale = p.getInt("poco_text_scale", 100).coerceIn(80, 130) / 100f,
    spacingScale = p.getInt("poco_spacing_scale", 100).coerceIn(70, 140) / 100f,
    cornerRadius = p.getInt("poco_corner_radius", 24).coerceIn(8, 36),
    dockOpacity = p.getInt("poco_dock_opacity", 28).coerceIn(0, 70) / 100f,
    animations = p.getBoolean("poco_animations", true),
    drawerColumns = p.getInt("poco_drawer_columns", 0).coerceIn(0, 6),
    folderColumns = p.getInt("poco_folder_columns", 4).coerceIn(3, 5),
    searchBar = p.getBoolean("poco_search_bar", true),
    swipeUpAction = p.getInt("poco_swipe_up_action", 0).coerceIn(0, 2),
    drawerTransparency = p.getInt("poco_drawer_transparency", 95).coerceIn(0, 100) / 100f,
    iconBackground = p.getInt("poco_icon_background", 0).coerceIn(0, 5),
    dockColumns = p.getInt("poco_dock_columns", 5).coerceIn(4, 6),
    animationSpeed = p.getInt("poco_animation_speed", 100).coerceIn(50, 200) / 100f,
    language = p.getInt("poco_language", 0).coerceIn(0, 1),
    wallpaperPalette = p.getBoolean("poco_wallpaper_palette", false),
    pressLight = p.getBoolean("poco_press_light", true),
    folderGlass = p.getBoolean("poco_folder_glass", true),
        hideOwnIcon = p.getBoolean("poco_hide_own_icon", false),
        homeMode = p.getInt("poco_home_mode", 1).coerceIn(0, 2),
        addNewAppsToHome = p.getBoolean("poco_add_new_apps", true),
        labelMode = p.getInt("poco_label_mode", 0).coerceIn(0, 2),
        drawerBackground = p.getInt("poco_drawer_background", 0).coerceIn(0, 2),
        iconStyle = p.getInt("poco_icon_style", 0).coerceIn(0, 2),
        sideMenu = p.getBoolean("poco_side_menu", true),
        sideMenuRight = p.getBoolean("poco_side_menu_right", true),
    )
}

private fun savePocoSettings(p: SharedPreferences, s: PocoSettings) {
    p.edit()
        .putInt("poco_columns", s.columns).putInt("poco_rows", s.rows)
        .putInt("poco_icon_scale", (s.iconScale * 100).roundToInt())
        .putBoolean("poco_show_labels", s.showLabels)
        .putBoolean("poco_show_badges", s.showBadges)
        .putBoolean("poco_lock_layout", s.lockLayout)
        .putBoolean("poco_fill_gaps", s.fillGaps)
        .putBoolean("poco_drawer_categories", s.drawerCategories)
        .putBoolean("poco_drawer_dark", s.drawerDark)
        .putBoolean("poco_double_tap_lock", s.doubleTapLock)
        .putBoolean("poco_swipe_down_shade", s.swipeDownShade)
        .putBoolean("poco_swipe_up_drawer", s.swipeUpDrawer)
        .putBoolean("poco_pinch_edit", s.pinchEdit)
        .putInt("poco_transition", s.transition).putInt("poco_theme", s.theme)
        .putString("poco_icon_pack", s.iconPack)
        .putBoolean("poco_alphabet_index", s.alphabetIndex)
        .putBoolean("poco_suggested_apps", s.suggestedApps)
        .putBoolean("poco_vault_enabled", s.vaultEnabled)
        .putBoolean("poco_auto_grid", s.autoGrid)
        .putInt("poco_text_scale", (s.textScale * 100).roundToInt())
        .putInt("poco_spacing_scale", (s.spacingScale * 100).roundToInt())
        .putInt("poco_corner_radius", s.cornerRadius)
        .putInt("poco_dock_opacity", (s.dockOpacity * 100).roundToInt())
        .putBoolean("poco_animations", s.animations)
        .putInt("poco_drawer_columns", s.drawerColumns)
        .putInt("poco_folder_columns", s.folderColumns)
        .putBoolean("poco_search_bar", s.searchBar)
        .putInt("poco_swipe_up_action", s.swipeUpAction)
        .putInt("poco_drawer_transparency", (s.drawerTransparency * 100).roundToInt())
        .putInt("poco_icon_background", s.iconBackground)
        .putInt("poco_dock_columns", s.dockColumns)
        .putInt("poco_animation_speed", (s.animationSpeed * 100).roundToInt())
        .putInt("poco_language", s.language)
        .putBoolean("poco_wallpaper_palette", s.wallpaperPalette)
        .putBoolean("poco_press_light", s.pressLight)
        .putBoolean("poco_folder_glass", s.folderGlass)
        .putBoolean("poco_hide_own_icon", s.hideOwnIcon)
        .putInt("poco_home_mode", s.homeMode)
        .putBoolean("poco_add_new_apps", s.addNewAppsToHome)
        .putInt("poco_label_mode", s.labelMode)
        .putInt("poco_drawer_background", s.drawerBackground)
        .putInt("poco_icon_style", s.iconStyle)
        .putBoolean("poco_side_menu", s.sideMenu)
        .putBoolean("poco_side_menu_right", s.sideMenuRight)
        .apply()
}

private data class PocoAppState(
    val app: LauncherApp,
    val enabled: Boolean,
    val suspended: Boolean,
    val installed: Boolean,
) {
    val blocked: Boolean get() = app.hidden || !enabled || suspended || !installed
}

private fun loadPocoCatalog(context: Context): List<PocoAppState> {
    val pm = context.packageManager
    return launcherApps(context).map { app ->
        val info = runCatching {
            pm.getApplicationInfo(app.packageName, PackageManager.MATCH_ALL)
        }.getOrNull()
        PocoAppState(
            app = app,
            enabled = info?.enabled == true,
            suspended = info != null && info.flags and ApplicationInfo.FLAG_SUSPENDED != 0,
            installed = info != null,
        )
    }
}

private fun categoryName(category: Int, hebrew: Boolean): String = when (category) {
    ApplicationInfo.CATEGORY_GAME -> if (hebrew) "משחקים" else "Games"
    ApplicationInfo.CATEGORY_AUDIO -> if (hebrew) "שמע" else "Audio"
    ApplicationInfo.CATEGORY_VIDEO -> if (hebrew) "וידאו" else "Video"
    ApplicationInfo.CATEGORY_IMAGE -> if (hebrew) "תמונות" else "Photos"
    ApplicationInfo.CATEGORY_SOCIAL -> if (hebrew) "חברתי" else "Social"
    ApplicationInfo.CATEGORY_NEWS -> if (hebrew) "חדשות" else "News"
    ApplicationInfo.CATEGORY_MAPS -> if (hebrew) "מפות" else "Maps"
    ApplicationInfo.CATEGORY_PRODUCTIVITY -> if (hebrew) "עבודה" else "Productivity"
    ApplicationInfo.CATEGORY_ACCESSIBILITY -> if (hebrew) "נגישות" else "Accessibility"
    else -> if (hebrew) "כלים" else "Tools"
}

private fun loadCustomCategories(p: SharedPreferences): Map<String, String> = runCatching {
    val obj = JSONObject(p.getString(POCO_CATEGORIES_KEY, "{}").orEmpty())
    buildMap { obj.keys().forEach { key -> put(key, obj.optString(key)) } }
}.getOrDefault(emptyMap())

private fun saveCustomCategories(p: SharedPreferences, map: Map<String, String>) {
    val obj = JSONObject()
    map.forEach { (pkg, category) -> obj.put(pkg, category) }
    p.edit().putString(POCO_CATEGORIES_KEY, obj.toString()).apply()
}

private fun dominantColorBucket(bitmap: Bitmap?): Int {
    if (bitmap == null) return -1
    var r = 0L; var g = 0L; var b = 0L; var count = 0L
    val stepX = maxOf(1, bitmap.width / 12)
    val stepY = maxOf(1, bitmap.height / 12)
    var y = stepY / 2
    while (y < bitmap.height) {
        var x = stepX / 2
        while (x < bitmap.width) {
            val pixel = bitmap.getPixel(x, y)
            if (android.graphics.Color.alpha(pixel) > 80) {
                r += android.graphics.Color.red(pixel)
                g += android.graphics.Color.green(pixel)
                b += android.graphics.Color.blue(pixel)
                count++
            }
            x += stepX
        }
        y += stepY
    }
    if (count == 0L) return -1
    val rr = (r / count).toInt(); val gg = (g / count).toInt(); val bb = (b / count).toInt()
    val max = maxOf(rr, gg, bb); val min = minOf(rr, gg, bb)
    if (max - min < 28) return if (max > 190) 7 else 6
    return when {
        rr >= gg && rr >= bb && gg > bb + 35 -> 2 // orange/yellow family
        rr >= gg && rr >= bb -> 0 // red/pink
        gg >= rr && gg >= bb -> 3 // green
        bb >= rr && bb >= gg && rr > gg + 25 -> 5 // purple
        else -> 4 // blue/cyan
    }
}

private val pocoFolderColors = listOf(
    Color(0x4DFFFFFF), Color(0xCC3E63DD), Color(0xCC30A46C),
    Color(0xCCE5484D), Color(0xCCF76B15), Color(0xCC8E4EC6),
)

private val pocoColorBuckets = listOf(
    Color(0xFFE5484D), Color(0xFFF76B15), Color(0xFFFFC53D), Color(0xFF46A758),
    Color(0xFF0091FF), Color(0xFF8E4EC6), Color(0xFF697177), Color(0xFFF5F5F5),
)

@Composable
private fun PocoAppIcon(
    app: LauncherApp,
    modifier: Modifier = Modifier,
    iconPack: String = "",
    cornerRadius: Int = 24,
    iconBackground: Int = 0,
    iconStyle: Int = 0,
) {
    val context = LocalContext.current
    var bitmap by remember(app.packageName, iconPack) {
        mutableStateOf(if (iconPack.isBlank()) LauncherIconCache.peek(app.packageName) else null)
    }
    LaunchedEffect(app.packageName, iconPack) {
        // Real icon, with retries: a transient PackageManager failure
        // must never leave a permanent generic tile. No letter
        // placeholder either -- a letter tile marked hidden apps out.
        var attempt = 0
        while (bitmap == null && attempt < 4) {
            bitmap = withContext(Dispatchers.IO) {
                loadIconPackBitmap(context, iconPack, app.packageName)
                    ?: LauncherIconCache.load(context, app.packageName)
            }
            if (bitmap == null) {
                attempt++
                kotlinx.coroutines.delay(350L * attempt)
            }
        }
    }
    if (bitmap == null) {
        Box(
            modifier.clip(RoundedCornerShape(cornerRadius.dp))
                .background(Color(0xFF2A3350)),
        )
    } else {
        val background = pocoFolderColors.getOrNull(iconBackground)
        // Classic style / chosen icon background: a real plate behind a
        // slightly inset icon (before, the opaque icon hid the plate).
        // Boundless: icon fills the whole tile, no plate.
        val plate = when {
            iconBackground > 0 && background != null -> background
            iconStyle == 1 -> Color.White.copy(alpha = 0.92f)
            else -> null
        }
        Box(
            modifier.clip(RoundedCornerShape(cornerRadius.dp))
                .then(if (plate != null) Modifier.background(plate) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bitmap = bitmap!!.asImageBitmap(),
                contentDescription = app.label,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(if (plate != null) 0.82f else 1f)
                    .clip(RoundedCornerShape(cornerRadius.dp)),
            )
        }
    }
}

/** Packages present in the catalog that were not known before:
 *  genuinely newly installed apps (not ones merely unhidden, since
 *  the catalog is loaded with MATCH_ALL and keeps hidden rows). */
internal fun pocoNewPackages(known: Set<String>, catalog: Set<String>): Set<String> =
    catalog - known

/** Which revision a preference change must bump. Catalog changes
 * (scheduled/hidden apps) reload the app catalog; launcher settings
 * (wallpaper, grid, labels...) must not: one shared revision made
 * every settings tweak re-scan every installed app. */
internal enum class PocoRevisionTarget { CATALOG, SETTINGS, BOTH, NONE }

internal fun pocoRevisionTarget(key: String?): PocoRevisionTarget = when {
    key == null -> PocoRevisionTarget.BOTH
    key.startsWith("stage10_") || key == POCO_HIDDEN_KEY ||
        "hidden" in key || "blocked" in key || "schedule" in key ->
        PocoRevisionTarget.CATALOG
    key.startsWith("poco_") || key.startsWith("stage9_") ->
        PocoRevisionTarget.SETTINGS
    // Unrelated Manul preferences share this file in the built-in
    // launcher; they must not re-scan the catalog or reload settings.
    else -> PocoRevisionTarget.NONE
}

/** Wallpaper blur: real RenderEffect blur only exists on API 31+;
 * below that the fallback is a stronger scrim, never a fake blur. */
internal enum class PocoWallpaperBlurMode { NONE, BLUR, SCRIM_FALLBACK }

internal fun pocoWallpaperBlurMode(sdkInt: Int, overlayOpen: Boolean): PocoWallpaperBlurMode =
    when {
        !overlayOpen -> PocoWallpaperBlurMode.NONE
        sdkInt >= 31 -> PocoWallpaperBlurMode.BLUR
        else -> PocoWallpaperBlurMode.SCRIM_FALLBACK
    }

/** Exact package of an appfilter component value, e.g.
 * "ComponentInfo{com.example.app/com.example.app.Main}" -> the package.
 * Substring matching could pick another app whose name contains it. */
internal fun appfilterComponentPackage(component: String): String? {
    val inner = component.substringAfter('{', component).substringBefore('}')
    val pkg = inner.substringBefore('/').trim()
    return pkg.takeIf { it.isNotBlank() && '/' in inner }
}

// Parsed appfilter per icon pack (pack + its update time), and the
// rendered bitmaps: parsing the whole XML for every single icon made
// the drawer re-read the pack hundreds of times.
private val appfilterCache = HashMap<String, Map<String, String>>()
private val iconPackBitmapCache = HashMap<String, Bitmap?>()

private fun loadAppfilter(context: Context, pack: String): Map<String, String> {
    val stamp = runCatching {
        context.packageManager.getPackageInfo(pack, 0).lastUpdateTime
    }.getOrDefault(0L)
    val cacheKey = "$pack@$stamp"
    synchronized(appfilterCache) {
        appfilterCache[cacheKey]?.let { return it }
    }
    val parsed = runCatching {
        val packContext = context.createPackageContext(pack, 0)
        val parser = packContext.assets.openXmlResourceParser("appfilter.xml")
        val map = HashMap<String, String>()
        var event = parser.eventType
        while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (event == org.xmlpull.v1.XmlPullParser.START_TAG && parser.name == "item") {
                val pkg = appfilterComponentPackage(
                    parser.getAttributeValue(null, "component").orEmpty(),
                )
                val drawable = parser.getAttributeValue(null, "drawable")
                if (pkg != null && !drawable.isNullOrBlank()) {
                    map.putIfAbsent(pkg, drawable)
                }
            }
            event = parser.next()
        }
        map
    }.getOrDefault(emptyMap())
    synchronized(appfilterCache) {
        // One pack at a time is the real use; drop other packs/stamps.
        appfilterCache.clear()
        appfilterCache[cacheKey] = parsed
    }
    return parsed
}

private fun loadIconPackBitmap(context: Context, pack: String, packageName: String): Bitmap? {
    if (pack.isBlank()) return null
    val packStamp = runCatching {
        context.packageManager.getPackageInfo(pack, 0).lastUpdateTime
    }.getOrDefault(0L)
    val bitmapKey = "$pack@$packStamp|$packageName"
    synchronized(iconPackBitmapCache) {
        if (iconPackBitmapCache.containsKey(bitmapKey)) {
            return iconPackBitmapCache[bitmapKey]
        }
    }
    val bitmap = runCatching {
        val name = loadAppfilter(context, pack)[packageName]
            ?: return@runCatching null
        val packContext = context.createPackageContext(pack, 0)
        val id = packContext.resources.getIdentifier(name, "drawable", pack)
        if (id == 0) return@runCatching null
        val drawable = packContext.getDrawable(id) ?: return@runCatching null
        val size = 192
        Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bmp ->
            drawable.setBounds(0, 0, size, size)
            drawable.draw(android.graphics.Canvas(bmp))
        }
    }.getOrNull()
    synchronized(iconPackBitmapCache) {
        if (iconPackBitmapCache.size > 256) iconPackBitmapCache.clear()
        iconPackBitmapCache[bitmapKey] = bitmap
    }
    return bitmap
}

private fun availableIconPacks(context: Context): List<Pair<String, String>> {
    val actions = listOf(
        "org.adw.launcher.THEMES", "com.gau.go.launcherex.theme",
        "com.novalauncher.THEME", "android.intent.action.MAIN",
    )
    val found = linkedMapOf<String, String>()
    actions.forEach { action ->
        val intent = Intent(action).addCategory("com.anddoes.launcher.THEME")
        runCatching { context.packageManager.queryIntentActivities(intent, 0) }
            .getOrDefault(emptyList()).forEach { info ->
                val pkg = info.activityInfo.packageName
                if (pkg != context.packageName) {
                    found[pkg] = info.loadLabel(context.packageManager).toString()
                }
            }
    }
    return found.entries.map { it.key to it.value }.sortedBy { it.second.lowercase() }
}

/** Multi-kiosk allowlist: scheduled list while scheduled, else permanent. */
internal fun pocoKioskAllowedApps(
    multiKiosk: Boolean,
    scheduledApps: Set<String>?,
    permanentApps: Set<String>,
): Set<String>? = if (!multiKiosk) null else scheduledApps ?: permanentApps

/** Side-panel close: outward travel needed, smaller on release (flick). */
internal fun pocoSidePanelShouldClose(
    dxPx: Float,
    dyPx: Float,
    rightSide: Boolean,
    thresholdPx: Float,
): Boolean {
    val outward = if (rightSide) dxPx > thresholdPx else dxPx < -thresholdPx
    return outward && kotlin.math.abs(dxPx) > kotlin.math.abs(dyPx)
}

@Composable
internal fun PocoFullLauncher(
    preferences: SharedPreferences,
    hebrew: Boolean,
    androidTv: Boolean,
    strings: StageNineStrings,
    onShade: () -> Unit,
    onSettingsRequest: () -> Unit,
    onOpenUrl: (String) -> Unit,
    // True only for Manul's internal multi-app kiosk. This is a
    // different surface from the regular separate Home even though
    // both render here: in kiosk every surface (Home, dock, drawer,
    // search, folders, side panel, widgets) shows approved apps
    // only, and layout/settings editing is locked behind Manul's
    // password gate. Without this flag the kiosk was literally the
    // regular launcher with additions on top.
    multiKiosk: Boolean = false,
) {
    val context = LocalContext.current
    val widgetHost = remember { PocoWidgetHost.acquire(context) }
    DisposableEffect(widgetHost) {
        onDispose { PocoWidgetHost.release() }
    }
    val scope = rememberCoroutineScope()
    // Split revisions: catalog (apps/schedule/hidden) vs settings
    // (wallpaper/grid/labels). One shared revision re-scanned the
    // whole app catalog on every settings change.
    var catalogRevision by remember { mutableIntStateOf(0) }
    var settingsRevision by remember { mutableIntStateOf(0) }
    var settings by remember { mutableStateOf(loadPocoSettings(preferences)) }
    // Language: Hebrew by default, switchable in Home settings.
    @Suppress("NAME_SHADOWING") val hebrew = settings.language == 0
    val strings = StageNineStrings(hebrew)
    var drawerOpen by remember { mutableStateOf(false) }
    var editOpen by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    var widgetsOpen by remember { mutableStateOf(false) }
    var wallpapersOpen by remember { mutableStateOf(false) }
    var vaultOpen by remember { mutableStateOf(false) }
    var globalSearchOpen by remember { mutableStateOf(false) }
    // Keyboard rises only when Search was tapped on Home itself.
    var globalSearchKeyboard by remember { mutableStateOf(false) }
    var openedFolderId by remember { mutableStateOf<String?>(null) }
    var menuItem by remember { mutableStateOf<PocoLauncherItem?>(null) }
    var menuApp by remember { mutableStateOf<PocoAppState?>(null) }
    var menuAnchor by remember { mutableStateOf(IntOffset.Zero) }
    var dragRemoveHint by remember { mutableStateOf(false) }
    var dragEdgeHint by remember { mutableIntStateOf(0) }
    var stackTargetId by remember { mutableStateOf<String?>(null) }
    var floatingOpen by remember { mutableStateOf(false) }
    // Switching the chosen side (or turning the menu off) closes
    // any open panel at once: the old-side panel must never stay
    // up next to a new-side one.
    LaunchedEffect(settings.sideMenu, settings.sideMenuRight) {
        floatingOpen = false
    }
    var sidePickerOpen by remember { mutableStateOf(false) }
    var sideApps by remember {
        mutableStateOf(
            preferences.getString("poco_side_apps", "").orEmpty()
                .split(",").filter { it.isNotBlank() },
        )
    }
    fun saveSideApps(next: List<String>) {
        sideApps = next.distinct().take(12)
        preferences.edit().putString("poco_side_apps", sideApps.joinToString(",")).apply()
    }

    // Leaving the launcher closes its windows immediately: settings,
    // drawer, folders and menus never stay open as a task like Manul.
    // The Home activity itself stays ready in the background as Home.
    DisposableEffect(context) {
        val owner = context as? androidx.lifecycle.LifecycleOwner
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
                drawerOpen = false
                editOpen = false
                vaultOpen = false
                globalSearchOpen = false
                openedFolderId = null
                menuItem = null
                menuApp = null
                floatingOpen = false
                if (pocoShouldCloseOverlaysOnPause(ExternalResultPending.active)) {
                    settingsOpen = false
                    widgetsOpen = false
                    wallpapersOpen = false
                    stackTargetId = null
                }
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }

    DisposableEffect(preferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when (pocoRevisionTarget(key)) {
                PocoRevisionTarget.CATALOG -> catalogRevision++
                PocoRevisionTarget.SETTINGS -> settingsRevision++
                PocoRevisionTarget.BOTH -> {
                    catalogRevision++
                    settingsRevision++
                }
                PocoRevisionTarget.NONE -> Unit
            }
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    // Newly installed/removed/updated apps must reach the launcher at
    // once. The Home activity lives for days and no preference changes
    // on install, so without this the catalog stayed stale and a new
    // app never appeared in the drawer, search or Home.
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context, intent: Intent) {
                catalogRevision++
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        runCatching { context.registerReceiver(receiver, filter) }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    // External settings changes (from Manul) reload settings only;
    // the catalog is untouched. Saving our own settings writes the
    // same values back, so this reload is a no-op then.
    LaunchedEffect(settingsRevision) {
        if (settingsRevision > 0) {
            val reloaded = loadPocoSettings(preferences)
            if (reloaded != settings) settings = reloaded
        }
    }
    val scheduledApps = remember(catalogRevision, settingsRevision) {
        if (preferences.getString(StageTenAutomation.PREF_SCHEDULED_LAUNCHER_MODE, null) ==
            ScheduledHomeMode.MULTI_KIOSK.name
        ) {
            preferences.getStringSet(
                StageTenAutomation.PREF_SCHEDULED_LAUNCHER_APPS, emptySet(),
            ).orEmpty()
        } else null
    }
    // Null until the first catalog load finishes. Rendering Home/dock
    // items before Manul's blocked/hidden state is known would flash a
    // hidden app's icon and name, revealing it.
    val catalogState by produceState<List<PocoAppState>?>(initialValue = null, context, catalogRevision) {
        value = withContext(Dispatchers.IO) { loadPocoCatalog(context) }
    }
    val catalogLoaded = catalogState != null
    val catalog = catalogState.orEmpty()
    val allowedApps = remember(catalogRevision, settingsRevision, multiKiosk, scheduledApps) {
        pocoKioskAllowedApps(
            multiKiosk = multiKiosk,
            scheduledApps = scheduledApps,
            permanentApps = preferences.getStringSet("stage9_multi_apps", emptySet()).orEmpty(),
        )
    }
    val catalogByPackage = remember(catalog, scheduledApps, allowedApps, settings.hideOwnIcon) {
        catalog.associateBy { it.app.packageName }.mapValues { (pkg, appState) ->
            val ownHidden = settings.hideOwnIcon && pkg == "com.manul.home"
            val allowed = allowedApps == null || pkg in allowedApps
            if ((scheduledApps == null || pkg in scheduledApps) && allowed && !ownHidden) appState
            else appState.copy(app = appState.app.copy(hidden = true))
        }
    }
    // The one catalog every visible surface reads (drawer, search,
    // Vault, side-menu picker, folder add, widget picker): a hidden,
    // disabled, suspended, uninstalled or out-of-schedule app is not in
    // it at all, so no name, icon or sign of it can appear anywhere.
    // Hiding is only ever done in Manul; the launcher has no local hide.
    val visibleCatalog = remember(catalog, scheduledApps, allowedApps, settings.hideOwnIcon) {
        catalog.filter { appState ->
            !appState.blocked &&
                (scheduledApps == null || appState.app.packageName in scheduledApps) &&
                (allowedApps == null || appState.app.packageName in allowedApps) &&
                !(settings.hideOwnIcon && appState.app.packageName == "com.manul.home")
        }
    }

    var state by remember {
        mutableStateOf(
            PocoLauncherModel.decode(preferences.getString(POCO_STATE_KEY, null))
                ?: seedPocoState(context, preferences, settings),
        )
    }
    LaunchedEffect(Unit) {
        // Local drawer hiding is cancelled: restore every app hidden
        // that way to Home/drawer, exact slots untouched. Manul-managed
        // hiding/blocking (app.hidden) is separate and unchanged.
        if (preferences.contains(POCO_HIDDEN_KEY)) {
            preferences.edit().remove(POCO_HIDDEN_KEY).apply(); catalogRevision++
        }
        if (preferences.getString(POCO_STATE_KEY, null) == null) {
            preferences.edit().putString(POCO_STATE_KEY, PocoLauncherModel.encode(state)).apply()
        }
    }
    fun persist(next: PocoLauncherState?) {
        if (next == null) {
            Toast.makeText(
                context,
                if (hebrew) "אין מקום פנוי שם" else "No free space there",
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        val pruned = next.copy(items = next.items.filterNot { item ->
            item.kind == PocoItemKind.FOLDER && next.folderItems(item.id).isEmpty()
        })
        val normalized = pruned.copy(items = pruned.items.map { item ->
            if (item.kind == PocoItemKind.FOLDER) {
                item.copy(members = pruned.folderItems(item.id).mapNotNull { it.packageName })
            } else item
        })
        state = normalized
        preferences.edit().putString(POCO_STATE_KEY, PocoLauncherModel.encode(normalized)).apply()
    }
    // Approved apps added after the kiosk layout was first seeded
    // must appear on Home, not only in the drawer; drawer-only,
    // folder and dock members keep their chosen surface. Scheduled
    // kiosk apps likewise belong on Home for that window. Existing
    // items are never moved, so exact places are preserved.
    LaunchedEffect(multiKiosk, allowedApps, catalogLoaded) {
        if (!multiKiosk || !catalogLoaded || allowedApps == null) return@LaunchedEffect
        val homeMembers = if (scheduledApps != null) {
            allowedApps
        } else {
            resolveHomeMembership(
                initialized = preferences.getBoolean(MULTI_HOME_INITIALIZED, false),
                savedHomeApps = preferences.getStringSet(MULTI_HOME_APPS, emptySet()).orEmpty(),
                approvedApps = allowedApps,
                drawerOnlyApps = preferences.getStringSet("stage9_multi_drawer_only", emptySet()).orEmpty(),
                folderMembers = loadKioskFolders(preferences).values.flatten().toSet(),
                dockApps = preferences.getStringSet("stage9_multi_dock_apps", emptySet()).orEmpty(),
            )
        }
        val placed = state.items.mapNotNull { it.packageName }.toSet()
        val missing = homeMembers.filter { pkg ->
            pkg !in placed && catalogByPackage[pkg]?.blocked == false
        }
        if (missing.isNotEmpty()) {
            var next = state
            missing.sorted().forEach { pkg ->
                next = PocoLauncherModel.addAtFirstFree(
                    next,
                    PocoLauncherItem(
                        id = "app:$pkg", kind = PocoItemKind.APP,
                        packageName = pkg,
                        title = catalogByPackage[pkg]?.app?.label.orEmpty(),
                        order = next.items.size,
                    ),
                ) ?: next
            }
            if (next != state) persist(next)
        }
    }
    // "Add new apps to Home" was a dead setting: nothing ever placed a
    // newly installed app. Track the known catalog; on first load seed
    // it (no flooding Home with every existing drawer app), afterwards
    // a genuinely new, unblocked app goes to the first free Home slot
    // when the setting is on. Existing items never move. Kiosk keeps
    // its own approved-only placement above.
    LaunchedEffect(catalog, catalogLoaded, settings.addNewAppsToHome, multiKiosk) {
        if (!catalogLoaded || multiKiosk) return@LaunchedEffect
        val catalogPackages = catalog.map { it.app.packageName }.toSet()
        val known = preferences.getStringSet(POCO_KNOWN_PACKAGES_KEY, null)
        if (known == null) {
            preferences.edit().putStringSet(POCO_KNOWN_PACKAGES_KEY, catalogPackages).apply()
            return@LaunchedEffect
        }
        val fresh = pocoNewPackages(known, catalogPackages)
        // Known always tracks the current catalog, so an uninstalled
        // app that is installed again counts as new again.
        if (known != catalogPackages) {
            preferences.edit().putStringSet(POCO_KNOWN_PACKAGES_KEY, catalogPackages).apply()
        }
        if (!settings.addNewAppsToHome || fresh.isEmpty()) return@LaunchedEffect
        val placed = state.items.mapNotNull { it.packageName }.toSet()
        var next = state
        fresh.sorted().forEach { pkg ->
            val appState = catalogByPackage[pkg]
            if (pkg in placed || appState == null || appState.blocked) return@forEach
            next = PocoLauncherModel.addAtFirstFree(
                next,
                PocoLauncherItem(
                    id = "app:$pkg", kind = PocoItemKind.APP,
                    packageName = pkg,
                    title = appState.app.label,
                    order = next.items.size,
                ),
            ) ?: next
        }
        if (next != state) persist(next)
    }
    fun updateSettings(next: PocoSettings) {
        val gridChanged = next.columns != settings.columns || next.rows != settings.rows ||
            next.dockColumns != settings.dockColumns
        settings = next
        savePocoSettings(preferences, next)
        if (gridChanged) {
            persist(
                PocoLauncherModel.changeGrid(
                    state,
                    PocoGridSpec(next.columns, next.rows, next.dockColumns),
                ),
            )
        }
    }

    val configuration = LocalConfiguration.current
    val effectiveGrid = remember(configuration, settings) {
        pocoAdaptiveGrid(
            widthDp = configuration.screenWidthDp,
            availableHeightDp = (configuration.screenHeightDp - 210).coerceAtLeast(360),
            preferredColumns = settings.columns,
            preferredRows = settings.rows,
            auto = settings.autoGrid,
        )
    }
    // Items that must not appear anywhere right now: blocked/hidden/
    // out-of-schedule apps and shortcuts, widgets of blocked apps, and
    // folders whose every member is blocked. Before the catalog loads,
    // everything is withheld rather than flashing a hidden app.
    val hiddenItemIds = remember(state, catalogByPackage, catalogLoaded, multiKiosk, allowedApps) {
        if (!catalogLoaded) {
            state.items.map { it.id }.toSet()
        } else {
            val widgetManager = android.appwidget.AppWidgetManager.getInstance(context)
            state.items.filter { item ->
                val appState = item.packageName?.let { catalogByPackage[it] }
                when (item.kind) {
                    // Fail closed: not in the catalog (uninstalled,
                    // no launcher icon, provider state unknown) is
                    // hidden, never shown/clickable from stored title.
                    PocoItemKind.APP, PocoItemKind.SHORTCUT ->
                        appState == null || appState.blocked
                    PocoItemKind.WIDGET -> {
                        val ids = widgetStackIds(item)
                        item.widgetId == null || ids.isEmpty() || ids.any { id ->
                            val provider = runCatching {
                                widgetManager.getAppWidgetInfo(id)?.provider?.packageName
                            }.getOrNull()
                            provider == null ||
                                catalogByPackage[provider]?.blocked != false ||
                                (multiKiosk && allowedApps != null && provider !in allowedApps)
                        }
                    }
                    PocoItemKind.FOLDER -> item.members.isEmpty() ||
                        item.members.all { catalogByPackage[it]?.blocked != false }
                    // Websites are never kiosk-approved apps.
                    PocoItemKind.WEB -> multiKiosk
                }
            }.map { it.id }.toSet()
        }
    }
    // Display compacts around hidden items (no revealing hole) while the
    // stored internal order/cells stay untouched for exact return.
    val displayLayout = remember(state, effectiveGrid, hiddenItemIds) {
        pocoDisplayLayout(state, effectiveGrid.first, effectiveGrid.second, hiddenItemIds)
    }
    fun displayPageForLogical(logicalPage: Int): Int =
        displayLayout.displayPageLogicalPages.indexOf(logicalPage)
            .takeIf { it >= 0 } ?: displayLayout.pageCount - 1
    // Preload the icons the user is about to see so Home and the drawer do
    // not visibly pop in one icon at a time.
    LaunchedEffect(catalog, state) {
        withContext(Dispatchers.IO) {
            // Only Home/dock/folder items: preloading the whole catalog
            // starved the drawer's visible icons behind hundreds of
            // background loads, leaving letter tiles on screen.
            val packages = state.items.flatMap { item ->
                listOfNotNull(item.packageName) + item.members
            }.distinct()
            packages.forEach { pkg -> LauncherIconCache.load(context, pkg) }
        }
    }
    val pagerState = rememberPagerState(
        initialPage = displayPageForLogical(state.defaultPage),
        pageCount = { displayLayout.pageCount },
    )
    LaunchedEffect(displayLayout.pageCount) {
        if (pagerState.currentPage >= displayLayout.pageCount) {
            pagerState.scrollToPage(maxOf(0, displayLayout.pageCount - 1))
        }
    }
    val homePresses = PocoHomePressSignal.count
    LaunchedEffect(homePresses) {
        if (homePresses > 0) {
            drawerOpen = false
            editOpen = false
            settingsOpen = false
            widgetsOpen = false
            wallpapersOpen = false
            vaultOpen = false
            globalSearchOpen = false
            openedFolderId = null
            menuItem = null
            menuApp = null
            pagerState.animateScrollToPage(displayPageForLogical(state.defaultPage))
        }
    }

    fun recordRecent(pkg: String) {
        // Recent/suggested apps were explicitly removed (features 28-29):
        // do not record a recent list for the drawer or Vault.
        recordLastLaunched(preferences, pkg)
    }
    fun openApp(pkg: String) {
        val appState = catalogByPackage[pkg]
        if (appState == null || appState.blocked) {
            Toast.makeText(
                context,
                if (hebrew) "האפליקציה חסומה כרגע" else "This app is currently blocked",
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        recordRecent(pkg)
        launchApp(context, pkg, androidTv, strings)
    }
    fun openItem(item: PocoLauncherItem) {
        when (item.kind) {
            PocoItemKind.APP -> item.packageName?.let(::openApp)
            PocoItemKind.FOLDER -> openedFolderId = item.id
            PocoItemKind.WEB -> if (!multiKiosk) item.url?.let(onOpenUrl)
            PocoItemKind.SHORTCUT -> if (item.packageName?.let { catalogByPackage[it]?.blocked } == false) {
                openShortcut(context, item, hebrew)
            }
            PocoItemKind.WIDGET -> Unit
        }
    }
    fun addAppToHome(app: LauncherApp, page: Int = displayLayout.displayPageLogicalPages.getOrElse(pagerState.currentPage) { 0 }) {
        if (state.items.any { it.kind == PocoItemKind.APP && it.packageName == app.packageName && it.surface != PocoSurface.FOLDER }) {
            Toast.makeText(
                context,
                if (hebrew) "האפליקציה כבר במסך הבית או בדוק" else "Already on Home or dock",
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        persist(
            PocoLauncherModel.addAtFirstFree(
                state,
                PocoLauncherItem(
                    id = "app:${app.packageName}", kind = PocoItemKind.APP,
                    page = page, packageName = app.packageName, title = app.label,
                    order = state.items.size,
                ),
            ),
        )
    }

    // In the separate Home app Back must never finish the activity and
    // reveal the old launcher, exactly like POCO: it closes the top
    // layer, and at the root it does nothing. Inside Manul itself the
    // internal launcher keeps the overlay-only behavior.
    val standaloneHome = context.packageName == "com.manul.home"
    BackHandler(enabled = standaloneHome || drawerOpen || editOpen || settingsOpen ||
        widgetsOpen || wallpapersOpen || vaultOpen || globalSearchOpen ||
        openedFolderId != null || menuItem != null || menuApp != null || floatingOpen || sidePickerOpen) {
        when {
            sidePickerOpen -> sidePickerOpen = false
            floatingOpen -> floatingOpen = false
            menuItem != null -> menuItem = null
            menuApp != null -> menuApp = null
            openedFolderId != null -> openedFolderId = null
            globalSearchOpen -> globalSearchOpen = false
            vaultOpen -> vaultOpen = false
            widgetsOpen -> widgetsOpen = false
            wallpapersOpen -> wallpapersOpen = false
            settingsOpen -> settingsOpen = false
            drawerOpen -> drawerOpen = false
            editOpen -> editOpen = false
        }
    }

    // Kiosk layout is admin-owned: no edit mode, drag, resize or
    // removal from inside the kiosk, whatever the regular Home
    // layout-lock setting says.
    val layoutLocked = settings.lockLayout || multiKiosk
    val surfaceSettings = if (multiKiosk) settings.copy(lockLayout = true) else settings
    val themeOverlay = when (settings.theme) {
        1 -> Color.White.copy(alpha = 0.10f)
        2 -> Color.Black.copy(alpha = 0.42f)
        else -> Color.Transparent
    }
    CompositionLocalProvider(LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr) {
    Box(
        Modifier.fillMaxSize().background(themeOverlay).displayCutoutPadding().navigationBarsPadding()
            .pointerInput(settings) {
                detectTapGestures(
                    onDoubleTap = {
                        if (settings.doubleTapLock && !editOpen && !drawerOpen) {
                            lockScreenNow(context, hebrew)
                        }
                    },
                    onLongPress = {
                        if (!layoutLocked) editOpen = true
                    },
                )
            }
            .pointerInput(settings) {
                if (settings.pinchEdit) {
                    detectTransformGestures { _, _, zoom, _ ->
                        if (zoom < 0.92f && !layoutLocked) editOpen = true
                    }
                }
            }
            .pointerInput(settings) {
                var total = 0f
                detectVerticalDragGestures(
                    onDragStart = { total = 0f },
                    onVerticalDrag = { change, amount ->
                        total += amount
                        if (settings.swipeUpDrawer && total < -110f && !drawerOpen && !editOpen) {
                            when {
                                multiKiosk -> drawerOpen = true
                                settings.homeMode == 0 -> { globalSearchKeyboard = false; globalSearchOpen = true }
                                settings.swipeUpAction == 1 -> { globalSearchKeyboard = false; globalSearchOpen = true }
                                settings.swipeUpAction == 2 ->
                                    if (settings.vaultEnabled) vaultOpen = true else drawerOpen = true
                                else -> drawerOpen = true
                            }
                            total = 0f
                        } else if (settings.swipeDownShade && total > 110f && !drawerOpen) {
                            onShade(); total = 0f
                        }
                        if (abs(total) > 24f) change.consume()
                    },
                )
            },
    ) {
        PocoWallpaperLayer(
            preferences,
            settingsRevision,
            overlayOpen = drawerOpen || settingsOpen || widgetsOpen ||
                wallpapersOpen || vaultOpen || globalSearchOpen ||
                openedFolderId != null || menuItem != null || menuApp != null,
        )
        // Physical LTR for pager/grid/dock: in RTL Compose mirrors
        // offsets and pager direction, so finger and content moved
        // opposite. Hebrew labels still render RTL as text.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(
            Modifier.fillMaxHeight().widthIn(max = 980.dp).align(Alignment.Center)
                .then(
                    when {
                        drawerOpen || settingsOpen || widgetsOpen || wallpapersOpen ||
                            vaultOpen || globalSearchOpen || openedFolderId != null ||
                            menuItem != null || menuApp != null -> Modifier.blur(24.dp)
                        else -> Modifier
                    },
                ),
        ) {
            PocoClockHeader(hebrew, preferences, settings)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                    beyondViewportPageCount = 1,
                ) { page ->
                    val offset = (pagerState.currentPage - page) +
                        pagerState.currentPageOffsetFraction
                    val pageModifier = when (if (settings.animations) settings.transition else 0) {
                        1 -> Modifier.graphicsLayer {
                            scaleX = 1f - abs(offset).coerceIn(0f, 1f) * 0.08f
                            scaleY = scaleX
                            alpha = 1f - abs(offset).coerceIn(0f, 1f) * 0.35f
                        }
                        2 -> Modifier.graphicsLayer {
                            rotationY = offset.coerceIn(-1f, 1f) * -18f
                            cameraDistance = 12f * density
                        }
                        3 -> Modifier.graphicsLayer {
                            translationY = abs(offset).coerceIn(0f, 1f) * 36f
                            alpha = 1f - abs(offset).coerceIn(0f, 1f) * 0.25f
                        }
                        else -> Modifier
                    }
                    PocoHomePage(
                        modifier = pageModifier,
                        state = state,
                        displayLayout = displayLayout,
                        page = page,
                        catalog = catalogByPackage,
                        settings = if (settings.homeMode == 2) surfaceSettings.copy(
                            iconScale = (settings.iconScale * 1.2f).coerceAtMost(1.55f),
                            textScale = settings.textScale * 1.15f,
                        ) else surfaceSettings,
                        hebrew = hebrew,
                        editing = editOpen && !multiKiosk,
                        onOpen = { item ->
                            if (editOpen) {
                                // In edit mode a tap opens the small
                                // item/widget settings menu.
                                menuItem = item
                            } else openItem(item)
                        },
                        onLongPress = { item, anchor ->
                            if (multiKiosk) {
                                // Kiosk: long press does nothing; layout
                                // and settings are admin-only in Manul.
                            } else if (settings.lockLayout) {
                                Toast.makeText(
                                    context,
                                    if (hebrew) "פריסת מסך הבית נעולה" else "Home layout is locked",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            } else {
                                // Like the original: long press enters
                                // edit mode and every icon is movable
                                // immediately. No menu blocks the drag;
                                // only a widget long-press without drag
                                // opens its small settings.
                                editOpen = true
                                if (item.kind == PocoItemKind.WIDGET) {
                                    menuAnchor = anchor
                                    menuItem = item
                                }
                            }
                        },
                        onEditStart = { if (!layoutLocked) editOpen = true },
                        onResizeItem = { item, spanX, spanY ->
                            if (!layoutLocked) {
                                val resized = PocoLauncherModel.resize(state, item.id, spanX, spanY)
                                if (resized != null) persist(resized) else Toast.makeText(
                                    context,
                                    if (hebrew) "אין מקום לגודל הזה כאן" else "No room for that size here",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                        onRemoveItem = { item ->
                            if (!layoutLocked) {
                                if (item.kind == PocoItemKind.WIDGET) deleteWidgetIds(context, item)
                                persist(PocoLauncherModel.remove(state, item.id))
                            }
                        },
                        onDragHint = { remove, edge ->
                            dragRemoveHint = remove
                            dragEdgeHint = edge
                        },
                        onMove = { item, row, column ->
                            if (!settings.lockLayout && row == Int.MAX_VALUE / 2) {
                                // Dropped on the dock strip: column is
                                // the DISPLAY dock slot (visible items
                                // compact around hidden ones).
                                persist(
                                    PocoLauncherModel.moveDockItemToDisplayColumn(
                                        state, item.id, hiddenItemIds,
                                        column.coerceIn(0, state.grid.dockColumns - 1),
                                    ),
                                )
                            } else if (!layoutLocked) {
                                val logicalPage = displayLayout.displayPageLogicalPages
                                    .getOrElse(page) { item.page }
                                // Drop target is a DISPLAY cell: with
                                // hidden apps the display is compacted
                                // and a widget may share the page. The
                                // model simulates candidates through
                                // the display layout so the icon lands
                                // in the exact cell under the finger
                                // without touching hidden records.
                                persist(
                                    PocoLauncherModel.moveHomeItemToDisplayCell(
                                        state, item.id, logicalPage, page,
                                        hiddenItemIds,
                                        displayLayout.columns, displayLayout.rows,
                                        row, column,
                                    ),
                                )
                            }
                        },
                        onMoveToPage = { item, delta ->
                            if (!layoutLocked) {
                                val targetPage = (item.page + delta).coerceAtLeast(0)
                                val direct = PocoLauncherModel.move(
                                    state, item.id, targetPage, item.row, item.column,
                                )
                                if (direct != null) {
                                    persist(direct.copy(
                                        pageCount = maxOf(direct.pageCount, targetPage + 1),
                                    ))
                                } else {
                                    val cell = PocoLauncherModel.firstFreeCell(
                                        state, PocoSurface.HOME, item.spanX, item.spanY,
                                        preferredPage = targetPage,
                                    )
                                    if (cell != null && cell.first == targetPage) {
                                        persist(PocoLauncherModel.move(
                                            state, item.id, cell.first, cell.second, cell.third,
                                        ))
                                    } else {
                                        Toast.makeText(
                                            context,
                                            if (hebrew) "אין מקום בעמוד הבא" else "No space on that page",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                }
                                scope.launch {
                                    pagerState.animateScrollToPage(
                                        displayPageForLogical(targetPage),
                                    )
                                }
                            }
                        },
                        onRemoveDragged = { item ->
                            if (!layoutLocked) {
                                if (item.kind == PocoItemKind.WIDGET) {
                                    deleteWidgetIds(context, item)
                                }
                                val removed = PocoLauncherModel.remove(state, item.id)
                                persist(
                                    if (settings.fillGaps && item.surface == PocoSurface.HOME) {
                                        PocoLauncherModel.arrangeIcons(removed)
                                    } else removed,
                                )
                            }
                            dragRemoveHint = false
                            dragEdgeHint = 0
                        },
                        onWidgetStackSwipe = { item, direction ->
                            persist(cycleWidgetStack(state, item, direction))
                        },
                        onEmptyLongPress = { if (!layoutLocked) editOpen = true },
                    )
                }
                if (editOpen && !multiKiosk) {
                    PocoEditOverlay(
                        state = state,
                        currentPage = displayLayout.displayPageLogicalPages.getOrElse(pagerState.currentPage) { 0 },
                        hebrew = hebrew,
                        onClose = { editOpen = false },
                        onWidgets = { widgetsOpen = true },
                        onWallpapers = { wallpapersOpen = true },
                        onSettings = { if (standaloneHome) settingsOpen = true else onSettingsRequest() },
                        onAddPage = {
                            if (state.pageCount <= PocoLauncherModel.MAX_PAGE) {
                                persist(state.copy(pageCount = state.pageCount + 1))
                                scope.launch { pagerState.animateScrollToPage(displayLayout.pageCount) }
                            }
                        },
                        onDeletePage = { page ->
                            if (state.pageCount > 1) {
                                // Widgets on the page must leave the
                                // widget host too, and folder members
                                // of folders on the page must not
                                // survive as orphans (model handles).
                                state.homePage(page)
                                    .filter { it.kind == PocoItemKind.WIDGET }
                                    .forEach { deleteWidgetIds(context, it) }
                                persist(PocoLauncherModel.deletePage(state, page))
                            }
                        },
                        onDefaultPage = { page -> persist(state.copy(defaultPage = page)) },
                        onSelectPage = { page -> scope.launch { pagerState.animateScrollToPage(displayPageForLogical(page)) } },
                        onMovePage = { page, delta ->
                            val target = page + delta
                            if (target in 0 until state.pageCount && !settings.lockLayout) {
                                persist(state.copy(
                                    items = state.items.map { item ->
                                        when {
                                            item.surface != PocoSurface.HOME -> item
                                            item.page == page -> item.copy(page = target)
                                            item.page == target -> item.copy(page = page)
                                            else -> item
                                        }
                                    },
                                    defaultPage = when (state.defaultPage) {
                                        page -> target
                                        target -> page
                                        else -> state.defaultPage
                                    },
                                ))
                            }
                        },
                        onArrange = {
                            persist(PocoLauncherModel.arrangeIcons(state))
                            scope.launch {
                                pagerState.animateScrollToPage(displayPageForLogical(state.defaultPage))
                            }
                        },
                    )
                }
            }
            PocoPageIndicator(displayLayout.pageCount, pagerState.currentPage, displayPageForLogical(state.defaultPage))
            if (settings.searchBar) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 2.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color.White.copy(alpha = 0.92f))
                        .clickable {
                                if (multiKiosk) drawerOpen = true
                                else { globalSearchKeyboard = true; globalSearchOpen = true }
                            }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Search, null, tint = Color(0xFF5F6368), modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(
                        if (hebrew) "חיפוש" else "Search",
                        color = Color(0xFF5F6368), fontSize = 13.sp,
                    )
                }
            }
            PocoDock(
                state = state,
                hiddenItemIds = hiddenItemIds,
                catalog = catalogByPackage,
                settings = surfaceSettings.copy(
                    columns = effectiveGrid.first, rows = effectiveGrid.second,
                ),
                hebrew = hebrew,
                onOpen = { item ->
                    if (editOpen) menuItem = item else openItem(item)
                },
                onLongPress = { item, anchor ->
                    if (!layoutLocked) {
                        editOpen = true
                        if (item.kind == PocoItemKind.WIDGET) {
                            menuAnchor = anchor
                            menuItem = item
                        }
                    }
                },
                onEditStart = { if (!layoutLocked) editOpen = true },
                onDrawer = {
                        if (multiKiosk || settings.homeMode != 0) drawerOpen = true
                        else { globalSearchKeyboard = true; globalSearchOpen = true }
                    },
                onDragToHome = { item, row, column ->
                    // Exact DISPLAY Home cell under the drop point on
                    // the current page, hidden compaction included.
                    val page = displayLayout.displayPageLogicalPages
                        .getOrElse(pagerState.currentPage) { item.page }
                    persist(
                        PocoLauncherModel.moveHomeItemToDisplayCell(
                            state, item.id, page, pagerState.currentPage,
                            hiddenItemIds,
                            displayLayout.columns, displayLayout.rows,
                            row.coerceIn(0, displayLayout.rows - item.spanY),
                            column.coerceIn(0, displayLayout.columns - item.spanX),
                        ),
                    )
                },
                onDragDock = { item, targetColumn ->
                    // Exact DISPLAY dock slot under the drop point,
                    // however far, hidden compaction included.
                    persist(
                        PocoLauncherModel.moveDockItemToDisplayColumn(
                            state, item.id, hiddenItemIds,
                            targetColumn.coerceIn(0, state.grid.dockColumns - 1),
                        ),
                    )
                },
            )
                        },
                    )
                },
            )
        }
        }

        // Floating side menu, Xiaomi-style: long drag inward from a
        // physical edge (not RTL-relative: in Hebrew CenterEnd is the
        // left edge and the old code waited for the wrong direction,
        // so it could never open). A visible handle marks the edge.
        if (settings.sideMenu && !drawerOpen && !settingsOpen) {
            val edgeAlign = when {
                settings.sideMenuRight && hebrew -> Alignment.CenterStart
                settings.sideMenuRight -> Alignment.CenterEnd
                hebrew -> Alignment.CenterEnd
                else -> Alignment.CenterStart
            }
            // Wider handle + system-gesture exclusion + dp threshold:
            // on a small screen the old 26dp invisible strip sat inside
            // the system back-gesture inset and 110 raw px was a large
            // share of the width, so the drag never arrived / never
            // reached the threshold. Direction is physical (right edge
            // = drag left) in Hebrew and English alike; edgeAlign maps
            // the chosen physical side through RTL.
            val sideDensity = LocalDensity.current
            Box(
                Modifier.align(edgeAlign).width(34.dp).fillMaxHeight(0.5f).zIndex(35f)
                    .edgeGestureExclusion()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Transparent)
                    .pointerInput(settings.sideMenuRight, hebrew) {
                        var total = 0f
                        val threshold = with(sideDensity) { 52.dp.toPx() }
                        detectHorizontalDragGestures(
                            onDragStart = { total = 0f },
                            onDragEnd = { total = 0f },
                            onDragCancel = { total = 0f },
                        ) { change, amount ->
                            total += amount
                            val inward = if (settings.sideMenuRight) total < -threshold else total > threshold
                            if (inward) { floatingOpen = true; change.consume() }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                
            }
            if (floatingOpen) {
                // Full-screen scrim under the panel: tap outside closes,
                // and an outward swipe starting anywhere (not only on
                // the narrow panel, where travel to the edge is too
                // short) closes too. Without it off-panel swipes just
                // changed Home pages and the panel stayed up.
                Box(
                    Modifier.fillMaxSize().zIndex(39f)
                        .pointerInput(settings.sideMenuRight) {
                            val closeThreshold = 20.dp.toPx()
                            val releaseThreshold = 12.dp.toPx()
                            awaitPointerEventScope {
                                var downX = 0f
                                var downY = 0f
                                var tracking = false
                                var moved = false
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull() ?: continue
                                    when (event.type) {
                                        PointerEventType.Press -> {
                                            downX = change.position.x
                                            downY = change.position.y
                                            tracking = true
                                            moved = false
                                        }
                                        PointerEventType.Move -> if (tracking) {
                                            val dx = change.position.x - downX
                                            val dy = change.position.y - downY
                                            if (kotlin.math.abs(dx) > 8.dp.toPx() ||
                                                kotlin.math.abs(dy) > 8.dp.toPx()
                                            ) moved = true
                                            if (pocoSidePanelShouldClose(
                                                    dx, dy, settings.sideMenuRight, closeThreshold,
                                                )
                                            ) {
                                                tracking = false
                                                floatingOpen = false
                                                change.consume()
                                            }
                                        }
                                        PointerEventType.Release -> if (tracking) {
                                            val dx = change.position.x - downX
                                            val dy = change.position.y - downY
                                            tracking = false
                                            if (!moved ||
                                                pocoSidePanelShouldClose(
                                                    dx, dy, settings.sideMenuRight, releaseThreshold,
                                                )
                                            ) {
                                                floatingOpen = false
                                                change.consume()
                                            }
                                        }
                                        PointerEventType.Exit -> tracking = false
                                        else -> Unit
                                    }
                                }
                            }
                        },
                )
                val chosen = sideApps.ifEmpty {
                    state.dockItems().mapNotNull { it.packageName }
                }
                Surface(
                    color = Color.Black.copy(alpha = 0.78f),
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.align(edgeAlign)
                        .padding(horizontal = 8.dp).width(72.dp).heightIn(max = 520.dp).zIndex(40f)
                        .edgeGestureExclusion()
                        // Drag back out to its edge closes it. This
                        // runs in the Initial pass, before the icons'
                        // click/long-press and the column scroll can
                        // swallow the horizontal drag (the old
                        // detectHorizontalDragGestures here never
                        // fired, so only Back closed the panel).
                        .pointerInput(settings.sideMenuRight) {
                            // 36dp was unreachable: the panel sits
                            // 8-80dp from the edge and icons centre at
                            // ~44dp, so most starts hit the screen edge
                            // before the threshold. 18dp during the drag
                            // and 12dp on release (flick) are reachable
                            // from every point on the panel.
                            val threshold = with(sideDensity) { 18.dp.toPx() }
                            val releaseThreshold = with(sideDensity) { 12.dp.toPx() }
                            awaitPointerEventScope {
                                var downX = 0f
                                var downY = 0f
                                var tracking = false
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull() ?: continue
                                    when (event.type) {
                                        PointerEventType.Press -> {
                                            downX = change.position.x
                                            downY = change.position.y
                                            tracking = true
                                        }
                                        PointerEventType.Move -> if (tracking) {
                                            val dx = change.position.x - downX
                                            val dy = change.position.y - downY
                                            if (pocoSidePanelShouldClose(
                                                    dx, dy, settings.sideMenuRight, threshold,
                                                )
                                            ) {
                                                tracking = false
                                                floatingOpen = false
                                                change.consume()
                                            } else if (kotlin.math.abs(dx) > 8.dp.toPx() &&
                                                kotlin.math.abs(dx) > kotlin.math.abs(dy)
                                            ) {
                                                // Horizontal intent locked:
                                                // stop scroll/click/long-press
                                                // competing with the close drag.
                                                change.consume()
                                            }
                                        }
                                        PointerEventType.Release -> if (tracking) {
                                            val dx = change.position.x - downX
                                            val dy = change.position.y - downY
                                            tracking = false
                                            if (pocoSidePanelShouldClose(
                                                    dx, dy, settings.sideMenuRight, releaseThreshold,
                                                )
                                            ) {
                                                floatingOpen = false
                                                change.consume()
                                            }
                                        }
                                        PointerEventType.Exit -> tracking = false
                                        else -> Unit
                                    }
                                }
                            }
                        },
                ) {
                    Column(
                        Modifier.padding(vertical = 10.dp).verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // Show every saved side app (up to 12, the
                        // column scrolls); saving 12 but showing 8
                        // made the last four unreachable.
                        chosen.mapNotNull { pkg ->
                            catalogByPackage[pkg]?.takeIf { !it.blocked }
                        }.take(12).forEach { appState ->
                            Box(
                                Modifier.combinedClickable(
                                    onClick = {
                                        floatingOpen = false
                                        openApp(appState.app.packageName)
                                    },
                                    onLongClick = {
                                        if (!multiKiosk) {
                                            saveSideApps(sideApps - appState.app.packageName)
                                        }
                                    },
                                ),
                            ) {
                                PocoAppIcon(appState.app, Modifier.size(40.dp), settings.iconPack, settings.cornerRadius)
                            }
                        }
                        // Small plus at the end: always visible and
                        // reachable on small screens, never a giant
                        // button taking space when apps are present.
                        // Never in kiosk: choosing side apps is admin work.
                        if (!multiKiosk) Box(
                            Modifier.size(36.dp).clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.22f))
                                .combinedClickable(
                                    onClick = { floatingOpen = false; sidePickerOpen = true },
                                    onLongClick = { floatingOpen = false; sidePickerOpen = true },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Add, if (hebrew) "הוספה" else "Add", tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
        if (sidePickerOpen) {
            fun toggleSideApp(pkg: String) {
                when {
                    pkg in sideApps -> saveSideApps(sideApps - pkg)
                    sideApps.size >= 12 -> Toast.makeText(
                        context,
                        if (hebrew) "אפשר עד 12 אפליקציות בתפריט הצד"
                        else "Up to 12 side-menu apps",
                        Toast.LENGTH_SHORT,
                    ).show()
                    else -> saveSideApps(sideApps + pkg)
                }
            }
            AlertDialog(
                onDismissRequest = { sidePickerOpen = false },
                title = { Text(if (hebrew) "אפליקציות בתפריט הצד" else "Side menu apps") },
                text = {
                    Column(
                        Modifier.heightIn(max = 420.dp)
                            .verticalScroll(androidx.compose.foundation.rememberScrollState()),
                    ) {
                        visibleCatalog.filter { !it.blocked }.forEach { appState ->
                            val pkg = appState.app.packageName
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    toggleSideApp(pkg)
                                }.padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PocoAppIcon(appState.app, Modifier.size(36.dp), settings.iconPack, settings.cornerRadius)
                                Spacer(Modifier.width(10.dp))
                                Text(appState.app.label, Modifier.weight(1f))
                                Checkbox(checked = pkg in sideApps, onCheckedChange = {
                                    toggleSideApp(pkg)
                                })
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = { sidePickerOpen = false }) {
                        Text(if (hebrew) "סיום" else "Done")
                    }
                },
            )
        }
        if (dragRemoveHint) {
            Surface(
                color = Color(0xCCE5484D),
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 18.dp).zIndex(30f),
            ) {
                Row(
                    Modifier.padding(horizontal = 22.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Delete, null, tint = Color.White)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (hebrew) "שחרר כדי להסיר" else "Release to remove",
                        color = Color.White, fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        if (dragEdgeHint != 0) {
            Surface(
                color = Color.Black.copy(alpha = 0.55f),
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier
                    .align(if (dragEdgeHint > 0) Alignment.CenterEnd else Alignment.CenterStart)
                    .padding(horizontal = 10.dp).zIndex(30f),
            ) {
                Text(
                    if (dragEdgeHint > 0) "›" else "‹",
                    color = Color.White, fontSize = 34.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
        AnimatedVisibility(
            visible = drawerOpen,
            enter = slideInVertically(
                animationSpec = androidx.compose.animation.core.tween(
                    (320 / settings.animationSpeed).toInt().coerceIn(120, 700),
                ),
                initialOffsetY = { it },
            ) + fadeIn(),
            exit = slideOutVertically(
                animationSpec = androidx.compose.animation.core.tween(
                    (280 / settings.animationSpeed).toInt().coerceIn(100, 600),
                ),
                targetOffsetY = { it },
            ) + fadeOut(),
            modifier = Modifier.fillMaxSize().zIndex(20f),
        ) {
            PocoDrawer(
                preferences = preferences,
                catalog = visibleCatalog,
                settings = surfaceSettings.copy(
                    columns = effectiveGrid.first, rows = effectiveGrid.second,
                ),
                hebrew = hebrew,
                readOnly = multiKiosk,
                onClose = { drawerOpen = false },
                onOpen = { app -> drawerOpen = false; openApp(app.packageName) },
                onLongPress = { appState, anchor ->
                    if (!multiKiosk) {
                        menuAnchor = anchor
                        menuApp = appState
                    }
                },
                onSettings = { if (standaloneHome) settingsOpen = true else onSettingsRequest() },
                onDragAdd = { app, surface, row, column ->
                    // Exact DISPLAY slot under the drop point, in the
                    // dock or on the current Home page -- never
                    // first-free at the top/first slot, and never a
                    // stored cell that hidden compaction has moved.
                    drawerOpen = false
                    val page = displayLayout.displayPageLogicalPages
                        .getOrElse(pagerState.currentPage) { 0 }
                    val existingRecord = state.items.firstOrNull {
                        it.kind == PocoItemKind.APP && it.packageName == app.packageName
                    }
                    // An app that lives in a folder moves out of it
                    // (cancelling a one-app folder) instead of getting
                    // a second record on Home/dock.
                    val baseState = if (existingRecord?.surface == PocoSurface.FOLDER) {
                        PocoLauncherModel.removeFolderMember(state, existingRecord.id)
                    } else state
                    val existing = existingRecord?.takeIf {
                        it.surface != PocoSurface.FOLDER
                    }
                    val next = when {
                        surface == PocoSurface.DOCK && existing != null ->
                            PocoLauncherModel.moveDockItemToDisplayColumn(
                                baseState, existing.id, hiddenItemIds,
                                column.coerceIn(0, state.grid.dockColumns - 1),
                            )
                        surface == PocoSurface.DOCK ->
                            PocoLauncherModel.addDockItemAtDisplayColumn(
                                state,
                                PocoLauncherItem(
                                    id = "app:${app.packageName}", kind = PocoItemKind.APP,
                                    packageName = app.packageName, title = app.label,
                                    order = state.items.size,
                                ),
                                hiddenItemIds,
                                column.coerceIn(0, state.grid.dockColumns - 1),
                            )
                        existing != null ->
                            PocoLauncherModel.moveHomeItemToDisplayCell(
                                state, existing.id, page, pagerState.currentPage,
                                hiddenItemIds,
                                displayLayout.columns, displayLayout.rows,
                                row.coerceIn(0, displayLayout.rows - 1),
                                column.coerceIn(0, displayLayout.columns - 1),
                            )
                        else ->
                            PocoLauncherModel.addHomeItemAtDisplayCell(
                                state,
                                PocoLauncherItem(
                                    id = "app:${app.packageName}", kind = PocoItemKind.APP,
                                    packageName = app.packageName, title = app.label,
                                    order = state.items.size,
                                ),
                                page, pagerState.currentPage, hiddenItemIds,
                                displayLayout.columns, displayLayout.rows,
                                row.coerceIn(0, displayLayout.rows - 1),
                                column.coerceIn(0, displayLayout.columns - 1),
                            )
                    }
                    if (next != null) {
                        persist(next)
                    } else {
                        // The page is full once hidden apps' reserved
                        // places are counted; say so instead of
                        // silently placing the app elsewhere.
                        Toast.makeText(
                            context,
                            if (hebrew) "אין מקום פנוי בעמוד הזה"
                            else "No free place on this page",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                },
            )
                    val existing = state.items.firstOrNull {
                        it.kind == PocoItemKind.APP && it.packageName == app.packageName &&
                            it.surface != PocoSurface.FOLDER
                    }
                    val occupant = state.items.firstOrNull { other ->
                        other.id != existing?.id && other.id !in hiddenItemIds &&
                            other.surface == surface &&
                            (surface != PocoSurface.HOME || other.page == page) &&
                            targetRow in other.row until other.row + other.spanY &&
                            targetColumn in other.column until other.column + other.spanX
                    }
                    when {
                        existing != null && occupant != null ->
                            persist(PocoLauncherModel.swap(state, existing.id, occupant.id))
                        existing != null -> persist(
                            PocoLauncherModel.move(
                                state, existing.id, page, targetRow, targetColumn, surface,
                            ),
                        )
                        occupant == null -> persist(
                            PocoLauncherModel.add(
                                state,
                                PocoLauncherItem(
                                    id = "app:${app.packageName}", kind = PocoItemKind.APP,
                                    surface = surface, page = page,
                                    row = targetRow, column = targetColumn,
                                    packageName = app.packageName, title = app.label,
                                    order = state.items.size,
                                ),
                            ),
                        )
                        else -> {
                            val free = PocoLauncherModel.firstFreeCell(
                                state, surface, preferredPage = page,
                            )
                            val movedOccupant = free?.let {
                                PocoLauncherModel.move(
                                    state, occupant.id, it.first, it.second, it.third, surface,
                                )
                            }
                            persist(
                                movedOccupant?.let { next ->
                                    PocoLauncherModel.add(
                                        next,
                                        PocoLauncherItem(
                                            id = "app:${app.packageName}",
                                            kind = PocoItemKind.APP,
                                            surface = surface, page = page,
                                            row = targetRow, column = targetColumn,
                                            packageName = app.packageName, title = app.label,
                                            order = next.items.size,
                                        ),
                                    )
                                },
                            )
                        }
                    }
                },
            )
        }
        if (vaultOpen && !multiKiosk) {
            PocoVault(
                preferences = preferences,
                catalog = visibleCatalog,
                hebrew = hebrew,
                onClose = { vaultOpen = false },
                onOpen = { vaultOpen = false; openApp(it) },
                onSearch = { vaultOpen = false; globalSearchKeyboard = false; globalSearchOpen = true },
            )
        }
        if (globalSearchOpen && !multiKiosk) {
            PocoGlobalSearch(
                autoKeyboard = globalSearchKeyboard,
                catalog = visibleCatalog,
                hebrew = hebrew,
                onClose = { globalSearchOpen = false },
                onOpen = { globalSearchOpen = false; openApp(it) },
                onWeb = { query ->
                    globalSearchOpen = false
                    onOpenUrl("https://www.google.com/search?q=" + Uri.encode(query))
                },
            )
        }
    }

    openedFolderId?.let { folderId ->
        val folder = state.item(folderId)
        if (folder != null) {
            PocoFolderDialog(
                state = state,
                folder = folder,
                catalog = catalogByPackage,
                settings = settings,
                hebrew = hebrew,
                onClose = { openedFolderId = null },
                onOpen = { item -> openedFolderId = null; openItem(item) },
                onRename = { name -> persist(PocoLauncherModel.rename(state, folderId, name)) },
                onColor = { index ->
                    persist(state.copy(items = state.items.map {
                        if (it.id == folderId) it.copy(widgetOptions = index.toString()) else it
                    }))
                },
                onRemoveMember = { item ->
                    // Left with one app, the folder cancels itself and
                    // that app returns to the folder's exact place;
                    // close the now-gone folder dialog with it.
                    val next = PocoLauncherModel.removeFolderMember(state, item.id)
                    if (next.item(folderId) == null) openedFolderId = null
                    persist(next)
                },
                onAddApps = { packages ->
                    // Moves the app into the folder from Home/dock/
                    // another folder; clicking an app that already
                    // had a Home record used to do nothing at all.
                    val next = PocoLauncherModel.addAppsToFolder(state, folderId, packages)
                    if (next != state) {
                        persist(next)
                    } else {
                        Toast.makeText(
                            context,
                            if (hebrew) "האפליקציה כבר בתיקייה או שהתיקייה מלאה"
                            else "Already in the folder, or the folder is full",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
                availableApps = visibleCatalog.filter { !it.blocked }.map { it.app },
                readOnly = multiKiosk,
            )
        }
    }

    menuItem?.let { item ->
        PocoItemMenu(
            anchor = menuAnchor,
            item = item,
            appState = item.packageName?.let { catalogByPackage[it] },
            hebrew = hebrew,
            onClose = { menuItem = null },
            onOpen = { menuItem = null; openItem(item) },
            onRemoveFromHome = {
                if (item.kind == PocoItemKind.WIDGET) {
                    deleteWidgetIds(context, item)
                }
                val removed = PocoLauncherModel.remove(state, item.id)
                persist(
                    if (settings.fillGaps && item.surface == PocoSurface.HOME) {
                        PocoLauncherModel.arrangeIcons(removed)
                    } else removed,
                )
                menuItem = null
            },
            onResize = { spanX, spanY ->
                persist(PocoLauncherModel.resize(state, item.id, spanX, spanY)); menuItem = null
            },
            onMoveToDock = {
                val cell = PocoLauncherModel.firstFreeCell(state, PocoSurface.DOCK)
                if (cell != null) {
                    persist(PocoLauncherModel.move(
                        state, item.id, 0, 0, cell.third, PocoSurface.DOCK,
                    ))
                } else Toast.makeText(context, if (hebrew) "הדוק מלא" else "Dock is full", Toast.LENGTH_SHORT).show()
                menuItem = null
            },
            onMoveToHome = {
                val cell = PocoLauncherModel.firstFreeCell(state, PocoSurface.HOME)
                if (cell != null) {
                    persist(PocoLauncherModel.move(
                        state, item.id, cell.first, cell.second, cell.third, PocoSurface.HOME,
                    ))
                }
                menuItem = null
            },
            onAddToStack = {
                stackTargetId = item.id; menuItem = null; widgetsOpen = true
            },
            onHideApp = { menuItem = null },
            onCreateFolder = {
                if (item.kind == PocoItemKind.APP && item.packageName != null) {
                    val folderId = "folder:${System.currentTimeMillis()}"
                    var next = state.copy(items = state.items.filterNot { it.id == item.id })
                    val folder = PocoLauncherItem(
                        id = folderId, kind = PocoItemKind.FOLDER,
                        surface = item.surface, page = item.page,
                        row = item.row, column = item.column,
                        title = if (hebrew) "תיקייה" else "Folder",
                        members = listOf(item.packageName), order = item.order,
                    )
                    next = PocoLauncherModel.add(next, folder) ?: state
                    if (next != state) {
                        next = PocoLauncherModel.addAtFirstFree(
                            next,
                            item.copy(
                                id = "folder-app:$folderId:${item.packageName}",
                                surface = PocoSurface.FOLDER, folderId = folderId,
                                page = 0, row = 0, column = 0, spanX = 1, spanY = 1,
                            ),
                        ) ?: next
                        persist(next)
                    }
                }
                menuItem = null
            },
            onShortcut = { shortcut ->
                persist(
                    PocoLauncherModel.addAtFirstFree(
                        state,
                        PocoLauncherItem(
                            id = "shortcut:${shortcut.`package`}:${shortcut.id}",
                            kind = PocoItemKind.SHORTCUT,
                            page = displayLayout.displayPageLogicalPages.getOrElse(pagerState.currentPage) { 0 },
                            packageName = shortcut.`package`,
                            component = shortcut.activity?.flattenToString(),
                            shortcutId = shortcut.id,
                            title = shortcut.shortLabel?.toString().orEmpty(),
                            order = state.items.size,
                        ),
                    ),
                )
                menuItem = null
            },
        )
    }
    menuApp?.let { appState ->
        PocoDrawerAppMenu(
            anchor = menuAnchor,
            appState = appState,
            hebrew = hebrew,
            onClose = { menuApp = null },
            onOpen = { menuApp = null; drawerOpen = false; openApp(appState.app.packageName) },
            onAddHome = { addAppToHome(appState.app); menuApp = null },
            onHide = { menuApp = null },
        )
    }
    if (settingsOpen && !multiKiosk) {
        PocoLauncherSettingsDialog(
            preferences = preferences,
            settings = settings,
            state = state,
            hebrew = hebrew,
            onSettings = ::updateSettings,
            onRestoreState = { restored -> persist(restored) },
            onManulSettings = { settingsOpen = false; onSettingsRequest() },
            onClose = { settingsOpen = false },
        )
    }
    if (widgetsOpen && !multiKiosk) {
        PocoWidgetPicker(
            catalog = visibleCatalog,
            blockedPackages = catalogByPackage.values.filter { it.blocked }
                .map { it.app.packageName }.toSet(),
            hebrew = hebrew,
            stackMode = stackTargetId != null,
            onClose = { widgetsOpen = false; stackTargetId = null },
            onAdded = { widgetId, provider, spanX, spanY ->
                val target = stackTargetId?.let { state.item(it) }
                if (target != null) {
                    val ids = widgetStackIds(target) + widgetId
                    persist(state.copy(items = state.items.map {
                        if (it.id == target.id) it.copy(widgetOptions = ids.joinToString(",")) else it
                    }))
                } else {
                    persist(
                        PocoLauncherModel.addAtFirstFree(
                            state,
                            PocoLauncherItem(
                                id = "widget:$widgetId", kind = PocoItemKind.WIDGET,
                                page = displayLayout.displayPageLogicalPages.getOrElse(pagerState.currentPage) { 0 },
                                spanX = spanX.coerceIn(1, state.grid.columns),
                                spanY = spanY.coerceIn(1, state.grid.rows),
                                widgetId = widgetId,
                                widgetProvider = provider.flattenToString(),
                                packageName = provider.packageName,
                                order = state.items.size,
                            ),
                        ),
                    )
                }
                widgetsOpen = false
                stackTargetId = null
                floatingOpen = false
            },
        )
    }
    if (wallpapersOpen && !multiKiosk) {
        PocoWallpaperDialog(
            preferences = preferences,
            hebrew = hebrew,
            onClose = { wallpapersOpen = false },
        )
    }
    }
}

private fun seedPocoState(
    context: Context,
    preferences: SharedPreferences,
    settings: PocoSettings,
): PocoLauncherState {
    val approved = preferences.getStringSet("stage9_multi_apps", emptySet()).orEmpty()
    val drawerOnly = preferences.getStringSet("stage9_multi_drawer_only", emptySet()).orEmpty()
    val dock = preferences.getStringSet("stage9_multi_dock_apps", emptySet()).orEmpty().sorted()
    val folders = loadKioskFolders(preferences)
    val home = resolveHomeMembership(
        initialized = preferences.getBoolean(MULTI_HOME_INITIALIZED, false),
        savedHomeApps = preferences.getStringSet(MULTI_HOME_APPS, emptySet()).orEmpty(),
        approvedApps = approved,
        drawerOnlyApps = drawerOnly,
        folderMembers = folders.values.flatten().toSet(),
        dockApps = dock.toSet(),
    )
    val order = preferences.getString("stage9_multi_home_order", "").orEmpty()
        .split("|").filter { it.isNotBlank() }
    val widgets = preferences.getStringSet(MULTI_WIDGETS_KEY, emptySet()).orEmpty()
        .mapNotNull { entry ->
            val id = entry.substringBefore('|').toIntOrNull() ?: return@mapNotNull null
            val provider = entry.substringAfter('|', "").takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            id to provider
        }
    // Migrated widgets keep their provider's original size.
    val widgetManager = AppWidgetManager.getInstance(context)
    val widgetSpans = widgets.mapNotNull { (widgetId, _) ->
        widgetManager.getAppWidgetInfo(widgetId)?.let { info ->
            widgetId to pocoOriginalWidgetSpan(info, settings.columns, settings.rows)
        }
    }.toMap()
    return PocoLauncherModel.seedFromLegacy(
        homeOrder = order,
        homeApps = home,
        dockApps = dock,
        folders = folders,
        webTiles = preferences.getStringSet("stage9_web_tiles", emptySet()).orEmpty()
            .filter(::validLockedUrl).sorted(),
        widgets = widgets,
        grid = PocoGridSpec(settings.columns, settings.rows),
        widgetSpans = widgetSpans,
    )
}

private fun createFolderFromApps(
    state: PocoLauncherState,
    first: PocoLauncherItem,
    second: PocoLauncherItem,
    hebrew: Boolean,
): PocoLauncherState {
    val folderId = "folder:${System.currentTimeMillis()}"
    val folder = PocoLauncherItem(
        id = folderId, kind = PocoItemKind.FOLDER,
        page = second.page, row = second.row, column = second.column,
        title = if (hebrew) "תיקייה" else "Folder",
        members = listOfNotNull(first.packageName, second.packageName),
        order = second.order,
    )
    var next = state.copy(items = state.items.filterNot { it.id == first.id || it.id == second.id })
    next = PocoLauncherModel.add(next, folder) ?: return state
    listOf(first, second).forEachIndexed { index, app ->
        next = PocoLauncherModel.addAtFirstFree(
            next,
            app.copy(
                id = "folder-app:$folderId:${app.packageName}",
                surface = PocoSurface.FOLDER, folderId = folderId,
                page = 0, row = 0, column = 0, spanX = 1, spanY = 1, order = index,
            ),
        ) ?: next
    }
    return next
}

private fun widgetStackIds(item: PocoLauncherItem): List<Int> {
    val extra = item.widgetOptions.split(",").mapNotNull { it.toIntOrNull() }
    return (listOfNotNull(item.widgetId) + extra).distinct()
}

private fun cycleWidgetStack(
    state: PocoLauncherState,
    item: PocoLauncherItem,
    direction: Int,
): PocoLauncherState {
    val ids = widgetStackIds(item)
    if (ids.size < 2) return state
    val rotated = if (direction > 0) ids.drop(1) + ids.first() else listOf(ids.last()) + ids.dropLast(1)
    return state.copy(items = state.items.map {
        if (it.id == item.id) it.copy(
            widgetId = rotated.first(),
            widgetOptions = rotated.drop(1).joinToString(","),
        ) else it
    })
}

private fun deleteWidgetIds(context: Context, item: PocoLauncherItem) {
    val host = PocoWidgetHost.get(context)
    widgetStackIds(item).forEach { id -> runCatching { host.deleteAppWidgetId(id) } }
}

private fun lockScreenNow(context: Context, hebrew: Boolean) {
    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    val admin = manulAdminComponent(context)
    if (dpm.isAdminActive(admin)) {
        runCatching { dpm.lockNow() }.onFailure {
            Toast.makeText(context, if (hebrew) "אי אפשר לנעול כרגע" else "Cannot lock now", Toast.LENGTH_SHORT).show()
        }
    } else {
        Toast.makeText(
            context,
            if (hebrew) "נעילת מסך בלחיצה כפולה דורשת מנהל מכשיר" else "Double-tap lock needs device admin",
            Toast.LENGTH_LONG,
        ).show()
    }
}

private fun openShortcut(context: Context, item: PocoLauncherItem, hebrew: Boolean) {
    val pkg = item.packageName ?: return
    val shortcutId = item.shortcutId ?: return
    val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
    runCatching {
        launcherApps.startShortcut(pkg, shortcutId, null, null, Process.myUserHandle())
    }.onFailure {
        Toast.makeText(context, if (hebrew) "קיצור הדרך לא זמין" else "Shortcut unavailable", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun PocoClockHeader(
    hebrew: Boolean,
    preferences: SharedPreferences,
    settings: PocoSettings,
) {
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = Date()
            kotlinx.coroutines.delay(15_000)
        }
    }
    val context = LocalContext.current
    val locale = if (hebrew) java.util.Locale("he", "IL") else java.util.Locale.US
    val time = java.text.SimpleDateFormat("HH:mm", locale).format(now)
    val date = DateFormat.getDateInstance(DateFormat.FULL, locale).format(now)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(time, color = Color.White, fontSize = 38.sp, fontWeight = FontWeight.Light)
            Text(date, color = Color.White.copy(alpha = 0.86f), fontSize = 14.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun PocoHomePage(
    modifier: Modifier,
    state: PocoLauncherState,
    displayLayout: PocoDisplayLayout,
    page: Int,
    catalog: Map<String, PocoAppState>,
    settings: PocoSettings,
    hebrew: Boolean,
    editing: Boolean,
    onOpen: (PocoLauncherItem) -> Unit,
    onLongPress: (PocoLauncherItem, IntOffset) -> Unit,
    onDragHint: (Boolean, Int) -> Unit,
    onMove: (PocoLauncherItem, Int, Int) -> Unit,
    onMoveToPage: (PocoLauncherItem, Int) -> Unit,
    onRemoveDragged: (PocoLauncherItem) -> Unit,
    onWidgetStackSwipe: (PocoLauncherItem, Int) -> Unit,
    onEmptyLongPress: () -> Unit = {},
    onEditStart: () -> Unit = {},
    onResizeItem: (PocoLauncherItem, Int, Int) -> Unit = { _, _, _ -> },
    onRemoveItem: (PocoLauncherItem) -> Unit = {},
) {
    val placements = displayLayout.placements.values.filter { it.page == page }
    BoxWithConstraints(
        modifier.fillMaxSize()
            .padding(horizontal = (12f * settings.spacingScale).dp, vertical = 6.dp)
            .pointerInput(editing) {
                // Long press on empty Home space opens the edit menu
                // (wallpapers/widgets/arrange/settings/pages). Items
                // consume their own long-press drag above this layer.
                detectTapGestures(onLongPress = { if (!editing) onEmptyLongPress() })
            },
    ) {
        val gridWidth = minOf(maxWidth, 880.dp)
        val gridHeight = maxHeight
        val cellWidth = gridWidth / displayLayout.columns
        val cellHeight = gridHeight / displayLayout.rows
        val startX = (maxWidth - gridWidth) / 2
        if (editing) {
            for (row in 0 until displayLayout.rows) {
                for (column in 0 until displayLayout.columns) {
                    Box(
                        Modifier.offset(x = startX + cellWidth * column, y = cellHeight * row)
                            .size(cellWidth, cellHeight).padding(3.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color.White.copy(alpha = 0.07f))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(18.dp)),
                    )
                }
            }
        }
        placements.forEach { placement ->
            val item = state.item(placement.itemId) ?: return@forEach
            val displayItem = item.copy(
                page = placement.page, row = placement.row, column = placement.column,
                spanX = placement.spanX, spanY = placement.spanY,
            )
            val appState = item.packageName?.let { catalog[it] }
            // Blocked/hidden items are not in the display layout at
            // all (compacted away, no hole or sign, even in edit mode);
            // their stored record keeps the exact place for return.
            if (appState?.blocked == true) return@forEach
            PocoGridItem(
                item = displayItem,
                appState = appState,
                catalog = catalog,
                settings = settings,
                hebrew = hebrew,
                editing = editing,
                modifier = Modifier
                    .offset(x = startX + cellWidth * placement.column, y = cellHeight * placement.row)
                    .size(cellWidth * placement.spanX, cellHeight * placement.spanY)
                    .padding((3f * settings.spacingScale).dp)
                    .zIndex(if (editing) 2f else 1f),
                cellWidthDp = cellWidth.value,
                cellHeightDp = cellHeight.value,
                gridColumns = displayLayout.columns,
                onOpen = { onOpen(item) },
                onLongPress = { anchor -> onLongPress(item, anchor) },
                onDragHint = onDragHint,
                onEdgePage = { delta -> onMoveToPage(item, delta) },
                onDrop = { dx, dy, pageDelta, remove ->
                    when {
                        // Remove only when the item centre actually
                        // reaches the top remove zone, not on approach.
                        placement.row * cellHeight.value + dy < -cellHeight.value * 0.6f ->
                            onRemoveDragged(item)
                        pageDelta != 0 -> onMoveToPage(item, pageDelta)
                        else -> {
                            val targetColumn = (placement.column + (dx / cellWidth.value).roundToInt())
                                .coerceIn(0, displayLayout.columns - placement.spanX)
                            val rawRow = placement.row + (dy / cellHeight.value).roundToInt()
                            if (rawRow >= displayLayout.rows) {
                                // Dropped on the dock strip: map drop x
                                // proportionally so the rightmost dock
                                // slot is reachable even when dock and
                                // grid column counts differ.
                                val dockColumn = ((placement.column + dx / cellWidth.value) *
                                    state.grid.dockColumns / displayLayout.columns)
                                    .toInt().coerceIn(0, state.grid.dockColumns - 1)
                                onMove(item, Int.MAX_VALUE / 2, dockColumn)
                            } else {
                                onMove(item, rawRow.coerceIn(0, displayLayout.rows - placement.spanY), targetColumn)
                            }
                        }
                    }
                },
                onWidgetStackSwipe = { onWidgetStackSwipe(item, it) },
                onEditStart = onEditStart,
                onResize = { spanX, spanY -> onResizeItem(item, spanX, spanY) },
                onRemove = { onRemoveItem(item) },
            )
        }
    }
}

@Composable
private fun PocoGridItem(
    item: PocoLauncherItem,
    appState: PocoAppState?,
    catalog: Map<String, PocoAppState>,
    settings: PocoSettings,
    hebrew: Boolean,
    editing: Boolean,
    modifier: Modifier,
    cellWidthDp: Float,
    cellHeightDp: Float,
    gridColumns: Int = 4,
    onOpen: () -> Unit,
    onLongPress: (IntOffset) -> Unit,
    onDragHint: (Boolean, Int) -> Unit,
    onEdgePage: (Int) -> Unit,
    onDrop: (Float, Float, Int, Boolean) -> Unit,
    onWidgetStackSwipe: (Int) -> Unit,
    onEditStart: () -> Unit = {},
    onResize: (Int, Int) -> Unit = { _, _ -> },
    onRemove: () -> Unit = {},
) {
    var dragX by remember(item.id) { mutableStateOf(0f) }
    var dragY by remember(item.id) { mutableStateOf(0f) }
    var dragging by remember(item.id) { mutableStateOf(false) }
    var anchor by remember(item.id) { mutableStateOf(IntOffset.Zero) }
    var edgeMoved by remember(item.id) { mutableStateOf(false) }
    // Live snapped size while a resize handle is dragged; committed
    // (and persisted) on release.
    var resizePreview by remember(item.id) { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(editing) { if (!editing) resizePreview = null }
    val density = LocalDensity.current
    // Latest callbacks/geometry: pointerInput below is keyed by item
    // and edit state only, so capturing onDrop directly froze the
    // placement from before the previous move -- the next drag then
    // computed its target from the OLD cell and landed in a default
    // place instead of the slot under the finger.
    val currentOnDrop by rememberUpdatedState(onDrop)
    val currentOnLongPress by rememberUpdatedState(onLongPress)
    val currentOnEditStart by rememberUpdatedState(onEditStart)
    val currentOnDragHint by rememberUpdatedState(onDragHint)
    val currentOnEdgePage by rememberUpdatedState(onEdgePage)
    val currentCellWidthDp by rememberUpdatedState(cellWidthDp)
    val currentCellHeightDp by rememberUpdatedState(cellHeightDp)
    val currentItem by rememberUpdatedState(item)
    val currentGridColumns by rememberUpdatedState(gridColumns)
    // Page change only when the icon centre is held PAST the grid
    // edge. The old 1.35-cell threshold stole ordinary long drags
    // inside the page (col 0 -> col 3) into a page move.
    fun edgeDirection(dxDp: Float): Int {
        val centerCells = currentItem.column + currentItem.spanX / 2f
        return when {
            dxDp > (currentGridColumns - centerCells) * currentCellWidthDp -> 1
            dxDp < -centerCells * currentCellWidthDp -> -1
            else -> 0
        }
    }
    LaunchedEffect(dragging, dragX) {
        val dxDp = with(density) { dragX.toDp().value }
        val direction = edgeDirection(dxDp)
        if (dragging && !edgeMoved && direction != 0) {
            kotlinx.coroutines.delay(420)
            val laterDp = with(density) { dragX.toDp().value }
            if (dragging && !edgeMoved && edgeDirection(laterDp) == direction) {
                edgeMoved = true
                currentOnEdgePage(direction)
            }
        }
    }
    val wobble by animateFloatAsState(if (editing) 1.04f else 1f, label = "editScale")
    val pressInteraction = remember { MutableInteractionSource() }
    val pressed by pressInteraction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        if (pressed && settings.pressLight) 0.90f else 1f, label = "pressLight",
    )
    Box(
        modifier
            .onGloballyPositioned { coordinates ->
                val pos = coordinates.positionInWindow()
                anchor = IntOffset(pos.x.roundToInt(), pos.y.roundToInt())
            }
            .offset { IntOffset(dragX.roundToInt(), dragY.roundToInt()) }
            .scale(wobble * pressScale)
            .pointerInput(item.id, editing, settings.lockLayout) {
                if (!settings.lockLayout) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = {
                            // Long press = edit mode, movable at once.
                            currentOnEditStart()
                            dragging = true; edgeMoved = false; dragX = 0f; dragY = 0f
                        },
                        onDragEnd = {
                            dragging = false
                            currentOnDragHint(false, 0)
                            val dx = with(density) { dragX.toDp().value }
                            val dy = with(density) { dragY.toDp().value }
                            if (edgeMoved) {
                                // Already moved live at the edge.
                            } else if (abs(dx) > currentCellWidthDp * 0.35f ||
                                abs(dy) > currentCellHeightDp * 0.35f
                            ) {
                                // Exact slot under the finger, however
                                // far inside the page: no page-delta
                                // steal (edge hold above owns paging).
                                currentOnDrop(dx, dy, 0, dy < -currentCellHeightDp * 2.5f)
                            } else currentOnLongPress(anchor)
                            dragX = 0f; dragY = 0f
                        },
                        onDragCancel = {
                            dragging = false; dragX = 0f; dragY = 0f; currentOnDragHint(false, 0)
                        },
                    ) { change, amount ->
                        change.consume(); dragX += amount.x; dragY += amount.y
                        val dxDp = with(density) { dragX.toDp().value }
                        val dyDp = with(density) { dragY.toDp().value }
                        currentOnDragHint(
                            dyDp < -currentCellHeightDp * 2.2f,
                            edgeDirection(dxDp),
                        )
                    }
                }
            }
            .combinedClickable(interactionSource = pressInteraction, indication = null, onClick = onOpen, onLongClick = null),
        contentAlignment = Alignment.Center,
    ) {
        when (item.kind) {
            PocoItemKind.WIDGET -> PocoWidgetView(
                item, hebrew, settings.cornerRadius, onWidgetStackSwipe,
                cellWidthDp = cellWidthDp, cellHeightDp = cellHeightDp,
            )
            PocoItemKind.FOLDER -> PocoFolderIcon(item, catalog, settings, hebrew)
            PocoItemKind.WEB -> PocoWebIcon(item, settings)
            PocoItemKind.APP, PocoItemKind.SHORTCUT -> {
                val app = appState?.app ?: LauncherApp(
                    item.title.ifBlank { item.packageName.orEmpty() },
                    item.packageName.orEmpty(), -1,
                )
                PocoAppCell(
                    app, settings, badgePackage = app.packageName,
                    labelOverride = appState?.app?.label ?: item.title,
                )
            }
        }
        if (editing) {
            // No minus/X badge on the icon: it covered the icon and
            // invited accidental removal. Removal is drag-to-top or
            // the item menu; the icon stays exactly itself in edit.
            if (item.kind == PocoItemKind.WIDGET || item.kind == PocoItemKind.FOLDER) {
                // Resize by dragging the side/corner, like a computer
                // window: right edge = width, bottom edge = height,
                // corner = both. Absolute (physical) alignment, not
                // RTL-relative End: the stored span grows right/down
                // in the grid, so in Hebrew the old CenterEnd handle
                // sat on the left edge and pulling it outward shrank
                // the widget instead of growing it. The snapped size
                // previews live and is saved on release.
                val preview: (Int, Int) -> Unit = { dxCells, dyCells ->
                    resizePreview = (item.spanX + dxCells).coerceAtLeast(1) to
                        (item.spanY + dyCells).coerceAtLeast(1)
                }
                PocoResizeHandle(
                    modifier = Modifier.align(AbsoluteAlignment.CenterRight),
                    cellWidthDp = cellWidthDp, cellHeightDp = cellHeightDp,
                    horizontal = true, vertical = false,
                    onPreviewCells = preview,
                    onPreviewEnd = { resizePreview = null },
                ) { dxCells, dyCells ->
                    onResize(item.spanX + dxCells, item.spanY + dyCells)
                }
                PocoResizeHandle(
                    modifier = Modifier.align(Alignment.BottomCenter),
                    cellWidthDp = cellWidthDp, cellHeightDp = cellHeightDp,
                    horizontal = false, vertical = true,
                    onPreviewCells = preview,
                    onPreviewEnd = { resizePreview = null },
                ) { dxCells, dyCells ->
                    onResize(item.spanX + dxCells, item.spanY + dyCells)
                }
                PocoResizeHandle(
                    modifier = Modifier.align(AbsoluteAlignment.BottomRight),
                    cellWidthDp = cellWidthDp, cellHeightDp = cellHeightDp,
                    horizontal = true, vertical = true,
                    onPreviewCells = preview,
                    onPreviewEnd = { resizePreview = null },
                ) { dxCells, dyCells ->
                    onResize(item.spanX + dxCells, item.spanY + dyCells)
                }
            }
            resizePreview?.let { (previewX, previewY) ->
                Box(
                    Modifier.align(AbsoluteAlignment.TopLeft)
                        .requiredSize(
                            width = (previewX * cellWidthDp).dp,
                            height = (previewY * cellHeightDp).dp,
                        )
                        .zIndex(5f)
                        .clip(RoundedCornerShape(settings.cornerRadius.dp))
                        .background(Color.White.copy(alpha = 0.20f))
                        .border(
                            2.dp, Color.White.copy(alpha = 0.9f),
                            RoundedCornerShape(settings.cornerRadius.dp),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "$previewX×$previewY", color = Color.White,
                        fontWeight = FontWeight.Bold, fontSize = 15.sp,
                    )
                }
            }
        }
        if (pressed && settings.pressLight) {
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(settings.cornerRadius.dp))
                .background(Color.White.copy(alpha = 0.28f)))
        }
    }
}

@Composable
private fun PocoResizeHandle(
    modifier: Modifier,
    cellWidthDp: Float,
    cellHeightDp: Float,
    horizontal: Boolean,
    vertical: Boolean,
    onPreviewCells: (Int, Int) -> Unit = { _, _ -> },
    onPreviewEnd: () -> Unit = {},
    onResizeCells: (Int, Int) -> Unit,
) {
    val density = LocalDensity.current
    // Latest callbacks/cell size: pointerInput below is keyed only by
    // direction, so capturing the parameters directly froze the first
    // composition's span -- a second resize drag computed from the
    // original size and the new size was not what got saved.
    val currentResize by rememberUpdatedState(onResizeCells)
    val currentPreview by rememberUpdatedState(onPreviewCells)
    val currentPreviewEnd by rememberUpdatedState(onPreviewEnd)
    val currentCellWidth by rememberUpdatedState(cellWidthDp)
    val currentCellHeight by rememberUpdatedState(cellHeightDp)
    var totalX by remember { mutableStateOf(0f) }
    var totalY by remember { mutableStateOf(0f) }
    fun deltaCells(): Pair<Int, Int> = pocoResizeDeltaCells(
        dragXDp = with(density) { totalX.toDp().value },
        dragYDp = with(density) { totalY.toDp().value },
        cellWidthDp = currentCellWidth,
        cellHeightDp = currentCellHeight,
        horizontal = horizontal,
        vertical = vertical,
    )
    Box(
        modifier
            .size(width = if (horizontal && !vertical) 28.dp else 36.dp,
                height = if (vertical && !horizontal) 28.dp else 36.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.92f))
            .border(1.dp, Color.Black.copy(alpha = 0.25f), CircleShape)
            .pointerInput(horizontal, vertical) {
                detectDragGestures(
                    onDragStart = {
                        totalX = 0f; totalY = 0f
                        currentPreview(0, 0)
                    },
                    onDragEnd = {
                        val (dxCells, dyCells) = deltaCells()
                        currentPreviewEnd()
                        if (dxCells != 0 || dyCells != 0) {
                            currentResize(dxCells, dyCells)
                        }
                        totalX = 0f; totalY = 0f
                    },
                    onDragCancel = {
                        totalX = 0f; totalY = 0f; currentPreviewEnd()
                    },
                ) { change, amount ->
                    change.consume(); totalX += amount.x; totalY += amount.y
                    val (dxCells, dyCells) = deltaCells()
                    currentPreview(dxCells, dyCells)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            when {
                horizontal && vertical -> "⤡"
                horizontal -> "↔"
                else -> "↕"
            },
            color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun PocoAppCell(
    app: LauncherApp,
    settings: PocoSettings,
    badgePackage: String? = null,
    labelOverride: String? = null,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val labelReserve = if (settings.showLabels) 42.dp else 4.dp
    val iconSize = minOf(
        (54f * settings.iconScale).dp,
        (maxHeight - labelReserve).coerceAtLeast(28.dp),
        (maxWidth - 8.dp).coerceAtLeast(28.dp),
    )
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.fillMaxSize().padding(horizontal = 2.dp, vertical = 2.dp),
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            PocoAppIcon(app, Modifier.size(iconSize).shadow(5.dp, RoundedCornerShape(settings.cornerRadius.dp)), settings.iconPack, settings.cornerRadius, settings.iconBackground, settings.iconStyle)
            if (settings.showBadges && badgePackage != null) {
                var count by remember(badgePackage) { mutableIntStateOf(0) }
                LaunchedEffect(badgePackage) {
                    while (true) {
                        count = ManulMediaNotificationListener.activeSnapshot()
                            .count { it.packageName == badgePackage }
                        kotlinx.coroutines.delay(1500)
                    }
                }
                if (count > 0) {
                    Box(
                        Modifier.offset(x = 5.dp, y = (-5).dp).clip(CircleShape)
                            .background(Color(0xFFE5484D)).padding(horizontal = 6.dp, vertical = 1.dp),
                    ) {
                        Text(if (count > 99) "99+" else count.toString(),
                            color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        if (settings.showLabels) {
            Spacer(Modifier.height(5.dp))
            Text(
                (labelOverride ?: app.label).ifBlank { " " },
                color = Color.White,
                fontSize = (11.5f * settings.textScale).sp,
                lineHeight = (14f * settings.textScale).sp,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 2.dp, vertical = 2.dp),
            )
        }
    }
    }
}

@Composable
private fun PocoFolderIcon(
    item: PocoLauncherItem,
    catalog: Map<String, PocoAppState>,
    settings: PocoSettings,
    hebrew: Boolean,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxSize()) {
        Box(
            Modifier.size((54f * settings.iconScale * maxOf(item.spanX, item.spanY)).dp).clip(RoundedCornerShape(settings.cornerRadius.dp))
                .background(
                    if (settings.folderGlass) Brush.linearGradient(
                        listOf(Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.14f)),
                    ) else Brush.linearGradient(
                        listOf(
                            pocoFolderColors.getOrElse(item.widgetOptions.toIntOrNull() ?: 0) {
                                Color.White.copy(alpha = 0.30f)
                            },
                            pocoFolderColors.getOrElse(item.widgetOptions.toIntOrNull() ?: 0) {
                                Color.White.copy(alpha = 0.30f)
                            },
                        ),
                    ),
                )
                .border(1.dp, Color.White.copy(alpha = 0.34f), RoundedCornerShape(settings.cornerRadius.dp))
                .padding(7.dp),
        ) {
            // Clear preview of what is inside: up to nine member icons
            // in a mini grid sized to fit the box (the old fixed 20dp
            // icons overflowed and were clipped), plus a "+N" cell when
            // there are more. Blocked members never appear.
            val visibleMembers = item.members.filter { catalog[it]?.blocked == false }
            val (previewColumns, previewShown, previewOverflow) =
                pocoFolderPreview(visibleMembers.size)
            if (previewColumns == 0) {
                Icon(Icons.Filled.Folder, null, tint = Color.White,
                    modifier = Modifier.align(Alignment.Center).size(30.dp))
            } else {
                val boxDp = 54f * settings.iconScale * maxOf(item.spanX, item.spanY)
                val gapDp = 3f
                val miniDp = ((boxDp - 14f - gapDp * (previewColumns - 1)) / previewColumns)
                    .coerceAtLeast(10f)
                Column(
                    verticalArrangement = Arrangement.spacedBy(gapDp.dp),
                    modifier = Modifier.align(Alignment.Center),
                ) {
                    val previewRows = visibleMembers.take(previewShown)
                        .chunked(previewColumns)
                    previewRows.forEachIndexed { rowIndex, rowApps ->
                        Row(horizontalArrangement = Arrangement.spacedBy(gapDp.dp)) {
                            rowApps.forEach { pkg ->
                                val app = catalog[pkg]?.app ?: LauncherApp(pkg, pkg, -1)
                                PocoAppIcon(
                                    app, Modifier.size(miniDp.dp),
                                    settings.iconPack, settings.cornerRadius,
                                )
                            }
                            if (previewOverflow > 0 && rowIndex == previewRows.lastIndex) {
                                // Ninth cell: exactly how many more are inside.
                                Box(
                                    Modifier.size(miniDp.dp)
                                        .clip(RoundedCornerShape(settings.cornerRadius.dp))
                                        .background(Color.Black.copy(alpha = 0.35f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        "+$previewOverflow", color = Color.White,
                                        fontSize = (miniDp * 0.42f).sp,
                                        fontWeight = FontWeight.Bold, maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (settings.showLabels) {
            Spacer(Modifier.height(5.dp))
            Text(
                item.title.ifBlank { if (hebrew) "תיקייה" else "Folder" },
                color = Color.White, fontSize = (11.5f * settings.textScale).sp, maxLines = 2,
                lineHeight = (14f * settings.textScale).sp,
                textAlign = TextAlign.Center,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PocoWebIcon(item: PocoLauncherItem, settings: PocoSettings) {
    val host = runCatching { Uri.parse(item.url).host.orEmpty() }.getOrDefault("")
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxSize()) {
        Box(
            Modifier.size((54f * settings.iconScale).dp).clip(RoundedCornerShape(settings.cornerRadius.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF12A594), Color(0xFF0091FF)))),
            contentAlignment = Alignment.Center,
        ) {
            Text(host.firstOrNull()?.uppercase() ?: "W", color = Color.White,
                fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
        if (settings.showLabels) {
            Spacer(Modifier.height(5.dp))
            Text(item.title.ifBlank { host }, color = Color.White, fontSize = (12f * settings.textScale).sp,
                maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun PocoWidgetView(
    item: PocoLauncherItem,
    hebrew: Boolean,
    cornerRadius: Int,
    onStackSwipe: (Int) -> Unit,
    cellWidthDp: Float = 72f,
    cellHeightDp: Float = 72f,
) {
    val context = LocalContext.current
    val widgetId = item.widgetId
    val manager = remember { AppWidgetManager.getInstance(context) }
    val info = remember(widgetId) { widgetId?.let { manager.getAppWidgetInfo(it) } }
    // No gesture layer over the widget body: it stole the touches
    // meant for the widget's own buttons/PendingIntents, so the
    // widget looked alive but never reacted. Stack cycling lives on
    // the small indicator strip at the bottom only.
    Box(
        Modifier.fillMaxSize().clip(RoundedCornerShape(cornerRadius.dp))
            .background(Color.White.copy(alpha = 0.16f)),
    ) {
        if (widgetId == null || info == null) {
            Column(
                Modifier.fillMaxSize().padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Filled.Widgets, null, tint = Color.White)
                Spacer(Modifier.height(6.dp))
                Text(
                    if (hebrew) "הווידג׳ט לא זמין כרגע" else "Widget unavailable",
                    color = Color.White, textAlign = TextAlign.Center, fontSize = 13.sp,
                )
                Text(
                    if (hebrew) "המקום והגודל נשמרים" else "Its place and size are kept",
                    color = Color.White.copy(alpha = 0.75f), fontSize = 11.sp,
                )
            }
        } else {
            // The host view must learn every saved size, not only the
            // first: AndroidView's factory runs once, so a drag-resize
            // changed the cell span while the widget itself kept
            // rendering at its old size until the launcher restarted.
            val appliedSize = remember(widgetId) { arrayOfNulls<Pair<Int, Int>>(1) }
            fun applyWidgetSize(view: AppWidgetHostView) {
                val widthDp = (item.spanX * cellWidthDp).roundToInt().coerceAtLeast(1)
                val heightDp = (item.spanY * cellHeightDp).roundToInt().coerceAtLeast(1)
                if (appliedSize[0] == widthDp to heightDp) return
                appliedSize[0] = widthDp to heightDp
                val options = Bundle().apply {
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, widthDp)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, widthDp)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, heightDp)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, heightDp)
                }
                @Suppress("DEPRECATION")
                view.updateAppWidgetSize(options, widthDp, heightDp, widthDp, heightDp)
            }
            key(widgetId) {
                AndroidView(
                    factory = { ctx ->
                        PocoWidgetHost.get(ctx)
                            .createView(ctx, widgetId, info).apply {
                                setAppWidget(widgetId, info)
                                applyWidgetSize(this)
                                requestPocoWidgetUpdate(ctx, widgetId)
                            }
                    },
                    update = { view -> applyWidgetSize(view) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        val stackCount = widgetStackIds(item).size
        if (stackCount > 1) {
            Row(
                Modifier.align(Alignment.BottomCenter)
                    .pointerInput(item.id, item.widgetOptions) {
                        var total = 0f
                        detectVerticalDragGestures(
                            onDragStart = { total = 0f },
                            onVerticalDrag = { change, amount ->
                                total += amount
                                if (total < -40f) { onStackSwipe(1); total = 0f; change.consume() }
                                else if (total > 40f) { onStackSwipe(-1); total = 0f; change.consume() }
                            },
                        )
                    }
                    .padding(horizontal = 24.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                repeat(stackCount) {
                    Box(Modifier.size(5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.85f)))
                }
            }
        }
    }
}

@Composable
private fun PocoPageIndicator(pageCount: Int, current: Int, defaultPage: Int) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(pageCount) { page ->
            Box(
                Modifier.padding(horizontal = 3.dp)
                    .size(if (page == current) 7.dp else 5.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            page == current -> Color.White
                            page == defaultPage -> Color.White.copy(alpha = 0.72f)
                            else -> Color.White.copy(alpha = 0.38f)
                        },
                    ),
            )
        }
    }
}

@Composable
private fun PocoDock(
    state: PocoLauncherState,
    hiddenItemIds: Set<String> = emptySet(),
    catalog: Map<String, PocoAppState>,
    settings: PocoSettings,
    hebrew: Boolean,
    onOpen: (PocoLauncherItem) -> Unit,
    onLongPress: (PocoLauncherItem, IntOffset) -> Unit,
    onDrawer: () -> Unit,
    onDragToHome: (PocoLauncherItem, Int, Int) -> Unit = { _, _, _ -> },
    onDragDock: (PocoLauncherItem, Int) -> Unit = { _, _ -> },
    onEditStart: () -> Unit = {},
) {
    // Exact dock columns: an icon dropped in the rightmost slot stays
    // rightmost, empty slots included. Only while a dock app is
    // hidden/blocked do the visible ones compact (no hole or sign
    // reveals it); unhiding restores every exact stored column.
    val allDock = state.dockItems()
    val dockHasHidden = allDock.any { it.id in hiddenItemIds }
    val dock = allDock.filter { it.id !in hiddenItemIds }
    val screenWidth = LocalConfiguration.current.screenWidthDp
    val dockSettings = settings.copy(
        iconScale = settings.iconScale * when {
            screenWidth < 340 -> 0.82f
            screenWidth < 400 -> 0.92f
            screenWidth >= 700 -> 1.08f
            else -> 1f
        },
    )
    val dockDensity = LocalDensity.current.density
    val dockSlotPx = (screenWidth.toFloat() / state.grid.dockColumns) * dockDensity
    val dockHomeCellPx = (((LocalConfiguration.current.screenHeightDp - 270)
        .coerceAtLeast(240)).toFloat() / settings.rows) * dockDensity
    Surface(
        color = Color.Black.copy(alpha = settings.dockOpacity),
        shape = RoundedCornerShape(30.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().height(82.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (column in 0 until state.grid.dockColumns) {
                val item = if (dockHasHidden) dock.getOrNull(column)
                    else dock.firstOrNull { it.column == column }
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    if (item == null) {
                        if (column == state.grid.dockColumns / 2 || dock.isEmpty()) {
                            IconButton(onClick = onDrawer) {
                                Icon(Icons.Filled.Apps, null, tint = Color.White, modifier = Modifier.size(30.dp))
                            }
                        }
                    } else {
                        val appState = item.packageName?.let { catalog[it] }
                        var anchor by remember(item.id) { mutableStateOf(IntOffset.Zero) }
                        var dockDragX by remember(item.id) { mutableStateOf(0f) }
                        var dockDragY by remember(item.id) { mutableStateOf(0f) }
                        Box(
                            Modifier.fillMaxSize()
                                .onGloballyPositioned { coordinates ->
                                    val pos = coordinates.positionInWindow()
                                    anchor = IntOffset(pos.x.roundToInt(), pos.y.roundToInt())
                                }
                                .offset { IntOffset(dockDragX.roundToInt(), dockDragY.roundToInt()) }
                                .pointerInput(item.id, item.column, settings.columns, settings.rows, settings.lockLayout) {
                                    if (!settings.lockLayout) detectDragGesturesAfterLongPress(
                                        onDragStart = {
                                            onEditStart()
                                            dockDragX = 0f; dockDragY = 0f
                                        },
                                        onDragEnd = {
                                            // Exact slot under the drop
                                            // point, however far the drag:
                                            // up = that Home row/column,
                                            // sideways = that dock column.
                                            val slotPx = dockSlotPx
                                            val cellPx = dockHomeCellPx
                                            when {
                                                dockDragY < -cellPx * 0.6f -> {
                                                    // Base on the DISPLAY slot
                                                    // (loop column), not the
                                                    // stored column: with a
                                                    // hidden dock app they differ.
                                                    val targetColumn = (((column +
                                                        dockDragX / slotPx) *
                                                        settings.columns /
                                                        state.grid.dockColumns).roundToInt())
                                                        .coerceIn(0, settings.columns - 1)
                                                    val rowsUp = ((-dockDragY) / cellPx)
                                                        .roundToInt().coerceAtLeast(1)
                                                    val targetRow = (settings.rows - rowsUp)
                                                        .coerceIn(0, settings.rows - 1)
                                                    onDragToHome(item, targetRow, targetColumn)
                                                }
                                                kotlin.math.abs(dockDragX) > slotPx * 0.35f ->
                                                    onDragDock(
                                                        item,
                                                        (column +
                                                            (dockDragX / slotPx).roundToInt())
                                                            .coerceIn(0, state.grid.dockColumns - 1),
                                                    )
                                                else -> onLongPress(item, anchor)
                                            }
                                            dockDragX = 0f; dockDragY = 0f
                                        },
                                        onDragCancel = { dockDragX = 0f; dockDragY = 0f },
                                    ) { change, amount ->
                                        change.consume(); dockDragX += amount.x; dockDragY += amount.y
                                    }
                                }
                                .combinedClickable(
                                    onClick = { onOpen(item) },
                                    onLongClick = null,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            when (item.kind) {
                                PocoItemKind.FOLDER -> PocoFolderIcon(item, catalog, dockSettings.copy(showLabels = false), hebrew)
                                PocoItemKind.WEB -> PocoWebIcon(item, dockSettings.copy(showLabels = false))
                                else -> PocoAppCell(
                                    appState?.app ?: LauncherApp(item.title, item.packageName.orEmpty(), -1),
                                    dockSettings.copy(showLabels = false),
                                    badgePackage = item.packageName,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PocoEditOverlay(
    state: PocoLauncherState,
    currentPage: Int,
    hebrew: Boolean,
    onClose: () -> Unit,
    onWidgets: () -> Unit,
    onWallpapers: () -> Unit,
    onSettings: () -> Unit,
    onAddPage: () -> Unit,
    onDeletePage: (Int) -> Unit,
    onDefaultPage: (Int) -> Unit,
    onSelectPage: (Int) -> Unit,
    onArrange: () -> Unit,
    onMovePage: (Int, Int) -> Unit,
) {
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val small = configuration.screenWidthDp < 400 || configuration.screenHeightDp < 640
    val cardWidth = if (small) 46.dp else 56.dp
    val cardHeight = if (small) 54.dp else 64.dp
    // One floating, draggable edit panel instead of a full-width top
    // bar plus a full-width bottom strip sitting on the icons and
    // dock: drag it by its grip to wherever it does not block the
    // icon being moved. No X; Done is the check action.
    var offsetX by remember { mutableStateOf(0f) }
    // Starts over the clock/date header, never on the first icon row;
    // drag by the grip to anywhere it does not block the target icon.
    var offsetY by remember { mutableStateOf(with(density) { (-104).dp.toPx() }) }
    val maxOffsetX = with(density) { (configuration.screenWidthDp / 2).dp.toPx() }
    val minOffsetY = with(density) { (-118).dp.toPx() }
    val maxOffsetY = with(density) { (configuration.screenHeightDp - 220).coerceAtLeast(120).dp.toPx() }
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.align(Alignment.TopCenter)
                .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Grip: the drag handle for the whole panel.
            Box(
                Modifier.width(72.dp).height(22.dp)
                    .pointerInput(Unit) {
                        detectDragGestures { change, amount ->
                            change.consume()
                            offsetX = (offsetX + amount.x).coerceIn(-maxOffsetX, maxOffsetX)
                            offsetY = (offsetY + amount.y).coerceIn(minOffsetY, maxOffsetY)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.width(44.dp).height(5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color.White.copy(alpha = 0.75f)),
                )
            }
            Row(
                Modifier.widthIn(max = 520.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PocoEditAction(Icons.Filled.Wallpaper, if (hebrew) "רקעים" else "Wallpapers", onWallpapers, Modifier.weight(1f))
                PocoEditAction(Icons.Filled.Widgets, if (hebrew) "ווידג׳טים" else "Widgets", onWidgets, Modifier.weight(1f))
                PocoEditAction(Icons.Filled.Apps, if (hebrew) "סדר" else "Arrange", onArrange, Modifier.weight(1f))
                PocoEditAction(Icons.Filled.Settings, if (hebrew) "הגדרות" else "Settings", onSettings, Modifier.weight(1f))
                PocoEditAction(Icons.Filled.Check, if (hebrew) "סיום" else "Done", onClose, Modifier.weight(1f))
            }
            Row(
                Modifier.widthIn(max = 520.dp).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(state.pageCount) { page ->
                  key(page) {
                    var pageDragX by remember(page) { mutableStateOf(0f) }
                    Card(
                        modifier = Modifier.width(cardWidth).height(cardHeight)
                            .offset { IntOffset(pageDragX.roundToInt(), 0) }
                            .pointerInput(page) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { pageDragX = 0f },
                                    onDragEnd = {
                                        when {
                                            pageDragX > 70f -> onMovePage(page, 1)
                                            pageDragX < -70f -> onMovePage(page, -1)
                                        }
                                        pageDragX = 0f
                                    },
                                    onDragCancel = { pageDragX = 0f },
                                ) { change, amount ->
                                    change.consume(); pageDragX += amount.x
                                }
                            }
                            .clickable { onSelectPage(page) },
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (page == currentPage) Color.White.copy(alpha = 0.38f)
                            else Color.White.copy(alpha = 0.18f),
                        ),
                    ) {
                        Column(
                            Modifier.fillMaxSize().padding(4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                "${page + 1}" + if (page == state.defaultPage) " ★" else "",
                                color = Color.White, fontWeight = FontWeight.Bold,
                                fontSize = 13.sp, maxLines = 1, softWrap = false,
                            )
                            Spacer(Modifier.weight(1f))
                            Row {
                                IconButton(onClick = { onDefaultPage(page) }, modifier = Modifier.size(26.dp)) {
                                    Icon(Icons.Filled.Home, null, tint = Color.White, modifier = Modifier.size(15.dp))
                                }
                                if (state.pageCount > 1) {
                                    IconButton(onClick = { onDeletePage(page) }, modifier = Modifier.size(26.dp)) {
                                        Icon(Icons.Filled.Delete, null, tint = Color.White, modifier = Modifier.size(15.dp))
                                    }
                                }
                            }
                        }
                    }
                  }
                }
                Card(
                    modifier = Modifier.width(cardWidth).height(cardHeight).clickable { onAddPage() },
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.18f)),
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Filled.Add, null, tint = Color.White, modifier = Modifier.size(20.dp))
                            Text(
                                if (hebrew) "עמוד" else "Page", color = Color.White,
                                fontSize = 11.sp, maxLines = 1, softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PocoEditAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.clip(RoundedCornerShape(16.dp)).clickable { onClick() }
            .padding(horizontal = 2.dp, vertical = 5.dp),
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(21.dp))
        Text(
            label, color = Color.White, fontSize = 11.sp,
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

private fun pocoIndexLetter(label: String): Char? {
    val first = label.trim().firstOrNull { it.isLetterOrDigit() } ?: return null
    return when (first) {
        'ך' -> 'כ'; 'ם' -> 'מ'; 'ן' -> 'נ'; 'ף' -> 'פ'; 'ץ' -> 'צ'
        else -> first.uppercaseChar()
    }
}

private fun pocoLetterOrder(letter: Char): Int {
    val hebrew = "אבגדהוזחטיכלמנסעפצקרשת"
    val h = hebrew.indexOf(letter)
    if (h >= 0) return h
    if (letter in 'A'..'Z') return 100 + (letter - 'A')
    if (letter.isDigit()) return 200 + (letter - '0')
    return 300 + letter.code
}

@Composable
private fun Modifier.swipeDownToClose(onClose: () -> Unit): Modifier {
    var offsetY by remember { mutableStateOf(0f) }
    // Physical offset: content follows the finger in both languages.
    return this.absoluteOffset { IntOffset(0, offsetY.roundToInt()) }
        .pointerInput(onClose) {
            detectVerticalDragGestures(
                onDragEnd = { if (offsetY > 160f) onClose(); offsetY = 0f },
                onDragCancel = { offsetY = 0f },
            ) { change, amount ->
                if (amount > 0 || offsetY > 0) {
                    offsetY = (offsetY + amount).coerceAtLeast(0f)
                    change.consume()
                }
            }
        }
}


@Composable
private fun PocoDrawer(
    preferences: SharedPreferences,
    catalog: List<PocoAppState>,
    settings: PocoSettings,
    hebrew: Boolean,
    readOnly: Boolean = false,
    onClose: () -> Unit,
    onOpen: (LauncherApp) -> Unit,
    onLongPress: (PocoAppState, IntOffset) -> Unit,
    onSettings: () -> Unit,
    onDragAdd: (LauncherApp, PocoSurface, Int, Int) -> Unit = { _, _, _, _ -> },
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    val drawerDark = when (settings.drawerBackground) {
        1 -> false
        2 -> true
        else -> isSystemInDarkTheme()
    }
    val base = catalog.filter { state -> !state.blocked }
    val filtered = base.filter { state ->
        query.isBlank() || state.app.label.contains(query, true) ||
            state.app.packageName.contains(query, true)
    }.sortedWith(compareBy({ pocoLetterOrder(pocoIndexLetter(it.app.label) ?: '#') },
        { it.app.label.lowercase() }))
    val letters = filtered.mapNotNull { pocoIndexLetter(it.app.label) }
        .distinct().sortedBy { pocoLetterOrder(it) }
    val drawerGridState = rememberLazyGridState()
    val drawerDensity = LocalDensity.current.density
    val drawerConfiguration = LocalConfiguration.current
    val drawerScope = rememberCoroutineScope()

    val pullOffset = remember { Animatable(0f) }
    val pullScope = rememberCoroutineScope()
    val pullConnection = remember(drawerGridState) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val atTop = drawerGridState.firstVisibleItemIndex == 0 &&
                    drawerGridState.firstVisibleItemScrollOffset == 0
                if (available.y > 0 && atTop) {
                    pullScope.launch { pullOffset.snapTo(pullOffset.value + available.y) }
                    return Offset(0f, available.y)
                }
                if (available.y < 0 && pullOffset.value > 0) {
                    val consumed = maxOf(available.y, -pullOffset.value)
                    pullScope.launch { pullOffset.snapTo(pullOffset.value + consumed) }
                    return Offset(0f, consumed)
                }
                return Offset.Zero
            }
            override suspend fun onPreFling(available: androidx.compose.ui.unit.Velocity): androidx.compose.ui.unit.Velocity {
                if (pullOffset.value > 0) {
                    if (pullOffset.value > 180f || available.y > 1200f) onClose()
                    else pullOffset.animateTo(0f)
                    return available
                }
                return androidx.compose.ui.unit.Velocity.Zero
            }
        }
    }
    val wallpaperAccent = remember(settings.wallpaperPalette) {
        if (!settings.wallpaperPalette) null else runCatching {
            val wm = android.app.WallpaperManager.getInstance(context)
            wm.getWallpaperColors(android.app.WallpaperManager.FLAG_SYSTEM)
                ?.primaryColor?.toArgb()?.let { Color(it) }
        }.getOrNull()
    }
    val drawerBase = if (drawerDark) Color(0xFF0B1020) else Color(0xFFF6F7FB)
    Surface(
        color = (wallpaperAccent?.let { accent ->
            // POCO-like: neutral blurred drawer, wallpaper color only as
            // a faint tint, never a full red/green wash.
            val mix = 0.14f
            Color(
                red = drawerBase.red + (accent.red - drawerBase.red) * mix,
                green = drawerBase.green + (accent.green - drawerBase.green) * mix,
                blue = drawerBase.blue + (accent.blue - drawerBase.blue) * mix,
            )
        } ?: drawerBase).copy(alpha = settings.drawerTransparency),
        modifier = Modifier.fillMaxSize()
            .absoluteOffset { IntOffset(0, pullOffset.value.roundToInt()) }
            .nestedScroll(pullConnection),
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.swipeDownToClose(onClose)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f), // drawer opens without keyboard; tap field to type
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    placeholder = {
                        Text(if (hebrew) "חיפוש אפליקציות" else "Search apps")
                    },
                    shape = RoundedCornerShape(28.dp),
                )
                IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, null) }
                IconButton(onClick = onClose) { Icon(Icons.Filled.Check, null) }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = true, onClick = {}, label = { Text(if (hebrew) "הכול" else "All") })
            }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(
                        if (settings.drawerColumns > 0) settings.drawerColumns else {
                            val width = LocalConfiguration.current.screenWidthDp
                            when {
                                width < 340 -> 3
                                width < 430 -> 4
                                width < 640 -> 5
                                else -> 6
                            }
                        },
                    ),
                    state = drawerGridState,
                    userScrollEnabled = true,
                    modifier = Modifier.fillMaxSize().padding(end = if (settings.alphabetIndex) 24.dp else 0.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(filtered, key = { it.app.packageName }) { state ->
                        var anchor by remember(state.app.packageName) { mutableStateOf(IntOffset.Zero) }
                        var drawerDragX by remember(state.app.packageName) { mutableStateOf(0f) }
                        var drawerDragY by remember(state.app.packageName) { mutableStateOf(0f) }
                        var drawerStartX by remember(state.app.packageName) { mutableStateOf(0f) }
                        var drawerStartY by remember(state.app.packageName) { mutableStateOf(0f) }
                        Box(
                            Modifier.fillMaxWidth().height(118.dp)
                                .onGloballyPositioned { coordinates ->
                                    val pos = coordinates.positionInWindow()
                                    anchor = IntOffset(pos.x.roundToInt(), pos.y.roundToInt())
                                }
                                // Physical, never RTL-mirrored: the drawer
                                // sits outside the Home LTR wrapper, and
                                // the RTL-aware offset moved the icon
                                // opposite the finger in Hebrew.
                                .absoluteOffset {
                                    val (x, y) = pocoPhysicalDragOffsetPx(drawerDragX, drawerDragY)
                                    IntOffset(x, y)
                                }
                                .pointerInput(state.app.packageName, readOnly) {
                                    if (!readOnly) detectDragGesturesAfterLongPress(
                                        onDragStart = { offset ->
                                            drawerDragX = 0f; drawerDragY = 0f
                                            drawerStartX = offset.x; drawerStartY = offset.y
                                        },
                                        onDragEnd = {
                                            val density = drawerDensity
                                            val movedDp = kotlin.math.hypot(
                                                drawerDragX / density, drawerDragY / density,
                                            )
                                            if (movedDp < 48f) {
                                                onLongPress(state, anchor)
                                            } else {
                                                // Exact drop slot from the
                                                // finger's end point: bottom
                                                // strip = dock column, above
                                                // it = Home row/column on the
                                                // current page.
                                                val endXDp = (anchor.x + drawerStartX + drawerDragX) / density
                                                val endYDp = (anchor.y + drawerStartY + drawerDragY) / density
                                                val widthDp = drawerConfiguration.screenWidthDp.toFloat()
                                                val heightDp = drawerConfiguration.screenHeightDp.toFloat()
                                                if (endYDp > heightDp - 130f) {
                                                    val column = (endXDp / (widthDp / settings.dockColumns))
                                                        .toInt().coerceIn(0, settings.dockColumns - 1)
                                                    onDragAdd(state.app, PocoSurface.DOCK, 0, column)
                                                } else {
                                                    val column = (endXDp / (widthDp / settings.columns))
                                                        .toInt().coerceIn(0, settings.columns - 1)
                                                    val homeTop = 120f
                                                    val homeHeight = (heightDp - 270f).coerceAtLeast(240f)
                                                    val row = ((endYDp - homeTop) / (homeHeight / settings.rows))
                                                        .toInt().coerceIn(0, settings.rows - 1)
                                                    onDragAdd(state.app, PocoSurface.HOME, row, column)
                                                }
                                            }
                                            drawerDragX = 0f; drawerDragY = 0f
                                        },
                                        onDragCancel = { drawerDragX = 0f; drawerDragY = 0f },
                                    ) { change, amount ->
                                        change.consume(); drawerDragX += amount.x; drawerDragY += amount.y
                                    }
                                }
                                .combinedClickable(
                                    onClick = { onOpen(state.app) },
                                    onLongClick = null,
                                ),
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                PocoAppIcon(
                                    state.app,
                                    Modifier.size((52f * settings.iconScale).dp),
                                    settings.iconPack,
                                    settings.cornerRadius,
                                    settings.iconBackground,
                                    settings.iconStyle,
                                )
                                if (settings.showLabels && settings.labelMode == 0) {
                                Spacer(Modifier.height(5.dp))
                                Text(
                                    state.app.label,
                                    color = if (drawerDark) Color.White else Color.Black,
                                    fontSize = (11.5f * settings.textScale).sp, maxLines = 2,
                                    lineHeight = (14f * settings.textScale).sp,
                                    textAlign = TextAlign.Center,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                                )
                                }
                            }
                        }
                    }
                }
                if (settings.alphabetIndex && letters.isNotEmpty()) {
                    Column(
                        Modifier.align(Alignment.CenterEnd).fillMaxHeight()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.Black.copy(alpha = 0.18f))
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 6.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        letters.forEach { letter ->
                            Text(
                                letter.toString(),
                                fontSize = 10.sp,
                                color = if (drawerDark) Color.White.copy(alpha = 0.75f)
                                else Color.Black.copy(alpha = 0.65f),
                                modifier = Modifier.clickable {
                                    val index = filtered.indexOfFirst {
                                        pocoIndexLetter(it.app.label) == letter
                                    }
                                    if (index >= 0) {
                                        drawerScope.launch {
                                            drawerGridState.animateScrollToItem(index)
                                        }
                                    }
                                }.padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
            }
            if (filtered.isEmpty()) {
                Text(
                    if (hebrew) "לא נמצאו אפליקציות" else "No apps found",
                    modifier = Modifier.fillMaxWidth().padding(18.dp),
                    textAlign = TextAlign.Center,
                    color = if (drawerDark) Color.White else Color.Black,
                )
            }
        }
    }
}

@Composable
private fun PocoVault(
    preferences: SharedPreferences,
    catalog: List<PocoAppState>,
    hebrew: Boolean,
    onClose: () -> Unit,
    onOpen: (String) -> Unit,
    onSearch: () -> Unit,
) {
    Dialog(onDismissRequest = onClose) {
        Surface(shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp).swipeDownToClose(onClose)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (hebrew) "כספת האפליקציות של מנעול" else "Manul App Vault",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            if (hebrew) "חיפוש וכלי מנעול במקום אחד"
                            else "Search and Manul tools in one place",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Check, null) }
                }
                Button(onClick = onSearch, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Search, null); Spacer(Modifier.width(8.dp))
                    Text(if (hebrew) "חיפוש בכל הטלפון" else "Search the whole phone")
                }
                val vaultContext = LocalContext.current
                val tools = listOf(
                    (if (hebrew) "הגדרות הטלפון" else "Phone settings") to
                        mainSettingsIntent(vaultContext),
                    (if (hebrew) "Wi-Fi" else "Wi-Fi") to
                        Intent(Settings.ACTION_WIFI_SETTINGS),
                    (if (hebrew) "Bluetooth" else "Bluetooth") to
                        Intent(Settings.ACTION_BLUETOOTH_SETTINGS),
                    (if (hebrew) "סוללה" else "Battery") to
                        Intent(Intent.ACTION_POWER_USAGE_SUMMARY),
                    (if (hebrew) "לוח שנה" else "Calendar") to
                        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR),
                    (if (hebrew) "מצלמה" else "Camera") to
                        Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    tools.forEach { (label, intent) ->
                        OutlinedButton(onClick = {
                            runCatching {
                                vaultContext.startActivity(
                                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                            onClose()
                        }) { Text(label) }
                    }
                }
                Text(
                    if (hebrew) "Google Discover ושירותי Xiaomi דורשים שירות חיצוני ולא מופעלים כאן."
                    else "Google Discover and Xiaomi services need an external service and are not enabled here.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
                )
            }
        }
    }
}

@Composable
private fun PocoGlobalSearch(
    autoKeyboard: Boolean = false,
    catalog: List<PocoAppState>,
    hebrew: Boolean,
    onClose: () -> Unit,
    onOpen: (String) -> Unit,
    onWeb: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val results = catalog.filter { state ->
        if (query.isBlank() || state.blocked || state.app.hidden) false
        else {
            val initials = state.app.label.split(' ', '-', '_')
                .mapNotNull { it.firstOrNull() }.joinToString("")
            state.app.label.contains(query, true) ||
                state.app.packageName.contains(query, true) ||
                initials.contains(query.replace(" ", ""), true)
        }
    }.take(30)
    val searchCtx = LocalContext.current
    val contacts = remember(query) {
        if (query.length < 2) emptyList()
        else if (searchCtx.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) emptyList()
        else runCatching {
            val uri = android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI
            val found = mutableListOf<Pair<String, String>>()
            searchCtx.contentResolver.query(
                uri,
                arrayOf(
                    android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER,
                ),
                android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME +
                    " LIKE ?",
                arrayOf("%$query%"),
                null,
            )?.use { cursor ->
                while (cursor.moveToNext() && found.size < 8) {
                    found += (cursor.getString(0).orEmpty() to cursor.getString(1).orEmpty())
                }
            }
            found
        }.getOrDefault(emptyList())
    }
    Dialog(onDismissRequest = onClose) {
        Surface(shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp).swipeDownToClose(onClose)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (hebrew) "חיפוש גלובלי" else "Global search",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Check, null) }
                }
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth()
                        .then(if (autoKeyboard) Modifier.launcherSearchAutoFocus() else Modifier),
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    placeholder = { Text(if (hebrew) "אפליקציה או חיפוש ברשת" else "App or web search") },
                    shape = RoundedCornerShape(28.dp),
                )
                contacts.forEach { (name, number) ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            runCatching {
                                searchCtx.startActivity(
                                    Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number"))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                            onClose()
                        }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Search, null)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(name)
                            Text(number, fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(results, key = { it.app.packageName }) { state ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onOpen(state.app.packageName) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PocoAppIcon(state.app, Modifier.size(42.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(state.app.label)
                                Text(state.app.packageName, fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                if (query.isNotBlank()) {
                    val searchContext = LocalContext.current
                    listOf(
                        (if (hebrew) "חיפוש בהגדרות הטלפון" else "Search phone settings") to
                            mainSettingsIntent(searchContext),
                        (if (hebrew) "חיפוש אנשי קשר" else "Search contacts") to
                            Intent(Intent.ACTION_SEARCH).setPackage("com.android.contacts")
                                .putExtra("query", query),
                        (if (hebrew) "חיפוש קבצים" else "Search files") to
                            Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"),
                    ).forEach { (label, intent) ->
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    searchContext.startActivity(
                                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("$label: $query") }
                    }
                }
                if (query.isNotBlank()) {
                    OutlinedButton(onClick = { onWeb(query) }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (hebrew) "חפש ברשת: $query" else "Search web: $query")
                    }
                }
            }
        }
    }
}

@Composable
private fun PocoFolderDialog(
    state: PocoLauncherState,
    folder: PocoLauncherItem,
    catalog: Map<String, PocoAppState>,
    settings: PocoSettings,
    hebrew: Boolean,
    onClose: () -> Unit,
    onOpen: (PocoLauncherItem) -> Unit,
    onRename: (String) -> Unit,
    onColor: (Int) -> Unit,
    onRemoveMember: (PocoLauncherItem) -> Unit,
    onAddApps: (List<String>) -> Unit,
    availableApps: List<LauncherApp>,
    readOnly: Boolean = false,
) {
    var name by remember(folder.id) { mutableStateOf(folder.title) }
    var adding by remember { mutableStateOf(false) }
    // Blocked/hidden members are absent entirely (no faded icon, name
    // or empty slot); the grid compacts and their folder records stay
    // untouched for exact return when unhidden in Manul.
    val members = state.folderItems(folder.id).filter { member ->
        member.packageName?.let { catalog[it]?.blocked } == false
    }
    Dialog(onDismissRequest = onClose) {
        // Near-opaque so every icon and name inside is clear over any
        // wallpaper. Swipe-down-to-close lives on the header only: on
        // the whole surface it stole the grid's vertical scroll, so
        // apps below the fold could not be reached or seen.
        Surface(shape = RoundedCornerShape(30.dp), color = if (settings.folderGlass) MaterialTheme.colorScheme.surface.copy(alpha = 0.97f) else MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.swipeDownToClose(onClose),
                ) {
                    if (readOnly) {
                        Text(
                            folder.title.ifBlank { if (hebrew) "תיקייה" else "Folder" },
                            modifier = Modifier.weight(1f),
                            fontWeight = FontWeight.Bold, fontSize = 18.sp,
                        )
                    } else {
                        OutlinedTextField(
                            value = name, onValueChange = { name = it },
                            modifier = Modifier.weight(1f), singleLine = true,
                            label = { Text(if (hebrew) "שם התיקייה" else "Folder name") },
                        )
                        IconButton(onClick = { onRename(name) }) { Icon(Icons.Filled.Edit, null) }
                    }
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Check, null) }
                }
                if (members.isEmpty()) {
                    Text(if (hebrew) "התיקייה ריקה" else "This folder is empty")
                } else {
                    // Every member is in this one grid, large and
                    // labelled, and it scrolls freely to the last app.
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(settings.folderColumns),
                        modifier = Modifier.heightIn(max = 480.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(members, key = { it.id }) { member ->
                            val appState = member.packageName?.let { catalog[it] }
                            val label = appState?.app?.label
                                ?: member.title.ifBlank { member.packageName.orEmpty() }
                            Box(
                                Modifier.height(102.dp)
                                    .combinedClickable(
                                        onClick = { onOpen(member) },
                                        onLongClick = { if (!readOnly) onRemoveMember(member) },
                                    ),
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    PocoAppIcon(
                                        appState?.app ?: LauncherApp(label, member.packageName.orEmpty(), -1),
                                        Modifier.size(56.dp), settings.iconPack, settings.cornerRadius,
                                    )
                                    Spacer(Modifier.height(5.dp))
                                    Text(
                                        label,
                                        fontSize = 12.sp, fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 2, textAlign = TextAlign.Center,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.fillMaxWidth()
                                            .padding(horizontal = 2.dp),
                                    )
                                }
                            }
                        }
                    }
                    if (!readOnly) Text(
                        if (hebrew) {
                            "${members.size} אפליקציות · לחיצה ארוכה מוציאה מהתיקייה"
                        } else {
                            "${members.size} apps · Long press removes from folder"
                        },
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!readOnly) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    pocoFolderColors.forEachIndexed { index, color ->
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(color)
                                .border(
                                    if ((folder.widgetOptions.toIntOrNull() ?: 0) == index) 3.dp else 1.dp,
                                    Color.White.copy(alpha = 0.7f), CircleShape,
                                )
                                .clickable { onColor(index) },
                        )
                    }
                }
                if (!readOnly) Button(onClick = { adding = !adding }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Add, null); Spacer(Modifier.width(8.dp))
                    Text(if (hebrew) "הוסף אפליקציות" else "Add apps")
                }
                if (adding && !readOnly) {
                    // All members, hidden included: offering a hidden
                    // member again would reveal it and do nothing.
                    val existing = state.folderItems(folder.id)
                        .mapNotNull { it.packageName }.toSet()
                    LazyColumn(Modifier.heightIn(max = 280.dp)) {
                        items(availableApps.filter { it.packageName !in existing },
                            key = { it.packageName }) { app ->
                            Row(
                                Modifier.fillMaxWidth().clickable { onAddApps(listOf(app.packageName)) }
                                    .padding(vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PocoAppIcon(app, Modifier.size(40.dp), settings.iconPack, settings.cornerRadius)
                                Spacer(Modifier.width(10.dp)); Text(app.label)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PocoItemMenu(
    anchor: IntOffset,
    item: PocoLauncherItem,
    appState: PocoAppState?,
    hebrew: Boolean,
    onClose: () -> Unit,
    onOpen: () -> Unit,
    onRemoveFromHome: () -> Unit,
    onResize: (Int, Int) -> Unit,
    onMoveToDock: () -> Unit,
    onMoveToHome: () -> Unit,
    onAddToStack: () -> Unit,
    onHideApp: () -> Unit,
    onCreateFolder: () -> Unit = {},
    onShortcut: (ShortcutInfo) -> Unit,
) {
    val context = LocalContext.current
    val shortcuts = remember(item.packageName) {
        val pkg = item.packageName ?: return@remember emptyList()
        runCatching {
            val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
            if (!launcherApps.hasShortcutHostPermission()) emptyList()
            else launcherApps.getShortcuts(
                LauncherApps.ShortcutQuery()
                    .setPackage(pkg)
                    .setQueryFlags(
                        LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                            LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                            LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED,
                    ),
                Process.myUserHandle(),
            ).orEmpty()
        }.getOrDefault(emptyList())
    }
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val menuWidth = minOf(272, configuration.screenWidthDp - 24).coerceAtLeast(200)
    val menuMaxHeight = minOf(430, (configuration.screenHeightDp * 0.62f).toInt()).coerceAtLeast(240)
    val popupOffset = with(density) {
        IntOffset(
            anchor.x.coerceIn(8.dp.roundToPx(), (configuration.screenWidthDp - menuWidth - 8).dp.roundToPx().coerceAtLeast(8.dp.roundToPx())),
            anchor.y.coerceIn(8.dp.roundToPx(), (configuration.screenHeightDp - menuMaxHeight - 8).dp.roundToPx().coerceAtLeast(8.dp.roundToPx())),
        )
    }
    Popup(
        alignment = Alignment.TopStart,
        offset = popupOffset,
        onDismissRequest = onClose,
        properties = PopupProperties(focusable = true),
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            shadowElevation = 18.dp,
            modifier = Modifier.width(menuWidth.dp).heightIn(max = menuMaxHeight.dp),
        ) {
            Column(
                Modifier.padding(14.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (appState != null) PocoAppIcon(appState.app, Modifier.size(48.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            appState?.app?.label ?: item.title.ifBlank {
                                if (hebrew) "פריט במסך הבית" else "Home item"
                            },
                            fontWeight = FontWeight.Bold, fontSize = 18.sp,
                        )
                        item.packageName?.let {
                            Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Check, null) }
                }
                shortcuts.take(4).forEach { shortcut ->
                    PocoMenuRow(
                        shortcut.shortLabel?.toString().orEmpty(),
                        Icons.Filled.Apps,
                    ) { onShortcut(shortcut) }
                }
                if (item.kind != PocoItemKind.WIDGET) {
                    PocoMenuRow(if (hebrew) "פתח" else "Open", Icons.Filled.Apps, onOpen)
                }
                if (item.surface == PocoSurface.DOCK) {
                    PocoMenuRow(if (hebrew) "העבר למסך הבית" else "Move to Home", Icons.Filled.Home, onMoveToHome)
                } else if (item.kind != PocoItemKind.WIDGET) {
                    PocoMenuRow(if (hebrew) "העבר לדוק" else "Move to dock", Icons.Filled.Apps, onMoveToDock)
                }
                if (item.kind == PocoItemKind.WIDGET || item.kind == PocoItemKind.FOLDER) {
                    Text(
                        if (item.kind == PocoItemKind.FOLDER) {
                            if (hebrew) "גודל תיקייה" else "Folder size"
                        } else if (hebrew) "גודל ווידג׳ט" else "Widget size",
                        fontWeight = FontWeight.Bold,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(1 to 1, 2 to 1, 2 to 2, 3 to 2, 4 to 2, 4 to 3, 4 to 4).forEach { (x, y) ->
                            FilterChip(
                                selected = item.spanX == x && item.spanY == y,
                                onClick = { onResize(x, y) },
                                label = { Text("$x×$y") },
                            )
                        }
                    }
                    if (item.kind == PocoItemKind.WIDGET) {
                        PocoMenuRow(
                            if (hebrew) "הוסף ווידג׳ט לערימה" else "Add widget to stack",
                            Icons.Filled.Widgets, onAddToStack,
                        )
                    }
                }
                item.packageName?.let { pkg ->
                    PocoMenuRow(if (hebrew) "מידע על האפליקציה" else "App info", Icons.Filled.Info) {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                .setData(Uri.parse("package:$pkg"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                        onClose()
                    }
                    PocoMenuRow(if (hebrew) "הסר התקנה" else "Uninstall", Icons.Filled.Delete) {
                        context.startActivity(
                            Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                        onClose()
                    }
                }
                if (item.kind == PocoItemKind.APP) {
                    PocoMenuRow(
                        if (hebrew) "צור תיקייה" else "Create folder",
                        Icons.Filled.Folder, onCreateFolder,
                    )
                }
                PocoMenuRow(
                    if (hebrew) "הסר ממסך הבית" else "Remove from Home",
                    Icons.Filled.Delete, onRemoveFromHome,
                )
            }
        }
    }
}

@Composable
private fun PocoMenuRow(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, modifier = Modifier.size(21.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, fontSize = 15.sp)
    }
}

@Composable
private fun PocoDrawerAppMenu(
    anchor: IntOffset,
    appState: PocoAppState,
    hebrew: Boolean,
    onClose: () -> Unit,
    onOpen: () -> Unit,
    onAddHome: () -> Unit,
    onHide: () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val menuWidth = minOf(272, configuration.screenWidthDp - 24).coerceAtLeast(200)
    val menuMaxHeight = minOf(430, (configuration.screenHeightDp * 0.62f).toInt()).coerceAtLeast(240)
    val popupOffset = with(density) {
        IntOffset(
            anchor.x.coerceIn(8.dp.roundToPx(), (configuration.screenWidthDp - menuWidth - 8).dp.roundToPx().coerceAtLeast(8.dp.roundToPx())),
            anchor.y.coerceIn(8.dp.roundToPx(), (configuration.screenHeightDp - menuMaxHeight - 8).dp.roundToPx().coerceAtLeast(8.dp.roundToPx())),
        )
    }
    Popup(
        alignment = Alignment.TopStart,
        offset = popupOffset,
        onDismissRequest = onClose,
        properties = PopupProperties(focusable = true),
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            shadowElevation = 18.dp,
            modifier = Modifier.width(menuWidth.dp).heightIn(max = menuMaxHeight.dp),
        ) {
            Column(
                Modifier.padding(14.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PocoAppIcon(appState.app, Modifier.size(50.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(appState.app.label, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text(appState.app.packageName, fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Check, null) }
                }
                PocoMenuRow(if (hebrew) "פתח" else "Open", Icons.Filled.Apps, onOpen)
                PocoMenuRow(if (hebrew) "הוסף למסך הבית" else "Add to Home", Icons.Filled.Home, onAddHome)
                
                PocoMenuRow(if (hebrew) "מידע על האפליקציה" else "App info", Icons.Filled.Info) {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            .setData(Uri.parse("package:${appState.app.packageName}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                    onClose()
                }
                PocoMenuRow(if (hebrew) "הסר התקנה" else "Uninstall", Icons.Filled.Delete) {
                    context.startActivity(
                        Intent(Intent.ACTION_DELETE, Uri.parse("package:${appState.app.packageName}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                    onClose()
                }
            }
        }
    }
}

@Composable
private fun PocoLauncherSettingsDialog(
    preferences: SharedPreferences,
    settings: PocoSettings,
    state: PocoLauncherState,
    hebrew: Boolean,
    onSettings: (PocoSettings) -> Unit,
    onRestoreState: (PocoLauncherState) -> Unit,
    onManulSettings: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    var homeStatusTick by remember { mutableIntStateOf(0) }
    val currentHomePackage = remember(homeStatusTick) {
        runCatching {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            context.packageManager.resolveActivity(
                intent, PackageManager.MATCH_DEFAULT_ONLY,
            )?.activityInfo?.packageName
        }.getOrNull()
    }
    val isManulHomeDefault = currentHomePackage == "com.manul.home"
    val homeRoleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { ExternalResultPending.active = false; homeStatusTick++ }
    var restoreText by remember { mutableStateOf("") }
    var showRestore by remember { mutableStateOf(false) }
    val iconPacks = remember { availableIconPacks(context) }
    var backupPassword by remember { mutableStateOf("") }
    var adminPassword by remember { mutableStateOf("") }
    var restoreError by remember { mutableStateOf<String?>(null) }
    fun backupKey(salt: ByteArray): javax.crypto.spec.SecretKeySpec {
        val spec = javax.crypto.spec.PBEKeySpec(
            backupPassword.toCharArray(), salt, 120_000, 256,
        )
        val key = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec).encoded
        return javax.crypto.spec.SecretKeySpec(key, "AES")
    }
    fun protectBackup(text: String): String {
        // Real authenticated encryption; password is mandatory (checked
        // by the caller). Old XOR backups are still readable below.
        val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            javax.crypto.Cipher.ENCRYPT_MODE, backupKey(salt),
            javax.crypto.spec.GCMParameterSpec(128, iv),
        )
        val out = cipher.doFinal(text.toByteArray())
        fun b64(bytes: ByteArray) =
            android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        return "MANUL-BACKUP-2:" + b64(salt) + ":" + b64(iv) + ":" + b64(out)
    }
    fun unprotectBackup(text: String?): String? {
        restoreError = null
        val trimmed = text?.trim().orEmpty()
        if (trimmed.isBlank() || trimmed.length > 4_000_000) {
            restoreError = if (hebrew) "הקובץ ריק, פגום או גדול מדי, שום דבר לא שוחזר"
            else "Empty, damaged or oversized file; nothing was restored"
            return null
        }
        if (trimmed.startsWith("MANUL-BACKUP-2:")) {
            if (backupPassword.isBlank()) return null
            return runCatching {
                val parts = trimmed.removePrefix("MANUL-BACKUP-2:").split(":")
                require(parts.size == 3 && parts[0].length <= 64 && parts[1].length <= 64)
                fun unb64(value: String) =
                    android.util.Base64.decode(value, android.util.Base64.NO_WRAP)
                val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(
                    javax.crypto.Cipher.DECRYPT_MODE, backupKey(unb64(parts[0])),
                    javax.crypto.spec.GCMParameterSpec(128, unb64(parts[1])),
                )
                String(cipher.doFinal(unb64(parts[2])))
            }.getOrNull()
        }
        if (trimmed.startsWith("MANUL-BACKUP-1:")) {
            if (backupPassword.isBlank()) return null
            return runCatching {
                val key = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(backupPassword.toByteArray())
                val bytes = android.util.Base64.decode(
                    trimmed.removePrefix("MANUL-BACKUP-1:"), android.util.Base64.NO_WRAP,
                )
                String(ByteArray(bytes.size) { i ->
                    (bytes[i].toInt() xor key[i % key.size].toInt()).toByte()
                })
            }.getOrNull()
        }
        // Legacy plain (unencrypted) backup: accepted only behind a
        // fresh master-password check, like the settings backup.
        // Encrypted backups above are unchanged.
        if (!freshAdminPasswordOk(preferences, adminPassword)) {
            restoreError = if (hebrew) {
                "גיבוי ישן לא מוצפן דורש סיסמת מנהל נכונה, שום דבר לא שוחזר"
            } else {
                "An old unencrypted backup needs the correct master password; nothing was restored"
            }
            return null
        }
        return trimmed
    }
    fun backupKeyAllowed(key: String): Boolean {
        val lower = key.lowercase()
        if (listOf("password", "token", "secret", "hash", "pin", "credential", "key")
            .any { it in lower }
        ) return false
        // Never restore live mode/ownership state from a file: an
        // old or crafted backup must not turn kiosk/launcher modes
        // on or off, or rewrite the original-Home/lock-task records.
        if (key in setOf(
                "stage9_single_kiosk_active", "stage9_multi_kiosk_active",
                "stage9_console_enabled", "stage9_regular_launcher_active",
                "stage9_pending_home_mode", "stage9_pending_home_launched",
                "stage9_pending_home_snapshot", "stage9_lock_task_owned_packages",
                "stage9_manual_mode_stack", "stage9_home_exit_override",
                "stage9_home_exit_override_mode",
            ) || key.startsWith("stage9_profile_")
        ) return false
        return key.startsWith("poco_") || key.startsWith("stage9_") ||
            key.startsWith("stage10_")
    }
    fun fullBackupText(): String {
        // Whole Manul backup: layout + every Manul/Home setting that can
        // really be restored (time management, location, blocks, phone
        // settings stored by Manul). System settings Android does not
        // let an app restore are not faked.
        val lines = preferences.all.entries.filter { backupKeyAllowed(it.key) }.mapNotNull { (key, value) ->
            when (value) {
                is String -> "$key|S|${value.replace("\n", "\\n")}"
                is Boolean -> "$key|B|$value"
                is Int -> "$key|I|$value"
                is Long -> "$key|L|$value"
                is Float -> "$key|F|$value"
                is Set<*> -> "$key|T|${value.joinToString(",")}"
                else -> null
            }
        }
        return PocoLauncherModel.encode(state) + "\n---MANUL-PREFS---\n" + lines.joinToString("\n")
    }
    /**
     * Restore and report honestly: full success only when the layout
     * decoded and every preference line applied. A damaged layout
     * aborts everything; skipped/invalid lines make it partial.
     */
    fun restoreFullBackup(text: String?): String {
        if (text == null) {
            return restoreError ?: if (hebrew) {
                "הסיסמה שגויה או הקובץ פגום, שום דבר לא שוחזר"
            } else {
                "Wrong password or damaged file; nothing was restored"
            }
        }
        val layoutPart = text.substringBefore("\n---MANUL-PREFS---")
        val restoredLayout = PocoLauncherModel.decode(layoutPart)
            ?: return if (hebrew) {
                "הסידור בקובץ פגום, שום דבר לא שוחזר"
            } else {
                "The layout in the file is damaged; nothing was restored"
            }
        val prefsPart = text.substringAfter("---MANUL-PREFS---\n", "")
        var applied = 0
        var skipped = 0
        if (prefsPart.isNotBlank()) {
            val lines = prefsPart.lines().filter { it.isNotBlank() }
            if (lines.size > 2_000) {
                return if (hebrew) "הקובץ גדול מדי, שום דבר לא שוחזר"
                else "The file is too large; nothing was restored"
            }
            val editor = preferences.edit()
            lines.forEach { line ->
                val parts = line.split("|", limit = 3)
                if (parts.size != 3 || !backupKeyAllowed(parts[0]) ||
                    parts[0].length > 200 || parts[2].length > 2_100_000
                ) {
                    skipped++
                    return@forEach
                }
                val (key, type, value) = parts
                val ok = when (type) {
                    "S" -> { editor.putString(key, value.replace("\\n", "\n")); true }
                    "B" -> when (value) {
                        "true" -> { editor.putBoolean(key, true); true }
                        "false" -> { editor.putBoolean(key, false); true }
                        else -> false
                    }
                    "I" -> value.toIntOrNull()?.let { editor.putInt(key, it); true } ?: false
                    "L" -> value.toLongOrNull()?.let { editor.putLong(key, it); true } ?: false
                    "F" -> value.toFloatOrNull()?.let { editor.putFloat(key, it); true } ?: false
                    "T" -> {
                        val entries = value.split(",").filter { it.isNotBlank() }
                        if (entries.size <= 2_000 && entries.all { it.length <= 500 }) {
                            editor.putStringSet(key, entries.toSet()); true
                        } else false
                    }
                    else -> false
                }
                if (ok) applied++ else skipped++
            }
            if (!editor.commit()) {
                return if (hebrew) {
                    "שמירת ההגדרות נכשלה, הסידור לא שוחזר"
                } else {
                    "Saving the settings failed; the layout was not restored"
                }
            }
        }
        onRestoreState(restoredLayout)
        return when {
            skipped == 0 -> if (hebrew) "הגיבוי שוחזר" else "Backup restored"
            else -> if (hebrew) {
                "הגיבוי שוחזר חלקית: הסידור ו-$applied הגדרות שוחזרו, $skipped דולגו"
            } else {
                "Backup partially restored: layout and $applied settings restored, $skipped skipped"
            }
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        ExternalResultPending.active = false
        if (uri != null) {
            if (backupPassword.length < 4) {
                Toast.makeText(
                    context,
                    if (hebrew) "גיבוי חייב סיסמה של 4 תווים לפחות"
                    else "Backup needs a password of at least 4 characters",
                    Toast.LENGTH_LONG,
                ).show()
            } else {
                val ok = runCatching {
                    context.contentResolver.openOutputStream(uri)?.use {
                        it.write(protectBackup(fullBackupText()).toByteArray())
                    }
                }.isSuccess
                Toast.makeText(
                    context,
                    if (ok) {
                        if (hebrew) "הגיבוי המוגן נשמר" else "Protected backup saved"
                    } else if (hebrew) "שמירת הגיבוי נכשלה" else "Backup failed",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        ExternalResultPending.active = false
        if (uri != null) {
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val reader = stream.bufferedReader()
                    val out = StringBuilder()
                    val buffer = CharArray(8_192)
                    while (true) {
                        val read = reader.read(buffer)
                        if (read < 0) break
                        require(out.length + read <= 4_000_000) { "Backup too large" }
                        out.append(buffer, 0, read)
                    }
                    out.toString()
                }
            }.getOrNull()
            Toast.makeText(
                context,
                restoreFullBackup(unprotectBackup(text)),
                Toast.LENGTH_LONG,
            ).show()
        }
    }
    Dialog(onDismissRequest = onClose) {
        Surface(shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp).swipeDownToClose(onClose)) {
            Column(
                Modifier.padding(20.dp).heightIn(max = 720.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (hebrew) "הגדרות מסך הבית" else "Home screen settings",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Check, null) }
                }
                Text(if (hebrew) "מחוות" else "Gestures", fontWeight = FontWeight.Bold)
                Text(
                    if (hebrew) "החלקה למעלה: מגירה · החלקה למטה: התראות · צביטה או לחיצה ארוכה על מקום ריק: עריכה · לחיצה כפולה: נעילה · גרירה ארוכה מהקצה: תפריט צף צד"
                    else "Swipe up: drawer · down: notifications · pinch or long-press empty area: edit · double tap: lock · long edge drag: side menu",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(if (hebrew) "שפה" else "Language", fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = settings.language == 0,
                        onClick = { onSettings(settings.copy(language = 0)) },
                        label = { Text("עברית") })
                    FilterChip(selected = settings.language == 1,
                        onClick = { onSettings(settings.copy(language = 1)) },
                        label = { Text("English") })
                }
                Text(if (hebrew) "פריסת מסך הבית" else "Home layout", fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(4 to 6, 5 to 6, 4 to 5, 5 to 7, 6 to 7).forEach { (cols, rows) ->
                        FilterChip(
                            selected = settings.columns == cols && settings.rows == rows,
                            onClick = { onSettings(settings.copy(columns = cols, rows = rows)) },
                            label = { Text("$cols×$rows") },
                        )
                    }
                }
                Text(
                    if (hebrew) "גודל אייקונים: ${(settings.iconScale * 100).roundToInt()}%"
                    else "Icon size: ${(settings.iconScale * 100).roundToInt()}%",
                )
                Slider(
                    value = settings.iconScale,
                    onValueChange = { onSettings(settings.copy(iconScale = it)) },
                    valueRange = 0.75f..1.3f,
                )
                PocoSettingSwitch(
                    if (hebrew) "התאמה אוטומטית לגודל המסך" else "Auto-fit to screen size",
                    settings.autoGrid,
                ) { onSettings(settings.copy(autoGrid = it)) }
                Text(
                    if (hebrew) "גודל טקסט: ${(settings.textScale * 100).roundToInt()}%"
                    else "Text size: ${(settings.textScale * 100).roundToInt()}%",
                )
                Slider(
                    value = settings.textScale,
                    onValueChange = { onSettings(settings.copy(textScale = it)) },
                    valueRange = 0.8f..1.3f,
                )
                Text(
                    if (hebrew) "מרווחים: ${(settings.spacingScale * 100).roundToInt()}%"
                    else "Spacing: ${(settings.spacingScale * 100).roundToInt()}%",
                )
                Slider(
                    value = settings.spacingScale,
                    onValueChange = { onSettings(settings.copy(spacingScale = it)) },
                    valueRange = 0.7f..1.4f,
                )
                Text(
                    if (hebrew) "עיגול פינות: ${settings.cornerRadius}"
                    else "Corner radius: ${settings.cornerRadius}",
                )
                Slider(
                    value = settings.cornerRadius.toFloat(),
                    onValueChange = { onSettings(settings.copy(cornerRadius = it.roundToInt())) },
                    valueRange = 8f..36f,
                )
                Text(
                    if (hebrew) "שקיפות דוק: ${(settings.dockOpacity * 100).roundToInt()}%"
                    else "Dock opacity: ${(settings.dockOpacity * 100).roundToInt()}%",
                )
                Slider(
                    value = settings.dockOpacity,
                    onValueChange = { onSettings(settings.copy(dockOpacity = it)) },
                    valueRange = 0f..0.7f,
                )
                PocoSettingSwitch(if (hebrew) "אנימציות" else "Animations",
                    settings.animations) { onSettings(settings.copy(animations = it)) }
                Text(
                    if (hebrew) "מהירות אנימציה: ${(settings.animationSpeed * 100).roundToInt()}%"
                    else "Animation speed: ${(settings.animationSpeed * 100).roundToInt()}%",
                )
                Slider(
                    value = settings.animationSpeed,
                    onValueChange = { onSettings(settings.copy(animationSpeed = it)) },
                    valueRange = 0.5f..2f,
                )
                Text(if (hebrew) "מקומות בדוק" else "Dock slots", fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(4, 5, 6).forEach { columns ->
                        FilterChip(
                            selected = settings.dockColumns == columns,
                            onClick = { onSettings(settings.copy(dockColumns = columns)) },
                            label = { Text(columns.toString()) },
                        )
                    }
                }
                Text(if (hebrew) "עמודות במגירה" else "Drawer columns", fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0, 3, 4, 5, 6).forEach { columns ->
                        FilterChip(
                            selected = settings.drawerColumns == columns,
                            onClick = { onSettings(settings.copy(drawerColumns = columns)) },
                            label = {
                                Text(
                                    if (columns == 0) {
                                        if (hebrew) "אוטומטי" else "Auto"
                                    } else columns.toString(),
                                )
                            },
                        )
                    }
                }
                Text(if (hebrew) "עמודות בתיקייה" else "Folder columns", fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(3, 4, 5).forEach { columns ->
                        FilterChip(
                            selected = settings.folderColumns == columns,
                            onClick = { onSettings(settings.copy(folderColumns = columns)) },
                            label = { Text(columns.toString()) },
                        )
                    }
                }
                PocoSettingSwitch(if (hebrew) "הצג שמות אפליקציות" else "Show app names",
                    settings.showLabels) { onSettings(settings.copy(showLabels = it)) }
                PocoSettingSwitch(if (hebrew) "תגי התראות" else "Notification badges",
                    settings.showBadges) { onSettings(settings.copy(showBadges = it)) }
                val badgeContext = LocalContext.current
                OutlinedButton(
                    onClick = {
                        runCatching {
                            badgeContext.startActivity(
                                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (hebrew) "אישור גישה להתראות לתגים חיים"
                        else "Allow notification access for live badges",
                    )
                }
                PocoSettingSwitch(if (hebrew) "נעילת פריסת מסך הבית" else "Lock Home layout",
                    settings.lockLayout) { onSettings(settings.copy(lockLayout = it)) }
                PocoSettingSwitch(
                    if (hebrew) "מלא חורים אחרי הסרה" else "Fill gaps after removal",
                    settings.fillGaps,
                ) { onSettings(settings.copy(fillGaps = it)) }
                Text(
                    if (hebrew) "חסימה תמיד משאירה חור באותו מקום, גם כשהאפשרות דלוקה."
                    else "Blocking always leaves the exact empty slot, even when this is on.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(if (hebrew) "מגירת אפליקציות" else "App drawer", fontWeight = FontWeight.Bold)
                PocoSettingSwitch(if (hebrew) "רקע כהה למגירה" else "Dark drawer",
                    settings.drawerDark) { onSettings(settings.copy(drawerDark = it)) }
                PocoSettingSwitch(if (hebrew) "אינדקס אותיות" else "Alphabet index",
                    settings.alphabetIndex) { onSettings(settings.copy(alphabetIndex = it)) }
                PocoSettingSwitch(if (hebrew) "כספת אפליקציות" else "App Vault", settings.vaultEnabled) {
                    onSettings(settings.copy(vaultEnabled = it))
                }
                PocoSettingSwitch(
                    if (hebrew) "שורת חיפוש במסך הבית" else "Home screen search bar",
                    settings.searchBar,
                ) { onSettings(settings.copy(searchBar = it)) }
                Text(
                    if (hebrew) "שקיפות רקע מגירה: ${(settings.drawerTransparency * 100).roundToInt()}%"
                    else "Drawer background transparency: ${(settings.drawerTransparency * 100).roundToInt()}%",
                )
                Slider(
                    value = settings.drawerTransparency,
                    onValueChange = { onSettings(settings.copy(drawerTransparency = it)) },
                    valueRange = 0f..1f,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0, 25, 50, 75, 100).forEach { percent ->
                        FilterChip(
                            selected = (settings.drawerTransparency * 100).roundToInt() == percent,
                            onClick = { onSettings(settings.copy(drawerTransparency = percent / 100f)) },
                            label = { Text("$percent%") },
                        )
                    }
                }
                PocoSettingSwitch(
                    if (hebrew) "הסתרת אייקון מסך הבית שלנו" else "Hide Manul Home icon",
                    settings.hideOwnIcon,
                ) { onSettings(settings.copy(hideOwnIcon = it)) }
                Text(
                    if (hebrew) {
                        "האייקון של מסך הבית של מנעול ייעלם מהבית ומהמגירה. " +
                            "לחזרה: לחיצה ארוכה על מקום ריק במסך הבית, הגדרות, וכיבוי המתג."
                    } else {
                        "The Manul Home icon disappears from Home and the drawer. " +
                            "To restore: long-press an empty Home area, Settings, turn this off."
                    },
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(if (hebrew) "מצב מסך בית" else "Home screen mode", fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        0 to if (hebrew) "קלאסי" else "Classic",
                        1 to if (hebrew) "עם מגירה" else "With drawer",
                        2 to if (hebrew) "קל" else "Lite",
                    ).forEach { (mode, label) ->
                        FilterChip(
                            selected = settings.homeMode == mode,
                            onClick = { onSettings(settings.copy(homeMode = mode)) },
                            label = { Text(label) },
                        )
                    }
                }
                PocoSettingSwitch(
                    if (hebrew) "הוספת אפליקציות חדשות למסך הבית" else "Add new apps to Home",
                    settings.addNewAppsToHome,
                ) { onSettings(settings.copy(addNewAppsToHome = it)) }
                Text(if (hebrew) "הסתרת טקסט" else "Hide text", fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        0 to if (hebrew) "מוצג" else "Shown",
                        1 to if (hebrew) "מוסתר" else "Hidden",
                        2 to if (hebrew) "רק וידג׳טים" else "Widgets only",
                    ).forEach { (mode, label) ->
                        FilterChip(
                            selected = settings.labelMode == mode,
                            onClick = {
                                onSettings(settings.copy(labelMode = mode, showLabels = mode == 0))
                            },
                            label = { Text(label) },
                        )
                    }
                }
                Text(if (hebrew) "רקע מגירה" else "Drawer background", fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        0 to if (hebrew) "אוטומטי" else "Auto",
                        1 to if (hebrew) "בהיר" else "Light",
                        2 to if (hebrew) "כהה" else "Dark",
                    ).forEach { (mode, label) ->
                        FilterChip(
                            selected = settings.drawerBackground == mode,
                            onClick = {
                                onSettings(settings.copy(drawerBackground = mode, drawerDark = mode == 2))
                            },
                            label = { Text(label) },
                        )
                    }
                }
                Text(if (hebrew) "סגנון אייקון" else "Icon style", fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        0 to if (hebrew) "מערכת" else "System",
                        1 to if (hebrew) "קלאסי" else "Classic",
                        2 to "Boundless",
                    ).forEach { (mode, label) ->
                        FilterChip(
                            selected = settings.iconStyle == mode,
                            onClick = { onSettings(settings.copy(iconStyle = mode)) },
                            label = { Text(label) },
                        )
                    }
                }
                PocoSettingSwitch(if (hebrew) "צבע מהטפט" else "Wallpaper colors",
                    settings.wallpaperPalette) { onSettings(settings.copy(wallpaperPalette = it)) }
                PocoSettingSwitch(if (hebrew) "אור בלחיצה" else "Press light",
                    settings.pressLight) { onSettings(settings.copy(pressLight = it)) }
                PocoSettingSwitch(if (hebrew) "תיקיות זכוכית" else "Glass folders",
                    settings.folderGlass) { onSettings(settings.copy(folderGlass = it)) }
                Text(if (hebrew) "צבע רקע לאייקונים" else "Icon background color", fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    pocoFolderColors.forEachIndexed { index, color ->
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(color)
                                .border(
                                    if (settings.iconBackground == index) 3.dp else 1.dp,
                                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                                    CircleShape,
                                )
                                .clickable { onSettings(settings.copy(iconBackground = index)) },
                        )
                    }
                }
                Text(if (hebrew) "מחוות" else "Gestures", fontWeight = FontWeight.Bold)
                PocoSettingSwitch(if (hebrew) "החלקה למעלה" else "Swipe up",
                    settings.swipeUpDrawer) { onSettings(settings.copy(swipeUpDrawer = it)) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        if (hebrew) "מגירה" else "Drawer",
                        if (hebrew) "חיפוש" else "Search",
                        if (hebrew) "כספת אפליקציות" else "App Vault",
                    ).forEachIndexed { index, label ->
                        FilterChip(
                            selected = settings.swipeUpAction == index,
                            onClick = { onSettings(settings.copy(swipeUpAction = index)) },
                            label = { Text(label) },
                        )
                    }
                }
                PocoSettingSwitch(if (hebrew) "החלקה למטה להתראות" else "Swipe down for notifications",
                    settings.swipeDownShade) { onSettings(settings.copy(swipeDownShade = it)) }
                PocoSettingSwitch(if (hebrew) "צביטה לעריכת מסך הבית" else "Pinch to edit Home",
                    settings.pinchEdit) { onSettings(settings.copy(pinchEdit = it)) }
                PocoSettingSwitch(if (hebrew) "לחיצה כפולה לנעילה" else "Double tap to lock",
                    settings.doubleTapLock) { onSettings(settings.copy(doubleTapLock = it)) }
                PocoSettingSwitch(
                    if (hebrew) "תפריט צף צד בגרירה ארוכה" else "Floating side menu (long drag)",
                    settings.sideMenu,
                ) { onSettings(settings.copy(sideMenu = it)) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(true to if (hebrew) "צד ימין" else "Right edge",
                        false to if (hebrew) "צד שמאל" else "Left edge").forEach { (right, label) ->
                        FilterChip(
                            selected = settings.sideMenuRight == right,
                            onClick = { onSettings(settings.copy(sideMenuRight = right)) },
                            label = { Text(label) },
                        )
                    }
                }
                Text(
                    if (hebrew) "גרירה ארוכה מהקצה פנימה פותחת את התפריט, וגרירה הצידה חזרה סוגרת אותו. בתפריט: פלוס להוספת אפליקציות, לחיצה ארוכה על אייקון מסירה אותו, ולחיצה על קיצור פותחת את האפליקציה וסוגרת את התפריט."
                    else "Long-drag inward from the edge opens it; drag back out closes it. Plus adds apps; long-press removes; tapping a shortcut opens the app and closes the menu.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(if (hebrew) "מעבר בין עמודים" else "Page transition", fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        if (hebrew) "רגיל" else "Classic",
                        if (hebrew) "זום" else "Zoom",
                        if (hebrew) "קובייה" else "Cube",
                        if (hebrew) "גל" else "Wave",
                    ).forEachIndexed { index, label ->
                        FilterChip(
                            selected = settings.transition == index,
                            onClick = { onSettings(settings.copy(transition = index)) },
                            label = { Text(label) },
                        )
                    }
                }
                Text(if (hebrew) "ערכת נושא" else "Theme", fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        if (hebrew) "רקע" else "Wallpaper",
                        if (hebrew) "בהיר" else "Light",
                        if (hebrew) "כהה" else "Dark",
                    ).forEachIndexed { index, label ->
                        FilterChip(
                            selected = settings.theme == index,
                            onClick = { onSettings(settings.copy(theme = index)) },
                            label = { Text(label) },
                        )
                    }
                }
                Text(if (hebrew) "חבילת אייקונים" else "Icon pack", fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.iconPack.isBlank(),
                        onClick = { onSettings(settings.copy(iconPack = "")) },
                        label = { Text(if (hebrew) "מקורי" else "Original") },
                    )
                    iconPacks.forEach { (pkg, label) ->
                        FilterChip(
                            selected = settings.iconPack == pkg,
                            onClick = { onSettings(settings.copy(iconPack = pkg)) },
                            label = { Text(label) },
                        )
                    }
                }
                if (iconPacks.isEmpty()) {
                    Text(
                        if (hebrew) "לא נמצאה חבילת אייקונים מותקנת" else "No installed icon pack found",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(if (hebrew) "גיבוי מלא של מנעול ומסך הבית" else "Full Manul and Home backup", fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = backupPassword, onValueChange = { backupPassword = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = {
                        Text(
                            if (hebrew) "סיסמת גיבוי (4+ תווים, חובה)"
                            else "Backup password (4+ chars, required)",
                        )
                    },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                )
                OutlinedTextField(
                    value = adminPassword, onValueChange = { adminPassword = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = {
                        Text(
                            if (hebrew) "סיסמת מנהל (רק לשחזור גיבוי ישן לא מוצפן)"
                            else "Master password (only for an old unencrypted backup)",
                        )
                    },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { ExternalResultPending.active = true; exportLauncher.launch("manul-home-layout.json") }) {
                        Text(if (hebrew) "ייצוא" else "Export")
                    }
                    OutlinedButton(onClick = { ExternalResultPending.active = true; importLauncher.launch(arrayOf("application/json", "text/plain")) }) {
                        Text(if (hebrew) "ייבוא" else "Import")
                    }
                    OutlinedButton(onClick = { showRestore = !showRestore }) {
                        Text(if (hebrew) "הדבק" else "Paste")
                    }
                }
                if (showRestore) {
                    OutlinedTextField(
                        value = restoreText,
                        onValueChange = { restoreText = it.take(4_000_000) },
                        modifier = Modifier.fillMaxWidth().height(110.dp),
                        label = { Text(if (hebrew) "גיבוי סידור" else "Layout backup") },
                    )
                    Button(
                        onClick = {
                            Toast.makeText(
                                context,
                                restoreFullBackup(unprotectBackup(restoreText)),
                                Toast.LENGTH_LONG,
                            ).show()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (hebrew) "שחזר סידור" else "Restore layout") }
                }
                run {
                    Text(
                        when {
                            isManulHomeDefault ->
                                if (hebrew) "מסך הבית הנוכחי: מסך הבית של מנעול"
                                else "Current Home app: Manul Home"
                            currentHomePackage != null ->
                                if (hebrew) "מסך הבית הנוכחי אינו מסך הבית של מנעול"
                                else "Current Home app is not Manul Home"
                            else ->
                                if (hebrew) "לא נמצא מסך בית קבוע במכשיר"
                                else "No default Home app found"
                        },
                        fontWeight = FontWeight.Bold,
                    )
                    val homeInstalled = remember {
                        runCatching {
                            context.packageManager.getPackageInfo("com.manul.home", 0)
                        }.isSuccess
                    }
                    OutlinedButton(
                        onClick = {
                            if (homeInstalled && context.packageName == "com.manul.home" &&
                                android.os.Build.VERSION.SDK_INT >= 29
                            ) {
                                // Real system role request for this app;
                                // status above is re-read on return, so
                                // success is never claimed falsely.
                                val roleManager = context.getSystemService(
                                    android.app.role.RoleManager::class.java,
                                )
                                val requested = roleManager != null &&
                                    roleManager.isRoleAvailable(
                                        android.app.role.RoleManager.ROLE_HOME,
                                    ) && !roleManager.isRoleHeld(
                                        android.app.role.RoleManager.ROLE_HOME,
                                    ) && runCatching {
                                        ExternalResultPending.active = true; homeRoleLauncher.launch(
                                            roleManager.createRequestRoleIntent(
                                                android.app.role.RoleManager.ROLE_HOME,
                                            ),
                                        )
                                    }.isSuccess
                                if (!requested) {
                                    ExternalResultPending.active = false
                                    runCatching {
                                        context.startActivity(
                                            Intent(android.provider.Settings.ACTION_HOME_SETTINGS)
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                        )
                                    }
                                }
                            } else if (homeInstalled) {
                                runCatching {
                                    context.startActivity(
                                        Intent(android.provider.Settings.ACTION_HOME_SETTINGS)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                            } else {
                                // Separate Home app APK is published with
                                // Manul releases; normal install needs
                                // user approval unless Manul is Device
                                // Owner and installs silently itself.
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Intent.ACTION_VIEW,
                                            Uri.parse(
                                                "https://github.com/a0556750456-eng/CLAUDE.md/releases",
                                            ),
                                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.Home, null); Spacer(Modifier.width(8.dp))
                        Text(
                            if (homeInstalled) {
                                if (hebrew) "קביעת מסך הבית של מנעול כמסך בית"
                                else "Set Manul Home as Home app"
                            } else {
                                if (hebrew) "התקנת מסך הבית של מנעול (אפליקציה נפרדת)"
                                else "Install Manul Home (separate app)"
                            },
                        )
                    }
                }
                OutlinedButton(
                    onClick = {
                        val result = runCatching {
                            context.contentResolver.call(
                                Uri.parse("content://com.manul.lock.home_state"),
                                "apply_managed_home", null, null,
                            )
                        }.getOrNull()
                        val owner = result?.getBoolean("device_owner") == true
                        android.widget.Toast.makeText(
                            context,
                            when {
                                owner && result?.getBoolean("home_preferred") == true ->
                                    if (hebrew) "מסך הבית של מנעול נקבע כמסך בית קבוע"
                                    else "Manul Home set as persistent Home"
                                owner && result?.getString("competing_mode") != null ->
                                    if (hebrew) "מצב קיוסק/לאונצ׳ר פנימי של מנעול פעיל ומתחרה במסך הבית הנפרד. כבה אותו במנעול ונסה שוב."
                                    else "Manul internal kiosk/launcher mode is active and competing. Turn it off in Manul and retry."
                                owner -> if (hebrew) "מנהל מערכת פעיל, אבל הקביעה נכשלה. מסך הבית הנוכחי: " +
                                    (result?.getString("current_home_package") ?: "לא ידוע")
                                    else "Device Owner active, but setting Home failed. Current Home: " +
                                    (result?.getString("current_home_package") ?: "unknown")
                                else -> if (hebrew) "צריך שמנעול תהיה מנהל מערכת בשביל קביעה קבועה"
                                    else "Manul must be Device Owner for persistent Home"
                            },
                            android.widget.Toast.LENGTH_LONG,
                        ).show()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.Lock, null); Spacer(Modifier.width(8.dp))
                    Text(
                        if (hebrew) "קביעה קבועה כמסך בית (מנהל מערכת)"
                        else "Set persistent Home (Device Owner)",
                    )
                }
                val manulInstalled = runCatching {
                    context.packageManager.getPackageInfo("com.manul.lock", 0)
                }.isSuccess
                if (manulInstalled) {
                    OutlinedButton(onClick = onManulSettings, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.Lock, null); Spacer(Modifier.width(8.dp))
                        Text(if (hebrew) "הגדרות מנעול ויציאת מנהל" else "Manul settings and admin exit")
                    }
                } else {
                    // Standalone Home: no Manul settings shown; only an
                    // option to install Manul from here. Download and
                    // install inside the phone from the experiment
                    // channel (the same channel this Home came from),
                    // never the GitHub "latest" stable page/APK.
                    var installingManul by remember { mutableStateOf(false) }
                    var installManulMessage by remember { mutableStateOf("") }
                    val installScope = rememberCoroutineScope()
                    OutlinedButton(
                        enabled = !installingManul,
                        onClick = {
                            installingManul = true
                            installManulMessage = if (hebrew) {
                                "מוריד את מנעול בתוך הטלפון…"
                            } else "Downloading Manul inside the phone…"
                            installScope.launch {
                                installManulMessage = withContext(Dispatchers.IO) {
                                    downloadAndInstallManulExperiment(context, hebrew)
                                }
                                installingManul = false
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.Lock, null); Spacer(Modifier.width(8.dp))
                        Text(if (hebrew) "התקנת מנעול" else "Install Manul")
                    }
                    if (installManulMessage.isNotBlank()) {
                        Text(
                            installManulMessage,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Text(
                    if (hebrew) {
                        "אפליקציות כפולות, Discover ושירותי Xiaomi דורשים שירות או הרשאת יצרן."
                    } else {
                        "Dual apps, Discover and Xiaomi services need a vendor service or permission."
                    },
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PocoSettingSwitch(label: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}

@Composable
private fun PocoWidgetPicker(
    catalog: List<PocoAppState>,
    blockedPackages: Set<String> = emptySet(),
    hebrew: Boolean,
    stackMode: Boolean,
    onClose: () -> Unit,
    onAdded: (Int, ComponentName, Int, Int) -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val manager = remember { AppWidgetManager.getInstance(context) }
    val host = remember { PocoWidgetHost.acquire(context) }
    DisposableEffect(host) { onDispose { PocoWidgetHost.release() } }
    var pendingId by remember { mutableStateOf<Int?>(null) }
    var pendingInfo by remember { mutableStateOf<AppWidgetProviderInfo?>(null) }
    var query by remember { mutableStateOf("") }
    // Widgets of hidden/blocked apps are absent too: no name or icon
    // of a hidden app appears in the picker.
    val providers = remember(blockedPackages) {
        manager.installedProviders
            .filter { it.provider.packageName !in blockedPackages }
            .sortedBy { it.loadLabel(context.packageManager).lowercase() }
    }
    fun finish(id: Int, info: AppWidgetProviderInfo) {
        // Verified bound to this provider before it is placed; an
        // unbound id would render a dead placeholder forever.
        val boundInfo = manager.getAppWidgetInfo(id)
        if (boundInfo == null || boundInfo.provider != info.provider) {
            runCatching { host.deleteAppWidgetId(id) }
            Toast.makeText(
                context,
                if (hebrew) "לא ניתן להוסיף את הווידג׳ט" else "Widget could not be added",
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        // Original provider size by default; the caller clamps only
        // to the actual grid. (The old code capped every widget at
        // 4x4 and guessed from the minimum dp with a wrong formula.)
        val (spanX, spanY) = pocoOriginalWidgetSpan(info)
        requestPocoWidgetUpdate(context, id)
        onAdded(id, info.provider, spanX, spanY)
    }
    val configureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        ExternalResultPending.active = false
        val id = pendingId; val info = pendingInfo
        if (result.resultCode == Activity.RESULT_OK && id != null && info != null) {
            finish(id, info)
        } else {
            id?.let { runCatching { host.deleteAppWidgetId(it) } }
            Toast.makeText(
                context,
                if (hebrew) "הגדרת הווידג׳ט בוטלה" else "Widget setup cancelled",
                Toast.LENGTH_SHORT,
            ).show()
        }
        pendingId = null; pendingInfo = null
    }
    val bindLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val id = pendingId; val info = pendingInfo
        if (result.resultCode == Activity.RESULT_OK && id != null && info != null) {
            if (info.configure != null) {
                // launchConfigure is declared below; inline guarded launch.
                val launched = runCatching {
                    ExternalResultPending.active = true; configureLauncher.launch(
                        Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
                            .setComponent(info.configure)
                            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
                    )
                    true
                }.getOrDefault(false)
                if (!launched) {
                    ExternalResultPending.active = false
                    runCatching { host.deleteAppWidgetId(id) }
                    pendingId = null; pendingInfo = null
                }
            } else {
                ExternalResultPending.active = false
                finish(id, info)
            }
        } else {
            ExternalResultPending.active = false
            id?.let { runCatching { host.deleteAppWidgetId(it) } }
            Toast.makeText(
                context,
                if (hebrew) "לא ניתן להוסיף את הווידג׳ט" else "Widget could not be added",
                Toast.LENGTH_SHORT,
            ).show()
            pendingId = null; pendingInfo = null
        }
    }
    fun launchConfigure(id: Int, info: AppWidgetProviderInfo): Boolean =
        runCatching {
            ExternalResultPending.active = true; configureLauncher.launch(
                Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
                    .setComponent(info.configure)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
            )
            true
        }.getOrDefault(false)
    fun failPending(id: Int?) {
        ExternalResultPending.active = false
        id?.let { runCatching { host.deleteAppWidgetId(it) } }
        pendingId = null; pendingInfo = null
        Toast.makeText(
            context,
            if (hebrew) "לא ניתן להוסיף את הווידג׳ט" else "Widget could not be added",
            Toast.LENGTH_SHORT,
        ).show()
    }
    fun choose(info: AppWidgetProviderInfo) {
        val id = runCatching { host.allocateAppWidgetId() }.getOrElse {
            Toast.makeText(
                context,
                if (hebrew) "לא ניתן להוסיף את הווידג׳ט" else "Widget could not be added",
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        pendingId = id; pendingInfo = info
        val options = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, info.minWidth)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, info.minHeight)
        }
        val bound = runCatching {
            manager.bindAppWidgetIdIfAllowed(id, info.provider, options)
        }.getOrDefault(false)
        if (bound) {
            if (info.configure != null) {
                if (!launchConfigure(id, info)) failPending(id)
            } else {
                pendingId = null; pendingInfo = null
                finish(id, info)
            }
        } else {
            val launched = runCatching {
                ExternalResultPending.active = true; bindLauncher.launch(
                    Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, options),
                )
                true
            }.getOrDefault(false)
            if (!launched) failPending(id)
        }
    }
    Dialog(onDismissRequest = onClose) {
        Surface(shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp).swipeDownToClose(onClose)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (stackMode) {
                            if (hebrew) "הוסף לערימת ווידג׳טים" else "Add to widget stack"
                        } else if (hebrew) "הוסף ווידג׳ט" else "Add widget",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Check, null) }
                }
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    placeholder = { Text(if (hebrew) "חיפוש ווידג׳טים" else "Search widgets") },
                    shape = RoundedCornerShape(28.dp),
                )
                val filtered = providers.filter {
                    query.isBlank() ||
                        it.loadLabel(context.packageManager).contains(query, true) ||
                        it.provider.packageName.contains(query, true)
                }
                LazyColumn(Modifier.heightIn(max = 520.dp)) {
                    items(filtered, key = { it.provider.flattenToString() }) { info ->
                        val app = catalog.firstOrNull { it.app.packageName == info.provider.packageName }?.app
                            ?: LauncherApp(info.provider.packageName, info.provider.packageName, -1)
                        Row(
                            Modifier.fillMaxWidth().clickable { choose(info) }
                                .padding(vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PocoAppIcon(app, Modifier.size(44.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(info.loadLabel(context.packageManager), fontWeight = FontWeight.SemiBold)
                                Text(
                                    pocoOriginalWidgetSpan(info).let { (spanX, spanY) ->
                                        "$spanX×$spanY · ${info.provider.packageName}"
                                    },
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(Icons.Filled.Add, null)
                        }
                    }
                }
                if (filtered.isEmpty()) {
                    Text(if (hebrew) "לא נמצאו ווידג׳טים" else "No widgets found")
                }
            }
        }
    }
}

// Our built-in wallpapers: six photos (Base64 text assets, shared with
// Manul) and two code gradients. The launcher draws the chosen one
// itself, so it works even when an OEM blocks WallpaperManager; with
// SET_WALLPAPER declared it is also applied as the system wallpaper.
// 12 wallpapers: indices 0-5 original photos, 6-7 gradients (kept so
// an existing choice never changes), 8-11 new high-quality photos.
internal const val POCO_WALLPAPER_COUNT = 12
private val pocoWallpaperAssets = listOf<String?>(
    "manul_wallpaper_aurora_lake",
    "manul_wallpaper_silk_waves",
    "manul_wallpaper_waterfall",
    "manul_wallpaper_sunset_beach",
    "manul_wallpaper_snowy_mountain",
    "manul_wallpaper_autumn_lake",
    null,
    null,
    "manul_wallpaper_ocean_dawn",
    "manul_wallpaper_misty_valley",
    "manul_wallpaper_violet_silk",
    "manul_wallpaper_desert_moon",
)
private val pocoWallpaperGradients = listOf(
    listOf(Color(0xFF2A2370), Color(0xFF123A6E), Color(0xFF486581)),
    listOf(Color(0xFF123A6E), Color(0xFF1B6AC9), Color(0xFF7FC8F8)),
    listOf(Color(0xFF11614A), Color(0xFF1B4332), Color(0xFF40916C)),
    listOf(Color(0xFF8A3D1C), Color(0xFFB45309), Color(0xFFF59E0B)),
    listOf(Color(0xFF1B3A7A), Color(0xFF486581), Color(0xFFDCE9F5)),
    listOf(Color(0xFF7A2E12), Color(0xFFB45309), Color(0xFFD97706)),
    listOf(Color(0xFF2A2118), Color(0xFF4A3410), Color(0xFFB98A2E)),
    listOf(Color(0xFF3A1A4A), Color(0xFF7A3568), Color(0xFFD98AA6)),
    listOf(Color(0xFF073B4C), Color(0xFF118AB2), Color(0xFFFFD166)),
    listOf(Color(0xFF14532D), Color(0xFF40916C), Color(0xFFF4E9D8)),
    listOf(Color(0xFF1B1035), Color(0xFF5E2452), Color(0xFF8E4EC6)),
    listOf(Color(0xFF0B1D3A), Color(0xFF7A4A21), Color(0xFFF2C14E)),
)
private val pocoWallpaperCache = HashMap<String, Bitmap?>()

private fun loadPocoWallpaperBitmap(context: Context, index: Int): Bitmap? {
    val asset = pocoWallpaperAssets.getOrNull(Math.floorMod(index, POCO_WALLPAPER_COUNT)) ?: return null
    return synchronized(pocoWallpaperCache) {
        if (pocoWallpaperCache.containsKey(asset)) {
            pocoWallpaperCache[asset]
        } else {
            val bitmap = runCatching {
                val encoded = context.assets.open("wallpapers/$asset.b64.txt")
                    .bufferedReader().use { it.readText() }
                val bytes = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT)
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()
            pocoWallpaperCache[asset] = bitmap
            bitmap
        }
    }
}

/**
 * The launcher's own wallpaper layer. Mode "system" draws nothing so
 * the phone wallpaper shows through; otherwise the chosen Manul
 * wallpaper (photo, gradient or gallery image) is drawn here, which is
 * what makes our wallpapers work on every device.
 */
@Composable
private fun PocoWallpaperLayer(
    preferences: SharedPreferences,
    revision: Int,
    overlayOpen: Boolean = false,
) {
    val context = LocalContext.current
    val mode = remember(revision) {
        preferences.getString("poco_wallpaper_mode", null)
    }
    if (mode == "system") return
    val customUri = remember(revision) {
        preferences.getString("stage9_custom_wallpaper_uri", null)
    }
    val index = remember(revision) {
        Math.floorMod(preferences.getInt("stage9_wallpaper", 0), POCO_WALLPAPER_COUNT)
    }
    val bitmap by produceState<Bitmap?>(initialValue = null, customUri, index) {
        value = withContext(Dispatchers.IO) {
            if (customUri != null) {
                runCatching {
                    val uri = Uri.parse(customUri)
                    val bounds = android.graphics.BitmapFactory.Options()
                        .apply { inJustDecodeBounds = true }
                    context.contentResolver.openInputStream(uri)?.use {
                        android.graphics.BitmapFactory.decodeStream(it, null, bounds)
                    }
                    var sample = 1
                    while (bounds.outWidth / sample > 1440 ||
                        bounds.outHeight / sample > 2560
                    ) sample *= 2
                    val options = android.graphics.BitmapFactory.Options()
                        .apply { inSampleSize = sample }
                    context.contentResolver.openInputStream(uri)?.use {
                        android.graphics.BitmapFactory.decodeStream(it, null, options)
                    }
                }.getOrNull()
            } else {
                loadPocoWallpaperBitmap(context, index)
            }
        }
    }
    val blurMode = pocoWallpaperBlurMode(android.os.Build.VERSION.SDK_INT, overlayOpen)
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize()
                .then(
                    if (blurMode == PocoWallpaperBlurMode.BLUR) {
                        Modifier.blur(24.dp)
                    } else {
                        Modifier
                    },
                ),
        ) {
            Box(
                Modifier.fillMaxSize()
                    .background(Brush.verticalGradient(pocoWallpaperGradients[index])),
            )
            bitmap?.let {
                Image(
                    it.asImageBitmap(), contentDescription = null,
                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                )
            }
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    if (blurMode == PocoWallpaperBlurMode.SCRIM_FALLBACK) {
                        // API < 31 has no RenderEffect blur: a real,
                        // stronger scrim instead of pretending to blur.
                        listOf(
                            Color.Black.copy(alpha = 0.45f),
                            Color.Black.copy(alpha = 0.60f),
                        )
                    } else {
                        listOf(
                            Color.Black.copy(alpha = 0.10f),
                            Color.Black.copy(alpha = 0.26f),
                        )
                    },
                ),
            ),
        )
    }
}

@Composable
private fun PocoWallpaperDialog(
    preferences: SharedPreferences,
    hebrew: Boolean,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    var target by remember { mutableIntStateOf(0) } // 0 home, 1 lock, 2 both
    var wallpaperMessage by remember { mutableStateOf("") }
    var selected by remember {
        mutableIntStateOf(Math.floorMod(preferences.getInt("stage9_wallpaper", 0), POCO_WALLPAPER_COUNT))
    }
    fun applySystemWallpaper(bitmap: Bitmap): Boolean = runCatching {
        val wm = android.app.WallpaperManager.getInstance(context)
        val flags = when (target) {
            1 -> android.app.WallpaperManager.FLAG_LOCK
            2 -> android.app.WallpaperManager.FLAG_SYSTEM or android.app.WallpaperManager.FLAG_LOCK
            else -> android.app.WallpaperManager.FLAG_SYSTEM
        }
        val metrics = context.resources.displayMetrics
        val targetRatio = metrics.widthPixels.toFloat() / metrics.heightPixels.coerceAtLeast(1)
        val ratio = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)
        val cropped = if (ratio > targetRatio) {
            val w = (bitmap.height * targetRatio).toInt().coerceIn(1, bitmap.width)
            Bitmap.createBitmap(bitmap, (bitmap.width - w) / 2, 0, w, bitmap.height)
        } else {
            val h = (bitmap.width / targetRatio).toInt().coerceIn(1, bitmap.height)
            Bitmap.createBitmap(bitmap, 0, (bitmap.height - h) / 2, bitmap.width, h)
        }
        wm.setBitmap(cropped, null, true, flags)
        true
    }.getOrDefault(false)
    fun gradientBitmap(colors: List<Color>): Bitmap {
        val bmp = Bitmap.createBitmap(720, 1280, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        val paint = android.graphics.Paint()
        paint.shader = android.graphics.LinearGradient(
            0f, 0f, 0f, 1280f,
            colors.map { it.toArgb() }.toIntArray(), null,
            android.graphics.Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, 720f, 1280f, paint)
        return bmp
    }
    val imageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        ExternalResultPending.active = false
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            preferences.edit()
                .putString("stage9_custom_wallpaper_uri", uri.toString())
                .putString("poco_wallpaper_mode", "ours")
                .apply()
            val bitmap = runCatching {
                context.contentResolver.openInputStream(uri)?.use {
                    android.graphics.BitmapFactory.decodeStream(it)
                }
            }.getOrNull()
            if (bitmap != null) applySystemWallpaper(bitmap)
            onClose()
        }
    }
    Dialog(onDismissRequest = onClose) {
        Surface(shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp).swipeDownToClose(onClose)) {
            Column(
                Modifier.padding(20.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (hebrew) "רקעים" else "Wallpapers",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Check, null) }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        0 to if (hebrew) "מסך בית" else "Home",
                        1 to if (hebrew) "מסך נעילה" else "Lock",
                        2 to if (hebrew) "שניהם" else "Both",
                    ).forEach { (value, label) ->
                        FilterChip(
                            selected = target == value,
                            onClick = { target = value },
                            label = { Text(label) },
                        )
                    }
                }
                if (wallpaperMessage.isNotBlank()) Text(wallpaperMessage)
                Text(
                    if (hebrew) "הרקעים שלנו" else "Our wallpapers",
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    pocoWallpaperGradients.forEachIndexed { index, colors ->
                        val preview by produceState<Bitmap?>(initialValue = null, index) {
                            value = withContext(Dispatchers.IO) {
                                loadPocoWallpaperBitmap(context, index)
                            }
                        }
                        Box(
                            Modifier.size(width = 68.dp, height = 112.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(Brush.verticalGradient(colors))
                                .border(
                                    if (selected == index &&
                                        preferences.getString("poco_wallpaper_mode", null) != "system" &&
                                        preferences.getString("stage9_custom_wallpaper_uri", null) == null
                                    ) 3.dp else 1.dp,
                                    if (selected == index) MaterialTheme.colorScheme.primary
                                    else Color.White.copy(alpha = 0.35f),
                                    RoundedCornerShape(18.dp),
                                )
                                .clickable {
                                    selected = index
                                    preferences.edit()
                                        .remove("stage9_custom_wallpaper_uri")
                                        .putInt("stage9_wallpaper", index)
                                        .putString("poco_wallpaper_mode", "ours")
                                        .apply()
                                    // Also set as system wallpaper (home/
                                    // lock per target). Our layer draws it
                                    // regardless, so it always works.
                                    val bmp = loadPocoWallpaperBitmap(context, index)
                                        ?: gradientBitmap(colors)
                                    applySystemWallpaper(bmp)
                                    onClose()
                                },
                        ) {
                            preview?.let {
                                Image(
                                    it.asImageBitmap(), contentDescription = null,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                )
                            }
                        }
                    }
                }
                Button(onClick = { ExternalResultPending.active = true; imageLauncher.launch("image/*") }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (hebrew) "בחירת רקע מהגלריה" else "Choose wallpaper from gallery")
                }
                OutlinedButton(
                    onClick = {
                        // Phone wallpapers: our layer steps aside and
                        // the system/manufacturer picker takes over.
                        preferences.edit().putString("poco_wallpaper_mode", "system").apply()
                        val intents = listOf(
                            Intent(Intent.ACTION_SET_WALLPAPER),
                            Intent("android.intent.action.WALLPAPER_SETTINGS"),
                            Intent(Settings.ACTION_DISPLAY_SETTINGS),
                        )
                        val opened = intents.any { intent ->
                            runCatching {
                                context.startActivity(
                                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                                true
                            }.getOrDefault(false)
                        }
                        if (opened) onClose() else {
                            wallpaperMessage = if (hebrew) {
                                "לא נמצא בוחר רקעים של המערכת; רקע הטלפון הנוכחי יוצג."
                            } else "No system wallpaper picker; the current phone wallpaper shows."
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (hebrew) "רקעי הטלפון / היצרן" else "Phone / manufacturer wallpapers",
                    )
                }
            }
        }
    }
}


/** Newest experiment-channel Manul asset name in a release, or null.
 * Experiment releases carry manul-experiment.apk (and app-release.apk);
 * the stable "latest" channel is deliberately never used here. */
internal fun manulExperimentAssetName(assetNames: List<String>): String? =
    listOf("manul-experiment.apk", "app-release.apk").firstOrNull { it in assetNames }

/**
 * Standalone Home installing Manul: find the newest prerelease with a
 * Manul experiment APK, download it to cache and open the system
 * installer inside the phone. No GitHub page, no latest/stable APK.
 * Network + file IO: run off the main thread.
 */
private fun downloadAndInstallManulExperiment(context: Context, hebrew: Boolean): String {
    val found = runCatching {
        // PermanentHttps, not a plain connection: with Manul's own
        // filtering VPN up, a plain connection's DNS goes through the
        // tunnel and this install path stalls exactly like the update
        // check did (#193). Exact GitHub hosts only.
        val releasesConnection = PermanentHttps.open(
            "https://api.github.com/repos/a0556750456-eng/CLAUDE.md/releases?per_page=15",
        ).apply {
            connectTimeout = 15_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        val text = try {
            check(releasesConnection.responseCode in 200..299) {
                "GitHub API returned HTTP ${releasesConnection.responseCode}"
            }
            releasesConnection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            releasesConnection.disconnect()
        }
        val releases = org.json.JSONArray(text)
        var result: Pair<String, String>? = null
        for (i in 0 until releases.length()) {
            val release = releases.optJSONObject(i) ?: continue
            // Experiment/test channel only: prereleases, never latest.
            if (!release.optBoolean("prerelease", false)) continue
            val assets = release.optJSONArray("assets") ?: continue
            val byName = buildMap {
                for (j in 0 until assets.length()) {
                    val asset = assets.optJSONObject(j) ?: continue
                    put(asset.optString("name"), asset.optString("browser_download_url"))
                }
            }
            val assetName = manulExperimentAssetName(byName.keys.toList()) ?: continue
            val url = byName[assetName].orEmpty()
            if (url.isBlank()) continue
            result = release.optString("tag_name") to url
            break
        }
        result
    }.getOrNull() ?: return if (hebrew) {
        "לא נמצאה גרסת ניסיון של מנעול להורדה כרגע."
    } else "No Manul experiment build found to download."
    return try {
        val file = java.io.File(context.cacheDir, "manul-experiment-install.apk")
        val assetUrl = java.net.URL(found.second)
        check(
            assetUrl.protocol == "https" && assetUrl.host == "github.com" &&
                assetUrl.path.startsWith(
                    "/a0556750456-eng/CLAUDE.md/releases/download/",
                ),
        ) { "release APK URL is not a trusted GitHub HTTPS URL" }
        val downloadConnection = PermanentHttps.open(assetUrl).apply {
            connectTimeout = 20_000
            readTimeout = 30_000
        }
        try {
            check(downloadConnection.responseCode in 200..299) {
                "APK download returned HTTP ${downloadConnection.responseCode}"
            }
            downloadConnection.inputStream.use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            }
        } finally {
            downloadConnection.disconnect()
        }
        check(file.length() > 1_000_000L) { "downloaded file is too small" }
        val installer = context.packageManager.packageInstaller
        val params = android.content.pm.PackageInstaller.SessionParams(
            android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL,
        )
        params.setAppPackageName("com.manul.lock")
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite("manul.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val intent = Intent(context, context.javaClass)
            val pending = android.app.PendingIntent.getActivity(
                context, sessionId, intent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                    android.app.PendingIntent.FLAG_MUTABLE,
            )
            session.commit(pending.intentSender)
        }
        if (hebrew) {
            "הורדה מנעול ${found.first} ונפתחה ההתקנה בתוך הטלפון."
        } else "Downloaded Manul ${found.first}; installer opened."
    } catch (failure: Exception) {
        if (hebrew) {
            "הורדת מנעול נכשלה: ${failure.localizedMessage.orEmpty()}"
        } else "Manul download failed: ${failure.localizedMessage.orEmpty()}"
    }
}
