package com.manul.lock

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.manul.lock.launcher.ManulHomeActivity
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Bluetooth pairing approval inside Manul's launcher.
 *
 * Lock Task deliberately keeps LOCK_TASK_FEATURE_NONE and the status
 * bar disabled, so Android's Bluetooth pairing notification/heads-up
 * cannot appear and no other app's notifications are released. The
 * single exception is this in-launcher prompt: Manul intercepts the
 * ordered ACTION_PAIRING_REQUEST broadcast only while a launcher mode
 * is active, aborts it before Settings can post its hidden
 * notification, and answers the pairing request itself after the user
 * approves or rejects here. Outside a launcher mode the broadcast is
 * left untouched for Android's normal dialog.
 */
internal object BluetoothPairingApprovalCenter {
    // Hidden BluetoothDevice pairing variants (only PIN and
    // PASSKEY_CONFIRMATION are public constants).
    private const val VARIANT_PIN = 0
    private const val VARIANT_PASSKEY = 1
    private const val VARIANT_PASSKEY_CONFIRMATION = 2
    private const val VARIANT_CONSENT = 3
    private const val VARIANT_DISPLAY_PASSKEY = 4
    private const val VARIANT_DISPLAY_PIN = 5
    private const val VARIANT_OOB_CONSENT = 6
    private const val VARIANT_PIN_16_DIGITS = 7
    private const val ACTION_PAIRING_CANCEL =
        "android.bluetooth.device.action.PAIRING_CANCEL"

    internal data class Request(
        val device: BluetoothDevice,
        val address: String,
        val name: String,
        val variant: Int,
        val key: Int,
        val receivedAtMillis: Long,
    ) {
        val needsEntry: Boolean
            get() = variant == VARIANT_PIN ||
                variant == VARIANT_PASSKEY ||
                variant == VARIANT_PIN_16_DIGITS
        val showsKey: Boolean
            get() = variant == VARIANT_PASSKEY_CONFIRMATION ||
                variant == VARIANT_DISPLAY_PASSKEY ||
                variant == VARIANT_DISPLAY_PIN
    }

    private val _request = MutableStateFlow<Request?>(null)
    val request: StateFlow<Request?> = _request.asStateFlow()

    private val started = AtomicBoolean(false)
    private val promptHosts = AtomicInteger(0)

