package com.manul.lock

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.ComponentName
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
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
 * cannot appear and no other app's notifications are released.
 *
 * Exact Android split (verified against the Android API reference):
 * PIN/passkey *entry* can be answered by Manul itself with
 * setPin/setPasskey under BLUETOOTH_CONNECT, so Manul shows its own
 * card and aborts the ordered broadcast. Passkey *confirmation*,
 * consent, display and OOB variants are answered by
 * setPairingConfirmation, which requires BLUETOOTH_CONNECT plus the
 * signature-level BLUETOOTH_PRIVILEGED permission a normal/Device
 * Owner app cannot hold. Aborting those and pretending the in-app
 * card can approve them leaves pairing hanging, so Manul does NOT
 * abort them: it temporarily allowlists Android Settings in Lock
 * Task, enables HOME|NOTIFICATIONS and the status bar only for the
 * pairing window, opens Settings' own BluetoothPairingDialog over
 * the launcher, and restores the exact previous Lock Task packages,
 * features and status-bar policy on bond/cancel/reject/timeout.
 * Outside a launcher mode the broadcast is left untouched.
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
    internal const val ACTION_NOTIFICATION_APPROVE =
        "com.manul.lock.action.BLUETOOTH_PAIRING_APPROVE"
    internal const val ACTION_NOTIFICATION_REJECT =
        "com.manul.lock.action.BLUETOOTH_PAIRING_REJECT"
    private const val NOTIFICATION_CHANNEL_ID = "manul_bluetooth_pairing"
    private const val NOTIFICATION_ID = 0x4254
    private const val REMOTE_INPUT_CODE = "bluetooth_code"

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
        /** Confirmation/consent/display/OOB: only Android Settings
         * (BLUETOOTH_PRIVILEGED) can answer; Manul must not abort. */
        val needsSystemAnswer: Boolean
            get() = !needsEntry
    }

    private val _request = MutableStateFlow<Request?>(null)
    val request: StateFlow<Request?> = _request.asStateFlow()

    private val started = AtomicBoolean(false)
    private val promptHosts = AtomicInteger(0)
    @Volatile private var appContext: Context? = null
    // Snapshot of the Lock Task policy before the temporary pairing
    // window, restored exactly when pairing resolves.
    @Volatile private var pairingWindowSnapshot: Pair<Set<String>, Int>? = null

    /** Single-kiosk overlay registers here so it can open its panel. */
    @Volatile
    var overlayPresenter: (() -> Boolean)? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            handle(context, intent, this)
        }
    }

    fun start(context: Context) {
        appContext = context.applicationContext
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
                ContextCompat.RECEIVER_EXPORTED,
            )
        }.onFailure {
            started.set(false)
            Log.w("ManulBluetooth", "Cannot register pairing receiver", it)
        }
    }

    /**
     * Full restore / repair: drop any pending pairing request, cancel
     * the pairing notification, restore the Lock Task pairing window
     * exactly, and stop any discovery Manul left running, so regular
     * Bluetooth pairing/connection outside Manul works again.
     */
    fun restoreBluetoothState(context: Context) {
        _request.value = null
        cancelPairingNotification(context)
        restoreSystemPairingWindow(context)
        runCatching {
            val adapter = context.getSystemService(
                android.bluetooth.BluetoothManager::class.java,
            )?.adapter
            if (adapter != null && adapter.isDiscovering) {
                adapter.cancelDiscovery()
            }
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
        appContext = context.applicationContext
        // BLUETOOTH_CONNECT is required to answer entry variants and
        // to read the device; owners grant it silently first.
        runCatching { grantRuntimePermissionsIfOwner(context) }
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
            if (existing.needsEntry) abort(receiver)
            return
        }
        val name = cleanBluetoothName(
            runCatching { device.name }.getOrNull(), address,
        ) ?: cleanBluetoothName(
            runCatching {
                if (Build.VERSION.SDK_INT >= 30) device.alias else null
            }.getOrNull(), address,
        ) ?: address
        val request = Request(device, address, name, variant, key, now)
        _request.value = request
        if (request.needsEntry) {
            abort(receiver)
            postPairingNotification(context, request)
            present(context)
        } else if (!openSystemPairingWindow(context, request).also {
                postPairingNotification(context, request)
            }
        ) {
            // Confirmation/consent/display/OOB must be answered by
            // Android Settings itself. Do not abort. If its dialog
            // could not open directly, show Manul's card pointing to
            // the Bluetooth notification in the temporary window;
            // bringing Home forward over a launched dialog would
            // bury the only approval that can actually answer.
            present(context)
        }
    }

    private fun abort(receiver: BroadcastReceiver) {
        // Only ordered broadcasts can be aborted; on builds where this
        // is not ordered, Manul's prompt still answers the request and
        // Android dismisses its own dialog once pairing resolves.
        if (!receiver.isOrderedBroadcast) return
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
        val current = _request.value
        if (current == null) {
            appContext?.let {
                cancelPairingNotification(it)
                restoreSystemPairingWindow(it)
            }
            return
        }
        @Suppress("DEPRECATION")
        val device = intent.getParcelableExtra<BluetoothDevice>(
            BluetoothDevice.EXTRA_DEVICE,
        )
        val address = runCatching { device?.address }.getOrNull()
        if (address.isNullOrBlank() || address == current.address) {
            _request.value = null
            appContext?.let {
                cancelPairingNotification(it)
                restoreSystemPairingWindow(it)
            }
        }
    }

    fun clear(request: Request) {
        if (_request.value?.receivedAtMillis == request.receivedAtMillis) {
            _request.value = null
            appContext?.let {
                cancelPairingNotification(it)
                restoreSystemPairingWindow(it)
            }
        }
    }

    /**
     * Switch-style connection notification with a clear Approve button
     * (and Reject), beside the in-launcher card. PIN/passkey entry is
     * answered from the notification code field; confirmation/consent
     * opens Android's own approval, the only answer allowed without
     * BLUETOOTH_PRIVILEGED.
     */
    private fun postPairingNotification(context: Context, request: Request) {
        runCatching {
            val hebrew = (context.applicationContext as? ManulApplication)
                ?.securePreferences?.getBoolean("hebrew", true) ?: true
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        NOTIFICATION_CHANNEL_ID,
                        if (hebrew) "אישור חיבור Bluetooth" else "Bluetooth pairing approval",
                        NotificationManager.IMPORTANCE_HIGH,
                    ),
                )
            }
            fun actionIntent(action: String, requestCode: Int): PendingIntent =
                PendingIntent.getBroadcast(
                    context,
                    requestCode,
                    Intent(context, BluetoothPairingActionReceiver::class.java).setAction(action),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
            val approveAction = NotificationCompat.Action.Builder(
                R.drawable.ic_manul,
                if (hebrew) "אשר חיבור" else "Approve",
                actionIntent(ACTION_NOTIFICATION_APPROVE, 1),
            ).apply {
                if (request.needsEntry) {
                    addRemoteInput(
                        RemoteInput.Builder(REMOTE_INPUT_CODE)
                            .setLabel(
                                if (hebrew) "הזינו את הקוד מהמכשיר"
                                else "Enter the code from the device",
                            )
                            .build(),
                    )
                }
            }.build()
            val rejectAction = NotificationCompat.Action.Builder(
                R.drawable.ic_manul,
                if (hebrew) "דחה" else "Reject",
                actionIntent(ACTION_NOTIFICATION_REJECT, 2),
            ).build()
            val openLauncher = PendingIntent.getActivity(
                context,
                3,
                Intent(context, ManulHomeActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                ),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val text = buildString {
                append(request.name)
                if (request.showsKey) append(" · ").append("%06d".format(request.key))
                append(
                    when {
                        request.needsEntry && hebrew ->
                            " מבקש להתחבר. הזינו את הקוד ולחצו אשר חיבור."
                        request.needsEntry ->
                            " wants to connect. Enter the code and tap Approve."
                        hebrew -> " מבקש להתחבר ב־Bluetooth. לחצו אשר חיבור."
                        else -> " wants to pair over Bluetooth. Tap Approve."
                    },
                )
            }
            val notification = NotificationCompat.Builder(context, NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_manul)
                .setContentTitle(
                    if (hebrew) "אישור חיבור Bluetooth" else "Bluetooth pairing request",
                )
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setAutoCancel(false)
                .setTimeoutAfter(60_000L)
                .setContentIntent(openLauncher)
                .setDeleteIntent(actionIntent(ACTION_NOTIFICATION_REJECT, 2))
                .addAction(approveAction)
                .addAction(rejectAction)
                .build()
            manager.notify(NOTIFICATION_ID, notification)
        }.onFailure {
            Log.w("ManulBluetooth", "Cannot post pairing notification", it)
        }
    }

    private fun cancelPairingNotification(context: Context) {
        runCatching {
            context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
        }
    }

    fun handleNotificationAction(context: Context, intent: Intent) {
        appContext = context.applicationContext
        val current = _request.value ?: run {
            cancelPairingNotification(context)
            return
        }
        when (intent.action) {
            ACTION_NOTIFICATION_APPROVE -> {
                if (current.needsEntry) {
                    val code = RemoteInput.getResultsFromIntent(intent)
                        ?.getCharSequence(REMOTE_INPUT_CODE)
                        ?.filter { it.isDigit() }
                        ?.toString()
                        .orEmpty()
                    val valid = when (current.variant) {
                        VARIANT_PASSKEY -> code.length == 6
                        VARIANT_PIN_16_DIGITS -> code.length == 16
                        VARIANT_PIN -> code.length in 4..16
                        else -> false
                    }
                    if (valid && approve(current, code)) clear(current) else present(context)
                } else if (!openSystemPairingWindow(context, current)) {
                    present(context)
                }
            }
            ACTION_NOTIFICATION_REJECT -> {
                reject(current)
                clear(current)
            }
        }
    }

    /**
     * Opens Android Settings' own pairing dialog over the launcher.
     * With Device/Profile Owner, Settings is temporarily allowlisted
     * in Lock Task and notifications/status bar are enabled only for
     * this window, so the system approval is reachable without
     * permanently releasing other apps' notifications. Without
     * ownership there is no Lock Task policy to relax and the direct
     * dialog launch is attempted as-is.
     */
    fun openSystemPairingWindow(context: Context, request: Request): Boolean {
        appContext = context.applicationContext
        runCatching { grantRuntimePermissionsIfOwner(context) }
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE)
            as? DevicePolicyManager
        val owner = dpm != null && (dpm.isDeviceOwnerApp(context.packageName) ||
            dpm.isProfileOwnerApp(context.packageName))
        if (owner && dpm != null && pairingWindowSnapshot == null) {
            runCatching {
                val admin = manulAdminComponent(context)
                val previousPackages = dpm.getLockTaskPackages(admin).toSet()
                val previousFeatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    dpm.getLockTaskFeatures(admin)
                } else {
                    DevicePolicyManager.LOCK_TASK_FEATURE_NONE
                }
                pairingWindowSnapshot = previousPackages to previousFeatures
                dpm.setLockTaskPackages(
                    admin,
                    (previousPackages + "com.android.settings").toTypedArray(),
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    dpm.setLockTaskFeatures(
                        admin,
                        DevicePolicyManager.LOCK_TASK_FEATURE_HOME or
                            DevicePolicyManager.LOCK_TASK_FEATURE_NOTIFICATIONS,
                    )
                }
                if (dpm.isDeviceOwnerApp(context.packageName)) {
                    runCatching { dpm.setStatusBarDisabled(admin, false) }
                }
            }.onFailure {
                Log.w("ManulBluetooth", "Cannot open pairing window policy", it)
            }
        }
        // Settings' dialog activity (AOSP BluetoothPairingDialog).
        // Some OEM builds do not export it; then the notification
        // Settings already posted is reachable in the window above.
        val dialog = Intent(BluetoothDevice.ACTION_PAIRING_REQUEST).apply {
            component = ComponentName(
                "com.android.settings",
                "com.android.settings.bluetooth.BluetoothPairingDialog",
            )
            putExtra(BluetoothDevice.EXTRA_DEVICE, request.device)
            putExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, request.variant)
            putExtra(BluetoothDevice.EXTRA_PAIRING_KEY, request.key)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(dialog); true }
            .onFailure {
                Log.i("ManulBluetooth", "Settings pairing dialog not launchable; notification window stays open", it)
            }
            .getOrDefault(false)
    }

    /** Restores the exact pre-pairing Lock Task policy. */
    fun restoreSystemPairingWindow(context: Context) {
        val snapshot = pairingWindowSnapshot ?: return
        pairingWindowSnapshot = null
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE)
            as? DevicePolicyManager ?: return
        runCatching {
            val admin = manulAdminComponent(context)
            val preferences =
                (context.applicationContext as? ManulApplication)?.securePreferences
            if (preferences != null) {
                // The foreground layer may have changed during pairing
                // (schedule/manual switch): reconcile derives the Lock
                // Task allowlist/features from the current layer
                // instead of restoring a stale pre-pairing snapshot
                // over it.
                ManulHomeLauncher.reconcile(context, preferences)
            } else {
                dpm.setLockTaskPackages(admin, snapshot.first.toTypedArray())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    dpm.setLockTaskFeatures(admin, snapshot.second)
                }
            }
            if (preferences != null) {
                LauncherSettingsProfile.applyStatusBar(
                    context, preferences, launcherActive(context),
                )
            }
        }.onFailure {
            Log.w("ManulBluetooth", "Cannot restore pairing window policy", it)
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
                // Confirmation/consent/display/OOB require
                // BLUETOOTH_PRIVILEGED; only Settings can answer.
                else -> false
            }
        }.onFailure {
            Log.w("ManulBluetooth", "Pairing approval denied", it)
        }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    fun reject(request: Request): Boolean {
        // setPairingConfirmation(false) also requires
        // BLUETOOTH_PRIVILEGED, so rejection is cancelBondProcess,
        // which covers entry and confirmation variants alike and
        // never leaves pairing hanging.
        val cancelled = runCatching {
            request.device.javaClass.getMethod("cancelBondProcess")
                .invoke(request.device) as? Boolean == true
        }.getOrDefault(false)
        appContext?.let {
            cancelPairingNotification(it)
            restoreSystemPairingWindow(it)
        }
        return cancelled
    }
}

