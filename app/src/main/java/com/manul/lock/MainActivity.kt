package com.manul.lock

import android.accounts.AccountManager
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.app.admin.WifiSsidPolicy
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.UserManager
import android.provider.Settings
import android.view.KeyEvent as AndroidKeyEvent
import android.webkit.CookieManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.manul.lock.security.AppCenterAccess
import com.manul.lock.security.PasswordManager
import io.github.muntashirakon.adb.LocalServices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.GeneralSecurityException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private val ManulBlue = ManulPalette.primary
private val ManulGreen = ManulPalette.success
private val ManulAmber = ManulPalette.warning
private val ManulRose = ManulPalette.danger
private val DarkBackground = ManulPalette.background
private val DarkSurface = ManulPalette.surface
private val DarkPrimaryText = ManulPalette.text
private val DarkSecondaryText = ManulPalette.secondaryText
private val LightBackground = ManulPalette.lightBackground
private val LightSurface = ManulPalette.lightSurface

private fun redactRepository(text: String, owner: String, repo: String): String {
    if (owner.isBlank() || repo.isBlank()) return text
    val url = Regex(
        "https?://(?:api\\.|www\\.)?github\\.com/[^\\s)]*${Regex.escape(owner)}/${Regex.escape(repo)}[^\\s)]*",
        RegexOption.IGNORE_CASE,
    )
    return text.replace(url, "[repository]")
        .replace("$owner/$repo", "[repository]", ignoreCase = true)
        .replace(owner, "[developer]", ignoreCase = true)
}

private fun GitHubRelease.visibleReleaseNotes(): String =
    redactRepository(releaseNotes, repositoryOwner, repositoryName)

internal fun GitHubRelease.toAppCenterUpdate(packageName: String, appName: String): AppUpdate? =
    if (!hasUpdate) null else AppUpdate(
        packageName = packageName,
        appName = appName,
        installedVersion = BuildConfig.VERSION_NAME,
        availableVersion = versionName,
        availableVersionCode = 0,
        source = AppUpdateSource.GITHUB,
        sizeBytes = assetSizeBytes,
        changelog = visibleReleaseNotes(),
    )

private data class Category(
    val id: String,
    val title: String,
    val subtitle: String,
    val icon: String,
    val stage: String,
    val titleHe: String,
    val subtitleHe: String,
)

internal data class Protection(
    val id: String,
    val title: String,
    val description: String,
    val titleHe: String,
    val descriptionHe: String,
    val restriction: String? = null,
)

internal val categoryOneProtections = listOf(
    Protection(
        "wifi_lock",
        "Disable and lock Wi-Fi",
        "Turn Wi-Fi off and prevent Wi-Fi configuration changes.",
        "חסימת Wi-Fi מלאה",
        "מכבה את ה-Wi-Fi ומונעת שינוי הגדרות רשת אלחוטית.",
        UserManager.DISALLOW_CONFIG_WIFI,
    ),
    Protection(
        "wifi_allowlist",
        "Allowed Wi-Fi networks",
        "Allow connections only to SSIDs in your list.",
        "רשימת רשתות Wi-Fi מותרות",
        "מאפשרת התחברות רק לרשתות ה-Wi-Fi שנוספו לרשימה.",
    ),
    Protection(
        "mobile_data",
        "Block mobile data",
        "Best effort: lock mobile network settings and request mobile data off. Accessibility can turn off a visible, explicitly labeled switch. Wi-Fi and call/SMS policies are not changed; verify service on your carrier.",
        "חסימת אינטרנט סלולרי בלבד",
        "כמיטב יכולת Android: נעילת הגדרות סלולר ובקשה לכיבוי נתונים. הנגישות יכולה לכבות מתג מזוהה שמוצג על המסך. מדיניות Wi-Fi, שיחות ו-SMS אינה משתנה; יש לוודא את השירות אצל המפעיל.",
    ),
    Protection(
        "physical_media",
        "Block SD cards and USB OTG",
        "Prevent mounting external storage devices.",
        "חסימת מדיה חיצונית (SD ו-USB OTG)",
        "מונעת חיבור ושימוש בכרטיסי SD ובכונני USB חיצוניים.",
        UserManager.DISALLOW_MOUNT_PHYSICAL_MEDIA,
    ),
    Protection(
        "usb_file_transfer",
        "Block USB file transfer",
        "Disable file transfer over USB; charging remains available.",
        "חסימת העברת קבצים ב-USB",
        "מונעת העברת קבצים ב-USB ומשאירה טעינה בלבד.",
        UserManager.DISALLOW_USB_FILE_TRANSFER,
    ),
    Protection(
        "debugging",
        "Block developer options and ADB",
        "Disable debugging features, including USB and wireless ADB.",
        "חסימת מצב מפתחים ו-ADB",
        "מכבה תכונות ניפוי שגיאות, כולל ADB דרך USB ובאופן אלחוטי.",
        UserManager.DISALLOW_DEBUGGING_FEATURES,
    ),
    Protection(
        "safe_boot",
        "Block Safe Mode",
        "Prevent starting the device in Safe Mode.",
        "חסימת אתחול למצב בטוח",
        "מונעת אתחול המכשיר למצב בטוח.",
        UserManager.DISALLOW_SAFE_BOOT,
    ),
)
private val availableCategoryOneProtections = categoryOneProtections

private fun systemRestriction(
    id: String,
    title: String,
    titleHe: String,
    description: String,
    descriptionHe: String,
    restriction: String,
) = Protection(id, title, description, titleHe, descriptionHe, restriction)

internal val systemProtections = listOf(
    systemRestriction("config_location", "Lock location settings", "נעילת הגדרות מיקום", "Prevent changing location settings.", "מונעת שינוי של הגדרות המיקום.", UserManager.DISALLOW_CONFIG_LOCATION),
    systemRestriction("nfc", "Block NFC", "חסימת NFC", "Android 15+: disable the NFC radio. Earlier versions: block Beam and use a best-effort Settings guard; NFC itself can remain active.", "ב-Android 15 ומעלה מכבה את רכיב ה-NFC. בגרסאות קודמות נחסמים Beam ומסכי הגדרות כמיטב יכולתם; NFC עשוי להישאר פעיל.", UserManager.DISALLOW_OUTGOING_BEAM),
    systemRestriction("bluetooth", "Block Bluetooth", "חסימת Bluetooth", "Prevent using Bluetooth.", "מונעת שימוש ב-Bluetooth.", UserManager.DISALLOW_BLUETOOTH),
    systemRestriction("microphone", "Mute microphone", "השתקת מיקרופון", "Mute the microphone globally through Device Owner policy; this can also affect calls.", "משתיקה את המיקרופון בכל המכשיר באמצעות מדיניות בעל מכשיר; עשויה להשפיע גם על שיחות.", UserManager.DISALLOW_UNMUTE_MICROPHONE),
    systemRestriction("auto_rotate", "Lock auto-rotate", "נעילת סיבוב אוטומטי", "Disable automatic screen rotation through system settings.", "משבית סיבוב מסך אוטומטי דרך הגדרות המערכת.", "no_rotate"),
    systemRestriction("airplane", "Lock airplane mode", "נעילת מצב טיסה", "Prevent enabling or changing airplane mode.", "מונעת הפעלה ושינוי של מצב טיסה.", "no_airplane_mode"),
    systemRestriction("bluetooth_sharing", "Block Bluetooth sharing", "חסימת שיתוף Bluetooth", "Prevent sharing files over Bluetooth; other sharing methods may remain available.", "מונעת שיתוף קבצים באמצעות Bluetooth; שיטות שיתוף אחרות עשויות להישאר זמינות.", UserManager.DISALLOW_BLUETOOTH_SHARING),
    systemRestriction("tethering", "Lock hotspot settings", "נעילת הגדרות נקודה חמה", "Prevent configuring tethering and portable hotspots.", "מונעת שינוי הגדרות שיתוף אינטרנט ונקודה חמה.", UserManager.DISALLOW_CONFIG_TETHERING),
    systemRestriction("mobile_networks", "Lock mobile network settings", "נעילת הגדרות רשת סלולרית", "Prevent configuring mobile networks and APNs.", "מונעת שינוי הגדרות רשת סלולרית ונקודות גישה.", UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS),
    systemRestriction("cell_broadcasts", "Lock emergency alert settings", "נעילת הגדרות התראות חירום", "Prevent changing cell broadcast settings; this does not disable emergency alerts.", "מונעת שינוי הגדרות שידורי חירום; אינה מכבה התראות חירום.", UserManager.DISALLOW_CONFIG_CELL_BROADCASTS),
    systemRestriction("printing", "Block printing", "חסימת הדפסה", "Prevent printing from apps.", "מונעת הדפסה מאפליקציות.", UserManager.DISALLOW_PRINTING),
    Protection("auto_time", "Require automatic date and time", "Require automatic time and prevent changing date/time settings.", "נעילת תאריך ושעה אוטומטיים", "מחייבת שעה אוטומטית ומונעת שינוי הגדרות תאריך ושעה."),
    Protection("auto_timezone", "Require automatic timezone", "Require automatic timezone and prevent changing date/time settings. Android 11 or later.", "נעילת אזור זמן אוטומטי", "מחייבת אזור זמן אוטומטי ומונעת שינוי הגדרות התאריך והשעה. דורשת Android 11 ומעלה."),
    systemRestriction("autofill", "Block Autofill", "חסימת מילוי אוטומטי", "Prevent using Autofill services.", "מונעת שימוש בשירותי מילוי אוטומטי.", UserManager.DISALLOW_AUTOFILL),
    Protection("third_party_capture", "Block third-party screen capture", "Disable screen capture through the same Android capture policy and the Media guard.", "חסימת לכידה מצד אפליקציות צד שלישי", "חסימת צילום מסך באמצעות מדיניות הצילום של Android והגנת המדיה."),
    systemRestriction("assist", "Block AI Assist", "חסימת AI Assist", "Prevent assistants and assist actions.", "מונעת הפעלה ושימוש בפעולות סיוע של AI.", "no_assist"),
    Protection("keyguard", "Disable keyguard", "Disable the keyguard through Device Owner policy.", "השבתת מסך נעילה", "השבתת מסך הנעילה באמצעות מדיניות בעל מכשיר."),
    systemRestriction("wallpaper", "Lock wallpaper", "נעילת טפט", "Prevent changing the wallpaper.", "מונעת שינוי הטפט.", UserManager.DISALLOW_SET_WALLPAPER),
    systemRestriction("user_icon", "Lock user icon", "נעילת סמל משתמש", "Prevent changing the user icon.", "מונעת שינוי סמל המשתמש.", UserManager.DISALLOW_SET_USER_ICON),
    systemRestriction("volume", "Lock volume", "נעילת עוצמת קול", "Mute global volume and prevent adjusting it.", "משתיקה את עוצמת הקול הכללית ומונעת את שינויה.", UserManager.DISALLOW_ADJUST_VOLUME),
    systemRestriction("lockscreen_notifications", "Block lockscreen notifications", "חסימת התראות במסך נעילה", "Hide secure lockscreen notifications.", "מסתירה התראות מאובטחות במסך הנעילה.", "no_lock_screen_notifications"),
    systemRestriction("system_errors", "Block system error dialogs", "חסימת חלונות שגיאה של המערכת", "Suppress system error dialogs.", "מונעת חלונות שגיאה של המערכת.", "no_system_error_dialogs"),
    systemRestriction("vpn", "Lock VPN configuration", "נעילת הגדרות VPN", "Prevent changing VPN configuration.", "מונעת שינוי הגדרות VPN.", "no_config_vpn"),
    systemRestriction("private_dns", "Lock Private DNS", "נעילת Private DNS", "Prevent changing Private DNS settings.", "מונעת שינוי הגדרות Private DNS.", "no_config_private_dns"),
    systemRestriction("password_change", "Block lockscreen password change", "חסימת שינוי סיסמת מסך נעילה", "Prevent changing the lockscreen credential through Android restrictions.", "מונעת שינוי אישורי מסך נעילה דרך מגבלות Android.", "no_password_change"),
    systemRestriction("add_user", "Block adding users", "חסימת הוספת משתמשים", "Prevent adding users and guests.", "מונעת הוספת משתמשים ואורחים.", UserManager.DISALLOW_ADD_USER),
    systemRestriction("remove_user", "Block removing users", "חסימת הסרת משתמשים", "Prevent removing users.", "מונעת הסרת משתמשים.", UserManager.DISALLOW_REMOVE_USER),
    systemRestriction("modify_accounts", "Block account changes", "חסימת שינוי חשבונות", "Prevent adding or removing accounts.", "מונעת הוספה והסרה של חשבונות.", UserManager.DISALLOW_MODIFY_ACCOUNTS),
    systemRestriction("remove_work_profile", "Block work-profile removal", "חסימת הסרת פרופיל עבודה", "Prevent removing a managed work profile.", "מונעת הסרת פרופיל עבודה מנוהל.", "no_remove_managed_profile"),
    systemRestriction("credentials", "Lock security credentials", "נעילת אישורי אבטחה", "Prevent configuring credentials and certificates; this is not a lockscreen-password policy.", "מונעת שינוי הגדרות אישורי אבטחה ותעודות; אינה מדיניות לסיסמת מסך הנעילה.", UserManager.DISALLOW_CONFIG_CREDENTIALS),
    systemRestriction("factory_reset", "Block factory reset", "חסימת איפוס להגדרות יצרן", "Prevent factory reset from Settings; recovery reset may still be possible.", "מונעת איפוס דרך ההגדרות; איפוס דרך מצב שחזור עדיין עשוי להיות אפשרי.", UserManager.DISALLOW_FACTORY_RESET),
    systemRestriction("network_reset", "Block network reset", "חסימת איפוס רשת", "Prevent resetting network settings from Settings.", "מונעת איפוס הגדרות רשת דרך ההגדרות.", UserManager.DISALLOW_NETWORK_RESET),
    Protection("camera", "Block camera", "Disable cameras through Device Owner policy.", "חסימת מצלמה", "השבתת מצלמות באמצעות מדיניות בעל מכשיר."),
    Protection("screen_capture", "Block screen capture", "Disable screen capture through Device Owner policy.", "חסימת צילום מסך", "חסימת צילום והקלטת מסך באמצעות מדיניות בעל מכשיר."),
    Protection("backup_service", "Disable Android Backup Service", "Disable or enable the system backup service through Device Owner policy.", "השבתת שירות הגיבוי של Android", "השבתת או הפעלת שירות הגיבוי של המערכת באמצעות מדיניות בעל מכשיר."),
    Protection("frp", "Custom Factory Reset Protection", "Authorized Google accounts for Factory Reset Protection.", "הגנת FRP מותאמת", "חשבונות Google מורשים להגנת האיפוס."),
    Protection("watermark", "Screen watermark overlay", "Custom text and visual watermark overlay.", "סמל מים על המסך", "שכבת טקסט/סמל מותאמת למסך."),
)

internal val communicationProtections = listOf(
    Protection("incoming_calls", "Block incoming calls", "Block incoming calls through Android's Call Screening role.", "חסימת שיחות נכנסות", "חסימת שיחות נכנסות באמצעות שירות סינון שיחות של Android."),
    systemRestriction("outgoing_calls", "Block outgoing calls", "חסימת שיחות יוצאות", "Prevent outgoing calls; emergency calls remain available.", "מונעת שיחות יוצאות; שיחות חירום נשארות זמינות.", UserManager.DISALLOW_OUTGOING_CALLS),
    systemRestriction("sms", "Block SMS", "חסימת הודעות SMS", "Prevent sending and receiving SMS; MMS behavior depends on Android and the messaging app.", "מונעת שליחה וקבלה של SMS; התנהגות MMS תלויה ב-Android ובאפליקציית ההודעות.", UserManager.DISALLOW_SMS),
)

private val stageSevenProtections = listOf(
    Protection(ParentalControlPreferences.WHATSAPP_CHANNELS, "Block WhatsApp Channels", "Returns from Updates or Channels, also preventing access to Status through Updates. The older combined rule remains independent.", "חסימת ערוצים בוואטסאפ", "חזרה מעדכונים או ערוצים; מונעת גם גישה לסטטוסים דרך עדכונים. כלל WhatsApp המשולב הישן פועל בנפרד."),
    Protection(ParentalControlPreferences.WHATSAPP_STATUS, "Block WhatsApp Statuses", "Returns from recognized status viewers; requires the WhatsApp accessibility service. Detection is best effort.", "חסימת סטטוסים בוואטסאפ", "חזרה מצפייה בסטטוס מזוהה; דורש שירות נגישות WhatsApp. הזיהוי אינו מובטח."),
    Protection(ParentalControlPreferences.WEBVIEW, "Block in-app browsers (WebView)", "Closes recognized WebViews and custom tabs outside Manul; requires media accessibility. Detection is best effort.", "חסימת דפדפנים פנימיים (WebView)", "סוגר דפדפנים פנימיים מזוהים מחוץ למנעול; דורש שירות נגישות מדיה. הזיהוי אינו מובטח."),
    Protection(ParentalControlPreferences.VIDEO, "Block general video playback", "Closes recognized video players; requires media accessibility. Some players do not expose playback.", "חסימת ניגון וידאו כללית", "סוגר נגני וידאו מזוהים; דורש שירות נגישות מדיה. לא כל הנגנים חושפים את הניגון."),
    Protection(ParentalControlPreferences.EXTERNAL_VIDEO, "Block external storage video playback", "Closes recognized players when visible text suggests storage or a video file; this can include internal files.", "חסימת הפעלת וידאו מאחסון חיצוני", "סוגר נגן מזוהה כשהטקסט מצביע על אחסון או קובץ וידאו; עשוי לכלול קבצים פנימיים."),
    Protection(ParentalControlPreferences.SHORTS, "Block YouTube Shorts", "Closes recognized Shorts screens; app updates may affect detection.", "חסימת YouTube Shorts", "סוגר מסכי Shorts מזוהים; עדכוני האפליקציה עלולים להשפיע על הזיהוי."),
    Protection(ParentalControlPreferences.REELS, "Block Instagram Reels", "Closes recognized Reels screens; app updates may affect detection.", "חסימת Instagram Reels", "סוגר מסכי Reels מזוהים; עדכוני האפליקציה עלולים להשפיע על הזיהוי."),
)

internal val appInstallProtections = listOf(
    Protection(
        "unknown_sources",
        "Block unknown-source installations",
        "Prevent installation from unknown sources for this user. Device Owner required.",
        "חסימת התקנה ממקורות לא מוכרים",
        "מונעת התקנה ממקורות לא מוכרים עבור המשתמש הנוכחי. דורשת בעל מכשיר.",
        UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES,
    ),
    Protection(
        "uninstall_apps",
        "Block app uninstallation",
        "Prevent users from uninstalling apps. Device Owner required.",
        "חסימת הסרת אפליקציות",
        "מונעת ממשתמשים להסיר אפליקציות. דורשת בעל מכשיר.",
        UserManager.DISALLOW_UNINSTALL_APPS,
    ),
    Protection(
        "block_app_stop_settings",
        "Block stopping Manul from Settings",
        "Block Force Stop, Disable and Clear Data for Manul in App Info / running-apps screens. Device Owner applies Android's app-control restriction in Settings; without it, the Settings Accessibility guard covers Manul's own App Info. Turn the switch off to cancel the block and restore the previous state.",
        "חסימת כיבוי/עצירת מנעול דרך ההגדרות",
        "חוסמת אילוץ עצירה, השבתה וניקוי נתונים של מנעול במידע אפליקציה ובמסכי אפליקציות פועלות/רקע. בעל מכשיר מפעיל את הגבלת ניהול האפליקציות של Android בהגדרות; בלעדיו שומר הנגישות של ההגדרות מכסה את מידע האפליקציה של מנעול. כיבוי המתג מבטל את החסימה ומשחזר את המצב הקודם.",
        UserManager.DISALLOW_APPS_CONTROL,
    ),
    Protection(
        "disable_archive",
        "Block Disable and Archive in App Info",
        "Block Disable and Archive actions globally through App Info Accessibility enforcement.",
        "חסימת השבתה וארכיון במידע אפליקציה",
        "חוסמת את פעולות השבתה וארכיון בכל מסכי מידע אפליקציה.",
    ),
    Protection(
        "force_stop_clear",
        "Block Force Stop and Clear Data",
        "Block Force Stop and Clear Storage/Data actions in App Info.",
        "חסימת עצירה כפויה וניקוי נתונים",
        "חוסמת אילוץ עצירה וניקוי אחסון/נתונים במידע אפליקציה.",
    ),
    Protection(
        "open_app",
        "Block Open in App Info",
        "Block the Open launch button in App Info.",
        "חסימת פתיחה במידע אפליקציה",
        "חוסמת את כפתור הפתיחה במסך מידע אפליקציה.",
    ),
) + stageSevenProtections

internal val devicePolicyProtections =
    categoryOneProtections + systemProtections + communicationProtections + appInstallProtections

private val categories = listOf(
    Category("network", "Network, NetFree & Firewall", "Wi-Fi, filtering, VPN and firewall", "◉", "1", "רשת, נטפרי וחומת אש", "רשתות, סינון, VPN וחומת אש"),
    Category("system", "Settings & Screen Hardening", "Device and screen restrictions", "▣", "2", "הקשחת הגדרות ומסך", "הגבלות מכשיר ומסך"),
    Category("communications", "Communications", "Calls and messages", "⌕", "3", "תקשורת", "שיחות והודעות"),
    Category("apps", "App & Content Management", "App management and content controls", "▦", "4", "ניהול וחסימת אפליקציות ותוכן", "ניהול אפליקציות ובקרות תוכן"),
    Category("kiosk", "Launcher & Kiosk Modes", "Console and kiosk modes", "⌂", "5", "לאונצ'ר ומצבי קיוסק", "מצבי קונסולה וקיוסק"),
    Category("protection", "Self-Protection, Remote Control & Passwords", "Protection and administration", "⬡", "6", "הגנה עצמית, שליטה מרחוק וסיסמאות", "הגנה וניהול המכשיר"),
    Category("updates", "App Center & Updates", "Updates and app sources", "↓", "7", "מרכז האפליקציות ועדכונים", "עדכונים ומקורות אפליקציות"),
    Category("schedules", "Schedules, Routes & Location", "Limits, calendars and location", "◷", "8", "לוחות זמנים, מסלולים ומיקום", "מגבלות, לוחות שנה ומיקום"),
)

private fun categoryIcon(categoryId: String): ImageVector = when (categoryId) {
    "network" -> Icons.Default.Wifi
    "system" -> Icons.Default.Shield
    "communications" -> Icons.Default.Call
    "apps" -> Icons.Default.Apps
    "kiosk" -> Icons.Default.Home
    "protection" -> Icons.Default.Lock
    "updates" -> Icons.Default.Download
    "schedules" -> Icons.Default.Schedule
    else -> Icons.Default.Settings
}

private fun stageFiveProtection(rule: StageFiveGuardRule) = Protection(
    id = "guard_${rule.id}",
    title = rule.title,
    description = rule.description,
    titleHe = rule.titleHe,
    descriptionHe = rule.descriptionHe,
)

class MainActivity : ComponentActivity() {
    /**
     * Rights granted by the floating kiosk menu after password verification.
     * KIOSK_RESTRICTED (kiosk PIN): kiosk settings only, no main settings and
     * no safe exit. KIOSK_ADMIN / MAIN_ADMIN (master password): kiosk or main
     * settings respectively, with full admin rights.
     */
    enum class SettingsAccess { KIOSK_RESTRICTED, KIOSK_ADMIN, MAIN_ADMIN }

