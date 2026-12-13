package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.net.Uri
import android.provider.Settings
import android.graphics.Bitmap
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
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class ManulLocalVpnService : VpnService()

@Composable
fun QuickProtectionSetupScreen(
    hebrew: Boolean,
    adminComponent: ComponentName,
    devicePolicyManager: DevicePolicyManager,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var status by remember { mutableStateOf("") }
    var accessibility by remember { mutableStateOf(isParentalControlServiceEnabled(context)) }
    var overlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var vpn by remember { mutableStateOf(VpnService.prepare(context) == null) }
    var deviceAdmin by remember { mutableStateOf(devicePolicyManager.isAdminActive(adminComponent)) }
    val title = if (hebrew) "הפעלה מהירה ללא ADB" else "Quick setup without ADB"
    fun refresh() {
        accessibility = isParentalControlServiceEnabled(context)
        overlay = Settings.canDrawOverlays(context)
        vpn = VpnService.prepare(context) == null
        deviceAdmin = devicePolicyManager.isAdminActive(adminComponent)
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TextButton(onClick = onBack) { Text(if (hebrew) "חזרה" else "Back") }
            Text(title, style = MaterialTheme.typography.titleLarge)
        }
        Text(
            if (hebrew) "כל כפתור פותח את מסך Android המתאים. Android דורש אישור מפורש; מנעול אינו יכול לאשר הרשאות אלה בשמכם."
            else "Each button opens the relevant Android screen. Android requires your explicit approval; Manul cannot grant these permissions for you.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        PermissionSetupRow(
            if (hebrew) "שירות נגישות" else "Accessibility service",
            accessibility,
            if (hebrew) "פתיחת הגדרות נגישות" else "Open Accessibility Settings",
            {
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            },
            hebrew,
        )
        PermissionSetupRow(
            if (hebrew) "VPN מקומי" else "Local VPN",
            vpn,
            if (hebrew) "אישור חיבור VPN" else "Authorize VPN",
            {
                val intent = VpnService.prepare(context)
                if (intent == null) status = if (hebrew) "הרשאת VPN כבר אושרה." else "VPN permission is already authorized."
                else context.startActivity(intent)
            },
            hebrew,
        )
        Text(
            if (hebrew) "המסך מבקש הרשאת VPN בלבד ואינו מפעיל מנהרת VPN."
            else "This requests VPN permission only; it does not start a VPN tunnel.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        PermissionSetupRow(
            if (hebrew) "הצגה מעל אפליקציות אחרות" else "Display over other apps",
            overlay,
            if (hebrew) "פתיחת הגדרות שכבת-על" else "Open overlay settings",
            {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")),
                )
            },
            hebrew,
        )
        PermissionSetupRow(
            if (hebrew) "מנהל מכשיר רגיל" else "Standard Device Admin",
            deviceAdmin,
            if (hebrew) "בקשת הרשאת מנהל" else "Request admin approval",
            {
                context.startActivity(
                    Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                        .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent)
                        .putExtra(
                            DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                            if (hebrew) "ההרשאה מאפשרת למנעול להשתמש בתכונות ניהול שאישרתם." else
                                "This permission allows Manul to use management features you approve.",
                        ),
                )
            },
            hebrew,
        )
        if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PermissionSetupRow(
    title: String,
    enabled: Boolean,
    action: String,
    onClick: () -> Unit,
    hebrew: Boolean,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title)
                Text(
                    if (enabled) {
                        if (hebrew) "מאושר" else "Authorized"
                    } else {
                        if (hebrew) "לא אושר" else "Not authorized"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(onClick = onClick) { Text(action) }
        }
    }
}

@Composable
fun FactoryResetQrScreen(hebrew: Boolean, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var qr by remember { mutableStateOf<Bitmap?>(null) }
    var status by remember { mutableStateOf(if (hebrew) "טוען נתוני אימות..." else "Loading verification data...") }
    val title = if (hebrew) "קוד QR למכשיר מאופס" else "QR for a factory-reset device"

    fun createQr() {
        status = if (hebrew) "טוען נתוני אימות..." else "Loading verification data..."
        scope.launch {
            try {
                val checksum = withContext(Dispatchers.IO) { downloadApkChecksum() }
                val provisioningPayload = JSONObject()
                    .put(
                        "android.app.extra.PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME",
                        "com.manul.lock/.ManulDeviceAdminReceiver",
                    )
                    .put(
                        "android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_DOWNLOAD_LOCATION",
                        MANUL_APK_URL,
                    )
                    .put("android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_CHECKSUM", checksum)
                    .put("android.app.extra.PROVISIONING_LEAVE_ALL_SYSTEM_APPS_ENABLED", true)
                    .toString()
                qr = withContext(Dispatchers.Default) { createQrBitmap(provisioningPayload) }
                status = if (hebrew) "סרקו באשף ההגדרה של Android במכשיר חדש או מאופס." else
                    "Scan from Android Setup Wizard on a new or factory-reset device."
            } catch (error: Exception) {
                qr = null
                status = error.localizedMessage ?: if (hebrew) {
                    "לא ניתן ליצור קוד QR. בדקו חיבור לאינטרנט ונסו שוב."
                } else {
                    "Could not create the QR code. Check the internet connection and retry."
                }
            }
        }
    }

    LaunchedEffect(Unit) { createQr() }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TextButton(onClick = onBack) { Text(if (hebrew) "חזרה" else "Back") }
            Text(title, style = MaterialTheme.typography.titleLarge)
        }
        Text(
            if (hebrew) "קוד זה משתמש ב-Android Enterprise (PROVISION_MANAGED_DEVICE). נדרש מכשיר חדש/מאופס, חיבור לאינטרנט והסכמה לתהליך ההגדרה של Android."
            else "Uses Android Enterprise (PROVISION_MANAGED_DEVICE). A new or reset device, internet access, and consent to Android's setup flow are required.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        qr?.let { bitmap ->
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = if (hebrew) "קוד QR להגדרת מכשיר" else "Device setup QR code",
                modifier = Modifier.size(300.dp),
            )
        }
        Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = ::createQr, enabled = qr == null) {
            Text(if (hebrew) "יצירת קוד QR" else "Generate QR code")
        }
    }
}

private fun downloadApkChecksum(): String {
    val connection = URL(MANUL_CHECKSUM_URL).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 15_000
        connection.readTimeout = 15_000
        connection.instanceFollowRedirects = true
        if (connection.responseCode !in 200..299) {
            throw IllegalStateException("APK checksum download failed: HTTP ${connection.responseCode}")
        }
        val checksum = connection.inputStream.bufferedReader(Charsets.US_ASCII).use { it.readText().trim() }
        require(checksum.matches(Regex("[A-Za-z0-9+/]{43}="))) { "The published APK checksum is invalid." }
        return checksum
    } finally {
        connection.disconnect()
    }
}

private fun createQrBitmap(payload: String): Bitmap {
    val matrix = QRCodeWriter().encode(
        payload,
        BarcodeFormat.QR_CODE,
        900,
        900,
        mapOf(EncodeHintType.MARGIN to 2),
    )
    return Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.RGB_565).also { bitmap ->
        for (x in 0 until matrix.width) {
            for (y in 0 until matrix.height) {
                bitmap.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
            }
        }
    }
}

private const val MANUL_APK_URL =
    "https://github.com/a0556750456-eng/CLAUDE.md/releases/download/v0.4.3/app-release.apk"
private const val MANUL_CHECKSUM_URL =
    "https://github.com/a0556750456-eng/CLAUDE.md/releases/download/v0.4.3/app-release.apk.sha256"