    /** Single-kiosk overlay registers here so it can open its panel. */
    @Volatile
    var overlayPresenter: (() -> Boolean)? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            handle(context, intent, this)
        }
    }

    fun start(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val filter = IntentFilter(BluetoothDevice.ACTION_PAIRING_REQUEST).apply {
            // Ordered broadcast: run before Settings' receiver so the
            // request can be answered inside the launcher instead of
            // becoming a notification Lock Task will never show.
            priority = IntentFilter.SYSTEM_HIGH_PRIORITY - 1
            addAction(ACTION_PAIRING_CANCEL)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        runCatching {
            ContextCompat.registerReceiver(
                context.applicationContext,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }.onFailure {
            started.set(false)
            Log.w("ManulBluetooth", "Cannot register pairing receiver", it)
        }
    }

    fun promptHostVisible(visible: Boolean) {
        if (visible) promptHosts.incrementAndGet()
        else promptHosts.updateAndGet { (it - 1).coerceAtLeast(0) }
    }

    @SuppressLint("MissingPermission")
    fun handle(context: Context, intent: Intent, receiver: BroadcastReceiver) {
        when (intent.action) {
            ACTION_PAIRING_CANCEL -> {
                clearMatching(intent)
                return
            }
            BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                val state = intent.getIntExtra(
                    BluetoothDevice.EXTRA_BOND_STATE,
                    BluetoothDevice.BOND_NONE,
                )
                if (state == BluetoothDevice.BOND_BONDED ||
                    state == BluetoothDevice.BOND_NONE
                ) {
                    clearMatching(intent)
                }
                return
            }
            BluetoothDevice.ACTION_PAIRING_REQUEST -> Unit
            else -> return
        }
        if (!launcherActive(context)) return
        @Suppress("DEPRECATION")
        val device = intent.getParcelableExtra<BluetoothDevice>(
            BluetoothDevice.EXTRA_DEVICE,
        ) ?: return
        val variant = intent.getIntExtra(
            BluetoothDevice.EXTRA_PAIRING_VARIANT,
            BluetoothDevice.ERROR,
        )
        val key = intent.getIntExtra(BluetoothDevice.EXTRA_PAIRING_KEY, 0)
        val address = runCatching { device.address }.getOrNull().orEmpty()
        val now = System.currentTimeMillis()
        val existing = _request.value
        // Manifest + dynamic receivers can both see one request.
        if (existing != null && existing.address == address &&
            existing.variant == variant && existing.key == key &&
            now - existing.receivedAtMillis < 10_000L
        ) {
            abort(receiver)
            return
        }
        val name = runCatching { device.name }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: address
        _request.value = Request(device, address, name, variant, key, now)
        abort(receiver)
        present(context)
    }

    private fun abort(receiver: BroadcastReceiver) {
        // Only ordered broadcasts can be aborted; on builds where this
        // is not ordered, Manul's prompt still answers the request and
        // Android dismisses its own dialog once pairing resolves.
        runCatching { receiver.abortBroadcast() }
            .onFailure { Log.i("ManulBluetooth", "Pairing broadcast not abortable", it) }
    }

    private fun present(context: Context) {
        if (runCatching { overlayPresenter?.invoke() }.getOrNull() == true) return
        if (promptHosts.get() > 0) return
        // Console/multi (or single without overlay): bring Manul Home
        // itself forward so the approval pops inside the launcher,
        // never the stock Home screen. Lock Task allowlists Manul.
        runCatching {
            context.startActivity(
                Intent(context, ManulHomeActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                ),
            )
        }.onFailure {
            Log.w("ManulBluetooth", "Cannot bring launcher forward for pairing", it)
        }
    }

    private fun launcherActive(context: Context): Boolean = runCatching {
        val preferences =
            (context.applicationContext as? ManulApplication)?.securePreferences
                ?: return false
        ManulHomeLauncher.isActive(preferences)
    }.getOrDefault(false)

    @SuppressLint("MissingPermission")
    private fun clearMatching(intent: Intent) {
        val current = _request.value ?: return
        @Suppress("DEPRECATION")
        val device = intent.getParcelableExtra<BluetoothDevice>(
            BluetoothDevice.EXTRA_DEVICE,
        )
        val address = runCatching { device?.address }.getOrNull()
        if (address.isNullOrBlank() || address == current.address) {
            _request.value = null
        }
    }

    fun clear(request: Request) {
        if (_request.value?.receivedAtMillis == request.receivedAtMillis) {
            _request.value = null
        }
    }

    @SuppressLint("MissingPermission")
    fun approve(request: Request, enteredCode: String): Boolean {
        val device = request.device
        return runCatching {
            when (request.variant) {
                VARIANT_PIN, VARIANT_PIN_16_DIGITS ->
                    device.setPin(enteredCode.toByteArray(Charsets.UTF_8))
                VARIANT_PASSKEY -> {
                    // setPasskey is a hidden BluetoothDevice method.
                    val method = device.javaClass.getMethod(
                        "setPasskey",
                        Int::class.javaPrimitiveType,
                    )
                    method.invoke(device, enteredCode.toInt()) as? Boolean == true
                }
                else -> device.setPairingConfirmation(true)
            }
        }.onFailure {
            Log.w("ManulBluetooth", "Pairing approval denied", it)
        }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    fun reject(request: Request): Boolean {
        val device = request.device
        var answered = false
        if (request.variant != VARIANT_PIN &&
            request.variant != VARIANT_PASSKEY &&
            request.variant != VARIANT_PIN_16_DIGITS
        ) {
            answered = runCatching { device.setPairingConfirmation(false) }
                .getOrDefault(false)
        }
        // Cancelling also covers entry variants and a confirmation
        // Android refused; rejection must never leave pairing hanging.
        val cancelled = runCatching<Boolean> {
            // cancelBondProcess is a hidden API; reflection keeps the
            // rejection path working without a compile-time reference.
            device.javaClass.getMethod("cancelBondProcess").invoke(device) as Boolean
        }.getOrDefault(false)
        return answered || cancelled
    }
}

/** Manifest entry so a pairing request can wake Manul in Lock Task. */
class BluetoothPairingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        BluetoothPairingApprovalCenter.start(context)
        BluetoothPairingApprovalCenter.handle(context, intent, this)
    }
}

/**
 * In-window approval card (not a system dialog/notification), so it
 * works identically on the launcher home, in the quick drawer and in
 * the single-kiosk overlay window above the locked app.
 */
