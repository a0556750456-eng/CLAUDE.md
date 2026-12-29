package com.manul.lock

import android.Manifest
import android.annotation.SuppressLint
import android.app.admin.DevicePolicyManager
import android.app.admin.WifiSsidPolicy
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.location.LocationManager
import android.os.UserManager
import android.provider.Settings
import android.content.pm.PackageManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.util.Locale

private val PanelColor = ManulPalette.surface

private fun Context.hasPermission(permission: String) =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

@SuppressLint("MissingPermission")
@Composable
internal fun ManulWifiPopupDialog(
    preferences: SharedPreferences,
    hebrew: Boolean,
    onClose: () -> Unit,
    onSafeExit: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val wifi = remember(context) { context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager }
    var revision by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    var messageIsError by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var scanCompleted by remember { mutableStateOf(false) }
    var retryPending by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<ScanResult?>(null) }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    // Wi-Fi scan access: fine location (all versions) or, on Android 13+,
    // NEARBY_WIFI_DEVICES. With Device/Profile Owner Manul grants these
    // itself silently; without ownership it asks in context here instead
    // of sending the user to Android Settings.
    fun canScan(): Boolean = context.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.hasPermission(Manifest.permission.NEARBY_WIFI_DEVICES))
    fun locationServicesOn(): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            (context.getSystemService(Context.LOCATION_SERVICE) as LocationManager).isLocationEnabled
        } else {
            @Suppress("DEPRECATION")
            Settings.Secure.getInt(context.contentResolver, Settings.Secure.LOCATION_MODE) !=
                Settings.Secure.LOCATION_MODE_OFF
        }
    }.getOrDefault(false)
    fun ensureScanAccess(): Boolean {
        if (!canScan()) {
            // Owner: silent grant of the declared runtime permissions.
            runCatching { grantRuntimePermissionsIfOwner(context) }
        }
        if (canScan() && !locationServicesOn() &&
            !context.hasPermission(Manifest.permission.NEARBY_WIFI_DEVICES)
        ) {
            // Location services off hides scan results on most builds.
            // Owner can turn them on; without ownership the button below
            // opens the exact location screen (Android has no in-app API).
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE)
                as? DevicePolicyManager
            if (dpm != null && (dpm.isDeviceOwnerApp(context.packageName) ||
                    dpm.isProfileOwnerApp(context.packageName))
            ) {
                runCatching { dpm.setLocationEnabled(manulAdminComponent(context), true) }
            }
        }
        return canScan()
    }
    val requestPermissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ ->
        revision++
        if (!canScan()) {
            message = if (hebrew) {
                "בלי הרשאת מיקום/מכשירי Wi-Fi קרובים Android מסתירה את הרשתות. אפשר לאשר שוב בלחיצה על סרוק שוב."
            } else {
                "Without location/nearby-Wi-Fi permission Android hides networks. Tap Scan again to approve."
            }
        }
    }
    fun requestScanPermissions() {
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }.filterNot(context::hasPermission).toTypedArray()
        if (wanted.isNotEmpty()) requestPermissions.launch(wanted)
    }
    LaunchedEffect(Unit) {
        if (!ensureScanAccess()) requestScanPermissions()
        revision++
    }
    fun scan() {
        if (!ensureScanAccess()) {
            requestScanPermissions()
            return
        }
        if (!wifi.isWifiEnabled) {
            message = if (hebrew) "Wi-Fi כבוי; הדליקו אותו למעלה והסריקה תתחיל לבד." else "Wi-Fi is off; turn it on above and scanning starts automatically."
            return
        }
        try {
            scanning = true
            @Suppress("DEPRECATION")
            if (!wifi.startScan()) {
                scanning = false
                // Usually Android scan throttling (foreground: 4 scans /
                // 2 minutes). Cached results stay visible; retry once
                // automatically after a short wait instead of dead-ending.
                retryPending = true
                message = if (hebrew) {
                    "Android הגבילה זמנית את תדירות הסריקה; מוצגות תוצאות קודמות ומנעול תנסה שוב בעוד כ־20 שניות."
                } else {
                    "Android temporarily throttled scanning; showing previous results and retrying in about 20 seconds."
                }
            } else {
                message = ""
            }
        } catch (error: SecurityException) {
            scanning = false
            message = error.localizedMessage ?: "Wi-Fi scan denied"
        }
    }
    // One automatic retry after a throttled/failed scan with no results.
    LaunchedEffect(retryPending) {
        if (retryPending) {
            kotlinx.coroutines.delay(20_000L)
            retryPending = false
            if (wifi.isWifiEnabled && canScan()) scan()
        }
    }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == WifiManager.SCAN_RESULTS_AVAILABLE_ACTION) {
                    scanning = false
                    scanCompleted = true
                    @Suppress("DEPRECATION")
                    val updated = intent.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false)
                    if (!updated) {
                        retryPending = true
                        message = if (hebrew) {
                            "הסריקה לא הושלמה (ייתכן שהוגבלה בידי Android); מוצגות תוצאות קודמות ומנעול תנסה שוב."
                        } else {
                            "Scan did not complete (Android may have throttled it); showing previous results and retrying."
                        }
                    } else {
                        message = ""
                    }
                }
                revision++
            }
        }
        val filter = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION).apply {
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    val enabled = remember(revision) { wifi.isWifiEnabled }
    val locationGranted = canScan()
    LaunchedEffect(enabled, locationGranted) {
        if (enabled && locationGranted) scan()
    }
    val info = remember(revision) { runCatching { wifi.connectionInfo }.getOrNull() }
    val networks = remember(revision, enabled) {
        if (!enabled || !canScan()) emptyList()
        else try {
            wifi.scanResults.orEmpty().filter { !it.SSID.isNullOrBlank() }
                .sortedByDescending { it.level }.distinctBy { it.SSID }
        } catch (error: SecurityException) {
            android.util.Log.w("ManulWifi", "Cannot read scan results", error)
            emptyList()
        }
    }
    val wifiPolicy = remember(context, preferences, revision) { readWifiPolicy(context, preferences) }
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = PanelColor,
        title = { Text(if (hebrew) "רשתות Wi-Fi" else "Wi-Fi networks") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(if (hebrew) "Wi-Fi" else "Wi-Fi")
                    Switch(checked = enabled, colors = manulSwitchColors(), onCheckedChange = { desired ->
                        try {
                            val accepted = wifi.setWifiEnabled(desired)
                            if (!accepted && wifi.isWifiEnabled != desired) {
                                // Android 10+ silent-toggle limit: open
                                // Android's floating Wi-Fi panel above
                                // Manul outside Lock Task, else explain.
                                QuickTileSupport.logFailure(
                                    context, "Wi-Fi", desired,
                                    "setWifiEnabled לא שינה מצב (מגבלת Android 10+)",
                                )
                                if (!QuickTileSupport.openConnectivityPanel(context, wifiOnly = true)) {
                                    message = if (hebrew) {
                                        "Android חוסמת הדלקת/כיבוי Wi-Fi מאפליקציה בתוך הקיוסק. צאו עם סיסמת מנהל כדי לשנות מהחלון של Android."
                                    } else {
                                        "Android blocks app Wi-Fi toggles inside the kiosk. Exit with the master password to toggle from Android's panel."
                                    }
                                }
                            }
                        } catch (error: SecurityException) {
                            QuickTileSupport.logFailure(
                                context, "Wi-Fi", desired, "setWifiEnabled נדחה", error,
                            )
                            message = if (hebrew) "Android דחתה את שינוי ה־Wi-Fi. הפרטים נרשמו ביומן התקלות."
                            else "Android denied the Wi-Fi change. Details were logged."
                        }
                    })
                }
                OutlinedButton(onClick = ::scan, modifier = Modifier.fillMaxWidth()) { Text(if (hebrew) "סרוק שוב" else "Scan again") }
                if (enabled && info != null && info.networkId >= 0) {
                    val ip = info.ipAddress
                    Card(colors = manulCardColors()) {
                        Column(Modifier.fillMaxWidth().padding(12.dp)) {
                            Text("${if (hebrew) "מחובר" else "Connected"}: ${info.ssid.orEmpty().removeSurrounding("\"")}")
                            Text("${WifiManager.calculateSignalLevel(info.rssi, 5)}/4 · ${info.linkSpeed} Mbps · ${ip and 255}.${ip shr 8 and 255}.${ip shr 16 and 255}.${ip shr 24 and 255}")
                            TextButton(onClick = {
                                try {
                                    if (!wifi.disconnect()) message = if (hebrew) "Android לא אפשר להתנתק מרשת זו." else "Android did not allow disconnecting this network."
                                    else message = if (hebrew) "בקשת ניתוק נשלחה; שכחת רשתות מוגבלת על ידי Android." else "Disconnect requested; forgetting networks is restricted by Android."
                                } catch (error: SecurityException) { message = error.localizedMessage ?: "Disconnect denied" }
                            }) { Text(if (hebrew) "התנתק / שכח" else "Disconnect / forget") }
                        }
                    }
                }
                if (wifiPolicy.error != null) {
                    Text(if (hebrew) "לא ניתן לקרוא את מדיניות ה-Wi-Fi; הרשתות הוסתרו." else "Wi-Fi policy could not be read; networks are hidden.", color = MaterialTheme.colorScheme.error)
                }
                if (enabled && scanning) {
                    Text(if (hebrew) "סורק רשתות…" else "Scanning for networks…")
                }
                if (enabled && !locationServicesOn() &&
                    !context.hasPermission(Manifest.permission.NEARBY_WIFI_DEVICES)
                ) {
                    Text(
                        if (hebrew) {
                            "שירותי המיקום כבויים, ולכן Android מסתירה תוצאות סריקה."
                        } else {
                            "Location services are off, so Android hides scan results."
                        },
                        color = MaterialTheme.colorScheme.error,
                    )
                    if (ManulHomeLauncher.currentMode(preferences) == null) {
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS),
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (hebrew) "הפעלת שירותי מיקום" else "Turn on location services")
                        }
                    }
                }
                if (enabled && !scanning && scanCompleted && networks.isEmpty()) {
                    Text(
                        if (hebrew) {
                            "לא נמצאו רשתות בסריקה האחרונה. לחצו סרוק שוב; אם זה חוזר, בדקו ש־Wi-Fi ושירותי המיקום פעילים."
                        } else {
                            "No networks in the last scan. Tap Scan again; if it repeats, check Wi-Fi and location services."
                        },
                    )
                }
                networks.filter { wifiPolicy.allows(it.SSID) }.forEach { network ->
                    OutlinedButton(onClick = { selected = network; password = ""; showPassword = false }, modifier = Modifier.fillMaxWidth().stageNineFocusRing()) {
                        Text("${network.SSID} · ${WifiManager.calculateSignalLevel(network.level, 5)}/4 ${if (isSecured(network)) "🔒" else ""}")
                    }
                }
                if (message.isNotBlank()) {
                    Text(
                        message,
                        color = if (messageIsError) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(if (hebrew) "סגור" else "Close") } },
        dismissButton = if (onSafeExit != null) {
            {
                TextButton(onClick = onSafeExit) {
                    Text(if (hebrew) "יציאה בטוחה" else "Safe exit")
                }
            }
        } else {
            null
        },
    )
    selected?.let { network ->
        AlertDialog(
            onDismissRequest = { selected = null },
            containerColor = PanelColor,
            title = { Text(network.SSID) },
            text = {
                Column {
                    if (isSecured(network)) {
                        OutlinedTextField(
                            value = password, onValueChange = { password = it },
                            label = { Text(if (hebrew) "סיסמה" else "Password") },
                            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        )
                        TextButton(onClick = { showPassword = !showPassword }) {
                            Text(if (showPassword) (if (hebrew) "הסתר" else "Hide") else (if (hebrew) "הצג" else "Show"))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    try {
                        check(readWifiPolicy(context, preferences).allows(network.SSID)) { "This network is blocked by the Wi-Fi policy." }
                        val direct = connectWifi(context, wifi, network, password)
                        message = if (hebrew) {
                            if (!direct) "הרשת הוצעה ל-Android; ייתכן שיידרש אישור והחיבור אינו מיידי."
                            else "בקשת החיבור נשלחה ל-Android."
                        } else {
                            if (!direct) "Network suggested to Android; approval may be required and connection is not immediate."
                            else "Connection requested from Android."
                        }
                        selected = null
                    } catch (error: IllegalArgumentException) {
                        message = error.localizedMessage ?: "Invalid Wi-Fi credentials"
                        selected = null
                    } catch (error: IllegalStateException) {
                        message = error.localizedMessage ?: "Wi-Fi connection unavailable"
                        selected = null
                    } catch (error: SecurityException) {
                        message = error.localizedMessage ?: "Wi-Fi connection denied"
                        selected = null
                    }
                }) { Text(if (hebrew) "התחבר" else "Connect") }
            },
            dismissButton = { TextButton(onClick = { selected = null }) { Text(if (hebrew) "ביטול" else "Cancel") } },
        )
    }
}

