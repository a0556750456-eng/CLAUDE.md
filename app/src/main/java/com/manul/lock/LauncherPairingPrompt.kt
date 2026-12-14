package com.manul.lock

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.core.content.ContextCompat
import java.util.Locale

private data class PairingRequest(val device: BluetoothDevice, val variant: Int, val key: Int)

@SuppressLint("MissingPermission")
@Composable
internal fun LauncherPairingPrompt(hebrew: Boolean) {
    val context = LocalContext.current
    var request by remember { mutableStateOf<PairingRequest?>(null) }
    var pin by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                @Suppress("DEPRECATION")
                val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
                request = PairingRequest(
                    device,
                    intent.getIntExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, BluetoothDevice.ERROR),
                    intent.getIntExtra(BluetoothDevice.EXTRA_PAIRING_KEY, BluetoothDevice.ERROR),
                )
                pin = ""
                message = ""
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(BluetoothDevice.ACTION_PAIRING_REQUEST), ContextCompat.RECEIVER_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    request?.let { pairing ->
        val name = try { pairing.device.name ?: pairing.device.address }
        catch (error: SecurityException) { if (hebrew) "מכשיר Bluetooth" else "Bluetooth device" }
        AlertDialog(
            onDismissRequest = { request = null },
            containerColor = Color(0xFF0E141F),
            title = { Text(if (hebrew) "בקשת צימוד בלוטוס" else "Bluetooth pairing request") },
            text = {
                Column {
                    Text(if (hebrew) "אשר חיבור למכשיר $name?" else "Confirm connection to $name?")
                    if (pairing.key != BluetoothDevice.ERROR) Text(String.format(Locale.ROOT, "%06d", pairing.key))
                    if (pairing.variant == BluetoothDevice.PAIRING_VARIANT_PIN) {
                        OutlinedTextField(
                            value = pin, onValueChange = { pin = it.take(16) },
                            label = { Text("PIN") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        )
                    }
                    Text(if (hebrew) "Android עשוי לדרוש אישור נוסף." else "Android may require additional confirmation.")
                    if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    try {
                        val accepted = when (pairing.variant) {
                            BluetoothDevice.PAIRING_VARIANT_PIN -> pairing.device.setPin(pin.toByteArray(Charsets.UTF_8))
                            BluetoothDevice.PAIRING_VARIANT_PASSKEY_CONFIRMATION -> pairing.device.setPairingConfirmation(true)
                            else -> false
                        }
                        if (accepted) request = null else message = if (hebrew) "יש להשלים את הצימוד באישור Android." else "Complete pairing using Android's confirmation."
                    } catch (error: SecurityException) {
                        message = if (hebrew) "נדרש אישור Android לצימוד זה." else "Android approval is required for this pairing."
                    } catch (error: IllegalArgumentException) {
                        message = error.localizedMessage ?: "Invalid PIN"
                    }
                }) { Text(if (hebrew) "אשר חיבור" else "Confirm") }
            },
            dismissButton = {
                TextButton(onClick = {
                    try {
                        if (pairing.variant == BluetoothDevice.PAIRING_VARIANT_PASSKEY_CONFIRMATION) {
                            if (pairing.device.setPairingConfirmation(false)) request = null
                            else message = if (hebrew) "דחה גם בבקשת Android." else "Also reject the Android request."
                        } else {
                            message = if (hebrew) "דחה את הצימוד בבקשת Android." else "Reject pairing in Android's prompt."
                        }
                    } catch (error: SecurityException) {
                        message = if (hebrew) "דחה את הצימוד בבקשת Android." else "Reject pairing in Android's prompt."
                    }
                }) { Text(if (hebrew) "דחה" else "Reject") }
            },
        )
    }
}