/** Manifest entry so a pairing request can wake Manul in Lock Task. */
class BluetoothPairingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        BluetoothPairingApprovalCenter.start(context)
        BluetoothPairingApprovalCenter.handle(context, intent, this)
    }
}

/** Approve/Reject buttons on Manul's pairing notification. Not exported. */
class BluetoothPairingActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        BluetoothPairingApprovalCenter.handleNotificationAction(context, intent)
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
    var permissionRevision by remember(current.receivedAtMillis) { mutableStateOf(0) }
    val needsConnectPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        permissionRevision >= 0 &&
        ContextCompat.checkSelfPermission(
            context, Manifest.permission.BLUETOOTH_CONNECT,
        ) != PackageManager.PERMISSION_GRANTED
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
                            "ודאו שהקוד זהה לקוד שמוצג במכשיר ה־Bluetooth, ואז אשרו בחלון האישור של Android שנפתח מעל הלאונצ׳ר."
                        current.showsKey ->
                            "Make sure this code matches the Bluetooth device, then approve in the Android approval dialog over the launcher."
                        hebrew -> "המכשיר מבקש להתחבר ב־Bluetooth. אשרו בחלון האישור של Android שנפתח מעל הלאונצ׳ר; התראות אחרות נשארות חסומות."
                        else -> "This device wants to pair over Bluetooth. Approve in the Android approval dialog over the launcher; other notifications stay blocked."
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
                if (needsConnectPermission) {
                    // The single-kiosk overlay service hosts this card
                    // without an ActivityResultRegistryOwner, and
                    // rememberLauncherForActivityResult throws there.
                    // Only compose the requesting button in an Activity
                    // host; in the overlay, an owner grant is the only
                    // in-place path and the error points to the panel.
                    if (LocalActivityResultRegistryOwner.current != null) {
                        BluetoothConnectPermissionButton(
                            hebrew = hebrew,
                            onRevision = { permissionRevision++ },
                            onError = { error = it },
                        )
                    } else {
                        Button(onClick = {
                            runCatching { grantRuntimePermissionsIfOwner(context) }
                            permissionRevision++
                            if (ContextCompat.checkSelfPermission(
                                    context, Manifest.permission.BLUETOOTH_CONNECT,
                                ) != PackageManager.PERMISSION_GRANTED
                            ) {
                                error = if (hebrew) {
                                    "אין הרשאת Bluetooth. אשרו אותה בחלון המכשירים ונסו שוב."
                                } else {
                                    "Bluetooth permission is missing. Approve it in the devices panel and retry."
                                }
                            }
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (hebrew) "אשר הרשאת Bluetooth" else "Approve Bluetooth permission")
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    OutlinedButton(onClick = { reject() }) {
                        Text(if (hebrew) "דחה" else "Reject")
                    }
                    if (current.needsSystemAnswer) {
                        Button(onClick = {
                            if (!BluetoothPairingApprovalCenter
                                    .openSystemPairingWindow(context, current)
                            ) {
                                error = if (hebrew) {
                                    "חלון האישור של Android לא נפתח ישירות. משכו את שורת ההתראות מלמעלה ולחצו על התראת ה־Bluetooth; היא פתוחה רק עד סיום הצימוד."
                                } else {
                                    "The Android approval dialog did not open directly. Pull the notification shade down and tap the Bluetooth notification; it is open only until pairing ends."
                                }
                            }
                        }) {
                            Text(if (hebrew) "אשר חיבור" else "Approve")
                        }
                    } else {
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
                                    "Android דחתה את אישור החיבור. בדקו הרשאת Bluetooth ונסו שוב, או דחו והתחילו צימוד מחדש."
                                } else {
                                    "Android denied the pairing approval. Check Bluetooth permission and retry, or reject and pair again."
                                }
                            }
                        }) {
                            Text(if (hebrew) "אשר חיבור" else "Approve")
                        }
                    }
                }
        }
    }
}