internal data class WifiFilter(val allowList: Boolean?, val ssids: Set<String>, val error: String? = null) {
    fun allows(ssid: String): Boolean = when (allowList) {
        true -> ssid in ssids
        false -> ssid !in ssids
        null -> true
    }
}

private fun readWifiPolicy(context: Context, preferences: SharedPreferences): WifiFilter {
    // Merge both sources instead of letting one hide the other: the
    // DevicePolicyManager SSID policy and Manul's own allowlist are
    // independent constraints, and a network must satisfy both.
    val localAllowlist = if (preferences.getBoolean("wifi_allowlist", false)) {
        preferences.getStringSet("allowed_wifi_ssids", emptySet()).orEmpty().toSet()
    } else {
        null
    }
    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        (dpm.isDeviceOwnerApp(context.packageName) || dpm.isProfileOwnerApp(context.packageName))
    ) {
        try {
            val policy = dpm.wifiSsidPolicy
            if (policy != null) {
                val policySsids = policy.ssids.mapTo(mutableSetOf()) {
                    it.bytes.toString(Charsets.UTF_8)
                }
                return when (policy.policyType) {
                    WifiSsidPolicy.WIFI_SSID_POLICY_TYPE_ALLOWLIST -> WifiFilter(
                        true,
                        // Intersection of the two allowlists.
                        if (localAllowlist == null) policySsids
                        else policySsids.intersect(localAllowlist),
                    )
                    WifiSsidPolicy.WIFI_SSID_POLICY_TYPE_DENYLIST ->
                        if (localAllowlist == null) {
                            WifiFilter(false, policySsids)
                        } else {
                            // Local allowlist minus the policy denylist.
                            WifiFilter(true, localAllowlist - policySsids)
                        }
                    else -> WifiFilter(true, emptySet(), "Unknown Wi-Fi policy")
                }
            }
        } catch (error: SecurityException) {
            android.util.Log.e("ManulWifi", "Cannot read Wi-Fi policy", error)
            return WifiFilter(true, emptySet(), error.message ?: "Wi-Fi policy unavailable")
        }
    }
    return if (localAllowlist != null) {
        WifiFilter(true, localAllowlist)
    } else WifiFilter(null, emptySet())
}

