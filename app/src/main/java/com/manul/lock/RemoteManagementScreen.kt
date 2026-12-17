package com.manul.lock

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.BatteryManager
import android.os.SystemClock
import android.provider.Settings
import android.net.wifi.WifiManager
import android.os.UserManager
import android.os.IBinder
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import java.util.UUID

private const val REMOTE_ROLE = "remote_management_role"
private const val REMOTE_SERVER = "remote_management_server"
private const val REMOTE_TOPIC = "remote_management_topic"
private const val REMOTE_KEY = "remote_management_key"
private const val REMOTE_DEVICE_ID = "remote_management_device_id"
private const val REMOTE_SINCE_PREFIX = "remote_management_since_"
private const val REMOTE_PROCESSED_COMMANDS = "remote_management_processed_commands"
private const val REMOTE_MAINTENANCE_END = "remote_maintenance_until"
private const val REMOTE_MAINTENANCE_RESTORE = "remote_maintenance_restore"
private const val REMOTE_WIFI_SLEEP_PREVIOUS = "remote_wifi_sleep_previous"

private val remoteRestrictions = mapOf(
    "wifi" to UserManager.DISALLOW_CONFIG_WIFI,
    "bluetooth" to UserManager.DISALLOW_BLUETOOTH,
)

private fun applyRemoteRestrictionSource(context: Context, preferences: SharedPreferences) {
    val maintenanceActive = preferences.getLong(REMOTE_MAINTENANCE_END, 0L) > System.currentTimeMillis()
    val desired = if (maintenanceActive) {
        emptySet()
    } else {
        remoteRestrictions.keys
            .filter { preferences.getBoolean("remote_block_$it", false) }
            .mapNotNullTo(mutableSetOf()) { remoteRestrictions[it] }
    }
    SettingPolicyEnforcementManager.setSourceRestrictions(
        context,
        SettingRestrictionSource.REMOTE,
        desired,
    )
}

private data class RemoteEvent(val id: String, val message: String)

private data class ManagedDeviceStatus(
    val deviceId: String,
    val battery: String,
    val wifi: String,
    val blocks: List<String>,
    val lastSeen: Long,
)