@Composable
internal fun ManulPairingPrompt(hebrew: Boolean) {
    val request by BluetoothPairingApprovalCenter.request.collectAsState()
    val currentRequest = request
    if (currentRequest == null) {
        // Still register as a host so a request arriving here is not
        // treated as needing the launcher brought forward.
        val context = LocalContext.current
        LaunchedEffect(context) { BluetoothPairingApprovalCenter.start(context) }
        DisposableEffect(Unit) {
            BluetoothPairingApprovalCenter.promptHostVisible(true)
            onDispose { BluetoothPairingApprovalCenter.promptHostVisible(false) }
        }
        return
    }
    // A stale pairing request must never trap the admin behind a
    // full-screen scrim: it expires by itself and the card always
    // has Reject/Close. Menus behind it become reachable again.
    LaunchedEffect(currentRequest.receivedAtMillis) {
        val age = System.currentTimeMillis() - currentRequest.receivedAtMillis
        kotlinx.coroutines.delay((60_000L - age).coerceAtLeast(0L))
        BluetoothPairingApprovalCenter.reject(currentRequest)
        BluetoothPairingApprovalCenter.clear(currentRequest)
    }
    Box(
        Modifier.fillMaxSize().background(ManulPalette.scrim).clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
        ) { },
        contentAlignment = Alignment.Center,
    ) {
        BluetoothPairingApprovalCard(
            hebrew,
            Modifier.padding(24.dp).widthIn(max = 520.dp),
        )
    }
}

/**
 * The approval card itself. Also shown inline at the top of the
 * Bluetooth popup, because that popup is a separate dialog window and
 * a card behind it on the launcher would never be seen.
 */
@Composable
internal fun BluetoothPairingApprovalCard(
    hebrew: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    LaunchedEffect(context) { BluetoothPairingApprovalCenter.start(context) }
    DisposableEffect(Unit) {
        BluetoothPairingApprovalCenter.promptHostVisible(true)
        onDispose { BluetoothPairingApprovalCenter.promptHostVisible(false) }
    }
    val request by BluetoothPairingApprovalCenter.request.collectAsState()
    val current = request ?: return
    var enteredCode by remember(current.receivedAtMillis) { mutableStateOf("") }
    var error by remember(current.receivedAtMillis) { mutableStateOf("") }

    fun reject() {
        BluetoothPairingApprovalCenter.reject(current)
        BluetoothPairingApprovalCenter.clear(current)
    }
    BackHandler { reject() }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = ManulPalette.surface),
    ) {
            Column(
                Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    if (hebrew) "אישור חיבור Bluetooth" else "Bluetooth pairing request",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = ManulPalette.text,
                )
                Text(
                    current.name +
                        if (current.address.isNotBlank() &&
                            current.address != current.name
                        ) {
                            "\n${current.address}"
                        } else {
                            ""
                        },
                    color = ManulPalette.secondaryText,
                )
                Text(
                    when {
                        current.needsEntry && hebrew ->
                            "הזינו את הקוד שמוצג במכשיר ה־Bluetooth כדי לאשר את החיבור."
                        current.needsEntry ->
                            "Enter the code shown on the Bluetooth device to approve pairing."
                        current.showsKey && hebrew ->
                            "ודאו שהקוד זהה לקוד שמוצג במכשיר ה־Bluetooth, ואז אשרו."
                        current.showsKey ->
                            "Make sure this code matches the Bluetooth device, then approve."
                        hebrew -> "המכשיר מבקש להתחבר ב־Bluetooth. לאשר את החיבור?"
                        else -> "This device wants to pair over Bluetooth. Approve?"
                    },
                    color = ManulPalette.text,
                )
                if (current.showsKey) {
                    Text(
                        "%06d".format(current.key),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = ManulPalette.text,
                    )
                }
                if (current.needsEntry) {
                    OutlinedTextField(
                        value = enteredCode,
                        onValueChange = {
                            enteredCode = it.filter(Char::isDigit).take(16)
                            error = ""
                        },
                        label = { Text(if (hebrew) "קוד Bluetooth" else "Bluetooth code") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.NumberPassword,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (error.isNotBlank()) {
                    Text(error, color = MaterialTheme.colorScheme.error)
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    OutlinedButton(onClick = { reject() }) {
                        Text(if (hebrew) "דחה" else "Reject")
                    }
                    Button(onClick = {
                        val valid = when (current.variant) {
                            1 -> enteredCode.length == 6
                            7 -> enteredCode.length == 16
                            0 -> enteredCode.length in 4..16
                            else -> true
                        }
                        if (!valid) {
                            error = if (hebrew) {
                                "הקוד לא באורך הנדרש. בדקו את הקוד במכשיר ונסו שוב."
                            } else {
                                "The code has the wrong length. Check the device and try again."
                            }
                        } else if (
                            BluetoothPairingApprovalCenter.approve(current, enteredCode)
                        ) {
                            BluetoothPairingApprovalCenter.clear(current)
                        } else {
                            error = if (hebrew) {
                                "Android דחתה את אישור החיבור. נסו שוב, או דחו והתחילו צימוד מחדש."
                            } else {
                                "Android denied the pairing approval. Try again, or reject and pair again."
                            }
                        }
                    }) {
                        Text(if (hebrew) "אשר חיבור" else "Approve")
                    }
                }
        }
    }
}
