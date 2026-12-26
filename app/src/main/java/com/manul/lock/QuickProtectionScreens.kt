package com.manul.lock

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.provider.Settings
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Base64 as JavaBase64

private const val QUICK_SETUP_PROVISIONER =
    "com.manul.lock/.admin.ManulDeviceAdminReceiver"

@Composable
fun QuickProtectionScreen(
    hebrew: Boolean,
    onBack: () -> Unit,
    onProvisioner: () -> Unit,
    onFactoryQr: () -> Unit,
    onOpenWizard: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var status by remember { mutableStateOf("") }
    var accessibilityGranted by remember { mutableStateOf(isParentalControlServiceEnabled(context)) }
    var vpnGranted by remember { mutableStateOf(VpnService.prepare(context) == null) }
    var overlayGranted by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    val devicePolicyManager = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    var adminGranted by remember {
        mutableStateOf(activeManulAdminComponent(context) != null)
    }
    var isManulDeviceOwner by remember {
        mutableStateOf(devicePolicyManager.isDeviceOwnerApp(context.packageName))
    }
    val vpnLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        status = when {
            result.resultCode == Activity.RESULT_OK && hebrew ->
                "אישור VPN מקומי התקבל. השירות אינו מופעל עד לבחירת תכונה המשתמשת בו."
            result.resultCode == Activity.RESULT_OK ->
                "Local VPN approval granted. The service is not started until a feature uses it."
            hebrew -> "הרשאת VPN מקומי לא אושרה."
            else -> "Local VPN permission was not approved."
        }
    }
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            WirelessAdbGuide.start(context, if (hebrew) "הזינו קוד צימוד" else "Enter pairing code")
        } else {
            status = if (hebrew) {
                "יש לאשר התראות כדי להזין את קוד הצימוד דרך הודעת מנעול."
            } else {
                "Allow notifications to enter the Wireless ADB pairing code from Manul's notification."
            }
        }
    }

    fun requestVpnPermission() {
        val intent = VpnService.prepare(context)
        if (intent == null) {
            status = if (hebrew) "הרשאת VPN מקומי כבר אושרה." else "Local VPN permission is already granted."
        } else {
            vpnLauncher.launch(intent)
        }
    }

    fun refreshPermissions() {
        accessibilityGranted = isParentalControlServiceEnabled(context)
        vpnGranted = VpnService.prepare(context) == null
        overlayGranted = Settings.canDrawOverlays(context)
        adminGranted = activeManulAdminComponent(context) != null
        isManulDeviceOwner = devicePolicyManager.isDeviceOwnerApp(context.packageName)
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TextButton(onClick = onBack) { Text(if (hebrew) "חזרה" else "Back") }
            Text(
                if (hebrew) "הקמה, הרשאות והגדרות מערכת ראשוניות" else "Initial deployment, permissions & system setup",
                style = MaterialTheme.typography.titleLarge,
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            TextButton(onClick = onProvisioner) {
                Text(if (hebrew) "העברה לטלפון אחר" else "Transfer to another phone")
            }
        }
        TextButton(onClick = onOpenWizard) {
            Text(if (hebrew) "אשף הגדרה ראשונית והפעלת בעל מכשיר" else "Initial setup & Device Owner wizard")
        }
        TextButton(onClick = onFactoryQr) {
            Text(if (hebrew) "יצירת QR למכשיר מאופס" else "Create QR for a reset device")
        }
        if (Build.VERSION.SDK_INT in 28..29) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        if (hebrew) "הגדרת בעל מכשיר – Android 9/10" else "Device Owner setup – Android 9/10",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        if (hebrew) {
                            "בגרסאות האלה אין צימוד Wireless Debugging. התקינו את מנעול בטלפון, חברו אותו למחשב בכבל USB, הפעילו אפשרויות למפתחים וניפוי USB, ואשרו במכשיר את הודעת אמון במחשב. הסירו חשבונות Google/חשבונות עבודה מהמכשיר לפני הפקודה. אין צורך לאשר כאן נגישות, VPN, התראות או הרשאות של תכונות אחרות."
                        } else {
                            "These Android versions do not support Wireless Debugging pairing. Install Manul, connect the phone to a computer by USB, enable Developer options and USB debugging, and approve the computer trust prompt. Remove Google/work accounts before running the command. Accessibility, VPN, notifications, and other feature permissions are not part of this step."
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = {
                            val command = "adb shell dpm set-device-owner com.manul.lock/.admin.ManulDeviceAdminReceiver"
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(
                                ClipData.newPlainText("Manul Device Owner command", command),
                            )
                            status = if (hebrew) "פקודת הגדרת בעל המכשיר הועתקה. הדביקו אותה בחלון הפקודות במחשב." else "Device Owner command copied. Paste it into the computer's terminal."
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (hebrew) "העתקת פקודת הגדרת בעל מכשיר" else "Copy Device Owner command")
                    }
                    Text(
                        if (hebrew) {
                            "במחשב: הריצו תחילה adb devices כדי לוודא שהטלפון מזוהה, ואז הדביקו את הפקודה שהועתקה. אם Android דוחה אותה, אל תנסו פקודות אחרות באקראי — הציגו את הודעת השגיאה לבדיקה."
                        } else {
                            "On the computer, run adb devices to verify the phone is detected, then paste the copied command. If Android rejects it, do not try random commands; keep the error message for troubleshooting."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            TextButton(onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                        android.content.pm.PackageManager.PERMISSION_GRANTED
                ) {
                    notificationLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    WirelessAdbGuide.start(context, if (hebrew) "הזינו קוד צימוד" else "Enter pairing code")
                }
                if (!WirelessAdbGuide.openWirelessDebuggingSettings(context)) {
                    status = if (hebrew) {
                        "לא ניתן לפתוח את הגדרות ניפוי האלחוטי. פתחו ידנית: הגדרות > אפשרויות למפתחים > ניפוי אלחוטי."
                    } else {
                        "Could not open Wireless debugging settings. Open Settings > Developer options > Wireless debugging manually."
                    }
                }
            }) { Text(if (hebrew) "צימוד ADB אלחוטי" else "Wireless ADB pairing") }
        }
        Text(
            if (hebrew) {
                "הפעילו הרשאות רגילות דרך מסכי Android. כל בקשה דורשת אישור מפורש; הרשאות אלה אינן מעניקות Device Owner."
            } else {
                "Grant standard permissions through Android system screens. Every request needs your confirmation; these permissions do not grant Device Owner."
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        QuickSetupButton(
            title = if (hebrew) "שירות נגישות" else "Accessibility service",
            description = if (hebrew) "פתיחת הגדרות הנגישות להפעלת בקרת ההורים." else "Open Accessibility settings to enable Parental Controls.",
            actionLabel = if (hebrew) "פתיחה" else "Open",
            authorized = accessibilityGranted,
            hebrew = hebrew,
            action = {
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            },
        )
        QuickSetupButton(
            title = if (hebrew) "הרשאת VPN מקומי" else "Local VPN permission",
            description = if (hebrew) "בקשת אישור Android ל-VPN מקומי. הבקשה אינה מפעילה VPN או מעבירה תעבורה." else "Request Android approval for a local VPN. This request does not start a VPN or route traffic.",
            actionLabel = if (hebrew) "אישור" else "Request approval",
            authorized = vpnGranted,
            hebrew = hebrew,
            action = ::requestVpnPermission,
        )
        QuickSetupButton(
            title = if (hebrew) "הצגה מעל אפליקציות אחרות" else "Display over other apps",
            description = if (hebrew) "פתיחת מסך ההרשאה להצגת שכבות מעל אפליקציות." else "Open the permission screen for displaying overlays.",
            actionLabel = if (hebrew) "פתיחה" else "Open",
            authorized = overlayGranted,
            hebrew = hebrew,
            action = {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                        .setData(android.net.Uri.parse("package:${context.packageName}")),
                )
            },
        )
        if (adminGranted && !isManulDeviceOwner) {
            QuickSetupButton(
                title = if (hebrew) "ביטול ניהול של מנעול" else "Deactivate Manul administrator",
                description = if (hebrew) {
                    "מסיר את הרשאת מנהל המכשיר הרגילה של מנעול בלבד. Android יבקש אישור. הדבר אינו מסיר את SecureGuard או את Switch."
                } else {
                    "Removes only Manul's standard device-admin permission. Android will ask for confirmation. This does not remove SecureGuard or Switch."
                },
                actionLabel = if (hebrew) "ביטול הרשאה" else "Deactivate permission",
                authorized = false,
                hebrew = hebrew,
                action = {
                    if (!devicePolicyManager.isDeviceOwnerApp(context.packageName)) {
                        val activeAdmin = activeManulAdminComponent(context)
                        if (activeAdmin == null) {
                            refreshPermissions()
                            status = if (hebrew) {
                                "הרשאת מנהל המכשיר של מנעול כבר בוטלה."
                            } else {
                                "Manul's device-admin permission is already inactive."
                            }
                        } else {
                            try {
                                devicePolicyManager.removeActiveAdmin(activeAdmin)
                                status = if (hebrew) {
                                    "נשלחה בקשת Android לביטול הרשאת מנהל של מנעול. אשרו במסך המערכת."
                                } else {
                                    "Android was asked to deactivate Manul's administrator permission. Confirm in the system screen."
                                }
                            } catch (error: SecurityException) {
                                refreshPermissions()
                                status = if (hebrew) {
                                    "לא ניתן לבטל את ההרשאה: ${error.localizedMessage ?: "Android דחה את הבקשה"}"
                                } else {
                                    "Could not deactivate the permission: ${error.localizedMessage ?: "Android rejected the request"}"
                                }
                            }
                        }
                    } else {
                        isManulDeviceOwner = true
                        status = if (hebrew) {
                            "מנעול הוא בעל המכשיר. יש לשחרר אותו דרך תהליך הניהול המורשה."
                        } else {
                            "Manul is the device owner. It must be released through the authorized management process."
                        }
                    }
                },
            )
        } else if (isManulDeviceOwner) {
            Text(
                if (hebrew) {
                    "מנעול מוגדר כבעל המכשיר. לא ניתן לבטל הרשאה זו מתוך כפתור מנהל רגיל; יש לשחרר את הניהול דרך הגורם שהגדיר אותו."
                } else {
                    "Manul is the device owner. This permission cannot be removed with the standard admin button; release it through the administrator that provisioned the device."
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        QuickSetupButton(
            title = if (hebrew) "הרשאת מנהל מכשיר רגילה" else "Standard device administrator",
            description = if (hebrew) "הצגת בקשת Android להפעלת מנהל רגיל. זו אינה הרשאת Device Owner." else "Show Android's standard administrator approval. This is not Device Owner.",
            actionLabel = if (hebrew) "בקשת הרשאה" else "Request approval",
            authorized = adminGranted,
            hebrew = hebrew,
            action = {
                context.startActivity(
                    Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                        .putExtra(
                            DevicePolicyManager.EXTRA_DEVICE_ADMIN,
                            ComponentName(context, com.manul.lock.admin.ManulDeviceAdminReceiver::class.java),
                        )
                        .putExtra(
                            DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                            if (hebrew) "אשרו רק אם אתם רוצים להפעיל את תכונות מנהל המכשיר של מנעול." else "Approve only if you want to enable Manul's device administrator features.",
                        ),
                )
            },
        )
        if (status.isNotBlank()) {
            Card(colors = manulCardColors(), shape = ManulShapes.medium, border = CardDefaults.outlinedCardBorder()) {
                Text(status, modifier = Modifier.fillMaxWidth().padding(14.dp))
            }
        }
    }

    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

@Composable
private fun QuickSetupButton(
    title: String,
    description: String,
    actionLabel: String,
    authorized: Boolean,
    hebrew: Boolean,
    action: () -> Unit,
) {
    Card(colors = manulCardColors(), shape = ManulShapes.medium, border = CardDefaults.outlinedCardBorder()) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                if (authorized) {
                    if (hebrew) "מאושר" else "Authorized"
                } else {
                    if (hebrew) "לא אושר" else "Not authorized"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (authorized) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = action, modifier = Modifier.fillMaxWidth()) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
fun FactoryResetQrScreen(hebrew: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var provisioningText by remember { mutableStateOf<String?>(null) }

    fun generateQr() {
        if (busy) return
        busy = true
        status = if (hebrew) "מוריד APK ומכין קוד QR מאומת…" else "Downloading APK and preparing a verified QR code…"
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    createProvisioningQr(context)
                }
                provisioningText = result.first
                qrBitmap = result.second
                status = if (hebrew) {
                    "קוד ההגדרה מוכן עבור מנעול ${result.third}. הציגו אותו במסך ההגדרה הראשוני במכשיר המאופס."
                } else {
                    "Provisioning QR ready for Manul ${result.third}. Scan it from the reset device's initial setup screen."
                }
            } catch (error: Exception) {
                status = error.localizedMessage ?: if (hebrew) "יצירת קוד QR נכשלה." else "Could not create the provisioning QR code."
            } finally {
                busy = false
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TextButton(onClick = onBack) { Text(if (hebrew) "חזרה" else "Back") }
            Text(
                if (hebrew) "קוד QR למכשיר מאופס" else "QR for a factory-reset device",
                style = MaterialTheme.typography.titleLarge,
            )
        }
        Text(
            if (hebrew) {
                "הקוד מתקין את גרסת מנעול העדכנית דרך Android Enterprise ומגדיר אותה כבעלת המכשיר. נדרשים חיבור Wi-Fi, מכשיר חדש/מאופס והרשאה מתאימה; הסריקה אינה עוקפת את תהליך ההגדרה של Android."
            } else {
                "The code installs the latest Manul release through Android Enterprise and provisions it as Device Owner. Wi-Fi, an eligible new/reset device, and authorization are required; scanning does not bypass Android setup."
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = ::generateQr, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text(if (busy) {
                if (hebrew) "מכין…" else "Preparing…"
            } else {
                if (hebrew) "יצירת קוד QR" else "Generate QR code"
            })
        }
        qrBitmap?.let { bitmap ->
            Card(colors = CardDefaults.cardColors(containerColor = androidx.compose.ui.graphics.Color.White)) {
                Image(
                    bitmap.asImageBitmap(),
                    contentDescription = if (hebrew) "קוד QR להגדרת מכשיר" else "Device provisioning QR code",
                    modifier = Modifier.padding(12.dp).size(280.dp),
                )
            }
        }
        if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (provisioningText != null) {
            OutlinedButton(
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(
                        ClipData.newPlainText(
                            if (hebrew) "נתוני הגדרה" else "Provisioning data",
                            provisioningText,
                        ),
                    )
                    status = if (hebrew) "נתוני ההגדרה הועתקו." else "Provisioning data copied."
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (hebrew) "העתקת נתוני ההגדרה" else "Copy provisioning data")
            }
        }
    }
}

private fun createProvisioningQr(context: Context): Triple<String, Bitmap, String> {
    val preferences = (context.applicationContext as ManulApplication).securePreferences
    check(!preferences.getBoolean("updates_disabled", false)) {
        "All updates are disabled in Manul settings."
    }
    val token = preferences.getString("github_pat", null)
    val release = GitHubUpdateManager.checkForUpdate(UpdateChannel.STABLE, GitHubUpdateManager.DEFAULT_OWNER, GitHubUpdateManager.DEFAULT_REPO, token)
    val apkFile = File(context.cacheDir, "manul-provisioning.apk")
    try {
        GitHubUpdateManager.downloadApk(context, release, apkFile, token)
        val digest = MessageDigest.getInstance("SHA-256")
        apkFile.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val sha256 = digest.digest()
        val checksum = JavaBase64.getUrlEncoder().withoutPadding().encodeToString(sha256)
        val json = JSONObject()
            .put("android.app.extra.PROVISIONING_LEAVE_ALL_SYSTEM_APPS_ENABLED", true)
            .put(
                "android.app.extra.PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME",
                QUICK_SETUP_PROVISIONER,
            )
            .put(
                "android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_DOWNLOAD_LOCATION",
                release.apkUrl,
            )
            .put(
                "android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_CHECKSUM",
                checksum,
            )
        val payload = json.toString()
        val bitMatrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, 900, 900)
        val pixels = IntArray(900 * 900)
        for (y in 0 until 900) {
            for (x in 0 until 900) {
                pixels[y * 900 + x] = if (bitMatrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
            }
        }
        val bitmap = Bitmap.createBitmap(900, 900, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, 900, 0, 0, 900, 900)
        }
        return Triple(payload, bitmap, release.versionName)
    } finally {
        if (apkFile.exists() && !apkFile.delete()) {
            apkFile.deleteOnExit()
        }
    }
}