@Composable
internal fun RemoteManagementScreen(
    app: ManulApplication,
    preferences: SharedPreferences,
    devicePolicyManager: DevicePolicyManager,
    adminComponent: ComponentName,
    hebrew: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val logs by app.database.logDao().observeAll().collectAsState(initial = emptyList())
    var mode by remember { mutableStateOf(preferences.getString(REMOTE_ROLE, "").orEmpty()) }
    var server by remember { mutableStateOf(preferences.getString(REMOTE_SERVER, "https://ntfy.sh").orEmpty()) }
    var topic by remember { mutableStateOf(preferences.getString(REMOTE_TOPIC, "").orEmpty()) }
    var key by remember { mutableStateOf(preferences.getString(REMOTE_KEY, "").orEmpty()) }
    var pairingQr by remember { mutableStateOf<Bitmap?>(null) }
    var pairingText by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var unlinkRequested by remember { mutableStateOf(false) }
    var offlineCodeInput by remember { mutableStateOf("") }
    var offlineCodeVerified by remember { mutableStateOf(false) }
    var deviceStatuses by remember { mutableStateOf<Map<String, ManagedDeviceStatus>>(emptyMap()) }
    var runningOperation by remember { mutableStateOf(false) }
    var syncTick by remember { mutableStateOf(System.currentTimeMillis()) }

    val qrPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val decoded = withContext(Dispatchers.IO) { readPairingQr(context, uri) }
                    val pairing = parsePairingUri(decoded)
                    validateRemoteLink(pairing.first, pairing.second, pairing.third)
                    server = pairing.first
                    topic = pairing.second
                    key = pairing.third
                    mode = "managed"
                    check(preferences.edit()
                        .putString(REMOTE_ROLE, mode)
                        .putString(REMOTE_SERVER, server)
                        .putString(REMOTE_TOPIC, topic)
                        .putString(REMOTE_KEY, key)
                        .putString(REMOTE_DEVICE_ID, newDeviceId())
                        .remove("${REMOTE_SINCE_PREFIX}managed")
                        .commit()) { "Could not save managed-device pairing." }
                    enableWifiSleepPolicy(context, preferences, devicePolicyManager, adminComponent)
                    startRemoteManagementService(context)
                    pairingQr = null
                    pairingText = ""
                    status = if (hebrew) "המכשיר המנוהל חובר." else "Managed device paired."
                    app.recordLog("INFO", "REMOTE managed device paired.")
                } catch (error: Exception) {
                    status = error.localizedMessage ?: if (hebrew) "סריקת קוד הצימוד נכשלה." else "Could not read the pairing QR."
                    app.recordLog("ERROR", "REMOTE pairing QR failed (${error.javaClass.simpleName}).")
                }
            }
        }

    }
    LaunchedEffect(mode) {
        if (mode == "managed") {
            try {
                startRemoteManagementService(context)
            } catch (error: Exception) {
                status = error.localizedMessage ?: if (hebrew) "הפעלת ניהול מרחוק נכשלה." else "Could not start remote management."
                app.recordLog("ERROR", "REMOTE service startup failed (${error.javaClass.simpleName}).")
            }
        }
    }

    fun createPairing() {
        try {
            val normalizedServer = validateServerUrl(server)
            val generatedTopic = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(ByteArray(24).also(SecureRandom()::nextBytes))
            val generatedKey = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(ByteArray(32).also(SecureRandom()::nextBytes))
            val qrText = Uri.Builder()
                .scheme("manul")
                .authority("pair")
                .appendQueryParameter("server", normalizedServer)
                .appendQueryParameter("topic", generatedTopic)
                .appendQueryParameter("key", generatedKey)
                .build()
                .toString()
            val qr = makeQrBitmap(qrText)
            check(preferences.edit()
                .putString(REMOTE_ROLE, "admin")
                .putString(REMOTE_SERVER, normalizedServer)
                .putString(REMOTE_TOPIC, generatedTopic)
                .putString(REMOTE_KEY, generatedKey)
                .remove("${REMOTE_SINCE_PREFIX}admin")
                .commit()) { "Could not save the remote pairing link." }
            mode = "admin"
            server = normalizedServer
            topic = generatedTopic
            key = generatedKey
            pairingQr = qr
            status = if (hebrew) "קוד צימוד פרטי נוצר. שתפו אותו רק עם המכשיר המנוהל." else
                "Private pairing code created. Share it only with the managed device."
            app.recordLog("INFO", "REMOTE admin pairing code created.")
        } catch (error: Exception) {
            status = error.localizedMessage ?: if (hebrew) "יצירת הצימוד נכשלה." else "Could not create pairing."
            app.recordLog("ERROR", "REMOTE pairing creation failed (${error.javaClass.simpleName}).")
        }
    }

    suspend fun sendCommand(action: String, value: String = "") {
        if (topic.isBlank() || key.isBlank()) return
        val payload = JSONObject()
            .put("kind", "command")
            .put("action", action)
            .put("value", value)
            .put("commandId", UUID.randomUUID().toString())
            .put("issuedAt", System.currentTimeMillis())
        withContext(Dispatchers.IO) {
            RemoteTransport.publish(server, topic, encryptRemoteMessage(key, payload.toString()))
        }
        app.recordLog("INFO", "REMOTE command sent: $action${if (value.isBlank()) "" else "=$value"}.")
        status = if (hebrew) "הפקודה נשלחה בהצפנה." else "Encrypted command sent."
    }

    LaunchedEffect(mode, server, topic, key) {
        if (mode !in setOf("admin", "managed") || topic.isBlank() || key.isBlank()) return@LaunchedEffect
        if (mode == "managed") return@LaunchedEffect
        var lastHeartbeatAt = 0L
        var lastErrorText = ""
        while (isActive) {
            try {
                validateRemoteLink(server, topic, key)
                val sinceKey = "$REMOTE_SINCE_PREFIX$mode"
                val events = withContext(Dispatchers.IO) {
                    RemoteTransport.poll(server, topic, preferences.getString(sinceKey, null))
                }
                for (event in events) {
                    val plaintext = decryptRemoteMessage(key, event.message)
                    if (plaintext == null) {
                        check(preferences.edit().putString(sinceKey, event.id).commit()) {
                            "Could not save remote-message cursor."
                        }
                        continue
                    }
                    val payload = JSONObject(plaintext)
                    when (payload.optString("kind")) {
                        "heartbeat" -> if (mode == "admin") {
                            val deviceId = payload.optString("deviceId", "managed-device")
                            deviceStatuses = deviceStatuses + (
                                deviceId to ManagedDeviceStatus(
                                    deviceId = deviceId,
                                    battery = payload.optString("battery", "—"),
                                    wifi = payload.optString("wifi", "—"),
                                    blocks = payload.optJSONArray("blocks").toStringList(),
                                    lastSeen = System.currentTimeMillis(),
                                )
                            )
                        }
                        "unlink_request" -> if (mode == "admin") {
                            unlinkRequested = true
                            app.recordLog("INFO", "REMOTE managed device requested unlink approval.")
                        }
                        "command" -> if (mode == "managed") {
                            applyManagedCommand(
                                context = context,
                                app = app,
                                preferences = preferences,
                                dpm = devicePolicyManager,
                                admin = adminComponent,
                                payload = payload,
                                onUnlinkApproved = {
                                    clearManagedLink(context, preferences, devicePolicyManager, adminComponent)
                                    mode = ""
                                    topic = ""
                                    key = ""
                                    status = if (hebrew) "המנהל אישר את הניתוק." else "Admin approved unlinking."
                                },
                            )
                        }
                    }
                    check(preferences.edit().putString(sinceKey, event.id).commit()) {
                        "Could not save remote-message cursor."
                    }
                }
                if (mode == "managed" && SystemClock.elapsedRealtime() - lastHeartbeatAt >= 15_000L) {
                    val heartbeat = createHeartbeat(context, preferences, devicePolicyManager, adminComponent)
                    withContext(Dispatchers.IO) {
                        RemoteTransport.publish(server, topic, encryptRemoteMessage(key, heartbeat.toString()))
                    }
                    lastHeartbeatAt = SystemClock.elapsedRealtime()
                }
                if (mode == "managed") restoreExpiredMaintenance(context, preferences, devicePolicyManager)
                lastErrorText = ""
            } catch (error: Exception) {
                val message = error.localizedMessage ?: error.javaClass.simpleName
                status = if (hebrew) "חיבור מרחוק: $message" else "Remote connection: $message"
                if (message != lastErrorText) {
                    app.recordLog("WARN", "REMOTE sync failed (${error.javaClass.simpleName}).")
                    lastErrorText = message
                }
            }
            syncTick = System.currentTimeMillis()
            delay(5_000L)
        }
    }

    var totpTick by remember { mutableStateOf(System.currentTimeMillis() / 30_000L) }
    LaunchedEffect(key) {
        while (isActive) {
            val now = System.currentTimeMillis()
            delay(30_000L - now % 30_000L)
            totpTick = System.currentTimeMillis() / 30_000L
        }
    }
    val totp = remember(key, totpTick) { key.takeIf(String::isNotBlank)?.let(::currentTotp).orEmpty() }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TextButton(onClick = onBack) { Text(if (hebrew) "חזרה" else "Back") }
            Text(
                if (hebrew) "שליטה וניהול מרחוק" else "Remote control & management",
                style = MaterialTheme.typography.titleLarge,
            )
        }
        Text(
            if (hebrew) "הקישור מוצפן ב-AES-256-GCM. קוד הצימוד מכיל מפתח סודי — שתפו אותו רק עם המכשיר המיועד."
            else "The link uses AES-256-GCM. The pairing QR contains a secret key; share it only with the intended device.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { createPairing() }, enabled = mode != "managed", modifier = Modifier.weight(1f)) {
                Text(if (hebrew) "אני מנהל" else "I'm Admin")
            }
            Button(
                onClick = {
                    mode = "pairing"
                    status = ""
                },
                enabled = mode != "managed",
                modifier = Modifier.weight(1f),
            ) {
                Text(if (hebrew) "חשבון מנוהל" else "Managed Device")
            }
        }

        if (mode == "pairing" || mode == "managed") {
            if (mode == "pairing") {
                Text(if (hebrew) "סריקת QR של המנהל" else "Scan the Admin QR")
                Button(onClick = { qrPicker.launch("image/*") }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (hebrew) "בחר QR מהגלריה" else "Choose QR image")
                }
                OutlinedTextField(
                    value = pairingText,
                    onValueChange = { pairingText = it },
                    label = { Text(if (hebrew) "או הדבק קישור צימוד" else "Or paste pairing link") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                )
                Button(
                    onClick = {
                        try {
                            val pairing = parsePairingUri(pairingText.trim())
                            validateRemoteLink(pairing.first, pairing.second, pairing.third)
                            check(preferences.edit()
                                .putString(REMOTE_ROLE, "managed")
                                .putString(REMOTE_SERVER, pairing.first)
                                .putString(REMOTE_TOPIC, pairing.second)
                                .putString(REMOTE_KEY, pairing.third)
                                .putString(REMOTE_DEVICE_ID, newDeviceId())
                                .remove("${REMOTE_SINCE_PREFIX}managed")
                                .commit()) { "Could not save managed-device pairing." }
                            mode = "managed"
                            server = pairing.first
                            topic = pairing.second
                            key = pairing.third
                            enableWifiSleepPolicy(context, preferences, devicePolicyManager, adminComponent)
                            startRemoteManagementService(context)
                            status = if (hebrew) "המכשיר המנוהל חובר." else "Managed device paired."
                            app.recordLog("INFO", "REMOTE managed device paired.")
                        } catch (error: Exception) {
                            status = error.localizedMessage ?: if (hebrew) "קישור הצימוד אינו תקין." else "Invalid pairing link."
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (hebrew) "חיבור המכשיר" else "Pair device") }
            } else {
                Text(if (hebrew) "המכשיר מחובר לחשבון המנוהל." else "This device is linked as managed.")
                Text(
                    if (devicePolicyManager.isDeviceOwnerApp(context.packageName)) {
                        if (hebrew) "Device Owner פעיל — Wi-Fi יישאר פעיל בזמן שינה." else "Device Owner active — Wi-Fi stays on during sleep."
                    } else {
                        if (hebrew) "Device Owner אינו פעיל; שמירת Wi-Fi בשינה אינה זמינה." else "Device Owner is inactive; keep-Wi-Fi-on is unavailable."
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = {
                        scope.launch {
                            try {
                                val message = JSONObject()
                                    .put("kind", "unlink_request")
                                    .put("deviceId", preferences.getString(REMOTE_DEVICE_ID, "managed-device"))
                                    .put("issuedAt", System.currentTimeMillis())
                                withContext(Dispatchers.IO) {
                                    RemoteTransport.publish(server, topic, encryptRemoteMessage(key, message.toString()))
                                }
                                status = if (hebrew) "בקשת הניתוק נשלחה למנהל." else "Unlink request sent to Admin."
                                app.recordLog("INFO", "REMOTE unlink approval requested.")
                            } catch (error: Exception) {
                                status = error.localizedMessage ?: if (hebrew) "שליחת בקשת הניתוק נכשלה." else "Could not send unlink request."
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (hebrew) "בקשת אישור ניתוק מהמנהל" else "Request Admin approval to unlink") }
            }

            if (key.isNotBlank()) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (hebrew) "קוד גיבוי לא מקוון · מתחלף כל 30 שניות" else "Offline fallback code · rotates every 30 seconds")
                        Text(totp, style = MaterialTheme.typography.headlineMedium)
                        OutlinedTextField(
                            value = offlineCodeInput,
                            onValueChange = { offlineCodeInput = it.filter(Char::isDigit).take(6); offlineCodeVerified = false },
                            label = { Text(if (hebrew) "אימות קוד בן 6 ספרות" else "Verify 6-digit code") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        Button(
                            onClick = { offlineCodeVerified = verifyTotp(key, offlineCodeInput) },
                            enabled = offlineCodeInput.length == 6,
                        ) { Text(if (hebrew) "בדיקת קוד" else "Verify code") }
                        if (offlineCodeVerified) {
                            Text(if (hebrew) "הקוד תקין. ניתוק עדיין דורש אישור מנהל." else "Code verified. Unlink still requires Admin approval.")
                        }
                    }
                }
            }
        }

        if (mode == "admin") {
            OutlinedTextField(
                value = server,
                onValueChange = { server = it },
                label = { Text(if (hebrew) "כתובת שרת ntfy (HTTPS)" else "ntfy server URL (HTTPS)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Button(onClick = { createPairing() }, modifier = Modifier.fillMaxWidth()) {
                Text(if (hebrew) "יצירת קוד צימוד חדש" else "Generate new pairing QR")
            }
            pairingQr?.let { bitmap ->
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = if (hebrew) "קוד QR לצימוד" else "Remote pairing QR",
                    modifier = Modifier.align(Alignment.CenterHorizontally).size(240.dp),
                )
            }
            if (topic.isNotBlank()) {
                Text(if (hebrew) "התקנים מקושרים" else "Linked devices", style = MaterialTheme.typography.titleMedium)
                if (deviceStatuses.isEmpty()) {
                    Text(if (hebrew) "ממתין לדיווח מהמכשיר המנוהל..." else "Waiting for a managed-device heartbeat...")
                }
                deviceStatuses.values.forEach { device ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(device.deviceId, style = MaterialTheme.typography.titleSmall)
                            Text("${if (hebrew) "סוללה" else "Battery"}: ${device.battery} · Wi-Fi: ${device.wifi}")
                            Text(
                                "${if (hebrew) "חסימות פעילות" else "Active blocks"}: " +
                                    (device.blocks.joinToString().ifBlank { if (hebrew) "אין" else "None" }),
                            )
                            Text(
                                if (syncTick - device.lastSeen < 45_000L) {
                                    if (hebrew) "מחובר עכשיו" else "Online now"
                                } else {
                                    if (hebrew) "הדיווח האחרון ישן" else "Last heartbeat is stale"
                                },
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Text(if (hebrew) "פקודות מרחוק" else "Remote commands", style = MaterialTheme.typography.titleMedium)
                Button(
                    onClick = { runRemoteOperation(scope, { sendCommand("restriction", "wifi:block") }, { status = it }, hebrew) { runningOperation = it } },
                    enabled = !runningOperation,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (hebrew) "חסימת שינוי הגדרות Wi-Fi" else "Block Wi-Fi settings") }
                Button(
                    onClick = { runRemoteOperation(scope, { sendCommand("restriction", "wifi:allow") }, { status = it }, hebrew) { runningOperation = it } },
                    enabled = !runningOperation,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (hebrew) "התרת שינוי הגדרות Wi-Fi" else "Allow Wi-Fi settings") }
                Button(
                    onClick = { runRemoteOperation(scope, { sendCommand("restriction", "bluetooth:block") }, { status = it }, hebrew) { runningOperation = it } },
                    enabled = !runningOperation,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (hebrew) "חסימת Bluetooth" else "Block Bluetooth") }
                Button(
                    onClick = { runRemoteOperation(scope, { sendCommand("restriction", "bluetooth:allow") }, { status = it }, hebrew) { runningOperation = it } },
                    enabled = !runningOperation,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (hebrew) "התרת Bluetooth" else "Allow Bluetooth") }
                Button(
                    onClick = { runRemoteOperation(scope, { sendCommand("schedule", "pause") }, { status = it }, hebrew) { runningOperation = it } },
                    enabled = !runningOperation,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (hebrew) "השהיית לוחות זמנים" else "Pause schedules") }
                Button(
                    onClick = { runRemoteOperation(scope, { sendCommand("schedule", "resume") }, { status = it }, hebrew) { runningOperation = it } },
                    enabled = !runningOperation,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (hebrew) "חידוש לוחות זמנים" else "Resume schedules") }
                Button(
                    onClick = { runRemoteOperation(scope, { sendCommand("mode", "console") }, { status = it }, hebrew) { runningOperation = it } },
                    enabled = !runningOperation,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (hebrew) "הפעלת מצב Console" else "Enable Console mode") }
                Button(
                    onClick = { runRemoteOperation(scope, { sendCommand("mode", "kiosk") }, { status = it }, hebrew) { runningOperation = it } },
                    enabled = !runningOperation,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (hebrew) "הפעלת מצב Kiosk" else "Enable Kiosk mode") }
                Button(
                    onClick = { runRemoteOperation(scope, { sendCommand("mode", "off") }, { status = it }, hebrew) { runningOperation = it } },
                    enabled = !runningOperation,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (hebrew) "יציאה ממצב Kiosk / Console" else "Exit Kiosk / Console mode") }
                Button(
                    onClick = { runRemoteOperation(scope, { sendCommand("maintenance", "15") }, { status = it }, hebrew) { runningOperation = it } },
                    enabled = !runningOperation,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (hebrew) "מצב תחזוקה ל-15 דקות" else "15-minute maintenance mode") }
                if (unlinkRequested) {
                    AlertDialog(
                        onDismissRequest = { unlinkRequested = false },
                        title = { Text(if (hebrew) "בקשת ניתוק" else "Unlink request") },
                        text = { Text(if (hebrew) "המכשיר המנוהל מבקש להתנתק. לאשר?" else "The managed device requested unlinking. Approve?") },
                        confirmButton = {
                            TextButton(onClick = {
                                unlinkRequested = false
                                runRemoteOperation(scope, {
                                    sendCommand("unlink_approve")
                                    preferences.edit().remove(REMOTE_TOPIC).remove(REMOTE_KEY).remove(REMOTE_ROLE).commit()
                                    mode = ""
                                    topic = ""
                                    key = ""
                                }, { status = it }, hebrew) { runningOperation = it }
                            }) { Text(if (hebrew) "אישור ניתוק" else "Approve unlink") }
                        },
                        dismissButton = { TextButton(onClick = { unlinkRequested = false }) { Text(if (hebrew) "דחייה" else "Deny") } },
                    )
                }
            }
            if (key.isNotBlank()) {
                Text(if (hebrew) "קוד גיבוי משותף ללא רשת: $totp" else "Shared offline fallback code: $totp")
            }
        }

        if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.primary)
        Text(if (hebrew) "יומן ביקורת מרחוק" else "Remote Audit Log", style = MaterialTheme.typography.titleMedium)
        val remoteLogs = logs.filter { it.description.startsWith("REMOTE ") }.take(30)
        if (remoteLogs.isEmpty()) {
            Text(if (hebrew) "אין עדיין פעולות מרחוק." else "No remote actions recorded yet.")
        } else {
            remoteLogs.forEach { entry ->
                Card(Modifier.fillMaxWidth()) {
                    Text(
                        "${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(entry.timestampMillis))} · ${entry.description}",
                        Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

private fun runRemoteOperation(
    scope: kotlinx.coroutines.CoroutineScope,
    operation: suspend () -> Unit,
    onError: (String) -> Unit,
    hebrew: Boolean,
    onBusy: (Boolean) -> Unit,
) {
    scope.launch {
        onBusy(true)
        try {
            operation()
        } catch (error: Exception) {
            onError(error.localizedMessage ?: if (hebrew) "הפעולה נכשלה." else "The operation failed.")
        } finally {
            onBusy(false)
        }
    }
}

internal suspend fun applyManagedCommand(
    context: Context,
    app: ManulApplication,
    preferences: SharedPreferences,
    dpm: DevicePolicyManager,
    admin: ComponentName,
    payload: JSONObject,
    onUnlinkApproved: () -> Unit,
) {
    val issuedAt = payload.optLong("issuedAt", 0L)
    require(issuedAt in (System.currentTimeMillis() - 5 * 60_000L)..(System.currentTimeMillis() + 30_000L)) {
        "Expired or invalid remote command."
    }
    when (payload.optString("action")) {
        "protection_toggle" -> applyManagedProtectionToggle(context, preferences, dpm, admin, payload)
        "guard_toggle" -> applyManagedGuardToggle(preferences, payload)
        "preference_toggle" -> applyManagedPreferenceToggle(preferences, payload)
        "app_control" -> applyManagedAppCommand(context, dpm, admin, payload)
        "restriction" -> {
            check(dpm.isDeviceOwnerApp(context.packageName)) { "Restriction commands require Device Owner." }
            val parts = payload.optString("value").split(':')
            require(parts.size == 2 && parts[0] in remoteRestrictions && parts[1] in setOf("block", "allow")) {
                "Unsupported remote restriction."
            }
            val stateKey = "remote_block_${parts[0]}"
            val previousState = preferences.getBoolean(stateKey, false)
            check(preferences.edit().putBoolean(stateKey, parts[1] == "block").commit()) {
                "Could not save remote restriction state."
            }
            try {
                applyRemoteRestrictionSource(context, preferences)
            } catch (error: Exception) {
                check(preferences.edit().putBoolean(stateKey, previousState).commit()) {
                    "Could not restore the previous remote restriction state."
                }
                throw error
            }
            app.recordLog("INFO", "REMOTE restriction ${parts[0]}=${parts[1]}.")
        }
        "schedule" -> {
            val pause = payload.optString("value") == "pause"
            val dao = app.database.weeklyScheduleDao()
            val schedules = withContext(Dispatchers.IO) { dao.getAll() }
            if (pause) {
                val enabledIds = schedules.filter { it.schedule.enabled }.map { it.schedule.id }.toSet()
                check(preferences.edit().putStringSet("remote_schedule_restore_ids", enabledIds.map { it.toString() }.toSet()).commit()) {
                    "Could not save schedule state."
                }
                withContext(Dispatchers.IO) {
                    schedules.filter { it.schedule.enabled }.forEach { stored ->
                        dao.save(stored.schedule.copy(enabled = false), stored.ranges, stored.apps)
                    }
                }
            } else {
                val restoreIds = preferences.getStringSet("remote_schedule_restore_ids", emptySet())
                    .orEmpty().mapNotNull(String::toLongOrNull).toSet()
                withContext(Dispatchers.IO) {
                    schedules.filter { it.schedule.id in restoreIds }.forEach { stored ->
                        dao.save(stored.schedule.copy(enabled = true), stored.ranges, stored.apps)
                    }
                }
                check(preferences.edit().remove("remote_schedule_restore_ids").commit()) {
                    "Could not clear saved schedule state."
                }
            }
            app.recordLog("INFO", "REMOTE schedules ${if (pause) "paused" else "resumed"}.")
        }
        "mode" -> {
            check(dpm.isDeviceOwnerApp(context.packageName)) { "Kiosk commands require Device Owner." }
            when (payload.optString("value")) {
                "console" -> {
                    check(preferences.getStringSet("stage9_pinned_apps", emptySet()).orEmpty().isNotEmpty()) {
                        "Choose approved Console apps before enabling Console mode."
                    }
                    ManulHomeLauncher.setMode(context, preferences, ManulHomeLauncher.CONSOLE_ENABLED, true)
                }
                "kiosk" -> {
                    check(preferences.getStringSet("stage9_multi_apps", emptySet()).orEmpty().isNotEmpty()) {
                        "Choose approved Kiosk apps before enabling Kiosk mode."
                    }
                    ManulHomeLauncher.setMode(context, preferences, ManulHomeLauncher.MULTI_KIOSK_ACTIVE, true)
                }
                "off" -> ManulHomeLauncher.exitAll(context, preferences)
                else -> error("Unsupported remote Home mode.")
            }
            app.recordLog("INFO", "REMOTE Home mode changed to ${payload.optString("value")}.")
        }
        "maintenance" -> {
            check(payload.optString("value") == "15") { "Unsupported maintenance duration." }
            check(dpm.isDeviceOwnerApp(context.packageName)) { "Maintenance commands require Device Owner." }
            startRemoteMaintenance(context, preferences)
            app.recordLog("INFO", "REMOTE 15-minute maintenance mode started.")
        }
        "unlink_approve" -> {
            onUnlinkApproved()
            app.recordLog("INFO", "REMOTE unlink approved by Admin.")
        }
        else -> error("Unsupported remote command.")
    }
}

private fun applyManagedProtectionToggle(
    context: Context,
    preferences: SharedPreferences,
    dpm: DevicePolicyManager,
    admin: ComponentName,
    payload: JSONObject,
) {
    check(dpm.isDeviceOwnerApp(context.packageName)) { "Protection commands require Device Owner." }
    val key = payload.optString("key")
    val enabled = payload.optBoolean("enabled")
    val allowed = setOf(
        "wifi_lock", "camera", "screen_capture", "safe_boot",
        "usb_file_transfer", "physical_media", "backup_service",
        "unknown_sources", "uninstall_apps", "mobile_networks",
    )
    require(key in allowed) { "This protection is not enabled for remote editing." }

    when (key) {
        "camera" -> dpm.setCameraDisabled(admin, enabled)
        "screen_capture" -> {
            val platformBlocked = enabled || preferences.getBoolean("third_party_capture", false)
            dpm.setScreenCaptureDisabled(admin, platformBlocked)
            check(dpm.getScreenCaptureDisabled(admin) == platformBlocked) {
                "Android did not apply the screen-capture policy."
            }
            check(preferences.edit().putBoolean("screen_capture", enabled).commit()) {
                "Could not save screen-capture state."
            }
        }
        "backup_service" -> {
            dpm.setBackupServiceEnabled(admin, !enabled)
            check(preferences.edit().putBoolean("backup_service", enabled).commit()) {
                "Could not save backup-service state."
            }
        }
        "mobile_networks" -> {
            check(preferences.edit().putBoolean("mobile_networks", enabled).commit()) {
                "Could not save mobile-network state."
            }
            val restrictions = preferences.getStringSet(SettingRestrictionSource.REMOTE.preferenceKey, emptySet())
                .orEmpty().toMutableSet()
            if (enabled || preferences.getBoolean("mobile_data", false)) {
                restrictions += UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS
            } else {
                restrictions -= UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS
            }
            SettingPolicyEnforcementManager.setSourceRestrictions(
                context, SettingRestrictionSource.REMOTE, restrictions,
            )
        }
        "wifi_lock" -> {
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val restoreKey = "supabase_remote_wifi_restore_enabled"
            val remoteRestrictions = preferences.getStringSet(SettingRestrictionSource.REMOTE.preferenceKey, emptySet())
                .orEmpty().toMutableSet()
            if (enabled) {
                if (!preferences.contains(restoreKey)) {
                    check(preferences.edit().putBoolean(restoreKey, wifi.isWifiEnabled).commit()) {
                        "Could not save the previous Wi-Fi state."
                    }
                }
                remoteRestrictions += UserManager.DISALLOW_CONFIG_WIFI
                SettingPolicyEnforcementManager.setSourceRestrictions(
                    context, SettingRestrictionSource.REMOTE, remoteRestrictions,
                )
                if (wifi.isWifiEnabled) {
                    check(wifi.setWifiEnabled(false)) { "Android did not allow Wi-Fi to be disabled." }
                }
            } else {
                remoteRestrictions -= UserManager.DISALLOW_CONFIG_WIFI
                SettingPolicyEnforcementManager.setSourceRestrictions(
                    context, SettingRestrictionSource.REMOTE, remoteRestrictions,
                )
                val stillRestricted = dpm.getUserRestrictions(admin)
                    .getBoolean(UserManager.DISALLOW_CONFIG_WIFI, false)
                if (preferences.getBoolean(restoreKey, false) && !stillRestricted) {
                    check(wifi.setWifiEnabled(true)) { "Wi-Fi policy was cleared, but Android could not restore Wi-Fi." }
                }
                check(preferences.edit().remove(restoreKey).commit()) {
                    "Could not clear the saved Wi-Fi state."
                }
            }
        }
        else -> {
            val protection = devicePolicyProtections.firstOrNull { it.id == key }
                ?: error("Unknown protection.")
            val restriction = protection.restriction
                ?: error("This protection does not have a supported Android restriction.")
            val restrictions = preferences.getStringSet(SettingRestrictionSource.REMOTE.preferenceKey, emptySet())
                .orEmpty().toMutableSet()
            if (enabled) restrictions += restriction else restrictions -= restriction
            SettingPolicyEnforcementManager.setSourceRestrictions(
                context, SettingRestrictionSource.REMOTE, restrictions,
            )
        }
    }
}

private fun applyManagedGuardToggle(
    preferences: SharedPreferences,
    payload: JSONObject,
) {
    val key = payload.optString("key")
    val rule = stageFiveGuardRules.firstOrNull { it.preferenceKey == key }
        ?: error("Unknown guard rule.")
    require(rule.id !in setOf("status_bar", "settings_owner_hidden", "anti_tamper", "on_screen_keyword")) {
        "This guard requires local setup or confirmation on the managed device."
    }
    check(preferences.edit().putBoolean(rule.preferenceKey, payload.optBoolean("enabled")).commit()) {
        "Could not save the guard setting."
    }
}

private fun applyManagedPreferenceToggle(
    preferences: SharedPreferences,
    payload: JSONObject,
) {
    val key = payload.optString("key")
    require(key in setOf("dark_mode", "hebrew", "checkbox_mode", "controls_on_right")) {
        "This preference is not supported for remote editing."
    }
    check(preferences.edit().putBoolean(key, payload.optBoolean("enabled")).commit()) {
        "Could not save the device preference."
    }
}

private fun applyManagedAppCommand(
    context: Context,
    dpm: DevicePolicyManager,
    admin: ComponentName,
    payload: JSONObject,
) {
    check(dpm.isDeviceOwnerApp(context.packageName)) { "App-management commands require Device Owner." }
    val packageName = payload.optString("package_name")
    val packageParts = packageName.split(".")
    require(packageName.isNotBlank() && packageName != context.packageName &&
        packageParts.size >= 2 && packageParts.all { part ->
            part.isNotEmpty() && part.all { it.isLetterOrDigit() || it == "_" }
        }) {
        "Invalid application package name."
    }
    val operation = payload.optString("operation")
    require(operation in setOf("hide", "unhide", "suspend", "resume")) {
        "Unsupported app-management operation."
    }
    val info = context.packageManager.getApplicationInfo(
        packageName, android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES,
    )
    require(info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM == 0) {
        "Remote management cannot hide or suspend system applications."
    }
    when (operation) {
        "hide" -> check(dpm.setApplicationHidden(admin, packageName, true)) {
            "Android did not hide the selected application."
        }
        "unhide" -> check(dpm.setApplicationHidden(admin, packageName, false)) {
            "Android did not restore the selected application."
        }
        "suspend" -> check(dpm.setPackagesSuspended(admin, arrayOf(packageName), true).isEmpty()) {
            "Android did not suspend the selected application."
        }
        "resume" -> check(dpm.setPackagesSuspended(admin, arrayOf(packageName), false).isEmpty()) {
            "Android did not resume the selected application."
        }
    }
}


private fun createHeartbeat(
    context: Context,
    preferences: SharedPreferences,
    dpm: DevicePolicyManager,
    admin: ComponentName,
): JSONObject {
    val battery = context.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
    val wifi = runCatching {
        val manager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        manager.connectionInfo?.ssid?.trim('"')?.takeIf { it.isNotBlank() && it != "<unknown ssid>" } ?: "Disconnected"
    }.getOrElse { "Unavailable" }
    val blocks = JSONArray().apply {
        remoteRestrictions.keys.filter { preferences.getBoolean("remote_block_$it", false) }.forEach { put(it) }
        if (preferences.getBoolean(DnsFilterPolicy.PREF_MASTER, false)) put("local_vpn")
        if (ManulHomeLauncher.isActive(preferences)) put("kiosk_or_console")
        if (preferences.getLong(REMOTE_MAINTENANCE_END, 0L) > System.currentTimeMillis()) put("maintenance")
    }
    return JSONObject()
        .put("kind", "heartbeat")
        .put("deviceId", preferences.getString(REMOTE_DEVICE_ID, "managed-device"))
        .put("battery", if (level >= 0 && scale > 0) "${level * 100 / scale}%" else "—")
        .put("wifi", wifi)
        .put("blocks", blocks)
        .put("deviceOwner", dpm.isDeviceOwnerApp(context.packageName))
        .put("issuedAt", System.currentTimeMillis())
}

private fun startRemoteMaintenance(
    context: Context,
    preferences: SharedPreferences,
) {
    val restore = remoteRestrictions.keys.filter { preferences.getBoolean("remote_block_$it", false) }.toSet()
    val end = System.currentTimeMillis() + 15 * 60_000L
    check(preferences.edit()
        .putStringSet(REMOTE_MAINTENANCE_RESTORE, restore)
        .putLong(REMOTE_MAINTENANCE_END, end)
        .commit()) { "Could not save maintenance mode state." }
    val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    val pendingIntent = maintenancePendingIntent(context)
    try {
        // Schedule restoration before relaxing the REMOTE policy. If scheduling fails,
        // the policy remains unchanged and the persisted maintenance state is rolled back.
        alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, end, pendingIntent)
        applyRemoteRestrictionSource(context, preferences)
    } catch (error: Exception) {
        alarm.cancel(pendingIntent)
        try {
            check(preferences.edit()
                .remove(REMOTE_MAINTENANCE_RESTORE)
                .remove(REMOTE_MAINTENANCE_END)
                .commit()) {
                "Could not roll back failed maintenance state."
            }
        } catch (rollbackError: Exception) {
            error.addSuppressed(rollbackError)
        }
        throw error
    }
}

private fun restoreExpiredMaintenance(
    context: Context,
    preferences: SharedPreferences,
    dpm: DevicePolicyManager,
) {
    val end = preferences.getLong(REMOTE_MAINTENANCE_END, 0L)
    if (end <= 0L || end > System.currentTimeMillis() || !dpm.isDeviceOwnerApp(context.packageName)) return
    applyRemoteRestrictionSource(context, preferences)
    check(preferences.edit().remove(REMOTE_MAINTENANCE_RESTORE).remove(REMOTE_MAINTENANCE_END).commit()) {
        "Could not clear maintenance mode state."
    }
    (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(maintenancePendingIntent(context))
    (context.applicationContext as? ManulApplication)?.recordLog("INFO", "REMOTE maintenance mode ended; restrictions restored.")
}

private fun maintenancePendingIntent(context: Context): PendingIntent =
    PendingIntent.getBroadcast(
        context,
        3521,
        Intent(context, RemoteMaintenanceReceiver::class.java).setAction(RemoteMaintenanceReceiver.ACTION_RESTORE),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

private fun enableWifiSleepPolicy(
    context: Context,
    preferences: SharedPreferences,
    dpm: DevicePolicyManager,
    admin: ComponentName,
) {
    if (!dpm.isDeviceOwnerApp(context.packageName)) return
    val current = Settings.Global.getInt(
        context.contentResolver,
        Settings.Global.WIFI_SLEEP_POLICY,
        Settings.Global.WIFI_SLEEP_POLICY_DEFAULT,
    )
    if (!preferences.contains(REMOTE_WIFI_SLEEP_PREVIOUS)) {
        check(preferences.edit().putInt(REMOTE_WIFI_SLEEP_PREVIOUS, current).commit()) {
            "Could not save the current Wi-Fi sleep policy."
        }
    }
    dpm.setGlobalSetting(admin, Settings.Global.WIFI_SLEEP_POLICY, Settings.Global.WIFI_SLEEP_POLICY_NEVER.toString())
}

private fun clearManagedLink(
    context: Context,
    preferences: SharedPreferences,
    dpm: DevicePolicyManager,
    admin: ComponentName,
) {
    if (dpm.isDeviceOwnerApp(context.packageName) && preferences.contains(REMOTE_WIFI_SLEEP_PREVIOUS)) {
        val previous = preferences.getInt(REMOTE_WIFI_SLEEP_PREVIOUS, Settings.Global.WIFI_SLEEP_POLICY_DEFAULT)
        dpm.setGlobalSetting(admin, Settings.Global.WIFI_SLEEP_POLICY, previous.toString())
    }
    SettingPolicyEnforcementManager.setSourceRestrictions(
        context,
        SettingRestrictionSource.REMOTE,
        emptySet(),
    )
    (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(maintenancePendingIntent(context))
    check(preferences.edit()
        .remove(REMOTE_ROLE)
        .remove(REMOTE_SERVER)
        .remove(REMOTE_TOPIC)
        .remove(REMOTE_KEY)
        .remove(REMOTE_DEVICE_ID)
        .remove(REMOTE_WIFI_SLEEP_PREVIOUS)
        .remove(REMOTE_MAINTENANCE_END)
        .remove(REMOTE_MAINTENANCE_RESTORE)
        .remove("remote_block_wifi")
        .remove("remote_block_bluetooth")
        .remove("${REMOTE_SINCE_PREFIX}managed")
        .commit()) { "Could not remove the managed-device pairing." }
    context.stopService(Intent(context, RemoteManagementService::class.java))
}

private fun validateServerUrl(raw: String): String {
    val uri = Uri.parse(raw.trim())
    require(uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() &&
        uri.userInfo == null && uri.query == null && uri.fragment == null
    ) { "Enter an HTTPS server URL without credentials, query, or fragment." }
    return raw.trim().trimEnd('/')
}

private fun startRemoteManagementService(context: Context) {
    ContextCompat.startForegroundService(context, Intent(context, RemoteManagementService::class.java))
}

private fun validateRemoteLink(server: String, topic: String, key: String) {
    validateServerUrl(server)
    require(topic.matches(Regex("[A-Za-z0-9_-]{20,128}"))) { "Invalid private ntfy topic." }
    val decoded = Base64.getUrlDecoder().decode(key)
    require(decoded.size == 32) { "The remote encryption key must be 256 bits." }
}

private fun parsePairingUri(raw: String): Triple<String, String, String> {
    val uri = Uri.parse(raw)
    require(uri.scheme == "manul" && uri.authority == "pair") { "Invalid Manul pairing QR." }
    val server = uri.getQueryParameter("server") ?: error("Pairing server is missing.")
    val topic = uri.getQueryParameter("topic") ?: error("Pairing topic is missing.")
    val key = uri.getQueryParameter("key") ?: error("Pairing key is missing.")
    return Triple(validateServerUrl(server), topic, key)
}

private fun encryptRemoteMessage(key: String, plaintext: String): String {
    val secret = Base64.getUrlDecoder().decode(key)
    val nonce = ByteArray(12).also(SecureRandom()::nextBytes)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(secret, "AES"), GCMParameterSpec(128, nonce))
    val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
    return Base64.getUrlEncoder().withoutPadding().encodeToString(nonce + encrypted)
}

private fun decryptRemoteMessage(key: String, ciphertext: String): String? =
    try {
        val data = Base64.getUrlDecoder().decode(ciphertext)
        require(data.size > 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(Base64.getUrlDecoder().decode(key), "AES"),
            GCMParameterSpec(128, data.copyOfRange(0, 12)),
        )
        cipher.doFinal(data.copyOfRange(12, data.size)).toString(Charsets.UTF_8)
    } catch (_: Exception) {
        null
    }

private fun currentTotp(key: String): String = totp(key, System.currentTimeMillis() / 30_000L)

private fun verifyTotp(key: String, candidate: String): Boolean {
    if (!candidate.matches(Regex("\\d{6}"))) return false
    val step = System.currentTimeMillis() / 30_000L
    return (-1L..1L).any { offset -> constantTimeEquals(totp(key, step + offset), candidate) }
}

private fun totp(key: String, step: Long): String {
    val mac = Mac.getInstance("HmacSHA1")
    mac.init(SecretKeySpec(Base64.getUrlDecoder().decode(key), "HmacSHA1"))
    val digest = mac.doFinal(ByteArray(8) { index -> (step ushr (56 - index * 8)).toByte() })
    val offset = digest.last().toInt() and 0x0f
    val value = (((digest[offset].toInt() and 0x7f) shl 24) or
        ((digest[offset + 1].toInt() and 0xff) shl 16) or
        ((digest[offset + 2].toInt() and 0xff) shl 8) or
        (digest[offset + 3].toInt() and 0xff)) % 1_000_000
    return value.toString().padStart(6, '0')
}

private fun constantTimeEquals(expected: String, actual: String): Boolean {
    if (expected.length != actual.length) return false
    var difference = 0
    for (index in expected.indices) difference = difference or (expected[index].code xor actual[index].code)
    return difference == 0
}

private fun newDeviceId(): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(9).also(SecureRandom()::nextBytes))

private fun makeQrBitmap(content: String): Bitmap {
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 600, 600)
    val pixels = IntArray(matrix.width * matrix.height) { index ->
        if (matrix[index % matrix.width, index / matrix.width]) android.graphics.Color.BLACK
        else android.graphics.Color.WHITE
    }
    return Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, matrix.width, 0, 0, matrix.width, matrix.height)
    }
}

private fun readPairingQr(context: Context, uri: Uri): String {
    val bitmap = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        ?: error("Could not read the selected QR image.")
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    val luminance = ByteArray(pixels.size) { index ->
        val pixel = pixels[index]
        (((android.graphics.Color.red(pixel) * 299) +
            (android.graphics.Color.green(pixel) * 587) +
            (android.graphics.Color.blue(pixel) * 114)) / 1000).toByte()
    }
    val source = RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
    return try {
        MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(source))).text
    } catch (first: Exception) {
        val fallback = com.google.zxing.PlanarYUVLuminanceSource(
            luminance,
            bitmap.width,
            bitmap.height,
            0,
            0,
            bitmap.width,
            bitmap.height,
            false,
        )
        MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(fallback))).text
    } finally {
        bitmap.recycle()
    }
}