/**
 * BLUETOOTH_CONNECT request button for Activity hosts only. Kept apart
 * from the card so the kiosk overlay host, which has no
 * ActivityResultRegistryOwner, never composes
 * rememberLauncherForActivityResult (it throws without one).
 */
@Composable
private fun BluetoothConnectPermissionButton(
    hebrew: Boolean,
    onRevision: () -> Unit,
    onError: (String) -> Unit,
) {
    val context = LocalContext.current
    val requestConnectPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { onRevision() }
    Button(onClick = {
        runCatching { grantRuntimePermissionsIfOwner(context) }
        onRevision()
        if (ContextCompat.checkSelfPermission(
                context, Manifest.permission.BLUETOOTH_CONNECT,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            runCatching {
                requestConnectPermission.launch(
                    Manifest.permission.BLUETOOTH_CONNECT,
                )
            }.onFailure {
                onError(
                    if (hebrew) {
                        "אין הרשאת Bluetooth. אשרו אותה בחלון המכשירים ונסו שוב."
                    } else {
                        "Bluetooth permission is missing. Approve it in the devices panel and retry."
                    },
                )
            }
        }
    }, modifier = Modifier.fillMaxWidth()) {
        Text(if (hebrew) "אשר הרשאת Bluetooth" else "Approve Bluetooth permission")
    }
}