    companion object {
        const val EXTRA_OPEN_STAGE_NINE = "com.manul.lock.extra.OPEN_STAGE_NINE"

        // Same keys as the top-level gate extras in QrGateUi.kt.
        // MainActivity is exported, so a QR/NFC pin arriving as an
        // intent extra is never trusted here; gate credentials are
        // presented inside the password gate, verified and consumed
        // like a typed password (see PasswordGate / GateAlternatives).
        const val EXTRA_QR_PIN = "com.manul.lock.extra.QR_PIN"
        const val EXTRA_NFC_PIN = "com.manul.lock.extra.NFC_PIN"
        const val EXTRA_SETTINGS_ACCESS_TOKEN = "com.manul.lock.extra.SETTINGS_ACCESS_TOKEN"
        private val visibleActivities = java.util.concurrent.ConcurrentHashMap.newKeySet<MainActivity>()
        internal val settingsVisible: Boolean get() = visibleActivities.isNotEmpty()

        // One-time, short-lived, in-memory tokens. MainActivity is exported,
        // so a plain boolean/string extra could be spoofed by another app
        // into an admin session; only this process can issue a valid token,
        // and each token is consumed on first use.
        private val pendingSettingsAccess =
            java.util.concurrent.ConcurrentHashMap<String, Pair<SettingsAccess, Long>>()

        internal fun issueSettingsAccess(access: SettingsAccess): String {
            val now = System.currentTimeMillis()
            pendingSettingsAccess.entries.removeIf { it.value.second < now }
            val token = java.util.UUID.randomUUID().toString()
            pendingSettingsAccess[token] = access to (now + 60_000L)
            return token
        }

        private fun consumeSettingsAccess(token: String?): SettingsAccess? {
            if (token.isNullOrBlank()) return null
            val pending = pendingSettingsAccess.remove(token) ?: return null
            return pending.first.takeIf { pending.second >= System.currentTimeMillis() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.removeExtra(EXTRA_QR_PIN)
        intent?.removeExtra(EXTRA_NFC_PIN)
        visibleActivities.add(this)
        val app = application as ManulApplication
        val preferences = app.securePreferences
        val dpm = getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val settingsAccess = consumeSettingsAccess(
            intent?.getStringExtra(EXTRA_SETTINGS_ACCESS_TOKEN),
        )
        setContent {
            ManulApp(
                app = app,
                preferences = preferences,
                devicePolicyManager = dpm,
                initialAdminComponent = manulAdminComponent(this),
                settingsAccess = settingsAccess,
            )
        }
    }

    override fun onStart() {
        super.onStart()
        visibleActivities.add(this)
    }

    override fun onStop() {
        visibleActivities.remove(this)
        super.onStop()
        if (!isChangingConfigurations &&
            (application as ManulApplication).securePreferences.getBoolean("auto_close_ui", false)
        ) {
            finishAndRemoveTask()
        }
    }

    override fun onDestroy() {
        visibleActivities.remove(this)
        super.onDestroy()
    }
}

internal fun Modifier.controllerActivation(onClick: () -> Unit): Modifier =
    pointerHoverIcon(PointerIcon.Hand).onPreviewKeyEvent { event ->
        val keyCode = event.nativeKeyEvent.keyCode
        if (
            event.nativeKeyEvent.action == AndroidKeyEvent.ACTION_DOWN &&
            event.nativeKeyEvent.repeatCount == 0 &&
            (keyCode == AndroidKeyEvent.KEYCODE_BUTTON_A ||
                keyCode == AndroidKeyEvent.KEYCODE_DPAD_CENTER ||
                keyCode == AndroidKeyEvent.KEYCODE_ENTER ||
                keyCode == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER ||
                keyCode == AndroidKeyEvent.KEYCODE_SPACE)
        ) {
            onClick()
            true
        } else {
            false
        }
    }

@Composable
private fun ManulApp(
    app: ManulApplication,
    preferences: android.content.SharedPreferences,
    devicePolicyManager: DevicePolicyManager,
    initialAdminComponent: ComponentName,
    settingsAccess: MainActivity.SettingsAccess? = null,
) {
    val context = LocalContext.current
    val passwordManager = remember(preferences) { PasswordManager(EncryptedPasswordStore(preferences)) }
    val openStageNine = (context as? ComponentActivity)
        ?.intent?.getBooleanExtra(MainActivity.EXTRA_OPEN_STAGE_NINE, false) == true
    // Floating-menu rights, verified there by password and carried by a
    // one-time token. Restricted kiosk sessions must never reach the main
    // settings or safe-exit; admin sessions were already master-verified.
    val kioskSettingsOnly = settingsAccess == MainActivity.SettingsAccess.KIOSK_RESTRICTED
    val openKioskSettings = settingsAccess == MainActivity.SettingsAccess.KIOSK_RESTRICTED ||
        settingsAccess == MainActivity.SettingsAccess.KIOSK_ADMIN
    val openMainSettings = settingsAccess == MainActivity.SettingsAccess.MAIN_ADMIN
    var adminComponent by remember { mutableStateOf(initialAdminComponent) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var darkMode by remember { mutableStateOf(preferences.getBoolean("dark_mode", true)) }
    var checkboxMode by remember { mutableStateOf(preferences.getBoolean("checkbox_mode", false)) }
    var controlsOnRight by remember { mutableStateOf(preferences.getBoolean("controls_on_right", true)) }
    var hebrew by remember { mutableStateOf(preferences.getBoolean("hebrew", true)) }
    val strings = if (hebrew) HebrewStrings else EnglishStrings
    var updateChannel by remember {
        mutableStateOf(
            if (preferences.getString("update_channel", UpdateChannel.STABLE.name) == UpdateChannel.PREBUILD.name) {
                UpdateChannel.PREBUILD
            } else {
                UpdateChannel.STABLE
            },
        )
    }
    var updatesDisabled by remember { mutableStateOf(preferences.getBoolean("updates_disabled", false)) }
    var updateBusy by remember { mutableStateOf(false) }
    var updateStatus by remember { mutableStateOf("") }
    var downloadProgress by remember { mutableStateOf<Int?>(null) }
    var availableRelease by remember { mutableStateOf<GitHubRelease?>(null) }
    var screen by remember {
        mutableStateOf(
            when {
                openKioskSettings -> "stage_nine"
                openMainSettings -> "preferences"
                openStageNine && !passwordManager.settingsLocked -> "stage_nine"
                openStageNine -> "home"
                preferences.getBoolean("onboarding_done", false) -> "home"
                devicePolicyManager.isDeviceOwnerApp(context.packageName) -> "home"
                else -> "wizard"
            },
        )
    }
    var wifiAllowlistReturnScreen by remember { mutableStateOf("category") }
    var managementReturnScreen by remember { mutableStateOf("app_center") }
    var categoryReturnScreen by remember { mutableStateOf("home") }
    var browserSitesReturnScreen by remember { mutableStateOf("category") }
    var selectedCategory by remember { mutableStateOf<Category?>(null) }
    var showInfo by remember { mutableStateOf(false) }
    var showEmergency by remember { mutableStateOf(false) }
    var pendingPasswordAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var isAdminSessionUnlocked by remember {
        mutableStateOf(settingsAccess == MainActivity.SettingsAccess.MAIN_ADMIN ||
            settingsAccess == MainActivity.SettingsAccess.KIOSK_ADMIN)
    }
    var protectionListUnlocked by remember { mutableStateOf(false) }
    var appCenterAdmin by remember { mutableStateOf(false) }
    fun requireMaster(action: () -> Unit) {
        if (isAdminSessionUnlocked) action() else pendingPasswordAction = action
    }
    fun openSettings(action: () -> Unit) {
        if (passwordManager.settingsLocked) requireMaster(action) else action()
    }
    // Managing another device always requires the admin (master) password,
    // when one is set, regardless of the settings-lock toggle.
    fun openRemoteManagement(action: () -> Unit) {
        if (passwordManager.hasMasterPassword) requireMaster(action) else action()
    }
    fun openAppCenter() {
        when (passwordManager.appCenterAccess) {
            AppCenterAccess.OPEN -> { appCenterAdmin = true; screen = "app_center" }
            AppCenterAccess.UPDATES_ONLY -> { appCenterAdmin = isAdminSessionUnlocked; screen = "app_center" }
            AppCenterAccess.LOCKED -> requireMaster { appCenterAdmin = true; screen = "app_center" }
        }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (kioskSettingsOnly) {
                // Kiosk-PIN session: stay inside kiosk settings across
                // stop/start; never fall back to home/main settings and
                // never demand the master password for this screen.
                if (event == Lifecycle.Event.ON_START || event == Lifecycle.Event.ON_STOP) {
                    screen = "stage_nine"
                    showInfo = false
                    showEmergency = false
                    pendingPasswordAction = null
                    isAdminSessionUnlocked = false
                    protectionListUnlocked = false
                }
            } else if (event == Lifecycle.Event.ON_START && passwordManager.settingsLocked && !isAdminSessionUnlocked) {
                requireMaster { if (openStageNine) screen = "stage_nine" }
            } else if (event == Lifecycle.Event.ON_STOP) {
                isAdminSessionUnlocked = false
                protectionListUnlocked = false
                pendingPasswordAction = null
                if (passwordManager.settingsLocked || passwordManager.appCenterAccess != AppCenterAccess.OPEN) {
                    screen = "home"
                    showInfo = false
                }
                appCenterAdmin = passwordManager.appCenterAccess == AppCenterAccess.OPEN
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var protectionConsent by remember {
        mutableStateOf(preferences.getBoolean("self_protection_consent", false))
    }
    var categoryProtectionError by remember { mutableStateOf<String?>(null) }
    var checks by remember { mutableStateOf(emptyList<SetupCheck>()) }
    var accountCount by remember { mutableStateOf<Int?>(null) }
    var adbStatus by remember { mutableStateOf("") }
    var adbBusy by remember { mutableStateOf(false) }
    var adbConnected by remember {
        mutableStateOf(ManulAdbConnectionManager.get(context).isConnected())
    }
    var protectionStates by remember { mutableStateOf(emptyMap<String, Boolean>()) }
    LaunchedEffect(context, devicePolicyManager, preferences) {
        val initialProtectionStates = withContext(Dispatchers.IO) {
            devicePolicyProtections.associate {
                it.id to protectionIsActive(context, devicePolicyManager, it)
            } + stageFiveGuardRules.associate {
                it.preferenceKey to stageFiveProtectionIsActive(context, preferences, it)
            }
        }
        protectionStates = initialProtectionStates
    }
    var favoriteStates by remember {
        mutableStateOf(
            devicePolicyProtections.associate {
                it.id to preferences.getBoolean("favorite_${it.id}", false)
            } + stageFiveGuardRules.associate {
                "guard_${it.id}" to preferences.getBoolean("favorite_guard_${it.id}", false)
            },
        )
    }
    var protectionError by remember { mutableStateOf<String?>(null) }
    var allowedSsids by remember {
        mutableStateOf(preferences.getStringSet("allowed_wifi_ssids", emptySet()).orEmpty().toSet())
    }

    fun refreshProtections() {
        protectionStates = devicePolicyProtections.associate {
            it.id to protectionIsActive(context, devicePolicyManager, it)
        } + stageFiveGuardRules.associate {
            it.preferenceKey to stageFiveProtectionIsActive(context, preferences, it)
        }
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        if (protectionStates["wifi_lock"] == true && wifi.isWifiEnabled) {
            if (!wifi.setWifiEnabled(false)) {
                categoryProtectionError = strings.wifiDisableFailed
                app.recordLog("ERROR", "Android לא אפשר לכבות את ה-Wi-Fi לאחר הפעלת הנעילה.")
            }
        }
    }

    fun applyStageFiveGuard(rule: StageFiveGuardRule, enabled: Boolean): Boolean {
        if (enabled && rule.id != "status_bar" && rule.id != "settings_owner_hidden" &&
            !isManulAccessibilityServiceEnabled(context, SettingsAndShadeAccessibilityService::class.java)
        ) {
            categoryProtectionError = if (hebrew) {
                "יש להפעיל את שירות הנגישות של ההגדרות לפני הפעלת החסימה."
            } else {
                "Enable the Settings Accessibility service before using this guard."
            }
            return false
        }
        if (enabled && rule.id == "on_screen_keyword" &&
            preferences.getStringSet("guard_keywords", emptySet()).orEmpty().isEmpty()
        ) {
            categoryProtectionError = if (hebrew) "יש לשמור מילת מפתח לפני הפעלת החסימה." else "Save at least one keyword before enabling this guard."
            return false
        }
        if (rule.id == "settings_owner_hidden") {
            if (enabled) {
                categoryProtectionError = if (hebrew) {
                    "הסתרת הגדרות Android אינה זמינה כדי לשמור על אפשרות שחזור וגישה להגדרות המכשיר."
                } else {
                    "Hiding Android Settings is disabled to preserve device recovery and access."
                }
                return false
            }
            if (!devicePolicyManager.isDeviceOwnerApp(context.packageName)) {
                categoryProtectionError = strings.deviceOwnerRequired
                return false
            }
            try {
                if (devicePolicyManager.isApplicationHidden(adminComponent, "com.android.settings")) {
                    check(devicePolicyManager.setApplicationHidden(adminComponent, "com.android.settings", false)) {
                        "Android rejected restoring access to Settings."
                    }
                }
                check(devicePolicyManager.setStatusBarDisabled(
                    adminComponent, statusBarDisabled(preferences, OWNER_HIDE_SETTINGS, false),
                )) { "Android rejected restoring the status bar state." }
            } catch (failure: SecurityException) {
                categoryProtectionError = failure.localizedMessage ?: strings.protectionApplyFailed
                app.recordLog("ERROR", "שחזור הגישה להגדרות המערכת נכשל: ${failure.message}")
                return false
            } catch (failure: IllegalStateException) {
                categoryProtectionError = failure.localizedMessage ?: strings.protectionApplyFailed
                app.recordLog("ERROR", "שחזור הגישה להגדרות המערכת נכשל: ${failure.message}")
                return false
            }
        } else if (rule.id == "status_bar" && devicePolicyManager.isDeviceOwnerApp(context.packageName)) {
            try {
                check(devicePolicyManager.setStatusBarDisabled(adminComponent, statusBarDisabled(preferences, rule.preferenceKey, enabled))) {
                    if (hebrew) "Android לא אישר את שינוי שורת המצב." else "Android rejected the status bar change."
                }
            } catch (error: SecurityException) {
                categoryProtectionError = error.localizedMessage ?: strings.deviceOwnerRequired
                app.recordLog("ERROR", "Android דחה שינוי של שורת המצב: ${error.message}")
                return false
            } catch (error: IllegalStateException) {
                categoryProtectionError = error.localizedMessage ?: strings.protectionApplyFailed
                app.recordLog("ERROR", "Android דחה שינוי של שורת המצב: ${error.message}")
                return false
            }
        } else if (rule.id == "status_bar" && enabled) {
            categoryProtectionError = strings.deviceOwnerRequired
            return false
        }
        preferences.edit().putBoolean(rule.preferenceKey, enabled).apply()
        protectionStates = protectionStates + (rule.preferenceKey to enabled)
        categoryProtectionError = null
        return true
    }

    fun applyProtection(protection: Protection, enabled: Boolean) {
        if (protection in stageSevenProtections) {
            val whatsappRule = protection.id == ParentalControlPreferences.WHATSAPP_CHANNELS ||
                protection.id == ParentalControlPreferences.WHATSAPP_STATUS
            val requiredService = if (whatsappRule) WhatsAppGuardAccessibilityService::class.java
                else MediaAndKeywordAccessibilityService::class.java
            if (enabled && !isManulAccessibilityServiceEnabled(context, requiredService)) {
                categoryProtectionError = if (hebrew) {
                    "יש להפעיל את שירות הנגישות המתאים לפני הפעלת החסימה."
                } else {
                    "Enable the corresponding Accessibility service before using this guard."
                }
                return
            }
            preferences.edit().putBoolean(protection.id, enabled).apply()
            protectionStates = protectionStates + (protection.id to enabled)
            categoryProtectionError = null
            return
        }
        val preferenceOnly = protection.id in setOf(
            "watermark", "incoming_calls", "auto_rotate",
            "disable_archive", "force_stop_clear", "open_app", "block_app_stop_settings",
        )
        if (!preferenceOnly && !devicePolicyManager.isDeviceOwnerApp(context.packageName)) {
            categoryProtectionError = strings.deviceOwnerRequired
            return
        }
        var warning: String? = null
        try {
            when (protection.id) {
                "wifi_lock" -> {
                    val appContext = context.applicationContext
                    val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                    val preferences = (appContext as ManulApplication).securePreferences
                    val restoreWifiKey = "wifi_lock_restore_enabled"
                    if (enabled) {
                        // Remember the original state; unlocking restores Wi-Fi only if it was on before.
                        if (!preferences.contains(restoreWifiKey)) {
                            check(preferences.edit().putBoolean(restoreWifiKey, wifi.isWifiEnabled).commit()) {
                                "Could not remember the original Wi-Fi state."
                            }
                        }
                        if (wifi.isWifiEnabled && !wifi.setWifiEnabled(false)) {
                            preferences.edit().remove(restoreWifiKey).apply()
                            throw IllegalStateException(strings.wifiDisableFailed)
                        }
                        setRestriction(context, devicePolicyManager, adminComponent, UserManager.DISALLOW_CONFIG_WIFI, true)
                    } else {
                        setRestriction(context, devicePolicyManager, adminComponent, UserManager.DISALLOW_CONFIG_WIFI, false)
                        val shouldRestoreWifi = preferences.getBoolean(restoreWifiKey, false)
                        preferences.edit().remove(restoreWifiKey).apply()
                        val anotherPolicyStillLocksWifiSettings =
                            devicePolicyManager.getUserRestrictions(adminComponent)
                                .getBoolean(UserManager.DISALLOW_CONFIG_WIFI, false)
                        if (shouldRestoreWifi && !anotherPolicyStillLocksWifiSettings &&
                            !wifi.isWifiEnabled && !wifi.setWifiEnabled(true)
                        ) {
                            throw IllegalStateException(strings.wifiDisableFailed)
                        }
                    }
                }
                "wifi_allowlist" -> {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                        throw UnsupportedOperationException(strings.wifiAllowlistUnsupported)
                    }
                    if (enabled && allowedSsids.isEmpty()) {
                        throw IllegalStateException(
                            if (hebrew) "יש להוסיף לפחות רשת Wi-Fi מותרת אחת לפני הפעלה." else
                                "Add at least one allowed Wi-Fi network before enabling.",
                        )
                    }
                    devicePolicyManager.setWifiSsidPolicy(
                        if (enabled) {
                            WifiSsidPolicy(
                                WifiSsidPolicy.WIFI_SSID_POLICY_TYPE_ALLOWLIST,
                                allowedSsids.mapTo(mutableSetOf()) {
                                    android.net.wifi.WifiSsid.fromBytes(it.toByteArray(Charsets.UTF_8))
                                },
                            )
                        } else {
                            null
                        },
                    )
                }
                "mobile_data" -> {
                    if (enabled && !isManulAccessibilityServiceEnabled(context, SettingsAndShadeAccessibilityService::class.java)) {
                        throw IllegalStateException(
                            if (hebrew) "יש להפעיל את שירות הנגישות של ההגדרות לפני הפעלת החסימה." else
                                "Enable the Settings Accessibility service before using this guard.",
                        )
                    }
                    val mobileSettings = mobileNetworkSettingsEnabled(context, devicePolicyManager)
                    val lockSettings = keepMobileNetworkSettingsLocked(enabled, mobileSettings)
                    setRestriction(
                        context,
                        devicePolicyManager,
                        adminComponent,
                        UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS,
                        lockSettings,
                    )
                    check(devicePolicyManager.getUserRestrictions(adminComponent)
                        .getBoolean(UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS, false) == lockSettings) {
                        strings.protectionApplyFailed
                    }
                    preferences.edit()
                        .putBoolean("mobile_networks", mobileSettings)
                        .putBoolean("mobile_data", enabled)
                        .apply()
                    if (enabled) {
                        if (!preferences.contains("mobile_data_restore_enabled")) {
                            val telephony = context.getSystemService(Context.TELEPHONY_SERVICE) as? android.telephony.TelephonyManager
                            val original = runCatching { telephony?.isDataEnabled }.getOrNull()
                            if (original != null) preferences.edit().putBoolean("mobile_data_restore_enabled", original).commit()
                        }
                        val attempt = requestMobileDataOff(context)
                        warning = if (hebrew) {
                            when (attempt) {
                                MobileDataAttempt.DISABLED -> "הנתונים כובו במנוי ברירת המחדל. ודאו גם שאר המנויים; הנגישות היא כמיטב יכולתה."
                                MobileDataAttempt.REQUESTED -> "נשלחה בקשת כיבוי, אך לא אומת מצב הנתונים. ודאו במכשיר."
                                MobileDataAttempt.UNAVAILABLE -> "Android דחתה או אינה תומכת בכיבוי ישיר. הנגישות תנסה לכבות מתג מזוהה כשהוא מוצג; ודאו במכשיר."
                            }
                        } else {
                            when (attempt) {
                                MobileDataAttempt.DISABLED -> "Data is off for the default subscription. Verify other subscriptions; Accessibility is best effort."
                                MobileDataAttempt.REQUESTED -> "The disable request was sent, but the data state could not be verified."
                                MobileDataAttempt.UNAVAILABLE -> "Android denied or does not support direct control. Accessibility will try a visible, identified switch; verify on the device."
                            }
                        }
                    } else {
                        val shouldRestore = preferences.getBoolean("mobile_data_restore_enabled", false)
                        preferences.edit().remove("mobile_data_restore_enabled").apply()
                        warning = if (shouldRestore) {
                            when (requestMobileDataOn(context)) {
                                MobileDataAttempt.DISABLED -> if (hebrew) "הנתונים הסלולריים הוחזרו למצב הקודם." else "Mobile data was restored to its previous state."
                                else -> if (hebrew) "נשלחה בקשת הפעלה מחדש של הנתונים; ודאו במכשיר." else "A mobile data restore request was sent; verify on the device."
                            }
                        } else null
                    }
                }
                "mobile_networks" -> {
                    val lockSettings = keepMobileNetworkSettingsLocked(preferences.getBoolean("mobile_data", false), enabled)
                    setRestriction(
                        context,
                        devicePolicyManager,
                        adminComponent,
                        UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS,
                        lockSettings,
                    )
                    check(devicePolicyManager.getUserRestrictions(adminComponent)
                        .getBoolean(UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS, false) == lockSettings) {
                        strings.protectionApplyFailed
                    }
                    preferences.edit().putBoolean("mobile_networks", enabled).apply()
                }
                "camera" -> {
                    if (enabled && !preferences.contains("camera_restore_disabled")) {
                        preferences.edit().putBoolean("camera_restore_disabled", devicePolicyManager.getCameraDisabled(adminComponent)).commit()
                    }
                    val target = if (enabled) true else preferences.getBoolean("camera_restore_disabled", false)
                    devicePolicyManager.setCameraDisabled(adminComponent, target)
                    if (!enabled) preferences.edit().remove("camera_restore_disabled").apply()
                }
                "screen_capture", "third_party_capture" -> {
                    val current = CaptureRestrictions(
                        screen = preferences.getBoolean(
                            "screen_capture",
                            devicePolicyManager.getScreenCaptureDisabled(adminComponent),
                        ),
                        thirdParty = preferences.getBoolean("third_party_capture", false),
                    )
                    val updated = if (protection.id == "screen_capture") {
                        current.withScreen(enabled)
                    } else {
                        current.withThirdParty(enabled)
                    }
                    devicePolicyManager.setScreenCaptureDisabled(adminComponent, updated.platformBlocked)
                    check(devicePolicyManager.getScreenCaptureDisabled(adminComponent) == updated.platformBlocked) {
                        strings.protectionApplyFailed
                    }
                    preferences.edit()
                        .putBoolean("screen_capture", updated.screen)
                        .putBoolean("third_party_capture", updated.thirdParty)
                        .apply()
                }
                "nfc" -> {
                    if (enabled && Build.VERSION.SDK_INT < 35 &&
                        !isManulAccessibilityServiceEnabled(context, SettingsAndShadeAccessibilityService::class.java)
                    ) {
                        throw IllegalStateException(
                            if (hebrew) "בגרסה זו נדרש שירות הנגישות של מנעול; הוא אינו מבטיח כיבוי NFC." else
                                "This version requires Manul's Accessibility service; it cannot guarantee the NFC radio is off.",
                        )
                    }
                    setRestriction(context, devicePolicyManager, adminComponent, UserManager.DISALLOW_OUTGOING_BEAM, enabled)
                    if (Build.VERSION.SDK_INT >= 35) {
                        setRestriction(context, devicePolicyManager, adminComponent, UserManager.DISALLOW_NEAR_FIELD_COMMUNICATION_RADIO, enabled)
                    }
                    preferences.edit().putBoolean("nfc", enabled).apply()
                }
                "auto_rotate" -> {
                    if (!Settings.System.canWrite(context)) {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).setData(Uri.parse("package:${context.packageName}")))
                        throw SecurityException("אנדרואיד דורשת אישור שינוי הגדרות מערכת.")
                    }
                    if (enabled && !preferences.contains("auto_rotate_restore_value")) {
                        val original = Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1)
                        preferences.edit().putInt("auto_rotate_restore_value", original).commit()
                    }
                    val targetRotation = if (enabled) 0 else preferences.getInt("auto_rotate_restore_value", 1)
                    check(Settings.System.putInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, targetRotation)) {
                        if (hebrew) "Android לא אישר את שינוי הסיבוב האוטומטי." else "Android rejected the auto-rotate change."
                    }
                    if (!enabled) preferences.edit().remove("auto_rotate_restore_value").apply()
                    preferences.edit().putBoolean("auto_rotate", enabled).apply()
                }
                "auto_time" -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        if (enabled) {
                            if (!preferences.contains("auto_time_restore_enabled")) {
                                val original = Settings.Global.getInt(context.contentResolver, Settings.Global.AUTO_TIME, 1) == 1
                                preferences.edit().putBoolean("auto_time_restore_enabled", original).commit()
                            }
                            devicePolicyManager.setAutoTimeEnabled(adminComponent, true)
                        } else if (preferences.contains("auto_time_restore_enabled")) {
                            devicePolicyManager.setAutoTimeEnabled(adminComponent, preferences.getBoolean("auto_time_restore_enabled", true))
                            preferences.edit().remove("auto_time_restore_enabled").apply()
                        }
                        setRestriction(
                            context,
                            devicePolicyManager,
                            adminComponent,
                            UserManager.DISALLOW_CONFIG_DATE_TIME,
                            enabled || preferences.getBoolean("auto_timezone", false),
                        )
                    } else {
                        devicePolicyManager.setAutoTimeRequired(adminComponent, enabled)
                    }
                    preferences.edit().putBoolean("auto_time", enabled).apply()
                }
                "auto_timezone" -> {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                        throw UnsupportedOperationException(
                            if (hebrew) "נעילת אזור זמן אוטומטי דורשת Android 11 ומעלה." else
                                "Requiring automatic timezone needs Android 11 or later.",
                        )
                    }
                    if (enabled) {
                        if (!preferences.contains("auto_timezone_restore_enabled")) {
                            val original = Settings.Global.getInt(context.contentResolver, Settings.Global.AUTO_TIME_ZONE, 1) == 1
                            preferences.edit().putBoolean("auto_timezone_restore_enabled", original).commit()
                        }
                        devicePolicyManager.setAutoTimeZoneEnabled(adminComponent, true)
                    } else if (preferences.contains("auto_timezone_restore_enabled")) {
                        devicePolicyManager.setAutoTimeZoneEnabled(adminComponent, preferences.getBoolean("auto_timezone_restore_enabled", true))
                        preferences.edit().remove("auto_timezone_restore_enabled").apply()
                    }
                    setRestriction(
                        context,
                        devicePolicyManager,
                        adminComponent,
                        UserManager.DISALLOW_CONFIG_DATE_TIME,
                        enabled || preferences.getBoolean("auto_time", false),
                    )
                    preferences.edit().putBoolean("auto_timezone", enabled).apply()
                }
                "keyguard" -> {
                    check(devicePolicyManager.setKeyguardDisabled(adminComponent, enabled)) {
                        if (hebrew) "Android לא אישר את שינוי מסך הנעילה." else "Android did not allow the keyguard change."
                    }
                    preferences.edit().putBoolean("keyguard", enabled).apply()
                }
                "lockscreen_notifications" -> {
                    val currentFlags = devicePolicyManager.getKeyguardDisabledFeatures(adminComponent)
                    val targetFlags = resolveKeyguardDisabledFeatures(
                        currentFlags = currentFlags,
                        secureNotificationsFlag = DevicePolicyManager.KEYGUARD_DISABLE_SECURE_NOTIFICATIONS,
                        blocked = enabled,
                    )
                    devicePolicyManager.setKeyguardDisabledFeatures(adminComponent, targetFlags)
                    check(devicePolicyManager.getKeyguardDisabledFeatures(adminComponent) == targetFlags) {
                        if (hebrew) "Android לא אישר את שינוי התראות מסך הנעילה." else
                            "Android did not apply the lockscreen notification policy."
                    }
                    check(preferences.edit().putBoolean("lockscreen_notifications", enabled).commit()) {
                        "Could not save lockscreen notification policy state."
                    }
                }
                "backup_service" -> {
                    if (enabled && !preferences.contains("backup_restore_enabled")) {
                        preferences.edit().putBoolean("backup_restore_enabled", devicePolicyManager.isBackupServiceEnabled(adminComponent)).commit()
                    }
                    val targetBackup = if (enabled) false else preferences.getBoolean("backup_restore_enabled", true)
                    devicePolicyManager.setBackupServiceEnabled(adminComponent, targetBackup)
                    if (!enabled) preferences.edit().remove("backup_restore_enabled").apply()
                    preferences.edit().putBoolean("backup_service", enabled).apply()
                }
                "frp" -> {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                        throw UnsupportedOperationException(
                            if (hebrew) "מדיניות FRP מותאמת דורשת Android 11 ומעלה." else
                                "Custom FRP policy requires Android 11 or later.",
                        )
                    }
                    if (enabled) {
                        screen = "frp"
                        return
                    }
                    devicePolicyManager.setFactoryResetProtectionPolicy(adminComponent, null)
                }
                "watermark" -> {
                    if (enabled) {
                        if (!Settings.canDrawOverlays(context)) {
                            context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).setData(Uri.parse("package:${context.packageName}")))
                            throw SecurityException("נדרשת הרשאת הצגה מעל אפליקציות.")
                        }
                        preferences.edit().putBoolean("watermark", true).apply()
                        try {
                            context.startForegroundService(Intent(context, WatermarkOverlayService::class.java))
                        } catch (error: RuntimeException) {
                            preferences.edit().putBoolean("watermark", false).apply()
                            throw error
                        }
                    } else {
                        preferences.edit().putBoolean("watermark", false).apply()
                        context.stopService(Intent(context, WatermarkOverlayService::class.java))
                    }
                }
                "incoming_calls" -> {
                    if (enabled) {
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                            throw UnsupportedOperationException(
                                if (hebrew) "סינון שיחות זה דורש Android 10 ומעלה." else
                                    "This call screening requires Android 10 or later.",
                            )
                        }
                        val roleManager = context.getSystemService(android.app.role.RoleManager::class.java)
                        if (!roleManager.isRoleHeld(android.app.role.RoleManager.ROLE_CALL_SCREENING)) {
                            context.startActivity(
                                roleManager.createRequestRoleIntent(android.app.role.RoleManager.ROLE_CALL_SCREENING)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                            throw IllegalStateException(
                                if (hebrew) "אשרו את תפקיד סינון השיחות והפעילו שוב את המתג." else
                                    "Approve the call screening role, then enable the switch again.",
                            )
                        }
                    }
                    preferences.edit().putBoolean("incoming_calls", enabled).apply()
                }
                "block_app_stop_settings" -> {
                    AppStopBlock.setEnabled(context, preferences, enabled, hebrew)
                }
                "disable_archive", "force_stop_clear", "open_app" -> {
                    if (enabled && !isManulAccessibilityServiceEnabled(context, SettingsAndShadeAccessibilityService::class.java)) {
                        throw IllegalStateException(
                            if (hebrew) "יש להפעיל את שירות הנגישות של ההגדרות לפני הפעלת החסימה." else
                                "Enable the Settings Accessibility service before using this guard.",
                        )
                    }
                    preferences.edit().putBoolean(protection.id, enabled).apply()
                }
                "microphone" -> {
                    val audio = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                    if (enabled) {
                        if (!preferences.contains("microphone_restore_muted")) {
                            check(preferences.edit().putBoolean("microphone_restore_muted", audio.isMicrophoneMute).commit())
                        }
                        audio.isMicrophoneMute = true
                    }
                    setRestriction(context, devicePolicyManager, adminComponent, UserManager.DISALLOW_UNMUTE_MICROPHONE, enabled)
                    if (!enabled) {
                        audio.isMicrophoneMute = preferences.getBoolean("microphone_restore_muted", false)
                        preferences.edit().remove("microphone_restore_muted").apply()
                    }
                    preferences.edit().putBoolean("microphone", enabled).apply()
                }
                else -> {
                    val restriction = protection.restriction
                        ?: throw IllegalArgumentException(strings.protectionNotSupported)
                    setRestriction(context, devicePolicyManager, adminComponent, restriction, enabled)
                }
            }
            categoryProtectionError = warning
            refreshProtections()
            check(protectionStates[protection.id] == enabled) {
                if (hebrew) "מצב ההגבלה לא השתנה; ייתכן שמדיניות אחרת עדיין פעילה." else
                    "The restriction did not reach the requested state; another policy may still be active."
            }
            app.recordLog("INFO", "${protection.titleHe}: ${if (enabled) "הופעלה" else "כובתה"}.")
        } catch (error: SecurityException) {
            categoryProtectionError = error.localizedMessage ?: strings.protectionApplyFailed
        } catch (error: IllegalArgumentException) {
            categoryProtectionError = error.localizedMessage ?: strings.protectionApplyFailed
        } catch (error: IllegalStateException) {
            categoryProtectionError = error.localizedMessage ?: strings.protectionApplyFailed
        } catch (error: UnsupportedOperationException) {
            categoryProtectionError = error.localizedMessage ?: strings.protectionApplyFailed
        }
        categoryProtectionError?.takeIf { it != warning }?.let {
            app.recordLog("ERROR", "הפעלת הגנה ${protection.titleHe} נכשלה: $it")
        }
    }

    fun applySelfProtection() {
        if (!safeCheck(false) { devicePolicyManager.isDeviceOwnerApp(context.packageName) }) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val shouldProtectSelf = preferences.getBoolean("self_protection_consent", false)
        if (shouldProtectSelf && !isUserAppFlags(context.applicationInfo.flags)) {
            protectionError = if (hebrew) "לא ניתן לחסום הסרה של אפליקציית מערכת." else "A system app cannot be blocked from uninstall."
            app.recordLog("ERROR", protectionError.orEmpty())
            return
        }
        try {
            val snapshotKey = "self_uninstall_blocked"
            val targetBlocked = if (shouldProtectSelf) {
                if (AppStateMemory.originalValue(preferences, context.packageName, snapshotKey) == null) {
                    AppStateMemory.rememberOriginalValue(preferences, context.packageName, snapshotKey, "false")
                }
                true
            } else {
                (AppStateMemory.originalValue(preferences, context.packageName, snapshotKey) ?: "false").toBooleanStrict()
            }
            devicePolicyManager.setUninstallBlocked(adminComponent, context.packageName, targetBlocked)
            check(devicePolicyManager.isUninstallBlocked(adminComponent, context.packageName) == targetBlocked) {
                "Android rejected the uninstall protection state."
            }
            if (!shouldProtectSelf) {
                AppStateMemory.clearOriginalValue(preferences, context.packageName, snapshotKey)
            }
            protectionError = null
        } catch (error: Exception) {
            protectionError = error.localizedMessage ?: "Android rejected the uninstall protection request."
            app.recordLog("ERROR", "שינוי הגנת ההסרה נכשל: ${error.localizedMessage ?: "הרשאה נדחתה"}")
        }
    }

    LaunchedEffect(context, preferences) {
        if (preferences.getBoolean(OWNER_HIDE_SETTINGS, false) &&
            devicePolicyManager.isDeviceOwnerApp(context.packageName)
        ) {
            try {
                withContext(Dispatchers.IO) {
                    if (devicePolicyManager.isApplicationHidden(adminComponent, "com.android.settings")) {
                        check(devicePolicyManager.setApplicationHidden(adminComponent, "com.android.settings", false)) {
                            "Android rejected restoring access to Settings during startup."
                        }
                    }
                    check(devicePolicyManager.setStatusBarDisabled(
                        adminComponent, statusBarDisabled(preferences, OWNER_HIDE_SETTINGS, false),
                    )) { "Android rejected restoring the status bar state during startup." }
                }
                check(preferences.edit().putBoolean(OWNER_HIDE_SETTINGS, false).commit())
                protectionStates = protectionStates + (OWNER_HIDE_SETTINGS to false)
            } catch (failure: Exception) {
                categoryProtectionError = failure.localizedMessage ?: strings.protectionApplyFailed
                app.recordLog("ERROR", "שחזור גישה להגדרות Android בעת הפעלה נכשל: ${failure.message}")
            }
        }
    }

    suspend fun refreshSetupChecks() {
        val latest = collectSetupChecks(context, accountCount)
        checks = latest
        app.database.setupCheckDao().saveAll(latest)
    }

    fun refreshAccounts() {
        accountCount = if (
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.GET_ACCOUNTS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            try {
                AccountManager.get(context).getAccountsByType("com.google").size
            } catch (error: Exception) {
                app.recordLog("ERROR", "בדיקת חשבונות Google נדחתה: ${error.localizedMessage ?: "הרשאה נדחתה"}")
                null
            }
        } else {
            null
        }
    }

    val accountsPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) refreshAccounts() else accountCount = null
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            WirelessAdbGuide.start(context, strings.pairingCodePrompt)
        } else {
            adbStatus = if (hebrew) {
                "כדי להזין את קוד הצימוד דרך ההודעה, יש לאשר למנעול התראות. אפשר לאשר זאת בהגדרות האפליקציה."
            } else {
                "Allow Manul notifications to enter the pairing code from the notification. You can enable this in the app's Android notification settings."
            }
            app.recordLog("INFO", "הרשאת התראות נדחתה; לא ניתן להציג את שדה קוד הצימוד בהודעה.")
        }
    }
    LaunchedEffect(Unit) {
        adbConnected = ManulAdbConnectionManager.get(context).isConnected()
        refreshAccounts()
        applySelfProtection()
        refreshProtections()
    }
    LaunchedEffect(accountCount) {
        refreshSetupChecks()
    }

    DisposableEffect(lifecycleOwner, protectionConsent, accountCount, hebrew) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                adminComponent = manulAdminComponent(context)
                adbConnected = ManulAdbConnectionManager.get(context).isConnected()
                refreshAccounts()
                applySelfProtection()
                refreshProtections()
                scope.launch { refreshSetupChecks() }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun visibleUpdateError(error: Throwable): String? {
        return error.localizedMessage?.let {
            redactRepository(it, GitHubUpdateManager.DEFAULT_OWNER, GitHubUpdateManager.DEFAULT_REPO)
        }
    }

    val checkForUpdates = {
        if (!updatesDisabled && !updateBusy) {
            updateBusy = true
            updateStatus = strings.checkingUpdates
            availableRelease = null
            scope.launch {
                try {
                    val release = withContext(Dispatchers.IO) {
                        GitHubUpdateManager.checkForUpdate(
                            updateChannel,
                            GitHubUpdateManager.DEFAULT_OWNER,
                            GitHubUpdateManager.DEFAULT_REPO,
                            preferences.getString("github_pat", null),
                        )
                    }
                    availableRelease = release
                    updateStatus = if (release.hasUpdate) {
                        strings.updateAvailable(release.versionName)
                    } else {
                        strings.upToDate(release.versionName)
                    }
                    if (release.hasUpdate && preferences.getBoolean("app_update_notifications", false) &&
                        app.database.ignoredUpdateDao().observeAll().first().none { it.packageName == context.packageName }
                    ) {
                        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            manager.createNotificationChannel(
                                NotificationChannel("manul_updates", "Manul updates", NotificationManager.IMPORTANCE_DEFAULT),
                            )
                        }
                        val notification = NotificationCompat.Builder(context, "manul_updates")
                            .setSmallIcon(R.drawable.ic_manul)
                            .setContentTitle(if (hebrew) "עדכון מנעול זמין" else "Manul update available")
                            .setContentText(release.versionName)
                            .setAutoCancel(true)
                            .build()
                        manager.notify(7601, notification)
                    }
                    app.recordLog("INFO", "בדיקת עדכונים: נמצאה גרסה ${release.versionName}.")
                } catch (error: IOException) {
                    updateStatus = strings.updateFailed(visibleUpdateError(error))
                    app.recordLog("ERROR", "בדיקת עדכונים נכשלה: ${error.localizedMessage ?: error.javaClass.simpleName}")
                } catch (error: org.json.JSONException) {
                    updateStatus = strings.updateFailed(visibleUpdateError(error))
                    app.recordLog("ERROR", "בדיקת עדכונים נכשלה: ${error.localizedMessage ?: error.javaClass.simpleName}")
                } catch (error: IllegalArgumentException) {
                    updateStatus = strings.updateFailed(visibleUpdateError(error))
                    app.recordLog("ERROR", "בדיקת עדכונים נכשלה: ${error.localizedMessage ?: error.javaClass.simpleName}")
                } catch (error: IllegalStateException) {
                    updateStatus = strings.updateFailed(visibleUpdateError(error))
                    app.recordLog("ERROR", "בדיקת עדכונים נכשלה: ${error.localizedMessage ?: error.javaClass.simpleName}")
                } catch (error: SecurityException) {
                    updateStatus = strings.updateFailed(visibleUpdateError(error))
                    app.recordLog("ERROR", "בדיקת עדכונים נכשלה: ${error.localizedMessage ?: error.javaClass.simpleName}")
                } finally {
                    updateBusy = false
                }
            }
        }
    }
    val installAvailableUpdate = {
        val release = availableRelease
        if (release != null && release.hasUpdate && !updatesDisabled && !updateBusy) {
            updateBusy = true
            updateStatus = strings.downloadingUpdate
            downloadProgress = 0
            scope.launch {
                try {
                    val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
                    val apk = withContext(Dispatchers.IO) {
                        GitHubUpdateManager.downloadApk(
                            context,
                            release,
                            java.io.File(context.cacheDir, "manul-update.apk"),
                            preferences.getString("github_pat", null),
                        ) { progress ->
                            mainHandler.post { downloadProgress = progress }
                        }
                    }
                    if (updatesDisabled) {
                        updateStatus = strings.updateCancelled
                        app.recordLog("INFO", "ההתקנה בוטלה כי העדכונים הושבתו בזמן ההורדה.")
                        return@launch
                    }
                    app.recordLog("INFO", "הורדת גרסה ${release.versionName} הסתיימה; התקנת העדכון החלה.")
                    updateStatus = strings.installingUpdate
                    downloadProgress = null
                    withContext(Dispatchers.IO) { installUpdate(context, apk, silentWhenDeviceOwner = true) }
                } catch (error: IOException) {
                    updateStatus = strings.updateFailed(visibleUpdateError(error))
                    app.recordLog("ERROR", "התקנת עדכון נכשלה: ${error.localizedMessage ?: error.javaClass.simpleName}")
                } catch (error: IllegalArgumentException) {
                    updateStatus = strings.updateFailed(visibleUpdateError(error))
                    app.recordLog("ERROR", "התקנת עדכון נכשלה: ${error.localizedMessage ?: error.javaClass.simpleName}")
                } catch (error: IllegalStateException) {
                    updateStatus = strings.updateFailed(visibleUpdateError(error))
                    app.recordLog("ERROR", "התקנת עדכון נכשלה: ${error.localizedMessage ?: error.javaClass.simpleName}")
                } catch (error: SecurityException) {
                    updateStatus = strings.updateFailed(visibleUpdateError(error))
                    app.recordLog("ERROR", "התקנת עדכון נכשלה: ${error.localizedMessage ?: error.javaClass.simpleName}")
                } finally {
                    updateBusy = false
                    downloadProgress = null
                }
            }
        }
    }

    LaunchedEffect(showInfo, screen, updateChannel, updatesDisabled) {
        if ((showInfo || screen == "app_center") && availableRelease == null && !updatesDisabled) {
            checkForUpdates()
        }
    }

    val background = if (darkMode) DarkBackground else LightBackground
    val surface = if (darkMode) DarkSurface else LightSurface
    val contentColor = if (darkMode) DarkPrimaryText else ManulPalette.lightText
    val colorScheme = manulColorScheme(darkMode)

    BackHandler(enabled = showInfo || showEmergency || screen != "home") {
        when {
            showInfo -> showInfo = false
            showEmergency -> showEmergency = false
            screen == "category" -> {
                screen = categoryReturnScreen
                selectedCategory = null
            }
            screen == "stage_nine" -> {
                if (openStageNine || openKioskSettings) (context as? Activity)?.finish() else screen = "home"
            }
            screen == "wifi_allowlist" -> screen = wifiAllowlistReturnScreen
            screen == "remote_management" || screen == "nfc_unlock" || screen == "app_lock" -> screen = categoryReturnScreen
            screen == "stage_five" -> screen = "category"
            screen == "uninstall_picker" -> screen = "category"
            screen == "manul_browser" -> screen = "category"
            screen == "browser_sites" -> screen = browserSitesReturnScreen
            screen == "app_catalog" || screen == "netfree" -> screen = managementReturnScreen
            screen == "device_health" || screen == "installation_management" -> screen = "preferences"
            screen == "provisioner" -> screen = "initial_setup"
            screen == "initial_setup" || screen == "factory_qr" -> screen = "home"
            screen == "app_center" || screen == "preferences" || screen == "logs" ||
                screen == "favorites" || screen == "parental_controls" -> screen = "home"
            screen == "wizard" -> screen = "home"
            screen == "dns_filtering" -> screen = categoryReturnScreen
            screen == "frp" || screen == "watermark" -> screen = "category"
            screen == "app_management" -> screen = "home"
            else -> screen = "home"
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = ManulTypography,
        shapes = ManulShapes,
    ) {
      androidx.compose.runtime.CompositionLocalProvider(
        LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr,
      ) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
        ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(background)
                .safeDrawingPadding()
                .focusGroup()
                .onPreviewKeyEvent { event ->
                    val native = event.nativeKeyEvent
                    val keyCode = native.keyCode
                    if (
                        native.action == AndroidKeyEvent.ACTION_DOWN &&
                        native.repeatCount == 0 &&
                        (keyCode == AndroidKeyEvent.KEYCODE_ESCAPE ||
                            keyCode == AndroidKeyEvent.KEYCODE_BACK ||
                            keyCode == AndroidKeyEvent.KEYCODE_BUTTON_B)
                    ) {
                        when {
                            showInfo -> showInfo = false
                            showEmergency -> showEmergency = false
                            screen == "wifi_allowlist" -> screen = wifiAllowlistReturnScreen
                            screen == "remote_management" || screen == "nfc_unlock" || screen == "app_lock" -> screen = categoryReturnScreen
                            screen == "stage_five" -> screen = "category"
                            screen == "uninstall_picker" -> screen = "category"
                            screen == "manul_browser" -> screen = "category"
                            screen == "browser_sites" -> screen = browserSitesReturnScreen
                            screen == "app_catalog" || screen == "netfree" ||
                                screen == "quick_setup" || screen == "qr_provisioning" -> screen = managementReturnScreen
                            screen == "device_health" -> screen = "preferences"
                            screen == "favorites" || screen == "parental_controls" -> screen = "home"
                            screen == "provisioner" -> screen = "initial_setup"
                            screen == "initial_setup" || screen == "factory_qr" -> screen = "home"
                            screen == "category" -> {
                                screen = categoryReturnScreen
                                selectedCategory = null
                            }
                            screen == "stage_nine" -> {
                                if (openStageNine || openKioskSettings) (context as? Activity)?.finish() else screen = "home"
                            }
                            screen != "home" && screen != "wizard" -> {
                                screen = "home"
                                selectedCategory = null
                            }
                            screen == "wizard" -> {
                                preferences.edit().putBoolean("onboarding_done", true).apply()
                                screen = "home"
                            }
                        }
                        true
                    } else {
                        false
                    }
                },
        ) {
            when (screen) {
                "wizard" -> OnboardingScreen(
                    strings = strings,
                    checks = checks,
                    accountCount = accountCount,
                    checkboxMode = checkboxMode,
                    controlsOnRight = controlsOnRight,
                    protectionConsent = protectionConsent,
                    onProtectionConsent = {
                        protectionConsent = it
                        preferences.edit().putBoolean("self_protection_consent", it).apply()
                        applySelfProtection()
                    },
                    protectionError = protectionError,
                    adbStatus = adbStatus,
                    adbBusy = adbBusy,
                    adbConnected = adbConnected,
                    onRequestAccounts = {
                        accountsPermissionLauncher.launch(android.Manifest.permission.GET_ACCOUNTS)
                    },
                    onRefreshAccounts = { refreshAccounts() },
                    onOpenSettings = { intent ->
                        val isWirelessDebuggingSettings =
                            intent.action == "android.settings.WIRELESS_DEBUGGING_SETTINGS" ||
                                intent.action == Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
                        if (isWirelessDebuggingSettings) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                ContextCompat.checkSelfPermission(
                                    context,
                                    android.Manifest.permission.POST_NOTIFICATIONS,
                                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
                            ) {
                                notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                WirelessAdbGuide.start(context, strings.pairingCodePrompt)
                            }
                            if (!WirelessAdbGuide.openWirelessDebuggingSettings(context)) {
                                adbStatus = if (hebrew) {
                                    "לא ניתן לפתוח את מסך ניפוי האלחוטי. פתחו ידנית דרך הגדרות > אפשרויות למפתחים."
                                } else {
                                    "Could not open Wireless debugging settings. Open Settings > Developer options manually."
                                }
                            }
                        } else {
                            context.startActivity(intent)
                        }
                    },
                    onSetDeviceOwner = {
                        adbBusy = true
                        adbStatus = strings.settingDeviceOwner
                        app.recordLog("INFO", "התחיל ניסיון להגדיר את מנעול כבעל המכשיר.")
                        scope.launch {
                            val commandOutput = try {
                                runAdbOperation(strings) {
                                    withContext(Dispatchers.IO) {
                                        runDeviceOwnerCommand(context)
                                    }
                                }
                            } finally {
                                adbBusy = false
                            }
                            adbConnected = ManulAdbConnectionManager.get(context).isConnected()
                            val ownerIsActive = devicePolicyManager.isDeviceOwnerApp(context.packageName)
                            adminComponent = manulAdminComponent(context)
                            adbStatus = if (ownerIsActive) {
                                if (hebrew) "מנעול הוגדרה בהצלחה כבעלת המכשיר." else "Manul is now the Device Owner."
                            } else {
                                val verification = if (hebrew) {
                                    "Android עדיין לא אישר שמנעול היא בעלת המכשיר. בדקו את הודעת ADB, הסירו חשבונות Google אם קיימים, וודאו שהצימוד האלחוטי מחובר."
                                } else {
                                    "Android has not confirmed Device Owner. Check the ADB output, remove Google accounts if present, and verify Wireless debugging is connected."
                                }
                                listOf(commandOutput, verification).filter(String::isNotBlank).joinToString("\n")
                            }
                            app.recordLog(
                                if (ownerIsActive) "INFO" else "ERROR",
                                "אירוע הגדרת בעל מכשיר: ${if (ownerIsActive) "מנעול הוגדר כבעל המכשיר" else adbStatus}",
                            )
                            refreshAccounts()
                            applySelfProtection()
                            refreshProtections()
                            refreshSetupChecks()
                        }
                    },
                    onSkip = { screen = "home" },
                    onFinish = {
                        preferences.edit().putBoolean("onboarding_done", true).apply()
                        screen = "home"
                    },
                )

                "preferences" -> PreferencesScreen(
                    strings = strings,
                    passwordManager = passwordManager,
                    darkMode = darkMode,
                    checkboxMode = checkboxMode,
                    hebrew = hebrew,
                    controlsOnRight = controlsOnRight,
                    protectionConsent = protectionConsent,
                    protectionError = protectionError,
                    categories = if (hebrew) categories.map { it.copy(title = it.titleHe, subtitle = it.subtitleHe) } else categories,
                    onCategory = { category ->
                        if (category.id == "updates") {
                            openAppCenter()
                        } else openSettings {
                            categoryReturnScreen = "preferences"
                            selectedCategory = category
                            screen = when (category.id) {
                                "kiosk" -> "stage_nine"
                                "protection" -> "category"
                                "apps" -> "app_management"
                                else -> "category"
                            }
                        }
                    },
                    onSetup = { openSettings { screen = "initial_setup" } },
                    onFavorites = { openSettings { screen = "favorites" } },
                    onEmergency = { showEmergency = true },
                    onDeviceHealth = { screen = "device_health" },
                    onInstallationManagement = { screen = "installation_management" },
                    onControlsOnRight = {
                        controlsOnRight = it
                        preferences.edit().putBoolean("controls_on_right", it).apply()
                    },
                    onDarkMode = {
                        darkMode = it
                        preferences.edit().putBoolean("dark_mode", it).apply()
                    },
                    onCheckboxMode = {
                        checkboxMode = it
                        preferences.edit().putBoolean("checkbox_mode", it).apply()
                    },
                    onHebrew = {
                        hebrew = it
                        preferences.edit().putBoolean("hebrew", it).apply()
                    },
                    onProtectionConsent = {
                        protectionConsent = it
                        preferences.edit().putBoolean("self_protection_consent", it).apply()
                        applySelfProtection()
                    },
                    onBack = { screen = "home" },
                )

                "installation_management" -> InstallationManagementScreen(
                    hebrew = hebrew,
                    selfProtectionEnabled = protectionConsent,
                    protectionError = protectionError,
                    onSelfProtectionChange = { enabled ->
                        protectionConsent = enabled
                        preferences.edit().putBoolean("self_protection_consent", enabled).apply()
                        applySelfProtection()
                    },
                    onOpenWizard = { screen = "wizard" },
                    onBack = { screen = "preferences" },
                )

                "device_health" -> DeviceHealthScreen(
                    app = app,
                    preferences = preferences,
                    hebrew = hebrew,
                    onBack = { screen = "preferences" },
                )

                "logs" -> {
                    val entries by app.database.logDao().observeAll().collectAsState(initial = emptyList())
                    LogsScreen(
                        strings = strings,
                        entries = entries,
                        onBack = { screen = "home" },
                        onClear = {
                            scope.launch(Dispatchers.IO) { app.database.logDao().clear() }
                        },
                    )
                }

                "favorites" -> FavoriteProtectionsScreen(
                    strings = strings,
                    protections = (
                        devicePolicyProtections +
                            stageFiveGuardRules.map(::stageFiveProtection)
                        ).filter { favoriteStates[it.id] == true },
                    hebrew = hebrew,
                    protectionStates = protectionStates,
                    favoriteStates = favoriteStates,
                    checkboxMode = checkboxMode,
                    controlsOnRight = controlsOnRight,
                    allowedSsids = allowedSsids,
                    onBack = { screen = "home" },
                    onToggle = { protection, enabled ->
                        if (protection.id.startsWith("guard_")) {
                            stageFiveGuardRules.firstOrNull { "guard_${it.id}" == protection.id }
                                ?.let { applyStageFiveGuard(it, enabled) }
                        } else {
                            applyProtection(protection, enabled)
                            protectionStates[protection.id] == enabled
                        }
                    },
                    onFavorite = { protection, favorite ->
                        preferences.edit().putBoolean("favorite_${protection.id}", favorite).apply()
                        favoriteStates = favoriteStates + (protection.id to favorite)
                    },
                    onManageAllowlist = {
                        wifiAllowlistReturnScreen = "favorites"
                        screen = "wifi_allowlist"
                    },
                    error = categoryProtectionError,
                )

                "wifi_allowlist" -> WifiAllowlistScreen(
                    strings = strings,
                    allowedSsids = allowedSsids,
                    onBack = { screen = wifiAllowlistReturnScreen },
                    onAdd = { ssid ->
                        val updated = allowedSsids + ssid
                        allowedSsids = updated
                        preferences.edit().putStringSet("allowed_wifi_ssids", updated).apply()
                        if (protectionStates["wifi_allowlist"] == true) {
                            applyProtection(categoryOneProtections.first { it.id == "wifi_allowlist" }, true)
                        }
                    },
                    onRemove = { ssid ->
                        val updated = allowedSsids - ssid
                        allowedSsids = updated
                        preferences.edit().putStringSet("allowed_wifi_ssids", updated).apply()
                        if (protectionStates["wifi_allowlist"] == true) {
                            applyProtection(categoryOneProtections.first { it.id == "wifi_allowlist" }, true)
                        }
                    },
                )

                "app_management" -> PageShell(
                    if (hebrew) "ניהול וחסימת אפליקציות ותוכן" else "App and content management",
                    strings.back,
                    onBack = { screen = "home" },
                ) {
                    ManulButton(strings.manageApps, onClick = { managementReturnScreen = "app_management"; screen = "app_catalog" }, modifier = Modifier.fillMaxWidth())
                    ManulCard(
                        title = strings.parentalControls,
                        subtitle = strings.parentalControlsDescription,
                        icon = "▣",
                        vectorIcon = Icons.Default.Shield,
                        onClick = { screen = "parental_controls" },
                    )
                    ManulButton(
                        if (hebrew) "הגבלות התקנה והסרה" else "Installation and removal restrictions",
                        onClick = {
                            selectedCategory = categories.first { it.id == "apps" }
                            categoryReturnScreen = "app_management"
                            screen = "category"
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                "category" -> selectedCategory?.let { category ->
                    if (category.id == "network") {
                        CategoryOneScreen(
                            strings = strings,
                            protections = categoryOneProtections,
                            hebrew = hebrew,
                            protectionStates = protectionStates,
                            favoriteStates = favoriteStates,
                            checkboxMode = checkboxMode,
                            controlsOnRight = controlsOnRight,
                            allowedSsids = allowedSsids,
                            error = categoryProtectionError,
                            onBack = { screen = categoryReturnScreen },
                            onToggle = { protection, enabled ->
                                applyProtection(protection, enabled)
                                if (enabled && protection.id == "watermark") screen = "watermark"
                            },
                            onFavorite = { protection, favorite ->
                                preferences.edit().putBoolean("favorite_${protection.id}", favorite).apply()
                                favoriteStates = favoriteStates + (protection.id to favorite)
                            },
                            onManageAllowlist = {
                                wifiAllowlistReturnScreen = "category"
                                screen = "wifi_allowlist"
                            },
                            onDnsFiltering = {
                                categoryReturnScreen = "category"
                                screen = "dns_filtering"
                            },
                        )
                    } else if (category.id == "apps") {
                        AppInstallRestrictionsScreen(
                            strings = strings,
                            hebrew = hebrew,
                            protectionStates = protectionStates,
                            favoriteStates = favoriteStates,
                            checkboxMode = checkboxMode,
                            controlsOnRight = controlsOnRight,
                            error = categoryProtectionError,
                            onBack = { screen = categoryReturnScreen },
                            onBrowser = { screen = "manul_browser" },
                            onBrowserSites = { browserSitesReturnScreen = "category"; screen = "browser_sites" },
                            onUninstallPicker = { screen = "uninstall_picker" },
                            onToggle = ::applyProtection,
                            onFavorite = { protection, favorite ->
                                preferences.edit().putBoolean("favorite_${protection.id}", favorite).apply()
                                favoriteStates = favoriteStates + (protection.id to favorite)
                            },
                        )
                    } else if (category.id == "system" || category.id == "communications") {
                        DevicePolicyScreen(
                            title = category.title,
                            protections = if (category.id == "communications") communicationProtections else systemProtections,
                            strings = strings,
                            hebrew = hebrew,
                            protectionStates = protectionStates,
                            checkboxMode = checkboxMode,
                            controlsOnRight = controlsOnRight,
                            favoriteStates = favoriteStates,
                            error = categoryProtectionError,
                            onFavorite = { protection, favorite ->
                                preferences.edit().putBoolean("favorite_${protection.id}", favorite).apply()
                                favoriteStates = favoriteStates + (protection.id to favorite)
                            },
                            onToggle = { protection, enabled ->
                                applyProtection(protection, enabled)
                                if (enabled && protection.id == "watermark") screen = "watermark"
                            },
                            onBack = { screen = categoryReturnScreen },
                            onAccessibility = if (category.id == "system") ({ screen = "stage_five" }) else null,
                            onFrpSettings = if (category.id == "system") ({ screen = "frp" }) else null,
                        )
                    } else if (category.id == "protection") {
                        PageShell(category.title, strings.back, onBack = { screen = categoryReturnScreen }) {
                            ManulCard(
                                title = if (hebrew) "שליטה וניהול מרחוק (Wi-Fi מכל מקום בעולם)"
                                    else "Remote control & management (Wi-Fi, anywhere)",
                                subtitle = if (hebrew) "צימוד מוצפן, פקודות מרחוק ויומן ביקורת."
                                    else "Encrypted pairing, remote commands, and an audit log.",
                                icon = "↔",
                                vectorIcon = Icons.Default.Wifi,
                                onClick = {
                                    openRemoteManagement {
                                        categoryReturnScreen = "category"
                                        screen = "remote_management"
                                    }
                                },
                            )
                            ManulCard(
                                title = if (hebrew) "נעילת אפליקציות"
                                    else "App lock",
                                subtitle = if (hebrew) "אפליקציות נבחרות נפתחות רק עם סיסמה נפרדת או תג NFC."
                                    else "Selected apps open only with a separate password or an NFC tag.",
                                icon = "🔒",
                                vectorIcon = Icons.Default.Lock,
                                onClick = {
                                    categoryReturnScreen = "category"
                                    screen = "app_lock"
                                },
                            )
                            ManulCard(
                                title = if (hebrew) "פתיחה ב־NFC (NTAG 424 DNA)"
                                    else "NFC unlock (NTAG 424 DNA)",
                                subtitle = if (hebrew) "רק תג NTAG 424 DNA עם SUN דינמי ואימות שרת; UID וקוד קבוע נדחים."
                                    else "NTAG 424 DNA dynamic SUN with server verification only; UID and static codes are rejected.",
                                icon = "N",
                                vectorIcon = Icons.Default.Nfc,
                                onClick = {
                                    categoryReturnScreen = "category"
                                    screen = "nfc_unlock"
                                },
                            )
                        }
                    } else if (category.id == "schedules") {
                        StageTenScreen(app = app, hebrew = hebrew, onBack = { screen = categoryReturnScreen })
                    } else {
                        CategoryScreen(category, strings, onBack = { screen = "home" })
                    }
                }

                "stage_nine" -> StageNineScreen(
                    preferences = preferences,
                    hebrew = hebrew,
                    checkboxMode = checkboxMode,
                    controlsOnRight = controlsOnRight,
                    devicePolicyManager = devicePolicyManager,
                    adminComponent = adminComponent,
                    onBack = {
                        if (openStageNine || openKioskSettings) (context as? Activity)?.finish() else screen = "home"
                    },
                    // Restricted kiosk-PIN sessions stay in kiosk settings:
                    // main settings and the Google/updates flow are closed.
                    onOpenSettings = {
                        if (kioskSettingsOnly) {
                            android.widget.Toast.makeText(
                                context,
                                if (hebrew) "סיסמת קיוסק מאפשרת רק הגדרות קיוסק. להגדרות הראשיות נדרשת סיסמת מנהל."
                                else "The kiosk PIN allows kiosk settings only. Main settings require the master password.",
                                android.widget.Toast.LENGTH_LONG,
                            ).show()
                        } else {
                            openSettings { screen = "preferences" }
                        }
                    },
                    // Google account button in the PS5 launcher top bar:
                    // same connection flow as the Updates Center.
                    onConnectGoogleAccount = {
                        if (!kioskSettingsOnly) screen = "app_center"
                    },
                    initialPage = if (openKioskSettings) "settings" else "overview",
                    kioskSettingsOnly = kioskSettingsOnly,
                )

                "stage_five" -> StageFiveSettingsScreen(
                    preferences = preferences,
                    hebrew = hebrew,
                    checkboxMode = checkboxMode,
                    controlsOnRight = controlsOnRight,
                    favoriteStates = favoriteStates,
                    onFavorite = { rule, favorite ->
                        val key = "guard_${rule.id}"
                        preferences.edit().putBoolean("favorite_$key", favorite).apply()
                        favoriteStates = favoriteStates + (key to favorite)
                    },
                    onToggle = ::applyStageFiveGuard,
                    onBack = { screen = "category" },
                )

                "app_center" -> AppCenterScreen(
                    app = app,
                    preferences = preferences,
                    devicePolicyManager = devicePolicyManager,
                    adminComponent = adminComponent,
                    strings = strings,
                    hebrew = hebrew,
                    updateBusy = updateBusy,
                    updateStatus = updateStatus,
                    downloadProgress = downloadProgress,
                    release = availableRelease,
                    updatesDisabled = updatesDisabled,
                    updatesOnly = !appCenterAdmin,
                    onUnlock = { requireMaster { appCenterAdmin = true } },
                    onCheckUpdates = checkForUpdates,
                    onInstallUpdate = installAvailableUpdate,
                    onSaveGoogleAccount = { email, aasToken, displayName ->
                        check(preferences.edit()
                            .putString(UpdateCenterManager.GOOGLE_ACCOUNT_MODE, UpdateCenterManager.MODE_GOOGLE)
                            .putString(UpdateCenterManager.GOOGLE_ACCOUNT_EMAIL, email)
                            .putString(UpdateCenterManager.GOOGLE_ACCOUNT_NAME, displayName)
                            .putString(UpdateCenterManager.GOOGLE_ACCOUNT_AAS_TOKEN, aasToken)
                            .commit()) { "Could not save Google account." }
                    },
                    onRemoveGoogleAccount = {
                        check(preferences.edit()
                            .remove(UpdateCenterManager.GOOGLE_ACCOUNT_EMAIL)
                            .remove(UpdateCenterManager.GOOGLE_ACCOUNT_NAME)
                            .remove(UpdateCenterManager.GOOGLE_ACCOUNT_AAS_TOKEN)
                            .putString(UpdateCenterManager.GOOGLE_ACCOUNT_MODE, UpdateCenterManager.MODE_ANONYMOUS)
                            .commit()) { "Could not remove Google account." }
                    },
                    onBack = { screen = "home" },
                )

                "provisioner" -> PhoneProvisionerScreen(
                    hebrew = hebrew,
                    onBack = { screen = "initial_setup" },
                )

                "initial_setup" -> QuickProtectionScreen(
                    hebrew = hebrew,
                    onBack = { screen = "home" },
                    onProvisioner = { screen = "provisioner" },
                    onFactoryQr = { screen = "factory_qr" },
                    onOpenWizard = { screen = "wizard" },
                )

                "dns_filtering" -> DnsFilteringScreen(
                    app = app,
                    devicePolicyManager = devicePolicyManager,
                    adminComponent = adminComponent,
                    hebrew = hebrew,
                    onBack = { screen = categoryReturnScreen },
                )

                "factory_qr" -> FactoryResetQrScreen(
                    hebrew = hebrew,
                    onBack = { screen = "initial_setup" },
                )

                "app_catalog" -> AppCatalogScreen(
                    preferences = preferences,
                    devicePolicyManager = devicePolicyManager,
                    adminComponent = adminComponent,
                    hebrew = hebrew,
                    onBack = { screen = managementReturnScreen },
                )

                "uninstall_picker" -> UninstallProtectionScreen(
                    devicePolicyManager = devicePolicyManager,
                    adminComponent = adminComponent,
                    hebrew = hebrew,
                    onBack = { screen = "category" },
                )

                "frp" -> FrpAccountsScreen(
                    dpm = devicePolicyManager,
                    admin = adminComponent,
                    verifiedGoogleEmail = preferences.getString(UpdateCenterManager.GOOGLE_ACCOUNT_EMAIL, null)
                        ?.takeIf {
                            preferences.getString(
                                UpdateCenterManager.GOOGLE_ACCOUNT_MODE,
                                UpdateCenterManager.MODE_ANONYMOUS,
                            ) == UpdateCenterManager.MODE_GOOGLE
                        },
                    hebrew = hebrew,
                    onBack = {
                        refreshProtections()
                        screen = "category"
                    },
                )

                "remote_management" -> SupabaseRemoteManagementScreen(
                    app = app,
                    preferences = preferences,
                    devicePolicyManager = devicePolicyManager,
                    adminComponent = adminComponent,
                    hebrew = hebrew,
                    onBack = { screen = categoryReturnScreen },
                )

                "app_lock" -> AppLockScreen(
                    preferences = preferences,
                    hebrew = hebrew,
                    onBack = { screen = categoryReturnScreen },
                )

                "nfc_unlock" -> NfcUnlockScreen(
                    preferences = preferences,
                    hebrew = hebrew,
                    onBack = { screen = categoryReturnScreen },
                )

                "watermark" -> WatermarkDesignerScreen(
                    preferences = preferences,
                    hebrew = hebrew,
                    onBack = { screen = "category" },
                )

                "netfree" -> NetFreeCertificateScreen(
                    devicePolicyManager = devicePolicyManager,
                    adminComponent = adminComponent,
                    hebrew = hebrew,
                    onBack = { screen = managementReturnScreen },
                )

                "parental_controls" -> ParentalControlScreen(
                    preferences = preferences,
                    hebrew = hebrew,
                    checkboxMode = checkboxMode,
                    controlsOnRight = controlsOnRight,
                    onBack = { screen = "home" },
                )

                "manul_browser" -> ManulBrowserScreen(
                    preferences, hebrew,
                    onBack = { screen = "category" },
                    onManageSites = { browserSitesReturnScreen = "manul_browser"; screen = "browser_sites" },
                )
                "browser_sites" -> BrowserSitesScreen(preferences, hebrew, onBack = { screen = browserSitesReturnScreen })

                else -> HomeScreen(
                    strings = strings,
                    hebrew = hebrew,
                    owner = devicePolicyManager.isDeviceOwnerApp(context.packageName),
                    activeProtectionCount = devicePolicyProtections.count { protectionStates[it.id] == true } +
                        stageFiveGuardRules.count { protectionStates[it.preferenceKey] == true },
                    protectionItems = devicePolicyProtections.map { it to (protectionStates[it.id] == true) } +
                        stageFiveGuardRules.map { stageFiveProtection(it) to (protectionStates[it.preferenceKey] == true) },
                    protectionListRequiresPassword = preferences.getBoolean("protection_list_requires_password", false),
                    protectionListUnlocked = protectionListUnlocked,
                    darkMode = darkMode,
                    onPreferences = { openSettings { screen = "preferences" } },
                    onUpdates = { openAppCenter() },
                    onRevealProtectionList = { requireMaster { protectionListUnlocked = true } },
                    onInfo = { showInfo = true },
                    categories = if (hebrew) categories.map { it.copy(title = it.titleHe, subtitle = it.subtitleHe) } else categories,
                    onCategory = { category ->
                        openSettings {
                            categoryReturnScreen = "home"
                            selectedCategory = category
                            screen = when (category.id) {
                                "apps" -> "app_management"
                                else -> "category"
                            }
                        }
                    },
                )
            }

            if (pendingPasswordAction != null) {
                PasswordModal(
                    title = if (hebrew) "סיסמת מנהל" else "Master password",
                    hebrew = hebrew,
                    gateAlternatives = {
                        GateAlternatives(
                            preferences = preferences,
                            hebrew = hebrew,
                            allowed = setOf(
                                com.manul.lock.security.PasswordCredential.MASTER,
                            ),
                            nfcScope = com.manul.lock.security.nfc.NfcSessionScope
                                .ADMIN_SETTINGS,
                            onCredential = {
                                val action = pendingPasswordAction
                                pendingPasswordAction = null
                                isAdminSessionUnlocked = true
                                action?.invoke()
                                null
                            },
                        )
                    },
                    onDismiss = { pendingPasswordAction = null },
                    onSubmit = { secret, _ ->
                        if (passwordManager.verifyMasterPassword(secret)) {
                            val action = pendingPasswordAction
                            pendingPasswordAction = null
                            isAdminSessionUnlocked = true
                            action?.invoke()
                            null
                        } else if (hebrew) "סיסמה שגויה." else "Incorrect password."
                    },
                )
            }

            if (showInfo) {
                OverlaySheet(onDismiss = { showInfo = false }) {
                    InfoSheet(
                        strings = strings,
                        hebrew = hebrew,
                        checkboxMode = checkboxMode,
                        controlsOnRight = controlsOnRight,
                        darkMode = darkMode,
                        updateChannel = updateChannel,
                        updatesDisabled = updatesDisabled,
                        updateBusy = updateBusy,
                        updateStatus = updateStatus,
                        downloadProgress = downloadProgress,
                        release = availableRelease,
                        onLanguage = {
                            hebrew = it
                            preferences.edit().putBoolean("hebrew", it).apply()
                        },
                        onCheckboxMode = {
                            checkboxMode = it
                            preferences.edit().putBoolean("checkbox_mode", it).apply()
                        },
                        onControlsOnRight = {
                            controlsOnRight = it
                            preferences.edit().putBoolean("controls_on_right", it).apply()
                        },
                        onDarkMode = {
                            darkMode = it
                            preferences.edit().putBoolean("dark_mode", it).apply()
                        },
                        onRemoteManagement = {
                            openRemoteManagement {
                                showInfo = false
                                categoryReturnScreen = "home"
                                screen = "remote_management"
                            }
                        },
                        onUpdateChannel = {
                            updateChannel = it
                            preferences.edit().putString("update_channel", it.name).apply()
                            availableRelease = null
                        },
                        onUpdatesDisabled = {
                            updatesDisabled = it
                            preferences.edit().putBoolean("updates_disabled", it).apply()
                        },
                        onCheckUpdates = checkForUpdates,
                        onInstallUpdate = installAvailableUpdate,
                        onNetFree = {
                            managementReturnScreen = "home"
                            showInfo = false
                            screen = "netfree"
                        },
                        onLogs = {
                            showInfo = false
                            screen = "logs"
                        },
                        onClose = { showInfo = false },
                    )
                }
            }

            if (showEmergency) {
                OverlaySheet(onDismiss = { showEmergency = false }) {
                    Text(strings.emergencyTitle, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(strings.emergencyBody)
                    Spacer(Modifier.height(16.dp))
                    ManulButton(strings.openDialer, onClick = {
                        context.startActivity(Intent(Intent.ACTION_DIAL))
                        showEmergency = false
                    })
                    ManulButton(strings.close, onClick = { showEmergency = false })
                }
              }
              }
            }
        }
    }
}

