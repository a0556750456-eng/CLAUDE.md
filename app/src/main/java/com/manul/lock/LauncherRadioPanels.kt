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
internal fun ManulWifiPopupDialog(preferences: SharedPreferences, hebrew: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    val wifi = remember(context) { context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager }
    var revision by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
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
                            if (!wifi.setWifiEnabled(desired)) message = if (hebrew) "Android לא אפשר לשנות Wi-Fi." else "Android denied the Wi-Fi change."
                        } catch (error: SecurityException) {
                            message = error.localizedMessage ?: "Wi-Fi change denied"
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
                if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(if (hebrew) "סגור" else "Close") } },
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
internal fun ManulBluetoothPopupDialog(hebrew: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    val adapter = remember(context) { context.getSystemService(BluetoothManager::class.java)?.adapter }
    var revision by remember { mutableIntStateOf(0) }
    var profileRevision by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    var nearby by remember { mutableStateOf<Map<String, Pair<BluetoothDevice, Int>>>(emptyMap()) }
    var connected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var discovering by remember { mutableStateOf(false) }
    var pendingConnectAddress by remember { mutableStateOf<String?>(null) }
    var profileProxies by remember { mutableStateOf<Map<Int, BluetoothProfile>>(emptyMap()) }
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
    val requestPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        permissionRevision++
        revision++
        if (!permissions.all(context::hasPermission)) {
            message = if (hebrew) {
                "בלי הרשאות Bluetooth Android מסתירה מכשירים. אפשר לאשר שוב בלחיצה על חפש מכשירים."
            } else {
                "Without Bluetooth permissions Android hides devices. Tap Find devices to approve again."
            }
        } else {
            message = ""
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
        if (requested.isNotEmpty()) requestPermissions.launch(requested)
    }
    LaunchedEffect(Unit) {
        if (!ensureBluetoothAccess()) requestMissingPermissions()
        revision++
    }
    DisposableEffect(context, hasPermission) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == BluetoothDevice.ACTION_FOUND && hasPermission) {
                    @Suppress("DEPRECATION")
                    val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                    if (device != null) {
                        val rssi = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE).toInt()
                        try { nearby = nearby + (device.address to (device to rssi)) }
                        catch (error: SecurityException) { message = error.localizedMessage ?: "Bluetooth access denied" }
                    }
                }
                when (intent.action) {
                    BluetoothAdapter.ACTION_DISCOVERY_STARTED -> discovering = true
                    BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> discovering = false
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
                            message = if (done) {
                                if (hebrew) "הצימוד הושלם ובקשת החיבור נשלחה."
                                else "Pairing complete; connection requested."
                            } else {
                                if (hebrew) "הצימוד הושלם. לחצו חבר כדי להתחבר."
                                else "Pairing complete. Tap Connect to connect."
                            }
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
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        onDispose {
            context.unregisterReceiver(receiver)
            if (adapter != null && hasPermission) {
                try { adapter.cancelDiscovery() } catch (error: SecurityException) { android.util.Log.w("ManulBluetooth", "Cannot stop discovery", error) }
            }
        }
    }
    DisposableEffect(adapter, hasPermission) {
        val proxies = mutableMapOf<Int, BluetoothProfile>()
        profileProxies = emptyMap()
        var disposed = false
        val listener = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                if (disposed) {
                    adapter?.closeProfileProxy(profile, proxy)
                    return
                }
                proxies[profile] = proxy
                profileProxies = proxies.toMap()
                try { connected = proxies.values.flatMap { it.connectedDevices }.map { it.address }.toSet() }
                catch (error: SecurityException) { message = error.localizedMessage ?: "Bluetooth access denied" }
            }
            override fun onServiceDisconnected(profile: Int) {
                proxies.remove(profile)
                profileProxies = proxies.toMap()
                try { connected = proxies.values.flatMap { it.connectedDevices }.map { it.address }.toSet() }
                catch (error: SecurityException) { message = error.localizedMessage ?: "Bluetooth access denied" }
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
            disposed = true
            profileProxies = emptyMap()
            proxies.forEach { (profile, proxy) -> adapter?.closeProfileProxy(profile, proxy) }
        }

    }
    val enabled = remember(adapter, revision, permissionRevision) {
        adapter != null && runCatching { adapter.isEnabled }.getOrDefault(false)
    }
    val bonded = remember(adapter, revision, hasPermission) {
        if (adapter == null || !hasPermission || !enabled) emptyList() else try {
            adapter.bondedDevices.sortedBy { it.name.orEmpty() }
        } catch (error: SecurityException) {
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
                if (adapter == null) {
                    Text(if (hebrew) "Bluetooth אינו זמין במכשיר." else "Bluetooth is unavailable.")
                } else {
                    if (!hasPermission) Text(if (hebrew) "מבקש הרשאות Bluetooth כדי להציג מכשירים…" else "Requesting Bluetooth permissions to show devices…")
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Bluetooth")
                        Switch(checked = enabled, colors = manulSwitchColors(), onCheckedChange = { desired ->
                            ensureBluetoothAccess()
                            if (!canToggle()) {
                                requestMissingPermissions()
                            } else try {
                                @Suppress("DEPRECATION")
                                val changed = if (desired) adapter.enable() else adapter.disable()
                                if (!changed && adapter.isEnabled != desired) {
                                    message = if (hebrew) {
                                        "Android דחתה את שינוי ה־Bluetooth. נסו שוב; אם זה חוזר, בדקו שאין מדיניות שחוסמת Bluetooth."
                                    } else {
                                        "Android denied the Bluetooth change. Retry; if it repeats, check for a policy blocking Bluetooth."
                                    }
                                } else {
                                    message = ""
                                }
                            } catch (error: SecurityException) { message = error.localizedMessage ?: "Bluetooth change denied" }
                            revision++
                        })
                    }
                    OutlinedButton(onClick = {
                        if (!adapter.isEnabled) {
                            message = if (hebrew) "Bluetooth כבוי; הדליקו אותו למעלה." else "Bluetooth is off; turn it on above."
                        } else if (!ensureBluetoothAccess()) {
                            requestMissingPermissions()
                        } else try {
                            nearby = emptyMap()
                            discovering = true
                            if (!adapter.startDiscovery()) {
                                discovering = false
                                message = if (hebrew) "חיפוש Bluetooth נכשל." else "Bluetooth discovery failed."
                            } else {
                                message = if (hebrew) "מחפש מכשירים…" else "Searching for devices…"
                            }
                        } catch (error: SecurityException) {
                            discovering = false
                            message = error.localizedMessage ?: "Bluetooth scan denied"
                        }
                    }, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            when {
                                discovering && hebrew -> "מחפש מכשירים…"
                                discovering -> "Searching…"
                                hebrew -> "חפש מכשירים"
                                else -> "Find devices"
                            },
                        )
                    }
                    Text(if (hebrew) "מכשירים מצומדים" else "Paired devices", style = MaterialTheme.typography.titleSmall)
                    bonded.forEach { device ->
                        val address = runCatching { device.address }.getOrDefault("")
                        val name = runCatching { device.name }.getOrNull() ?: address
                        Column {
                            Text("${bluetoothIcon(device)} $name · ${if (address in connected) (if (hebrew) "מחובר" else "Connected") else (if (hebrew) "מצומד" else "Paired")}")
                            // Stay inside the launcher popup: never route to Android Settings.
                            // Profile connect/disconnect and unpair are attempted here;
                            // Android may still deny them without system privileges.
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                val isConnected = address in connected
                                TextButton(onClick = {
                                    val done = invokeBluetoothProfileAction(profileProxies, device, connect = !isConnected)
                                    message = when {
                                        done && !isConnected -> if (hebrew) "בקשת חיבור נשלחה." else "Connection requested."
                                        done -> if (hebrew) "בקשת ניתוק נשלחה." else "Disconnection requested."
                                        else -> if (hebrew) "Android לא אפשר את הפעולה מתוך מנעול במכשיר זה." else "Android did not allow this action from Manul on this device."
                                    }
                                    revision++
                                }) { Text(if (isConnected) (if (hebrew) "נתק" else "Disconnect") else (if (hebrew) "חבר" else "Connect")) }
                                TextButton(onClick = {
                                    val done = invokeBluetoothRemoveBond(device)
                                    message = if (done) {
                                        if (hebrew) "בקשת ביטול צימוד נשלחה." else "Unpair requested."
                                    } else {
                                        if (hebrew) "Android לא אפשר ביטול צימוד מתוך מנעול במכשיר זה." else "Android did not allow unpairing from Manul on this device."
                                    }
                                    revision++
                                }) { Text(if (hebrew) "בטל צימוד" else "Unpair") }
                            }
                        }
                    }
                    Text(if (hebrew) "הכול נשאר בחלון זה; Android עלול לסרב לחיבור או לביטול צימוד בלי הרשאות מערכת." else "Everything stays in this popup; Android may refuse connection or unpairing without system privileges.")
                    Text(if (hebrew) "מכשירים בסביבה" else "Nearby devices", style = MaterialTheme.typography.titleSmall)
                    nearby.values.filter { (device, _) ->
                        val address = runCatching { device.address }.getOrNull()
                        bonded.none { runCatching { it.address }.getOrNull() == address }
                    }.forEach { (device, rssi) ->
                        val address = runCatching { device.address }.getOrDefault("")
                        val name = runCatching { device.name }.getOrNull() ?: address
                        OutlinedButton(onClick = {
                            try {
                                adapter.cancelDiscovery()
                                discovering = false
                                pendingConnectAddress = address
                                val bondState = runCatching { device.bondState }
                                    .getOrDefault(BluetoothDevice.BOND_NONE)
                                when {
                                    bondState == BluetoothDevice.BOND_BONDED -> {
                                        val done = invokeBluetoothProfileAction(
                                            profileProxies,
                                            device,
                                            connect = true,
                                        )
                                        message = if (done) {
                                            if (hebrew) "בקשת חיבור נשלחה." else "Connection requested."
                                        } else {
                                            if (hebrew) "Android לא אפשר חיבור מתוך מנעול במכשיר זה."
                                            else "Android did not allow connecting from Manul on this device."
                                        }
                                        pendingConnectAddress = null
                                    }
                                    device.createBond() -> message = if (hebrew) {
                                        "בקשת צימוד נשלחה; אחרי האישור מנעול תנסה להתחבר לבד."
                                    } else {
                                        "Pairing requested; Manul will try to connect after approval."
                                    }
                                    else -> {
                                        pendingConnectAddress = null
                                        message = if (hebrew) "הצימוד נדחה." else "Pairing request rejected."
                                    }
                                }
                            } catch (error: SecurityException) {
                                pendingConnectAddress = null
                                message = error.localizedMessage ?: "Pairing denied"
                            }
                        }, modifier = Modifier.fillMaxWidth().stageNineFocusRing()) {
                            Text("${bluetoothIcon(device)} $name · $rssi dBm")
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
                if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(if (hebrew) "סגור" else "Close") } },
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