private fun JSONArray?.toStringList(): List<String> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optString(it).takeIf(String::isNotBlank) }

private object RemoteTransport {
    fun publish(server: String, topic: String, message: String) {
        validateServerUrl(server)
        val connection = (URL("${server.trimEnd('/')}/$topic").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 10_000
            doOutput = true
            setRequestProperty("Content-Type", "text/plain; charset=utf-8")
        }
        try {
            connection.outputStream.use { it.write(message.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) {
                val detail = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw IllegalStateException("ntfy publish failed (HTTP $code): ${detail.take(200)}")
            }
        } finally {
            connection.disconnect()
        }
    }

    fun poll(server: String, topic: String, since: String?): List<RemoteEvent> {
        validateServerUrl(server)
        val sinceQuery = since?.takeIf(String::isNotBlank)
            ?.let { "&since=${URLEncoder.encode(it, "UTF-8")}" }.orEmpty()
        val connection = (URL("${server.trimEnd('/')}/$topic/json?poll=1$sinceQuery")
            .openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                val detail = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw IllegalStateException("ntfy poll failed (HTTP $code): ${detail.take(200)}")
            }
            return connection.inputStream.bufferedReader().useLines { lines ->
                lines.mapNotNull { line ->
                    val event = JSONObject(line)
                    if (event.optString("event") == "message") {
                        val id = event.optString("id")
                        val body = event.optString("message")
                        if (id.isNotBlank() && body.isNotBlank()) RemoteEvent(id, body) else null
                    } else null
                }.toList()
            }
        } finally {
            connection.disconnect()
        }
    }
}

class RemoteMaintenanceReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_RESTORE = "com.manul.lock.action.RESTORE_REMOTE_MAINTENANCE"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_RESTORE) return
        val app = context.applicationContext as ManulApplication
        val preferences = app.securePreferences
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (preferences.getLong(REMOTE_MAINTENANCE_END, 0L) > System.currentTimeMillis()) {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarm.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                preferences.getLong(REMOTE_MAINTENANCE_END, 0L),
                maintenancePendingIntent(context),
            )
            return
        }
        if (!dpm.isDeviceOwnerApp(context.packageName)) {
            app.recordLog("ERROR", "REMOTE maintenance could not restore restrictions: Device Owner is unavailable.")
            return
        }
        try {
            applyRemoteRestrictionSource(context, preferences)

            check(preferences.edit().remove(REMOTE_MAINTENANCE_RESTORE).remove(REMOTE_MAINTENANCE_END).commit()) {
                "Could not clear maintenance mode state."
            }
            app.recordLog("INFO", "REMOTE maintenance mode ended; restrictions restored.")
        } catch (error: SecurityException) {
            app.recordLog("ERROR", "REMOTE maintenance restoration was denied: ${error.message}")
        } catch (error: IllegalStateException) {
            app.recordLog("ERROR", "REMOTE maintenance restoration failed: ${error.message}")
        }
    }
}