private inline fun <T> safeCheck(default: T, block: () -> T): T =
    try { block() } catch (_: Throwable) { default }

private fun collectSetupChecks(context: Context, accountCount: Int?): List<SetupCheck> {
    // The global accessibility flag alone proves nothing about Manul: it is
    // on when ANY app's service is enabled. Check Manul's own three
    // dedicated services (each approved separately in Android Settings).
    val accessibility = safeCheck(false) {
        isAnyManulAccessibilityServiceEnabled(context)
    }
    val notifications = safeCheck(false) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }
    val exactAlarms = safeCheck(false) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
    }
    val batteryExempt = safeCheck(false) {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }
    val overlay = safeCheck(false) { Settings.canDrawOverlays(context) }
    val owner = safeCheck(false) {
        (context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager)
            .isDeviceOwnerApp(context.packageName)
    }
    val accountsReady = accountCount == 0
    val now = System.currentTimeMillis()
    return listOf(
        SetupCheck("accessibility", accessibility, now),
        SetupCheck("notifications", notifications, now),
        SetupCheck("exact_alarms", exactAlarms, now),
        SetupCheck("battery", batteryExempt, now),
        SetupCheck("overlay", overlay, now),
        SetupCheck("device_owner", owner, now),
        SetupCheck("accounts", accountsReady, now),
    )
}

