package com.manul.lock

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.telephony.PhoneStateListener
import android.telephony.ServiceState
import android.telephony.SignalStrength
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.SignalCellularOff
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

internal data class ManulStatusSnapshot(
    val cellularLevel: Int?,
    val cellularInService: Boolean,
    val wifiEnabled: Boolean,
    val wifiConnected: Boolean,
    val bluetoothEnabled: Boolean,
    val bluetoothConnected: Boolean,
    val locationEnabled: Boolean,
)

private fun Context.hasStatusPermission(permission: String): Boolean =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

internal fun manulStatusSnapshot(context: Context): ManulStatusSnapshot {
    val telephony = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
    val signal = runCatching { telephony?.signalStrength }.getOrNull()
    val serviceState = runCatching { telephony?.serviceState }.getOrNull()
    val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE)
        as? ConnectivityManager
    val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    val wifiEnabled = runCatching { wifiManager?.isWifiEnabled == true }.getOrDefault(false)
    val wifiConnected = runCatching {
        connectivity?.allNetworks?.any { network ->
            connectivity.getNetworkCapabilities(network)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        } == true
    }.getOrDefault(false)
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
    val bluetoothEnabled = runCatching { adapter?.isEnabled == true }.getOrDefault(false)
    val bluetoothConnected = bluetoothEnabled && runCatching {
        val canRead = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.hasStatusPermission(Manifest.permission.BLUETOOTH_CONNECT)
        canRead && adapter?.bondedDevices?.any { device ->
            runCatching {
                device.javaClass.getMethod("isConnected").invoke(device) as? Boolean == true
            }.getOrDefault(false)
        } == true
    }.getOrDefault(false)
    val locationEnabled = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            (context.getSystemService(Context.LOCATION_SERVICE) as LocationManager)
                .isLocationEnabled
        } else {
            @Suppress("DEPRECATION")
            android.provider.Settings.Secure.getInt(
                context.contentResolver,
                android.provider.Settings.Secure.LOCATION_MODE,
            ) != android.provider.Settings.Secure.LOCATION_MODE_OFF
        }
    }.getOrDefault(false)
    return ManulStatusSnapshot(
        cellularLevel = signal?.level,
        cellularInService = serviceState?.state == ServiceState.STATE_IN_SERVICE,
        wifiEnabled = wifiEnabled,
        wifiConnected = wifiConnected,
        bluetoothEnabled = bluetoothEnabled,
        bluetoothConnected = bluetoothConnected,
        locationEnabled = locationEnabled,
    )
}

internal fun manulStatusCompactText(context: Context, hebrew: Boolean): String {
    val status = manulStatusSnapshot(context)
    val cellular = when {
        !status.cellularInService || status.cellularLevel == 0 ->
            if (hebrew) "אין קליטה" else "No signal"
        status.cellularLevel != null ->
            if (hebrew) "קליטה ${status.cellularLevel}/4" else "Signal ${status.cellularLevel}/4"
        else -> if (hebrew) "קליטה" else "Signal"
    }
    val wifi = when {
        status.wifiConnected ->
            if (hebrew) "Wi‑Fi מחובר" else "Wi-Fi connected"
        status.wifiEnabled ->
            if (hebrew) "Wi‑Fi דולק · לא מחובר" else "Wi-Fi on · not connected"
        else ->
            if (hebrew) "Wi‑Fi כבוי" else "Wi-Fi off"
    }
    val bluetooth = when {
        status.bluetoothConnected -> if (hebrew) "Bluetooth מחובר" else "Bluetooth connected"
        status.bluetoothEnabled -> if (hebrew) "Bluetooth דולק" else "Bluetooth on"
        else -> if (hebrew) "Bluetooth כבוי" else "Bluetooth off"
    }
    val location = if (status.locationEnabled) {
        if (hebrew) "מיקום דולק" else "Location on"
    } else {
        if (hebrew) "מיקום כבוי" else "Location off"
    }
    return listOf(cellular, wifi, bluetooth, location).joinToString(" · ")
}

/**
 * Live Manul status row. Updates come from system broadcasts,
 * ConnectivityManager.NetworkCallback and TelephonyCallback /
 * PhoneStateListener — never from polling.
 */