class RemoteManagementService : Service() {
                private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

                override fun onCreate() {
                    super.onCreate()
                    val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        manager.createNotificationChannel(
                            NotificationChannel("manul_remote_management", "Remote management", NotificationManager.IMPORTANCE_LOW),
                        )
                    }
                    val hebrew = securePreferences().getBoolean("hebrew", true)
                    startForeground(
                        7631,
                        NotificationCompat.Builder(this, "manul_remote_management")
                            .setSmallIcon(R.drawable.ic_manul)
                            .setContentTitle(if (hebrew) "ניהול מרחוק פעיל" else "Remote management active")
                            .setContentText(if (hebrew) "המכשיר המנוהל מחובר." else "Managed device is linked.")
                            .setOngoing(true)
                            .build(),
                    )
                    serviceScope.launch { syncManagedDevice() }
                }

                override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
                    if (intent?.action == ACTION_STOP) {
                        stopSelf(startId)
                        return START_NOT_STICKY
                    }
                    return START_STICKY
                }

                override fun onBind(intent: Intent?): IBinder? = null

                override fun onDestroy() {
                    serviceScope.cancel()
                    super.onDestroy()
                }

                private suspend fun syncManagedDevice() {
                    val app = application as ManulApplication
                    val preferences = app.securePreferences
                    val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                    val admin = manulAdminComponent(this)
                    var policySourceInitialized = false
                    var lastHeartbeatAt = 0L
                    var lastErrorText = ""
                    while (serviceScope.isActive) {
                        if (preferences.getString(REMOTE_ROLE, "") != "managed") {
                            stopSelf()
                            return
                        }
                        val server = preferences.getString(REMOTE_SERVER, "").orEmpty()
                        val topic = preferences.getString(REMOTE_TOPIC, "").orEmpty()
                        val key = preferences.getString(REMOTE_KEY, "").orEmpty()
                        try {
                            if (!policySourceInitialized) {
                                val legacyRemoteRestrictions = remoteRestrictions.keys
                                    .filter { preferences.getBoolean("remote_block_$it", false) }
                                    .mapNotNullTo(mutableSetOf()) { remoteRestrictions[it] }
                                SettingPolicyEnforcementManager.adoptLegacyRestrictions(
                                    this,
                                    "setting_policy_remote_legacy_migrated",
                                    legacyRemoteRestrictions,
                                )
                                applyRemoteRestrictionSource(this, preferences)
                                policySourceInitialized = true
                            }
                            validateRemoteLink(server, topic, key)
                            val sinceKey = "${REMOTE_SINCE_PREFIX}managed"
                            val events = RemoteTransport.poll(server, topic, preferences.getString(sinceKey, null))
                            var unlinked = false
                            for (event in events) {
                                val plaintext = decryptRemoteMessage(key, event.message)
                                if (plaintext == null) {
                                    check(preferences.edit().putString(sinceKey, event.id).commit()) {
                                        "Could not save remote-message cursor."
                                    }
                                    continue
                                }
                                try {
                                    val payload = JSONObject(plaintext)
                                    if (payload.optString("kind") == "command") {
                                        val commandId = payload.optString("commandId")
                                        require(commandId.isNotBlank()) { "Remote command has no unique ID." }
                                        val processed = preferences.getStringSet(REMOTE_PROCESSED_COMMANDS, emptySet()).orEmpty()
                                        if (commandId !in processed) {
                                            applyManagedCommand(this, app, preferences, dpm, admin, payload) {
                                                clearManagedLink(this, preferences, dpm, admin)
                                                unlinked = true
                                            }
                                            check(preferences.edit().putStringSet(
                                                REMOTE_PROCESSED_COMMANDS,
                                                (processed + commandId).toList().takeLast(100).toSet(),
                                            ).commit()) { "Could not save remote command history." }
                                        }
                                    }
                                } catch (error: Exception) {
                                    app.recordLog("ERROR", "REMOTE command rejected (${error.javaClass.simpleName}).")
                                }
                                check(preferences.edit().putString(sinceKey, event.id).commit()) {
                                    "Could not save remote-message cursor."
                                }
                                if (unlinked) {
                                    stopSelf()
                                    return
                                }
                            }
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastHeartbeatAt >= 15_000L) {
                                RemoteTransport.publish(
                                    server,
                                    topic,
                                    encryptRemoteMessage(key, createHeartbeat(this, preferences, dpm, admin).toString()),
                                )
                                lastHeartbeatAt = now
                            }
                            restoreExpiredMaintenance(this, preferences, dpm)
                            lastErrorText = ""
                        } catch (error: Exception) {
                            val message = error.localizedMessage ?: error.javaClass.simpleName
                            if (message != lastErrorText) {
                                app.recordLog("WARN", "REMOTE sync failed (${error.javaClass.simpleName}).")
                                lastErrorText = message
                            }
                        }
                        delay(5_000L)
                    }
                }

                private fun securePreferences(): SharedPreferences =
                    (application as ManulApplication).securePreferences

                companion object {
                    const val ACTION_STOP = "com.manul.lock.action.STOP_REMOTE_MANAGEMENT"
                }
            }