/**
 * A Stage Five guard is only truly active when its switch is on AND the
 * Settings accessibility service it depends on is enabled. Reporting the
 * preference alone made Home show guards as active while Android had the
 * service off (and vice versa confused the inactive/active list).
 * status_bar / settings_owner_hidden are Device Owner based and do not
 * depend on Accessibility.
 */
internal fun stageFiveProtectionIsActive(
    context: Context,
    preferences: SharedPreferences,
    rule: StageFiveGuardRule,
): Boolean {
    if (!preferences.getBoolean(rule.preferenceKey, rule.defaultEnabled)) return false
    if (rule.id == "status_bar" || rule.id == "settings_owner_hidden") return true
    return isManulAccessibilityServiceEnabled(
        context,
        SettingsAndShadeAccessibilityService::class.java,
    )
}

internal fun protectionIsActive(
    context: Context,
    devicePolicyManager: DevicePolicyManager,
    protection: Protection,
): Boolean {
    if (protection in stageSevenProtections) {
        val prefs = (context.applicationContext as ManulApplication).securePreferences
        if (!prefs.getBoolean(protection.id, false)) return false
        val whatsappRule = protection.id == ParentalControlPreferences.WHATSAPP_CHANNELS ||
            protection.id == ParentalControlPreferences.WHATSAPP_STATUS
        val requiredService = if (whatsappRule) WhatsAppGuardAccessibilityService::class.java
            else MediaAndKeywordAccessibilityService::class.java
        return isManulAccessibilityServiceEnabled(context, requiredService)
    }
    if (protection.id == "block_app_stop_settings") {
        val prefs = (context.applicationContext as ManulApplication).securePreferences
        return AppStopBlock.isActive(context, prefs)
    }
    if (protection.id in setOf("disable_archive", "force_stop_clear", "open_app")) {
        val prefs = (context.applicationContext as ManulApplication).securePreferences
        return prefs.getBoolean(protection.id, false) &&
            isManulAccessibilityServiceEnabled(context, SettingsAndShadeAccessibilityService::class.java)
    }
    return when (protection.id) {
        "mobile_data" -> (context.applicationContext as ManulApplication).securePreferences
            .getBoolean("mobile_data", false)
        "mobile_networks" -> mobileNetworkSettingsEnabled(context, devicePolicyManager)
        "auto_rotate",
        "backup_service",
        "watermark", "auto_time", "auto_timezone", "keyguard",
        "lockscreen_notifications",
        -> (context.applicationContext as ManulApplication).securePreferences
            .getBoolean(protection.id, false)
        "camera" -> devicePolicyManager.getCameraDisabled(null)
        "screen_capture", "third_party_capture" -> {
            val disabled = devicePolicyManager.getScreenCaptureDisabled(null)
            (context.applicationContext as ManulApplication).securePreferences
                .getBoolean(protection.id, protection.id == "screen_capture" && disabled) && disabled
        }
        "incoming_calls" -> {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                (context.applicationContext as ManulApplication).securePreferences.getBoolean("incoming_calls", false) &&
                context.getSystemService(android.app.role.RoleManager::class.java)
                    .isRoleHeld(android.app.role.RoleManager.ROLE_CALL_SCREENING)
        }
        "nfc" -> (context.applicationContext as ManulApplication).securePreferences
            .getBoolean("nfc", false)
        "frp" -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                devicePolicyManager.isDeviceOwnerApp(context.packageName)
            ) {
                val admin = manulAdminComponent(context)
                try {
                    val policy = devicePolicyManager.getFactoryResetProtectionPolicy(admin)
                    policy?.isFactoryResetProtectionEnabled == true
                } catch (error: SecurityException) {
                    android.util.Log.e("ManulPolicy", "Cannot read FRP policy", error)
                    false
                } catch (error: UnsupportedOperationException) {
                    android.util.Log.e("ManulPolicy", "FRP policy is not supported", error)
                    false
                }
            } else {
                false
            }
        }
        "wifi_allowlist" -> {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                (!devicePolicyManager.isDeviceOwnerApp(context.packageName) &&
                    !devicePolicyManager.isProfileOwnerApp(context.packageName))
            ) {
                false
            } else {
                try {
                    devicePolicyManager.wifiSsidPolicy?.policyType ==
                        WifiSsidPolicy.WIFI_SSID_POLICY_TYPE_ALLOWLIST
                } catch (error: SecurityException) {
                    android.util.Log.w("ManulPolicy", "Cannot read Wi-Fi SSID policy", error)
                    false
                }
            }
        }
        else -> protection.restriction?.let { restriction ->
            SettingPolicyEnforcementManager.isManualRestrictionEnabled(context, restriction)
        } ?: false
    }
}

private fun mobileNetworkSettingsEnabled(context: Context, devicePolicyManager: DevicePolicyManager): Boolean {
    val preferences = (context.applicationContext as ManulApplication).securePreferences
    if (preferences.contains("mobile_networks")) return preferences.getBoolean("mobile_networks", false)
    if (!devicePolicyManager.isDeviceOwnerApp(context.packageName)) return false
    val admin = manulAdminComponent(context)
    return devicePolicyManager.getUserRestrictions(admin).getBoolean(UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS, false)
}