@Composable
internal fun ManulStatusIndicators(hebrew: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        fun refresh() { revision++ }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }
        val filter = IntentFilter().apply {
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                addAction(LocationManager.MODE_CHANGED_ACTION)
            }
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED,
        )

        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager
        val networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = refresh()
            override fun onLost(network: Network) = refresh()
            override fun onCapabilitiesChanged(
                network: Network,
                capabilities: NetworkCapabilities,
            ) = refresh()
        }
        runCatching {
            connectivity?.registerNetworkCallback(
                NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                    .build(),
                networkCallback,
            )
        }

        val telephony = context.getSystemService(Context.TELEPHONY_SERVICE)
            as? TelephonyManager
        var telephonyCallback: TelephonyCallback? = null
        var phoneStateListener: PhoneStateListener? = null
        if (telephony != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val callback = object :
                    TelephonyCallback(),
                    TelephonyCallback.SignalStrengthsListener,
                    TelephonyCallback.ServiceStateListener {
                    override fun onSignalStrengthsChanged(signalStrength: SignalStrength) =
                        refresh()
                    override fun onServiceStateChanged(serviceState: ServiceState) = refresh()
                }
                telephonyCallback = callback
                runCatching {
                    telephony.registerTelephonyCallback(context.mainExecutor, callback)
                }
            } else {
                @Suppress("DEPRECATION")
                val listener = object : PhoneStateListener() {
                    @Deprecated("Deprecated in Android")
                    override fun onSignalStrengthsChanged(signalStrength: SignalStrength?) =
                        refresh()
                    @Deprecated("Deprecated in Android")
                    override fun onServiceStateChanged(serviceState: ServiceState?) = refresh()
                }
                phoneStateListener = listener
                runCatching {
                    @Suppress("DEPRECATION")
                    telephony.listen(
                        listener,
                        PhoneStateListener.LISTEN_SIGNAL_STRENGTHS or
                            PhoneStateListener.LISTEN_SERVICE_STATE,
                    )
                }
            }
        }
        refresh()
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
            runCatching { connectivity?.unregisterNetworkCallback(networkCallback) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                telephonyCallback?.let { callback ->
                    runCatching { telephony?.unregisterTelephonyCallback(callback) }
                }
            } else {
                @Suppress("DEPRECATION")
                runCatching { telephony?.listen(phoneStateListener, PhoneStateListener.LISTEN_NONE) }
            }
        }
    }
    val status = remember(revision) { manulStatusSnapshot(context) }
    Row(
        modifier
            .background(ManulPalette.surface.copy(alpha = 0.55f), ManulShapes.large)
            .border(1.dp, ManulPalette.border, ManulShapes.large)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        StatusItem(
            icon = if (status.cellularInService && (status.cellularLevel ?: 0) > 0) {
                Icons.Default.SignalCellularAlt
            } else {
                Icons.Default.SignalCellularOff
            },
            text = when {
                !status.cellularInService || status.cellularLevel == 0 ->
                    if (hebrew) "אין קליטה" else "No signal"
                status.cellularLevel != null ->
                    if (hebrew) "קליטה ${status.cellularLevel}/4"
                    else "Signal ${status.cellularLevel}/4"
                else -> if (hebrew) "קליטה" else "Signal"
            },
            active = status.cellularInService && (status.cellularLevel ?: 0) > 0,
        )
        StatusItem(
            icon = if (status.wifiEnabled) Icons.Default.Wifi else Icons.Default.WifiOff,
            text = when {
                status.wifiConnected ->
                    if (hebrew) "Wi‑Fi מחובר" else "Wi-Fi connected"
                status.wifiEnabled ->
                    if (hebrew) "Wi‑Fi דולק · לא מחובר" else "Wi-Fi on · not connected"
                else ->
                    if (hebrew) "Wi‑Fi כבוי" else "Wi-Fi off"
            },
            active = status.wifiEnabled,
        )
        StatusItem(
            icon = if (status.bluetoothEnabled) {
                Icons.Default.Bluetooth
            } else {
                Icons.Default.BluetoothDisabled
            },
            text = when {
                status.bluetoothConnected ->
                    if (hebrew) "Bluetooth מחובר" else "Bluetooth connected"
                status.bluetoothEnabled ->
                    if (hebrew) "Bluetooth דולק" else "Bluetooth on"
                else -> if (hebrew) "Bluetooth כבוי" else "Bluetooth off"
            },
            active = status.bluetoothEnabled,
        )
        StatusItem(
            icon = if (status.locationEnabled) {
                Icons.Default.LocationOn
            } else {
                Icons.Default.LocationOff
            },
            text = if (status.locationEnabled) {
                if (hebrew) "מיקום דולק" else "Location on"
            } else {
                if (hebrew) "מיקום כבוי" else "Location off"
            },
            active = status.locationEnabled,
        )
    }
}

@Composable
private fun StatusItem(icon: ImageVector, text: String, active: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(
            icon,
            contentDescription = text,
            tint = if (active) ManulPalette.primary else ManulPalette.secondaryText,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text,
            color = if (active) ManulPalette.text else ManulPalette.secondaryText,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
        )
    }
}