private fun isSecured(network: ScanResult): Boolean =
    listOf("WEP", "PSK", "SAE", "EAP", "OWE").any { network.capabilities.contains(it, ignoreCase = true) }

@Suppress("DEPRECATION")
private fun connectWifi(context: Context, wifi: WifiManager, network: ScanResult, password: String): Boolean {
    val capabilities = network.capabilities.uppercase(Locale.ROOT)
    require("EAP" !in capabilities && "WEP" !in capabilities && "OWE" !in capabilities) {
        "Enterprise, WEP and enhanced-open networks are not supported here."
    }
    val secured = isSecured(network)
    if (secured) require(password.length in 8..63) { "A WPA passphrase must contain 8–63 characters." }
    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    val owner = dpm.isDeviceOwnerApp(context.packageName) || dpm.isProfileOwnerApp(context.packageName)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || owner) {
        require(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q || "SAE" !in capabilities || "PSK" in capabilities) {
            "WPA3 requires Android 10 or later."
        }
        val config = WifiConfiguration().apply {
            SSID = "\"${network.SSID.replace("\\", "\\\\").replace("\"", "\\\"")}\""
            allowedKeyManagement.clear()
            if (secured) {
                preSharedKey = "\"${password.replace("\\", "\\\\").replace("\"", "\\\"")}\""
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && "SAE" in capabilities && "PSK" !in capabilities) {
                    allowedKeyManagement.set(WifiConfiguration.KeyMgmt.SAE)
                } else {
                    allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK)
                }
            } else allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
        }
        val id = wifi.addNetwork(config)
        if (id >= 0) {
            check(wifi.enableNetwork(id, true)) { "Android rejected the Wi-Fi connection." }
            return true
        }
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) { "Android rejected the Wi-Fi configuration." }
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val builder = WifiNetworkSuggestion.Builder().setSsid(network.SSID)
        if ("SAE" in capabilities && "PSK" !in capabilities) builder.setWpa3Passphrase(password)
        else if (secured) builder.setWpa2Passphrase(password)
        val result = wifi.addNetworkSuggestions(listOf(builder.build()))
        check(result == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS) { "Wi-Fi suggestion rejected ($result)." }
        return false
    }
    error("Wi-Fi connection is unavailable.")
}