private fun setRestriction(
    context: Context,
    devicePolicyManager: DevicePolicyManager,
    adminComponent: ComponentName,
    restriction: String,
    enabled: Boolean,
) {
    SettingPolicyEnforcementManager.setManualRestriction(context, restriction, enabled)
}

private fun runDeviceOwnerCommand(context: Context): String =
    ManulAdbConnectionManager.get(context).setConnectedDeviceOwner()

private suspend fun runAdbOperation(
    strings: UiStrings,
    operation: suspend () -> String,
): String = try {
    operation()
} catch (error: IOException) {
    strings.adbFailure(error.localizedMessage)
} catch (error: GeneralSecurityException) {
    strings.adbFailure(error.localizedMessage)
} catch (error: SecurityException) {
    strings.adbFailure(error.localizedMessage)
} catch (error: IllegalArgumentException) {
    strings.adbFailure(error.localizedMessage)
} catch (error: IllegalStateException) {
    strings.adbFailure(error.localizedMessage)
} catch (error: Exception) {
    strings.adbFailure(error.localizedMessage ?: error.javaClass.simpleName)
}

@Composable
private fun HomeScreen(
    strings: UiStrings,
    hebrew: Boolean,
    owner: Boolean,
    activeProtectionCount: Int,
    protectionItems: List<Pair<Protection, Boolean>>,
    protectionListRequiresPassword: Boolean,
    protectionListUnlocked: Boolean,
    darkMode: Boolean,
    onPreferences: () -> Unit,
    onUpdates: () -> Unit,
    onRevealProtectionList: () -> Unit,
    onInfo: () -> Unit,
    categories: List<Category>,
    onCategory: (Category) -> Unit,
) {
    val accent = ManulBlue
    var protectionListExpanded by remember { mutableStateOf(false) }
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = Color.Transparent,
    ) { insets ->
        Column(
            Modifier
                .fillMaxSize()
                .background(ManulGradient)
                .padding(insets)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = ManulSpacing.screen, vertical = ManulSpacing.section)
                .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(ManulSpacing.section),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(R.drawable.ic_manul),
                    contentDescription = "Manul",
                    modifier = Modifier.size(44.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(strings.appName, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = ManulPalette.text)
                    Text(strings.brandDescription, style = MaterialTheme.typography.labelMedium, color = ManulPalette.steelLight)
                }
                // Single Settings entry is the Settings card below; the top-left
                // menu (info) opens without a password.
                IconButton(
                    onClick = onInfo,
                    modifier = Modifier.controllerActivation(onInfo).focusRing().focusable(),
                ) {
                    Icon(Icons.Default.Info, contentDescription = strings.info, tint = ManulPalette.text)
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = if (darkMode) DarkSurface else LightSurface),
                shape = ManulShapes.large,
                border = androidx.compose.material3.CardDefaults.outlinedCardBorder(),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(ManulSpacing.cardPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Canvas(Modifier.size(92.dp)) {
                            drawCircle(color = accent.copy(alpha = 0.18f), style = Stroke(width = 10.dp.toPx()))
                            drawArc(
                                color = accent,
                                startAngle = -90f,
                                sweepAngle = if (protectionItems.isEmpty()) 0f else 360f * activeProtectionCount / protectionItems.size,
                                useCenter = false,
                                style = Stroke(width = 10.dp.toPx()),
                            )
                        }
                        Icon(
                            painter = painterResource(R.drawable.ic_manul),
                            contentDescription = null,
                            modifier = Modifier.size(36.dp),
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(strings.protectionStatus, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(5.dp))
                        Text(
                            if (owner) strings.deviceOwnerActive else strings.deviceOwnerOff,
                            color = accent,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            if (owner) strings.ownerEnabled else strings.ownerNotEnabled,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                        )
                        Text(
                            strings.protectionCount(activeProtectionCount, protectionItems.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            ManulCard(
                title = if (hebrew) {
                    "מצב ההגנות · ${activeProtectionCount}/${protectionItems.size}"
                } else {
                    "Protection status · ${activeProtectionCount}/${protectionItems.size}"
                },
                subtitle = if (protectionListExpanded && (!protectionListRequiresPassword || protectionListUnlocked)) {
                    if (hebrew) "לחצו כדי לצמצם את הרשימה." else "Tap to collapse the list."
                } else {
                    if (hebrew) "הרשימה מצומצמת כברירת מחדל. לחצו לצפייה בכל ההגנות." else "Collapsed by default. Tap to view all protections."
                },
                icon = if (protectionListExpanded) "⌃" else "⌄",
                vectorIcon = if (protectionListExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                onClick = {
                    if (protectionListRequiresPassword && !protectionListUnlocked) {
                        onRevealProtectionList()
                        protectionListExpanded = true
                    } else {
                        protectionListExpanded = !protectionListExpanded
                    }
                },
            )

            if (protectionListExpanded && (!protectionListRequiresPassword || protectionListUnlocked)) {
                Column(
                    Modifier.fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface, ManulShapes.medium)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, ManulShapes.medium)
                        .padding(vertical = 6.dp),
                ) {
                    protectionItems.forEach { (protection, active) ->
                        Row(
                            Modifier.fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (active) "✓" else "—",
                                color = if (active) ManulGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(if (hebrew) protection.titleHe else protection.title, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    if (active) { if (hebrew) "פעיל" else "Active" }
                                    else { if (hebrew) "לא פעיל" else "Inactive" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            ManulCard(
                title = if (hebrew) "הגדרות" else "Settings",
                subtitle = if (hebrew) "סיסמאות, לאונצ׳ר, מראה ושאר ההגדרות." else "Passwords, launcher, appearance, and other settings.",
                icon = "⚙",
                vectorIcon = Icons.Default.Settings,
                onClick = onPreferences,
            )

            ManulCard(
                title = if (hebrew) "מרכז עדכונים" else "Updates center",
                subtitle = if (hebrew) "בדיקת עדכונים והתקנת גרסאות זמינות." else "Check for and install available updates.",
                icon = "↓",
                vectorIcon = Icons.Default.Download,
                onClick = onUpdates,
            )

        }
    }
}

@Composable
private fun CategoryCard(
    category: Category,
    strings: UiStrings,
    protectionCount: String?,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .height(148.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .controllerActivation(onClick)
            .focusRing()
            .focusable(),
        colors = manulCardColors(),
        shape = ManulShapes.medium,
        border = androidx.compose.material3.CardDefaults.outlinedCardBorder(),
    ) {
        Column(
            Modifier.fillMaxSize().padding(14.dp),
            verticalArrangement = if (category.id == "schedules") Arrangement.spacedBy(4.dp) else Arrangement.SpaceBetween,
        ) {
            Text(category.icon, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleLarge)
            Column {
                Text(category.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2)
                Text(category.subtitle, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                Text(strings.stageLabel(category.stage), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (protectionCount != null) {
                    Text(
                        protectionCount,
                        modifier = Modifier
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f), ManulShapes.extraSmall)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

@Composable
private fun CategoryOneScreen(
    strings: UiStrings,
    protections: List<Protection>,
    hebrew: Boolean,
    protectionStates: Map<String, Boolean>,
    favoriteStates: Map<String, Boolean>,
    checkboxMode: Boolean,
    controlsOnRight: Boolean,
    allowedSsids: Set<String>,
    error: String?,
    onBack: () -> Unit,
    onToggle: (Protection, Boolean) -> Unit,
    onFavorite: (Protection, Boolean) -> Unit,
    onManageAllowlist: () -> Unit,
    onDnsFiltering: () -> Unit,
) {
    PageShell(strings.categoryOneTitle, strings.back, onBack) {
        Text(strings.categoryOneDescription, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            strings.protectionCount(
                availableCategoryOneProtections.count { protectionStates[it.id] == true },
                availableCategoryOneProtections.size,
            ),
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
        )
        if (error != null) {
            Text(error, color = MaterialTheme.colorScheme.error)
        }
        ManulButton(
            if (hebrew) "סינון תוכן וכללי DNS" else "Content filtering and DNS rules",
            onClick = onDnsFiltering,
            modifier = Modifier.fillMaxWidth(),
        )
        protections.forEach { protection ->
            val isFavorite = favoriteStates[protection.id] == true
            ProtectionSettingRow(
                strings = strings,
                protection = protection,
                hebrew = hebrew,
                enabled = protectionStates[protection.id] == true,
                favorite = isFavorite,
                checkboxMode = checkboxMode,
                controlsOnRight = controlsOnRight,
                allowedSsidCount = if (protection.id == "wifi_allowlist") allowedSsids.size else null,
                onToggle = { onToggle(protection, it) },
                onFavorite = { onFavorite(protection, !isFavorite) },
                onManageAllowlist = if (protection.id == "wifi_allowlist") onManageAllowlist else null,
            )
        }
    }
}

@Composable
private fun DevicePolicyScreen(
    title: String,
    protections: List<Protection>,
    strings: UiStrings,
    hebrew: Boolean,
    protectionStates: Map<String, Boolean>,
    favoriteStates: Map<String, Boolean>,
    checkboxMode: Boolean,
    controlsOnRight: Boolean,
    error: String?,
    onBack: () -> Unit,
    onToggle: (Protection, Boolean) -> Unit,
    onFavorite: (Protection, Boolean) -> Unit,
    onAccessibility: (() -> Unit)?,
    onFrpSettings: (() -> Unit)?,
) {
    val context = LocalContext.current
    PageShell(title, strings.back, onBack) {
        Text(
            if (hebrew) "הבקרות דורשות בעל מכשיר. זמינות ואכיפה תלויות ב-Android וביצרן." else
                "Controls require Device Owner. Availability and enforcement depend on Android and the manufacturer.",
        )
        Text(strings.protectionCount(protections.count { protectionStates[it.id] == true }, protections.size))
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
        if (onAccessibility != null) {
            ManulButton(if (hebrew) "בקרות נגישות והגדרות" else "Accessibility and Settings guards", onAccessibility)
            if (onFrpSettings != null) {
                ManulButton(if (hebrew) "הגדרת FRP מותאם" else "Configure custom FRP", onFrpSettings)
            }
        } else {
            Text(
                if (hebrew) "חסימת שיחות נכנסות אינה נתמכת במדיניות בעל מכשיר רגילה." else
                    "Blocking incoming calls is not supported by standard Device Owner policy.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        protections.forEach { protection ->
            val favorite = favoriteStates[protection.id] == true
            ProtectionSettingRow(
                strings = strings,
                protection = protection,
                hebrew = hebrew,
                enabled = protectionStates[protection.id] == true,
                favorite = favorite,
                checkboxMode = checkboxMode,
                controlsOnRight = controlsOnRight,
                allowedSsidCount = null,
                onToggle = { onToggle(protection, it) },
                onFavorite = { onFavorite(protection, !favorite) },
                onManageAllowlist = null,
            )
            if (protection.id == "nfc" && protectionStates[protection.id] == true &&
                Build.VERSION.SDK_INT < 35 &&
                !isManulAccessibilityServiceEnabled(context, SettingsAndShadeAccessibilityService::class.java)
            ) {
                Text(
                    if (hebrew) "שירות הנגישות אינו פעיל; ההגנה החלקית על הגדרות NFC אינה זמינה." else
                        "The Accessibility service is off; the partial NFC settings guard is unavailable.",
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (protection.id == "microphone" &&
                (context.applicationContext as ManulApplication).securePreferences.getBoolean("microphone", false)
            ) {
                Text(
                    if (hebrew) "גרסה קודמת ייתכן שחסמה הרשאות מיקרופון לאפליקציות בנפרד; שינוי מתג זה אינו משחזר אותן." else
                        "A previous version may have denied microphone permissions individually; this switch does not restore them.",
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun AppInstallRestrictionsScreen(
    strings: UiStrings,
    hebrew: Boolean,
    protectionStates: Map<String, Boolean>,
    favoriteStates: Map<String, Boolean>,
    checkboxMode: Boolean,
    controlsOnRight: Boolean,
    error: String?,
    onBack: () -> Unit,
    onBrowser: () -> Unit,
    onBrowserSites: () -> Unit,
    onUninstallPicker: () -> Unit,
    onToggle: (Protection, Boolean) -> Unit,
    onFavorite: (Protection, Boolean) -> Unit,
) {
    PageShell(if (hebrew) "התקנה והסרת אפליקציות" else "App installation and removal", strings.back, onBack) {
        ManulButton(if (hebrew) "דפדפן מנעול (Whitelist בלבד)" else "Manul Browser (allowlist only)", onBrowser, Modifier.fillMaxWidth())
        ManulButton(if (hebrew) "ניהול אתרים מותרים" else "Manage allowed sites", onBrowserSites, Modifier.fillMaxWidth())
        ManulButton(if (hebrew) "בחירת אפליקציות לחסימה / אישור הסרה" else "Choose uninstall protections", onUninstallPicker, Modifier.fillMaxWidth())
        val context = LocalContext.current
        Text(
            if (hebrew) "החסימות תלויות בשירותי הנגישות של WhatsApp ומדיה. הזיהוי מקומי ולפי המידע שהאפליקציות חושפות; הוא אינו מובטח."
            else "Blocking depends on the WhatsApp and Media accessibility services. Detection is local and limited to information exposed by apps; it is not guaranteed.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ManulButton(if (hebrew) "פתיחת הגדרות נגישות" else "Open accessibility settings", {
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }, Modifier.fillMaxWidth())
        Text(strings.protectionCount(appInstallProtections.count { protectionStates[it.id] == true }, appInstallProtections.size))
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
        appInstallProtections.forEach { protection ->
            val favorite = favoriteStates[protection.id] == true
            ProtectionSettingRow(
                strings = strings,
                protection = protection,
                hebrew = hebrew,
                enabled = protectionStates[protection.id] == true,
                favorite = favorite,
                checkboxMode = checkboxMode,
                controlsOnRight = controlsOnRight,
                allowedSsidCount = null,
                onToggle = { onToggle(protection, it) },
                onFavorite = { onFavorite(protection, !favorite) },
                onManageAllowlist = null,
            )
        }
    }
}

@Composable
private fun FavoriteProtectionsScreen(
    strings: UiStrings,
    protections: List<Protection>,
    hebrew: Boolean,
    protectionStates: Map<String, Boolean>,
    favoriteStates: Map<String, Boolean>,
    checkboxMode: Boolean,
    controlsOnRight: Boolean,
    allowedSsids: Set<String>,
    onBack: () -> Unit,
    onToggle: (Protection, Boolean) -> Unit,
    onFavorite: (Protection, Boolean) -> Unit,
    onManageAllowlist: () -> Unit,
    error: String?,
) {
    PageShell(strings.favorites, strings.back, onBack) {
        Text(strings.favoritesDescription, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (error != null) {
            Text(error, color = MaterialTheme.colorScheme.error)
        }
        if (protections.isEmpty()) {
            Text(strings.noFavorites, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        protections.forEach { protection ->
            val isFavorite = favoriteStates[protection.id] == true
            ProtectionSettingRow(
                strings = strings,
                protection = protection,
                hebrew = hebrew,
                enabled = protectionStates[protection.id] == true,
                favorite = isFavorite,
                checkboxMode = checkboxMode,
                controlsOnRight = controlsOnRight,
                allowedSsidCount = if (protection.id == "wifi_allowlist") allowedSsids.size else null,
                onToggle = { onToggle(protection, it) },
                onFavorite = { onFavorite(protection, !isFavorite) },
                onManageAllowlist = if (protection.id == "wifi_allowlist") onManageAllowlist else null,
            )
        }
    }
}

@Composable
private fun ProtectionSettingRow(
    strings: UiStrings,
    protection: Protection,
    hebrew: Boolean,
    enabled: Boolean,
    favorite: Boolean,
    checkboxMode: Boolean,
    controlsOnRight: Boolean,
    allowedSsidCount: Int?,
    onToggle: (Boolean) -> Unit,
    onFavorite: () -> Unit,
    onManageAllowlist: (() -> Unit)?,
) {
    val title = if (hebrew) protection.titleHe else protection.title
    val description = if (hebrew) protection.descriptionHe else protection.description
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val controlAtStart = controlsOnRight == isRtl
    val control: @Composable () -> Unit = {
        if (checkboxMode) {
            Checkbox(
                checked = enabled,
                onCheckedChange = onToggle,
                modifier = Modifier.focusRing().focusable(),
            )
        } else {
            Switch(
                checked = enabled,
                onCheckedChange = onToggle,
                modifier = Modifier.focusRing().focusable(),
                colors = manulSwitchColors(),
            )
        }
    }
    Card(
        border = CardDefaults.outlinedCardBorder(),
        colors = manulCardColors(),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (controlAtStart) control()
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(title, fontWeight = FontWeight.SemiBold)
                    Text(
                        description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = onFavorite,
                    modifier = Modifier.controllerActivation(onFavorite).focusRing().focusable(),
                ) {
                    Text(
                        if (favorite) "★" else "☆",
                        color = if (favorite) ManulPalette.warning else MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                if (!controlAtStart) control()
            }
            Text(
                if (enabled) strings.enabled else strings.notEnabled,
                style = MaterialTheme.typography.labelSmall,
                color = if (enabled) ManulGreen else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (allowedSsidCount != null && onManageAllowlist != null) {
                Text(
                    strings.allowedSsidCount(allowedSsidCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ManulButton(strings.manageAllowedNetworks, onManageAllowlist)
            }
        }
    }
}

@Composable
private fun WifiAllowlistScreen(
    strings: UiStrings,
    allowedSsids: Set<String>,
    onBack: () -> Unit,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    var ssid by remember { mutableStateOf("") }
    PageShell(strings.wifiAllowlistTitle, strings.back, onBack) {
        Text(strings.wifiAllowlistDescription, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = ssid,
                onValueChange = { ssid = it },
                modifier = Modifier.weight(1f),
                label = { Text(strings.ssidLabel) },
                singleLine = true,
            )
            ManulButton(
                strings.addSsid,
                onClick = {
                    val cleaned = ssid.trim()
                    if (cleaned.isNotEmpty()) {
                        onAdd(cleaned)
                        ssid = ""
                    }
                },
                enabled = ssid.trim().isNotEmpty(),
            )
        }
        if (allowedSsids.isEmpty()) {
            Text(strings.noAllowedSsids, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        allowedSsids.sorted().forEach { network ->
            Card(
                border = CardDefaults.outlinedCardBorder(),
                colors = manulCardColors(),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(network, Modifier.weight(1f))
                    ManulButton(strings.removeSsid, onClick = { onRemove(network) })
                }
            }
        }
    }
}

@Composable
private fun PreferencesScreen(
    strings: UiStrings,
    passwordManager: PasswordManager,
    darkMode: Boolean,
    checkboxMode: Boolean,
    hebrew: Boolean,
    controlsOnRight: Boolean,
    protectionConsent: Boolean,
    protectionError: String?,
    categories: List<Category>,
    onCategory: (Category) -> Unit,
    onSetup: () -> Unit,
    onFavorites: () -> Unit,
    onEmergency: () -> Unit,
    onDeviceHealth: () -> Unit,
    onInstallationManagement: () -> Unit,
    onControlsOnRight: (Boolean) -> Unit,
    onDarkMode: (Boolean) -> Unit,
    onCheckboxMode: (Boolean) -> Unit,
    onHebrew: (Boolean) -> Unit,
    onProtectionConsent: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val preferences = (context.applicationContext as ManulApplication).securePreferences
    val devicePolicyManager = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    val adminComponent = manulAdminComponent(context)
    var adminStateRevision by remember { mutableStateOf(0) }
    var bootMessage by remember { mutableStateOf(preferences.getBoolean("boot_message", false)) }
    var autoCloseUi by remember { mutableStateOf(preferences.getBoolean("auto_close_ui", false)) }
    var largeLauncherTiles by remember { mutableStateOf(preferences.getBoolean("stage9_tv_tiles", false)) }
    val manulIsDeviceOwner = remember(adminStateRevision) {
        devicePolicyManager.isDeviceOwnerApp(context.packageName)
    }
    val activeAdminComponent = remember(adminStateRevision) {
        activeManulAdminComponent(context)
    }
    val manulIsAdmin = activeAdminComponent != null
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) adminStateRevision++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    PageShell(strings.preferences, strings.back, onBack) {
        Text(
            if (hebrew) "הגדרות" else "Settings",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        // Protection/management category cards were removed from the top of
        // Settings (they are not settings); they now live under the home
        // protections list. Launcher & kiosk remains below, inside Settings.
        // All active/inactive protection settings live inside Settings,
        // in their own section -- not in the home menu above.
        SettingsSectionHeader(
            title = if (hebrew) "הגנות פעילות ולא פעילות" else "Active and inactive protections",
            subtitle = if (hebrew) "כל קטגוריות ההגנה והניהול, בתוך ההגדרות." else "All protection and management categories, inside Settings.",
        )
        categories.filterNot { it.id == "updates" || it.id == "kiosk" }.forEach { category ->
            ManulCard(
                title = category.title,
                subtitle = category.subtitle,
                icon = category.icon,
                vectorIcon = categoryIcon(category.id),
                onClick = { onCategory(category) },
            )
        }
        SettingsSectionHeader(
            title = if (hebrew) "הקמה, מועדפים וחירום" else "Setup, favorites and emergency",
            subtitle = if (hebrew) "אשף התקנה, קיצורי דרך ואפשרויות חירום." else "Setup wizard, shortcuts, and emergency options.",
        )
        ManulCard(
            title = if (hebrew) "הקמה והרשאות" else "Setup and permissions",
            subtitle = if (hebrew) "אשף התקנה, הרשאות וחיבור ADB." else "Setup wizard, permissions, and ADB connection.",
            icon = "⌁",
            vectorIcon = Icons.Default.Build,
            onClick = onSetup,
        )
        ManulCard(
            title = strings.favorites,
            subtitle = strings.favoritesDescription,
            icon = "★",
            vectorIcon = Icons.Default.Star,
            onClick = onFavorites,
        )
        ManulCard(
            title = strings.emergency,
            subtitle = if (hebrew) "פתיחת אפשרויות חירום." else "Open emergency options.",
            icon = "!",
            vectorIcon = Icons.Default.Warning,
            onClick = onEmergency,
        )
        SettingsSectionHeader(
            title = if (hebrew) "סיסמאות" else "Passwords",
            subtitle = if (hebrew) "סיסמת מנהל וסיסמת קיוסק." else "Admin and kiosk passwords.",
        )
        PasswordSettings(passwordManager, preferences, hebrew)
        SettingsSectionHeader(
            title = if (hebrew) "ניהול והרשאות של מנעול" else "Manul administration and permissions",
            subtitle = if (hebrew) "הרשאות מערכת, בעלות מכשיר והגנת הסרה." else "System permissions, device ownership, and uninstall protection.",
        )
        Card(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onInstallationManagement),
            border = CardDefaults.outlinedCardBorder(),
            colors = manulCardColors(),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    if (hebrew) "ניהול התקנה, הרשאות והגנת מנעול" else "Installation, permissions & Manul protection",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    if (hebrew) "בדיקת הרשאות מערכת, ניהול הגנת הסרה ופתיחת אשף התקנה." else "Review system permissions, manage uninstall protection and open the setup wizard.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Card(
            border = CardDefaults.outlinedCardBorder(),
            colors = manulCardColors(),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (hebrew) "ניהול והרשאות של מנעול" else "Manul administration",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    when {
                        manulIsDeviceOwner -> if (hebrew) "מנעול מוגדרת כבעלת המכשיר. שחרור תפקיד זה דורש תהליך ניהול מורשה של Android." else "Manul is the Device Owner. Releasing this role requires the authorized Android management process."
                        manulIsAdmin -> if (hebrew) "למנעול יש הרשאת מנהל מכשיר רגילה." else "Manul has standard device-admin permission."
                        else -> if (hebrew) "למנעול אין כרגע הרשאת מנהל מכשיר." else "Manul currently has no device-admin permission."
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (manulIsDeviceOwner) {
                    val selfUninstallBlocked = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                        devicePolicyManager.isUninstallBlocked(adminComponent, context.packageName)
                    Text(
                        if (hebrew) "אפשרות למנוע הסרה של מנעול" else "Prevent Manul from being uninstalled",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (hebrew) {
                                if (selfUninstallBlocked) "חסימת הסרה פעילה" else "אפשר להסיר את מנעול"
                            } else {
                                if (selfUninstallBlocked) "Uninstall protection is on" else "Manul can be uninstalled"
                            },
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            colors = manulSwitchColors(),
                            checked = selfUninstallBlocked,
                            onCheckedChange = { enabled ->
                                try {
                                    onProtectionConsent(enabled)
                                    adminStateRevision++
                                } catch (error: SecurityException) {
                                    android.widget.Toast.makeText(
                                        context,
                                        error.localizedMessage ?: if (hebrew) "Android לא אישר לשנות את הגנת ההסרה." else "Android did not allow changing uninstall protection.",
                                        android.widget.Toast.LENGTH_LONG,
                                    ).show()
                                }
                            },
                        )
                    }
                    Text(
                        if (hebrew) "כשהאפשרות פתוחה, מנעול חוסמת את הסרת עצמה. כשהיא סגורה, מנעול משחררת את החסימה שלה. ההגדרה משפיעה רק על מנעול ולא על חסימות שמנהל Switch או SecureGuard הפעיל." else "When on, Manul blocks its own uninstall. When off, Manul releases its own block. This affects Manul only, not restrictions set by Switch or SecureGuard.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        if (hebrew) "אם עדיין אי אפשר להסיר את מנעול, ייתכן שמנהל מכשיר אחר חוסם אותה. במקרה כזה רק אותו מנהל או ספק החסימה יכולים לשחרר את ההגבלה." else "If Manul still cannot be uninstalled, another device administrator may be blocking it. Only that administrator or its provider can release that restriction.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HorizontalDivider()
                }
                if (manulIsAdmin && !manulIsDeviceOwner) {
                    ManulButton(
                        if (hebrew) "ביטול ניהול של מנעול" else "Deactivate Manul administration",
                        onClick = {
                            val activeAdmin = activeManulAdminComponent(context)
                            if (activeAdmin == null) {
                                adminStateRevision++
                                android.util.Log.i("ManulAdmin", "ביטול מנהל מכשיר: ההרשאה כבר אינה פעילה; לא נשלחה בקשת הסרה נוספת.")
                            } else {
                                try {
                                    devicePolicyManager.removeActiveAdmin(activeAdmin)
                                } catch (error: SecurityException) {
                                    android.util.Log.e("ManulAdmin", "ביטול הרשאת מנהל מכשיר נכשל: ${error.message}", error)
                                } finally {
                                    adminStateRevision++
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        if (hebrew) "Android יציג בקשת אישור לביטול הרשאת מנעול בלבד. פעולה זו אינה מסירה את SecureGuard או את Switch." else "Android will ask you to confirm removal of Manul's permission only. This does not remove SecureGuard or Switch.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (manulIsDeviceOwner) {
                    Text(
                        if (hebrew) "מנעול מוגדרת כבעלת המכשיר. אין כאן אפשרות להסיר מנהל אחר או לשחרר בעלות מכשיר." else "Manul is the Device Owner. This screen cannot remove another administrator or release Device Owner status.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        SettingsSectionHeader(
            title = if (hebrew) "לאונצ׳ר וקיוסק" else "Launcher and kiosk",
            subtitle = if (hebrew) "כל הגדרות הלאונצ׳רים והקיוסק מרוכזות כאן בפנים." else "All launcher and kiosk settings are gathered here inside.",
        )
        categories.firstOrNull { it.id == "kiosk" }?.let { category ->
            ManulCard(
                title = category.title,
                subtitle = category.subtitle,
                icon = category.icon,
                vectorIcon = categoryIcon(category.id),
                onClick = { onCategory(category) },
            )
        }
        Card(
            border = CardDefaults.outlinedCardBorder(),
            colors = manulCardColors(),
        ) {
            Column(Modifier.fillMaxWidth().padding(ManulSpacing.cardPadding), verticalArrangement = Arrangement.spacedBy(ManulSpacing.small)) {
                Text(if (hebrew) "הגדרות הלאונצ׳ר והקונסולה" else "Launcher and console settings", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (hebrew) "התאמות למסך הבית בסגנון קונסולה. מסך הבית נשאר נקי עם קטגוריות ראשיות בלבד." else "Customize the console-style home screen while keeping its main categories minimal.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ToggleRow(
                    if (hebrew) "אריחי אפליקציות גדולים" else "Large app tiles",
                    if (hebrew) "מציג אריחים גדולים יותר בספריית האפליקציות, לנוחות בשלט ובמסך רחוק." else "Use larger app tiles for easier controller navigation and viewing from a distance.",
                    largeLauncherTiles,
                    checkboxMode,
                    controlsOnRight,
                ) {
                    largeLauncherTiles = it
                    preferences.edit().putBoolean("stage9_tv_tiles", it).apply()
                }
            }
        }
        SettingsSectionHeader(
            title = if (hebrew) "תקינות, מראה ושפה" else "Health, appearance and language",
            subtitle = if (hebrew) "בדיקת תקינות, ערכת נושא, שפה ונגישות ממשק." else "Device health, theme, language, and interface accessibility.",
        )
        ManulButton(if (hebrew) "תקינות המכשיר" else "Device health", onClick = onDeviceHealth, modifier = Modifier.fillMaxWidth())
        ToggleRow(strings.darkTheme, strings.darkThemeDescription, darkMode, checkboxMode, controlsOnRight, onDarkMode)
        ToggleRow(strings.checkboxMode, strings.checkboxModeDescription, checkboxMode, checkboxMode, controlsOnRight, onCheckboxMode)
        ToggleRow(strings.hebrew, strings.hebrewDescription, hebrew, checkboxMode, controlsOnRight, onHebrew)
        ToggleRow(strings.controlsOnRight, strings.controlsOnRightDescription, controlsOnRight, checkboxMode, controlsOnRight, onControlsOnRight)
        ToggleRow(
            if (hebrew) "סגור ממשק 'מנעול' אוטומטית ביציאה" else "Automatically close the Manul interface on exit",
            if (hebrew) "מסיר את הממשק מהיישומים האחרונים כשעוברים לאפליקציה אחרת; שירותי הרקע אינם נסגרים." else "Removes the interface from Recents when switching apps; background services are not stopped.",
            autoCloseUi,
            checkboxMode,
            controlsOnRight,
        ) {
            autoCloseUi = it
            preferences.edit().putBoolean("auto_close_ui", it).apply()
        }
        ToggleRow(
            if (hebrew) "הודעה לאחר אתחול" else "Message after reboot",
            if (hebrew) "הצגת הודעה קצרה לאחר הפעלת המכשיר מחדש." else "Show a brief message after the device restarts.",
            bootMessage,
            checkboxMode,
            controlsOnRight,
        ) {
            bootMessage = it
            preferences.edit().putBoolean("boot_message", it).apply()
        }
        ToggleRow(
            strings.selfProtectionConsent,
            strings.selfProtectionDescription,
            protectionConsent,
            checkboxMode,
            controlsOnRight,
            onProtectionConsent,
        )
        Text(strings.ownerConsentHint, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (protectionError != null) {
            Text(protectionError, color = MaterialTheme.colorScheme.error)
        }
        Text(strings.noMotion, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DeviceHealthScreen(
    app: ManulApplication,
    preferences: SharedPreferences,
    hebrew: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var revision by remember { mutableStateOf(0) }
    val dnsLogFlow = remember(app) { app.database.dnsTrafficLogDao().observeRecent() }
    val recentDns by dnsLogFlow.collectAsState(initial = emptyList())
    val checks = remember(revision, hebrew) {
        fun state(enabled: Boolean): String =
            if (enabled) (if (hebrew) "כן" else "Yes") else (if (hebrew) "לא" else "No")
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        listOf(
            (if (hebrew) "בעל מכשיר" else "Device Owner") to state(dpm.isDeviceOwnerApp(context.packageName)),
            (if (hebrew) "נגישות הגדרות ומסך" else "Settings and screen accessibility enabled") to
                state(isManulAccessibilityServiceEnabled(context, SettingsAndShadeAccessibilityService::class.java)),
            (if (hebrew) "נגישות WhatsApp" else "WhatsApp accessibility enabled") to
                state(isManulAccessibilityServiceEnabled(context, WhatsAppGuardAccessibilityService::class.java)),
            (if (hebrew) "נגישות מדיה ומילות מפתח" else "Media and keyword accessibility enabled") to
                state(isManulAccessibilityServiceEnabled(context, MediaAndKeywordAccessibilityService::class.java)),
            (if (hebrew) "אישור VPN" else "VPN permission granted") to state(android.net.VpnService.prepare(context) == null),
            (if (hebrew) "VPN מקומי (Local VPN) מוגדר כפועל" else "Local VPN configured on") to
                state(preferences.getBoolean(DnsFilterPolicy.PREF_MASTER, false)),
            (if (hebrew) "פטור ממיטוב סוללה" else "Battery optimization exemption") to
                state(power.isIgnoringBatteryOptimizations(context.packageName)),
            (if (hebrew) "הודעה לאחר אתחול" else "Boot message") to state(preferences.getBoolean("boot_message", false)),
            (if (hebrew) "צד הפקדים" else "Control side") to
                if (preferences.getBoolean("controls_on_right", true)) {
                    if (hebrew) "ימין" else "Right"
                } else {
                    if (hebrew) "שמאל" else "Left"
                },
        )
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) revision++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    PageShell(if (hebrew) "תקינות המכשיר" else "Device health", if (hebrew) "חזרה" else "Back", onBack) {
        checks.forEach { (name, value) ->
            Text("$name: $value")
        }
        Text(
            if (hebrew) "אישור VPN והגדרות אינם מעידים שהשירות פועל. נגישות מציגה הגדרות מופעלות, לא תקינות בפועל." else
                "VPN permission and settings do not prove the service is running. Accessibility indicates enabled settings, not service health.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            if (hebrew) "יומן DNS: עד 100 הרשומות האחרונות" else "DNS log: up to the 100 most recent entries",
            style = MaterialTheme.typography.titleMedium,
        )
        Text("${if (hebrew) "רשומות" else "Entries"}: ${recentDns.size}")
        Text("${if (hebrew) "חסומות" else "Blocked"}: ${recentDns.count { it.action == "חסום" }}")
        Text("${if (hebrew) "מותרות" else "Allowed"}: ${recentDns.count { it.action == "מותר" }}")
        Text("${if (hebrew) "נוטרו" else "Monitored"}: ${recentDns.count { it.action == "נוטר" }}")
        ManulButton(if (hebrew) "רענון" else "Refresh", onClick = { revision++ })
    }
}

@Composable
private fun CategoryScreen(category: Category, strings: UiStrings, onBack: () -> Unit) {
    PageShell(category.title, strings.back, onBack) {
        Card(
            border = CardDefaults.outlinedCardBorder(),
            colors = manulCardColors(),
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(category.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(category.subtitle, style = MaterialTheme.typography.titleMedium)
                Text(strings.categoryStage(category.stage))
                Text(strings.categoryPreview)
                Text(strings.defaultOff, color = ManulGreen, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun AppCenterScreen(
    app: ManulApplication,
    preferences: SharedPreferences,
    devicePolicyManager: DevicePolicyManager,
    adminComponent: ComponentName,
    strings: UiStrings,
    hebrew: Boolean,
    updateBusy: Boolean,
    updateStatus: String,
    downloadProgress: Int?,
    release: GitHubRelease?,
    updatesDisabled: Boolean,
    updatesOnly: Boolean,
    onUnlock: () -> Unit,
    onCheckUpdates: () -> Unit,
    onInstallUpdate: () -> Unit,
    onSaveGoogleAccount: (email: String, aasToken: String, displayName: String) -> Unit,
    onRemoveGoogleAccount: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ignoredDao = remember(app) { app.database.ignoredUpdateDao() }
    val ignoredUpdates by ignoredDao.observeAll().collectAsState(initial = emptyList())
    val ignoredPackages = ignoredUpdates.mapTo(mutableSetOf()) { it.packageName }
    var updateItems by remember { mutableStateOf(emptyList<AppUpdate>()) }
    var selectedPackages by remember { mutableStateOf(emptySet<String>()) }
    var scanBusy by remember { mutableStateOf(false) }
    var appUpdateBusy by remember { mutableStateOf(false) }
    var appUpdateProgress by remember { mutableStateOf<Map<String, Pair<Boolean, Int?>>>(emptyMap()) }
    val progressHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    var scanStatus by remember { mutableStateOf("") }
    var searchText by remember { mutableStateOf("") }
    var selectedTab by remember { mutableStateOf(0) }
    var showIgnoredApps by remember { mutableStateOf(false) }
    var expandedChangelogs by remember { mutableStateOf(emptySet<String>()) }
    var selfUpdateSelected by remember(release?.tagName) { mutableStateOf(release?.hasUpdate == true) }
    var googleDialogOpen by remember { mutableStateOf(false) }
    var googleBusy by remember { mutableStateOf(false) }
    var googleStatus by remember { mutableStateOf("") }
    var removeAccountConfirmStep by remember { mutableStateOf(false) }
    var googleAccountConnected by remember {
        mutableStateOf(preferences.getString(UpdateCenterManager.GOOGLE_ACCOUNT_MODE, UpdateCenterManager.MODE_ANONYMOUS) == UpdateCenterManager.MODE_GOOGLE)
    }
    fun runAppScan() {
        if (updatesDisabled || scanBusy || appUpdateBusy) return
        scanBusy = true
        scanStatus = if (hebrew) "סורק אפליקציות ועדכונים..." else "Scanning installed apps for updates..."
        if (release == null) onCheckUpdates()
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    UpdateCenterManager.scanInstalledApps(context, preferences) { partial ->
                        withContext(Dispatchers.Main) {
                            updateItems = partial.updates
                            selectedPackages = partial.updates.map { it.packageName }.filterNot { it in ignoredPackages }.toSet()
                            scanStatus = if (hebrew) "נמצאו ${partial.updates.size} עדכונים; הסריקה נמשכת..."
                            else "Found ${partial.updates.size} updates; scan continuing..."
                        }
                    }
                }
                updateItems = result.updates
                selectedPackages = result.updates
                    .asSequence()
                    .map { it.packageName }
                    .filterNot { it in ignoredPackages }
                    .toSet()
                scanStatus = buildString {
                    append(
                        if (result.successfulSources == 0) {
                            if (hebrew) "סריקת מקורות האפליקציות נכשלה."
                            else "App source scans failed."
                        } else {
                            if (hebrew) "סריקת האפליקציות הסתיימה: ${result.updates.size} עדכונים."
                            else "App source scan complete: ${result.updates.size} updates."
                        },
                    )
                    if (result.sourceErrors.isNotEmpty()) {
                        append("\n")
                        append(result.sourceErrors.joinToString("\n"))
                    }
                }
                app.recordLog("INFO", "סריקת מרכז האפליקציות הסתיימה: ${result.updates.size} עדכונים זמינים.")
                if (result.updates.isNotEmpty() && preferences.getBoolean("app_update_notifications", false)) {
                    val eligibleUpdates = result.updates.filterNot { it.packageName in ignoredPackages }
                    val hasNotificationPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                        ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) ==
                        PackageManager.PERMISSION_GRANTED
                    if (eligibleUpdates.isNotEmpty() && hasNotificationPermission) {
                        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            notificationManager.createNotificationChannel(
                                NotificationChannel(
                                    "manul_app_updates",
                                    if (hebrew) "עדכוני אפליקציות" else "App updates",
                                    NotificationManager.IMPORTANCE_DEFAULT,
                                ),
                            )
                        }
                        notificationManager.notify(
                            7610,
                            NotificationCompat.Builder(context, "manul_app_updates")
                                .setSmallIcon(R.drawable.ic_manul)
                                .setContentTitle(if (hebrew) "עדכוני אפליקציות זמינים" else "App updates available")
                                .setContentText(
                                    if (hebrew) "${eligibleUpdates.size} עדכונים זמינים" else "${eligibleUpdates.size} updates available",
                                )
                                .setAutoCancel(true)
                                .build(),
                        )
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                scanStatus = if (hebrew) {
                    "סריקת האפליקציות נכשלה: ${error.message ?: error.javaClass.simpleName}"
                } else {
                    "App scan failed: ${error.message ?: error.javaClass.simpleName}"
                }
                app.recordLog("ERROR", "סריקת מרכז האפליקציות נכשלה (${error.javaClass.simpleName}).")
            } finally {
                scanBusy = false
            }
        }
    }

    LaunchedEffect(updatesDisabled) { if (!updatesDisabled) runAppScan() }

    fun installOne(update: AppUpdate) {
        if (updatesDisabled || appUpdateBusy || updateBusy) return
        appUpdateBusy = true
        appUpdateProgress = appUpdateProgress + (update.packageName to (false to null))
        scanStatus = if (hebrew) "מוריד ומתקין ${update.appName}..." else "Downloading and installing ${update.appName}..."
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    var lastProgress: Int? = null
                    UpdateCenterManager.installUpdate(context, update, preferences, onProgress = { progress ->
                        if (progress != lastProgress) {
                            lastProgress = progress
                            progressHandler.post { appUpdateProgress = appUpdateProgress + (update.packageName to (false to progress)) }
                        }
                    }, onInstalling = {
                        progressHandler.post { appUpdateProgress = appUpdateProgress + (update.packageName to (true to null)) }
                    })
                }
                scanStatus = if (hebrew) "ההתקנה של ${update.appName} נשלחה ל-Android." else "Installation of ${update.appName} was submitted to Android."
                app.recordLog("INFO", "התקנת עדכון נשלחה ל-Android: ${update.packageName}.")
            } catch (error: Exception) {
                scanStatus = if (hebrew) {
                    "עדכון ${update.appName} נכשל (${error.javaClass.simpleName})."
                } else {
                    "Update failed for ${update.appName} (${error.javaClass.simpleName})."
                }
                app.recordLog("ERROR", "התקנת עדכון נכשלה עבור ${update.packageName} (${error.javaClass.simpleName}).")
            } finally {
                appUpdateProgress = appUpdateProgress - update.packageName
                appUpdateBusy = false
            }
        }
    }

    fun installSelected() {
        if (updatesDisabled || appUpdateBusy || scanBusy || updateBusy) return
        val selected = updateItems.filter {
            it.packageName in selectedPackages && it.packageName !in ignoredPackages
        }
        if (selected.isEmpty()) {
            if (release?.hasUpdate == true && selfUpdateSelected && context.packageName !in ignoredPackages) {
                onInstallUpdate()
            } else {
                scanStatus = if (hebrew) "לא נבחרו עדכונים." else "No updates are selected."
            }
            return
        }
        appUpdateBusy = true
        scope.launch {
            val failures = mutableListOf<String>()
            selected.forEach { update ->
                appUpdateProgress = appUpdateProgress + (update.packageName to (false to null))
                scanStatus = if (hebrew) "מתקין ${update.appName}..." else "Installing ${update.appName}..."
                try {
                    withContext(Dispatchers.IO) {
                        var lastProgress: Int? = null
                        UpdateCenterManager.installUpdate(context, update, preferences, onProgress = { progress ->
                            if (progress != lastProgress) {
                                lastProgress = progress
                                progressHandler.post { appUpdateProgress = appUpdateProgress + (update.packageName to (false to progress)) }
                            }
                        }, onInstalling = {
                            progressHandler.post { appUpdateProgress = appUpdateProgress + (update.packageName to (true to null)) }
                        })
                    }
                    app.recordLog("INFO", "התקנת עדכון נשלחה ל-Android: ${update.packageName}.")
                } catch (error: Exception) {
                    failures += "${update.appName} (${error.javaClass.simpleName})"
                    app.recordLog("ERROR", "התקנת עדכון נכשלה עבור ${update.packageName} (${error.javaClass.simpleName}).")
                }
                appUpdateProgress = appUpdateProgress - update.packageName
            }
            scanStatus = if (failures.isEmpty()) {
                if (hebrew) "כל ${selected.size} בקשות העדכון נשלחו ל-Android." else "All ${selected.size} update requests were submitted to Android."
            } else {
                if (hebrew) "נשלחו ${selected.size - failures.size} עדכונים; נכשלו: ${failures.joinToString()}."
                else "${selected.size - failures.size} updates submitted; failed: ${failures.joinToString()}."
            }
            appUpdateBusy = false
            if (release?.hasUpdate == true && selfUpdateSelected && context.packageName !in ignoredPackages) onInstallUpdate()
        }
    }

    fun connectGoogleAccount(email: String, oauthToken: String) {
        if (googleBusy) return
        googleBusy = true
        googleStatus = ""
        scope.launch {
            try {
                val (accountEmail, aasToken) = withContext(Dispatchers.IO) {
                    exchangeGoogleLoginToken(email, oauthToken)
                }
                onSaveGoogleAccount(accountEmail, aasToken, accountEmail)
                googleAccountConnected = true
                googleDialogOpen = false
                googleStatus = if (hebrew) {
                    "חשבון Google חובר ונשמר באופן מוצפן."
                } else {
                    "Google account connected and stored encrypted."
                }
            } catch (error: Exception) {
                googleStatus = if (hebrew) {
                    "חיבור חשבון Google נכשל (${error.javaClass.simpleName})."
                } else {
                    "Google account connection failed (${error.javaClass.simpleName})."
                }
            } finally {
                googleBusy = false
            }
        }
    }

    fun confirmRemoveGoogleAccount() {
        removeAccountConfirmStep = false
        googleBusy = true
        scope.launch {
            try {
                withContext(NonCancellable) {
                    suspendCancellableCoroutine<Unit> { continuation ->
                        val cookies = CookieManager.getInstance()
                        cookies.removeAllCookies {
                            try {
                                cookies.flush()
                                if (continuation.isActive) continuation.resume(Unit)
                            } catch (error: Exception) {
                                if (continuation.isActive) continuation.resumeWithException(error)
                            }
                        }
                    }
                    onRemoveGoogleAccount()
                }
                googleAccountConnected = false
                googleStatus = if (hebrew) {
                    "פרטי חשבון Google והאסימונים הוסרו."
                } else {
                    "Google account credentials and tokens were removed."
                }
            } catch (error: Exception) {
                app.recordLog("ERROR", "Could not remove Google account data (${error.javaClass.simpleName}).")
                googleStatus = if (hebrew) "הסרת החשבון נכשלה." else "Could not remove the account."
            } finally {
                googleBusy = false
            }
        }
    }

    if (googleDialogOpen) {
        GoogleLoginScreen(
            hebrew = hebrew,
            busy = googleBusy,
            error = googleStatus,
            onToken = ::connectGoogleAccount,
            onError = { googleStatus = it },
            onCancel = { googleDialogOpen = false },
        )
        return
    }

    val selfUpdate = release?.toAppCenterUpdate(context.packageName, strings.appName)
    val allUpdates = updateItems + listOfNotNull(selfUpdate)
    val availableUpdates = allUpdates.filterNot { it.packageName in ignoredPackages }
    val visibleUpdates = availableUpdates.filter { update ->
        val query = searchText.trim()
        query.isEmpty() || update.appName.contains(query, ignoreCase = true) ||
            update.packageName.contains(query, ignoreCase = true)
    }
    val accountMode = if (googleAccountConnected) {
        UpdateCenterManager.MODE_GOOGLE
    } else {
        UpdateCenterManager.MODE_ANONYMOUS
    }
    val accountEmail = preferences.getString(UpdateCenterManager.GOOGLE_ACCOUNT_EMAIL, null).orEmpty()
    val selfUpdateAvailable = selfUpdate != null && selfUpdate.packageName !in ignoredPackages
    val pendingUpdateCount = availableUpdates.size

    PageShell(
        strings.appCenter, strings.back, onBack, modifier = Modifier.imePadding(),
        scrollable = selectedTab != 1 || showIgnoredApps,
    ) {
        if (updatesOnly) {
            ManulButton(if (hebrew) "פתיחת ניהול בסיסמת מנהל" else "Unlock management", onClick = onUnlock)
        }
        if (selectedTab == 0 && !showIgnoredApps) {
            OutlinedTextField(
                value = searchText,
                onValueChange = { searchText = it },
                label = { Text(if (hebrew) "חיפוש אפליקציה" else "Search apps") },
                modifier = Modifier.fillMaxWidth().focusRing().focusable(),
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    IconButton(
                        onClick = { runAppScan() },
                        modifier = Modifier.focusRing().focusable().controllerActivation { runAppScan() },
                        enabled = !updatesDisabled && !scanBusy && !appUpdateBusy && !updateBusy,
                    ) {
                        Text(if (scanBusy || updateBusy) "…" else "↻", style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.semantics { contentDescription = strings.checkUpdates })
                    }
                },
            )
        }
        Row(Modifier.fillMaxWidth().focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                onClick = { selectedTab = 0; showIgnoredApps = false },
                modifier = Modifier.weight(1f).focusRing().focusable().controllerActivation { selectedTab = 0; showIgnoredApps = false },
            ) {
                Text(if (hebrew) "עדכונים" else "Updates", fontWeight = if (selectedTab == 0 && !showIgnoredApps) FontWeight.Bold else FontWeight.Normal)
            }
            if (!updatesOnly) {
                TextButton(
                    onClick = { selectedTab = 1; showIgnoredApps = false },
                    modifier = Modifier.weight(1f).focusRing().focusable().controllerActivation { selectedTab = 1; showIgnoredApps = false },
                ) {
                    Text(if (hebrew) "חסימה והסרה" else "Block & Uninstall", fontWeight = if (selectedTab == 1 && !showIgnoredApps) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
                }
            }
        }

        if (showIgnoredApps) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (hebrew) "אפליקציות שהוחרגו מעדכונים" else "Ignored app updates",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                ManulButton(if (hebrew) "חזרה" else "Back", onClick = { showIgnoredApps = false })
            }
            if (ignoredUpdates.isEmpty()) {
                Text(if (hebrew) "אין אפליקציות מוחרגות." else "No apps are ignored.")
            }
            ignoredUpdates.forEach { ignored ->
                val label = try {
                    context.packageManager.getApplicationLabel(
                        context.packageManager.getApplicationInfo(ignored.packageName, 0),
                    ).toString()
                } catch (_: PackageManager.NameNotFoundException) {
                    ignored.packageName
                }
                Card(
                    border = CardDefaults.outlinedCardBorder(),
                    colors = manulCardColors(),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(label, fontWeight = FontWeight.SemiBold)
                            Text(ignored.packageName, style = MaterialTheme.typography.bodySmall)
                        }
                        ManulButton(
                            if (hebrew) "הסר החרגה" else "Unignore",
                            onClick = { scope.launch { ignoredDao.unignore(ignored.packageName) } },
                        )
                    }
                }
            }
        } else if (selectedTab == 1) {
            AppCatalogScreen(
                preferences = preferences,
                devicePolicyManager = devicePolicyManager,
                adminComponent = adminComponent,
                hebrew = hebrew,
                onBack = onBack,
                modifier = Modifier.weight(1f),
                embedded = true,
            )
        } else {
            if (release?.hasUpdate == true && context.packageName !in ignoredPackages) {
                SelfUpdateAction(release, hebrew, updatesDisabled || updateBusy, downloadProgress, onInstallUpdate)
            }
            Card(
                border = CardDefaults.outlinedCardBorder(),
                colors = manulCardColors(),
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val ringBackground = MaterialTheme.colorScheme.surfaceVariant
                        val ringForeground = MaterialTheme.colorScheme.primary
                        Box(Modifier.size(58.dp), contentAlignment = Alignment.Center) {
                            Canvas(Modifier.fillMaxSize()) {
                                drawArc(
                                    color = ringBackground,
                                    startAngle = -90f,
                                    sweepAngle = 360f,
                                    useCenter = false,
                                    style = Stroke(width = 5.dp.toPx()),
                                )
                                val progress = if (pendingUpdateCount == 0) 0f else 360f
                                drawArc(
                                    color = ringForeground,
                                    startAngle = -90f,
                                    sweepAngle = progress,
                                    useCenter = false,
                                    style = Stroke(width = 5.dp.toPx()),
                                )
                            }
                            Text(pendingUpdateCount.toString(), fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(
                            if (hebrew) "עדכונים ממתינים" else "Pending updates",
                            modifier = Modifier.weight(1f),
                            fontWeight = FontWeight.Bold,
                        )
                        ManulButton(
                            if (hebrew) "עדכן הכל" else "Update All",
                            onClick = { installSelected() },
                            enabled = !updatesDisabled && !appUpdateBusy && !scanBusy && !updateBusy &&
                                (selectedPackages.any { it !in ignoredPackages } ||
                                    selfUpdateAvailable && selfUpdateSelected && context.packageName !in ignoredPackages),
                        )
                    }
                    Text(
                        if (scanBusy) {
                            if (hebrew) "הסריקה פועלת" else "Scan in progress"
                        } else if (scanStatus.isNotBlank()) {
                            scanStatus
                        } else {
                            if (hebrew) "טרם בוצעה סריקה" else "No scan has run yet"
                        },
                        modifier = Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!updatesOnly) {
                    HorizontalDivider()
                    Text(
                        when {
                            accountMode == UpdateCenterManager.MODE_GOOGLE && accountEmail.isNotBlank() ->
                                if (hebrew) "חשבון Google: $accountEmail" else "Google account: $accountEmail"
                            hebrew -> "לא מחובר — נדרש חשבון Google לסריקת Google Play"
                            else -> "Not connected — Google account required for Google Play scans"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).focusGroup(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedButton(
                            onClick = { googleStatus = ""; googleDialogOpen = true },
                            modifier = Modifier.focusRing().focusable().controllerActivation {
                                if (!googleBusy) { googleStatus = ""; googleDialogOpen = true }
                            },
                            enabled = !googleBusy,
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp),
                        ) {
                            Text(
                                if (accountMode == UpdateCenterManager.MODE_GOOGLE) {
                                    if (hebrew) "החלף" else "Change"
                                } else {
                                    if (hebrew) "חבר" else "Connect"
                                },
                            )
                        }
                        if (accountMode == UpdateCenterManager.MODE_GOOGLE) {
                            OutlinedButton(
                                onClick = { removeAccountConfirmStep = true },
                                modifier = Modifier.focusRing().focusable().controllerActivation { if (!googleBusy) removeAccountConfirmStep = true },
                                enabled = !googleBusy,
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp),
                            ) { Text(if (hebrew) "הסר" else "Remove") }
                        }
                    }
                    if (googleStatus.isNotBlank()) Text(googleStatus, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(
                        onClick = { showIgnoredApps = true },
                        modifier = Modifier.focusRing().focusable().controllerActivation { showIgnoredApps = true },
                    ) { Text(if (hebrew) "אפליקציות מוחרגות" else "Ignored apps") }
                    }
                    if (updatesDisabled) {
                        Text(
                            if (hebrew) "כל העדכונים, כולל עדכונים ידניים, מושבתים בהגדרות." else "All updates, including manual updates, are disabled in settings.",
                            color = ManulAmber,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            if (updateStatus.isNotBlank()) {
                Text(updateStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            visibleUpdates.forEach { update ->
                val ignored = update.packageName in ignoredPackages
                val expanded = update.packageName in expandedChangelogs
                val progress = appUpdateProgress[update.packageName]
                Card(
                    border = CardDefaults.outlinedCardBorder(),
                    colors = manulCardColors(),
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LauncherAppIcon(LauncherApp(update.appName, update.packageName, 0), Modifier.size(40.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(update.appName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(update.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(
                                when (update.source) {
                                    AppUpdateSource.GOOGLE_PLAY -> "Google Play"
                                    AppUpdateSource.FDROID -> "F-Droid"
                                    AppUpdateSource.GITHUB -> "GitHub"
                                },
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        Text(
                            "${update.installedVersion} → ${update.availableVersion} · ${"%.1f".format(Locale.ROOT, update.sizeBytes / 1024f / 1024f)} MB",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (progress != null) {
                            if (progress.first) {
                                Text(if (hebrew) "מתקין..." else "Installing...")
                            } else {
                                Text(if (progress.second == null) {
                                    if (hebrew) "מוריד..." else "Downloading..."
                                } else {
                                    if (hebrew) "מוריד... ${progress.second}%" else "Downloading... ${progress.second}%"
                                })
                                if (progress.second == null) {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                } else {
                                    LinearProgressIndicator(progress = { progress.second!! / 100f }, modifier = Modifier.fillMaxWidth())
                                }
                            }
                        } else if (update.source == AppUpdateSource.GITHUB && updateBusy) {
                            Text(if (downloadProgress == null) {
                                if (hebrew) "מתקין..." else "Installing..."
                            } else if (hebrew) "מוריד... $downloadProgress%" else "Downloading... $downloadProgress%")
                            if (downloadProgress != null) {
                                LinearProgressIndicator(progress = { downloadProgress / 100f }, modifier = Modifier.fillMaxWidth())
                            }
                        }
                        if (update.changelog.isNotBlank()) {
                            Text(
                                if (hebrew) "מה חדש" else "What's new",
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                android.text.Html.fromHtml(update.changelog, android.text.Html.FROM_HTML_MODE_COMPACT).toString().trim(),
                                maxLines = if (expanded) Int.MAX_VALUE else 3,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(
                                onClick = {
                                    expandedChangelogs = if (expanded) {
                                        expandedChangelogs - update.packageName
                                    } else {
                                        expandedChangelogs + update.packageName
                                    }
                                },
                                modifier = Modifier.focusRing().focusable().controllerActivation {
                                    expandedChangelogs = if (expanded) expandedChangelogs - update.packageName
                                    else expandedChangelogs + update.packageName
                                },
                            ) {
                                Text(if (hebrew) "עוד" else "More")
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = (if (update.source == AppUpdateSource.GITHUB) selfUpdateSelected else update.packageName in selectedPackages) && !ignored,
                                onCheckedChange = { checked ->
                                    if (update.source == AppUpdateSource.GITHUB) {
                                        selfUpdateSelected = checked && !ignored
                                    } else selectedPackages = if (checked && !ignored) {
                                        selectedPackages + update.packageName
                                    } else {
                                        selectedPackages - update.packageName
                                    }
                                },
                                enabled = !ignored && !updatesDisabled && !appUpdateBusy && !updateBusy && !scanBusy,
                                modifier = Modifier.focusRing().focusable().controllerActivation {
                                    if (!ignored && !updatesDisabled && !appUpdateBusy && !updateBusy && !scanBusy) {
                                        if (update.source == AppUpdateSource.GITHUB) {
                                            selfUpdateSelected = !selfUpdateSelected
                                        } else selectedPackages = if (update.packageName in selectedPackages) {
                                            selectedPackages - update.packageName
                                        } else {
                                            selectedPackages + update.packageName
                                        }
                                    }
                                },
                            )
                            Text(
                                if (ignored) {
                                    if (hebrew) "מוחרג מעדכונים" else "Ignored"
                                } else {
                                    if (hebrew) "כלול בעדכן הכל" else "Include in Update All"
                                },
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (!updatesOnly) OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        if (ignored) {
                                            ignoredDao.unignore(update.packageName)
                                        } else {
                                            ignoredDao.ignore(
                                                IgnoredUpdate(update.packageName, System.currentTimeMillis()),
                                            )
                                            selectedPackages = selectedPackages - update.packageName
                                            if (update.source == AppUpdateSource.GITHUB) selfUpdateSelected = false
                                        }
                                    }
                                },
                            ) {
                                Text(if (ignored) {
                                    if (hebrew) "הסר החרגה" else "Unignore"
                                } else {
                                    if (hebrew) "החרג" else "Ignore"
                                })
                            }
                        }
                        ManulButton(
                            if (hebrew) "עדכן" else "Update",
                            onClick = {
                                if (!updatesDisabled && !appUpdateBusy && !updateBusy) {
                                    if (update.source == AppUpdateSource.GITHUB) onInstallUpdate() else installOne(update)
                                }
                            },
                            enabled = !ignored && !updatesDisabled && !appUpdateBusy && !updateBusy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }

    if (removeAccountConfirmStep) {
        AlertDialog(
            onDismissRequest = { removeAccountConfirmStep = false },
            title = { Text(if (hebrew) "הסרת חשבון Google" else "Remove Google account") },
            text = {
                Text(if (hebrew) "להסיר את החשבון ואת העוגיות של הדפדפן הפנימי? פעולה זו תנתק גם מאתרים אחרים."
                else "Remove the account and all internal browser cookies? This also signs you out of other websites.")
            },
            confirmButton = {
                TextButton(
                    onClick = { confirmRemoveGoogleAccount() },
                    modifier = Modifier.focusRing().focusable().controllerActivation { confirmRemoveGoogleAccount() },
                ) {
                    Text(if (hebrew) "אישור" else "Confirm")
                }
            },
            dismissButton = {
                TextButton(onClick = { removeAccountConfirmStep = false }, modifier = Modifier.focusRing().focusable()) {
                    Text(if (hebrew) "ביטול" else "Cancel")
                }
            },
        )
    }
}

@Composable
private fun PageShell(
    title: String,
    backDescription: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    scrollable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    // Header stays pinned so the back arrow is always reachable, even
    // after scrolling deep into a long screen.
    Column(modifier.fillMaxSize().focusGroup()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 6.dp, end = 18.dp, top = 10.dp),
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.controllerActivation(onBack).focusRing().focusable(),
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = backDescription)
            }
            Text(
                title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
            )
        }
        Column(
            (if (scrollable) Modifier.fillMaxSize().verticalScroll(rememberScrollState()) else Modifier.fillMaxSize())
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun OnboardingScreen(
    strings: UiStrings,
    checks: List<SetupCheck>,
    accountCount: Int?,
    checkboxMode: Boolean,
    controlsOnRight: Boolean,
    protectionConsent: Boolean,
    onProtectionConsent: (Boolean) -> Unit,
    protectionError: String?,
    adbStatus: String,
    adbBusy: Boolean,
    adbConnected: Boolean,
    onRequestAccounts: () -> Unit,
    onRefreshAccounts: () -> Unit,
    onOpenSettings: (Intent) -> Unit,
    onSetDeviceOwner: () -> Unit,
    onSkip: () -> Unit,
    onFinish: () -> Unit,
) {
    var adbCommandCopied by remember { mutableStateOf(false) }
    var accountsVerified by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val owner = (context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager)
        .isDeviceOwnerApp(context.packageName)
    val accountPermissionGranted = ContextCompat.checkSelfPermission(
        context,
        android.Manifest.permission.GET_ACCOUNTS,
    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    val checked = checks.associateBy { it.id }
    LaunchedEffect(accountCount, accountPermissionGranted) {
        if (!accountPermissionGranted || accountCount != 0) accountsVerified = false
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp).focusGroup(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_manul), contentDescription = "Manul", modifier = Modifier.size(46.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                Text(strings.welcome, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("${strings.appName} · Manul ${BuildConfig.VERSION_NAME}", color = MaterialTheme.colorScheme.primary)
            }
        }
        Text(strings.wizardIntro, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(strings.permissions, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

        PermissionRow(
            strings.accessibility,
            statusText(strings, checked["accessibility"]?.granted),
            strings.accessibilityOptional,
            onClick = { onOpenSettings(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
            actionLabel = strings.openSettings,
        )
        PermissionRow(
            strings.notifications,
            statusText(strings, checked["notifications"]?.granted),
            strings.notificationsOptional,
            onClick = {
                onOpenSettings(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                )
            },
            actionLabel = strings.openSettings,
        )
        PermissionRow(
            strings.exactAlarms,
            statusText(strings, checked["exact_alarms"]?.granted),
            strings.exactAlarmsOptional,
            onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    onOpenSettings(
                        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                            .setData(Uri.parse("package:${context.packageName}")),
                    )
                } else {
                    onOpenSettings(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            .setData(Uri.parse("package:${context.packageName}")),
                    )
                }
            },
            actionLabel = strings.openSettings,
        )
        PermissionRow(
            strings.battery,
            statusText(strings, checked["battery"]?.granted),
            strings.batteryOptional,
            onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    onOpenSettings(
                        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                            .setData(Uri.parse("package:${context.packageName}")),
                    )
                }
            },
            actionLabel = strings.openSettings,
        )
        PermissionRow(
            strings.overlay,
            statusText(strings, checked["overlay"]?.granted),
            strings.overlayOptional,
            onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    onOpenSettings(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                            .setData(Uri.parse("package:${context.packageName}")),
                    )
                }
            },
            actionLabel = strings.openSettings,
        )
        PermissionRow(
            strings.deviceOwner,
            if (owner) strings.enabled else strings.notEnabled,
            strings.deviceOwnerSummary,
            onClick = null,
        )
        PermissionRow(
            strings.googleAccounts,
            when {
                !accountPermissionGranted -> strings.permissionNeeded
                accountCount == null -> strings.checkAgain
                accountCount == 0 -> strings.noGoogleAccounts
                else -> strings.accountsFound(accountCount)
            },
            if (accountCount != null && accountCount > 0) strings.removeAccountsWarning else strings.accountCountPrivacy,
            onClick = if (accountPermissionGranted) onRefreshAccounts else onRequestAccounts,
        )
        ManulButton(strings.accountSettings, onClick = {
            onOpenSettings(Intent(Settings.ACTION_SYNC_SETTINGS))
        })
        if (accountPermissionGranted && accountCount == 0) {
            ToggleRow(
                strings.accountVerification,
                strings.accountVerificationDescription,
                accountsVerified,
                checkboxMode,
                controlsOnRight,
            ) {
                accountsVerified = it
            }
        }

        ToggleRow(
            strings.selfProtectionConsent,
            strings.selfProtectionDescription,
            protectionConsent,
            checkboxMode,
            controlsOnRight,
            onProtectionConsent,
        )
        if (protectionError != null) {
            Text(protectionError, color = MaterialTheme.colorScheme.error)
        }

        Text(strings.wirelessAdb, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(strings.wirelessAdbSteps)
        Text(
            if (adbConnected) {
                if (strings == HebrewStrings) "ADB מחובר למכשיר הזה." else "ADB is connected to this phone."
            } else {
                if (strings == HebrewStrings) "ADB עדיין לא מחובר. בצעו צימוד וחזרו לכאן לפני הפעלת בעל המכשיר." else "ADB is not connected yet. Pair Wireless debugging and return here before setting Device Owner."
            },
            color = if (adbConnected) ManulGreen else MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
        ManulButton(strings.openWirelessSettings, onClick = {
            onOpenSettings(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Intent("android.settings.WIRELESS_DEBUGGING_SETTINGS")
                } else {
                    Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                },
            )
        })
        Text(strings.legacyAdbTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(strings.legacyAdbGuide, style = MaterialTheme.typography.bodySmall)
        ManulButton(strings.copyUsbAdbCommand, onClick = {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(
                ClipData.newPlainText(
                    strings.copyUsbAdbCommand,
                    "adb shell dpm set-device-owner com.manul.lock/.admin.ManulDeviceAdminReceiver",
                ),
            )
            adbCommandCopied = true
        })
        if (adbCommandCopied) {
            Text(strings.adbCommandCopied, color = MaterialTheme.colorScheme.primary)
        }
        if (adbStatus.isNotBlank()) Text(adbStatus)
        ManulButton(
            strings.setDeviceOwner,
            enabled = !adbBusy && adbConnected && owner.not() && accountPermissionGranted &&
                accountCount == 0 && accountsVerified,
            onClick = onSetDeviceOwner,
        )
        Text(strings.ownerConsentHint, style = MaterialTheme.typography.bodySmall)

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ManulButton(strings.skip, onClick = onSkip, modifier = Modifier.weight(1f))
            ManulButton(strings.finish, onClick = onFinish, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    status: String,
    detail: String,
    onClick: (() -> Unit)?,
    actionLabel: String? = null,
) {
    val cardModifier = if (onClick == null) {
        Modifier.fillMaxWidth()
    } else {
        Modifier.fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .controllerActivation(onClick)
            .focusRing()
            .focusable()
    }
    Card(
        modifier = cardModifier,
        colors = manulCardColors(),
        shape = ManulShapes.small,
    ) {
        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 2)
                Text(
                    status,
                    color = if (
                        status == EnglishStrings.enabled ||
                        status == HebrewStrings.enabled ||
                        status == EnglishStrings.noGoogleAccounts ||
                        status == HebrewStrings.noGoogleAccounts
                    ) ManulGreen else ManulBlue,
                    maxLines = 2,
                )
            }
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (actionLabel != null && onClick != null) {
                ManulButton(actionLabel, onClick = onClick)
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    checkboxMode: Boolean,
    controlsOnRight: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val controlAtStart = controlsOnRight == isRtl
    val control: @Composable () -> Unit = {
        if (checkboxMode) {
            Checkbox(checked, onCheckedChange, modifier = Modifier.focusRing().focusable())
        } else {
            Switch(checked, onCheckedChange, modifier = Modifier.focusRing().focusable(), colors = manulSwitchColors())
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = { onCheckedChange(!checked) })
            .controllerActivation { onCheckedChange(!checked) }
            .focusRing()
            .focusable()
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (controlAtStart) control()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!controlAtStart) control()
    }
}

@Composable
private fun SettingsSectionHeader(title: String, subtitle: String) {
    Column(
        Modifier.fillMaxWidth().padding(top = ManulSpacing.section, bottom = ManulSpacing.small),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ManulCard(
    title: String,
    subtitle: String,
    icon: String,
    vectorIcon: ImageVector? = null,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .controllerActivation(onClick)
            .focusRing()
            .focusable(),
        colors = manulCardColors(),
        shape = ManulShapes.medium,
        border = androidx.compose.material3.CardDefaults.outlinedCardBorder(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(ManulSpacing.cardPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                Modifier.size(48.dp)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f), ManulShapes.small),
                contentAlignment = Alignment.Center,
            ) {
                if (vectorIcon != null) {
                    Icon(vectorIcon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                } else {
                    Text(icon, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleLarge)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ManulButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.controllerActivation(onClick).focusRing().focusable(),
        shape = ManulShapes.small,
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
    ) {
        Text(label, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun OverlaySheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(ManulPalette.scrim)
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().clickable(onClick = {}),
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        ) {
            Column(
                Modifier.heightIn(max = 680.dp).verticalScroll(rememberScrollState()).padding(22.dp).focusGroup(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun InfoSheet(
    strings: UiStrings,
    hebrew: Boolean,
    checkboxMode: Boolean,
    controlsOnRight: Boolean,
    darkMode: Boolean,
    updateChannel: UpdateChannel,
    updatesDisabled: Boolean,
    updateBusy: Boolean,
    updateStatus: String,
    downloadProgress: Int?,
    release: GitHubRelease?,
    onLanguage: (Boolean) -> Unit,
    onCheckboxMode: (Boolean) -> Unit,
    onControlsOnRight: (Boolean) -> Unit,
    onDarkMode: (Boolean) -> Unit,
    onRemoteManagement: () -> Unit,
    onUpdateChannel: (UpdateChannel) -> Unit,
    onUpdatesDisabled: (Boolean) -> Unit,
    onCheckUpdates: () -> Unit,
    onInstallUpdate: () -> Unit,
    onNetFree: () -> Unit,
    onLogs: () -> Unit,
    onClose: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(
            painter = painterResource(R.drawable.ic_manul),
            contentDescription = strings.appName,
            modifier = Modifier.size(44.dp),
        )
        Column {
            Text(strings.infoTitle, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(strings.infoBody, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Text("com.manul.lock · ${BuildConfig.VERSION_NAME}", color = ManulBlue)
    HorizontalDivider()

    if (release?.hasUpdate == true) {
        SelfUpdateAction(release, hebrew, updatesDisabled || updateBusy, downloadProgress, onInstallUpdate)
    }

    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(strings.languageTitle, fontWeight = FontWeight.SemiBold)
        Text(strings.languageDescription, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ManulButton("עברית", onClick = { onLanguage(true) }, modifier = Modifier.weight(1f), enabled = !hebrew)
            ManulButton("English", onClick = { onLanguage(false) }, modifier = Modifier.weight(1f), enabled = hebrew)
        }
    }

    ToggleRow(
        strings.darkTheme,
        strings.darkThemeDescription,
        darkMode,
        checkboxMode,
        controlsOnRight,
        onDarkMode,
    )
    ManulButton(if (hebrew) "ניהול מרחוק" else "Remote management", onClick = onRemoteManagement, modifier = Modifier.fillMaxWidth())

    ToggleRow(
        strings.updatesDisabled,
        strings.updatesDisabledDescription,
        updatesDisabled,
        checkboxMode,
        controlsOnRight,
        onUpdatesDisabled,
    )
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(strings.updateChannelTitle, fontWeight = FontWeight.SemiBold)
        Text(strings.updateChannelDescription, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ManulButton(
                strings.stableChannel,
                onClick = { onUpdateChannel(UpdateChannel.STABLE) },
                modifier = Modifier.weight(1f),
                enabled = updateChannel != UpdateChannel.STABLE,
            )
            ManulButton(
                strings.prebuildChannel,
                onClick = { onUpdateChannel(UpdateChannel.PREBUILD) },
                modifier = Modifier.weight(1f),
                enabled = updateChannel != UpdateChannel.PREBUILD,
            )
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(strings.checkUpdates, fontWeight = FontWeight.SemiBold)
        Text(strings.checkUpdatesDescription, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ManulButton(
            strings.checkUpdates,
            onClick = onCheckUpdates,
            modifier = Modifier.fillMaxWidth(),
            enabled = !updatesDisabled && !updateBusy,
        )
    }
    if (updateStatus.isNotBlank()) {
        Text(
            updateStatus,
            color = if (updateStatus.startsWith(strings.updateFailurePrefix)) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurface
            },
        )
    }
    release?.let { available ->
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(strings.releaseNotesTitle(available.versionName), fontWeight = FontWeight.SemiBold)
            Text(available.visibleReleaseNotes(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(strings.netFreeTitle, fontWeight = FontWeight.SemiBold)
        Text(strings.netFreeDescription, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ManulButton(strings.netFreeButton, onClick = onNetFree, modifier = Modifier.fillMaxWidth())
    }

    ToggleRow(
        strings.controlsOnRight,
        strings.controlsOnRightDescription,
        controlsOnRight,
        checkboxMode,
        controlsOnRight,
        onControlsOnRight,
    )
    ToggleRow(
        strings.checkboxMode,
        strings.checkboxModeDescription,
        checkboxMode,
        checkboxMode,
        controlsOnRight,
        onCheckboxMode,
    )
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(strings.logsTitle, fontWeight = FontWeight.SemiBold)
        Text(strings.logsDescription, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ManulButton(strings.logsButton, onClick = onLogs, modifier = Modifier.fillMaxWidth())
    }
    ManulButton(strings.close, onClick = onClose, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun SelfUpdateAction(
    release: GitHubRelease,
    hebrew: Boolean,
    disabled: Boolean,
    progress: Int?,
    onInstall: () -> Unit,
) {
    Button(onClick = onInstall, enabled = !disabled, modifier = Modifier.fillMaxWidth()) {
        Text(if (hebrew) "הורד והתקן עדכון (v${release.versionName})" else "Download and install update (v${release.versionName})")
    }
    if (progress != null) {
        LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
        Text("$progress%", style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun LogsScreen(
    strings: UiStrings,
    entries: List<LogEntity>,
    onBack: () -> Unit,
    onClear: () -> Unit,
) {
    val context = LocalContext.current
    PageShell(strings.logsTitle, strings.back, onBack) {
        Text(strings.logsDescription, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(strings.logActionsTitle, fontWeight = FontWeight.SemiBold)
            Text(strings.logActionsDescription, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ManulButton(
                strings.copyLogs,
                onClick = {
                    val content = entries.joinToString("\n") { entry ->
                        "${formatLogTimestamp(entry.timestampMillis)} · ${strings.severity(entry.severity)} · ${entry.description}"
                    }
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText(strings.logsTitle, content))
                },
                modifier = Modifier.weight(1f),
                enabled = entries.isNotEmpty(),
            )
            ManulButton(
                strings.clearLogs,
                onClick = onClear,
                modifier = Modifier.weight(1f),
                enabled = entries.isNotEmpty(),
            )
        }
        if (entries.isEmpty()) {
            Card(
                border = CardDefaults.outlinedCardBorder(),
                colors = manulCardColors(),
            ) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(strings.emptyLogsTitle, fontWeight = FontWeight.SemiBold)
                    Text(strings.emptyLogsDescription, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            entries.forEach { entry ->
                Card(
                    border = CardDefaults.outlinedCardBorder(),
                    colors = manulCardColors(),
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            "${formatLogTimestamp(entry.timestampMillis)} · ${strings.severity(entry.severity)}",
                            color = if (entry.severity == "ERROR") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(entry.description)
                    }
                }
            }
        }
    }
}

private fun formatLogTimestamp(timestampMillis: Long): String =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        .withZone(ZoneId.systemDefault())
        .format(Instant.ofEpochMilli(timestampMillis))

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.focusRing(): Modifier {
    var focused by remember { mutableStateOf(false) }
    val requester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    return bringIntoViewRequester(requester).onFocusChanged {
        focused = it.isFocused
        if (it.isFocused) scope.launch { requester.bringIntoView() }
    }
        .drawWithContent {
            drawContent()
            if (focused) {
                drawRoundRect(
                    color = ManulBlue,
                    style = Stroke(width = 3.dp.toPx()),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(14.dp.toPx()),
                )
            }
        }
}

private fun statusText(strings: UiStrings, value: Boolean?): String = when (value) {
    true -> strings.enabled
    false -> strings.notEnabled
    null -> strings.checking
}

private interface UiStrings {
    val appName: String
    val brandDescription: String
    val preferences: String
    val info: String
    val back: String
    val switchLanguage: String
    val openSettings: String
    val protectionStatus: String
    val parentalControls: String
    val parentalControlsDescription: String
    val favorites: String
    val favoritesDescription: String
    val noFavorites: String
    val categoryOneTitle: String
    val categoryOneDescription: String
    val wifiAllowlistTitle: String
    val wifiAllowlistDescription: String
    val ssidLabel: String
    val addSsid: String
    val removeSsid: String
    val noAllowedSsids: String
    val manageAllowedNetworks: String
    val deviceOwnerRequired: String
    val wifiDisableFailed: String
    val wifiAllowlistUnsupported: String
    val protectionApplyFailed: String
    val protectionNotSupported: String
    fun protectionCount(active: Int, total: Int): String
    fun allowedSsidCount(count: Int): String
    val deviceOwnerActive: String
    val deviceOwnerOff: String
    val ownerEnabled: String
    val ownerNotEnabled: String
    val settings: String
    val appCenter: String
    val appCenterSubtitle: String
    val appCenterUpdatesTitle: String
    val appCenterUpdatesDescription: String
    val appCenterUpdateAvailable: String
    val manageApps: String
    val emergency: String
    val stageOneNote: String
    val darkTheme: String
    val darkThemeDescription: String
    val checkboxMode: String
    val checkboxModeDescription: String
    val hebrew: String
    val hebrewDescription: String
    val controlsOnRight: String
    val controlsOnRightDescription: String
    val selfProtectionDescription: String
    val accountVerificationDescription: String
    val updatesDisabled: String
    val updatesDisabledDescription: String
    val updateChannelTitle: String
    val updateChannelDescription: String
    val stableChannel: String
    val prebuildChannel: String
    val checkUpdates: String
    val checkUpdatesDescription: String
    val checkingUpdates: String
    val updateFailurePrefix: String
    fun updateAvailable(version: String): String
    fun upToDate(version: String): String
    fun updateFailed(reason: String?): String
    val downloadingUpdate: String
    val installingUpdate: String
    val updateCancelled: String
    fun releaseNotesTitle(version: String): String
    val downloadInstallUpdate: String
    val languageTitle: String
    val languageDescription: String
    val netFreeTitle: String
    val netFreeDescription: String
    val netFreeButton: String
    val provisionerButton: String
    val quickProtectionButton: String
    val qrProvisioningButton: String
    val logsButton: String
    val logsTitle: String
    val logsDescription: String
    val copyLogs: String
    val clearLogs: String
    val logActionsTitle: String
    val logActionsDescription: String
    val emptyLogsTitle: String
    val emptyLogsDescription: String
    fun severity(value: String): String
    val noMotion: String
    val categoryPreview: String
    val defaultOff: String
    val openWizard: String
    val appCenterEmpty: String
    val welcome: String
    val wizardIntro: String
    val permissions: String
    val accessibility: String
    val accessibilityOptional: String
    val notifications: String
    val notificationsOptional: String
    val exactAlarms: String
    val exactAlarmsOptional: String
    val battery: String
    val batteryOptional: String
    val overlay: String
    val overlayOptional: String
    val deviceOwner: String
    val deviceOwnerSummary: String
    val googleAccounts: String
    val permissionNeeded: String
    val checkAgain: String
    val noGoogleAccounts: String
    val removeAccountsWarning: String
    val accountCountPrivacy: String
    val accountSettings: String
    val accountVerification: String
    val selfProtectionConsent: String
    val wirelessAdb: String
    val wirelessAdbSteps: String
    val openWirelessSettings: String
    val pairingCodePrompt: String
    val legacyAdbTitle: String
    val legacyAdbGuide: String
    val copyUsbAdbCommand: String
    val adbCommandCopied: String
    val deviceIp: String
    val pairingPort: String
    val pairingCode: String
    val pair: String
    val connectPort: String
    val connect: String
    val setDeviceOwner: String
    val ownerConsentHint: String
    val skip: String
    val finish: String
    val enabled: String
    val notEnabled: String
    val checking: String
    val pairing: String
    val paired: String
    val pairingFailed: String
    val connecting: String
    val connected: String
    val connectionFailed: String
    val settingDeviceOwner: String
    fun adbFailure(reason: String?): String
    val infoTitle: String
    val infoBody: String
    val close: String
    val emergencyTitle: String
    val emergencyBody: String
    val openDialer: String
    fun stageLabel(stage: String): String
    fun categoryStage(stage: String): String
    fun accountsFound(count: Int): String
}

private object EnglishStrings : UiStrings {
    override val appName = "Manul"
    override val brandDescription = "Device management"
    override val preferences = "Preferences"
    override val info = "Info"
    override val back = "Back"
    override val switchLanguage = "עברית"
    override val openSettings = "Open settings"
    override val protectionStatus = "Protection status"
    override val parentalControls = "Parental Controls"
    override val parentalControlsDescription = "Choose app management and media restrictions."
    override val favorites = "Favorites"
    override val favoritesDescription = "Your starred protection controls."
    override val noFavorites = "No favorites yet. Star a protection row to add it here."
    override val categoryOneTitle = "Basic network and hardware locks"
    override val categoryOneDescription = "Device Owner controls are optional and start OFF. Android may limit availability by version or device manufacturer."
    override val wifiAllowlistTitle = "Allowed Wi-Fi networks"
    override val wifiAllowlistDescription = "Add exact Wi-Fi network names (SSIDs). When the allowlist is active, other Wi-Fi networks are blocked."
    override val ssidLabel = "Network name (SSID)"
    override val addSsid = "Add"
    override val removeSsid = "Remove"
    override val noAllowedSsids = "The list is empty; enabling the allowlist blocks all Wi-Fi networks."
    override val manageAllowedNetworks = "Manage allowed networks"
    override val deviceOwnerRequired = "Set Manul as Device Owner before enabling this protection."
    override val wifiDisableFailed = "Android did not allow Manul to turn Wi-Fi off."
    override val wifiAllowlistUnsupported = "Wi-Fi allowlists require Android 13 or later."
    override val protectionApplyFailed = "Android could not apply this protection."
    override val protectionNotSupported = "This protection is not supported on this device."
    override fun protectionCount(active: Int, total: Int) = "Active: $active / $total"
    override fun allowedSsidCount(count: Int) = "Allowed networks: $count"
    override val deviceOwnerActive = "DEVICE OWNER ACTIVE"
    override val deviceOwnerOff = "DEVICE OWNER NOT ENABLED"
    override val ownerEnabled = "Manul device-owner controls are available."
    override val ownerNotEnabled = "Complete setup to enable device-owner features."
    override val settings = "Settings"
    override val appCenter = "App Center"
    override val appCenterSubtitle = "Updates and app sources"
    override val appCenterUpdatesTitle = "Manul updates"
    override val appCenterUpdatesDescription = "Check GitHub Releases and install a verified update without leaving App Center."
    override val appCenterUpdateAvailable = "An update for Manul is available"
    override val emergency = "Emergency"
    override val stageOneNote = "Parental Accessibility rules start OFF; service access is enabled explicitly in Android Settings."
    override val darkTheme = "AMOLED dark theme"
    override val darkThemeDescription = "Use a dark background with readable light text."
    override val checkboxMode = "Use checkboxes (instead of switches)"
    override val checkboxModeDescription = "Show checkbox controls instead of switches throughout the app."
    override val hebrew = "Hebrew / RTL interface"
    override val hebrewDescription = "Use Hebrew text and right-to-left screen layout."
    override val controlsOnRight = "Control side: right / left"
    override val controlsOnRightDescription = "Choose whether switches and checkboxes appear on the right or left."
    override val selfProtectionDescription = "Allow Manul to block its uninstall while it is Device Owner."
    override val accountVerificationDescription = "Confirm manually in Android Settings that no Google accounts remain."
    override val updatesDisabled = "Disable all updates (including manual)"
    override val updatesDisabledDescription = "Block update checks and installation from this app."
    override val updateChannelTitle = "Update channel"
    override val updateChannelDescription = "Choose stable releases or prerelease builds."
    override val stableChannel = "Stable channel"
    override val prebuildChannel = "Prebuild channel"
    override val checkUpdates = "Check for updates"
    override val checkUpdatesDescription = "Check GitHub for a newer APK and read its release notes."
    override val checkingUpdates = "Checking GitHub for updates…"
    override val updateFailurePrefix = "Update failed:"
    override fun updateAvailable(version: String) = "Version $version is available."
    override fun upToDate(version: String) = "Latest channel release is $version; this app is up to date."
    override fun updateFailed(reason: String?) = "Update failed: ${reason ?: "unknown error"}"
    override val downloadingUpdate = "Downloading update…"
    override val installingUpdate = "Installing update…"
    override val updateCancelled = "Update installation was cancelled because updates were disabled."
    override fun releaseNotesTitle(version: String) = "Release notes · $version"
    override val downloadInstallUpdate = "Download and install update"
    override val languageTitle = "Language"
    override val languageDescription = "Choose Hebrew with RTL layout or English with LTR layout."
    override val netFreeTitle = "NetFree CA certificate setup"
    override val netFreeDescription = "Check NetFree connectivity and Android CA status. Certificate installation always requires your confirmation."
    override val netFreeButton = "Open NetFree certificate manager"
    override val provisionerButton = "Provision another Android device"
    override val quickProtectionButton = "Initial deployment, permissions & system setup"
    override val qrProvisioningButton = "Factory-reset device QR"
    override val manageApps = "Open app catalog and management"
    override val logsButton = "Error log (Logs)"
    override val logsTitle = "Error and event log"
    override val logsDescription = "Shows saved app errors, ADB and Device Owner activity, and update checks."
    override val copyLogs = "Copy logs"
    override val clearLogs = "Clear logs"
    override val logActionsTitle = "Log actions"
    override val logActionsDescription = "Copy the displayed records or remove all saved entries."
    override val emptyLogsTitle = "No log entries"
    override val emptyLogsDescription = "Errors and important app events will appear here."
    override fun severity(value: String) = if (value == "ERROR") "Error" else "Information"
    override val noMotion = "Screen navigation is immediate with no transition effects."
    override val categoryPreview = "This category is included in the settings map. Its restriction controls will be introduced in the corresponding stage."
    override val defaultOff = "All restrictions are OFF by default."
    override val openWizard = "Continue setup"
    override val appCenterEmpty = "Check and install releases from App Center."
    override val welcome = "Welcome to Manul"
    override val wizardIntro = "Review the setup checks below. Optional permissions are never enabled without your action."
    override val permissions = "Permission and setup checks"
    override val accessibility = "Accessibility"
    override val accessibilityOptional = "Checked for status. Not required by Stage 1."
    override val notifications = "Notifications"
    override val notificationsOptional = "Optional; used only when Manul adds notifications."
    override val exactAlarms = "Exact alarms"
    override val exactAlarmsOptional = "Optional; no schedule is enabled in Stage 1."
    override val battery = "Battery optimization"
    override val batteryOptional = "Optional; Manul has no background watchdog in Stage 1."
    override val overlay = "Display over other apps"
    override val overlayOptional = "Optional; no overlay is used in Stage 1."
    override val deviceOwner = "Device Owner"
    override val deviceOwnerSummary = "Optional system-level setup. Only continue on a device you own or administer."
    override val googleAccounts = "Google accounts"
    override val permissionNeeded = "Account access needed"
    override val checkAgain = "Not checked"
    override val noGoogleAccounts = "No Google accounts detected"
    override val removeAccountsWarning = "Remove Google accounts temporarily before setting Device Owner."
    override val accountCountPrivacy = "Account visibility can be limited by Android. Confirm the account list in Settings; names are never stored."
    override val accountSettings = "Open Android account settings"
    override val accountVerification = "I checked Android Settings and confirmed no Google accounts remain."
    override val selfProtectionConsent = "I understand and allow Manul to block its uninstall while it is Device Owner."
    override val wirelessAdb = "Wireless ADB setup"
    override val wirelessAdbSteps = "On Android 11+, open Wireless debugging. Manul discovers the pairing and connection services automatically; use the high-priority notification to enter the six-digit pairing code."
    override val openWirelessSettings = "Open Wireless debugging settings"
    override val pairingCodePrompt = "Enter the 6-digit pairing code"
    override val legacyAdbTitle = "Set up using a computer / USB cable (Android 8–10)"
    override val legacyAdbGuide = "With Manul already installed, enable USB debugging and connect the device. On the computer, open cmd inside the Android Platform Tools (ADB) folder, then run the copied command. Remove all Google accounts first; setting Device Owner is a factory-reset-level change."
    override val copyUsbAdbCommand = "Copy USB ADB command"
    override val adbCommandCopied = "ADB command copied."
    override val deviceIp = "Device IP address"
    override val pairingPort = "Pairing port"
    override val pairingCode = "Pairing code"
    override val pair = "Pair"
    override val connectPort = "Connection port"
    override val connect = "Connect"
    override val setDeviceOwner = "Set Manul as Device Owner"
    override val ownerConsentHint = "This sends only the Device Owner provisioning command over the paired ADB connection. Continue only after AccountManager reports no accounts, you verify the list in Android Settings, and you explicitly consent above. Removing Device Owner later requires ADB deprovisioning or a factory reset."
    override val skip = "Skip for now"
    override val finish = "Finish setup"
    override val enabled = "Enabled"
    override val notEnabled = "Not enabled"
    override val checking = "Checking"
    override val pairing = "Pairing…"
    override val paired = "Paired. Connect using the Wireless debugging connection port."
    override val pairingFailed = "Pairing failed. Check the IP, pairing port and code."
    override val connecting = "Connecting…"
    override val connected = "Connected to Wireless debugging."
    override val connectionFailed = "Connection failed. Pair first and use the connection port."
    override val settingDeviceOwner = "Provisioning Device Owner…"
    override fun adbFailure(reason: String?) = "Wireless ADB failed: ${reason ?: "unknown error"}"
    override val infoTitle = "Manul · Stage 5"
    override val infoBody = "Optional parental Accessibility rules, network and hardware restrictions, release updates, and event logs."
    override val close = "Close"
    override val emergencyTitle = "Emergency"
    override val emergencyBody = "Use the system dialer to contact local emergency services. Manul will not place a call automatically."
    override val openDialer = "Open system dialer"
    override fun stageLabel(stage: String) = "Category $stage"
    override fun categoryStage(stage: String) = "Category $stage"
    override fun accountsFound(count: Int) = "$count Google account(s) detected"
}

private object HebrewStrings : UiStrings by EnglishStrings {
    override val appName = "מנעול"
    override val brandDescription = "ניהול והגדרות מכשיר"
    override val preferences = "העדפות"
    override val info = "מידע"
    override val back = "חזרה"
    override val switchLanguage = "English"
    override val openSettings = "פתיחת הגדרות"
    override val protectionStatus = "מצב הגנה"
    override val parentalControls = "בקרת הורים"
    override val parentalControlsDescription = "בחירת הגבלות לניהול אפליקציות ולמדיה."
    override val favorites = "מועדפים"
    override val favoritesDescription = "בקרי ההגנה שסימנתם בכוכב."
    override val noFavorites = "עדיין אין מועדפים. סמנו שורת הגנה בכוכב כדי להוסיף אותה לכאן."
    override val categoryOneTitle = "נעילות רשת וחומרה בסיסיות"
    override val categoryOneDescription = "בקרות בעל מכשיר הן אופציונליות ומתחילות כבויות. הזמינות תלויה בגרסת Android וביצרן."
    override val wifiAllowlistTitle = "רשתות Wi-Fi מותרות"
    override val wifiAllowlistDescription = "הוסיפו שמות מדויקים של רשתות Wi-Fi (SSID). כשהרשימה פעילה, החיבור לרשתות אחרות נחסם."
    override val ssidLabel = "שם הרשת (SSID)"
    override val addSsid = "הוספה"
    override val removeSsid = "הסרה"
    override val noAllowedSsids = "הרשימה ריקה; הפעלתה תחסום את כל רשתות ה-Wi-Fi."
    override val manageAllowedNetworks = "ניהול רשתות מותרות"
    override val deviceOwnerRequired = "יש להגדיר את מנעול כבעל המכשיר לפני הפעלת ההגנה."
    override val wifiDisableFailed = "Android לא אפשר למנעול לכבות את ה-Wi-Fi."
    override val wifiAllowlistUnsupported = "רשימת רשתות Wi-Fi נתמכת ב-Android 13 ומעלה."
    override val protectionApplyFailed = "Android לא הצליח להפעיל את ההגנה."
    override val protectionNotSupported = "ההגנה אינה נתמכת במכשיר הזה."
    override fun protectionCount(active: Int, total: Int) = "פעילות: $active / $total"
    override fun allowedSsidCount(count: Int) = "רשתות מותרות: $count"
    override val deviceOwnerActive = "בעל המכשיר פעיל"
    override val deviceOwnerOff = "בעל המכשיר לא הופעל"
    override val ownerEnabled = "הגדרות בעל המכשיר של מנעול זמינות."
    override val ownerNotEnabled = "השלימו את ההגדרה להפעלת תכונות בעל המכשיר."
    override val settings = "הגדרות"
    override val appCenter = "מרכז אפליקציות"
    override val appCenterSubtitle = "עדכונים ומקורות אפליקציות"
    override val appCenterUpdatesTitle = "עדכוני מנעול מ-GitHub"
    override val appCenterUpdatesDescription = "בדיקת GitHub Releases והתקנת עדכון מאומת ישירות ממרכז האפליקציות."
    override val appCenterUpdateAvailable = "עדכון זמין עבור מנעול"
    override val emergency = "חירום"
    override val stageOneNote = "כללי נגישות לבקרת הורים כבויים כברירת מחדל ודורשים הפעלה מפורשת בהגדרות Android."
    override val darkTheme = "ערכת נושא AMOLED כהה"
    override val darkThemeDescription = "מציגה רקע כהה וטקסט בהיר וקריא."
    override val checkboxMode = "השתמש בתיבות סימון (במקום מתגים)"
    override val checkboxModeDescription = "הצגת תיבות סימון במקום מתגים בכל מסכי האפליקציה."
    override val hebrew = "ממשק עברי / ימין לשמאל"
    override val hebrewDescription = "הצגת ממשק בעברית ובכיוון ימין לשמאל."
    override val controlsOnRight = "צד הפקדים: ימין / שמאל"
    override val controlsOnRightDescription = "בחירת הצד שבו יוצגו מתגים ותיבות סימון."
    override val selfProtectionDescription = "מאפשר למנעול לחסום הסרה כל עוד הוא מוגדר כבעל המכשיר."
    override val accountVerificationDescription = "אישור ידני בהגדרות Android שלא נותרו חשבונות Google."
    override val updatesDisabled = "השבת את כל העדכונים (כולל ידניים)"
    override val updatesDisabledDescription = "חסימת בדיקת עדכונים והתקנתם מתוך האפליקציה."
    override val updateChannelTitle = "ערוץ עדכונים"
    override val updateChannelDescription = "בחירת גרסאות יציבות או גרסאות פיתוח מקדימות."
    override val stableChannel = "ערוץ יציב (Stable)"
    override val prebuildChannel = "ערוץ Prebuild"
    override val checkUpdates = "בדיקת עדכונים"
    override val checkUpdatesDescription = "בדיקת גרסה חדשה ב-GitHub והצגת הערות הגרסה."
    override val checkingUpdates = "בודק עדכונים ב-GitHub…"
    override val updateFailurePrefix = "בדיקת העדכון נכשלה:"
    override fun updateAvailable(version: String) = "גרסה $version זמינה."
    override fun upToDate(version: String) = "הגרסה האחרונה בערוץ היא $version; האפליקציה מעודכנת."
    override fun updateFailed(reason: String?) = "בדיקת העדכון נכשלה: ${reason ?: "שגיאה לא ידועה"}"
    override val downloadingUpdate = "מוריד עדכון…"
    override val installingUpdate = "מתקין עדכון…"
    override val updateCancelled = "התקנת העדכון בוטלה כי העדכונים הושבתו."
    override fun releaseNotesTitle(version: String) = "הערות גרסה · $version"
    override val downloadInstallUpdate = "הורדה והתקנת עדכון"
    override val languageTitle = "שפת הממשק"
    override val languageDescription = "בחירת עברית וכיוון ימין לשמאל, או English וכיוון שמאל לימין."
    override val netFreeTitle = "הגדרת תעודת NetFree CA"
    override val netFreeDescription = "בדיקת חיבור NetFree ומצב תעודות CA. התקנת תעודה תמיד דורשת אישור שלכם."
    override val netFreeButton = "פתיחת מנהל תעודת NetFree"
    override val provisionerButton = "הפעלת מכשיר Android אחר"
    override val quickProtectionButton = "הקמה, הרשאות והגדרות מערכת ראשוניות"
    override val qrProvisioningButton = "קוד QR למכשיר מאופס"
    override val manageApps = "פתיחת קטלוג וניהול אפליקציות"
    override val logsButton = "יומן תקלות (Logs)"
    override val logsTitle = "יומן תקלות ואירועים"
    override val logsDescription = "מציג שגיאות, אירועי ADB ובעל מכשיר, ובדיקות עדכונים."
    override val copyLogs = "העתקת יומן"
    override val clearLogs = "ניקוי יומן"
    override val logActionsTitle = "פעולות ביומן"
    override val logActionsDescription = "העתקת הרשומות המוצגות או מחיקת כל הרשומות השמורות."
    override val emptyLogsTitle = "אין רשומות ביומן"
    override val emptyLogsDescription = "שגיאות ואירועים חשובים באפליקציה יופיעו כאן."
    override fun severity(value: String) = if (value == "ERROR") "שגיאה" else "מידע"
    override val noMotion = "המעבר בין מסכים מיידי וללא אפקטים."
    override val categoryPreview = "הקטגוריה מופיעה במפת ההגדרות. בקרי ההגבלה יתווספו בשלב המתאים."
    override val defaultOff = "כל ההגבלות כבויות כברירת מחדל."
    override val openWizard = "המשך הגדרה"
    override val appCenterEmpty = "בדיקת עדכונים והתקנת גרסאות זמינות בחלונית מידע וכלים מהירים."
    override val welcome = "ברוכים הבאים למנעול"
    override val wizardIntro = "בדקו את סטטוס ההגדרה. הרשאות אופציונליות לא מופעלות ללא פעולה שלכם."
    override val permissions = "בדיקות הרשאות והגדרה"
    override val accessibility = "נגישות"
    override val accessibilityOptional = "נבדק. לא נדרש בשלב 1."
    override val notifications = "התראות"
    override val notificationsOptional = "אופציונלי; ישמש להתראות בשלבים עתידיים."
    override val exactAlarms = "התראות מדויקות"
    override val exactAlarmsOptional = "אופציונלי; אין לוחות זמנים פעילים בשלב 1."
    override val battery = "מיטוב סוללה"
    override val batteryOptional = "אופציונלי; בשלב 1 אין שירות רקע פעיל."
    override val overlay = "הצגה מעל אפליקציות אחרות"
    override val overlayOptional = "אופציונלי; בשלב 1 לא נעשה שימוש בשכבת-על."
    override val deviceOwner = "בעל המכשיר"
    override val deviceOwnerSummary = "הגדרת מערכת אופציונלית. המשיכו רק במכשיר שבבעלותכם או בניהולכם."
    override val googleAccounts = "חשבונות Google"
    override val permissionNeeded = "נדרשת גישה לחשבונות"
    override val checkAgain = "לא נבדק"
    override val noGoogleAccounts = "לא זוהו חשבונות Google"
    override val removeAccountsWarning = "יש להסיר זמנית חשבונות Google לפני הגדרת בעל המכשיר."
    override val accountCountPrivacy = "Android עשויה להגביל את נראות החשבונות. בדקו בהגדרות; שמות אינם נשמרים."
    override val accountSettings = "פתיחת הגדרות חשבונות Android"
    override val accountVerification = "בדקתי בהגדרות Android והסרתי את כל חשבונות Google."
    override val selfProtectionConsent = "אני מבין/ה ומאשר/ת חסימת הסרת מנעול כל עוד הוא בעל המכשיר."
    override val wirelessAdb = "הגדרת ADB אלחוטי"
    override val wirelessAdbSteps = "ב-Android 11 ומעלה פתחו ניפוי אלחוטי. מנעול יאתר אוטומטית את שירותי הצימוד והחיבור; הזינו את קוד הצימוד בן שש הספרות בהתראה בעדיפות גבוהה."
    override val openWirelessSettings = "פתיחת הגדרות ניפוי אלחוטי"
    override val pairingCodePrompt = "הזן קוד צימוד בן 6 ספרות"
    override val legacyAdbTitle = "הפעלה דרך מחשב / כבל USB (אנדרואיד 8–10)"
    override val legacyAdbGuide = "כאשר מנעול כבר מותקן, הפעילו ניפוי USB וחברו את המכשיר למחשב. פתחו cmd בתוך תיקיית ADB (Android Platform Tools) במחשב והפעילו את הפקודה שהועתקה. הסירו תחילה את כל חשבונות Google; הגדרת בעל מכשיר היא שינוי שמחייב איפוס להגדרות היצרן כדי לבטל."
    override val copyUsbAdbCommand = "העתקת פקודת ADB דרך USB"
    override val adbCommandCopied = "פקודת ADB הועתקה."
    override val deviceIp = "כתובת IP של המכשיר"
    override val pairingPort = "יציאת צימוד"
    override val pairingCode = "קוד צימוד"
    override val pair = "צימוד"
    override val connectPort = "יציאת חיבור"
    override val connect = "חיבור"
    override val setDeviceOwner = "הגדרת מנעול כבעל המכשיר"
    override val ownerConsentHint = "הפקודה היחידה שתישלח בחיבור ADB היא הגדרת בעל מכשיר. המשיכו רק לאחר שבדיקת AccountManager נקייה, אימות הרשימה בהגדרות Android ואישור מפורש. להסרת בעל המכשיר נדרש ADB או איפוס להגדרות היצרן."
    override val skip = "דילוג לעת עתה"
    override val finish = "סיום הגדרה"
    override val enabled = "מופעל"
    override val notEnabled = "לא מופעל"
    override val checking = "בודק"
    override val pairing = "מתבצע צימוד…"
    override val paired = "הצימוד הצליח. התחברו באמצעות יציאת החיבור."
    override val pairingFailed = "הצימוד נכשל. בדקו כתובת IP, יציאה וקוד."
    override val connecting = "מתחבר…"
    override val connected = "החיבור לניפוי אלחוטי הצליח."
    override val connectionFailed = "החיבור נכשל. בצעו צימוד והשתמשו ביציאת החיבור."
    override val settingDeviceOwner = "מגדיר בעל מכשיר…"
    override fun adbFailure(reason: String?) = "פעולת ADB נכשלה: ${reason ?: "שגיאה לא ידועה"}"
    override val infoTitle = "מנעול · שלב 5"
    override val infoBody = "כללי נגישות אופציונליים לבקרת הורים, הגבלות רשת וחומרה, עדכוני גרסאות ויומן אירועים."
    override val close = "סגירה"
    override val emergencyTitle = "חירום"
    override val emergencyBody = "השתמשו בחייגן המערכת לשיחה לשירותי החירום המקומיים. מנעול לא ייזום שיחה."
    override val openDialer = "פתיחת חייגן המערכת"
    override fun stageLabel(stage: String) = "קטגוריה $stage"
    override fun categoryStage(stage: String) = "קטגוריה $stage"
    override fun accountsFound(count: Int) = "זוהו $count חשבונות Google"
}

