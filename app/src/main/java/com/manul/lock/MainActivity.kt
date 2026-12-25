@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.manul.lock

import android.accounts.AccountManager
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.app.admin.FactoryResetProtectionPolicy
import android.app.admin.WifiSsidPolicy
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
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
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.filled.Accessibility
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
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
import androidx.compose.material3.TextButton
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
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
) : java.io.Serializable

internal data class Protection(
    val id: String,
    val title: String,
    val description: String,
    val titleHe: String,
    val descriptionHe: String,
    val restriction: String? = null,
    // False means Android has no honest Device Owner policy for turning
    // this on. The row stays visible (so a legacy state can still be
    // turned off) but enabling is disabled instead of faking success.
    val available: Boolean = true,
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
    available: Boolean = true,
) = Protection(id, title, description, titleHe, descriptionHe, restriction, available)

internal val systemProtections = listOf(
    systemRestriction("config_location", "Lock location settings", "נעילת הגדרות מיקום", "Prevent changing location settings.", "מונעת שינוי של הגדרות המיקום.", UserManager.DISALLOW_CONFIG_LOCATION),
    systemRestriction("nfc", "Block NFC", "חסימת NFC", "Android 15+: disable the NFC radio. Earlier versions: block Beam and use a best-effort Settings guard; NFC itself can remain active.", "ב-Android 15 ומעלה מכבה את רכיב ה-NFC. בגרסאות קודמות נחסמים Beam ומסכי הגדרות כמיטב יכולתם; NFC עשוי להישאר פעיל.", UserManager.DISALLOW_OUTGOING_BEAM),
    systemRestriction("bluetooth", "Block Bluetooth", "חסימת Bluetooth", "Prevent using Bluetooth.", "מונעת שימוש ב-Bluetooth.", UserManager.DISALLOW_BLUETOOTH),
    systemRestriction("microphone", "Mute microphone", "השתקת מיקרופון", "Mute the microphone globally through Device Owner policy; this can also affect calls.", "משתיקה את המיקרופון בכל המכשיר באמצעות מדיניות בעל מכשיר; עשויה להשפיע גם על שיחות.", UserManager.DISALLOW_UNMUTE_MICROPHONE),
    Protection("auto_rotate", "Block auto-rotate", "Keep automatic screen rotation off. If it is turned back on elsewhere, Manul turns it off again; turning this switch off restores the previous state.", "חסימת סיבוב אוטומטי", "שומרת את הסיבוב האוטומטי כבוי. אם מדליקים אותו ממקום אחר, מנעול מכבה שוב; כיבוי המתג מחזיר את המצב הקודם."),
    systemRestriction("airplane", "Lock airplane mode", "נעילת מצב טיסה", "Prevent enabling or changing airplane mode.", "מונעת הפעלה ושינוי של מצב טיסה.", UserManager.DISALLOW_AIRPLANE_MODE),
    systemRestriction("bluetooth_sharing", "Block Bluetooth sharing", "חסימת שיתוף Bluetooth", "Prevent sharing files over Bluetooth; other sharing methods may remain available.", "מונעת שיתוף קבצים באמצעות Bluetooth; שיטות שיתוף אחרות עשויות להישאר זמינות.", UserManager.DISALLOW_BLUETOOTH_SHARING),
    systemRestriction("tethering", "Lock hotspot settings", "נעילת הגדרות נקודה חמה", "Prevent configuring tethering and portable hotspots.", "מונעת שינוי הגדרות שיתוף אינטרנט ונקודה חמה.", UserManager.DISALLOW_CONFIG_TETHERING),
    systemRestriction("mobile_networks", "Lock mobile network settings", "נעילת הגדרות רשת סלולרית", "Prevent configuring mobile networks and APNs.", "מונעת שינוי הגדרות רשת סלולרית ונקודות גישה.", UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS),
    systemRestriction("cell_broadcasts", "Lock emergency alert settings", "נעילת הגדרות התראות חירום", "Prevent changing cell broadcast settings; this does not disable emergency alerts.", "מונעת שינוי הגדרות שידורי חירום; אינה מכבה התראות חירום.", UserManager.DISALLOW_CONFIG_CELL_BROADCASTS),
    systemRestriction("printing", "Block printing", "חסימת הדפסה", "Prevent printing from apps.", "מונעת הדפסה מאפליקציות.", UserManager.DISALLOW_PRINTING),
    Protection("auto_time", "Require automatic date and time", "Require automatic time and prevent changing date/time settings.", "נעילת תאריך ושעה אוטומטיים", "מחייבת שעה אוטומטית ומונעת שינוי הגדרות תאריך ושעה."),
    Protection("auto_timezone", "Require automatic timezone", "Require automatic timezone and prevent changing date/time settings. Android 11 or later.", "נעילת אזור זמן אוטומטי", "מחייבת אזור זמן אוטומטי ומונעת שינוי הגדרות התאריך והשעה. דורשת Android 11 ומעלה."),
    systemRestriction("autofill", "Block Autofill", "חסימת מילוי אוטומטי", "Prevent using Autofill services.", "מונעת שימוש בשירותי מילוי אוטומטי.", UserManager.DISALLOW_AUTOFILL),
    Protection("third_party_capture", "Block third-party screen capture", "Disable screen capture through the same Android capture policy and the Media guard.", "חסימת לכידה מצד אפליקציות צד שלישי", "חסימת צילום מסך באמצעות מדיניות הצילום של Android והגנת המדיה."),
    systemRestriction("assist", "Block Alexa content sharing", "חסימת שיתוף תוכן עם אלכסה", "Apply Android's DISALLOW_ASSIST_CONTENT policy. This blocks Assist content sharing, including Alexa only when it is using Android's assistant integration; it does not block every way an app can access content.", "מפעילה את מדיניות DISALLOW_ASSIST_CONTENT של Android. היא חוסמת שיתוף דרך ממשק Assist, כולל Alexa רק כאשר היא משתמשת בשילוב העוזר של Android; היא אינה חוסמת כל דרך שבה אפליקציה יכולה לגשת לתוכן.", UserManager.DISALLOW_ASSIST_CONTENT, Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q),
    Protection("keyguard", "Disable keyguard", "Disable the keyguard through Device Owner policy.", "השבתת מסך נעילה", "השבתת מסך הנעילה באמצעות מדיניות בעל מכשיר."),
    systemRestriction("wallpaper", "Lock wallpaper", "נעילת טפט", "Prevent changing the wallpaper.", "מונעת שינוי הטפט.", UserManager.DISALLOW_SET_WALLPAPER),
    systemRestriction("user_icon", "Lock user icon", "נעילת סמל משתמש", "Prevent changing the user icon.", "מונעת שינוי סמל המשתמש.", UserManager.DISALLOW_SET_USER_ICON),
    systemRestriction("volume", "Lock volume adjustment", "נעילת שינוי עוצמת הקול", "Prevent adjusting the master volume. The current volume level is not muted or changed by this switch.", "מונעת שינוי של עוצמת הקול הראשית. המתג אינו משתיק ואינו משנה את רמת הקול הנוכחית.", UserManager.DISALLOW_ADJUST_VOLUME),
    Protection("lockscreen_notifications", "Block lockscreen notifications", "Hide secure lockscreen notifications.", "חסימת התראות במסך נעילה", "מסתירה התראות מאובטחות במסך הנעילה."),
    systemRestriction("system_errors", "Block system error dialogs", "חסימת חלונות שגיאה של המערכת", "Suppress system error dialogs.", "מונעת חלונות שגיאה של המערכת.", UserManager.DISALLOW_SYSTEM_ERROR_DIALOGS),
    systemRestriction("vpn", "Lock VPN configuration", "נעילת הגדרות VPN", "Prevent changing VPN configuration.", "מונעת שינוי הגדרות VPN.", UserManager.DISALLOW_CONFIG_VPN),
    systemRestriction("private_dns", "Lock Private DNS", "נעילת Private DNS", "Prevent changing Private DNS settings.", "מונעת שינוי הגדרות Private DNS.", "disallow_config_private_dns" /* DISALLOW_CONFIG_PRIVATE_DNS, API 29 */),
    // Password settings (including the "password_change" entry block) live
    // only in the dedicated Passwords menu at the top of Settings
    // (PasswordUi.kt), not in this regular protections list.
    systemRestriction("add_user", "Block adding users", "חסימת הוספת משתמשים", "Prevent adding users and guests.", "מונעת הוספת משתמשים ואורחים.", UserManager.DISALLOW_ADD_USER),
    systemRestriction("remove_user", "Block removing users", "חסימת הסרת משתמשים", "Prevent removing users.", "מונעת הסרת משתמשים.", UserManager.DISALLOW_REMOVE_USER),
    systemRestriction("modify_accounts", "Block account changes", "חסימת שינוי חשבונות", "Prevent adding or removing accounts.", "מונעת הוספה והסרה של חשבונות.", UserManager.DISALLOW_MODIFY_ACCOUNTS),
    systemRestriction("remove_work_profile", "Block work-profile removal", "חסימת הסרת פרופיל עבודה", "Prevent removing a managed work profile.", "מונעת הסרת פרופיל עבודה מנוהל.", UserManager.DISALLOW_REMOVE_MANAGED_PROFILE),
    systemRestriction("credentials", "Lock security credentials", "נעילת אישורי אבטחה", "Prevent configuring credentials and certificates; this is not a lockscreen-password policy.", "מונעת שינוי הגדרות אישורי אבטחה ותעודות; אינה מדיניות לסיסמת מסך הנעילה.", UserManager.DISALLOW_CONFIG_CREDENTIALS),
    systemRestriction("factory_reset", "Block factory reset", "חסימת איפוס להגדרות יצרן", "One switch with the Accessibility reset-options guard: toggling either toggles both. Prevents factory reset from Settings; recovery reset may still be possible.", "מתג אחד עם חסימת מסכי האיפוס בנגישות: לחיצה על אחד מהם משנה את שניהם. מונעת איפוס דרך ההגדרות; איפוס דרך מצב שחזור עדיין עשוי להיות אפשרי.", UserManager.DISALLOW_FACTORY_RESET),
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
    Category("network", "Basic network and hardware locks", "Wi-Fi, mobile data, USB and developer options", "◉", "1", "נעילות רשת וחומרה בסיסיות", "Wi-Fi, אינטרנט סלולרי, USB ומצב מפתחים"),
    Category("dns", "Content Filtering & DNS Rules", "DNS filtering and content controls", "⌁", "1", "סינון תוכן וכללי DNS", "סינון תוכן וכללי DNS"),
    Category("system", "Settings & Screen Hardening", "Device and screen restrictions", "▣", "2", "הקשחת הגדרות ומסך", "הגבלות מכשיר ומסך"),
    Category("accessibility", "Accessibility & Settings Guards", "Accessibility and Settings protections", "◉", "2", "בקרות נגישות והגדרות", "בקרות נגישות והגדרות"),
    Category("communications", "Communications", "Calls and messages", "⌕", "3", "תקשורת", "שיחות והודעות"),
    Category("apps", "App & Content Management", "App management and content controls", "▦", "4", "ניהול וחסימת אפליקציות ותוכן", "ניהול אפליקציות ובקרות תוכן"),
    Category("kiosk", "Launcher & Kiosk Modes", "Console and kiosk modes", "⌂", "5", "לאונצ'ר ומצבי קיוסק", "מצבי קונסולה וקיוסק"),
    // Internal id stays "protection" for saved navigation state; the
    // category itself is now the direct app time-quota screen.
    Category("protection", "App Time Quotas", "Daily time limits for selected apps", "◷", "6", "מכסת זמן לאפליקציות", "מכסת זמן יומית לאפליקציות נבחרות"),
    Category("updates", "App Center & Updates", "Updates and app sources", "↓", "7", "מרכז האפליקציות ועדכונים", "עדכונים ומקורות אפליקציות"),
    Category("schedules", "Schedules, Routes & Location", "Limits, calendars and location", "◷", "8", "לוחות זמנים, מסלולים ומיקום", "מגבלות, לוחות שנה ומיקום"),
    Category("frp", "Custom Factory Reset Protection", "Authorized Google accounts after reset", "🔒", "9", "הגנת FRP מותאמת", "חשבונות Google מורשים לאחר איפוס"),
)

private fun categoryIcon(categoryId: String): ImageVector = when (categoryId) {
    "network" -> Icons.Default.Wifi
    "dns" -> Icons.Default.FilterAlt
    "system" -> Icons.Default.Shield
    "accessibility" -> Icons.Default.Accessibility
    "communications" -> Icons.Default.Call
    "apps" -> Icons.Default.Apps
    "kiosk" -> Icons.Default.Home
    "protection" -> Icons.Default.Timer
    "updates" -> Icons.Default.Download
    "schedules" -> Icons.Default.CalendarMonth
    "frp" -> Icons.Default.Lock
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
        const val EXTRA_FORCE_ANSWER = "com.manul.lock.extra.FORCE_ANSWER"

        // Same call-screening answer key/limit as the top-level
        // constants in ManulCallScreeningConstants.kt.
        const val ANSWER_TEXT = "com.manul.lock.extra.ANSWER_TEXT"
        const val TIMEOUT_MS = 4_000L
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
        BootLaunch.cancelFallback(this)
        intent?.removeExtra(EXTRA_QR_PIN)
        intent?.removeExtra(EXTRA_NFC_PIN)
        visibleActivities.add(this)
        if (intent?.getBooleanExtra(BootLaunch.EXTRA_BOOT_FAST, false) == true) {
            // Boot first frame before encrypted preferences/database:
            // plain Manul shell, real app on the next frame.
            setContent {
                Box(
                    Modifier.fillMaxSize().background(ManulPalette.navyDeep).padding(24.dp),
                ) {
                    androidx.compose.material3.Text(
                        "מנעול",
                        color = ManulPalette.text,
                        style = androidx.compose.material3.MaterialTheme.typography.headlineLarge,
                    )
                }
            }
            window.decorView.post {
                if (!isFinishing && !isDestroyed) loadMainContent()
            }
            return
        }
        loadMainContent()
    }

    private fun loadMainContent() {
        val app = application as ManulApplication
        val preferences = app.securePreferences
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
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

    override fun onResume() {
        super.onResume()
        // Settle a pending Home-role request here too, not only in the
        // launcher settings composition: with auto-close UI on, showing
        // the system role dialog stops/finishes this activity, so that
        // composition may never resume to confirm or roll back. The mode
        // then stayed switched on while Manul was never made the default
        // Home app, and Home/Back escaped to the stock launcher.
        val preferences = (application as ManulApplication).securePreferences
        if (ManulHomeLauncher.hasLaunchedPendingHome(preferences) ||
            (ManulHomeLauncher.hasPendingHome(preferences) && ManulHomeLauncher.isDefaultHome(this))
        ) {
            runCatching { ManulHomeLauncher.resolvePendingHome(this, preferences) }
                .onFailure {
                    android.util.Log.e("ManulHome", "Could not settle pending Home role", it)
                }
        }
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

/**
 * Snapshot/state writes that a later restore depends on must be verified.
 * apply() can lose the snapshot (or the desired state) on process death
 * while the platform policy already changed, which breaks reversibility.
 */
internal fun SharedPreferences.Editor.commitChecked(message: String) {
    check(commit()) { message }
}

/** Every startActivity in this file goes through here: a missing/blocked
 *  Settings screen must surface as an error, never as a crash. */
internal fun startActivityChecked(context: Context, intent: Intent): Boolean =
    runCatching { context.startActivity(intent) }.isSuccess

/**
 * Asks Android for the call-screening role. The RoleManager contract
 * requires the request to be launched for a result from the foreground
 * Activity; a plain startActivity (especially with FLAG_ACTIVITY_NEW_TASK)
 * is not a valid role request, so the dialog never grants the role and
 * the incoming-calls switch could never turn on. Returns true when the
 * system dialog/settings was shown (or the role is already held).
 */
internal fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current != null) {
        if (current is Activity) return current
        current = (current as? ContextWrapper)?.baseContext
    }
    return null
}

internal fun callScreeningRoleIntent(context: Context): Intent? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
    // A disabled screening service does not qualify for the role and
    // does not appear in default-apps settings, so the request dialog
    // silently does nothing. Re-enable our own component first, the
    // same fix the Home role needed.
    runCatching {
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context, "com.manul.lock.ManulCallScreeningService"),
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP,
        )
    }
    val roles = context.getSystemService(android.app.role.RoleManager::class.java)
        ?: return null
    if (roles.isRoleHeld(android.app.role.RoleManager.ROLE_CALL_SCREENING)) return null
    return if (roles.isRoleAvailable(android.app.role.RoleManager.ROLE_CALL_SCREENING)) {
        roles.createRequestRoleIntent(android.app.role.RoleManager.ROLE_CALL_SCREENING)
    } else {
        Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
    }
}