@SuppressLint("MissingPermission")
@Composable
internal fun ManulBluetoothPopupDialog(
    hebrew: Boolean,
    onClose: () -> Unit,
    onSafeExit: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val adapter = remember(context) { context.getSystemService(BluetoothManager::class.java)?.adapter }
    var revision by remember { mutableIntStateOf(0) }
    var profileRevision by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    var nearby by remember { mutableStateOf<Map<String, Pair<BluetoothDevice, Int>>>(emptyMap()) }
    var nearbyNames by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var connected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var discovering by remember { mutableStateOf(false) }
    var scanAfterPermission by remember { mutableStateOf(false) }
    var messageIsError by remember { mutableStateOf(false) }
    var pendingConnectAddress by remember { mutableStateOf<String?>(null) }
    var profileProxies by remember { mutableStateOf<Map<Int, BluetoothProfile>>(emptyMap()) }
    val popupDisposed = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val bleScanRef = remember {
        java.util.concurrent.atomic.AtomicReference<
            Pair<android.bluetooth.le.BluetoothLeScanner, android.bluetooth.le.ScanCallback>?,
            >(null)
    }
    // Android 12+: BLUETOOTH_SCAN (neverForLocation) + BLUETOOTH_CONNECT,
    // no location permission. Older Android needs fine location only for
    // discovery; turning Bluetooth on/off itself needs no runtime grant.
    // With Device/Profile Owner Manul grants these itself silently;
    // without ownership it asks in context here.
    val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    fun canToggle(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        context.hasPermission(Manifest.permission.BLUETOOTH_CONNECT)
    var permissionRevision by remember { mutableIntStateOf(0) }
    val hasPermission = remember(permissionRevision, revision) {
        permissions.all(context::hasPermission)
    }
    fun showMessage(text: String, isError: Boolean = false) {
        message = text
        messageIsError = isError
    }
    // Errors are inline and self-clearing: a Bluetooth failure must
    // never leave a stuck layer over the admin menu/password gate.
    LaunchedEffect(message, messageIsError) {
        if (messageIsError && message.isNotBlank()) {
            kotlinx.coroutines.delay(10_000L)
            if (messageIsError) showMessage("")
        }
    }
    fun bluetoothBlockedByPolicy(): Boolean = runCatching {
        val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager
        userManager?.hasUserRestriction(UserManager.DISALLOW_BLUETOOTH) == true
    }.getOrDefault(false)
    val requestEnableBluetooth = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        revision++
        val on = adapter != null && runCatching { adapter.isEnabled }.getOrDefault(false)
        if (on) {
            showMessage("")
        } else {
            showMessage(
                if (hebrew) {
                    "Bluetooth לא הופעל. אפשר לאשר שוב במתג, לסגור את החלון, או לצאת בבטחה עם סיסמת מנהל."
                } else {
                    "Bluetooth was not turned on. Approve again with the switch, close this panel, or safe-exit with the master password."
                },
                isError = true,
            )
        }
    }
    fun bluetoothDenied(actionHe: String, actionEn: String) {
        showMessage(
            if (hebrew) {
                "Android דחתה את $actionHe. בדקו שההרשאות מאושרות ונסו שוב."
            } else {
                "Android denied $actionEn. Check the permissions and try again."
            },
            isError = true,
        )
    }
    fun requestBluetoothOn() {
        if (adapter == null) {
            showMessage(
                if (hebrew) "Bluetooth אינו זמין במכשיר." else "Bluetooth is unavailable.",
                isError = true,
            )
            return
        }
        if (bluetoothBlockedByPolicy()) {
            showMessage(
                if (hebrew) {
                    "Bluetooth חסום בהגנה פעילה. כבו את חסימת ה־Bluetooth בהגדרות עם סיסמת מנהל ואז נסו שוב."
                } else {
                    "Bluetooth is blocked by an active protection. Turn off the Bluetooth block in settings with the master password, then retry."
                },
                isError = true,
            )
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !QuickTileSupport.isOwner(context)
        ) {
            // Android 13+ removed silent enable()/disable() for ordinary
            // apps, but Device Owner, Profile Owner and system apps are
            // explicitly exempt. Without ownership,
            // ACTION_REQUEST_ENABLE is the supported path and shows
            // Android's own approval inside this activity. If Lock Task
            // hides that dialog, the result callback still reports the
            // real state and this panel stays closable.
            try {
                requestEnableBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            } catch (error: RuntimeException) {
                android.util.Log.w("ManulBluetooth", "Cannot request Bluetooth enable", error)
                showMessage(
                    if (hebrew) {
                        "Android לא פתחה אישור להפעלת Bluetooth. סגרו את החלון ונסו שוב, או צאו בבטחה עם סיסמת מנהל."
                    } else {
                        "Android did not open the Bluetooth enable approval. Close this panel and retry, or safe-exit with the master password."
                    },
                    isError = true,
                )
            }
            return
        }
        try {
            @Suppress("DEPRECATION")
            val changed = adapter.enable()
            if (!changed && !runCatching { adapter.isEnabled }.getOrDefault(false)) {
                showMessage(
                    if (hebrew) "Android דחתה את הפעלת ה־Bluetooth. נסו שוב או סגרו את החלון."
                    else "Android denied turning Bluetooth on. Retry or close this panel.",
                    isError = true,
                )
            } else {
                showMessage("")
            }
        } catch (error: RuntimeException) {
            android.util.Log.w("ManulBluetooth", "Bluetooth enable denied", error)
            bluetoothDenied("הפעלת ה־Bluetooth", "turning Bluetooth on")
        }
    }
    val requestPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        permissionRevision++
        revision++
        if (!permissions.all(context::hasPermission)) {
            scanAfterPermission = false
            showMessage(
                if (hebrew) {
                    "בלי הרשאות Bluetooth Android מסתירה מכשירים. אפשר לאשר שוב בלחיצה על חפש מכשירים."
                } else {
                    "Without Bluetooth permissions Android hides devices. Tap Find devices to approve again."
                },
                isError = true,
            )
        } else {
            showMessage("")
        }
    }
    fun ensureBluetoothAccess(): Boolean {
        if (!permissions.all(context::hasPermission)) {
            runCatching { grantRuntimePermissionsIfOwner(context) }
            permissionRevision++
        }
        return permissions.all(context::hasPermission)
    }
    fun requestMissingPermissions() {
        val requested = permissions.filterNot(context::hasPermission).toTypedArray()
        if (requested.isEmpty()) return
        try {
            requestPermissions.launch(requested)
        } catch (error: RuntimeException) {
            android.util.Log.w("ManulBluetooth", "Cannot request Bluetooth permissions", error)
            scanAfterPermission = false
            bluetoothDenied("בקשת הרשאות ה־Bluetooth", "the Bluetooth permission request")
        }
    }
    fun locationServicesEnabled(): Boolean = runCatching {
        (context.getSystemService(Context.LOCATION_SERVICE) as LocationManager).isLocationEnabled
    }.getOrDefault(false)
    fun ensureDiscoveryLocation(): Boolean {
        // Android 11 and older hides classic/BLE discovery results
        // unless location services are on, even with fine-location
        // permission. Android 12+ uses BLUETOOTH_SCAN neverForLocation.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S || locationServicesEnabled()) return true
        runCatching {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            if (dpm.isDeviceOwnerApp(context.packageName)) {
                dpm.setLocationEnabled(manulAdminComponent(context), true)
            }
        }
        if (locationServicesEnabled()) return true
        showMessage(
            if (hebrew) {
                "שירותי המיקום כבויים, ובאנדרואיד זה Android מסתירה מכשירי Bluetooth בלי מיקום. הדליקו מיקום ונסו שוב."
            } else {
                "Location services are off, and this Android version hides Bluetooth devices without location. Turn location on and try again."
            },
            isError = true,
        )
        return false
    }
    fun stopBleScan() {
        val active = bleScanRef.getAndSet(null) ?: return
        runCatching { active.first.stopScan(active.second) }
            .onFailure { android.util.Log.w("ManulBluetooth", "Cannot stop BLE scan", it) }
    }
    fun startBleScan(): Boolean {
        val scanner = adapter?.bluetoothLeScanner ?: return false
        if (bleScanRef.get() != null) return true
        val callback = object : android.bluetooth.le.ScanCallback() {
            override fun onScanResult(callbackType: Int, result: android.bluetooth.le.ScanResult?) {
                if (result == null || popupDisposed.get()) return
                handleBleResult(result)
            }
            override fun onBatchScanResults(results: MutableList<android.bluetooth.le.ScanResult>?) {
                if (popupDisposed.get()) return
                results.orEmpty().forEach { handleBleResult(it) }
            }
            override fun onScanFailed(errorCode: Int) {
                android.util.Log.w("ManulBluetooth", "BLE scan failed: $errorCode")
            }
            private fun handleBleResult(result: android.bluetooth.le.ScanResult) {
                try {
                    val device = result.device ?: return
                    val address = device.address ?: return
                    if (address.isBlank()) return
                    val foundName = cleanBluetoothName(result.scanRecord?.deviceName, address)
                        ?: cleanBluetoothName(runCatching { device.name }.getOrNull(), address)
                        ?: cleanBluetoothName(
                            runCatching {
                                if (Build.VERSION.SDK_INT >= 30) device.alias else null
                            }.getOrNull(), address,
                        )
                    if (foundName != null) nearbyNames = nearbyNames + (address to foundName)
                    nearby = nearby + (address to (device to result.rssi))
                } catch (error: RuntimeException) {
                    android.util.Log.w("ManulBluetooth", "BLE result unreadable", error)
                }
            }
        }
        val settings = android.bluetooth.le.ScanSettings.Builder()
            .setScanMode(android.bluetooth.le.ScanSettings.SCAN_MODE_BALANCED)
            .build()
        return try {
            scanner.startScan(null, settings, callback)
            bleScanRef.set(scanner to callback)
            true
        } catch (error: RuntimeException) {
            android.util.Log.w("ManulBluetooth", "BLE scan denied", error)
            false
        }
    }
    fun stopDiscovery() {
        stopBleScan()
        if (adapter != null) {
            try { adapter.cancelDiscovery() }
            catch (error: RuntimeException) {
                android.util.Log.w("ManulBluetooth", "Cannot stop classic discovery", error)
            }
        }
        discovering = false
    }
    fun startDiscovery() {
        if (adapter == null) {
            showMessage(
                if (hebrew) "Bluetooth אינו זמין במכשיר." else "Bluetooth is unavailable.",
                isError = true,
            )
            return
        }
        val adapterOn = runCatching { adapter.isEnabled }.getOrDefault(false)
        if (!adapterOn) {
            showMessage(
                if (hebrew) "Bluetooth כבוי; הדליקו אותו למעלה ונסו שוב."
                else "Bluetooth is off; turn it on above and try again.",
                isError = true,
            )
            return
        }
        if (!ensureBluetoothAccess()) {
            scanAfterPermission = true
            requestMissingPermissions()
            return
        }
        if (!ensureDiscoveryLocation()) return
        val alreadyDiscovering = discovering ||
            runCatching { adapter.isDiscovering }.getOrDefault(false)
        if (alreadyDiscovering) {
            // A second tap used to clear the list and report failure
            // because Android returns false when discovery is running.
            discovering = true
            showMessage(if (hebrew) "מחפש מכשירים…" else "Searching for devices…")
            return
        }
        nearby = emptyMap()
        nearbyNames = emptyMap()
        // Classic discovery only, like Switch: running a BLE scan at
        // the same time starves classic discovery on some devices and
        // the nearby list stays empty. Classic asks for the real name.
        val bleStarted = false
        val classicStarted = try {

            adapter.startDiscovery()
        } catch (error: SecurityException) {
            android.util.Log.w("ManulBluetooth", "Classic discovery denied", error)
            false
        } catch (error: RuntimeException) {
            android.util.Log.w("ManulBluetooth", "Classic discovery failed", error)
            false
        }
        discovering = classicStarted || bleStarted
        if (discovering) {
            showMessage(if (hebrew) "מחפש מכשירים…" else "Searching for devices…")
        } else {
            showMessage(
                if (hebrew) {
                    "Android דחתה את חיפוש ה־Bluetooth. בדקו הרשאות ומיקום ונסו שוב."
                } else {
                    "Android denied Bluetooth search. Check permissions and location, then try again."
                },
                isError = true,
            )
        }
        revision++
    }
    LaunchedEffect(hasPermission, scanAfterPermission) {
        if (hasPermission && scanAfterPermission) {
            scanAfterPermission = false
            startDiscovery()
        }
    }
    // Classic discovery takes about 12 seconds, and real device names
    // often arrive afterwards via ACTION_NAME_CHANGED. Bound the whole
    // search window at 30 seconds so names are not cut off, and always
    // show a final result.
    LaunchedEffect(discovering) {
        if (discovering) {
            // Battery: BLE only helps find devices early; stop it
            // after 12 seconds and let classic discovery deliver the
            // real names for the rest of the window.
            kotlinx.coroutines.delay(12_000L)
            if (discovering) stopBleScan()
            kotlinx.coroutines.delay(18_000L)
            if (discovering) {
                stopDiscovery()
                showMessage(
                    if (nearby.isEmpty()) {
                        if (hebrew) {
                            "החיפוש הסתיים ולא נמצאו מכשירים. הפעילו מצב צימוד במכשיר השני ונסו שוב."
                        } else {
                            "Search finished with no devices. Put the other device in pairing mode and try again."
                        }
                    } else {
                        if (hebrew) "החיפוש הסתיים. נמצאו ${nearby.size} מכשירים בסביבה."
                        else "Search finished. Found ${nearby.size} nearby devices."
                    },
                )
            }
        }
    }
    LaunchedEffect(pendingConnectAddress) {
        val pending = pendingConnectAddress ?: return@LaunchedEffect
        kotlinx.coroutines.delay(12_000L)
        if (pendingConnectAddress == pending && pending !in connected) {
            pendingConnectAddress = null
            showMessage(
                if (hebrew) {
                    "החיבור לא הושלם. ודאו שהמכשיר דלוק וקרוב ונסו שוב."
                } else {
                    "Connection did not complete. Make sure the device is on and nearby, then retry."
                },
                isError = true,
            )
        }
    }
    LaunchedEffect(Unit) {
        if (!ensureBluetoothAccess()) requestMissingPermissions()
        revision++
    }
    DisposableEffect(context, hasPermission) {
        // Permission change disposes and re-registers this effect; the
        // disposed flag must reset or search results stay dead until
        // the panel is closed and reopened.
        popupDisposed.set(false)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (popupDisposed.get()) return
                if ((intent.action == BluetoothDevice.ACTION_NAME_CHANGED ||
                        intent.action == "android.bluetooth.device.action.ALIAS_CHANGED") &&
                    permissions.all(context::hasPermission)
                ) {
                    @Suppress("DEPRECATION")
                    val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                    val address = runCatching { device?.address }.getOrNull()
                    val changedName = cleanBluetoothName(
                        intent.getStringExtra(BluetoothDevice.EXTRA_NAME), address,
                    ) ?: cleanBluetoothName(
                        runCatching { device?.name }.getOrNull(), address,
                    )
                    if (!address.isNullOrBlank() && changedName != null) {
                        nearbyNames = nearbyNames + (address to changedName)
                    }
                }
                if (intent.action == BluetoothDevice.ACTION_FOUND &&
                    permissions.all(context::hasPermission)
                ) {
                    @Suppress("DEPRECATION")
                    val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                    if (device != null) {
                        val rssi = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE).toInt()
                        try {
                            val address = device.address
                            if (!address.isNullOrBlank()) {
                                val foundName = cleanBluetoothName(
                                    intent.getStringExtra(BluetoothDevice.EXTRA_NAME), address,
                                ) ?: cleanBluetoothName(
                                    runCatching { device.name }.getOrNull(), address,
                                ) ?: cleanBluetoothName(
                                    runCatching {
                                        if (android.os.Build.VERSION.SDK_INT >= 30) device.alias else null
                                    }.getOrNull(), address,
                                )
                                if (foundName == null) {
                                    // Ask Android to fetch the real remote
                                    // name; ACTION_NAME_CHANGED updates row.
                                    runCatching { device.fetchUuidsWithSdp() }
                                }
                                if (foundName != null) {
                                    nearbyNames = nearbyNames + (address to foundName)
                                }
                                nearby = nearby + (address to (device to rssi))
                            }
                        } catch (error: SecurityException) {
                            android.util.Log.w("ManulBluetooth", "Found device denied", error)
                        } catch (error: RuntimeException) {
                            android.util.Log.w("ManulBluetooth", "Found device unreadable", error)
                        }
                    }
                }
                when (intent.action) {
                    BluetoothAdapter.ACTION_DISCOVERY_STARTED -> discovering = true
                    BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                        // Classic discovery ends after ~12s; restart it
                        // inside the 30s window so late names/devices
                        // still arrive instead of an empty list.
                        if (discovering && adapter != null &&
                            runCatching { adapter.isEnabled }.getOrDefault(false)
                        ) {
                            runCatching { adapter.startDiscovery() }
                        }
                        if (nearby.isEmpty() && !discovering) {
                            showMessage(
                                if (hebrew) {
                                    "לא נמצאו מכשירים. ודאו שהמכשיר במצב צימוד ונסו שוב."
                                } else {
                                    "No devices found. Make sure the device is in pairing mode and try again."
                                },
                            )
                        } else {
                            showMessage("")
                        }
                    }
                    BluetoothAdapter.ACTION_STATE_CHANGED -> {
                        val state = intent.getIntExtra(
                            BluetoothAdapter.EXTRA_STATE,
                            BluetoothAdapter.ERROR,
                        )
                        if (state == BluetoothAdapter.STATE_OFF ||
                            state == BluetoothAdapter.STATE_TURNING_OFF
                        ) {
                            discovering = false
                        }
                    }
                    BluetoothDevice.ACTION_ACL_CONNECTED,
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                        @Suppress("DEPRECATION")
                        val device = intent.getParcelableExtra<BluetoothDevice>(
                            BluetoothDevice.EXTRA_DEVICE,
                        )
                        val address = runCatching { device?.address }.getOrNull()
                        if (!address.isNullOrBlank()) {
                            connected = if (intent.action == BluetoothDevice.ACTION_ACL_CONNECTED) {
                                connected + address
                            } else {
                                connected - address
                            }
                            if (intent.action == BluetoothDevice.ACTION_ACL_CONNECTED) {
                                // Connection succeeded: never leave a red
                                // error from the connect request behind.
                                if (pendingConnectAddress == address ||
                                    pendingConnectAddress == null
                                ) {
                                    pendingConnectAddress = null
                                    showMessage(
                                        if (hebrew) "מחובר." else "Connected.",
                                    )
                                }
                            }
                        }
                    }
                    BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                        @Suppress("DEPRECATION")
                        val device = intent.getParcelableExtra<BluetoothDevice>(
                            BluetoothDevice.EXTRA_DEVICE,
                        )
                        val bondState = intent.getIntExtra(
                            BluetoothDevice.EXTRA_BOND_STATE,
                            BluetoothDevice.BOND_NONE,
                        )
                        if (device != null && bondState == BluetoothDevice.BOND_BONDED &&
                            runCatching { device.address }.getOrNull() == pendingConnectAddress
                        ) {
                            // Pairing finished: connect now instead of
                            // leaving the user with a paired-but-dead row.
                            val done = invokeBluetoothProfileAction(
                                profileProxies,
                                device,
                                connect = true,
                            )
                            showMessage(
                                if (done) {
                                    if (hebrew) "הצימוד הושלם ובקשת החיבור נשלחה."
                                    else "Pairing complete; connection requested."
                                } else {
                                    if (hebrew) "הצימוד הושלם. לחצו חבר כדי להתחבר."
                                    else "Pairing complete. Tap Connect to connect."
                                },
                            )
                            pendingConnectAddress = null
                        }
                    }
                }
                revision++
            }
        }
        val filter = IntentFilter(BluetoothDevice.ACTION_FOUND).apply {
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_NAME_CHANGED)
            if (android.os.Build.VERSION.SDK_INT >= 30) addAction(BluetoothDevice.ACTION_ALIAS_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        onDispose {
            // Never write Compose state from onDispose: disposal runs
            // while composition changes are applied, and the old
            // stopDiscovery() state writes crashed here. Stop the
            // scans directly; the panel is gone either way.
            popupDisposed.set(true)
            runCatching { context.unregisterReceiver(receiver) }
            bleScanRef.getAndSet(null)?.let { active ->
                runCatching { active.first.stopScan(active.second) }
            }
            if (adapter != null) {
                runCatching { adapter.cancelDiscovery() }
            }
        }
    }
    DisposableEffect(adapter, hasPermission) {
        // Android Bluetooth profile callbacks may arrive while this effect is being disposed.
        // A concurrent map keeps callback removals and disposal iteration safe.
        val proxies = java.util.concurrent.ConcurrentHashMap<Int, BluetoothProfile>()
        profileProxies = emptyMap()
        var disposed = false
        val listener = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                if (disposed) {
                    runCatching { adapter?.closeProfileProxy(profile, proxy) }
                    return
                }
                proxies[profile] = proxy
                profileProxies = proxies.toMap()
                try {
                    connected = proxies.values.flatMap { it.connectedDevices.orEmpty() }
                        .mapNotNull { runCatching { it.address }.getOrNull() }
                        .filter { it.isNotBlank() }
                        .toSet()
                } catch (error: RuntimeException) {
                    android.util.Log.w("ManulBluetooth", "Cannot read connected devices", error)
                }
            }
            override fun onServiceDisconnected(profile: Int) {
                if (disposed) return
                proxies.remove(profile)
                profileProxies = proxies.toMap()
                try {
                    connected = proxies.values.flatMap { it.connectedDevices.orEmpty() }
                        .mapNotNull { runCatching { it.address }.getOrNull() }
                        .filter { it.isNotBlank() }
                        .toSet()
                } catch (error: RuntimeException) {
                    android.util.Log.w("ManulBluetooth", "Cannot read connected devices", error)
                }
            }
        }
        if (adapter != null && hasPermission &&
            runCatching { adapter.isEnabled }.getOrDefault(false)
        ) {
            listOf(
                BluetoothProfile.A2DP,
                BluetoothProfile.HEADSET,
                BluetoothProfile.HID_DEVICE,
                // HID_HOST (4) and PAN (5) are hidden BluetoothProfile
                // constants, so they cannot be referenced by name.
                4,
                5,
                BluetoothProfile.GATT,
            ).forEach {
                try { adapter.getProfileProxy(context, listener, it) }
                catch (error: RuntimeException) {
                    android.util.Log.w("ManulBluetooth", "Profile $it unavailable", error)
                }
            }
        }
        onDispose {
            // No Compose state writes in onDispose (crash path above).
            disposed = true
            proxies.forEach { (profile, proxy) ->
                runCatching { adapter?.closeProfileProxy(profile, proxy) }
            }
        }

    }
    val enabled = remember(adapter, revision, permissionRevision) {
        adapter != null && runCatching { adapter.isEnabled }.getOrDefault(false)
    }
    val bonded = remember(adapter, revision, hasPermission) {
        if (adapter == null || !hasPermission || !enabled) emptyList() else try {
            adapter.bondedDevices.orEmpty()
                .sortedBy { runCatching { it.name }.getOrNull().orEmpty() }
        } catch (error: RuntimeException) {
            android.util.Log.w("ManulBluetooth", "Cannot read bonded devices", error)
            emptyList()
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = PanelColor,
        title = { Text(if (hebrew) "מכשירי Bluetooth" else "Bluetooth devices") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Pairing approval inline: this dialog is a separate
                // window, so a prompt behind it would never be seen,
                // and Android's own pairing notification is hidden by
                // Lock Task. This card is the only Bluetooth exception;
                // other notifications stay blocked in launcher modes.
                BluetoothPairingApprovalCard(hebrew)
                if (adapter == null) {
                    Text(if (hebrew) "Bluetooth אינו זמין במכשיר." else "Bluetooth is unavailable.")
                } else {
                    if (!hasPermission) Text(if (hebrew) "מבקש הרשאות Bluetooth כדי להציג מכשירים…" else "Requesting Bluetooth permissions to show devices…")
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Bluetooth")
                        Switch(checked = enabled, colors = manulSwitchColors(), onCheckedChange = { desired ->
                            ensureBluetoothAccess()
                            when {
                                !canToggle() -> requestMissingPermissions()
                                desired -> requestBluetoothOn()
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    !QuickTileSupport.isOwner(context) -> showMessage(
                                    if (hebrew) {
                                        "באנדרואיד זה אפליקציה לא יכולה לכבות Bluetooth בעצמה. אפשר להשאיר אותו דלוק, או לצאת בבטחה עם סיסמת מנהל ולכבות מהגדרות Android."
                                    } else {
                                        "On this Android version an app cannot turn Bluetooth off itself. Leave it on, or safe-exit with the master password and turn it off in Android Settings."
                                    },
                                    isError = true,
                                )
                                else -> try {
                                    @Suppress("DEPRECATION")
                                    val changed = adapter.disable()
                                    if (!changed && runCatching { adapter.isEnabled }.getOrDefault(true)) {
                                        showMessage(
                                            if (hebrew) "Android דחתה את כיבוי ה־Bluetooth. נסו שוב או סגרו את החלון."
                                            else "Android denied turning Bluetooth off. Retry or close this panel.",
                                            isError = true,
                                        )
                                    } else {
                                        showMessage("")
                                    }
                                } catch (error: RuntimeException) {
                                    android.util.Log.w("ManulBluetooth", "Bluetooth disable denied", error)
                                    bluetoothDenied("כיבוי ה־Bluetooth", "turning Bluetooth off")
                                }
                            }
                            revision++
                        })
                    }
                    OutlinedButton(onClick = {
                        if (discovering) {
                            stopDiscovery()
                            showMessage(
                                if (hebrew) "החיפוש נעצר. אפשר לנסות שוב."
                                else "Search stopped. You can try again.",
                            )
                        } else {
                            startDiscovery()
                        }
                    }, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            when {
                                discovering && hebrew -> "מחפש מכשירים… לחצו לעצירה"
                                discovering -> "Searching… Tap to stop"
                                hebrew -> "חפש מכשירים בסביבה"
                                else -> "Find nearby devices"
                            },
                        )
                    }
                    Text(
                        if (hebrew) "כדי למצוא מכשיר חדש, הפעילו בו מצב צימוד והשאירו אותו קרוב. החיפוש נמשך עד 15 שניות."
                        else "To find a new device, put it in pairing mode and keep it nearby. Search runs for up to 15 seconds.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(if (hebrew) "מכשירים מצומדים" else "Paired devices", style = MaterialTheme.typography.titleSmall)
                    bonded.forEach { device ->
                        val address = runCatching { device.address }.getOrDefault("")
                        val name = cleanBluetoothName(nearbyNames[address], address)
                            ?: cleanBluetoothName(runCatching { device.name }.getOrNull(), address)
                            ?: cleanBluetoothName(
                                runCatching {
                                    if (android.os.Build.VERSION.SDK_INT >= 30) device.alias else null
                                }.getOrNull(), address,
                            )
                            ?: if (hebrew) "מכשיר Bluetooth" else "Bluetooth device"
                        Column {
                            Text("${bluetoothIcon(device)} $name · ${if (address in connected) (if (hebrew) "מחובר" else "Connected") else (if (hebrew) "מצומד" else "Paired")}")
                            // Stay inside the launcher popup: never route to Android Settings.
                            // Profile connect/disconnect and unpair are attempted here;
                            // Android may still deny them without system privileges.
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                val isConnected = address in connected
                                TextButton(onClick = {
                                    val done = invokeBluetoothProfileAction(profileProxies, device, connect = !isConnected)
                                    if (!isConnected) pendingConnectAddress = address
                                    showMessage(
                                        when {
                                            !isConnected -> if (hebrew) "מתחבר…" else "Connecting…"
                                            done -> if (hebrew) "בקשת ניתוק נשלחה." else "Disconnection requested."
                                            else -> if (hebrew) "בקשת ניתוק נשלחה למערכת." else "Disconnection requested from the system."
                                        },
                                    )
                                    revision++
                                }) { Text(if (isConnected) (if (hebrew) "נתק" else "Disconnect") else (if (hebrew) "חבר" else "Connect")) }
                                TextButton(onClick = {
                                    val done = invokeBluetoothRemoveBond(device)
                                    showMessage(
                                        if (done) {
                                            if (hebrew) "בקשת ביטול צימוד נשלחה." else "Unpair requested."
                                        } else {
                                            if (hebrew) "Android לא אפשר ביטול צימוד מתוך מנעול במכשיר זה. נסו שוב." else "Android did not allow unpairing from Manul on this device. Try again."
                                        },
                                        isError = !done,
                                    )
                                    revision++
                                }) { Text(if (hebrew) "בטל צימוד" else "Unpair") }
                            }
                        }
                    }
                    Text(if (hebrew) "הכול נשאר בחלון זה; Android עלול לסרב לחיבור או לביטול צימוד בלי הרשאות מערכת." else "Everything stays in this popup; Android may refuse connection or unpairing without system privileges.")
                    Text(if (hebrew) "מכשירים בסביבה" else "Nearby devices", style = MaterialTheme.typography.titleSmall)
                    // Bonded devices stay visible here too (marked by
                    // their row state); filtering them out made the
                    // nearby list look empty after a successful pair.
                    nearby.values.sortedByDescending { (device, _) ->
                        val address = runCatching { device.address }.getOrNull()
                        cleanBluetoothName(nearbyNames[address], address) != null ||
                            cleanBluetoothName(
                                runCatching { device.name }.getOrNull(), address,
                            ) != null
                    }.forEach { (device, rssi) ->
                        val address = runCatching { device.address }.getOrDefault("")
                        val name = cleanBluetoothName(nearbyNames[address], address)
                            ?: cleanBluetoothName(runCatching { device.name }.getOrNull(), address)
                            ?: cleanBluetoothName(
                                runCatching {
                                    if (android.os.Build.VERSION.SDK_INT >= 30) device.alias else null
                                }.getOrNull(), address,
                            )
                            ?: if (discovering) {
                                if (hebrew) "מחפש שם…" else "Finding name…"
                            } else if (hebrew) {
                                "מכשיר Bluetooth"
                            } else {
                                "Bluetooth device"
                            }
                        OutlinedButton(onClick = {
                            try {
                                stopDiscovery()
                                pendingConnectAddress = address
                                val bondState = runCatching { device.bondState }
                                    .getOrDefault(BluetoothDevice.BOND_NONE)
                                when {
                                    bondState == BluetoothDevice.BOND_BONDED -> {
                                        invokeBluetoothProfileAction(
                                            profileProxies,
                                            device,
                                            connect = true,
                                        )
                                        // Not a red error yet: the system
                                        // often connects a moment later;
                                        // ACL_CONNECTED confirms, and the
                                        // pending timeout reports failure.
                                        showMessage(
                                            if (hebrew) "מתחבר…" else "Connecting…",
                                        )
                                    }
                                    device.createBond() -> showMessage(
                                        if (hebrew) {
                                            "בקשת צימוד נשלחה; אחרי האישור מנעול תנסה להתחבר לבד."
                                        } else {
                                            "Pairing requested; Manul will try to connect after approval."
                                        },
                                    )
                                    else -> {
                                        pendingConnectAddress = null
                                        showMessage(
                                            if (hebrew) "הצימוד נדחה. ודאו שהמכשיר במצב צימוד ונסו שוב."
                                            else "Pairing was rejected. Make sure the device is in pairing mode and try again.",
                                            isError = true,
                                        )
                                    }
                                }
                            } catch (error: RuntimeException) {
                                android.util.Log.w("ManulBluetooth", "Pairing denied", error)
                                pendingConnectAddress = null
                                bluetoothDenied("הצימוד", "pairing")
                            }
                        }, modifier = Modifier.fillMaxWidth().stageNineFocusRing()) {
                            Text("${bluetoothIcon(device)} $name")
                        }
                    }
                    if (!discovering && nearby.isEmpty() && enabled) {
                        Text(
                            if (hebrew) {
                                "לא נמצאו מכשירים בסביבה עדיין. לחצו חפש מכשירים וודאו שהמכשיר במצב צימוד."
                            } else {
                                "No nearby devices yet. Tap Find devices and make sure the device is in pairing mode."
                            },
                        )
                    }
                }
                if (message.isNotBlank()) {
                    Text(
                        message,
                        color = if (messageIsError) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(if (hebrew) "סגור" else "Close") } },
        dismissButton = if (onSafeExit != null) {
            {
                TextButton(onClick = onSafeExit) {
                    Text(if (hebrew) "יציאה בטוחה" else "Safe exit")
                }
            }
        } else {
            null
        },
    )
}

