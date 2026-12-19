package com.manul.lock

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.nsd.NsdManager
import android.provider.Settings
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import java.io.IOException
import java.security.GeneralSecurityException
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

object WirelessAdbGuide {
    /**
     * OEMs do not always expose the dedicated Wireless debugging settings activity.
     * Try the dedicated page first, then Developer options, then the main Settings app.
     */
    fun openWirelessDebuggingSettings(context: Context): Boolean {
        val intents = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            listOf(
                Intent("android.settings.WIRELESS_DEBUGGING_SETTINGS"),
                Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
                Intent(Settings.ACTION_SETTINGS),
            )
        } else {
            listOf(
                Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
                Intent(Settings.ACTION_SETTINGS),
            )
        }
        for (intent in intents) {
            try {
                context.startActivity(intent)
                return true
            } catch (_: ActivityNotFoundException) {
                // Try the next Android settings entry point.
            } catch (_: SecurityException) {
                // Some OEM settings activities are not exported; try a broader screen.
            }
        }
        return false
    }

    private const val CHANNEL_ID = "wireless_adb_pairing"
    private const val NOTIFICATION_ID = 6201
    private const val PREFS = "wireless_adb_discovery"
    private const val PAIRING_TYPE = "_adb-tls-pairing._tcp."
    private const val CONNECT_TYPE = "_adb-tls-connect._tcp."
    const val ACTION_PAIR = "com.manul.lock.WIRELESS_ADB_PAIR"
    const val PAIRING_CODE_KEY = "pairing_code"
    private val discoveryListeners = ConcurrentHashMap<String, NsdManager.DiscoveryListener>()

    fun start(context: Context, pairingCodeLabel: String) {
        startDiscovery(context, excludeOwnAddresses = false)
        showPairingNotification(
            context.applicationContext,
            pairingCodeLabel,
            "פתחו ניפוי אלחוטי והזינו את הקוד בן 6 הספרות שמוצג במכשיר.",
        )
    }

    /**
     * Discovery for provisioning a *different* phone from this one. No pairing
     * notification is shown (the code is typed in the provisioner screen), and
     * this phone's own Wireless-debugging endpoints are ignored so the screen
     * cannot pair with itself when both phones advertise ADB.
     */
    internal fun startTargetDiscovery(context: Context) {
        startDiscovery(context, excludeOwnAddresses = true)
    }

    internal fun stopDiscovery(context: Context) {
        val manager = context.applicationContext
            .getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        discoveryListeners.values.forEach { listener ->
            runCatching { manager.stopServiceDiscovery(listener) }
        }
        discoveryListeners.clear()
    }

    private fun startDiscovery(context: Context, excludeOwnAddresses: Boolean) {
        val appContext = context.applicationContext
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("pairing_host")
            .remove("pairing_port")
            .remove("connect_host")
            .remove("connect_port")
            .apply()
        val manager = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
        discover(manager, appContext, PAIRING_TYPE, excludeOwnAddresses)
        discover(manager, appContext, CONNECT_TYPE, excludeOwnAddresses)
    }

    private fun ownAddresses(): Set<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .mapNotNull { it.hostAddress?.substringBefore('%') }
            .toSet()
    }.getOrDefault(emptySet())

    private fun discover(
        manager: NsdManager,
        context: Context,
        serviceType: String,
        excludeOwnAddresses: Boolean,
    ) {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, errorCode: Int) {
                runCatching { manager.stopServiceDiscovery(this) }
                discoveryListeners.remove(serviceType, this)
                (context.applicationContext as? ManulApplication)?.recordLog(
                    "ERROR",
                    "הפעלת גילוי ADB נכשלה ($type), קוד שגיאה $errorCode.",
                )
            }
            override fun onStopDiscoveryFailed(type: String, errorCode: Int) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!serviceInfo.serviceType.contains(serviceType.removeSuffix("."))) return
                try {
                    manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            val address = info.host?.hostAddress ?: return
                            if (excludeOwnAddresses && address in ownAddresses()) return
                            val key = if (serviceType == PAIRING_TYPE) "pairing" else "connect"
                            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                                .putString("${key}_host", address)
                                .putInt("${key}_port", info.port)
                                .apply()
                        }
                    })
                } catch (_: RuntimeException) {
                    // Discovery can race with service shutdown; the next announcement will retry.
                }
            }
        }
        discoveryListeners.put(serviceType, listener)?.let { previous ->
            runCatching { manager.stopServiceDiscovery(previous) }
        }
        try {
            manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (error: RuntimeException) {
            (context.applicationContext as? ManulApplication)?.recordLog(
                "ERROR",
                "גילוי שירות ADB נכשל ($serviceType): ${error.localizedMessage ?: error.javaClass.simpleName}",
            )
        }
    }

    private fun showPairingNotification(context: Context, pairingCodeLabel: String, text: String) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Wireless ADB pairing", NotificationManager.IMPORTANCE_HIGH),
            )
        }
        val replyIntent = Intent(context, WirelessAdbPairReceiver::class.java).setAction(ACTION_PAIR)
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val replyPendingIntent = PendingIntent.getBroadcast(context, NOTIFICATION_ID, replyIntent, pendingFlags)
        val remoteInput = RemoteInput.Builder(PAIRING_CODE_KEY)
            .setLabel(pairingCodeLabel)
            .setAllowFreeFormInput(true)
            .build()
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_manul)
            .setContentTitle("מנעול · צימוד ADB אלחוטי")
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(false)
            .addAction(
                NotificationCompat.Action.Builder(
                    R.drawable.ic_manul,
                    "הזנת קוד צימוד",
                    replyPendingIntent,
                ).addRemoteInput(remoteInput).setAllowGeneratedReplies(false).build(),
            )
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    internal fun showPairingResult(context: Context, message: String) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_manul)
            .setContentTitle("מנעול · צימוד ADB אלחוטי")
            .setContentText(message)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    internal fun discoveredEndpoints(context: Context): Pair<Pair<String, Int>?, Pair<String, Int>?> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val pairingHost = prefs.getString("pairing_host", null)
        val connectHost = prefs.getString("connect_host", null)
        val pairing = pairingHost?.let { it to prefs.getInt("pairing_port", 0) }
            ?.takeIf { it.second in 1..65535 }
        val connect = connectHost?.let { it to prefs.getInt("connect_port", 0) }
            ?.takeIf { it.second in 1..65535 }
        return pairing to connect
    }
}

class WirelessAdbPairReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pairingCode = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(WirelessAdbGuide.PAIRING_CODE_KEY)
            ?.toString()
            ?.trim()
        if (pairingCode == null || !pairingCode.matches(Regex("\\d{6}"))) {
            WirelessAdbGuide.showPairingResult(context, "יש להזין קוד צימוד בן 6 ספרות.")
            return
        }
        val pairing = WirelessAdbGuide.discoveredEndpoints(context).first
        if (pairing == null) {
            WirelessAdbGuide.showPairingResult(context, "לא נמצאה יציאת צימוד. פתחו שוב את ניפוי האלחוטי ונסו שנית.")
            return
        }
        val pendingResult = goAsync()
        thread(name = "manul-adb-pair") {
            try {
                val adb = ManulAdbConnectionManager.get(context)
                val paired = adb.pairWithTarget(pairing.first, pairing.second, pairingCode)
                var connected = false
                if (paired) {
                    // Android may publish the TLS connect endpoint only after pairing completes.
                    // Keep discovery alive and wait briefly instead of failing on the first lookup.
                    val deadline = SystemClock.elapsedRealtime() + 10_000L
                    while (!connected && SystemClock.elapsedRealtime() < deadline) {
                        val latestConnect = WirelessAdbGuide.discoveredEndpoints(context).second
                        if (latestConnect != null) {
                            connected = runCatching {
                                adb.connectToTarget(latestConnect.first, latestConnect.second)
                            }.getOrDefault(false)
                        }
                        if (!connected) SystemClock.sleep(250L)
                    }
                }
                val message = when {
                    !paired -> "הצימוד נכשל. בדקו את קוד הצימוד ונסו שוב."
                    connected -> "הצימוד והחיבור הצליחו. חזרו למנעול להמשך ההגדרה."
                    else -> "הצימוד הצליח, אך לא נמצא חיבור ADB. ודאו שניפוי אלחוטי פעיל ונסו שוב."
                }
                (context.applicationContext as ManulApplication).recordLog("INFO", message)
                WirelessAdbGuide.showPairingResult(context, message)
            } catch (error: IOException) {
                recordFailure(context, error)
            } catch (error: GeneralSecurityException) {
                recordFailure(context, error)
            } catch (error: IllegalArgumentException) {
                recordFailure(context, error)
            } catch (error: IllegalStateException) {
                recordFailure(context, error)
            } catch (error: SecurityException) {
                recordFailure(context, error)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun recordFailure(context: Context, error: Exception) {
        val details = error.localizedMessage ?: error.javaClass.simpleName
        (context.applicationContext as ManulApplication).recordLog("ERROR", "צימוד ADB אלחוטי נכשל: $details")
        WirelessAdbGuide.showPairingResult(context, "פעולת ADB נכשלה. בדקו שהמכשיר והמחשב באותה רשת.")
    }
}