internal fun requestCallScreeningRole(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
    val roles = context.getSystemService(android.app.role.RoleManager::class.java)
        ?: return false
    if (roles.isRoleHeld(android.app.role.RoleManager.ROLE_CALL_SCREENING)) return true
    val intent = callScreeningRoleIntent(context) ?: return false
    val activity = context.findActivity()
    return runCatching {
        if (activity != null) {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(intent, 0x4D43)
        } else {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }.isSuccess || startActivityChecked(
        context,
        Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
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
    // Saveable: leaving to another app (or process death while the task
    // stays in recents) returns to the same screen. Closing the app or
    // auto-close removes the task, so the next launch starts fresh.
    var screen by rememberSaveable {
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
    var wifiAllowlistReturnScreen by rememberSaveable { mutableStateOf("category") }
    var managementReturnScreen by rememberSaveable { mutableStateOf("app_center") }
    var categoryReturnScreen by rememberSaveable { mutableStateOf("home") }
    var stageNineReturnScreen by rememberSaveable { mutableStateOf("home") }
    var passwordsReturnScreen by rememberSaveable { mutableStateOf("home") }
    var browserSitesReturnScreen by rememberSaveable { mutableStateOf("category") }
    var selectedCategory by rememberSaveable { mutableStateOf<Category?>(null) }
    var showInfo by remember { mutableStateOf(false) }
    var pendingPasswordAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    // Set when backgrounded on a locked screen: the screen is kept, but
    // returning demands the master password again before it is usable;
    // dismissing that gate falls back home instead of exposing it.
    var relockPending by rememberSaveable { mutableStateOf(false) }
    var isAdminSessionUnlocked by remember {
        mutableStateOf(settingsAccess == MainActivity.SettingsAccess.MAIN_ADMIN ||
            settingsAccess == MainActivity.SettingsAccess.KIOSK_ADMIN)
    }
    var protectionListUnlocked by remember { mutableStateOf(false) }
    // Restoring straight into the Updates Center must not demand a
    // password either; management rights follow the configured access.
    var appCenterAdmin by remember {
        mutableStateOf(
            isAdminSessionUnlocked ||
                passwordManager.appCenterAccess == AppCenterAccess.OPEN,
        )
    }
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
    // True only for the current visit to the password settings, after the
    // entry gate below verified the master password. Reset on leaving, so
    // the next entry asks again.
    var passwordsEntryVerified by remember { mutableStateOf(false) }
    fun openPasswords(returnScreen: String) {
        val entryBlocked = preferences.getBoolean("password_change", false)
        if (entryBlocked && passwordManager.hasMasterPassword) {
            // Fresh verification on every entry, even inside an unlocked
            // admin session: that is the whole point of the block.
            pendingPasswordAction = {
                passwordsReturnScreen = returnScreen
                passwordsEntryVerified = true
                screen = "passwords"
            }
        } else {
            // No master password = nothing to verify against, so the block
            // never traps anyone outside; entry follows the normal rules.
            passwordsEntryVerified = false
            if (returnScreen == "home") {
                openSettings { passwordsReturnScreen = "home"; screen = "passwords" }
            } else {
                passwordsReturnScreen = returnScreen
                screen = "passwords"
            }
        }
    }
    // Back from a category sub-screen (DNS/VPN, remote, app lock, ...).
    // Returning to "category" with no selected category renders a blank
    // screen that looks stuck, so fall back to where the category was
    // opened from instead.
    fun backToCategory() {
        screen = if (selectedCategory != null) "category"
            else categoryReturnScreen.takeIf { it != "category" } ?: "home"
    }
    fun openAppCenter() {
        // Entering Manul and reaching updates never asks for a password.
        // In UPDATES_ONLY (including a legacy LOCKED value, which
        // PasswordManager now reads as UPDATES_ONLY) the center opens
        // immediately and only its management parts stay protected
        // behind the in-screen master-password unlock.
        when (passwordManager.appCenterAccess) {
            AppCenterAccess.OPEN -> { appCenterAdmin = true; screen = "app_center" }
            AppCenterAccess.UPDATES_ONLY, AppCenterAccess.LOCKED -> {
                appCenterAdmin = isAdminSessionUnlocked
                screen = "app_center"
            }
        }
    }
    // Screens that must open without a password: app entry/home, first
    // setup, and updates. Every other screen is settings/management and
    // keeps the master-password gate when settings are locked.
    fun isPasswordFreeScreen(value: String): Boolean =
        value == "home" || value == "wizard" || value == "app_center"
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (kioskSettingsOnly) {
                // Kiosk-PIN session: stay inside kiosk settings across
                // stop/start; never fall back to home/main settings and
                // never demand the master password for this screen.
                if (event == Lifecycle.Event.ON_START || event == Lifecycle.Event.ON_STOP) {
                    screen = "stage_nine"
                    showInfo = false
                    pendingPasswordAction = null
                    isAdminSessionUnlocked = false
                    protectionListUnlocked = false
                }
            } else if (event == Lifecycle.Event.ON_START) {
                if (relockPending && passwordManager.settingsLocked && !isAdminSessionUnlocked &&
                    !isPasswordFreeScreen(screen)
                ) {
                    // Same screen as before leaving, behind a fresh gate.
                    requireMaster {
                        relockPending = false
                        if (openStageNine) screen = "stage_nine"
                    }
                } else {
                    relockPending = false
                    if (openStageNine && passwordManager.settingsLocked && !isAdminSessionUnlocked) {
                        requireMaster { screen = "stage_nine" }
                    }
                }
            } else if (event == Lifecycle.Event.ON_STOP) {
                isAdminSessionUnlocked = false
                protectionListUnlocked = false
                pendingPasswordAction = null
                // Keep the current screen for the return trip (unless the
                // app is closed or auto-close removes the task); only the
                // admin session ends. ON_START re-gates protected settings
                // screens only — home and updates return password-free.
                relockPending = passwordManager.settingsLocked && !isPasswordFreeScreen(screen)
                if (relockPending) showInfo = false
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
    // Switch direction follows the desired state (the preference / manual
    // source this app owns); protectionStates is the real, verified active
    // state. Keeping them separate means a guard whose Device Owner or
    // Accessibility service disappeared still shows its switch on, with a
    // separate "not actually active" warning, and can always be turned off.
    var protectionStates by remember { mutableStateOf(emptyMap<String, Boolean>()) }
    var protectionDesiredStates by remember { mutableStateOf(emptyMap<String, Boolean>()) }
    var protectionsLoading by remember { mutableStateOf(true) }
    var protectionsRevision by remember { mutableStateOf(0) }
    LaunchedEffect(context, devicePolicyManager, preferences) {
        val revisionAtStart = protectionsRevision
        try {
            val initialActive = withContext(Dispatchers.IO) {
                devicePolicyProtections.associate {
                    it.id to protectionIsActive(context, devicePolicyManager, it)
                } + stageFiveGuardRules.associate {
                    it.preferenceKey to stageFiveProtectionIsActive(context, preferences, it)
                }
            }
            val initialDesired = withContext(Dispatchers.IO) {
                devicePolicyProtections.associate {
                    it.id to protectionDesiredState(context, preferences, it)
                } + stageFiveGuardRules.associate {
                    it.preferenceKey to if (it.id == "reset_options") {
                        // Same switch as factory_reset, never a second state.
                        protectionDesiredState(
                            context, preferences,
                            systemProtections.first { protection ->
                                protection.id == FactoryResetBlockSync.PROTECTION_KEY
                            },
                        )
                    } else {
                        preferences.getBoolean(it.preferenceKey, it.defaultEnabled)
                    }
                }
            }
            // A toggle/resume refresh that ran meanwhile is newer; do not
            // overwrite it with this initial snapshot.
            if (protectionsRevision == revisionAtStart) {
                protectionStates = initialActive
                protectionDesiredStates = initialDesired
            }
        } finally {
            protectionsLoading = false
        }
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
        protectionsRevision++
        // Deleting the last keyword leaves the keyword guard with nothing
        // to enforce: turn its switch off honestly instead of reporting a
        // guard that cannot run. (Losing Accessibility/Owner is different:
        // the switch stays on with a separate inactive warning.)
        val keywordRule = stageFiveGuardRules.firstOrNull { it.id == "on_screen_keyword" }
        if (keywordRule != null &&
            preferences.getBoolean(keywordRule.preferenceKey, keywordRule.defaultEnabled) &&
            preferences.getStringSet("guard_keywords", emptySet()).orEmpty()
                .none { it.isNotBlank() }
        ) {
            val cleared = runCatching {
                preferences.edit().putBoolean(keywordRule.preferenceKey, false)
                    .commitChecked("Could not turn off the keyword guard.")
            }.isSuccess
            if (cleared) {
                categoryProtectionError = if (hebrew) {
                    "חסימת מילות המפתח כובתה כי לא נשארה אף מילת מפתח."
                } else {
                    "The keyword guard was turned off because no keywords remain."
                }
            }
        }
        // Factory-reset block and its Accessibility guard are one
        // switch. Outside a launcher profile, align any legacy
        // divergent keys before reading desired state; inside one, the
        // profile overrides govern and regular keys must not be
        // overwritten from the swapped guard value.
        if (!ManulHomeLauncher.isActive(preferences)) {
            FactoryResetBlockSync.reconcileLegacyKeys(context, preferences)
        }
        val factoryDesired = protectionDesiredState(
            context, preferences,
            systemProtections.first { it.id == FactoryResetBlockSync.PROTECTION_KEY },
        )
        protectionDesiredStates = devicePolicyProtections.associate {
            it.id to protectionDesiredState(context, preferences, it)
        } + stageFiveGuardRules.associate {
            it.preferenceKey to if (it.id == "reset_options") {
                factoryDesired
            } else {
                preferences.getBoolean(it.preferenceKey, it.defaultEnabled)
            }
        }
        protectionStates = devicePolicyProtections.associate {
            it.id to runCatching {
                protectionIsActive(context, devicePolicyManager, it)
            }.onFailure { error ->
                app.recordLog("ERROR", "בדיקת הגנה ${it.titleHe} נכשלה: ${error.message}")
            }.getOrDefault(false)
        } + stageFiveGuardRules.associate {
            it.preferenceKey to runCatching {
                stageFiveProtectionIsActive(context, preferences, it)
            }.getOrDefault(false)
        }
        protectionsLoading = false
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        // Only our own wifi_lock desire re-disables Wi-Fi; a restriction
        // held by another source is reported, not fought.
        if (protectionDesiredStates["wifi_lock"] == true &&
            runCatching { wifi.wifiState }.getOrDefault(WifiManager.WIFI_STATE_UNKNOWN) ==
            WifiManager.WIFI_STATE_ENABLED
        ) {
            if (!runCatching { wifi.setWifiEnabled(false) }.getOrDefault(false)) {
                categoryProtectionError = strings.wifiDisableFailed
                app.recordLog("ERROR", "Android לא אפשר לכבות את ה-Wi-Fi לאחר הפעלת הנעילה.")
            }
        }
    }

    fun applyStageFiveGuard(rule: StageFiveGuardRule, enabled: Boolean): Boolean {
        // Turning a guard OFF is always allowed: it never requires Device
        // Owner, Accessibility or a keyword. Only turning one ON checks
        // its prerequisites. The preference is the switch direction; the
        // real active state is recomputed separately in refreshProtections.
        // Inside a launcher mode the guard changes only the launcher
        // profile; the regular guard is restored on exit.
        if (rule.id != "settings_owner_hidden" &&
            ManulHomeLauncher.isActive(preferences)
        ) {
            if (enabled) {
                val requiredService = when (rule.id) {
                    "status_bar" -> null
                    // Factory-reset block is one switch: Device Owner
                    // enforcement alone is enough, Accessibility is
                    // only required when there is no Device Owner.
                    "reset_options" ->
                        if (devicePolicyManager.isDeviceOwnerApp(context.packageName)) {
                            null
                        } else {
                            SettingsAndShadeAccessibilityService::class.java
                        }
                    "on_screen_keyword" -> MediaAndKeywordAccessibilityService::class.java
                    else -> SettingsAndShadeAccessibilityService::class.java
                }
                if (requiredService != null &&
                    !isManulAccessibilityServiceEnabled(context, requiredService)
                ) {
                    categoryProtectionError = if (hebrew) {
                        "יש להפעיל את שירות הנגישות המתאים לפני הפעלת החסימה."
                    } else {
                        "Enable the corresponding Accessibility service before using this guard."
                    }
                    return false
                }
                if (rule.id == "on_screen_keyword" &&
                    preferences.getStringSet("guard_keywords", emptySet()).orEmpty()
                        .none { it.isNotBlank() }
                ) {
                    categoryProtectionError = if (hebrew) {
                        "יש לשמור מילת מפתח לפני הפעלת החסימה."
                    } else {
                        "Save at least one keyword before enabling this guard."
                    }
                    return false
                }
                if (rule.id == "status_bar" &&
                    !devicePolicyManager.isDeviceOwnerApp(context.packageName)
                ) {
                    categoryProtectionError = strings.deviceOwnerRequired
                    return false
                }
            }
            return try {
                if (rule.id == "reset_options") {
                    // Same switch as factory_reset: both launcher
                    // overrides move together.
                    LauncherSettingsProfile.saveFactoryResetOverride(preferences, enabled)
                } else {
                    LauncherSettingsProfile.saveOverride(
                        preferences, rule.preferenceKey, enabled,
                        preferences.getBoolean(rule.preferenceKey, rule.defaultEnabled),
                    )
                }
                LauncherSettingsProfile.applyForMode(context, preferences, true)
                refreshProtections()
                categoryProtectionError = if (hebrew) {
                    "השינוי נשמר להגדרות הלאונצ'ר בלבד; ההגדרה הרגילה לא השתנתה ותחזור ביציאה."
                } else {
                    "Saved to the launcher settings only; the regular setting is unchanged and returns on exit."
                }
                true
            } catch (error: RuntimeException) {
                categoryProtectionError = error.localizedMessage ?: strings.protectionApplyFailed
                refreshProtections()
                false
            }
        }
        var warning: String? = null
        val previousFactoryDesired = FactoryResetBlockSync.desired(context, preferences)
        val previousFactoryManual = preferences.getStringSet(
            SettingRestrictionSource.MANUAL.preferenceKey, emptySet(),
        ).orEmpty().toSet()
        val previousFactoryRemote = FactoryResetBlockSync.RESTRICTION in preferences
            .getStringSet(
                SettingRestrictionSource.REMOTE_PROTECTION.preferenceKey, emptySet(),
            ).orEmpty()
        fun rollbackFactoryReset() {
            if (rule.id != "reset_options") return
            runCatching {
                SettingPolicyEnforcementManager.setSourceRestrictions(
                    context, SettingRestrictionSource.MANUAL, previousFactoryManual,
                )
            }
            if (previousFactoryRemote) {
                runCatching {
                    val remote = preferences.getStringSet(
                        SettingRestrictionSource.REMOTE_PROTECTION.preferenceKey,
                        emptySet(),
                    ).orEmpty().toMutableSet()
                    remote += FactoryResetBlockSync.RESTRICTION
                    SettingPolicyEnforcementManager.setSourceRestrictions(
                        context, SettingRestrictionSource.REMOTE_PROTECTION, remote,
                    )
                }
            }
            runCatching {
                FactoryResetBlockSync.saveDesired(preferences, previousFactoryDesired)
            }
        }
        fun rollbackStatusBar(failedRule: StageFiveGuardRule) {
            if (failedRule.id == "status_bar" &&
                devicePolicyManager.isDeviceOwnerApp(context.packageName)
            ) {
                runCatching {
                    devicePolicyManager.setStatusBarDisabled(
                        adminComponent,
                        preferences.getBoolean(failedRule.preferenceKey, false) ||
                            preferences.getBoolean(OWNER_HIDE_SETTINGS, false),
                    )
                }
            }
        }
        try {
            if (enabled) {
                // Each rule depends on its own service: the keyword guard
                // runs in the Media/keyword service, the Settings guards in
                // the Settings/shade service, status-bar/owner-hidden in
                // Device Owner policy (no Accessibility at all).
                val requiredService = when (rule.id) {
                    "status_bar", "settings_owner_hidden", "reset_options" -> null
                    "on_screen_keyword" -> MediaAndKeywordAccessibilityService::class.java
                    else -> SettingsAndShadeAccessibilityService::class.java
                }
                if (requiredService != null &&
                    !isManulAccessibilityServiceEnabled(context, requiredService)
                ) {
                    categoryProtectionError = if (hebrew) {
                        "יש להפעיל את שירות הנגישות המתאים לפני הפעלת החסימה."
                    } else {
                        "Enable the corresponding Accessibility service before using this guard."
                    }
                    return false
                }
                if (rule.id == "on_screen_keyword" &&
                    preferences.getStringSet("guard_keywords", emptySet()).orEmpty()
                        .none { it.isNotBlank() }
                ) {
                    categoryProtectionError = if (hebrew) {
                        "יש לשמור מילת מפתח לפני הפעלת החסימה."
                    } else {
                        "Save at least one keyword before enabling this guard."
                    }
                    return false
                }
                if (rule.id == "reset_options" &&
                    !devicePolicyManager.isDeviceOwnerApp(context.packageName) &&
                    !FactoryResetBlockSync.accessibilityActive(context)
                ) {
                    categoryProtectionError = if (hebrew) {
                        "להפעלת חסימת האיפוס נדרש בעל מכשיר או שירות הנגישות של ההגדרות."
                    } else {
                        "Blocking factory reset requires Device Owner or the Settings Accessibility service."
                    }
                    return false
                }
                if (rule.id == "settings_owner_hidden") {
                    // Honestly unavailable: hiding Android Settings would
                    // remove the recovery path. Turning it off (legacy
                    // state) below is always allowed.
                    categoryProtectionError = if (hebrew) {
                        "הסתרת הגדרות Android אינה זמינה כדי לשמור על אפשרות שחזור וגישה להגדרות המכשיר."
                    } else {
                        "Hiding Android Settings is disabled to preserve device recovery and access."
                    }
                    return false
                }
                if (rule.id == "status_bar" &&
                    !devicePolicyManager.isDeviceOwnerApp(context.packageName)
                ) {
                    categoryProtectionError = strings.deviceOwnerRequired
                    return false
                }
            }
            when (rule.id) {
                "reset_options" -> {
                    // One switch, two layers: this Accessibility guard
                    // and the Device Owner factory-reset restriction.
                    // Toggling here toggles both; whichever layer is
                    // available enforces, and turning off clears both.
                    val isOwner =
                        devicePolicyManager.isDeviceOwnerApp(context.packageName)
                    val accessibility = FactoryResetBlockSync.accessibilityActive(context)
                    if (enabled) {
                        setRestriction(
                            context, devicePolicyManager, adminComponent,
                            FactoryResetBlockSync.RESTRICTION, true,
                        )
                        if (isOwner) {
                            check(
                                SettingPolicyEnforcementManager
                                    .isManualRestrictionEnabled(
                                        context, FactoryResetBlockSync.RESTRICTION,
                                    ),
                            ) { strings.protectionApplyFailed }
                        }
                        warning = when {
                            !isOwner && hebrew ->
                                "החסימה פעילה דרך הנגישות בלבד; בלי בעל מכשיר אין הגבלת מערכת."
                            !isOwner ->
                                "Blocking is active through Accessibility only; without Device Owner there is no system restriction."
                            !accessibility && hebrew ->
                                "החסימה פעילה דרך בעל המכשיר; שירות הנגישות כבוי."
                            !accessibility ->
                                "Blocking is active through Device Owner; the Accessibility service is off."
                            else -> null
                        }
                    } else {
                        runCatching {
                            SettingPolicyEnforcementManager
                                .clearRestrictionFromAllManulSources(
                                    context, FactoryResetBlockSync.RESTRICTION,
                                )
                        }
                        val stillEnforced = runCatching {
                            (context.getSystemService(Context.USER_SERVICE) as UserManager)
                                .hasUserRestriction(FactoryResetBlockSync.RESTRICTION)
                        }.getOrDefault(false)
                        if (stillEnforced) {
                            warning = if (hebrew) {
                                "המתג כובה בשני המקומות, אך ההגבלה עדיין פעילה ממקור חיצוני."
                            } else {
                                "The switch is off in both places, but the restriction is still active from an external source."
                            }
                        }
                    }
                }
                "settings_owner_hidden" -> {
                    // Off only (enabling returned above). Restore access
                    // when we still can; without Device Owner the desired
                    // state is still cleared and the remainder is a warning,
                    // never a reason to block turning it off.
                    if (devicePolicyManager.isDeviceOwnerApp(context.packageName)) {
                        setManulApplicationHidden(
                            context,
                            "com.android.settings",
                            hidden = false,
                            label = "Settings",
                            source = HiddenAppSources.MANUAL,
                        )
                        check(
                            devicePolicyManager.setStatusBarDisabled(
                                adminComponent,
                                statusBarDisabled(preferences, OWNER_HIDE_SETTINGS, false),
                            ),
                        ) { "Android rejected restoring the status bar state." }
                    } else {
                        warning = if (hebrew) {
                            "המתג כובה. בלי בעל מכשיר אי אפשר לוודא שהגדרות Android ושורת המצב שוחזרו; בדקו במכשיר."
                        } else {
                            "The switch is off. Without Device Owner, restored Settings/status-bar access cannot be verified; check the device."
                        }
                    }
                }
                "status_bar" -> {
                    if (devicePolicyManager.isDeviceOwnerApp(context.packageName)) {
                        // Regular guard only: the launcher status-bar
                        // switch must not keep the shade disabled in
                        // regular use (separate launcher profile).
                        check(
                            devicePolicyManager.setStatusBarDisabled(
                                adminComponent,
                                enabled || preferences.getBoolean(OWNER_HIDE_SETTINGS, false),
                            ),
                        ) {
                            if (hebrew) "Android לא אישר את שינוי שורת המצב."
                            else "Android rejected the status bar change."
                        }
                    } else if (!enabled) {
                        warning = if (hebrew) {
                            "המתג כובה. בלי בעל מכשיר אי אפשר לוודא ששורת המצב שוחזרה; בדקו במכשיר."
                        } else {
                            "The switch is off. Without Device Owner, status-bar restoration cannot be verified; check the device."
                        }
                    }
                }
            }
            if (rule.id == "reset_options") {
                FactoryResetBlockSync.saveDesired(preferences, enabled)
            } else {
                preferences.edit().putBoolean(rule.preferenceKey, enabled)
                    .commitChecked("Could not save the guard state.")
            }
            categoryProtectionError = warning
            return true
        } catch (error: SecurityException) {
            rollbackFactoryReset()
            rollbackStatusBar(rule)
            categoryProtectionError = error.localizedMessage ?: strings.protectionApplyFailed
            app.recordLog("ERROR", "שינוי הגנת נגישות ${rule.titleHe} נכשל: ${error.message}")
            return false
        } catch (error: IllegalStateException) {
            rollbackFactoryReset()
            rollbackStatusBar(rule)
            categoryProtectionError = error.localizedMessage ?: strings.protectionApplyFailed
            app.recordLog("ERROR", "שינוי הגנת נגישות ${rule.titleHe} נכשל: ${error.message}")
            return false
        } finally {
            refreshProtections()
        }
    }


    fun applyProtection(protection: Protection, enabled: Boolean): Boolean {
        // Turning a protection OFF is always allowed: it never requires
        // Device Owner, Accessibility, write-settings, overlay or a role.
        // Only turning one ON checks prerequisites. The preference/manual
        // source is the switch direction (desired state); the real active
        // state is verified separately, and a mismatch is a warning about
        // inactivity or another source, not a reason to trap the switch.
        // Inside a launcher mode, a profiled protection changes only
        // the launcher profile; the regular setting stays as it was
        // and is restored on exit (LauncherSettingsProfile).
        if (LauncherSettingsProfile.isProfiled(protection) &&
            ManulHomeLauncher.isActive(preferences)
        ) {
            if (enabled && protection.id == FactoryResetBlockSync.PROTECTION_KEY &&
                !devicePolicyManager.isDeviceOwnerApp(context.packageName) &&
                !FactoryResetBlockSync.accessibilityActive(context)
            ) {
                categoryProtectionError = if (hebrew) {
                    "להפעלת חסימת האיפוס נדרש בעל מכשיר או שירות הנגישות של ההגדרות."
                } else {
                    "Blocking factory reset requires Device Owner or the Settings Accessibility service."
                }
                return false
            }
            return try {
                if (protection.id == FactoryResetBlockSync.PROTECTION_KEY) {
                    // Same switch as the Accessibility guard: both
                    // launcher overrides move together.
                    LauncherSettingsProfile.saveFactoryResetOverride(preferences, enabled)
                } else {
                    val regularValue = protectionDesiredState(
                        context, preferences, protection, ignoreLauncherProfile = true,
                    )
                    LauncherSettingsProfile.saveOverride(
                        preferences, protection.id, enabled, regularValue,
                    )
                }
                LauncherSettingsProfile.applyForMode(context, preferences, true)
                refreshProtections()
                categoryProtectionError = if (hebrew) {
                    "השינוי נשמר להגדרות הלאונצ'ר בלבד; ההגדרה הרגילה לא השתנתה ותחזור ביציאה."
                } else {
                    "Saved to the launcher settings only; the regular setting is unchanged and returns on exit."
                }
                true
            } catch (error: RuntimeException) {
                categoryProtectionError = error.localizedMessage ?: strings.protectionApplyFailed
                refreshProtections()
                false
            }
        }
        var warning: String? = null
        var navigateToFrp = false
        val wifi = context.applicationContext
            .getSystemService(Context.WIFI_SERVICE) as WifiManager
        val isDeviceOwner = devicePolicyManager.isDeviceOwnerApp(context.packageName)
        val previousDesired = protectionDesiredState(context, preferences, protection)
        val relevantKeys = listOf(
            protection.id, "mobile_data", "mobile_networks",
            "screen_capture", "third_party_capture", "watermark",
            "wifi_lock_restore_enabled", "wifi_ssid_snapshot_present",
            "wifi_ssid_snapshot_type", "wifi_ssid_snapshot_ssids",
            "mobile_data_restore_enabled", "camera_restore_disabled",
            "capture_restore_disabled", "auto_rotate_restore_value",
            "auto_time_restore_enabled", "auto_timezone_restore_enabled",
            "keyguard_restore_disabled", "lockscreen_notifications_restore_flags",
            "backup_restore_enabled", "frp_snapshot_present",
            "frp_snapshot_enabled", "frp_snapshot_accounts",
            "incoming_calls_restore_role_held", "microphone_restore_muted",
            FactoryResetBlockSync.GUARD_KEY,
        ).distinct()
        val previousPrefs: Map<String, Any?> = relevantKeys.associateWith { key ->
            if (preferences.contains(key)) preferences.all[key] else null
        }
        fun manualRestriction(restriction: String): Boolean = runCatching {
            SettingPolicyEnforcementManager.isManualRestrictionEnabled(context, restriction)
        }.getOrDefault(false)
        val previousManualGeneric = protection.restriction?.let(::manualRestriction) ?: false
        val previousFactoryRemote = FactoryResetBlockSync.RESTRICTION in preferences
            .getStringSet(
                SettingRestrictionSource.REMOTE_PROTECTION.preferenceKey, emptySet(),
            ).orEmpty()
        val previousFactoryManual = preferences.getStringSet(
            SettingRestrictionSource.MANUAL.preferenceKey, emptySet(),
        ).orEmpty().toSet()
        val previousManualWifi = manualRestriction(UserManager.DISALLOW_CONFIG_WIFI)
        val previousManualMobile = manualRestriction(UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS)
        val previousManualDateTime = manualRestriction(UserManager.DISALLOW_CONFIG_DATE_TIME)
        val previousManualBeam = manualRestriction(UserManager.DISALLOW_OUTGOING_BEAM)
        val previousManualNfcRadio = if (Build.VERSION.SDK_INT >= 35) {
            manualRestriction(UserManager.DISALLOW_NEAR_FIELD_COMMUNICATION_RADIO)
        } else {
            false
        }
        val previousWifiEnabled = wifi.isWifiEnabled
        val previousOwnCameraDisabled = runCatching {
            devicePolicyManager.getCameraDisabled(adminComponent)
        }.getOrDefault(false)
        val previousOwnCaptureDisabled = runCatching {
            devicePolicyManager.getScreenCaptureDisabled(adminComponent)
        }.getOrDefault(false)
        val previousRotation = Settings.System.getInt(
            context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1,
        )
        val previousAutoTime = Settings.Global.getInt(
            context.contentResolver, Settings.Global.AUTO_TIME, 1,
        ) == 1
        val previousAutoTimezone = Settings.Global.getInt(
            context.contentResolver, Settings.Global.AUTO_TIME_ZONE, 1,
        ) == 1
        val previousBackupEnabled = runCatching {
            devicePolicyManager.isBackupServiceEnabled(adminComponent)
        }.getOrDefault(true)
        val previousKeyguardFlags = runCatching {
            devicePolicyManager.getKeyguardDisabledFeatures(adminComponent)
        }.getOrDefault(0)
        val previousFrpPolicy = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && isDeviceOwner) {
            runCatching { devicePolicyManager.getFactoryResetProtectionPolicy(adminComponent) }
                .getOrNull()
        } else {
            null
        }
        val previousSsidPolicy = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { devicePolicyManager.wifiSsidPolicy }.getOrNull()
        } else {
            null
        }
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE)
            as android.media.AudioManager
        val previousMicrophoneMuted = audioManager.isMicrophoneMute

        fun restorePreviousPrefs(includeSnapshots: Boolean) {
            val snapshotKeys = relevantKeys.filter {
                it.contains("restore") || it.contains("snapshot")
            }.toSet()
            val editor = preferences.edit()
            previousPrefs.forEach { (key, value) ->
                if (!includeSnapshots && key in snapshotKeys) return@forEach
                when (value) {
                    null -> editor.remove(key)
                    is Boolean -> editor.putBoolean(key, value)
                    is Int -> editor.putInt(key, value)
                    is Long -> editor.putLong(key, value)
                    is Float -> editor.putFloat(key, value)
                    is String -> editor.putString(key, value)
                    is Set<*> -> editor.putStringSet(
                        key, value.filterIsInstance<String>().toSet(),
                    )
                    else -> editor.remove(key)
                }
            }
            runCatching {
                editor.commitChecked("Could not roll back the protection state.")
            }.onFailure {
                app.recordLog("ERROR", "שחזור מצב הגנה ${protection.titleHe} נכשל.")
            }
        }

        // Best-effort platform rollback to the exact pre-toggle state.
        // Snapshots are only discarded (by restorePreviousPrefs) when this
        // reports the platform really is back where it started.
        fun rollbackPlatform(): Boolean = runCatching {
            when (protection.id) {
                "wifi_lock" -> {
                    setRestriction(
                        context, devicePolicyManager, adminComponent,
                        UserManager.DISALLOW_CONFIG_WIFI, previousManualWifi,
                    )
                    check(manualRestriction(UserManager.DISALLOW_CONFIG_WIFI) == previousManualWifi)
                    if (previousWifiEnabled && !wifi.isWifiEnabled) {
                        check(wifi.setWifiEnabled(true))
                    } else if (!previousWifiEnabled && wifi.isWifiEnabled && previousManualWifi) {
                        check(wifi.setWifiEnabled(false))
                    }
                }
                "wifi_allowlist" -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        devicePolicyManager.setWifiSsidPolicy(previousSsidPolicy)
                        check(
                            devicePolicyManager.wifiSsidPolicy?.policyType ==
                                previousSsidPolicy?.policyType,
                        )
                    }
                }
                "mobile_data", "mobile_networks" -> {
                    setRestriction(
                        context, devicePolicyManager, adminComponent,
                        UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS, previousManualMobile,
                    )
                    check(
                        manualRestriction(UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS) ==
                            previousManualMobile,
                    )
                }
                "camera" -> if (isDeviceOwner) {
                    devicePolicyManager.setCameraDisabled(
                        adminComponent, previousOwnCameraDisabled,
                    )
                    check(
                        devicePolicyManager.getCameraDisabled(adminComponent) ==
                            previousOwnCameraDisabled,
                    )
                }
                "screen_capture", "third_party_capture" -> if (isDeviceOwner) {
                    devicePolicyManager.setScreenCaptureDisabled(
                        adminComponent, previousOwnCaptureDisabled,
                    )
                    check(
                        devicePolicyManager.getScreenCaptureDisabled(adminComponent) ==
                            previousOwnCaptureDisabled,
                    )
                }
                "nfc" -> {
                    setRestriction(
                        context, devicePolicyManager, adminComponent,
                        UserManager.DISALLOW_OUTGOING_BEAM, previousManualBeam,
                    )
                    check(manualRestriction(UserManager.DISALLOW_OUTGOING_BEAM) == previousManualBeam)
                    if (Build.VERSION.SDK_INT >= 35) {
                        setRestriction(
                            context, devicePolicyManager, adminComponent,
                            UserManager.DISALLOW_NEAR_FIELD_COMMUNICATION_RADIO,
                            previousManualNfcRadio,
                        )
                        check(
                            manualRestriction(
                                UserManager.DISALLOW_NEAR_FIELD_COMMUNICATION_RADIO,
                            ) == previousManualNfcRadio,
                        )
                    }
                }
                "auto_rotate" -> if (Settings.System.canWrite(context)) {
                    check(
                        Settings.System.putInt(
                            context.contentResolver,
                            Settings.System.ACCELEROMETER_ROTATION,
                            previousRotation,
                        ),
                    )
                    check(
                        Settings.System.getInt(
                            context.contentResolver,
                            Settings.System.ACCELEROMETER_ROTATION,
                            -1,
                        ) == previousRotation,
                    )
                }
                "auto_time" -> {
                    if (isDeviceOwner) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            devicePolicyManager.setAutoTimeEnabled(
                                adminComponent, previousAutoTime,
                            )
                        } else {
                            devicePolicyManager.setAutoTimeRequired(
                                adminComponent, previousDesired,
                            )
                        }
                    }
                    setRestriction(
                        context, devicePolicyManager, adminComponent,
                        UserManager.DISALLOW_CONFIG_DATE_TIME, previousManualDateTime,
                    )
                    check(
                        manualRestriction(UserManager.DISALLOW_CONFIG_DATE_TIME) ==
                            previousManualDateTime,
                    )
                }
                "auto_timezone" -> {
                    if (isDeviceOwner && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        devicePolicyManager.setAutoTimeZoneEnabled(
                            adminComponent, previousAutoTimezone,
                        )
                    }
                    setRestriction(
                        context, devicePolicyManager, adminComponent,
                        UserManager.DISALLOW_CONFIG_DATE_TIME, previousManualDateTime,
                    )
                    check(
                        manualRestriction(UserManager.DISALLOW_CONFIG_DATE_TIME) ==
                            previousManualDateTime,
                    )
                }
                "keyguard" -> if (isDeviceOwner) {
                    check(
                        devicePolicyManager.setKeyguardDisabled(
                            adminComponent, previousDesired,
                        ),
                    )
                }
                "lockscreen_notifications" -> if (isDeviceOwner) {
                    devicePolicyManager.setKeyguardDisabledFeatures(
                        adminComponent, previousKeyguardFlags,
                    )
                    check(
                        devicePolicyManager.getKeyguardDisabledFeatures(adminComponent) ==
                            previousKeyguardFlags,
                    )
                }
                "backup_service" -> if (isDeviceOwner) {
                    devicePolicyManager.setBackupServiceEnabled(
                        adminComponent, previousBackupEnabled,
                    )
                    check(
                        devicePolicyManager.isBackupServiceEnabled(adminComponent) ==
                            previousBackupEnabled,
                    )
                }
                "frp" -> if (isDeviceOwner &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                ) {
                    devicePolicyManager.setFactoryResetProtectionPolicy(
                        adminComponent, previousFrpPolicy,
                    )
                    check(
                        devicePolicyManager.getFactoryResetProtectionPolicy(adminComponent)
                            ?.isFactoryResetProtectionEnabled ==
                            previousFrpPolicy?.isFactoryResetProtectionEnabled,
                    )
                }
                "watermark" -> {
                    if (previousDesired) {
                        context.startForegroundService(
                            Intent(context, WatermarkOverlayService::class.java),
                        )
                    } else {
                        context.stopService(
                            Intent(context, WatermarkOverlayService::class.java),
                        )
                    }
                }
                "microphone" -> {
                    setRestriction(
                        context, devicePolicyManager, adminComponent,
                        UserManager.DISALLOW_UNMUTE_MICROPHONE, previousManualGeneric,
                    )
                    audioManager.isMicrophoneMute = previousMicrophoneMuted
                    check(
                        manualRestriction(UserManager.DISALLOW_UNMUTE_MICROPHONE) ==
                            previousManualGeneric,
                    )
                }
                "block_app_stop_settings" ->
                    AppStopBlock.setEnabled(context, preferences, previousDesired, hebrew)
                "factory_reset" -> {
                    SettingPolicyEnforcementManager.setSourceRestrictions(
                        context, SettingRestrictionSource.MANUAL, previousFactoryManual,
                    )
                    if (previousFactoryRemote) {
                        val remote = preferences.getStringSet(
                            SettingRestrictionSource.REMOTE_PROTECTION.preferenceKey,
                            emptySet(),
                        ).orEmpty().toMutableSet()
                        remote += FactoryResetBlockSync.RESTRICTION
                        SettingPolicyEnforcementManager.setSourceRestrictions(
                            context, SettingRestrictionSource.REMOTE_PROTECTION, remote,
                        )
                    }
                }
                "incoming_calls", "disable_archive", "force_stop_clear", "open_app",
                "password_change" -> Unit
                else -> {
                    if (protection in stageSevenProtections) {
                        Unit
                    } else {
                        val restriction = protection.restriction
                            ?: throw IllegalArgumentException(strings.protectionNotSupported)
                        setRestriction(
                            context, devicePolicyManager, adminComponent,
                            restriction, previousManualGeneric,
                        )
                        check(manualRestriction(restriction) == previousManualGeneric)
                    }
                }
            }
            true
        }.getOrDefault(false)

        try {
            if (enabled && !protection.available) {
                throw IllegalStateException(
                    if (hebrew) {
                        "אפשרות זו אינה זמינה ב-Android; לא הופעלה חסימה מדומה."
                    } else {
                        "This option is not available on Android; no fake block was enabled."
                    },
                )
            }
            if (protection in stageSevenProtections) {
                val whatsappRule = protection.id == ParentalControlPreferences.WHATSAPP_CHANNELS ||
                    protection.id == ParentalControlPreferences.WHATSAPP_STATUS
                val requiredService = if (whatsappRule) {
                    WhatsAppGuardAccessibilityService::class.java
                } else {
                    MediaAndKeywordAccessibilityService::class.java
                }
                if (enabled &&
                    !isManulAccessibilityServiceEnabled(context, requiredService)
                ) {
                    throw IllegalStateException(
                        if (hebrew) {
                            "יש להפעיל את שירות הנגישות המתאים לפני הפעלת החסימה."
                        } else {
                            "Enable the corresponding Accessibility service before using this guard."
                        },
                    )
                }
                preferences.edit().putBoolean(protection.id, enabled)
                    .commitChecked("Could not save the guard state.")
            } else {
                val preferenceOnly = protection.id in setOf(
                    "watermark", "incoming_calls", "auto_rotate",
                    "disable_archive", "force_stop_clear", "open_app",
                    "block_app_stop_settings", "password_change",
                )
                if (enabled && !preferenceOnly && !isDeviceOwner &&
                    protection.id != FactoryResetBlockSync.PROTECTION_KEY
                ) {
                    throw SecurityException(strings.deviceOwnerRequired)
                }
                when (protection.id) {
                    "factory_reset" -> {
                        // One switch, two layers: this Device Owner
                        // restriction and the Accessibility reset guard.
                        // Toggling here toggles both; whichever layer is
                        // available enforces, turning off clears both.
                        val accessibility =
                            FactoryResetBlockSync.accessibilityActive(context)
                        if (enabled) {
                            if (!isDeviceOwner && !accessibility) {
                                throw IllegalStateException(
                                    if (hebrew) {
                                        "להפעלת חסימת האיפוס נדרש בעל מכשיר או שירות הנגישות של ההגדרות."
                                    } else {
                                        "Blocking factory reset requires Device Owner or the Settings Accessibility service."
                                    },
                                )
                            }
                            setRestriction(
                                context, devicePolicyManager, adminComponent,
                                FactoryResetBlockSync.RESTRICTION, true,
                            )
                            if (isDeviceOwner) {
                                check(
                                    manualRestriction(FactoryResetBlockSync.RESTRICTION),
                                ) { strings.protectionApplyFailed }
                            }
                            warning = when {
                                !isDeviceOwner && hebrew ->
                                    "החסימה פעילה דרך הנגישות בלבד; בלי בעל מכשיר אין הגבלת מערכת."
                                !isDeviceOwner ->
                                    "Blocking is active through Accessibility only; without Device Owner there is no system restriction."
                                !accessibility && hebrew ->
                                    "החסימה פעילה דרך בעל המכשיר; שירות הנגישות כבוי."
                                !accessibility ->
                                    "Blocking is active through Device Owner; the Accessibility service is off."
                                else -> null
                            }
                        } else {
                            runCatching {
                                SettingPolicyEnforcementManager
                                    .clearRestrictionFromAllManulSources(
                                        context, FactoryResetBlockSync.RESTRICTION,
                                    )
                            }
                        }
                        FactoryResetBlockSync.saveDesired(preferences, enabled)
                    }
                    "wifi_lock" -> {
                        val restoreWifiKey = "wifi_lock_restore_enabled"
                        if (enabled) {
                            if (!preferences.contains(restoreWifiKey)) {
                                preferences.edit()
                                    .putBoolean(restoreWifiKey, wifi.isWifiEnabled)
                                    .commitChecked("Could not remember the original Wi-Fi state.")
                            }
                            setRestriction(
                                context, devicePolicyManager, adminComponent,
                                UserManager.DISALLOW_CONFIG_WIFI, true,
                            )
                            check(manualRestriction(UserManager.DISALLOW_CONFIG_WIFI)) {
                                strings.protectionApplyFailed
                            }
                            if (wifi.isWifiEnabled && !wifi.setWifiEnabled(false)) {
                                throw IllegalStateException(strings.wifiDisableFailed)
                            }
                            preferences.edit().putBoolean("wifi_lock", true)
                                .commitChecked("Could not save the Wi-Fi lock state.")
                        } else {
                            runCatching {
                                setRestriction(
                                    context, devicePolicyManager, adminComponent,
                                    UserManager.DISALLOW_CONFIG_WIFI, false,
                                )
                            }
                            val shouldRestoreWifi =
                                preferences.getBoolean(restoreWifiKey, false)
                            val anotherPolicyStillLocksWifiSettings = isDeviceOwner &&
                                devicePolicyManager.getUserRestrictions(adminComponent)
                                    .getBoolean(UserManager.DISALLOW_CONFIG_WIFI, false)
                            var restored = true
                            if (shouldRestoreWifi && !anotherPolicyStillLocksWifiSettings &&
                                !wifi.isWifiEnabled && !wifi.setWifiEnabled(true)
                            ) {
                                restored = false
                                warning = if (hebrew) {
                                    "המתג כובה, אך Android לא אפשר להדליק מחדש את ה-Wi-Fi. מצב השחזור נשמר לניסיון נוסף."
                                } else {
                                    "The switch is off, but Android would not turn Wi-Fi back on. The restore snapshot was kept for another attempt."
                                }
                            }
                            if (anotherPolicyStillLocksWifiSettings) {
                                warning = if (hebrew) {
                                    "המתג של מנעול כובה; מדיניות אחרת עדיין נועלת את הגדרות ה-Wi-Fi."
                                } else {
                                    "Manul's switch is off; another policy still locks Wi-Fi settings."
                                }
                            }
                            val editor = preferences.edit().putBoolean("wifi_lock", false)
                            // The snapshot is deleted only after Wi-Fi was
                            // actually restored (or needed no restore).
                            if (restored) editor.remove(restoreWifiKey)
                            editor.commitChecked("Could not save the Wi-Fi lock state.")
                        }
                    }
                    "wifi_allowlist" -> {
                        if (enabled) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                if (allowedSsids.isEmpty()) {
                                    throw IllegalStateException(
                                        if (hebrew) {
                                            "יש להוסיף לפחות רשת Wi-Fi מותרת אחת לפני הפעלה."
                                        } else {
                                            "Add at least one allowed Wi-Fi network before enabling."
                                        },
                                    )
                                }
                                if (!preferences.contains("wifi_ssid_snapshot_present")) {
                                    val snapshotSsids = previousSsidPolicy?.ssids.orEmpty()
                                        .mapTo(mutableSetOf()) { ssid ->
                                            android.util.Base64.encodeToString(
                                                ssid.bytes, android.util.Base64.NO_WRAP,
                                            )
                                        }
                                    preferences.edit()
                                        .putBoolean("wifi_ssid_snapshot_present", true)
                                        .putInt(
                                            "wifi_ssid_snapshot_type",
                                            previousSsidPolicy?.policyType ?: 0,
                                        )
                                        .putStringSet("wifi_ssid_snapshot_ssids", snapshotSsids)
                                        .commitChecked("Could not snapshot the Wi-Fi SSID policy.")
                                }
                                devicePolicyManager.setWifiSsidPolicy(
                                    WifiSsidPolicy(
                                        WifiSsidPolicy.WIFI_SSID_POLICY_TYPE_ALLOWLIST,
                                        allowedSsids.mapTo(mutableSetOf()) {
                                            android.net.wifi.WifiSsid.fromBytes(
                                                it.toByteArray(Charsets.UTF_8),
                                            )
                                        },
                                    ),
                                )
                                val applied = devicePolicyManager.wifiSsidPolicy
                                check(
                                    applied?.policyType ==
                                        WifiSsidPolicy.WIFI_SSID_POLICY_TYPE_ALLOWLIST &&
                                        applied.ssids.map {
                                            String(it.bytes, Charsets.UTF_8)
                                        }.toSet() == allowedSsids,
                                ) { strings.protectionApplyFailed }
                                preferences.edit().putBoolean("wifi_allowlist", true)
                                    .commitChecked("Could not save the Wi-Fi allowlist state.")
                            } else {
                                throw UnsupportedOperationException(
                                    strings.wifiAllowlistUnsupported,
                                )
                            }
                        } else if (isDeviceOwner &&
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                        ) {
                            val hadSnapshot =
                                preferences.getBoolean("wifi_ssid_snapshot_present", false)
                            val snapshotType =
                                preferences.getInt("wifi_ssid_snapshot_type", 0)
                            val snapshotSsids = preferences
                                .getStringSet("wifi_ssid_snapshot_ssids", emptySet())
                                .orEmpty()
                                .mapTo(mutableSetOf()) { encoded ->
                                    android.net.wifi.WifiSsid.fromBytes(
                                        android.util.Base64.decode(
                                            encoded, android.util.Base64.NO_WRAP,
                                        ),
                                    )
                                }
                            devicePolicyManager.setWifiSsidPolicy(
                                if (hadSnapshot && snapshotType != 0 &&
                                    snapshotSsids.isNotEmpty()
                                ) {
                                    WifiSsidPolicy(snapshotType, snapshotSsids)
                                } else {
                                    null
                                },
                            )
                            val restoredPolicy = devicePolicyManager.wifiSsidPolicy
                            check(
                                if (hadSnapshot && snapshotType != 0 &&
                                    snapshotSsids.isNotEmpty()
                                ) {
                                    restoredPolicy?.policyType == snapshotType &&
                                        restoredPolicy.ssids == snapshotSsids
                                } else {
                                    restoredPolicy == null
                                },
                            ) { strings.protectionApplyFailed }
                            if (!hadSnapshot) {
                                warning = if (hebrew) {
                                    "מדיניות ה-SSID נוקתה; לא היה צילום מצב קודם לשחזור."
                                } else {
                                    "The SSID policy was cleared; no earlier snapshot existed to restore."
                                }
                            }
                            // Snapshot deleted only after the restore above
                            // was verified against Android's policy.
                            preferences.edit()
                                .putBoolean("wifi_allowlist", false)
                                .remove("wifi_ssid_snapshot_present")
                                .remove("wifi_ssid_snapshot_type")
                                .remove("wifi_ssid_snapshot_ssids")
                                .commitChecked("Could not save the Wi-Fi allowlist state.")
                        } else {
                            warning = if (hebrew) {
                                "המתג כובה; בלי בעל מכשיר אי אפשר לשחזר את מדיניות ה-SSID, וצילום המצב נשמר."
                            } else {
                                "The switch is off; without Device Owner the SSID policy cannot be restored, and the snapshot was kept."
                            }
                            preferences.edit().putBoolean("wifi_allowlist", false)
                                .commitChecked("Could not save the Wi-Fi allowlist state.")
                        }
                    }
                    "mobile_data" -> {
                        if (enabled &&
                            !isManulAccessibilityServiceEnabled(
                                context, SettingsAndShadeAccessibilityService::class.java,
                            )
                        ) {
                            throw IllegalStateException(
                                if (hebrew) {
                                    "יש להפעיל את שירות הנגישות של ההגדרות לפני הפעלת החסימה."
                                } else {
                                    "Enable the Settings Accessibility service before using this guard."
                                },
                            )
                        }
                        val mobileSettingsDesired =
                            preferences.getBoolean("mobile_networks", false)
                        val lockSettings = keepMobileNetworkSettingsLocked(
                            enabled, mobileSettingsDesired,
                        )
                        if (enabled) {
                            if (!preferences.contains("mobile_data_restore_enabled")) {
                                val telephony = context
                                    .getSystemService(Context.TELEPHONY_SERVICE)
                                    as? android.telephony.TelephonyManager
                                val original = runCatching { telephony?.isDataEnabled }
                                    .getOrNull()
                                if (original != null) {
                                    preferences.edit()
                                        .putBoolean("mobile_data_restore_enabled", original)
                                        .commitChecked(
                                            "Could not snapshot the mobile data state.",
                                        )
                                }
                            }
                            setRestriction(
                                context, devicePolicyManager, adminComponent,
                                UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS, lockSettings,
                            )
                            check(
                                manualRestriction(
                                    UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS,
                                ) == lockSettings,
                            ) { strings.protectionApplyFailed }
                            preferences.edit().putBoolean("mobile_data", true)
                                .commitChecked("Could not save the mobile data state.")
                            warning = when (requestMobileDataOff(context)) {
                                MobileDataAttempt.DISABLED -> if (hebrew) {
                                    "הנתונים כובו במנוי ברירת המחדל. ודאו גם שאר המנויים; הנגישות היא כמיטב יכולתה."
                                } else {
                                    "Data is off for the default subscription. Verify other subscriptions; Accessibility is best effort."
                                }
                                MobileDataAttempt.REQUESTED -> if (hebrew) {
                                    "נשלחה בקשת כיבוי, אך לא אומת מצב הנתונים. ודאו במכשיר."
                                } else {
                                    "The disable request was sent, but the data state could not be verified."
                                }
                                MobileDataAttempt.UNAVAILABLE -> if (hebrew) {
                                    "Android דחתה או אינה תומכת בכיבוי ישיר. הנגישות תנסה לכבות מתג מזוהה כשהוא מוצג; ודאו במכשיר."
                                } else {
                                    "Android denied or does not support direct control. Accessibility will try a visible, identified switch; verify on the device."
                                }
                            }
                        } else {
                            // Another source (mobile_networks) keeping the
                            // settings locked never blocks turning this off:
                            // only our own desired state is verified.
                            runCatching {
                                setRestriction(
                                    context, devicePolicyManager, adminComponent,
                                    UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS, lockSettings,
                                )
                            }
                            val hadSnapshot =
                                preferences.contains("mobile_data_restore_enabled")
                            val shouldRestore = preferences
                                .getBoolean("mobile_data_restore_enabled", false)
                            var restored = !hadSnapshot || !shouldRestore
                            if (shouldRestore) {
                                restored = requestMobileDataOn(context) ==
                                    MobileDataAttempt.DISABLED
                                warning = if (restored) {
                                    if (hebrew) "הנתונים הסלולריים הוחזרו למצב הקודם."
                                    else "Mobile data was restored to its previous state."
                                } else if (hebrew) {
                                    "המתג כובה; שחזור הנתונים לא אומת וצילום המצב נשמר. ודאו במכשיר."
                                } else {
                                    "The switch is off; mobile data restoration was not verified and the snapshot was kept. Verify on the device."
                                }
                            }
                            val editor = preferences.edit().putBoolean("mobile_data", false)
                            if (restored) editor.remove("mobile_data_restore_enabled")
                            editor.commitChecked("Could not save the mobile data state.")
                        }
                    }
                    "mobile_networks" -> {
                        val lockSettings = keepMobileNetworkSettingsLocked(
                            preferences.getBoolean("mobile_data", false), enabled,
                        )
                        if (enabled) {
                            setRestriction(
                                context, devicePolicyManager, adminComponent,
                                UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS, lockSettings,
                            )
                            check(
                                manualRestriction(
                                    UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS,
                                ) == lockSettings,
                            ) { strings.protectionApplyFailed }
                        } else {
                            // mobile_data may keep the settings locked; that
                            // other source does not block this switch off.
                            runCatching {
                                setRestriction(
                                    context, devicePolicyManager, adminComponent,
                                    UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS, lockSettings,
                                )
                            }
                        }
                        preferences.edit().putBoolean("mobile_networks", enabled)
                            .commitChecked("Could not save the mobile networks state.")
                    }
                    "camera" -> {
                        if (enabled) {
                            if (!preferences.contains("camera_restore_disabled")) {
                                preferences.edit()
                                    .putBoolean(
                                        "camera_restore_disabled",
                                        devicePolicyManager.getCameraDisabled(adminComponent),
                                    )
                                    .commitChecked("Could not snapshot the camera state.")
                            }
                            devicePolicyManager.setCameraDisabled(adminComponent, true)
                            check(devicePolicyManager.getCameraDisabled(adminComponent)) {
                                strings.protectionApplyFailed
                            }
                            preferences.edit().putBoolean("camera", true)
                                .commitChecked("Could not save the camera state.")
                        } else if (isDeviceOwner) {
                            val restoreDisabled = preferences
                                .getBoolean("camera_restore_disabled", false)
                            devicePolicyManager.setCameraDisabled(
                                adminComponent, restoreDisabled,
                            )
                            check(
                                devicePolicyManager.getCameraDisabled(adminComponent) ==
                                    restoreDisabled,
                            ) { strings.protectionApplyFailed }
                            // Own policy restored; a camera still disabled
                            // by another admin is reported separately below.
                            preferences.edit()
                                .putBoolean("camera", false)
                                .remove("camera_restore_disabled")
                                .commitChecked("Could not save the camera state.")
                        } else {
                            warning = if (hebrew) {
                                "המתג כובה; בלי בעל מכשיר אי אפשר לוודא שמדיניות המצלמה שוחזרה, וצילום המצב נשמר."
                            } else {
                                "The switch is off; without Device Owner camera-policy restoration cannot be verified, and the snapshot was kept."
                            }
                            preferences.edit().putBoolean("camera", false)
                                .commitChecked("Could not save the camera state.")
                        }
                    }
                    "screen_capture", "third_party_capture" -> {
                        val screenDesired = if (protection.id == "screen_capture") {
                            enabled
                        } else {
                            preferences.getBoolean("screen_capture", false)
                        }
                        val thirdPartyDesired = if (protection.id == "third_party_capture") {
                            enabled
                        } else {
                            preferences.getBoolean("third_party_capture", false)
                        }
                        val platformBlocked = screenDesired || thirdPartyDesired
                        if (enabled) {
                            if (!preferences.contains("capture_restore_disabled")) {
                                preferences.edit()
                                    .putBoolean(
                                        "capture_restore_disabled",
                                        devicePolicyManager
                                            .getScreenCaptureDisabled(adminComponent),
                                    )
                                    .commitChecked("Could not snapshot the capture state.")
                            }
                            devicePolicyManager.setScreenCaptureDisabled(
                                adminComponent, platformBlocked,
                            )
                            check(
                                devicePolicyManager.getScreenCaptureDisabled(adminComponent) ==
                                    platformBlocked,
                            ) { strings.protectionApplyFailed }
                            preferences.edit()
                                .putBoolean("screen_capture", screenDesired)
                                .putBoolean("third_party_capture", thirdPartyDesired)
                                .commitChecked("Could not save the capture state.")
                        } else if (isDeviceOwner) {
                            // The other capture source may keep the platform
                            // blocked; only when both are off is the
                            // snapshot restored and then deleted.
                            val target = if (platformBlocked) {
                                true
                            } else {
                                preferences.getBoolean("capture_restore_disabled", false)
                            }
                            devicePolicyManager.setScreenCaptureDisabled(adminComponent, target)
                            check(
                                devicePolicyManager.getScreenCaptureDisabled(adminComponent) ==
                                    target,
                            ) { strings.protectionApplyFailed }
                            val editor = preferences.edit()
                                .putBoolean("screen_capture", screenDesired)
                                .putBoolean("third_party_capture", thirdPartyDesired)
                            if (!platformBlocked) editor.remove("capture_restore_disabled")
                            editor.commitChecked("Could not save the capture state.")
                        } else {
                            warning = if (hebrew) {
                                "המתג כובה; בלי בעל מכשיר אי אפשר לוודא שמדיניות הלכידה שוחזרה, וצילום המצב נשמר."
                            } else {
                                "The switch is off; without Device Owner capture-policy restoration cannot be verified, and the snapshot was kept."
                            }
                            preferences.edit()
                                .putBoolean("screen_capture", screenDesired)
                                .putBoolean("third_party_capture", thirdPartyDesired)
                                .commitChecked("Could not save the capture state.")
                        }
                    }
                    "nfc" -> {
                        if (enabled && Build.VERSION.SDK_INT < 35 &&
                            !isManulAccessibilityServiceEnabled(
                                context, SettingsAndShadeAccessibilityService::class.java,
                            )
                        ) {
                            throw IllegalStateException(
                                if (hebrew) {
                                    "בגרסה זו נדרש שירות הנגישות של מנעול; הוא אינו מבטיח כיבוי NFC."
                                } else {
                                    "This version requires Manul's Accessibility service; it cannot guarantee the NFC radio is off."
                                },
                            )
                        }
                        if (enabled) {
                            setRestriction(
                                context, devicePolicyManager, adminComponent,
                                UserManager.DISALLOW_OUTGOING_BEAM, true,
                            )
                            check(manualRestriction(UserManager.DISALLOW_OUTGOING_BEAM)) {
                                strings.protectionApplyFailed
                            }
                            if (Build.VERSION.SDK_INT >= 35) {
                                setRestriction(
                                    context, devicePolicyManager, adminComponent,
                                    UserManager.DISALLOW_NEAR_FIELD_COMMUNICATION_RADIO, true,
                                )
                                check(
                                    manualRestriction(
                                        UserManager.DISALLOW_NEAR_FIELD_COMMUNICATION_RADIO,
                                    ),
                                ) { strings.protectionApplyFailed }
                            }
                        } else {
                            runCatching {
                                setRestriction(
                                    context, devicePolicyManager, adminComponent,
                                    UserManager.DISALLOW_OUTGOING_BEAM, false,
                                )
                            }
                            if (Build.VERSION.SDK_INT >= 35) {
                                runCatching {
                                    setRestriction(
                                        context, devicePolicyManager, adminComponent,
                                        UserManager.DISALLOW_NEAR_FIELD_COMMUNICATION_RADIO,
                                        false,
                                    )
                                }
                            }
                        }
                        preferences.edit().putBoolean("nfc", enabled)
                            .commitChecked("Could not save the NFC state.")
                    }
                    "auto_rotate" -> {
                        if (enabled) {
                            if (!Settings.System.canWrite(context)) {
                                val opened = startActivityChecked(
                                    context,
                                    Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
                                        .setData(Uri.parse("package:${context.packageName}")),
                                )
                                throw SecurityException(
                                    if (hebrew) {
                                        if (opened) {
                                            "אשרו שינוי הגדרות מערכת וחזרו להפעיל את המתג."
                                        } else {
                                            "Android דורשת אישור שינוי הגדרות מערכת, ולא ניתן לפתוח את מסך האישור."
                                        }
                                    } else if (opened) {
                                        "Allow modifying system settings, then enable the switch again."
                                    } else {
                                        "Android requires write-settings permission, and its settings screen could not be opened."
                                    },
                                )
                            }
                            check(AutoRotateBlock.enable(context, preferences)) {
                                if (hebrew) "Android לא אישר את חסימת הסיבוב האוטומטי."
                                else "Android rejected the auto-rotate block."
                            }
                            AutoRotateBlock.startObserving(context, preferences)
                        } else {
                            // Turning off never requires canWrite: the
                            // desired state is cleared, rotation is restored
                            // only when we may write, and the snapshot is
                            // kept until that restore is verified.
                            val result = AutoRotateBlock.disable(context, preferences)
                            if (!result.restored) {
                                warning = if (hebrew) {
                                    "המתג כובה, אך הסיבוב האוטומטי לא שוחזר בלי אישור שינוי הגדרות מערכת. צילום המצב נשמר."
                                } else {
                                    "The switch is off, but auto-rotate was not restored without write-settings permission. The snapshot was kept."
                                }
                            }
                            check(result.desiredCleared) {
                                "Could not save the auto-rotate state."
                            }
                        }
                    }
                    "auto_time" -> {
                        val otherDesired = preferences.getBoolean("auto_timezone", false)
                        if (enabled) {
                            if (!preferences.contains("auto_time_restore_enabled")) {
                                preferences.edit()
                                    .putBoolean("auto_time_restore_enabled", previousAutoTime)
                                    .commitChecked("Could not snapshot the auto-time state.")
                            }
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                devicePolicyManager.setAutoTimeEnabled(adminComponent, true)
                                check(
                                    Settings.Global.getInt(
                                        context.contentResolver,
                                        Settings.Global.AUTO_TIME, 0,
                                    ) == 1,
                                ) { strings.protectionApplyFailed }
                            } else {
                                devicePolicyManager.setAutoTimeRequired(adminComponent, true)
                            }
                            setRestriction(
                                context, devicePolicyManager, adminComponent,
                                UserManager.DISALLOW_CONFIG_DATE_TIME, true,
                            )
                            check(manualRestriction(UserManager.DISALLOW_CONFIG_DATE_TIME)) {
                                strings.protectionApplyFailed
                            }
                            preferences.edit().putBoolean("auto_time", true)
                                .commitChecked("Could not save the auto-time state.")
                        } else {
                            val hadSnapshot =
                                preferences.contains("auto_time_restore_enabled")
                            val restoreEnabled = preferences
                                .getBoolean("auto_time_restore_enabled", true)
                            var restored = false
                            if (isDeviceOwner) {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    devicePolicyManager.setAutoTimeEnabled(
                                        adminComponent, restoreEnabled,
                                    )
                                    restored = Settings.Global.getInt(
                                        context.contentResolver,
                                        Settings.Global.AUTO_TIME, -1,
                                    ) == if (restoreEnabled) 1 else 0
                                } else {
                                    // Legacy path: releasing the requirement
                                    // plus restoring the snapshotted setting
                                    // makes the old switch reversible too.
                                    devicePolicyManager.setAutoTimeRequired(
                                        adminComponent, false,
                                    )
                                    restored = runCatching {
                                        Settings.Global.putInt(
                                            context.contentResolver,
                                            Settings.Global.AUTO_TIME,
                                            if (restoreEnabled) 1 else 0,
                                        )
                                    }.getOrDefault(false) && Settings.Global.getInt(
                                        context.contentResolver,
                                        Settings.Global.AUTO_TIME, -1,
                                    ) == if (restoreEnabled) 1 else 0
                                }
                            }
                            runCatching {
                                setRestriction(
                                    context, devicePolicyManager, adminComponent,
                                    UserManager.DISALLOW_CONFIG_DATE_TIME, otherDesired,
                                )
                            }
                            if (!hadSnapshot) {
                                warning = if (hebrew) {
                                    "המתג כובה; לא היה צילום מצב ישן, ולכן הגדרת השעה האוטומטית נשארה כפי שהיא."
                                } else {
                                    "The switch is off; no earlier snapshot existed, so the automatic-time setting was left as it was."
                                }
                                restored = true
                            } else if (!restored) {
                                warning = if (hebrew) {
                                    "המתג כובה, אך שחזור השעה האוטומטית לא אומת וצילום המצב נשמר."
                                } else {
                                    "The switch is off, but automatic-time restoration was not verified and the snapshot was kept."
                                }
                            }
                            val editor = preferences.edit().putBoolean("auto_time", false)
                            if (restored) editor.remove("auto_time_restore_enabled")
                            editor.commitChecked("Could not save the auto-time state.")
                        }
                    }
                    "auto_timezone" -> {
                        val otherDesired = preferences.getBoolean("auto_time", false)
                        if (enabled) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                if (!preferences.contains("auto_timezone_restore_enabled")) {
                                    preferences.edit()
                                        .putBoolean(
                                            "auto_timezone_restore_enabled", previousAutoTimezone,
                                        )
                                        .commitChecked("Could not snapshot the timezone state.")
                                }
                                devicePolicyManager.setAutoTimeZoneEnabled(adminComponent, true)
                                check(
                                    Settings.Global.getInt(
                                        context.contentResolver,
                                        Settings.Global.AUTO_TIME_ZONE, 0,
                                    ) == 1,
                                ) { strings.protectionApplyFailed }
                                setRestriction(
                                    context, devicePolicyManager, adminComponent,
                                    UserManager.DISALLOW_CONFIG_DATE_TIME, true,
                                )
                                check(manualRestriction(UserManager.DISALLOW_CONFIG_DATE_TIME)) {
                                    strings.protectionApplyFailed
                                }
                                preferences.edit().putBoolean("auto_timezone", true)
                                    .commitChecked("Could not save the timezone state.")
                            } else {
                                throw UnsupportedOperationException(
                                    if (hebrew) {
                                        "נעילת אזור זמן אוטומטי דורשת Android 11 ומעלה."
                                    } else {
                                        "Requiring automatic timezone needs Android 11 or later."
                                    },
                                )
                            }
                        } else {
                            val hadSnapshot =
                                preferences.contains("auto_timezone_restore_enabled")
                            val restoreEnabled = preferences
                                .getBoolean("auto_timezone_restore_enabled", true)
                            var restored = false
                            if (isDeviceOwner &&
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                            ) {
                                devicePolicyManager.setAutoTimeZoneEnabled(
                                    adminComponent, restoreEnabled,
                                )
                                restored = Settings.Global.getInt(
                                    context.contentResolver,
                                    Settings.Global.AUTO_TIME_ZONE, -1,
                                ) == if (restoreEnabled) 1 else 0
                            }
                            runCatching {
                                setRestriction(
                                    context, devicePolicyManager, adminComponent,
                                    UserManager.DISALLOW_CONFIG_DATE_TIME, otherDesired,
                                )
                            }
                            if (!hadSnapshot) {
                                warning = if (hebrew) {
                                    "המתג כובה; לא היה צילום מצב ישן, ולכן הגדרת אזור הזמן נשארה כפי שהיא."
                                } else {
                                    "The switch is off; no earlier snapshot existed, so the timezone setting was left as it was."
                                }
                                restored = true
                            } else if (!restored) {
                                warning = if (hebrew) {
                                    "המתג כובה, אך שחזור אזור הזמן לא אומת וצילום המצב נשמר."
                                } else {
                                    "The switch is off, but timezone restoration was not verified and the snapshot was kept."
                                }
                            }
                            val editor = preferences.edit().putBoolean("auto_timezone", false)
                            if (restored) editor.remove("auto_timezone_restore_enabled")
                            editor.commitChecked("Could not save the timezone state.")
                        }
                    }
                    "keyguard" -> {
                        if (enabled) {
                            if (!preferences.contains("keyguard_restore_disabled")) {
                                preferences.edit()
                                    .putBoolean("keyguard_restore_disabled", previousDesired)
                                    .commitChecked("Could not snapshot the keyguard state.")
                            }
                            check(
                                devicePolicyManager.setKeyguardDisabled(adminComponent, true),
                            ) {
                                if (hebrew) "Android לא אישר את שינוי מסך הנעילה."
                                else "Android did not allow the keyguard change."
                            }
                            preferences.edit().putBoolean("keyguard", true)
                                .commitChecked("Could not save the keyguard state.")
                        } else if (isDeviceOwner) {
                            val restoreDisabled = preferences
                                .getBoolean("keyguard_restore_disabled", false)
                            check(
                                devicePolicyManager.setKeyguardDisabled(
                                    adminComponent, restoreDisabled,
                                ),
                            ) {
                                if (hebrew) "Android לא אישר את שחזור מסך הנעילה."
                                else "Android did not allow restoring the keyguard."
                            }
                            preferences.edit()
                                .putBoolean("keyguard", false)
                                .remove("keyguard_restore_disabled")
                                .commitChecked("Could not save the keyguard state.")
                        } else {
                            warning = if (hebrew) {
                                "המתג כובה; בלי בעל מכשיר אי אפשר לוודא שמסך הנעילה שוחזר, וצילום המצב נשמר."
                            } else {
                                "The switch is off; without Device Owner keyguard restoration cannot be verified, and the snapshot was kept."
                            }
                            preferences.edit().putBoolean("keyguard", false)
                                .commitChecked("Could not save the keyguard state.")
                        }
                    }
                    "lockscreen_notifications" -> {
                        if (enabled) {
                            if (!preferences.contains(
                                    "lockscreen_notifications_restore_flags",
                                )
                            ) {
                                preferences.edit()
                                    .putInt(
                                        "lockscreen_notifications_restore_flags",
                                        previousKeyguardFlags,
                                    )
                                    .commitChecked("Could not snapshot keyguard flags.")
                            }
                            val targetFlags = resolveKeyguardDisabledFeatures(
                                currentFlags = previousKeyguardFlags,
                                notificationFlags = lockscreenNotificationFlags(),
                                blocked = true,
                            )
                            devicePolicyManager.setKeyguardDisabledFeatures(
                                adminComponent, targetFlags,
                            )
                            check(
                                devicePolicyManager
                                    .getKeyguardDisabledFeatures(adminComponent) == targetFlags,
                            ) {
                                if (hebrew) "Android לא אישר את שינוי התראות מסך הנעילה."
                                else "Android did not apply the lockscreen notification policy."
                            }
                            preferences.edit()
                                .putBoolean("lockscreen_notifications", true)
                                .commitChecked("Could not save lockscreen notification state.")
                        } else if (isDeviceOwner) {
                            val hadSnapshot = preferences.contains(
                                "lockscreen_notifications_restore_flags",
                            )
                            val targetFlags = if (hadSnapshot) {
                                preferences.getInt(
                                    "lockscreen_notifications_restore_flags", 0,
                                )
                            } else {
                                resolveKeyguardDisabledFeatures(
                                    currentFlags = previousKeyguardFlags,
                                    notificationFlags = lockscreenNotificationFlags(),
                                    blocked = false,
                                )
                            }
                            devicePolicyManager.setKeyguardDisabledFeatures(
                                adminComponent, targetFlags,
                            )
                            check(
                                devicePolicyManager
                                    .getKeyguardDisabledFeatures(adminComponent) == targetFlags,
                            ) { strings.protectionApplyFailed }
                            preferences.edit()
                                .putBoolean("lockscreen_notifications", false)
                                .remove("lockscreen_notifications_restore_flags")
                                .commitChecked("Could not save lockscreen notification state.")
                        } else {
                            warning = if (hebrew) {
                                "המתג כובה; בלי בעל מכשיר אי אפשר לשחזר את דגלי מסך הנעילה, וצילום המצב נשמר."
                            } else {
                                "The switch is off; without Device Owner keyguard flags cannot be restored, and the snapshot was kept."
                            }
                            preferences.edit()
                                .putBoolean("lockscreen_notifications", false)
                                .commitChecked("Could not save lockscreen notification state.")
                        }
                    }
                    "backup_service" -> {
                        if (enabled) {
                            if (!preferences.contains("backup_restore_enabled")) {
                                preferences.edit()
                                    .putBoolean(
                                        "backup_restore_enabled", previousBackupEnabled,
                                    )
                                    .commitChecked("Could not snapshot the backup state.")
                            }
                            devicePolicyManager.setBackupServiceEnabled(adminComponent, false)
                            check(
                                !devicePolicyManager.isBackupServiceEnabled(adminComponent),
                            ) { strings.protectionApplyFailed }
                            preferences.edit().putBoolean("backup_service", true)
                                .commitChecked("Could not save the backup state.")
                        } else if (isDeviceOwner) {
                            val restoreEnabled = preferences
                                .getBoolean("backup_restore_enabled", true)
                            devicePolicyManager.setBackupServiceEnabled(
                                adminComponent, restoreEnabled,
                            )
                            check(
                                devicePolicyManager.isBackupServiceEnabled(adminComponent) ==
                                    restoreEnabled,
                            ) { strings.protectionApplyFailed }
                            preferences.edit()
                                .putBoolean("backup_service", false)
                                .remove("backup_restore_enabled")
                                .commitChecked("Could not save the backup state.")
                        } else {
                            warning = if (hebrew) {
                                "המתג כובה; בלי בעל מכשיר אי אפשר לוודא ששירות הגיבוי שוחזר, וצילום המצב נשמר."
                            } else {
                                "The switch is off; without Device Owner backup-service restoration cannot be verified, and the snapshot was kept."
                            }
                            preferences.edit().putBoolean("backup_service", false)
                                .commitChecked("Could not save the backup state.")
                        }
                    }
                    "frp" -> {
                        if (enabled) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                // Snapshot the pre-existing policy before the
                                // FRP screen can change it, so turning the
                                // switch off later restores exactly this.
                                if (!preferences.contains("frp_snapshot_present")) {
                                    preferences.edit()
                                        .putBoolean("frp_snapshot_present", true)
                                        .putBoolean(
                                            "frp_snapshot_enabled",
                                            previousFrpPolicy
                                                ?.isFactoryResetProtectionEnabled == true,
                                        )
                                        .putStringSet(
                                            "frp_snapshot_accounts",
                                            previousFrpPolicy
                                                ?.factoryResetProtectionAccounts
                                                .orEmpty().toSet(),
                                        )
                                        .commitChecked("Could not snapshot the FRP policy.")
                                }
                                navigateToFrp = true
                            } else {
                                throw UnsupportedOperationException(
                                    if (hebrew) {
                                        "מדיניות FRP מותאמת דורשת Android 11 ומעלה."
                                    } else {
                                        "Custom FRP policy requires Android 11 or later."
                                    },
                                )
                            }
                        } else if (isDeviceOwner &&
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                        ) {
                            val hadSnapshot =
                                preferences.getBoolean("frp_snapshot_present", false)
                            val snapshotEnabled =
                                preferences.getBoolean("frp_snapshot_enabled", false)
                            val snapshotAccounts = preferences
                                .getStringSet("frp_snapshot_accounts", emptySet())
                                .orEmpty().toList()
                            val restorePolicy = if (hadSnapshot && snapshotEnabled) {
                                FactoryResetProtectionPolicy.Builder()
                                    .setFactoryResetProtectionEnabled(true)
                                    .setFactoryResetProtectionAccounts(snapshotAccounts)
                                    .build()
                            } else {
                                null
                            }
                            devicePolicyManager.setFactoryResetProtectionPolicy(
                                adminComponent, restorePolicy,
                            )
                            val restoredPolicy = devicePolicyManager
                                .getFactoryResetProtectionPolicy(adminComponent)
                            check(
                                restoredPolicy?.isFactoryResetProtectionEnabled ==
                                    restorePolicy?.isFactoryResetProtectionEnabled &&
                                    restoredPolicy?.factoryResetProtectionAccounts
                                        .orEmpty().toSet() ==
                                    restorePolicy?.factoryResetProtectionAccounts
                                        .orEmpty().toSet(),
                            ) { strings.protectionApplyFailed }
                            if (!hadSnapshot) {
                                warning = if (hebrew) {
                                    "מדיניות FRP נוקתה; לא היה צילום מצב קודם לשחזור."
                                } else {
                                    "The FRP policy was cleared; no earlier snapshot existed to restore."
                                }
                            }
                            preferences.edit()
                                .putBoolean("frp", false)
                                .remove("frp_snapshot_present")
                                .remove("frp_snapshot_enabled")
                                .remove("frp_snapshot_accounts")
                                .commitChecked("Could not save the FRP state.")
                        } else {
                            warning = if (hebrew) {
                                "המתג כובה; בלי בעל מכשיר אי אפשר לשחזר את מדיניות FRP, וצילום המצב נשמר."
                            } else {
                                "The switch is off; without Device Owner the FRP policy cannot be restored, and the snapshot was kept."
                            }
                            preferences.edit().putBoolean("frp", false)
                                .commitChecked("Could not save the FRP state.")
                        }
                    }
                    "watermark" -> {
                        if (enabled) {
                            if (!Settings.canDrawOverlays(context)) {
                                val opened = startActivityChecked(
                                    context,
                                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                                        .setData(Uri.parse("package:${context.packageName}")),
                                )
                                throw SecurityException(
                                    if (hebrew) {
                                        if (opened) {
                                            "אשרו הצגה מעל אפליקציות וחזרו להפעיל את המתג."
                                        } else {
                                            "נדרשת הרשאת הצגה מעל אפליקציות, ולא ניתן לפתוח את מסך האישור."
                                        }
                                    } else if (opened) {
                                        "Allow display over other apps, then enable the switch again."
                                    } else {
                                        "Overlay permission is required, and its settings screen could not be opened."
                                    },
                                )
                            }
                            preferences.edit().putBoolean("watermark", true)
                                .commitChecked("Could not save the watermark state.")
                            check(
                                context.startForegroundService(
                                    Intent(context, WatermarkOverlayService::class.java),
                                ) != null,
                            ) { strings.protectionApplyFailed }
                        } else {
                            preferences.edit().putBoolean("watermark", false)
                                .commitChecked("Could not save the watermark state.")
                            context.stopService(
                                Intent(context, WatermarkOverlayService::class.java),
                            )
                        }
                    }
                    "incoming_calls" -> {
                        val roleManager = if (Build.VERSION.SDK_INT >=
                            Build.VERSION_CODES.Q
                        ) {
                            context.getSystemService(android.app.role.RoleManager::class.java)
                        } else {
                            null
                        }
                        val roleHeld = if (Build.VERSION.SDK_INT >=
                            Build.VERSION_CODES.Q
                        ) {
                            roleManager?.isRoleHeld(
                                android.app.role.RoleManager.ROLE_CALL_SCREENING,
                            ) == true
                        } else {
                            false
                        }
                        if (enabled) {
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                                throw UnsupportedOperationException(
                                    if (hebrew) {
                                        "סינון שיחות זה דורש Android 10 ומעלה."
                                    } else {
                                        "This call screening requires Android 10 or later."
                                    },
                                )
                            }
                            if (!preferences.contains("incoming_calls_restore_role_held")) {
                                preferences.edit()
                                    .putBoolean(
                                        "incoming_calls_restore_role_held", roleHeld,
                                    )
                                    .commitChecked("Could not snapshot the call-screening role.")
                            }
                            if (!roleHeld) {
                                // Remember the intent: when the user
                                // returns from the system dialog with the
                                // role granted, ON_RESUME settles this and
                                // turns the switch on by itself instead of
                                // demanding a second toggle.
                                preferences.edit()
                                    .putBoolean("incoming_calls_pending_role", true)
                                    .commitChecked("Could not save the pending call-screening request.")
                                val opened = requestCallScreeningRole(context)
                                if (!opened) {
                                    preferences.edit()
                                        .remove("incoming_calls_pending_role")
                                        .commitChecked("Could not clear the pending call-screening request.")
                                }
                                throw IllegalStateException(
                                    if (hebrew) {
                                        if (opened) {
                                            "אשרו את תפקיד סינון השיחות; החסימה תידלק אוטומטית בחזרה."
                                        } else {
                                            "לא ניתן לפתוח את בקשת תפקיד סינון השיחות."
                                        }
                                    } else if (opened) {
                                        "Approve the call screening role; blocking turns on automatically when you return."
                                    } else {
                                        "The call-screening role request could not be opened."
                                    },
                                )
                            }
                            preferences.edit().remove("incoming_calls_pending_role")
                                .commitChecked("Could not clear the pending call-screening request.")
                            preferences.edit().putBoolean("incoming_calls", true)
                                .commitChecked("Could not save the call-screening state.")
                        } else {
                            val roleWasHeldBefore = preferences.getBoolean(
                                "incoming_calls_restore_role_held", roleHeld,
                            )
                            preferences.edit()
                                .putBoolean("incoming_calls", false)
                                .remove("incoming_calls_restore_role_held")
                                .remove("incoming_calls_pending_role")
                                .commitChecked("Could not save the call-screening state.")
                            if (roleHeld && !roleWasHeldBefore) {
                                warning = if (hebrew) {
                                    "החסימה כובתה; תפקיד סינון השיחות נשאר אצל מנעול עד לשינוי בהגדרות Android."
                                } else {
                                    "Blocking is off; Manul still holds the call-screening role until it is changed in Android Settings."
                                }
                            }
                        }
                    }
                    "block_app_stop_settings" -> {
                        // AppStopBlock owns its snapshot/rollback; disabling
                        // is allowed without Owner/Accessibility inside it.
                        AppStopBlock.setEnabled(context, preferences, enabled, hebrew)
                    }
                    "disable_archive", "force_stop_clear", "open_app" -> {
                        if (enabled &&
                            !isManulAccessibilityServiceEnabled(
                                context, SettingsAndShadeAccessibilityService::class.java,
                            )
                        ) {
                            throw IllegalStateException(
                                if (hebrew) {
                                    "יש להפעיל את שירות הנגישות של ההגדרות לפני הפעלת החסימה."
                                } else {
                                    "Enable the Settings Accessibility service before using this guard."
                                },
                            )
                        }
                        preferences.edit().putBoolean(protection.id, enabled)
                            .commitChecked("Could not save the guard state.")
                    }
                    "microphone" -> {
                        if (enabled) {
                            if (!preferences.contains("microphone_restore_muted")) {
                                preferences.edit()
                                    .putBoolean(
                                        "microphone_restore_muted", previousMicrophoneMuted,
                                    )
                                    .commitChecked("Could not snapshot the microphone state.")
                            }
                            setRestriction(
                                context, devicePolicyManager, adminComponent,
                                UserManager.DISALLOW_UNMUTE_MICROPHONE, true,
                            )
                            check(manualRestriction(UserManager.DISALLOW_UNMUTE_MICROPHONE)) {
                                strings.protectionApplyFailed
                            }
                            audioManager.isMicrophoneMute = true
                            check(audioManager.isMicrophoneMute) {
                                strings.protectionApplyFailed
                            }
                            preferences.edit().putBoolean("microphone", true)
                                .commitChecked("Could not save the microphone state.")
                        } else {
                            runCatching {
                                setRestriction(
                                    context, devicePolicyManager, adminComponent,
                                    UserManager.DISALLOW_UNMUTE_MICROPHONE, false,
                                )
                            }
                            val hadSnapshot =
                                preferences.contains("microphone_restore_muted")
                            val restoreMuted = preferences
                                .getBoolean("microphone_restore_muted", false)
                            audioManager.isMicrophoneMute = restoreMuted
                            val restored = audioManager.isMicrophoneMute == restoreMuted
                            if (!restored) {
                                warning = if (hebrew) {
                                    "המתג כובה, אך מצב המיקרופון לא שוחזר וצילום המצב נשמר."
                                } else {
                                    "The switch is off, but the microphone state was not restored and the snapshot was kept."
                                }
                            }
                            val editor = preferences.edit().putBoolean("microphone", false)
                            if (restored || !hadSnapshot) {
                                editor.remove("microphone_restore_muted")
                            }
                            editor.commitChecked("Could not save the microphone state.")
                        }
                    }
                    "password_change" -> {
                        // Entry block for Manul's own password settings.
                        // Never enable without a master password: there
                        // would be nothing to verify against and the admin
                        // could be locked out. The UI toggle already
                        // verified the master password fresh; this is the
                        // backstop for every other caller.
                        if (enabled && !passwordManager.hasMasterPassword) {
                            throw IllegalStateException(
                                if (hebrew) {
                                    "יש להגדיר סיסמת מנהל לפני הפעלת חסימת הכניסה להגדרות הסיסמאות."
                                } else {
                                    "Set a master password before enabling the password-settings entry block."
                                },
                            )
                        }
                        // Clear any legacy manual restriction an older
                        // version left behind; it enforces nothing.
                        runCatching {
                            setRestriction(
                                context, devicePolicyManager, adminComponent,
                                "no_password_change", false,
                            )
                        }
                        preferences.edit().putBoolean("password_change", enabled)
                            .commitChecked("Could not save the entry-block state.")
                        check(
                            preferences.getBoolean("password_change", false) == enabled,
                        ) { strings.protectionApplyFailed }
                    }
                    else -> {
                        val restriction = protection.restriction
                            ?: throw IllegalArgumentException(strings.protectionNotSupported)
                        if (enabled) {
                            setRestriction(
                                context, devicePolicyManager, adminComponent,
                                restriction, true,
                            )
                            check(manualRestriction(restriction)) {
                                strings.protectionApplyFailed
                            }
                        } else if (!previousDesired && runCatching {
                                (context.getSystemService(Context.USER_SERVICE) as UserManager)
                                    .hasUserRestriction(restriction)
                            }.getOrDefault(false)
                        ) {
                            // The switch was already off but Android still
                            // enforces the restriction (the row's "turn
                            // restriction off" action): release it from
                            // every Manul source and clear it in Android,
                            // adopting legacy ownership if needed, instead
                            // of only clearing the manual source again.
                            runCatching {
                                SettingPolicyEnforcementManager
                                    .clearRestrictionFromAllManulSources(context, restriction)
                            }
                        } else {
                            // Clear our manual source even without Device
                            // Owner, so it cannot re-apply later; another
                            // source keeping it active is a warning below.
                            runCatching {
                                setRestriction(
                                    context, devicePolicyManager, adminComponent,
                                    restriction, false,
                                )
                            }
                        }
                        preferences.edit().putBoolean(protection.id, enabled)
                            .commitChecked("Could not save the protection state.")
                    }
                }
            }
            if (navigateToFrp) {
                categoryProtectionError = warning
                return true
            }
            refreshProtections()
            val desired = protectionDesiredStates[protection.id]
            val active = protectionStates[protection.id] == true
            check(desired == enabled) {
                if (hebrew) {
                    "מצב המתג לא נשמר כמבוקש; השינוי בוטל."
                } else {
                    "The switch state was not saved as requested; the change was rolled back."
                }
            }
            if (enabled && !active) {
                val inactive = if (hebrew) {
                    "המתג מופעל, אך ההגנה אינה פעילה בפועל כרגע. בדקו בעל מכשיר, נגישות והרשאות."
                } else {
                    "The switch is on, but the protection is not actually active right now. Check Device Owner, Accessibility and permissions."
                }
                warning = listOfNotNull(warning, inactive).joinToString("\n")
            }
            if (!enabled && active) {
                val external = if (hebrew) {
                    "המתג של מנעול כובה, אך ההגבלה עדיין פעילה ממקור אחר או ממצב קודם."
                } else {
                    "Manul's switch is off, but the restriction is still active from another source or an earlier state."
                }
                warning = listOfNotNull(warning, external).joinToString("\n")
            }
            categoryProtectionError = warning
            app.recordLog(
                "INFO",
                "${protection.titleHe}: ${if (enabled) "הופעלה" else "כובתה"}" +
                    if (enabled && !active) " (לא פעילה בפועל)" else ".",
            )
            // Enabling reports success only when really active (callers
            // navigate on it, e.g. watermark); disabling succeeds when our
            // desired state is off, even if another source remains.
            return if (enabled) active else true
        } catch (error: SecurityException) {
            val rolledBack = rollbackPlatform()
            restorePreviousPrefs(includeSnapshots = rolledBack)
            categoryProtectionError = error.localizedMessage ?: strings.protectionApplyFailed
            app.recordLog("ERROR", "הפעלת הגנה ${protection.titleHe} נכשלה: $categoryProtectionError")
            return false
        } catch (error: IllegalArgumentException) {
            val rolledBack = rollbackPlatform()
            restorePreviousPrefs(includeSnapshots = rolledBack)
            categoryProtectionError = error.localizedMessage ?: strings.protectionApplyFailed
            app.recordLog("ERROR", "הפעלת הגנה ${protection.titleHe} נכשלה: $categoryProtectionError")
            return false
        } catch (error: IllegalStateException) {
            val rolledBack = rollbackPlatform()
            restorePreviousPrefs(includeSnapshots = rolledBack)
            categoryProtectionError = error.localizedMessage ?: strings.protectionApplyFailed
            app.recordLog("ERROR", "הפעלת הגנה ${protection.titleHe} נכשלה: $categoryProtectionError")
            return false
        } catch (error: UnsupportedOperationException) {
            val rolledBack = rollbackPlatform()
            restorePreviousPrefs(includeSnapshots = rolledBack)
            categoryProtectionError = error.localizedMessage ?: strings.protectionApplyFailed
            app.recordLog("ERROR", "הפעלת הגנה ${protection.titleHe} נכשלה: $categoryProtectionError")
            return false
        } catch (error: RuntimeException) {
            // Platform policy calls can throw DeadObject/ClassCast/NPE
            // family failures; a protection switch must report and roll
            // back, never crash the app.
            val rolledBack = runCatching { rollbackPlatform() }.getOrDefault(false)
            runCatching { restorePreviousPrefs(includeSnapshots = rolledBack) }
            categoryProtectionError = error.localizedMessage ?: strings.protectionApplyFailed
            app.recordLog("ERROR", "הפעלת הגנה ${protection.titleHe} נכשלה: $categoryProtectionError")
            return false
        } finally {
            runCatching { refreshProtections() }
            if (navigateToFrp) screen = "frp"
        }
    }

    /**
     * UI entry point for protection switches. The password-settings entry
     * block is special: toggling it in either direction requires a fresh
     * master-password verification (otherwise anyone could just switch the
     * block off), and it cannot be enabled at all without a master
     * password, so it can never lock the admin out.
     */
    fun toggleProtection(protection: Protection, enabled: Boolean): Boolean {
        if (protection.id != "password_change") return applyProtection(protection, enabled)
        if (!passwordManager.hasMasterPassword) {
            categoryProtectionError = if (hebrew) {
                "יש להגדיר סיסמת מנהל לפני הפעלת חסימת הכניסה להגדרות הסיסמאות."
            } else {
                "Set a master password before enabling the password-settings entry block."
            }
            refreshProtections()
            return false
        }
        pendingPasswordAction = { applyProtection(protection, enabled) }
        return false
    }

    fun applySelfProtection() {
        // One desired state (the consent preference) drives the single
        // self-protection switch everywhere; whether uninstall is really
        // blocked is reported separately and never traps the switch.
        val shouldProtectSelf = preferences.getBoolean("self_protection_consent", false)
        if (!safeCheck(false) { devicePolicyManager.isDeviceOwnerApp(context.packageName) }) {
            protectionError = if (shouldProtectSelf) {
                if (hebrew) {
                    "הגנת ההסרה מופעלת במתג אך אינה פעילה: נדרש בעל מכשיר."
                } else {
                    "Self-protection is on in the switch but not active: Device Owner is required."
                }
            } else {
                null
            }
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            protectionError = if (shouldProtectSelf) {
                if (hebrew) "הגנת הסרה דורשת Android 6 ומעלה."
                else "Uninstall protection requires Android 6 or later."
            } else {
                null
            }
            return
        }
        if (shouldProtectSelf && !isUserAppFlags(context.applicationInfo.flags)) {
            protectionError = if (hebrew) {
                "לא ניתן לחסום הסרה של אפליקציית מערכת."
            } else {
                "A system app cannot be blocked from uninstall."
            }
            app.recordLog("ERROR", protectionError.orEmpty())
            return
        }
        try {
            // Turning self-protection off must really clear Manul's own
            // per-package block, even while the global
            // DISALLOW_UNINSTALL_APPS restriction is active. The old
            // snapshot/restore logic captured the *effective* state
            // (isUninstallBlocked also returns true because of the global
            // restriction) and "restored" true on turn-off, so the switch
            // could never cancel Manul's block while the global block was
            // on. Manul's own package is excluded from the per-app picker,
            // so this switch is the only source of its per-package block:
            // on = block, off = clear, unconditionally.
            val targetBlocked = shouldProtectSelf
            devicePolicyManager.setUninstallBlocked(
                adminComponent, context.packageName, targetBlocked,
            )
            val globalUninstallBlocked = runCatching {
                (context.getSystemService(Context.USER_SERVICE) as UserManager)
                    .hasUserRestriction(UserManager.DISALLOW_UNINSTALL_APPS)
            }.getOrDefault(false)
            // isUninstallBlocked reports the effective state, which stays
            // true under the global restriction even after Manul's own
            // block was cleared above. That is not a rejection: the
            // global block is a separate switch, reported separately in
            // the status line, and must not trap this switch on.
            check(
                devicePolicyManager.isUninstallBlocked(
                    adminComponent, context.packageName,
                ) == targetBlocked || (!targetBlocked && globalUninstallBlocked),
            ) { "Android rejected the uninstall protection state." }
            // Drop any legacy snapshot (it may hold a poisoned "true"
            // captured from the global restriction) once the clear above
            // succeeded.
            AppStateMemory.clearOriginalValue(
                preferences, context.packageName, "self_uninstall_blocked",
            )
            protectionError = null
        } catch (error: Exception) {
            protectionError = error.localizedMessage
                ?: "Android rejected the uninstall protection request."
            app.recordLog(
                "ERROR",
                "שינוי הגנת ההסרה נכשל: ${error.localizedMessage ?: "הרשאה נדחתה"}",
            )
        }
    }

    fun setProtectionConsent(enabled: Boolean) {
        val previous = protectionConsent
        protectionConsent = enabled
        val saved = runCatching {
            preferences.edit().putBoolean("self_protection_consent", enabled)
                .commitChecked("Could not save self-protection consent.")
        }.isSuccess
        if (!saved) {
            protectionConsent = previous
            protectionError = if (hebrew) {
                "לא ניתן לשמור את מצב הגנת ההסרה."
            } else {
                "Could not save the self-protection state."
            }
            return
        }
        applySelfProtection()
    }

    fun setFavorite(id: String, favorite: Boolean) {
        val saved = runCatching {
            preferences.edit().putBoolean("favorite_$id", favorite)
                .commitChecked("Could not save the favorite state.")
        }.isSuccess
        if (saved) {
            favoriteStates = favoriteStates + (id to favorite)
        } else {
            categoryProtectionError = if (hebrew) {
                "לא ניתן לשמור את מצב המועדפים."
            } else {
                "Could not save the favorite state."
            }
        }
    }

    LaunchedEffect(context, preferences) {
        if (preferences.getBoolean(OWNER_HIDE_SETTINGS, false) &&
            devicePolicyManager.isDeviceOwnerApp(context.packageName)
        ) {
            try {
                withContext(Dispatchers.IO) {
                    setManulApplicationHidden(
                        context,
                        "com.android.settings",
                        hidden = false,
                        label = "Settings",
                        source = HiddenAppSources.MANUAL,
                    )
                    check(devicePolicyManager.setStatusBarDisabled(
                        adminComponent, statusBarDisabled(preferences, OWNER_HIDE_SETTINGS, false),
                    )) { "Android rejected restoring the status bar state during startup." }
                }
                check(
                    !devicePolicyManager.isApplicationHidden(
                        adminComponent, "com.android.settings",
                    ),
                ) { "Android Settings is still hidden." }
                preferences.edit().putBoolean(OWNER_HIDE_SETTINGS, false)
                    .commitChecked("Could not save the restored Settings state.")
            } catch (failure: Exception) {
                categoryProtectionError = failure.localizedMessage ?: strings.protectionApplyFailed
                app.recordLog("ERROR", "שחזור גישה להגדרות Android בעת הפעלה נכשל: ${failure.message}")
            } finally {
                refreshProtections()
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
                allowedSsids = preferences
                    .getStringSet("allowed_wifi_ssids", emptySet()).orEmpty().toSet()
                protectionConsent =
                    preferences.getBoolean("self_protection_consent", false)
                favoriteStates = devicePolicyProtections.associate {
                    it.id to preferences.getBoolean("favorite_${it.id}", false)
                } + stageFiveGuardRules.associate {
                    "guard_${it.id}" to
                        preferences.getBoolean("favorite_guard_${it.id}", false)
                }
                refreshAccounts()
                applySelfProtection()
                // Settle a pending call-screening role request: the user
                // asked to enable incoming-call blocking, approved (or
                // refused) the role in the system dialog, and returned.
                if (preferences.getBoolean("incoming_calls_pending_role", false)) {
                    val roleHeld = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                        context.getSystemService(android.app.role.RoleManager::class.java)
                            ?.isRoleHeld(android.app.role.RoleManager.ROLE_CALL_SCREENING) == true
                    preferences.edit()
                        .remove("incoming_calls_pending_role")
                        .putBoolean("incoming_calls", roleHeld)
                        .commit()
                    categoryProtectionError = if (roleHeld) {
                        if (hebrew) "חסימת שיחות נכנסות הופעלה." else "Incoming-call blocking is on."
                    } else if (hebrew) {
                        "תפקיד סינון השיחות לא אושר; חסימת שיחות נכנסות נשארה כבויה."
                    } else {
                        "The call-screening role was not approved; incoming-call blocking stays off."
                    }
                }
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

    fun updateAllowedSsids(updated: Set<String>): Boolean {
        val previous = allowedSsids
        if (updated.any { it.isBlank() || it.toByteArray(Charsets.UTF_8).size > 32 }) {
            categoryProtectionError = if (hebrew) {
                "שם רשת Wi-Fi חייב להיות באורך 1 עד 32 בתים."
            } else {
                "A Wi-Fi SSID must be 1 to 32 bytes long."
            }
            return false
        }
        val saved = runCatching {
            preferences.edit().putStringSet("allowed_wifi_ssids", updated)
                .commitChecked("Could not save the allowed Wi-Fi networks.")
        }.isSuccess
        if (!saved) {
            categoryProtectionError = if (hebrew) {
                "לא ניתן לשמור את רשימת הרשתות המותרות."
            } else {
                "Could not save the allowed Wi-Fi networks."
            }
            return false
        }
        allowedSsids = updated
        if (protectionDesiredStates["wifi_allowlist"] == true) {
            val applied = applyProtection(
                categoryOneProtections.first { it.id == "wifi_allowlist" }, true,
            )
            if (!applied) {
                // Roll the list back so the screen, the preference and
                // Android's SSID policy never disagree silently.
                val failure = categoryProtectionError
                allowedSsids = previous
                runCatching {
                    preferences.edit().putStringSet("allowed_wifi_ssids", previous)
                        .commitChecked("Could not roll back the allowed Wi-Fi networks.")
                }
                if (previous.isNotEmpty()) {
                    applyProtection(
                        categoryOneProtections.first { it.id == "wifi_allowlist" }, true,
                    )
                }
                categoryProtectionError = failure ?: if (hebrew) {
                    "עדכון רשימת ה-Wi-Fi נכשל; הרשימה הקודמת שוחזרה."
                } else {
                    "Updating the Wi-Fi list failed; the previous list was restored."
                }
                return false
            }
        } else if (protectionStates["wifi_allowlist"] == true) {
            categoryProtectionError = if (hebrew) {
                "הרשימה נשמרה, אך מדיניות SSID פעילה ממקור אחר לא שונתה."
            } else {
                "The list was saved, but an SSID policy active from another source was not changed."
            }
            return true
        }
        categoryProtectionError = null
        return true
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
                } catch (error: CancellationException) {
                    throw error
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
                } catch (error: Exception) {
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
                    updateStatus = if (hebrew) {
                        "התקנת העדכון נשלחה ל-Android."
                    } else {
                        "The update installation was submitted to Android."
                    }
                } catch (error: CancellationException) {
                    throw error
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
                } catch (error: Exception) {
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

    BackHandler(enabled = showInfo || screen != "home") {
        when {
            showInfo -> showInfo = false
            screen == "category" -> {
                screen = categoryReturnScreen.takeIf { it != "category" } ?: "home"
                selectedCategory = null
            }
            screen == "stage_nine" -> {
                if (openStageNine || openKioskSettings) (context as? Activity)?.finish() else { screen = stageNineReturnScreen; selectedCategory = null }
            }
            screen == "passwords" -> {
                passwordsEntryVerified = false
                screen = passwordsReturnScreen
            }
                            screen == "wifi_allowlist" -> screen = wifiAllowlistReturnScreen
            screen == "remote_management" -> { screen = "home"; selectedCategory = null }
                            screen == "app_lock" -> backToCategory()
            screen == "stage_five" -> backToCategory()
            screen == "uninstall_picker" -> backToCategory()
            screen == "manul_browser" -> backToCategory()
            screen == "browser_sites" -> screen = browserSitesReturnScreen
            screen == "app_catalog" || screen == "netfree" -> screen = managementReturnScreen
            screen == "device_health" || screen == "installation_management" -> screen = "preferences"
            screen == "provisioner" -> screen = "initial_setup"
            screen == "factory_qr" -> screen = "initial_setup"
            // Parental controls returns to its app-management parent.
            screen == "parental_controls" -> { screen = "app_management"; selectedCategory = null }
            // Top-level settings screens return to Settings, not home.
            screen == "initial_setup" || screen == "app_management" ->
                { screen = "preferences"; selectedCategory = null }
            screen == "app_center" || screen == "preferences" || screen == "logs" ||
                screen == "favorites" -> screen = "home"
            screen == "wizard" -> screen = "home"
            screen == "dns_filtering" -> backToCategory()
            screen == "frp" || screen == "watermark" -> backToCategory()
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
                                            screen == "wifi_allowlist" -> screen = wifiAllowlistReturnScreen
                            screen == "remote_management" -> { screen = "home"; selectedCategory = null }
                            screen == "app_lock" -> backToCategory()
                            screen == "stage_five" -> backToCategory()
                            screen == "uninstall_picker" -> backToCategory()
                            screen == "manul_browser" -> backToCategory()
                            screen == "browser_sites" -> screen = browserSitesReturnScreen
                            screen == "app_catalog" || screen == "netfree" ||
                                screen == "quick_setup" || screen == "qr_provisioning" -> screen = managementReturnScreen
                            screen == "device_health" || screen == "installation_management" -> screen = "preferences"
                            // Same as system back: leave passwords to
                            // wherever they were opened from, unverified.
                            screen == "passwords" -> {
                                passwordsEntryVerified = false
                                screen = passwordsReturnScreen
                            }
                            screen == "favorites" -> screen = "home"
                            screen == "provisioner" -> screen = "initial_setup"
                            screen == "factory_qr" -> screen = "initial_setup"
                            // Parental controls returns to its app-management parent.
                            screen == "parental_controls" -> {
                                screen = "app_management"
                                selectedCategory = null
                            }
                            // Top-level settings screens return to Settings.
                            screen == "initial_setup" || screen == "app_management" ->
                                { screen = "preferences"; selectedCategory = null }
                            screen == "category" -> {
                                screen = categoryReturnScreen.takeIf { it != "category" } ?: "home"
                                selectedCategory = null
                            }
                            screen == "stage_nine" -> {
                                if (openStageNine || openKioskSettings) (context as? Activity)?.finish() else { screen = stageNineReturnScreen; selectedCategory = null }
                            }
                            screen == "dns_filtering" || screen == "frp" || screen == "watermark" -> backToCategory()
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
            if (protectionsLoading) {
                Surface(
                    modifier = Modifier.align(Alignment.TopCenter).padding(12.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    Column(
                        Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            if (hebrew) "טוען מצב הגנות…" else "Loading protection state…",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            }
            when (screen) {
                "wizard" -> OnboardingScreen(
                    strings = strings,
                    checks = checks,
                    accountCount = accountCount,
                    checkboxMode = checkboxMode,
                    controlsOnRight = controlsOnRight,
                    protectionConsent = protectionConsent,
                    onProtectionConsent = { setProtectionConsent(it) },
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
                        } else if (!startActivityChecked(context, intent)) {
                            adbStatus = if (hebrew) {
                                "לא ניתן לפתוח את מסך ההגדרות המבוקש. פתחו אותו ידנית מהגדרות Android."
                            } else {
                                "Could not open the requested Settings screen. Open it manually in Android Settings."
                            }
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

                                "quick_preferences" -> PageShell(
                    if (hebrew) "הגדרות" else "Settings",
                    strings.back,
                    onBack = { screen = "home" },
                ) { }

                "preferences" -> PreferencesScreen(
                    strings = strings,
                    hebrew = hebrew,
                    categories = if (hebrew) categories.map { it.copy(title = it.titleHe, subtitle = it.subtitleHe) } else categories,
                    onCategory = { category ->
                        if (category.id == "updates") {
                            openAppCenter()
                        } else openSettings {
                            categoryReturnScreen = "preferences"
                            stageNineReturnScreen = "preferences"
                            selectedCategory = category
                            screen = when (category.id) {
                                "dns" -> { selectedCategory = null; "dns_filtering" }
                                "accessibility" -> "stage_five"
                                "kiosk" -> "stage_nine"
                                "protection" -> "category"
                                "apps" -> "app_management"
                                "frp" -> { selectedCategory = null; "frp" }
                                else -> "category"
                            }
                        }
                    },
                    onSetup = { openSettings { screen = "initial_setup" } },
                    onDeviceHealth = { screen = "device_health" },
                    onInstallationManagement = { screen = "installation_management" },
                    onBack = { screen = "home" },
                )

                "passwords" -> PageShell(
                    if (hebrew) "סיסמאות" else "Passwords",
                    strings.back,
                    onBack = { passwordsEntryVerified = false; screen = passwordsReturnScreen },
                    onSettings = { passwordsEntryVerified = false; openSettings { screen = "preferences" } },
                    settingsDescription = if (hebrew) "הגדרות" else "Settings",
                ) {
                    PasswordSettings(passwordManager, preferences, hebrew, entryVerified = passwordsEntryVerified)
                    // Non-management items moved here from the regular
                    // Settings menu (nothing deleted): appearance and
                    // language. They also remain in the unchanged
                    // top-left gear menu, as in 1.3.2.
                    SettingsSectionHeader(
                        title = if (hebrew) "מראה ושפה" else "Appearance and language",
                        subtitle = if (hebrew) "ערכת נושא, שפה ונגישות ממשק." else "Theme, language, and interface accessibility.",
                    )
                    var autoCloseUi by remember { mutableStateOf(preferences.getBoolean("auto_close_ui", false)) }
                    ToggleRow(strings.darkTheme, strings.darkThemeDescription, darkMode, checkboxMode, controlsOnRight) {
                        darkMode = it
                        preferences.edit().putBoolean("dark_mode", it).apply()
                    }
                    ToggleRow(strings.checkboxMode, strings.checkboxModeDescription, checkboxMode, checkboxMode, controlsOnRight) {
                        checkboxMode = it
                        preferences.edit().putBoolean("checkbox_mode", it).apply()
                    }
                    ToggleRow(strings.hebrew, strings.hebrewDescription, hebrew, checkboxMode, controlsOnRight) {
                        hebrew = it
                        preferences.edit().putBoolean("hebrew", it).apply()
                    }
                    ToggleRow(strings.controlsOnRight, strings.controlsOnRightDescription, controlsOnRight, checkboxMode, controlsOnRight) {
                        controlsOnRight = it
                        preferences.edit().putBoolean("controls_on_right", it).apply()
                    }
                    ToggleRow(
                        if (hebrew) "סגור ממשק 'מנעול' אוטומטית ביציאה" else "Automatically close the Manul interface on exit",
                        if (hebrew) "מסיר את הממשק מהיישומים האחרונים כשעוברים לאפליקציה אחרת; שירותי הרקע אינם נסגרים." else "Removes the interface from Recents when switching apps; background services are not stopped.",
                        autoCloseUi, checkboxMode, controlsOnRight,
                    ) {
                        autoCloseUi = it
                        preferences.edit().putBoolean("auto_close_ui", it).apply()
                    }
                    Text(strings.noMotion, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                "installation_management" -> InstallationManagementScreen(
                    hebrew = hebrew,
                    selfProtectionEnabled = protectionConsent,
                    protectionError = protectionError,
                    onSelfProtectionChange = { enabled -> setProtectionConsent(enabled) },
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
                    val entries by app.database.logDao().observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
                    LogsScreen(
                        strings = strings,
                        entries = entries,
                        hebrew = hebrew,
                        checkboxMode = checkboxMode,
                        controlsOnRight = controlsOnRight,
                        onBack = { screen = "home" },
                        onClear = {
                            ErrorReporting.clearQueue(app)
                            scope.launch(Dispatchers.IO) { app.database.logDao().clear() }
                        },
                    )
                }

                "favorites" -> FavoriteProtectionsScreen(
                    strings = strings,
                    protections = (
                        devicePolicyProtections.filterNot { it.id == "frp" } +
                            stageFiveGuardRules.map(::stageFiveProtection)
                        ).filter { favoriteStates[it.id] == true },
                    hebrew = hebrew,
                    protectionStates = protectionStates,
                    protectionDesiredStates = protectionDesiredStates,
                    favoriteStates = favoriteStates,
                    checkboxMode = checkboxMode,
                    controlsOnRight = controlsOnRight,
                    allowedSsids = allowedSsids,
                    onBack = { screen = "home" },
                    onToggle = { protection, enabled ->
                        if (protection.id.startsWith("guard_")) {
                            stageFiveGuardRules.firstOrNull { "guard_${it.id}" == protection.id }
                                ?.let { applyStageFiveGuard(it, enabled) }
                        } else if (toggleProtection(protection, enabled) &&
                            enabled && protection.id == "watermark"
                        ) {
                            // Navigate only after the watermark really started.
                            screen = "watermark"
                        }
                    },
                    onFavorite = { protection, favorite -> setFavorite(protection.id, favorite) },
                    onManageAllowlist = {
                        wifiAllowlistReturnScreen = "favorites"
                        screen = "wifi_allowlist"
                    },
                    error = categoryProtectionError,
                )

                "wifi_allowlist" -> WifiAllowlistScreen(
                    strings = strings,
                    allowedSsids = allowedSsids,
                    error = categoryProtectionError,
                    onBack = { screen = wifiAllowlistReturnScreen },
                    onAdd = { ssid -> updateAllowedSsids(allowedSsids + ssid) },
                    onRemove = { ssid -> updateAllowedSsids(allowedSsids - ssid) },
                )

                "app_management" -> PageShell(
                    if (hebrew) "ניהול וחסימת אפליקציות ותוכן" else "App and content management",
                    strings.back,
                    onBack = { screen = "preferences"; selectedCategory = null },
                    compact = true,
                ) {
                    ManulCard(
                        title = strings.manageApps,
                        subtitle = if (hebrew) "פתיחת הקטלוג לצפייה ולניהול האפליקציות במכשיר."
                            else "Open the catalog to view and manage apps on this device.",
                        icon = "▦",
                        vectorIcon = Icons.Default.Apps,
                        onClick = { managementReturnScreen = "app_management"; screen = "app_catalog" },
                    )
                    ManulCard(
                        title = strings.parentalControls,
                        subtitle = strings.parentalControlsDescription,
                        icon = "▣",
                        vectorIcon = Icons.Default.Shield,
                        onClick = {
                            categoryReturnScreen = "app_management"
                            screen = "parental_controls"
                        },
                    )
                    ManulCard(
                        title = if (hebrew) "נעילת אפליקציות" else "App lock",
                        subtitle = if (hebrew) "אפליקציות נבחרות נפתחות רק עם סיסמה נפרדת או תג NFC."
                            else "Selected apps open only with a separate password or an NFC tag.",
                        icon = "🔒",
                        vectorIcon = Icons.Default.Lock,
                        onClick = {
                            selectedCategory = null
                            categoryReturnScreen = "app_management"
                            screen = "app_lock"
                        },
                    )
                    ManulCard(
                        title = if (hebrew) "בחירת אפליקציות לחסימה / אישור הסרה" else "Choose apps to protect from uninstall",
                        subtitle = if (hebrew) "בחירת האפליקציות שעליהן תחול הגנת ההסרה."
                            else "Choose which apps are protected from uninstall.",
                        icon = "▣",
                        vectorIcon = Icons.Default.Lock,
                        onClick = {
                            categoryReturnScreen = "app_management"
                            screen = "uninstall_picker"
                        },
                    )
                    ManulCard(
                        title = if (hebrew) "הגבלות התקנה והסרה" else "Installation and removal restrictions",
                        subtitle = if (hebrew) "ניהול חסימות התקנה והסרה והגנות על אפליקציות."
                            else "Manage installation and uninstall restrictions and app protections.",
                        icon = "⬇",
                        vectorIcon = Icons.Default.Download,
                        onClick = {
                            selectedCategory = categories.first { it.id == "apps" }
                            categoryReturnScreen = "app_management"
                            screen = "category"
                        },
                    )
                }

                "category" -> selectedCategory?.let { category ->
                    if (category.id == "network") {
                        CategoryOneScreen(
                            strings = strings,
                            protections = categoryOneProtections,
                            hebrew = hebrew,
                            protectionStates = protectionStates,
                            protectionDesiredStates = protectionDesiredStates,
                            favoriteStates = favoriteStates,
                            checkboxMode = checkboxMode,
                            controlsOnRight = controlsOnRight,
                            allowedSsids = allowedSsids,
                            error = categoryProtectionError,
                            onBack = { screen = categoryReturnScreen.takeIf { it != "category" } ?: "home"; selectedCategory = null },
                            onToggle = { protection, enabled ->
                                if (toggleProtection(protection, enabled) &&
                                    enabled && protection.id == "watermark"
                                ) {
                                    screen = "watermark"
                                }
                            },
                            onFavorite = { protection, favorite -> setFavorite(protection.id, favorite) },
                            onManageAllowlist = {
                                wifiAllowlistReturnScreen = "category"
                                screen = "wifi_allowlist"
                            },
                            onDnsFiltering = {
                                screen = "dns_filtering"
                            },
                        )
                    } else if (category.id == "apps") {
                        AppInstallRestrictionsScreen(
                            strings = strings,
                            hebrew = hebrew,
                            protectionStates = protectionStates,
                            protectionDesiredStates = protectionDesiredStates,
                            favoriteStates = favoriteStates,
                            checkboxMode = checkboxMode,
                            controlsOnRight = controlsOnRight,
                            error = categoryProtectionError,
                            onBack = { screen = categoryReturnScreen.takeIf { it != "category" } ?: "home"; selectedCategory = null },
                            onBrowser = { screen = "manul_browser" },
                            onBrowserSites = { browserSitesReturnScreen = "category"; screen = "browser_sites" },
                            onToggle = { protection, enabled -> toggleProtection(protection, enabled) },
                            onFavorite = { protection, favorite -> setFavorite(protection.id, favorite) },
                        )
                    } else if (category.id == "system" || category.id == "communications") {
                        DevicePolicyScreen(
                            title = category.title,
                            protections = if (category.id == "communications") communicationProtections else systemProtections,
                            strings = strings,
                            hebrew = hebrew,
                            protectionStates = protectionStates,
                            protectionDesiredStates = protectionDesiredStates,
                            checkboxMode = checkboxMode,
                            controlsOnRight = controlsOnRight,
                            favoriteStates = favoriteStates,
                            error = categoryProtectionError,
                            onFavorite = { protection, favorite -> setFavorite(protection.id, favorite) },
                            onToggle = { protection, enabled ->
                                if (toggleProtection(protection, enabled) &&
                                    enabled && protection.id == "watermark"
                                ) {
                                    screen = "watermark"
                                }
                            },
                            onBack = { screen = categoryReturnScreen.takeIf { it != "category" } ?: "home"; selectedCategory = null },
                            onAccessibility = if (category.id == "system") ({ screen = "stage_five" }) else null,
                            onFrpSettings = if (category.id == "system") ({ screen = "frp" }) else null,
                        )
                    } else if (category.id == "protection") {
                        // No intermediate category/card: the quota menu
                        // itself opens directly.
                        StageTenScreen(
                            app = app,
                            hebrew = hebrew,
                            quotaOnly = true,
                            onBack = { screen = categoryReturnScreen.takeIf { it != "category" } ?: "home"; selectedCategory = null },
                        )
                    } else if (category.id == "schedules") {
                        StageTenScreen(app = app, hebrew = hebrew, onBack = { screen = categoryReturnScreen.takeIf { it != "category" } ?: "home"; selectedCategory = null })
                    } else {
                        CategoryScreen(category, strings, onBack = { screen = "home"; selectedCategory = null })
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
                        if (openStageNine || openKioskSettings) (context as? Activity)?.finish()
                        else { screen = stageNineReturnScreen; selectedCategory = null }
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
                        // Updates open without a password; in
                        // UPDATES_ONLY the Google-account management
                        // inside stays behind the master-password unlock.
                        if (!kioskSettingsOnly) openAppCenter()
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
                    onFavorite = { rule, favorite -> setFavorite("guard_${rule.id}", favorite) },
                    onToggle = ::applyStageFiveGuard,
                    onBack = { backToCategory() },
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
                    onOpenSettings = { openSettings { screen = "preferences" } },
                )

                "provisioner" -> PhoneProvisionerScreen(
                    hebrew = hebrew,
                    onBack = { screen = "initial_setup" },
                )

                "initial_setup" -> QuickProtectionScreen(
                    hebrew = hebrew,
                    onBack = { screen = "preferences" },
                    onProvisioner = { screen = "provisioner" },
                    onFactoryQr = { screen = "factory_qr" },
                    onOpenWizard = { screen = "wizard" },
                )

                "dns_filtering" -> DnsFilteringScreen(
                    app = app,
                    devicePolicyManager = devicePolicyManager,
                    adminComponent = adminComponent,
                    hebrew = hebrew,
                    onBack = { backToCategory() },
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
                    onBack = { backToCategory() },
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
                    frpEnabled = protectionDesiredStates["frp"] == true,
                    onFrpToggle = { enabled ->
                        toggleProtection(systemProtections.first { it.id == "frp" }, enabled)
                    },
                    onPolicyApplied = { refreshProtections() },
                    onBack = {
                        refreshProtections()
                        // The FRP screen changes the policy directly; make
                        // the switch direction follow the verified policy.
                        val frpActive = protectionStates["frp"] == true
                        runCatching {
                            preferences.edit().putBoolean("frp", frpActive)
                                .commitChecked("Could not save the FRP state.")
                        }
                        refreshProtections()
                        backToCategory()
                    },
                )

                // Remote management lives only in the top-left menu
                // (Info sheet), not in the bottom Settings.
                "remote_management" -> if (BuildConfig.REMOTE_MANAGEMENT_UI_ENABLED) {
                    SupabaseRemoteManagementScreen(
                        app = app,
                        preferences = preferences,
                        devicePolicyManager = devicePolicyManager,
                        adminComponent = adminComponent,
                        hebrew = hebrew,
                        onBack = { screen = "home"; selectedCategory = null },
                    )
                } else {
                    screen = "home"
                    selectedCategory = null
                }

                "app_lock" -> AppLockScreen(
                    preferences = preferences,
                    hebrew = hebrew,
                    onBack = { backToCategory() },
                )

                "watermark" -> WatermarkDesignerScreen(
                    preferences = preferences,
                    hebrew = hebrew,
                    onBack = { backToCategory() },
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
                    onBack = { screen = "preferences" },
                )

                "manul_browser" -> ManulBrowserScreen(
                    preferences, hebrew,
                    onBack = { backToCategory() },
                    onManageSites = { browserSitesReturnScreen = "manul_browser"; screen = "browser_sites" },
                )
                "browser_sites" -> BrowserSitesScreen(preferences, hebrew, onBack = { screen = browserSitesReturnScreen })

                "active_now" -> ActiveNowScreen(
                    preferences = preferences,
                    hebrew = hebrew,
                    onBack = { screen = "home" },
                    onWhyBlocked = { screen = "why_blocked" },
                    onSchedules = { openSettings { screen = "preferences" } },
                )

                "why_blocked" -> WhyBlockedScreen(
                    preferences = preferences,
                    hebrew = hebrew,
                    onBack = { screen = "home" },
                )

                "kiosk_status" -> KioskStatusScreen(
                    preferences = preferences,
                    hebrew = hebrew,
                    onBack = { screen = "home" },
                    onSafeExit = {
                        // Manager already passed the settings gate to
                        // reach this screen; exit through the same
                        // verified launcher exit path.
                        ManulHomeLauncher.exitAll(context, preferences)
                        screen = "home"
                    },
                )

                else -> HomeScreen(
                    strings = strings,
                    hebrew = hebrew,
                    owner = devicePolicyManager.isDeviceOwnerApp(context.packageName),
                    activeProtectionCount = devicePolicyProtections.filterNot { it.id == "frp" }.count { protectionStates[it.id] == true } +
                        stageFiveGuardRules.count { protectionStates[it.preferenceKey] == true },
                    protectionItems = devicePolicyProtections.filterNot { it.id == "frp" }.map { it to (protectionStates[it.id] == true) } +
                        stageFiveGuardRules.map { stageFiveProtection(it) to (protectionStates[it.preferenceKey] == true) },
                    protectionListRequiresPassword = preferences.getBoolean("protection_list_requires_password", false),
                    protectionListUnlocked = protectionListUnlocked,
                    darkMode = darkMode,
                    onPreferences = { openSettings { screen = "preferences" } },
                    onQuickPreferences = { openSettings { screen = "quick_preferences" } },
                    onPasswords = { openPasswords("home") },
                    onFavorites = { openSettings { screen = "favorites" } },
                    onUpdates = { openAppCenter() },
                    onRevealProtectionList = { requireMaster { protectionListUnlocked = true } },
                    onInfo = { showInfo = true },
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
                    onDismiss = {
                        pendingPasswordAction = null
                        if (relockPending) {
                            // Refused the re-entry gate: do not expose the
                            // restored locked screen.
                            relockPending = false
                            screen = "home"
                            selectedCategory = null
                        }
                    },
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
                        bootMessage = preferences.getBoolean("boot_message", false),
                        onBootMessage = {
                            preferences.edit().putBoolean("boot_message", it).apply()
                        },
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
                        remoteManagementVisible = BuildConfig.REMOTE_MANAGEMENT_UI_ENABLED,
                        onRemoteManagement = {
                            openRemoteManagement {
                                showInfo = false
                                selectedCategory = null
                                categoryReturnScreen = "home"
                                screen = "remote_management"
                            }
                        },
                        // Update settings (channel, disable) stay behind
                        // the settings lock, but checking for and
                        // installing updates below are password-free.
                        // Remote management above is already gated by
                        // openRemoteManagement.
                        onUpdateChannel = { channel ->
                            openSettings {
                                updateChannel = channel
                                preferences.edit().putString("update_channel", channel.name).apply()
                                availableRelease = null
                            }
                        },
                        onUpdatesDisabled = { disabled ->
                            openSettings {
                                updatesDisabled = disabled
                                preferences.edit().putBoolean("updates_disabled", disabled).apply()
                            }
                        },
                        onCheckUpdates = { checkForUpdates() },
                        onInstallUpdate = { installAvailableUpdate() },
                        onNetFree = {
                            openSettings {
                                managementReturnScreen = "home"
                                showInfo = false
                                screen = "netfree"
                            }
                        },
                        onLogs = {
                            openSettings {
                                showInfo = false
                                screen = "logs"
                            }
                        },
                        onActiveNow = {
                            showInfo = false
                            screen = "active_now"
                        },
                        onWhyBlocked = {
                            showInfo = false
                            screen = "why_blocked"
                        },
                        onKioskStatus = {
                            openSettings {
                                showInfo = false
                                screen = "kiosk_status"
                            }
                        },
                        onClose = { showInfo = false },
                    )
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
    // Accessibility is checked per Manul service: approving one service
    // does not approve the others, and "any service on" must not read as
    // every guard being available.
    val settingsAccessibility = safeCheck(false) {
        isManulAccessibilityServiceEnabled(
            context, SettingsAndShadeAccessibilityService::class.java,
        )
    }
    val whatsappAccessibility = safeCheck(false) {
        isManulAccessibilityServiceEnabled(
            context, WhatsAppGuardAccessibilityService::class.java,
        )
    }
    val mediaAccessibility = safeCheck(false) {
        isManulAccessibilityServiceEnabled(
            context, MediaAndKeywordAccessibilityService::class.java,
        )
    }
    // Real notification state: the runtime permission alone is not enough
    // (the user can still switch Manul's notifications off in Settings),
    // and pre-Android-13 there is no runtime permission at all.
    val notifications = safeCheck(false) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
            as NotificationManager
        val permissionGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        permissionGranted && manager.areNotificationsEnabled()
    }
    val exactAlarms = safeCheck(false) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
    }
    val batteryExempt = safeCheck(false) {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }
    val overlay = safeCheck(false) { Settings.canDrawOverlays(context) }
    val owner = safeCheck(false) {
        (context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager)
            .isDeviceOwnerApp(context.packageName)
    }
    val accountsReady = accountCount == 0
    val now = System.currentTimeMillis()
    return listOf(
        SetupCheck("accessibility_settings", settingsAccessibility, now),
        SetupCheck("accessibility_whatsapp", whatsappAccessibility, now),
        SetupCheck("accessibility_media", mediaAccessibility, now),
        // Kept for stored-check compatibility: true only when every
        // dedicated service is on, never when just one of them is.
        SetupCheck(
            "accessibility",
            settingsAccessibility && whatsappAccessibility && mediaAccessibility,
            now,
        ),
        SetupCheck("notifications", notifications, now),
        SetupCheck("exact_alarms", exactAlarms, now),
        SetupCheck("battery", batteryExempt, now),
        SetupCheck("overlay", overlay, now),
        SetupCheck("device_owner", owner, now),
        SetupCheck("accounts", accountsReady, now),
    )
}

/**
 * Desired state = the switch direction this app owns (its preference or
 * manual restriction source). This is intentionally separate from the
 * real active state: losing Device Owner/Accessibility must not flip the
 * switch or make it impossible to turn the protection off.
 */
internal fun protectionDesiredState(
    context: Context,
    preferences: SharedPreferences,
    protection: Protection,
    ignoreLauncherProfile: Boolean = false,
): Boolean {
    // Inside a launcher mode a profiled protection shows its
    // launcher-only value; the regular value is untouched.
    if (!ignoreLauncherProfile && LauncherSettingsProfile.isProfiled(protection) &&
        ManulHomeLauncher.isActive(preferences)
    ) {
        LauncherSettingsProfile.override(preferences, protection.id)?.let { return it }
    }
    if (protection.id == "block_app_stop_settings") {
        return AppStopBlock.isEnabled(preferences)
    }
    if (protection.id == FactoryResetBlockSync.PROTECTION_KEY) {
        // One switch with the Accessibility guard: either key (or a
        // Manul restriction source) being on means the switch is on.
        return FactoryResetBlockSync.desired(context, preferences)
    }
    if (preferences.contains(protection.id)) {
        return preferences.getBoolean(protection.id, false)
    }
    return when (protection.id) {
        // Legacy installs enabled these before a desired-state preference
        // existed; their snapshot/policy is the evidence of intent.
        "camera" -> preferences.contains("camera_restore_disabled")
        "frp" -> protectionIsActive(
            context,
            context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager,
            protection,
        )
        "wifi_lock" -> runCatching {
            SettingPolicyEnforcementManager.isManualRestrictionEnabled(
                context, UserManager.DISALLOW_CONFIG_WIFI,
            )
        }.getOrDefault(false)
        "mobile_networks" -> mobileNetworkSettingsEnabled(
            context,
            context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager,
        )
        else -> protection.restriction?.let { restriction ->
            runCatching {
                SettingPolicyEnforcementManager.isManualRestrictionEnabled(
                    context, restriction,
                )
            }.getOrDefault(false)
        } ?: false
    }
}

/**
 * A Stage Five guard is only truly active when its switch is on AND the
 * enforcement it depends on is present: its own Accessibility service
 * (keyword = Media service, Settings guards = Settings service), a
 * non-empty keyword list for the keyword guard, and Device Owner for the
 * status bar. settings_owner_hidden reports the real hidden state.
 */
internal fun stageFiveProtectionIsActive(
    context: Context,
    preferences: SharedPreferences,
    rule: StageFiveGuardRule,
): Boolean {
    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE)
        as DevicePolicyManager
    if (rule.id == "reset_options") {
        // Same switch as factory_reset: active when the unified switch
        // is on and either layer really enforces (Accessibility guard
        // or the Device Owner restriction).
        if (!FactoryResetBlockSync.desired(context, preferences)) return false
        return FactoryResetBlockSync.accessibilityActive(context) ||
            runCatching {
                (context.getSystemService(Context.USER_SERVICE) as UserManager)
                    .hasUserRestriction(FactoryResetBlockSync.RESTRICTION)
            }.getOrDefault(false)
    }
    if (!preferences.getBoolean(rule.preferenceKey, rule.defaultEnabled)) return false
    return when (rule.id) {
        "status_bar" -> dpm.isDeviceOwnerApp(context.packageName)
        "settings_owner_hidden" -> dpm.isDeviceOwnerApp(context.packageName) &&
            runCatching {
                dpm.isApplicationHidden(manulAdminComponent(context), "com.android.settings")
            }.getOrDefault(false)
        "on_screen_keyword" ->
            preferences.getStringSet("guard_keywords", emptySet()).orEmpty()
                .any { it.isNotBlank() } &&
                isManulAccessibilityServiceEnabled(
                    context, MediaAndKeywordAccessibilityService::class.java,
                )
        else -> isManulAccessibilityServiceEnabled(
            context, SettingsAndShadeAccessibilityService::class.java,
        )
    }
}

/**
 * Real active state, never the preference alone. For camera/capture the
 * platform state includes other admins: that is reported as active here
 * while protectionDesiredState stays off, so the row can say "still
 * active from another source" instead of pretending Manul owns it.
 */
internal fun protectionIsActive(
    context: Context,
    devicePolicyManager: DevicePolicyManager,
    protection: Protection,
): Boolean {
    val prefs = (context.applicationContext as ManulApplication).securePreferences
    val admin = manulAdminComponent(context)
    val isDeviceOwner = devicePolicyManager.isDeviceOwnerApp(context.packageName)
    fun manualRestriction(restriction: String): Boolean = runCatching {
        SettingPolicyEnforcementManager.isManualRestrictionEnabled(context, restriction)
    }.getOrDefault(false)
    fun actualRestriction(restriction: String): Boolean = isDeviceOwner && runCatching {
        devicePolicyManager.getUserRestrictions(admin).getBoolean(restriction, false)
    }.getOrDefault(false)

    if (protection in stageSevenProtections) {
        if (!prefs.getBoolean(protection.id, false)) return false
        val whatsappRule = protection.id == ParentalControlPreferences.WHATSAPP_CHANNELS ||
            protection.id == ParentalControlPreferences.WHATSAPP_STATUS
        val requiredService = if (whatsappRule) {
            WhatsAppGuardAccessibilityService::class.java
        } else {
            MediaAndKeywordAccessibilityService::class.java
        }
        return isManulAccessibilityServiceEnabled(context, requiredService)
    }
    if (protection.id == "block_app_stop_settings") {
        return AppStopBlock.isActive(context, prefs)
    }
    if (protection.id == "password_change") {
        // Really active only while a master password exists to verify
        // against; without one the gate deliberately lets entry through
        // instead of locking the admin out.
        return prefs.getBoolean("password_change", false) &&
            PasswordManager(EncryptedPasswordStore(prefs)).hasMasterPassword
    }
    if (protection.id in setOf("disable_archive", "force_stop_clear", "open_app")) {
        return prefs.getBoolean(protection.id, false) &&
            isManulAccessibilityServiceEnabled(
                context, SettingsAndShadeAccessibilityService::class.java,
            )
    }
    if (protection.id == FactoryResetBlockSync.PROTECTION_KEY) {
        // Real active state of the unified switch: the Android
        // restriction (whoever holds it) or the Accessibility guard
        // actually running. Desired state stays separate.
        val restrictionActive = runCatching {
            (context.getSystemService(Context.USER_SERVICE) as UserManager)
                .hasUserRestriction(FactoryResetBlockSync.RESTRICTION)
        }.getOrDefault(false)
        val guardActive = FactoryResetBlockSync.desired(context, prefs) &&
            FactoryResetBlockSync.accessibilityActive(context)
        return restrictionActive || guardActive
    }
    return when (protection.id) {
        "wifi_lock" -> actualRestriction(UserManager.DISALLOW_CONFIG_WIFI) &&
            !(context.applicationContext.getSystemService(Context.WIFI_SERVICE)
                as WifiManager).isWifiEnabled
        "mobile_data" -> {
            if (!prefs.getBoolean("mobile_data", false)) {
                false
            } else {
                val telephony = context.getSystemService(Context.TELEPHONY_SERVICE)
                    as? android.telephony.TelephonyManager
                val dataEnabled = runCatching { telephony?.isDataEnabled }.getOrNull()
                // Data verifiably on = not active, whatever the switch
                // says. Unknown (no telephony) falls back to the guard
                // actually being present.
                dataEnabled != true && isManulAccessibilityServiceEnabled(
                    context, SettingsAndShadeAccessibilityService::class.java,
                )
            }
        }
        "mobile_networks" ->
            actualRestriction(UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS)
        "auto_rotate" -> AutoRotateBlock.isActive(context, prefs)
        "backup_service" -> isDeviceOwner && runCatching {
            !devicePolicyManager.isBackupServiceEnabled(admin)
        }.getOrDefault(false)
        "watermark" -> prefs.getBoolean("watermark", false) &&
            Settings.canDrawOverlays(context)
        "auto_time" -> Settings.Global.getInt(
            context.contentResolver, Settings.Global.AUTO_TIME, 0,
        ) == 1 && (manualRestriction(UserManager.DISALLOW_CONFIG_DATE_TIME) ||
            actualRestriction(UserManager.DISALLOW_CONFIG_DATE_TIME))
        "auto_timezone" -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            Settings.Global.getInt(
                context.contentResolver, Settings.Global.AUTO_TIME_ZONE, 0,
            ) == 1 && (manualRestriction(UserManager.DISALLOW_CONFIG_DATE_TIME) ||
                actualRestriction(UserManager.DISALLOW_CONFIG_DATE_TIME))
        "keyguard" -> prefs.getBoolean("keyguard", false) && isDeviceOwner
        "lockscreen_notifications" -> prefs.getBoolean(
            "lockscreen_notifications", false,
        ) && isDeviceOwner && runCatching {
            val requiredFlags = lockscreenNotificationFlags()
            devicePolicyManager.getKeyguardDisabledFeatures(admin) and requiredFlags ==
                requiredFlags
        }.getOrDefault(false)
        "microphone" -> prefs.getBoolean("microphone", false) &&
            manualRestriction(UserManager.DISALLOW_UNMUTE_MICROPHONE) &&
            (context.getSystemService(Context.AUDIO_SERVICE)
                as android.media.AudioManager).isMicrophoneMute
        "camera" -> runCatching {
            devicePolicyManager.getCameraDisabled(null)
        }.getOrDefault(false)
        "screen_capture", "third_party_capture" -> runCatching {
            devicePolicyManager.getScreenCaptureDisabled(null)
        }.getOrDefault(false)
        "incoming_calls" -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            prefs.getBoolean("incoming_calls", false) &&
            context.getSystemService(android.app.role.RoleManager::class.java)
                .isRoleHeld(android.app.role.RoleManager.ROLE_CALL_SCREENING)
        "nfc" -> {
            if (!prefs.getBoolean("nfc", false)) {
                false
            } else if (Build.VERSION.SDK_INT >= 35) {
                manualRestriction(
                    UserManager.DISALLOW_NEAR_FIELD_COMMUNICATION_RADIO,
                ) || actualRestriction(
                    UserManager.DISALLOW_NEAR_FIELD_COMMUNICATION_RADIO,
                )
            } else {
                manualRestriction(UserManager.DISALLOW_OUTGOING_BEAM) &&
                    isManulAccessibilityServiceEnabled(
                        context, SettingsAndShadeAccessibilityService::class.java,
                    )
            }
        }
        "frp" -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && isDeviceOwner) {
                try {
                    devicePolicyManager.getFactoryResetProtectionPolicy(admin)
                        ?.isFactoryResetProtectionEnabled == true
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
                (!isDeviceOwner && !devicePolicyManager.isProfileOwnerApp(context.packageName))
            ) {
                false
            } else {
                try {
                    val policy = devicePolicyManager.wifiSsidPolicy
                    policy?.policyType ==
                        WifiSsidPolicy.WIFI_SSID_POLICY_TYPE_ALLOWLIST &&
                        policy.ssids.map { String(it.bytes, Charsets.UTF_8) }.toSet() ==
                        prefs.getStringSet("allowed_wifi_ssids", emptySet()).orEmpty()
                } catch (error: SecurityException) {
                    android.util.Log.w("ManulPolicy", "Cannot read Wi-Fi SSID policy", error)
                    false
                }
            }
        }
        else -> protection.restriction?.let { restriction ->
            // Real Android state for this user, whoever holds it. The
            // old manual-source check hid a restriction that stayed
            // enforced after turn-off (legacy application, another Manul
            // source, or another administrator) and could also report
            // active from the ledger alone. Desired state stays
            // separate, so the row can say "switch off, still active
            // from another source" with a working turn-off action.
            runCatching {
                (context.getSystemService(Context.USER_SERVICE) as UserManager)
                    .hasUserRestriction(restriction)
            }.getOrDefault(false)
        } ?: false
    }
}

private fun mobileNetworkSettingsEnabled(context: Context, devicePolicyManager: DevicePolicyManager): Boolean {
    // Desired state of the mobile_networks switch (our source), not the
    // combined platform restriction another source may also be holding.
    val preferences = (context.applicationContext as ManulApplication).securePreferences
    if (preferences.contains("mobile_networks")) {
        return preferences.getBoolean("mobile_networks", false)
    }
    return runCatching {
        SettingPolicyEnforcementManager.isManualRestrictionEnabled(
            context, UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS,
        )
    }.getOrDefault(false)
}

private fun setRestriction(
    context: Context,
    devicePolicyManager: DevicePolicyManager,
    adminComponent: ComponentName,
    restriction: String,
    enabled: Boolean,
) {
    if (enabled) {
        SettingPolicyEnforcementManager.setManualRestriction(context, restriction, true)
    } else {
        // Turning a restriction switch off releases every Manul source
        // (manual/preset/remote), not only the manual one: a stale
        // preset/remote entry must not keep e.g. location blocked after
        // the user cancelled the block. Ownership ledger is cleared by
        // reconcile only after Android confirms the clear.
        SettingPolicyEnforcementManager.clearRestrictionFromAllManulSources(context, restriction)
        if (restriction == UserManager.DISALLOW_CONFIG_LOCATION) {
            // Restore location itself: services back on as owner and the
            // location runtime permissions re-granted, so cancelling the
            // block really unblocks location.
            runCatching { grantRuntimePermissionsIfOwner(context) }
            runCatching {
                if (devicePolicyManager.isDeviceOwnerApp(context.packageName) ||
                    devicePolicyManager.isProfileOwnerApp(context.packageName)
                ) {
                    devicePolicyManager.setLocationEnabled(adminComponent, true)
                }
            }
        }
    }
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
    onQuickPreferences: () -> Unit,
    onPasswords: () -> Unit,
    onFavorites: () -> Unit,
    onUpdates: () -> Unit,
    onRevealProtectionList: () -> Unit,
    onInfo: () -> Unit,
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
                // Password shortcut and info remain lightweight, without framed tiles.
                IconButton(
                    onClick = onPasswords,
                    modifier = Modifier
                        .controllerActivation(onPasswords)
                        .focusRing()
                        .focusable(),
                ) {
                    Icon(
                        Icons.Default.Lock,
                        contentDescription = if (hebrew) "סיסמאות" else "Passwords",
                        tint = ManulPalette.danger,
                    )
                }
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
                        Text(
                            if (hebrew) "נספרות רק הגנות שמצב האכיפה שלהן אומת." else
                                "Only protections with verified enforcement are counted.",
                            style = MaterialTheme.typography.labelSmall,
                            color = ManulPalette.steelLight,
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

            // Manul's own visual language: two compact, asymmetrical action
            // panels with the Navy & Steel palette. This is intentionally
            // not modeled on Switch's layouts or visual assets.
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ManulHomeActionCard(
                    title = if (hebrew) "הגדרות" else "Settings",
                    subtitle = if (hebrew) "כל אפשרויות הניהול" else "Management options",
                    vectorIcon = Icons.Default.Settings,
                    onClick = onPreferences,
                    modifier = Modifier.weight(1f),
                )
                ManulHomeActionCard(
                    title = strings.favorites,
                    subtitle = strings.favoritesDescription,
                    vectorIcon = Icons.Default.Star,
                    onClick = onFavorites,
                    modifier = Modifier.weight(1f),
                )
            }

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
private fun ManulHomeActionCard(
    title: String,
    subtitle: String,
    vectorIcon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier
            .heightIn(min = 118.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .controllerActivation(onClick)
            .focusRing()
            .focusable(),
        colors = CardDefaults.cardColors(
            containerColor = ManulPalette.surface.copy(alpha = 0.96f),
        ),
        shape = RoundedCornerShape(
            topStart = 22.dp,
            topEnd = 10.dp,
            bottomEnd = 22.dp,
            bottomStart = 10.dp,
        ),
        border = BorderStroke(1.dp, ManulPalette.steel.copy(alpha = 0.72f)),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier.size(38.dp)
                    .background(
                        ManulPalette.primaryContainer.copy(alpha = 0.82f),
                        RoundedCornerShape(11.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    vectorIcon,
                    contentDescription = null,
                    tint = ManulPalette.steelLight,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    color = ManulPalette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = ManulPalette.secondaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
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
            Icon(categoryIcon(category.id), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column {
                Text(category.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2)
                Text(category.subtitle, style = MaterialTheme.typography.bodySmall, maxLines = 2)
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
private fun Protection.matchesProtectionQuery(query: String): Boolean {
    val cleaned = query.trim()
    if (cleaned.isEmpty()) return true
    return sequenceOf(id, title, titleHe, description, descriptionHe)
        .any { it.contains(cleaned, ignoreCase = true) }
}

@Composable
private fun ProtectionSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    hebrew: Boolean,
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        placeholder = {
            Text(if (hebrew) "חיפוש הגנה לפי שם או תיאור" else "Search protections by name or description")
        },
        trailingIcon = {
            if (query.isNotBlank()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier.focusRing().focusable().controllerActivation {
                        onQueryChange("")
                    },
                ) {
                    Text(
                        "×",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
    )
}

@Composable
private fun CategoryOneScreen(
    strings: UiStrings,
    protections: List<Protection>,
    hebrew: Boolean,
    protectionStates: Map<String, Boolean>,
    protectionDesiredStates: Map<String, Boolean>,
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
    var protectionQuery by rememberSaveable { mutableStateOf("") }
    // FRP lives in its own bottom category with the switch inside its
    // screen; listing the Protection row here too would duplicate it.
    val listedProtections = protections.filterNot { it.id == "frp" }
    val visibleProtections = listedProtections.filter { it.matchesProtectionQuery(protectionQuery) }
    PageShell(strings.categoryOneTitle, strings.back, onBack) {
        ProtectionSearchField(
            query = protectionQuery,
            onQueryChange = { protectionQuery = it },
            hebrew = hebrew,
        )
        if (protectionQuery.isNotBlank() && visibleProtections.isEmpty()) {
            Text(
                if (hebrew) "לא נמצאה הגנה מתאימה. נסו מילה אחרת." else "No matching protection. Try another word.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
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
        visibleProtections.forEach { protection ->
            val isFavorite = favoriteStates[protection.id] == true
            ProtectionSettingRow(
                strings = strings,
                protection = protection,
                hebrew = hebrew,
                enabled = protectionDesiredStates[protection.id] == true,
                active = protectionStates[protection.id] == true,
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
    protectionDesiredStates: Map<String, Boolean>,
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
    var protectionQuery by rememberSaveable { mutableStateOf("") }
    // FRP stays here in Settings exactly as before; it is removed
    // only from the home screen (and favorites).
    val visibleProtections = protections.filter { it.matchesProtectionQuery(protectionQuery) }
    PageShell(title, strings.back, onBack) {
        ProtectionSearchField(
            query = protectionQuery,
            onQueryChange = { protectionQuery = it },
            hebrew = hebrew,
        )
        if (protectionQuery.isNotBlank() && visibleProtections.isEmpty()) {
            Text(
                if (hebrew) "לא נמצאה הגנה מתאימה. נסו מילה אחרת." else "No matching protection. Try another word.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            if (hebrew) "הבקרות דורשות בעל מכשיר. זמינות ואכיפה תלויות ב-Android וביצרן." else
                "Controls require Device Owner. Availability and enforcement depend on Android and the manufacturer.",
        )
        Text(strings.protectionCount(protections.count { protectionStates[it.id] == true }, protections.size))
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
        if (onAccessibility == null) {
            Text(
                if (hebrew) "חסימת שיחות נכנסות אינה נתמכת במדיניות בעל מכשיר רגילה." else
                    "Blocking incoming calls is not supported by standard Device Owner policy.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        visibleProtections.forEach { protection ->
            val favorite = favoriteStates[protection.id] == true
            ProtectionSettingRow(
                strings = strings,
                protection = protection,
                hebrew = hebrew,
                enabled = protectionDesiredStates[protection.id] == true,
                active = protectionStates[protection.id] == true,
                favorite = favorite,
                checkboxMode = checkboxMode,
                controlsOnRight = controlsOnRight,
                allowedSsidCount = null,
                onToggle = { onToggle(protection, it) },
                onFavorite = { onFavorite(protection, !favorite) },
                onManageAllowlist = null,
                onConfigure = if (protection.id == "frp") onFrpSettings else null,
            )
            if (protection.id == "nfc" && protectionDesiredStates[protection.id] == true &&
                Build.VERSION.SDK_INT < 35
            ) {
                val nfcRadioOn = runCatching {
                    android.nfc.NfcAdapter.getDefaultAdapter(context)?.isEnabled
                }.getOrNull() == true
                if (!isManulAccessibilityServiceEnabled(
                        context, SettingsAndShadeAccessibilityService::class.java,
                    )
                ) {
                    Text(
                        if (hebrew) "שירות הנגישות אינו פעיל; ההגנה החלקית על הגדרות NFC אינה זמינה." else
                            "The Accessibility service is off; the partial NFC settings guard is unavailable.",
                        color = MaterialTheme.colorScheme.error,
                    )
                } else if (nfcRadioOn) {
                    Text(
                        if (hebrew) "רכיב ה-NFC עדיין דולק; בגרסת Android זו החסימה חלקית בלבד." else
                            "The NFC radio is still on; on this Android version the block is only partial.",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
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
    protectionDesiredStates: Map<String, Boolean>,
    favoriteStates: Map<String, Boolean>,
    checkboxMode: Boolean,
    controlsOnRight: Boolean,
    error: String?,
    onBack: () -> Unit,
    onBrowser: () -> Unit,
    onBrowserSites: () -> Unit,
    onToggle: (Protection, Boolean) -> Unit,
    onFavorite: (Protection, Boolean) -> Unit,
) {
    PageShell(if (hebrew) "התקנה והסרת אפליקציות" else "App installation and removal", strings.back, onBack) {
        ManulButton(if (hebrew) "דפדפן מנעול (Whitelist בלבד)" else "Manul Browser (allowlist only)", onBrowser, Modifier.fillMaxWidth(), icon = Icons.Default.Home)
        ManulButton(if (hebrew) "ניהול אתרים מותרים" else "Manage allowed sites", onBrowserSites, Modifier.fillMaxWidth(), icon = Icons.Default.Shield)
        val context = LocalContext.current
        Text(
            if (hebrew) "החסימות תלויות בשירותי הנגישות של WhatsApp ומדיה. הזיהוי מקומי ולפי המידע שהאפליקציות חושפות; הוא אינו מובטח."
            else "Blocking depends on the WhatsApp and Media accessibility services. Detection is local and limited to information exposed by apps; it is not guaranteed.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ManulButton(if (hebrew) "פתיחת הגדרות נגישות" else "Open accessibility settings", {
            if (!startActivityChecked(
                    context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                )
            ) {
                android.widget.Toast.makeText(
                    context,
                    if (hebrew) "לא ניתן לפתוח את הגדרות הנגישות."
                    else "Could not open Accessibility settings.",
                    android.widget.Toast.LENGTH_LONG,
                ).show()
            }
        }, Modifier.fillMaxWidth())
        Text(strings.protectionCount(appInstallProtections.count { protectionStates[it.id] == true }, appInstallProtections.size))
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
        appInstallProtections.forEach { protection ->
            val favorite = favoriteStates[protection.id] == true
            ProtectionSettingRow(
                strings = strings,
                protection = protection,
                hebrew = hebrew,
                enabled = protectionDesiredStates[protection.id] == true,
                active = protectionStates[protection.id] == true,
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
    protectionDesiredStates: Map<String, Boolean>,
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
                enabled = protectionDesiredStates[protection.id] == true,
                active = protectionStates[protection.id] == true,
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
    // enabled = desired switch direction; active = really enforced now.
    enabled: Boolean,
    active: Boolean = enabled,
    favorite: Boolean,
    checkboxMode: Boolean,
    controlsOnRight: Boolean,
    allowedSsidCount: Int?,
    onToggle: (Boolean) -> Unit,
    onFavorite: () -> Unit,
    onManageAllowlist: (() -> Unit)?,
    onConfigure: (() -> Unit)? = null,
) {
    val title = if (hebrew) protection.titleHe else protection.title
    val description = if (hebrew) protection.descriptionHe else protection.description
    var detailsExpanded by remember(protection.id) { mutableStateOf(false) }
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val controlAtStart = controlsOnRight == isRtl
    // Unavailable protections cannot be turned on, but a legacy on-state
    // can always be turned off.
    val controlEnabled = protection.available || enabled
    val control: @Composable () -> Unit = {
        if (checkboxMode) {
            Checkbox(
                checked = enabled,
                onCheckedChange = onToggle,
                enabled = controlEnabled,
                modifier = Modifier.focusRing().focusable(),
            )
        } else {
            Switch(
                checked = enabled,
                onCheckedChange = onToggle,
                enabled = controlEnabled,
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
                        maxLines = if (detailsExpanded) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (description.length > 110) {
                        TextButton(
                            onClick = { detailsExpanded = !detailsExpanded },
                            modifier = Modifier.controllerActivation {
                                detailsExpanded = !detailsExpanded
                            }.focusRing(),
                        ) {
                            Text(
                                if (detailsExpanded) {
                                    if (hebrew) "פחות פרטים" else "Less details"
                                } else {
                                    if (hebrew) "פרטים נוספים" else "More details"
                                },
                            )
                        }
                    }
                }
                if (protection.id != "frp") IconButton(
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
            if (protection.id == "frp" && onConfigure != null) {
                ManulButton(
                    if (hebrew) "הגדרת חשבונות FRP מורשים" else "Configure authorized FRP accounts",
                    onClick = onConfigure,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Text(
                when {
                    !protection.available && enabled -> if (hebrew) {
                        "ההגנה אינה נתמכת בגרסת Android זו; אפשר לכבות את המתג כדי לבטל הגדרה ישנה."
                    } else {
                        "This protection is unavailable on this Android version; turn it off to clear a legacy setting."
                    }
                    !protection.available -> if (hebrew) {
                        "לא נתמך בגרסת Android זו"
                    } else {
                        "Not supported on this Android version"
                    }
                    enabled && active -> strings.enabled
                    enabled && !active -> if (hebrew) {
                        "המתג מופעל, אך ההגנה אינה פעילה בפועל"
                    } else {
                        "Switch on, but not actually active"
                    }
                    !enabled && active -> if (hebrew) {
                        "המתג כבוי, אך ההגבלה עדיין פעילה ממקור אחר"
                    } else {
                        "Switch off, but still active from another source"
                    }
                    else -> strings.notEnabled
                },
                style = MaterialTheme.typography.labelSmall,
                color = when {
                    !protection.available || enabled != active ->
                        MaterialTheme.colorScheme.error
                    enabled && active -> ManulGreen
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            if (!enabled && active) {
                // Turning off must remain reachable even when our switch
                // is already off and something else holds the restriction.
                ManulButton(
                    if (hebrew) "כיבוי ההגבלה" else "Turn restriction off",
                    onClick = { onToggle(false) },
                )
            }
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
    error: String?,
    onBack: () -> Unit,
    onAdd: (String) -> Boolean,
    onRemove: (String) -> Boolean,
) {
    var ssid by remember { mutableStateOf("") }
    PageShell(strings.wifiAllowlistTitle, strings.back, onBack) {
        Text(strings.wifiAllowlistDescription, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (error != null) {
            Text(error, color = MaterialTheme.colorScheme.error)
        }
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
                    // Clear the input only when the edit really applied;
                    // on failure the error above explains and the text
                    // stays for correction.
                    if (cleaned.isNotEmpty() && onAdd(cleaned)) {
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
                colors = manulCardColors(), shape = ManulShapes.medium,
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
private fun QuickPreferencesScreen(
    strings: UiStrings,
    darkMode: Boolean,
    checkboxMode: Boolean,
    hebrew: Boolean,
    controlsOnRight: Boolean,
    onControlsOnRight: (Boolean) -> Unit,
    onDarkMode: (Boolean) -> Unit,
    onCheckboxMode: (Boolean) -> Unit,
    onHebrew: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    // Top gear only: the small appearance/language items. Nothing is
    // removed -- all of these also remain in the full Settings below.
    val context = LocalContext.current
    val preferences = (context.applicationContext as ManulApplication).securePreferences
    var bootMessage by remember { mutableStateOf(preferences.getBoolean("boot_message", false)) }
    var autoCloseUi by remember { mutableStateOf(preferences.getBoolean("auto_close_ui", false)) }
    PageShell(if (hebrew) "העדפות" else "Preferences", strings.back, onBack) {
        ToggleRow(strings.darkTheme, strings.darkThemeDescription, darkMode, checkboxMode, controlsOnRight, onDarkMode)
        ToggleRow(strings.checkboxMode, strings.checkboxModeDescription, checkboxMode, checkboxMode, controlsOnRight, onCheckboxMode)
        ToggleRow(strings.hebrew, strings.hebrewDescription, hebrew, checkboxMode, controlsOnRight, onHebrew)
        ToggleRow(strings.controlsOnRight, strings.controlsOnRightDescription, controlsOnRight, checkboxMode, controlsOnRight, onControlsOnRight)
        ToggleRow(
            if (hebrew) "סגור ממשק 'מנעול' אוטומטית ביציאה" else "Automatically close the Manul interface on exit",
            if (hebrew) "מסיר את הממשק מהיישומים האחרונים כשעוברים לאפליקציה אחרת; שירותי הרקע אינם נסגרים." else "Removes the interface from Recents when switching apps; background services are not stopped.",
            autoCloseUi, checkboxMode, controlsOnRight,
        ) {
            autoCloseUi = it
            preferences.edit().putBoolean("auto_close_ui", it).apply()
        }
        ToggleRow(
            if (hebrew) "הודעה לאחר אתחול" else "Message after reboot",
            if (hebrew) "הצגת הודעה קצרה לאחר הפעלת המכשיר מחדש." else "Show a brief message after the device restarts.",
            bootMessage, checkboxMode, controlsOnRight,
        ) {
            bootMessage = it
            preferences.edit().putBoolean("boot_message", it).apply()
        }
        Text(strings.noMotion, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PreferencesScreen(
    strings: UiStrings,
    hebrew: Boolean,
    categories: List<Category>,
    onCategory: (Category) -> Unit,
    onSetup: () -> Unit,
    onDeviceHealth: () -> Unit,
    onInstallationManagement: () -> Unit,
    onBack: () -> Unit,
) {
    var categoryQuery by rememberSaveable { mutableStateOf("") }
    // Search is intentionally scoped to category names/descriptions for
    // this first pass; it does not pretend to search individual policies.
    val query = categoryQuery.trim()
    val visibleCategories = categories
        .filterNot { it.id == "updates" }
        .filter { category ->
            query.isBlank() ||
                category.title.contains(query, ignoreCase = true) ||
                category.subtitle.contains(query, ignoreCase = true) ||
                category.id.contains(query, ignoreCase = true)
        }
    val installationTitle = if (hebrew) "כל ההרשאות והגדרות החובה" else "All required permissions & settings"
    val installationSubtitle = if (hebrew) {
        "בדיקת הרשאות מערכת, ניהול והרשאות של מנעול, שחזור מלא ופתיחת אשף התקנה."
    } else {
        "Review system permissions, Manul administration, full restore and the setup wizard."
    }
    val healthTitle = if (hebrew) "תקינות המכשיר" else "Device health"
    val healthSubtitle = if (hebrew) "בדיקת תקינות המכשיר." else "Device health check."
    val showInstallation = query.isBlank() ||
        installationTitle.contains(query, ignoreCase = true) ||
        installationSubtitle.contains(query, ignoreCase = true) ||
        "permissions installation setup restore".contains(query, ignoreCase = true) ||
        "הרשאות התקנה אשף שחזור".contains(query, ignoreCase = true)
    val showHealth = query.isBlank() ||
        healthTitle.contains(query, ignoreCase = true) ||
        healthSubtitle.contains(query, ignoreCase = true) ||
        "device health".contains(query, ignoreCase = true) ||
        "מכשיר תקינות".contains(query, ignoreCase = true)

    PageShell(if (hebrew) "הגדרות" else "Settings", strings.back, onBack, compact = true) {
        OutlinedTextField(
            value = categoryQuery,
            onValueChange = { categoryQuery = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            placeholder = {
                Text(if (hebrew) "חיפוש קטגוריית הגדרות" else "Search settings categories")
            },
            trailingIcon = {
                if (categoryQuery.isNotBlank()) {
                    IconButton(
                        onClick = { categoryQuery = "" },
                        modifier = Modifier.focusRing().focusable().controllerActivation {
                            categoryQuery = ""
                        },
                    ) {
                        Text(
                            "×",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
        )
        if (visibleCategories.isEmpty() && !showInstallation && !showHealth) {
            Text(
                if (hebrew) "לא נמצאה קטגוריה מתאימה. נסו מילה אחרת." else "No matching category. Try another word.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        visibleCategories.forEach { category ->
            ManulCard(
                title = category.title,
                subtitle = category.subtitle,
                icon = category.icon,
                vectorIcon = categoryIcon(category.id),
                onClick = { onCategory(category) },
            )
        }
        if (showInstallation) {
            ManulCard(
                title = installationTitle,
                subtitle = installationSubtitle,
                icon = "⌁",
                vectorIcon = Icons.Default.Build,
                onClick = onInstallationManagement,
            )
        }
        if (showHealth) {
            ManulCard(
                title = healthTitle,
                subtitle = healthSubtitle,
                icon = "✓",
                vectorIcon = Icons.Default.Shield,
                onClick = onDeviceHealth,
            )
        }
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
    val recentDns by dnsLogFlow.collectAsStateWithLifecycle(initialValue = emptyList())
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
        var weeklyCacheCleanup by remember {
            mutableStateOf(preferences.getBoolean(CacheCleanupWorker.PREF_WEEKLY_CACHE_CLEANUP, true))
        }
        ToggleRow(
            if (hebrew) "ניקוי מטמון אוטומטי שבועי" else "Weekly automatic cache cleanup",
            if (hebrew) {
                "פעם בשבוע, כשהמכשיר פנוי, נמחקים קבצי מטמון ישנים של מנעול עצמה (כמו עדכונים שהורדו). קבצים מהיום האחרון נשמרים. אנדרואיד לא מאפשרת למחוק מטמון של אפליקציות אחרות."
            } else {
                "Once a week, while the device is idle, Manul deletes its own stale cache files (such as downloaded updates). Files from the last day are kept. Android does not allow clearing other apps' caches."
            },
            weeklyCacheCleanup,
            preferences.getBoolean("checkbox_mode", false),
            preferences.getBoolean("controls_on_right", true),
        ) { enabled ->
            weeklyCacheCleanup = enabled
            preferences.edit().putBoolean(CacheCleanupWorker.PREF_WEEKLY_CACHE_CLEANUP, enabled).apply()
            if (enabled) CacheCleanupWorker.schedule(context) else CacheCleanupWorker.cancel(context)
        }
        Text(
            if (hebrew) "אישור VPN והגדרות אינם מעידים שהשירות פועל. נגישות מציגה הגדרות מופעלות, לא תקינות בפועל." else
                "VPN permission and settings do not prove the service is running. Accessibility indicates enabled settings, not service health.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SettingsBackupSection(app = app, preferences = preferences, hebrew = hebrew)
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
                Text(category.subtitle, style = MaterialTheme.typography.titleMedium)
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
    onOpenSettings: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ignoredDao = remember(app) { app.database.ignoredUpdateDao() }
    val ignoredUpdates by ignoredDao.observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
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
    var hiddenAppRecords by remember { mutableStateOf(emptyList<HiddenAppRecord>()) }
    var hiddenAppStatus by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        hiddenAppRecords = withContext(Dispatchers.IO) { manulHiddenAppRecords(context) }
    }
    var selfUpdateSelected by remember { mutableStateOf(false) }
    var selfUpdateSelectionTag by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(release?.tagName) {
        // Select a newly discovered self-update once; a rescan/recomposition
        // must not resurrect a selection the user already turned off.
        if (release?.hasUpdate == true && selfUpdateSelectionTag != release.tagName) {
            selfUpdateSelectionTag = release.tagName
            selfUpdateSelected = context.packageName !in ignoredPackages
        }
    }
    LaunchedEffect(context.packageName in ignoredPackages) {
        if (context.packageName in ignoredPackages) selfUpdateSelected = false
    }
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
            // Preserve the user's selection across partial/final scan
            // results: only newly discovered, non-ignored updates are
            // auto-selected; deselected known apps stay deselected.
            fun mergeSelection(newUpdates: List<AppUpdate>): Set<String> {
                val knownPackages = updateItems.mapTo(mutableSetOf()) { it.packageName }
                val newPackages = newUpdates.mapTo(mutableSetOf()) { it.packageName }
                val kept = selectedPackages.intersect(newPackages)
                val newlyFound = newPackages - knownPackages - ignoredPackages
                return (kept + newlyFound) - ignoredPackages
            }
            try {
                val result = withContext(Dispatchers.IO) {
                    UpdateCenterManager.scanInstalledApps(context, preferences) { partial ->
                        withContext(Dispatchers.Main) {
                            selectedPackages = mergeSelection(partial.updates)
                            updateItems = partial.updates
                            // Same count as the pending ring: ignored apps are
                            // not pending, so they must not inflate the number.
                            val pendingSoFar = partial.updates.count { it.packageName !in ignoredPackages }
                            scanStatus = if (hebrew) "נמצאו $pendingSoFar עדכונים; הסריקה נמשכת..."
                            else "Found $pendingSoFar updates; scan continuing..."
                        }
                    }
                }
                selectedPackages = mergeSelection(result.updates)
                updateItems = result.updates
                scanStatus = buildString {
                    // Match the pending ring exactly: ignored updates are
                    // listed separately, not counted as pending (14 vs 15).
                    val pendingCount = result.updates.count { it.packageName !in ignoredPackages }
                    val ignoredCount = result.updates.size - pendingCount
                    append(
                        when {
                            result.successfulSources == 0 ->
                                // A failed scan must not read as "no updates".
                                if (hebrew) "הסריקה לא הושלמה, ולכן לא ניתן לדעת אם יש עדכונים."
                                else "The scan did not complete, so updates cannot be determined."
                            result.sourceErrors.isNotEmpty() && pendingCount == 0 ->
                                if (hebrew) "לא נמצאו עדכונים במקורות שנסרקו, אבל חלק מהמקורות נכשלו."
                                else "No updates found in the sources that were scanned, but some sources failed."
                            hebrew -> "סריקת האפליקציות הסתיימה: $pendingCount עדכונים" +
                                if (ignoredCount > 0) " (ועוד $ignoredCount מוחרגים)." else "."
                            else -> "App source scan complete: $pendingCount updates" +
                                if (ignoredCount > 0) " (plus $ignoredCount ignored)." else "."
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

    val appCenterLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(appCenterLifecycleOwner, updatesDisabled, hebrew, release?.tagName) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                googleAccountConnected = preferences.getString(
                    UpdateCenterManager.GOOGLE_ACCOUNT_MODE,
                    UpdateCenterManager.MODE_ANONYMOUS,
                ) == UpdateCenterManager.MODE_GOOGLE
                // Returning from an installer/Settings: refresh once,
                // without disturbing a scan/install already running.
                if (!updatesDisabled && !scanBusy && !appUpdateBusy && !updateBusy &&
                    scanStatus.isNotBlank()
                ) {
                    runAppScan()
                }
            }
        }
        appCenterLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { appCenterLifecycleOwner.lifecycle.removeObserver(observer) }
    }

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
            } catch (error: CancellationException) {
                throw error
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
          var installSelfAfter = false
          try {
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
                } catch (error: CancellationException) {
                    throw error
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
            installSelfAfter = release?.hasUpdate == true && selfUpdateSelected &&
                context.packageName !in ignoredPackages
          } finally {
            // Busy/progress always clear, even on cancellation or an
            // unexpected failure outside the per-app handling.
            appUpdateProgress = emptyMap()
            appUpdateBusy = false
          }
          if (installSelfAfter) onInstallUpdate()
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
            } catch (error: CancellationException) {
                throw error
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
        if (googleBusy) return
        removeAccountConfirmStep = false
        googleBusy = true
        scope.launch {
            var credentialsRemoved = false
            try {
                withContext(NonCancellable) {
                    // Order matters: remove the stored credentials/token
                    // first, so a cookie-clearing failure can never leave
                    // a live token behind a "disconnected" UI. Cookies are
                    // cleared second and reported separately if they fail.
                    onRemoveGoogleAccount()
                    credentialsRemoved = true
                    googleAccountConnected = false
                    suspendCancellableCoroutine<Unit> { continuation ->
                        val cookies = CookieManager.getInstance()
                        cookies.removeAllCookies {
                            try {
                                cookies.flush()
                                if (continuation.isActive) continuation.resume(Unit)
                            } catch (error: Exception) {
                                if (continuation.isActive) {
                                    continuation.resumeWithException(error)
                                }
                            }
                        }
                    }
                }
                googleStatus = if (hebrew) {
                    "פרטי חשבון Google והאסימונים הוסרו."
                } else {
                    "Google account credentials and tokens were removed."
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                app.recordLog(
                    "ERROR",
                    "Could not remove Google account data (${error.javaClass.simpleName}).",
                )
                googleStatus = when {
                    credentialsRemoved && hebrew ->
                        "פרטי החשבון והאסימונים הוסרו, אך ניקוי העוגיות נכשל."
                    credentialsRemoved ->
                        "Account credentials and tokens were removed, but clearing cookies failed."
                    hebrew -> "הסרת החשבון נכשלה."
                    else -> "Could not remove the account."
                }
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
        onSettings = onOpenSettings,
        settingsDescription = if (hebrew) "הגדרות" else "Settings",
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
            val ignoredHiddenPackages = hiddenAppRecords.mapTo(mutableSetOf()) { it.packageName }
            ignoredUpdates.forEach { ignored ->
                val label = hiddenAppRecords.firstOrNull { it.packageName == ignored.packageName }?.label ?: try {
                    context.packageManager.getApplicationLabel(
                        context.packageManager.getApplicationInfo(
                            ignored.packageName,
                            android.content.pm.PackageManager.MATCH_ALL or
                                android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES,
                        ),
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
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(label, fontWeight = FontWeight.SemiBold)
                                if (ignored.packageName in ignoredHiddenPackages) HiddenAppBadge(hebrew)
                            }
                            Text(ignored.packageName, style = MaterialTheme.typography.bodySmall)
                        }
                        if (ignored.packageName in ignoredHiddenPackages) {
                            ManulButton(
                                if (hebrew) "הצגה" else "Unhide",
                                onClick = {
                                    scope.launch {
                                        try {
                                            withContext(Dispatchers.IO) {
                                                setManulApplicationHidden(
                                                    context,
                                                    ignored.packageName,
                                                    hidden = false,
                                                    label = label,
                                                    source = HiddenAppSources.MANUAL,
                                                )
                                            }
                                            hiddenAppRecords = withContext(Dispatchers.IO) {
                                                manulHiddenAppRecords(context)
                                            }
                                            hiddenAppStatus = if (hebrew) "האפליקציה מוצגת מחדש." else "The app is visible again."
                                        } catch (failure: Exception) {
                                            hiddenAppStatus = failure.localizedMessage
                                                ?: if (hebrew) "הצגת האפליקציה נכשלה." else "Unhiding failed."
                                        }
                                    }
                                },
                            )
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
            if (!updatesOnly && hiddenAppRecords.isNotEmpty()) {
                Text(
                    if (hebrew) "אפליקציות מוסתרות" else "Hidden apps",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                if (hiddenAppStatus.isNotBlank()) Text(hiddenAppStatus)
                hiddenAppRecords.forEach { record ->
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
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(record.label, fontWeight = FontWeight.SemiBold)
                                    HiddenAppBadge(hebrew)
                                }
                                Text(record.packageName, style = MaterialTheme.typography.bodySmall)
                            }
                            ManulButton(
                                if (hebrew) "הצגה" else "Unhide",
                                onClick = {
                                    scope.launch {
                                        try {
                                            withContext(Dispatchers.IO) {
                                                setManulApplicationHidden(
                                                    context,
                                                    record.packageName,
                                                    hidden = false,
                                                    label = record.label,
                                                    source = HiddenAppSources.MANUAL,
                                                )
                                            }
                                            hiddenAppRecords = withContext(Dispatchers.IO) {
                                                manulHiddenAppRecords(context)
                                            }
                                            hiddenAppStatus = if (hebrew) {
                                                "האפליקציה מוצגת מחדש."
                                            } else {
                                                "The app is visible again."
                                            }
                                        } catch (failure: Exception) {
                                            hiddenAppStatus = failure.localizedMessage
                                                ?: if (hebrew) "הצגת האפליקציה נכשלה." else "Unhiding failed."
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
            if (release?.hasUpdate == true && context.packageName !in ignoredPackages) {
                SelfUpdateAction(release, hebrew, updatesDisabled || updateBusy, downloadProgress, onInstallUpdate, updateStatus)
            }
            Card(
                border = CardDefaults.outlinedCardBorder(),
                colors = manulCardColors(), shape = ManulShapes.medium,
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

            if (updateStatus.isNotBlank() && release?.hasUpdate != true) {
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
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(update.appName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    if (update.hidden) HiddenAppBadge(hebrew)
                                }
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
    onSettings: (() -> Unit)? = null,
    settingsDescription: String = "Settings",
    compact: Boolean = false,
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
            if (onSettings != null) {
                IconButton(
                    onClick = onSettings,
                    modifier = Modifier.controllerActivation(onSettings).focusRing().focusable(),
                ) {
                    Icon(Icons.Default.Settings, contentDescription = settingsDescription)
                }
            }
        }
        Column(
            (if (scrollable) Modifier.fillMaxSize().verticalScroll(rememberScrollState()) else Modifier.fillMaxSize())
                .padding(if (compact) 12.dp else 18.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 14.dp),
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

        // One row per dedicated Accessibility service: each is approved
        // separately in Android Settings, so a single combined status
        // would claim guards are available when their service is off.
        PermissionRow(
            if (strings == HebrewStrings) "נגישות: הגדרות ומגירה" else "Accessibility: Settings & shade",
            statusText(strings, checked["accessibility_settings"]?.granted),
            strings.accessibilityOptional,
            onClick = { onOpenSettings(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
            actionLabel = strings.openSettings,
        )
        PermissionRow(
            if (strings == HebrewStrings) "נגישות: WhatsApp" else "Accessibility: WhatsApp",
            statusText(strings, checked["accessibility_whatsapp"]?.granted),
            strings.accessibilityOptional,
            onClick = { onOpenSettings(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
            actionLabel = strings.openSettings,
        )
        PermissionRow(
            if (strings == HebrewStrings) "נגישות: מדיה ומילות מפתח" else "Accessibility: Media & keywords",
            statusText(strings, checked["accessibility_media"]?.granted),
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
    icon: ImageVector? = null,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.controllerActivation(onClick).focusRing().focusable(),
        shape = ManulShapes.small,
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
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
    bootMessage: Boolean,
    onBootMessage: (Boolean) -> Unit,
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
    remoteManagementVisible: Boolean,
    onUpdateChannel: (UpdateChannel) -> Unit,
    onUpdatesDisabled: (Boolean) -> Unit,
    onCheckUpdates: () -> Unit,
    onInstallUpdate: () -> Unit,
    onNetFree: () -> Unit,
    onLogs: () -> Unit,
    onActiveNow: () -> Unit,
    onWhyBlocked: () -> Unit,
    onKioskStatus: () -> Unit,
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
        SelfUpdateAction(release, hebrew, updatesDisabled || updateBusy, downloadProgress, onInstallUpdate, updateStatus)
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
    if (remoteManagementVisible) {
        ManulButton(if (hebrew) "ניהול מרחוק" else "Remote management", onClick = onRemoteManagement, modifier = Modifier.fillMaxWidth())
    }
    ManulButton(if (hebrew) "מה פעיל עכשיו ולמה" else "What's active now and why", onClick = onActiveNow, modifier = Modifier.fillMaxWidth())
    ManulButton(if (hebrew) "למה זה חסום?" else "Why is this blocked?", onClick = onWhyBlocked, modifier = Modifier.fillMaxWidth())
    ManulButton(if (hebrew) "מצב קיוסק למנהל" else "Kiosk status for manager", onClick = onKioskStatus, modifier = Modifier.fillMaxWidth())

    ToggleRow(
        strings.updatesDisabled,
        strings.updatesDisabledDescription,
        updatesDisabled,
        checkboxMode,
        controlsOnRight,
        onUpdatesDisabled,
    )
    Text(
        if (updatesDisabled) {
            if (hebrew) "מצב עדכונים כרגע: כבוי — בדיקה והתקנה אוטומטית וידנית חסומות." else "Updates are OFF — automatic and manual checks/installs are blocked."
        } else {
            if (hebrew) "מצב עדכונים כרגע: פעיל — אפשר לבדוק ולהתקין עדכונים." else "Updates are ON — you can check and install updates."
        },
        style = MaterialTheme.typography.bodySmall,
        color = if (updatesDisabled) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
    )
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(strings.updateChannelTitle, fontWeight = FontWeight.SemiBold)
        Text(strings.updateChannelDescription, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            if (updateChannel == UpdateChannel.STABLE) {
                if (hebrew) "הערוץ הפעיל כרגע: יציב — מקבל גרסאות שפורסמו כיציבות." else "Currently selected: Stable — receives stable releases."
            } else {
                if (hebrew) "הערוץ הפעיל כרגע: גרסאות בדיקה מוקדמות — עשויות להכיל שינויים שעדיין בבדיקה." else "Currently selected: Prerelease — may contain changes still under testing."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ManulButton(
                if (updateChannel == UpdateChannel.STABLE && hebrew) "✓ יציב (נבחר)" else strings.stableChannel,
                onClick = { onUpdateChannel(UpdateChannel.STABLE) },
                modifier = Modifier.weight(1f),
                enabled = updateChannel != UpdateChannel.STABLE,
            )
            ManulButton(
                if (updateChannel == UpdateChannel.PREBUILD && hebrew) "✓ בדיקה מוקדמת (נבחר)" else strings.prebuildChannel,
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
    if (updateStatus.isNotBlank() && release?.hasUpdate != true) {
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
    ToggleRow(
        if (hebrew) "הודעה לאחר אתחול" else "Message after reboot",
        if (hebrew) "הצגת הודעה קצרה לאחר הפעלת המכשיר מחדש." else "Show a brief message after the device restarts.",
        bootMessage,
        checkboxMode,
        controlsOnRight,
        onBootMessage,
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
    status: String = "",
) {
    Button(onClick = onInstall, enabled = !disabled, modifier = Modifier.fillMaxWidth()) {
        Text(if (hebrew) "הורד והתקן עדכון (v${release.versionName})" else "Download and install update (v${release.versionName})")
    }
    if (status.isNotBlank()) {
        Text(
            status,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
    hebrew: Boolean,
    checkboxMode: Boolean,
    controlsOnRight: Boolean,
    onBack: () -> Unit,
    onClear: () -> Unit,
) {
    val context = LocalContext.current
    var errorReportsConsent by remember { mutableStateOf(ErrorReporting.consent(context)) }
    var pendingErrorReports by remember { mutableStateOf(ErrorReporting.pendingCount(context)) }
    PageShell(strings.logsTitle, strings.back, onBack) {
        Text(strings.logsDescription, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ToggleRow(
            if (hebrew) "שליחת לוג שגיאות אוטומטית" else "Automatic error log sending",
            if (hebrew) {
                "כל שגיאה וקריסה תישלח אוטומטית ל־GitHub דרך שרת מנעול, בלי סיסמאות, טוקנים, מספרי טלפון, תוכן צ׳אט או מיקום מדויק. " +
                    "בלי אינטרנט הדיווחים מחכים בתור ($pendingErrorReports ממתינים) ונשלחים כשחוזר חיבור. כיבוי מוחק את התור."
            } else {
                "Every error and crash is sent automatically to GitHub through the Manul server, without passwords, tokens, phone numbers, chat content or precise location. " +
                    "Offline reports wait in a queue ($pendingErrorReports pending) and are sent when connectivity returns. Turning this off deletes the queue."
            },
            errorReportsConsent, checkboxMode, controlsOnRight,
        ) { enabled ->
            errorReportsConsent = enabled
            ErrorReporting.setConsent(context, enabled)
            pendingErrorReports = ErrorReporting.pendingCount(context)
        }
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
                colors = manulCardColors(), shape = ManulShapes.medium,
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
    override val updateChannelDescription = "בחר אם לקבל רק גרסאות יציבות או גם גרסאות שעדיין בבדיקה."
    override val stableChannel = "ערוץ יציב (Stable)"
    override val prebuildChannel = "גרסאות בדיקה מוקדמות"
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
    override fun stageLabel(stage: String) = "קטגוריה $stage"
    override fun categoryStage(stage: String) = "קטגוריה $stage"
    override fun accountsFound(count: Int) = "זוהו $count חשבונות Google"
}