@SuppressLint("MissingPermission")
private fun bluetoothIcon(device: BluetoothDevice): String = when (
    runCatching { device.bluetoothClass?.majorDeviceClass }.getOrNull()
) {
    BluetoothClass.Device.Major.PERIPHERAL -> "🎮"
    BluetoothClass.Device.Major.AUDIO_VIDEO -> "🎧"
    BluetoothClass.Device.Major.PHONE -> "📱"
    else -> "◆"
}

private fun invokeBluetoothProfileAction(
    proxies: Map<Int, BluetoothProfile>,
    device: BluetoothDevice,
    connect: Boolean,
): Boolean {
    val methodName = if (connect) "connect" else "disconnect"
    return proxies.values.any { proxy ->
        try {
            val method = proxy.javaClass.getMethod(methodName, BluetoothDevice::class.java)
            method.invoke(proxy, device) as? Boolean == true
        } catch (error: Exception) {
            android.util.Log.w("ManulBluetooth", "Profile $methodName unavailable", error)
            false
        }
    }
}

private fun invokeBluetoothRemoveBond(device: BluetoothDevice): Boolean = try {
    val method = device.javaClass.getMethod("removeBond")
    method.invoke(device) as? Boolean == true
} catch (error: Exception) {
    android.util.Log.w("ManulBluetooth", "removeBond unavailable", error)
    false
}

/**
 * Real device name only: reject MACs, UUIDs and signal values.
 * A name Android reports is trusted otherwise, including hex-looking
 * or numeric model names (BEATS, DELL, 1234) that an earlier filter
 * silently erased, leaving rows with no name at all.
 */
internal fun cleanBluetoothName(name: String?, address: String?): String? {
    val cleaned = name?.trim()?.takeIf { it.isNotBlank() } ?: return null
    if (cleaned.equals(address, ignoreCase = true)) return null
    if (cleaned.matches(Regex("([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}"))) return null
    if (cleaned.matches(
            Regex("[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}"),
        )
    ) return null
    if (cleaned.contains("dBm", ignoreCase = true)) return null
    return cleaned
}
