package com.manul.lock

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.TextView
import android.widget.Toast
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlin.math.abs

/**
 * True overlay host for the floating shade in single-app kiosk.
 *
 * The locked app stays in the foreground underneath: a small top handle
 * is the only always-visible window, pulling it down (or tapping it)
 * adds the full shade as an overlay window, and closing the shade
 * removes that window again. Nothing here launches Manul Home or the
 * locked app, so opening/closing the menu cannot close the app, send
 * it to the back, or restart it.
 */
class SingleKioskOverlayService : Service(), LifecycleOwner, SavedStateRegistryOwner,
    ViewModelStoreOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateController.savedStateRegistry
    override val viewModelStore: ViewModelStore = ViewModelStore()

    private lateinit var windowManager: WindowManager
    private lateinit var preferences: SharedPreferences
    private var handleView: View? = null
    private var statusReceiver: BroadcastReceiver? = null
    private var panelView: ComposeView? = null
    private var flashlightOn by mutableStateOf(false)

    private val preferenceListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            if (!shouldRun(this, preferences)) stopSelf()
        }

    // Bluetooth pairing approval pops inside this overlay panel, above
    // the locked app, instead of Android's notification that Lock Task
    // hides. Opening the panel never leaves the locked app.
    private val pairingPresenter: () -> Boolean = {
        if (shouldRun(this, preferences)) {
            openPanel()
            panelView != null
        } else {
            false
        }
    }

    override fun onCreate() {
        super.onCreate()
        savedStateController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
        preferences = (application as ManulApplication).securePreferences
        windowManager = getSystemService(WindowManager::class.java)
        startForegroundNotification()
        preferences.registerOnSharedPreferenceChangeListener(preferenceListener)
        BluetoothPairingApprovalCenter.start(this)
        BluetoothPairingApprovalCenter.overlayPresenter = pairingPresenter
        lifecycleRegistry.currentState = Lifecycle.State.STARTED
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!shouldRun(this, preferences)) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        showHandle()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (BluetoothPairingApprovalCenter.overlayPresenter === pairingPresenter) {
            BluetoothPairingApprovalCenter.overlayPresenter = null
        }
        preferences.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        closePanel()
        statusReceiver?.let { receiver -> runCatching { unregisterReceiver(receiver) } }
        statusReceiver = null
        handleView?.let { view -> runCatching { windowManager.removeView(view) } }
        handleView = null
        if (flashlightOn) {
            setFlashlight(this, false, StageNineStrings(preferences.getBoolean("hebrew", true)))
            flashlightOn = false
        }
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
        super.onDestroy()
    }

    private fun startForegroundNotification() {
        val hebrew = preferences.getBoolean("hebrew", true)
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    if (hebrew) "קיוסק מנעול" else "Manul kiosk",
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
        startForeground(
            NOTIFICATION_ID,
            NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_manul)
                .setContentTitle(if (hebrew) "קיוסק פעיל" else "Kiosk active")
                .setContentText(
                    if (hebrew) "משכו את הידית למעלה לפתיחת התפריט הצף."
                    else "Pull the top handle down for the floating menu.",
                )
                .setOngoing(true)
                .build(),
        )
    }

    private fun showHandle() {
        if (handleView != null) return
        val hebrew = preferences.getBoolean("hebrew", true)
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val handle = TextView(this).apply {
            text = (if (hebrew) "⌄  מנעול · " else "⌄  Manul · ") +
                manulStatusCompactText(this@SingleKioskOverlayService, hebrew)
            contentDescription = if (hebrew) {
                "פתיחת התפריט הצף מעל האפליקציה"
            } else {
                "Open the floating menu over the app"
            }
            setTextColor(Color.WHITE)
            textSize = 11f
            maxLines = 1
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(8), dp(22), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.argb(205, 35, 55, 140))
                setStroke(dp(1), Color.argb(160, 140, 170, 255))
            }
            var downY = 0f
            var openedByDrag = false
            // Fallbacks independent of the drag gesture: tap opens,
            // long-press opens a fresh panel (admin recovery).
            setOnClickListener { openPanelFresh() }
            setOnLongClickListener { openPanelFresh(); true }
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downY = event.rawY
                        openedByDrag = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!openedByDrag && event.rawY - downY >= dp(24)) {
                            openedByDrag = true
                            openPanelFresh()
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!openedByDrag && abs(event.rawY - downY) < dp(10)) {
                            openPanelFresh()
                        }
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> true
                    else -> false
                }
            }
        }
        val params = LayoutParams(
            LayoutParams.WRAP_CONTENT,
            dp(52),
            LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or
                LayoutParams.FLAG_NOT_TOUCH_MODAL or
                LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            // Below the very top edge/cutout so immersive + gesture
            // navigation cannot swallow the only admin handle.
            y = dp(10)
        }
        try {
            windowManager.addView(handle, params)
            handleView = handle
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    val currentHebrew = preferences.getBoolean("hebrew", true)
                    handle.text = (if (currentHebrew) "⌄  מנעול · " else "⌄  Manul · ") +
                        manulStatusCompactText(this@SingleKioskOverlayService, currentHebrew)
                }
            }
            statusReceiver = receiver
            registerReceiver(
                receiver,
                IntentFilter().apply {
                    addAction(android.net.wifi.WifiManager.WIFI_STATE_CHANGED_ACTION)
                    addAction(android.net.wifi.WifiManager.NETWORK_STATE_CHANGED_ACTION)
                    addAction(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED)
                    addAction(android.bluetooth.BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
                    addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED)
                    addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED)
                    addAction(android.location.LocationManager.MODE_CHANGED_ACTION)
                    addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
                },
            )
        } catch (failure: RuntimeException) {
            Toast.makeText(
                this,
                if (hebrew) {
                    "הידית הצפה נכשלה; פותח את תפריט המנהל בחלון חלופי."
                } else {
                    "The floating handle failed; opening the admin menu in a fallback window."
                },
                Toast.LENGTH_LONG,
            ).show()
            // Never trap the admin: the drawer activity hosts the same
            // shade + password gate over the locked app.
            openDrawerFallback()
            stopSelf()
        }
    }

    /**
     * Recovery open: a stale/invisible panel window must never make
     * the handle dead. Remove any existing panel and compose fresh.
     */
    private fun openPanelFresh() {
        closePanel()
        openPanel()
        if (panelView == null) openDrawerFallback()
    }

    private fun openDrawerFallback() {
        try {
            startActivity(
                Intent(this, KioskQuickDrawerActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (failure: RuntimeException) {
            Toast.makeText(
                this,
                if (preferences.getBoolean("hebrew", true)) {
                    "לא ניתן לפתוח את תפריט המנהל כרגע. נסו שוב מהידית."
                } else {
                    "The admin menu cannot open right now. Try the handle again."
                },
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    private fun openPanel() {
        if (panelView != null) return
        val hebrew = preferences.getBoolean("hebrew", true)
        val strings = StageNineStrings(hebrew)
        val composeView = ComposeView(this).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    closePanel()
                    true
                } else {
                    false
                }
            }
            setViewTreeLifecycleOwner(this@SingleKioskOverlayService)
            setViewTreeSavedStateRegistryOwner(this@SingleKioskOverlayService)
            setViewTreeViewModelStoreOwner(this@SingleKioskOverlayService)
            setContent {
                manulHomeTheme(darkMode = true, hebrew = hebrew) {
                    CompositionLocalProvider(
                        LocalLayoutDirection provides
                            if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    ) {
                        KioskFloatingMenu(
                            preferences = preferences,
                            hebrew = hebrew,
                            flashlightOn = flashlightOn,
                            onToggleFlashlight = {
                                val target = !flashlightOn
                                // setFlashlight reports enable failures
                                // itself; a second toast here duplicated it.
                                flashlightOn = setFlashlight(
                                    this@SingleKioskOverlayService,
                                    target,
                                    strings,
                                )
                            },
                            // Radio selection panels are Activity dialogs;
                            // the tiles themselves still toggle in place.
                            onWifi = { openRadioPanel("wifi") },
                            onBluetooth = { openRadioPanel("bluetooth") },
                            onOpenKioskSettings = { restricted ->
                                openSettings(
                                    if (restricted) {
                                        MainActivity.SettingsAccess.KIOSK_RESTRICTED
                                    } else {
                                        MainActivity.SettingsAccess.KIOSK_ADMIN
                                    },
                                )
                            },
                            onOpenMainSettings = {
                                openSettings(MainActivity.SettingsAccess.MAIN_ADMIN)
                            },
                            showTopSettingsGear = false,
                            showFloatingPill = false,
                            overlayMode = true,
                            initiallyExpanded = true,
                            onExpandedChanged = { expanded ->
                                if (!expanded) closePanel()
                            },
                        )
                        ManulPairingPrompt(hebrew)
                    }
                }
            }
        }
        val params = LayoutParams(
            LayoutParams.MATCH_PARENT,
            LayoutParams.MATCH_PARENT,
            LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            softInputMode = LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        try {
            windowManager.addView(composeView, params)
            panelView = composeView
            composeView.requestFocus()
        } catch (failure: RuntimeException) {
            Toast.makeText(
                this,
                if (hebrew) "התפריט הצף נכשל; פותח חלון מנהל חלופי."
                else "The floating menu failed; opening a fallback admin window.",
                Toast.LENGTH_LONG,
            ).show()
            openDrawerFallback()
        }
    }

    private fun closePanel() {
        val view = panelView ?: return
        panelView = null
        runCatching { windowManager.removeView(view) }
        // The locked app was never left; removing the overlay window
        // simply reveals it again, exactly where it was.
    }

    private fun openRadioPanel(panel: String) {
        // Radio panels need an Activity for permission results; the
        // drawer activity hosts the real Wi-Fi/Bluetooth dialogs over
        // the locked app and finishing it returns to that app.
        closePanel()
        try {
            startActivity(
                Intent(this, KioskQuickDrawerActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(KioskQuickDrawerActivity.EXTRA_RADIO_PANEL, panel),
            )
        } catch (failure: RuntimeException) {
            Toast.makeText(
                this,
                if (preferences.getBoolean("hebrew", true)) {
                    "לא ניתן לפתוח את חלון החיבור כרגע."
                } else {
                    "The connection panel cannot open right now."
                },
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    private fun openSettings(access: MainActivity.SettingsAccess) {
        try {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(
                        MainActivity.EXTRA_SETTINGS_ACCESS_TOKEN,
                        MainActivity.issueSettingsAccess(access),
                    ),
            )
            // Do not leave the handle/panel over Settings. Returning to
            // Manul Home in single mode starts the overlay again before
            // the locked app is relaunched.
            stopSelf()
        } catch (failure: RuntimeException) {
            Toast.makeText(
                this,
                if (preferences.getBoolean("hebrew", true)) {
                    "לא ניתן לפתוח הגדרות כרגע. התפריט נשאר מעל האפליקציה."
                } else {
                    "Settings cannot open right now. The menu stays over the app."
                },
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    companion object {
        private const val CHANNEL_ID = "manul_single_kiosk_overlay"
        private const val NOTIFICATION_ID = 9341

        fun shouldRun(context: Context, preferences: SharedPreferences): Boolean =
            // Verified HOME only: never float kiosk additions over
            // the outside launcher when approval is missing.
            ManulHomeLauncher.isDefaultHome(context) &&
                ManulHomeLauncher.currentMode(preferences) == ManulHomeLauncher.MODE_SINGLE &&
                ManulHomeLauncher.effectiveSingleKioskTarget(preferences).isNotBlank() &&
                Settings.canDrawOverlays(context)

        /** Starts the overlay just before the locked app is launched. */
        fun startIfNeeded(context: Context, preferences: SharedPreferences) {
            if (!shouldRun(context, preferences)) return
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, SingleKioskOverlayService::class.java),
                )
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, SingleKioskOverlayService::class.java))
            }
        }
    }
}
