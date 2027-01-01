@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import android.net.VpnService
import android.os.UserManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.Data
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class DnsAppInfo(val packageName: String, val label: String, val hidden: Boolean = false)

@Composable
internal fun DnsFilteringScreen(
    app: ManulApplication,
    devicePolicyManager: DevicePolicyManager,
    adminComponent: android.content.ComponentName,
    hebrew: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val preferences = remember(app) { app.securePreferences }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var pendingVpnAction by remember { mutableStateOf("master") }
    var preferencesRevision by remember { mutableStateOf(0) }
    val refreshState = remember(preferencesRevision) {
        preferences.getString(DnsFilterPolicy.PREF_LIST_REFRESH_STATE, "").orEmpty()
    }
    val refreshFailures = remember(preferencesRevision) {
        preferences.getString(DnsFilterPolicy.PREF_LIST_REFRESH_FAILED, "").orEmpty()
    }
    var activeTab by rememberSaveable { mutableStateOf(0) }
    var masterEnabled by remember { mutableStateOf(preferences.getBoolean(DnsFilterPolicy.PREF_MASTER, false)) }
    // DNS-only: full-traffic is retired; clear any stale preference.
    var fullTraffic by remember {
        if (preferences.getBoolean(DnsFilterPolicy.PREF_FULL_TRAFFIC, false)) {
            preferences.edit()
                .putBoolean(DnsFilterPolicy.PREF_FULL_TRAFFIC, false)
                .putBoolean("dns_blocked_owns_full", false)
                .commit()
        }
        mutableStateOf(false)
    }
    var strictNetFree by remember { mutableStateOf(preferences.getBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, false)) }
    var blockHotspot by remember { mutableStateOf(preferences.getBoolean(DnsFilterPolicy.PREF_BLOCK_HOTSPOT, false)) }
    var filterHotspot by remember { mutableStateOf(preferences.getBoolean(DnsFilterPolicy.PREF_FILTER_HOTSPOT, false)) }
    var alwaysOn by remember { mutableStateOf(preferences.getBoolean(DnsFilterPolicy.PREF_ALWAYS_ON, false)) }
    var privateDnsEnabled by remember {
        mutableStateOf(preferences.getBoolean(PrivateDnsManager.PREF_ENABLED, false))
    }
    // Existing default is preserved: no stored choice means Private
    // DNS if it was already enabled, otherwise regular DNS.
    var dnsTransportMode by remember {
        mutableStateOf(DnsFilterPolicy.transportMode(preferences))
    }
    var pendingPrivateDnsActivated by remember { mutableStateOf<(() -> Unit)?>(null) }
    // Activation/restore run off the UI thread (Android's Private DNS
    // setter is blocking with a live connectivity check); the switch,
    // field and buttons are disabled while busy instead of freezing.
    var privateDnsBusy by remember { mutableStateOf(false) }
    // Host awaiting manual confirmation in system Settings (no Device
    // Owner): checked again on resume.
    var pendingManualPrivateDnsHost by rememberSaveable { mutableStateOf("") }
    var privateDnsHost by rememberSaveable {
        // Pre-fill Manul's default DNS when no host was saved yet, so
        // the user can activate it as-is instead of having to know and
        // type a hostname first. A saved host always wins.
        mutableStateOf(
            preferences.getString(PrivateDnsManager.PREF_HOST, "")
                ?.takeIf { it.isNotBlank() }
                ?: PrivateDnsManager.DEFAULT_HOST,
        )
    }
    var categoryStates by remember {
        mutableStateOf(DnsFilterPolicy.categories.associate {
            it.preferenceKey to preferences.getBoolean(it.preferenceKey, false)
        })
    }
    var safeSearch by remember { mutableStateOf(preferences.getBoolean("dns_filter_safe_search", false)) }
    var incognitoBlocked by remember { mutableStateOf(false) }
    LaunchedEffect(context, devicePolicyManager, adminComponent, preferencesRevision) {
        incognitoBlocked = withContext(Dispatchers.IO) {
            ChromeIncognitoPolicy.isBlocked(context, devicePolicyManager, adminComponent)
        }
    }
    var appSearchQuery by rememberSaveable { mutableStateOf("") }
    var blacklistText by rememberSaveable { mutableStateOf(preferences.getStringSet(DnsFilterPolicy.PREF_BLACKLIST, emptySet()).orEmpty().joinToString("\n")) }
    var whitelistText by rememberSaveable { mutableStateOf(preferences.getStringSet(DnsFilterPolicy.PREF_WHITELIST, emptySet()).orEmpty().joinToString("\n")) }
    var keywordText by rememberSaveable { mutableStateOf(preferences.getStringSet(DnsFilterPolicy.PREF_KEYWORDS, emptySet()).orEmpty().joinToString("\n")) }
    var syncedBlacklist by remember { mutableStateOf(blacklistText) }
    var syncedWhitelist by remember { mutableStateOf(whitelistText) }
    var syncedKeywords by remember { mutableStateOf(keywordText) }
    // Enabling full-traffic/blocked/strict/master is rolled back if the
    // tunnel then fails to establish, instead of leaving a switch on
    // with no filtering behind it.
    var pendingEnableRollback by remember { mutableStateOf<String?>(null) }
    val vpnStatus by ManulVpnService.status.collectAsStateWithLifecycle()
    val hotspotProxyStatus by HotspotFilterProxyService.status.collectAsStateWithLifecycle()
    val logs by app.database.dnsTrafficLogDao().observeRecent().collectAsStateWithLifecycle(initialValue = emptyList())
    // Display numbers only: read the count stored when each list was
    // loaded. Never scan/count list contents here (that read every list
    // and built a unique set on each open/toggle). null = a downloaded
    // list exists but its number was not stored yet; next refresh stores it.
    val domainCounts = remember(preferencesRevision) {
        DnsFilterPolicy.categories.associate { category ->
            category.id to DnsBlocklistStore.storedCount(context, preferences, category)
        }
    }
    val activeCounts = DnsFilterPolicy.categories
        .filter { (masterEnabled || filterHotspot) && categoryStates[it.preferenceKey] == true }
        .map { domainCounts[it.id] }
    val totalActiveDomains: Int? =
        if (activeCounts.any { it == null }) null else activeCounts.filterNotNull().sum()
    var installedApps by remember { mutableStateOf(emptyList<DnsAppInfo>()) }
    var appsLoading by remember { mutableStateOf(false) }
    var appsLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(activeTab, context) {
        if (activeTab == 1 && !appsLoaded) {
            appsLoading = true
            try {
                installedApps = withContext(Dispatchers.IO) {
                    @Suppress("DEPRECATION")
                    val hiddenRecords = manulHiddenAppRecords(context)
                    val hiddenPackages = hiddenRecords.mapTo(mutableSetOf()) { it.packageName }
                    val launchablePackages = context.packageManager.queryIntentActivities(
                        android.content.Intent(android.content.Intent.ACTION_MAIN)
                            .addCategory(android.content.Intent.CATEGORY_LAUNCHER),
                        android.content.pm.PackageManager.MATCH_ALL,
                    ).mapTo(mutableSetOf()) { it.activityInfo.packageName }
                    launchablePackages += hiddenPackages
                    val installedApps = context.packageManager.getInstalledApplications(
                        android.content.pm.PackageManager.MATCH_ALL or
                            android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES,
                    )
                        .filter { info ->
                            info.packageName != context.packageName &&
                                info.packageName in launchablePackages
                        }
                        .map { info ->
                            DnsAppInfo(
                                info.packageName,
                                appLabel(context, info),
                                hidden = info.packageName in hiddenPackages,
                            )
                        }
                    val syntheticHidden = hiddenRecords
                        .filter { record -> installedApps.none { it.packageName == record.packageName } }
                        .map { DnsAppInfo(it.packageName, it.label, hidden = true) }
                    (installedApps + syntheticHidden)
                        .distinctBy { it.packageName }
                        .sortedBy { it.label.lowercase() }
                }
                appsLoaded = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = error.localizedMessage ?: if (hebrew) "טעינת רשימת האפליקציות נכשלה." else "Could not load the app list."
                app.recordLog("ERROR", "טעינת אפליקציות למסך DNS נכשלה: ${error.message}")
                appsLoaded = true
            } finally {
                appsLoading = false
            }
        }
    }
    // ---- shared state helpers -------------------------------------
    // Master ownership ledger: which feature turned the master switch
    // on ("strict", "full", "blocked"). Turning that feature off
    // releases the master only when no other owner remains; a manual
    // master toggle clears the ledger (the user owns it now). The
    // legacy dns_strict_owns_master flag is kept in sync for restore.
    fun masterOwners(): Set<String> =
        preferences.getStringSet("dns_master_owners", null)?.toSet()
            ?: if (preferences.getBoolean("dns_strict_owns_master", false)) {
                setOf("strict")
            } else {
                emptySet()
            }

    fun writeOwners(editor: android.content.SharedPreferences.Editor, owners: Set<String>) {
        editor.putStringSet("dns_master_owners", owners)
            .putBoolean("dns_strict_owns_master", "strict" in owners)
    }

    fun commitOrStatus(editor: android.content.SharedPreferences.Editor): Boolean {
        val saved = editor.commit()
        if (!saved) {
            status = if (hebrew) "שמירת ההגדרה נכשלה; לא בוצע שינוי."
            else "Could not save the setting; nothing was changed."
        }
        return saved
    }

    fun syncSwitchStatesFromPrefs() {
        masterEnabled = preferences.getBoolean(DnsFilterPolicy.PREF_MASTER, false)
        fullTraffic = preferences.getBoolean(DnsFilterPolicy.PREF_FULL_TRAFFIC, false)
        strictNetFree = preferences.getBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, false)
        blockHotspot = preferences.getBoolean(DnsFilterPolicy.PREF_BLOCK_HOTSPOT, false)
        filterHotspot = preferences.getBoolean(DnsFilterPolicy.PREF_FILTER_HOTSPOT, false)
        alwaysOn = preferences.getBoolean(DnsFilterPolicy.PREF_ALWAYS_ON, false)
        privateDnsEnabled = preferences.getBoolean(PrivateDnsManager.PREF_ENABLED, false)
        dnsTransportMode = DnsFilterPolicy.transportMode(preferences)
        categoryStates = DnsFilterPolicy.categories.associate {
            it.preferenceKey to preferences.getBoolean(it.preferenceKey, false)
        }
        safeSearch = preferences.getBoolean("dns_filter_safe_search", false)
        val externalBlacklist = preferences.getStringSet(DnsFilterPolicy.PREF_BLACKLIST, emptySet())
            .orEmpty().joinToString("\n")
        if (blacklistText == syncedBlacklist) blacklistText = externalBlacklist
        syncedBlacklist = externalBlacklist
        val externalWhitelist = preferences.getStringSet(DnsFilterPolicy.PREF_WHITELIST, emptySet())
            .orEmpty().joinToString("\n")
        if (whitelistText == syncedWhitelist) whitelistText = externalWhitelist
        syncedWhitelist = externalWhitelist
        val externalKeywords = preferences.getStringSet(DnsFilterPolicy.PREF_KEYWORDS, emptySet())
            .orEmpty().joinToString("\n")
        if (keywordText == syncedKeywords) keywordText = externalKeywords
        syncedKeywords = externalKeywords
    }

    DisposableEffect(preferences) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            preferencesRevision += 1
            // External changes (remote mirror, another screen, the VPN
            // service) sync every switch, not only list counters.
            syncSwitchStatesFromPrefs()
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    // ---- Private DNS activation ------------------------------------
    // One path for the switch and the default-DNS button: the button
    // used to only select the default and tell the user to flip the
    // switch, so pressing it appeared to do nothing. Now it activates.
    // With Device Owner the host is set silently; without it Android
    // only allows the user to set Private DNS in system Settings, so
    // the host is copied to the clipboard, the settings page opens,
    // and the result is confirmed on resume instead of dead-ending
    // with "Device Owner required".
    // One filtering way at a time: Private DNS bypasses the local VPN,
    // so turning either on turns the other off, never both silently.
    fun turnOffVpnFiltering() {
        val wasOn = masterEnabled || strictNetFree || alwaysOn
        if (!wasOn) return
        if (alwaysOn && devicePolicyManager.isDeviceOwnerApp(context.packageName)) {
            runCatching {
                val restorePackage = preferences
                    .getString("always_on_vpn_restore_package", "")
                    ?.takeIf { it.isNotBlank() }
                val restoreLockdown = preferences
                    .getBoolean("always_on_vpn_restore_lockdown", false)
                devicePolicyManager.setAlwaysOnVpnPackage(
                    adminComponent, restorePackage, restoreLockdown,
                )
            }
        }
        val editor = preferences.edit()
            .putBoolean(DnsFilterPolicy.PREF_MASTER, false)
            .putBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, false)
            .putBoolean(DnsFilterPolicy.PREF_ALWAYS_ON, false)
        writeOwners(editor, emptySet())
        if (!commitOrStatus(editor)) return
        masterEnabled = false
        strictNetFree = false
        alwaysOn = false
        if (!preferences.getBoolean(DnsFilterPolicy.PREF_BLOCK_HOTSPOT, false)) {
            runCatching {
                context.startService(
                    Intent(context, ManulVpnService::class.java)
                        .setAction(ManulVpnService.ACTION_STOP),
                )
            }
        }
    }

    fun activatePrivateDns(hostToActivate: String, onActivated: () -> Unit = {}) {
        if (privateDnsBusy || privateDnsEnabled) return
        privateDnsBusy = true
        status = if (hebrew) "מפעיל DNS פרטי: $hostToActivate…"
        else "Activating Private DNS: $hostToActivate…"
        scope.launch {
            try {
                val owner = withContext(Dispatchers.IO) {
                    PrivateDnsManager.isOwner(context)
                }
                if (owner) {
                    val error = withContext(Dispatchers.IO) {
                        PrivateDnsManager.enable(
                            context, adminComponent, preferences, hostToActivate, hebrew,
                        )
                    }
                    if (error != null) {
                        // A failed enable can still leave the host
                        // active (recorded in prefs); show that
                        // truthfully instead of a stale off switch.
                        privateDnsEnabled = preferences.getBoolean(
                            PrivateDnsManager.PREF_ENABLED, false,
                        )
                        status = error
                    } else {
                        privateDnsEnabled = true
                        turnOffVpnFiltering()
                        privateDnsHost = preferences.getString(
                            PrivateDnsManager.PREF_HOST, hostToActivate,
                        ) ?: hostToActivate
                        status = if (hebrew) "DNS פרטי פעיל. הסינון הרגיל (VPN) כובה."
                        else "Private DNS active: $privateDnsHost"
                        app.recordLog(
                            "INFO",
                            "DNS פרטי הופעל כמנהל מערכת: $privateDnsHost",
                        )
                        onActivated()
                    }
                } else {
                    val error = withContext(Dispatchers.IO) {
                        PrivateDnsManager.prepareManualActivation(
                            context, adminComponent, preferences, hostToActivate, hebrew,
                        )
                    }
                    if (error != null) {
                        status = error
                    } else {
                        val host = PrivateDnsManager.normalizeHost(hostToActivate)
                            ?: hostToActivate
                        pendingManualPrivateDnsHost = host
                        pendingPrivateDnsActivated = onActivated
                        privateDnsHost = host
                        runCatching {
                            val clipboard = context.getSystemService(
                                Context.CLIPBOARD_SERVICE,
                            ) as ClipboardManager
                            clipboard.setPrimaryClip(
                                ClipData.newPlainText("Private DNS", host),
                            )
                        }
                        val opened = listOf(
                            Intent("android.settings.PRIVATE_DNS_SETTINGS"),
                            Intent(Settings.ACTION_WIRELESS_SETTINGS),
                            mainSettingsIntent(context),
                        ).any { intent ->
                            runCatching {
                                context.startActivity(intent)
                                true
                            }.getOrDefault(false)
                        }
                        status = if (hebrew) {
                            "בלי מנהל מערכת (Device Owner) Android מאפשר לקבוע DNS פרטי רק בהגדרות המערכת. " +
                                "המארח $host הועתק; בחרו \"שם מארח של ספק DNS פרטי\", הדביקו ושמרו, ואז חזרו לכאן לאישור." +
                                if (opened) "" else " פתחו ידנית: הגדרות > רשת ואינטרנט > DNS פרטי."
                        } else {
                            "Without Device Owner, Android only allows setting Private DNS in system Settings. " +
                                "Host $host was copied; choose \"Private DNS provider hostname\", paste, save, then return here to confirm." +
                                if (opened) "" else " Open manually: Settings > Network & internet > Private DNS."
                        }
                    }
                }
            } finally {
                privateDnsBusy = false
            }
        }
    }

    fun deactivatePrivateDns(onDeactivated: () -> Unit = {}) {
        if (privateDnsBusy) return
        privateDnsBusy = true
        status = if (hebrew) "מכבה DNS פרטי…" else "Turning Private DNS off…"
        scope.launch {
            try {
                // Turning off is always allowed to attempt, even
                // without Device Owner. The switch then shows the
                // recorded state: on a failed restore while Manul's
                // host is still active it stays on instead of claiming
                // off, and the message says how to finish manually.
                val restored = withContext(Dispatchers.IO) {
                    PrivateDnsManager.restoreDetailed(
                        context, adminComponent, preferences,
                    )
                }
                privateDnsEnabled = preferences.getBoolean(
                    PrivateDnsManager.PREF_ENABLED, false,
                )
                if (restored.outcome != PrivateDnsManager.RestoreOutcome.FAILED &&
                    !privateDnsEnabled
                ) {
                    onDeactivated()
                }
                status = when (restored.outcome) {
                    PrivateDnsManager.RestoreOutcome.RESTORED_EXACT ->
                        if (hebrew) "DNS פרטי כובה והמצב הקודם שוחזר בדיוק."
                        else "Private DNS off; the previous state was restored exactly."
                    PrivateDnsManager.RestoreOutcome.RESTORED_CLOSEST ->
                        if (hebrew) {
                            "המארח של מנעול אינו פעיל עוד וה־DNS הפרטי הוחזר למצב הקרוב ביותר ש־Android מאפשר (אוטומטי במקום כבוי או במקום מארח קודם שכבר לא זמין, או בלי בעלות אי אפשר לקבוע את המצב הקודם בדיוק)."
                        } else {
                            "Manul's host is no longer active and Private DNS was returned to the closest state Android allows (automatic instead of off or instead of a previous host that is no longer available, or the exact previous state cannot be set without ownership)."
                        }
                    PrivateDnsManager.RestoreOutcome.NOTHING_TO_RESTORE ->
                        if (restored.manualHostPreserved) {
                            if (hebrew) "לא היה מארח של מנעול להסיר; מארח שנקבע ידנית לא נדרס."
                            else "There was no Manul host to remove; a manually set host was not overridden."
                        } else {
                            if (hebrew) "DNS פרטי של מנעול אינו פעיל."
                            else "Manul's Private DNS is not active."
                        }
                    PrivateDnsManager.RestoreOutcome.FAILED ->
                        if (hebrew) {
                            "השחזור נכשל והמארח עדיין פעיל, ולכן המתג נשאר דלוק. כבו או שנו Private DNS בהגדרות Android (רשת ואינטרנט > DNS פרטי) ואז כבו את המתג שוב."
                        } else {
                            "Restore failed and the host is still active, so the switch stays on. Turn Private DNS off or change it in Android Settings (Network & internet > Private DNS), then turn this switch off again."
                        }
                }
            } finally {
                privateDnsBusy = false
            }
        }
    }

    // Returning from the manual system-Settings flow: record the host
    // only if it really became active; otherwise discard the prepared
    // snapshot so it cannot override a later manual change.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, pendingManualPrivateDnsHost) {
        val pendingHost = pendingManualPrivateDnsHost
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && pendingHost.isNotBlank()) {
                scope.launch {
                    val confirmed = withContext(Dispatchers.IO) {
                        PrivateDnsManager.confirmManualActivation(
                            context, adminComponent, preferences, pendingHost,
                        )
                    }
                    if (confirmed) {
                        privateDnsEnabled = true
                        turnOffVpnFiltering()
                        privateDnsHost = pendingHost
                        status = if (hebrew) "DNS פרטי פעיל. הסינון הרגיל (VPN) כובה."
                        else "Private DNS active: $pendingHost"
                        app.recordLog(
                            "INFO",
                            "DNS פרטי הופעל ידנית בהגדרות המערכת: $pendingHost",
                        )
                        pendingPrivateDnsActivated?.invoke()
                        pendingPrivateDnsActivated = null
                    } else {
                        withContext(Dispatchers.IO) {
                            PrivateDnsManager.cancelManualActivation(preferences)
                        }
                        privateDnsEnabled = preferences.getBoolean(
                            PrivateDnsManager.PREF_ENABLED, false,
                        )
                        pendingPrivateDnsActivated = null
                        status = if (hebrew) {
                            "ה-DNS הפרטי $pendingHost עדיין לא פעיל. אפשר לנסות שוב מהמתג."
                        } else {
                            "Private DNS $pendingHost is not active yet. You can retry from the switch."
                        }
                    }
                    pendingManualPrivateDnsHost = ""
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun startVpn(reconfigure: Boolean = false): Boolean {
        return try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ManulVpnService::class.java).setAction(
                    if (reconfigure) ManulVpnService.ACTION_RECONFIGURE else ManulVpnService.ACTION_START,
                ),
            )
            true
        } catch (error: SecurityException) {
            status = error.localizedMessage ?: if (hebrew) "הפעלת VPN מקומי נכשלה." else "Could not start Local VPN."
            app.recordLog("ERROR", "הפעלת VPN מקומי נדחתה: ${error.message}")
            false
        } catch (error: IllegalStateException) {
            status = error.localizedMessage ?: if (hebrew) "הפעלת VPN מקומי נכשלה." else "Could not start Local VPN."
            app.recordLog("ERROR", "הפעלת VPN מקומי נכשלה: ${error.message}")
            false
        }
    }

    fun stopVpn() {
        runCatching {
            context.startService(
                Intent(context, ManulVpnService::class.java).setAction(ManulVpnService.ACTION_STOP),
            )
        }
    }

    fun tunnelWantedByPrefs(): Boolean =
        preferences.getBoolean(DnsFilterPolicy.PREF_MASTER, false) ||
            preferences.getBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, false) ||
            preferences.getBoolean(DnsFilterPolicy.PREF_ALWAYS_ON, false) ||
            preferences.getBoolean(DnsFilterPolicy.PREF_BLOCK_HOTSPOT, false)

    fun restartVpnIfActive(reconfigure: Boolean = false) {
        if (tunnelWantedByPrefs()) startVpn(reconfigure) else stopVpn()
    }

    fun saveDnsTransportMode(mode: DnsFilterPolicy.DnsTransportMode) {
        if (!commitOrStatus(
                preferences.edit().putString(DnsFilterPolicy.PREF_TRANSPORT_MODE, mode.name),
            )
        ) {
            return
        }
        dnsTransportMode = mode
        // Safe restart: reconfigure rebuilds the tunnel with the new
        // DNS transport; if the tunnel is not wanted it stays off.
        restartVpnIfActive(reconfigure = true)
        status = if (hebrew) {
            when (mode) {
                DnsFilterPolicy.DnsTransportMode.REGULAR ->
                    "נבחר DNS רגיל. מתאים לרוב הרשתות; אם הראוטר חוסם DNS, בחרו DNS דרך HTTPS בפורט 443."
                DnsFilterPolicy.DnsTransportMode.PRIVATE_DOT ->
                    "נבחר DNS פרטי בפורט 853. שימו לב: הוא עוקף את סינון ה־DNS של ה־VPN המקומי."
                DnsFilterPolicy.DnsTransportMode.DOH_443 ->
                    "נבחר DNS דרך HTTPS בפורט 443. בקשות DNS של דומיינים מותרים יעברו מוצפן דרך 443, דומיינים חסומים נשארים חסומים, וה־VPN נשאר מקומי במכשיר."
            }
        } else {
            when (mode) {
                DnsFilterPolicy.DnsTransportMode.REGULAR -> "Regular DNS selected."
                DnsFilterPolicy.DnsTransportMode.PRIVATE_DOT -> "Private DNS (853) selected."
                DnsFilterPolicy.DnsTransportMode.DOH_443 -> "DNS over HTTPS (443) selected."
            }
        }
        app.recordLog("INFO", "מצב DNS שונה: ${mode.name}")
    }

    fun selectDnsTransportMode(mode: DnsFilterPolicy.DnsTransportMode) {
        if (privateDnsBusy || mode == dnsTransportMode) return
        when (mode) {
            DnsFilterPolicy.DnsTransportMode.PRIVATE_DOT -> {
                if (privateDnsEnabled) {
                    saveDnsTransportMode(mode)
                } else {
                    // Mode is saved only after Private DNS really
                    // activates (owner) or is confirmed on return
                    // from system Settings (manual).
                    activatePrivateDns(privateDnsHost) { saveDnsTransportMode(mode) }
                }
            }
            DnsFilterPolicy.DnsTransportMode.REGULAR,
            DnsFilterPolicy.DnsTransportMode.DOH_443 -> {
                if (privateDnsEnabled) {
                    // Turn system Private DNS off first; if restore
                    // fails the old mode stays selected.
                    deactivatePrivateDns { saveDnsTransportMode(mode) }
                } else {
                    saveDnsTransportMode(mode)
                }
            }
        }
    }

    fun turnOffPrivateDnsForVpn() {
        if (privateDnsEnabled) {
            deactivatePrivateDns {
                if (dnsTransportMode == DnsFilterPolicy.DnsTransportMode.PRIVATE_DOT) {
                    saveDnsTransportMode(DnsFilterPolicy.DnsTransportMode.REGULAR)
                }
            }
        } else if (dnsTransportMode == DnsFilterPolicy.DnsTransportMode.PRIVATE_DOT) {
            saveDnsTransportMode(DnsFilterPolicy.DnsTransportMode.REGULAR)
        }
    }

    /**
     * Manual master toggle. Semantics, stated in the UI too: master
     * off stops category/blacklist/keyword filtering, but Strict,
     * Always-on and the hotspot guard each keep the tunnel (and their
     * own blocking) alive until they are turned off themselves.
     * Permission must already be granted when enabling.
     */
    fun applyMasterManual(enabled: Boolean): Boolean {
        val editor = preferences.edit().putBoolean(DnsFilterPolicy.PREF_MASTER, enabled)
        writeOwners(editor, emptySet())
        if (!commitOrStatus(editor)) return false
        masterEnabled = enabled
        if (enabled) {
            turnOffPrivateDnsForVpn()
            pendingEnableRollback = "master"
            if (!startVpn()) {
                pendingEnableRollback = null
                val failureStatus = status
                applyMasterManual(false)
                status = failureStatus
                return false
            }
        } else {
            pendingEnableRollback = null
            status = if (strictNetFree || alwaysOn || blockHotspot) {
                if (hebrew) "הסינון הרגיל כבוי, אבל המנהרה עדיין פעילה בגלל Strict / Always-on / חסימת נקודה חמה, והחסימות שלהם עדיין חלות. כבו גם אותם כדי לעצור את ה-VPN לגמרי."
                else "Regular filtering is off, but the tunnel stays up for Strict / Always-on / hotspot guard and their blocking still applies. Turn those off too to stop the VPN completely."
            } else {
                ""
            }
            restartVpnIfActive()
        }
        return true
    }

    /**
     * The one Strict path, used with and without a permission round
     * trip: owns-master is recorded identically in both, atomically
     * with the strict/master switches in a single verified commit.
     */
    fun applyStrict(enabled: Boolean): Boolean {
        val owners = masterOwners().toMutableSet()
        val editor = preferences.edit()
            .putBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, enabled)
        if (enabled) {
            if (!preferences.getBoolean(DnsFilterPolicy.PREF_MASTER, false)) owners += "strict"
            editor.putBoolean(DnsFilterPolicy.PREF_MASTER, true)
        } else {
            owners -= "strict"
            if (owners.isEmpty() &&
                "strict" in masterOwners()
            ) {
                editor.putBoolean(DnsFilterPolicy.PREF_MASTER, false)
            }
        }
        writeOwners(editor, owners)
        if (!commitOrStatus(editor)) return false
        strictNetFree = enabled
        masterEnabled = preferences.getBoolean(DnsFilterPolicy.PREF_MASTER, false)
        if (enabled) {
            turnOffPrivateDnsForVpn()
            pendingEnableRollback = "strict"
            if (!startVpn(reconfigure = true)) {
                pendingEnableRollback = null
                val failureStatus = status
                applyStrict(false)
                status = failureStatus
                return false
            }
        } else {
            restartVpnIfActive(reconfigure = true)
        }
        return true
    }

    /**
     * Full-traffic engine with ownership + rollback: enabling it may
     * turn the master on (recorded as owner "full"); disabling it
     * releases the master only if it owned it and nothing else does.
     * Permission must already be granted when enabling.
     */
    fun applyFullTraffic(requested: Boolean): Boolean {
        // DNS-only: full-traffic can no longer be enabled.
        val enabled = false
        val owners = masterOwners().toMutableSet()
        val editor = preferences.edit()
            .putBoolean(DnsFilterPolicy.PREF_FULL_TRAFFIC, enabled)
        if (enabled) {
            if (!preferences.getBoolean(DnsFilterPolicy.PREF_MASTER, false)) owners += "full"
            // Manually enabling full-traffic takes ownership of it from
            // a blocked app that had turned it on.
            editor.putBoolean("dns_blocked_owns_full", false)
            editor.putBoolean(DnsFilterPolicy.PREF_MASTER, true)
        } else {
            editor.putBoolean("dns_blocked_owns_full", false)
            val ownedMaster = "full" in owners
            owners -= "full"
            if (ownedMaster && owners.isEmpty()) {
                editor.putBoolean(DnsFilterPolicy.PREF_MASTER, false)
            }
        }
        writeOwners(editor, owners)
        if (!commitOrStatus(editor)) return false
        fullTraffic = enabled
        masterEnabled = preferences.getBoolean(DnsFilterPolicy.PREF_MASTER, false)
        if (enabled) {
            pendingEnableRollback = "full"
            if (!startVpn(reconfigure = true)) {
                pendingEnableRollback = null
                val failureStatus = status
                applyFullTraffic(false)
                status = failureStatus
                return false
            }
        } else {
            restartVpnIfActive(reconfigure = true)
        }
        return true
    }

    /**
     * Per-app mode with blocked-app ownership: blocking an app turns
     * on full-traffic + master as owner "blocked" when needed;
     * unblocking the last blocked app releases both again. Any failure
     * leaves the previous mode untouched. Permission must already be
     * granted when blocking.
     */
    fun applyAppMode(packageName: String, nextMode: DnsAppMode): Boolean {
        if (nextMode == DnsAppMode.EXCLUDED &&
            preferences.getBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, false)
        ) {
            status = if (hebrew) "במצב Strict NetFree אי אפשר לעקוף את סינון ה־VPN." else
                "App bypass is disabled while Strict NetFree is active."
            return false
        }
        val owners = masterOwners().toMutableSet()
        val editor = preferences.edit()
            .putString(DnsFilterPolicy.appModeKey(packageName), nextMode.name)
        if (nextMode == DnsAppMode.BLOCKED) {
            // DNS-only: a blocked app gets every DNS query blocked;
            // no full-traffic engine is started for it.
            editor.putBoolean(DnsFilterPolicy.PREF_FULL_TRAFFIC, false)
            editor.putBoolean("dns_blocked_owns_full", false)
            if (!preferences.getBoolean(DnsFilterPolicy.PREF_MASTER, false)) {
                owners += "blocked"
            }
            editor.putBoolean(DnsFilterPolicy.PREF_MASTER, true)
        } else {
            val otherBlocked = preferences.all.entries.any { (key, value) ->
                key.startsWith("dns_filter_app_mode_") &&
                    key != DnsFilterPolicy.appModeKey(packageName) &&
                    value == DnsAppMode.BLOCKED.name
            }
            if (!otherBlocked) {
                if (preferences.getBoolean("dns_blocked_owns_full", false)) {
                    editor.putBoolean(DnsFilterPolicy.PREF_FULL_TRAFFIC, false)
                    editor.putBoolean("dns_blocked_owns_full", false)
                }
                if ("blocked" in owners) {
                    owners -= "blocked"
                    if (owners.isEmpty()) {
                        editor.putBoolean(DnsFilterPolicy.PREF_MASTER, false)
                    }
                }
            }
        }
        writeOwners(editor, owners)
        if (!commitOrStatus(editor)) return false
        fullTraffic = preferences.getBoolean(DnsFilterPolicy.PREF_FULL_TRAFFIC, false)
        masterEnabled = preferences.getBoolean(DnsFilterPolicy.PREF_MASTER, false)
        if (nextMode == DnsAppMode.BLOCKED) {
            turnOffPrivateDnsForVpn()
            pendingEnableRollback = "blocked:$packageName"
            status = if (hebrew) "האפליקציה חסומה ב-DNS בלבד: כל שאילתות ה-DNS שלה נחסמות, בלי להעביר את כל התנועה דרך ה-VPN."
            else "App blocked at DNS only: all its DNS queries are blocked, without routing all traffic through the VPN."
        } else {
            status = ""
        }
        if (tunnelWantedByPrefs()) {
            if (!startVpn(reconfigure = true) && nextMode == DnsAppMode.BLOCKED) {
                pendingEnableRollback = null
                applyAppMode(packageName, DnsAppMode.FILTERED)
                return false
            }
        } else {
            stopVpn()
        }
        return true
    }

    /**
     * Always-on. Turning it OFF is always allowed, even without
     * Device Owner: restore the snapshotted package + lockdown when
     * possible, and always clear the saved switch. Turning it on
     * snapshots package AND lockdown with a verified commit before
     * changing anything, and verifies the result.
     */
    fun applyAlwaysOn(enabled: Boolean): Boolean {
        if (!enabled) {
            var restored = true
            if (devicePolicyManager.isDeviceOwnerApp(context.packageName)) {
                restored = runCatching {
                    val restorePackage = preferences
                        .getString("always_on_vpn_restore_package", "")
                        ?.takeIf { it.isNotBlank() }
                    val restoreLockdown = preferences
                        .getBoolean("always_on_vpn_restore_lockdown", false)
                    devicePolicyManager.setAlwaysOnVpnPackage(
                        adminComponent, restorePackage, restoreLockdown,
                    )
                    devicePolicyManager.getAlwaysOnVpnPackage(adminComponent) == restorePackage
                }.getOrDefault(false)
            }
            val editor = preferences.edit()
                .putBoolean(DnsFilterPolicy.PREF_ALWAYS_ON, false)
            if (restored && devicePolicyManager.isDeviceOwnerApp(context.packageName)) {
                editor.remove("always_on_vpn_restore_package")
                    .remove("always_on_vpn_restore_lockdown")
            }
            if (!commitOrStatus(editor)) return false
            alwaysOn = false
            status = if (restored) "" else {
                if (hebrew) "המתג כובה, אבל בלי בעלות על המכשיר אי אפשר לוודא ש-Android הסיר את ה-Always-on; ייתכן שהוא עדיין מוגדר במערכת."
                else "Switch is off, but without Device Owner Android's Always-on assignment could not be verified removed; it may still be set in the system."
            }
            restartVpnIfActive()
            return true
        }
        return try {
            check(devicePolicyManager.isDeviceOwnerApp(context.packageName)) {
                if (hebrew) "נדרשת הרשאת Device Owner." else "Device Owner permission is required."
            }
            if (!preferences.contains("always_on_vpn_restore_package")) {
                val original = devicePolicyManager.getAlwaysOnVpnPackage(adminComponent)
                val originalLockdown = if (
                    android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q
                ) {
                    runCatching {
                        devicePolicyManager.isAlwaysOnVpnLockdownEnabled(adminComponent)
                    }.getOrDefault(false)
                } else {
                    false
                }
                check(
                    preferences.edit()
                        .putString("always_on_vpn_restore_package", original ?: "")
                        .putBoolean("always_on_vpn_restore_lockdown", originalLockdown)
                        .commit(),
                ) { "Could not snapshot the previous Always-on VPN." }
            }
            // Lockdown only in Strict, where the tunnel carries all
            // traffic: there a tunnel drop must fail closed instead
            // of leaking unfiltered. In split-DNS mode lockdown
            // would block all non-tunnel traffic, so it stays off.
            val desiredLockdown = ManulVpnLockSupport.desiredAlwaysOnLockdown(
                alwaysOn = true,
                strictNetFree = preferences.getBoolean(
                    DnsFilterPolicy.PREF_STRICT_NETFREE, false,
                ),
            )
            devicePolicyManager.setAlwaysOnVpnPackage(
                adminComponent, context.packageName, desiredLockdown,
            )
            check(
                devicePolicyManager.getAlwaysOnVpnPackage(adminComponent) == context.packageName &&
                    (!desiredLockdown || runCatching {
                        devicePolicyManager.isAlwaysOnVpnLockdownEnabled(adminComponent)
                    }.getOrDefault(false)),
            ) { "Android did not apply Always-on VPN." }
            if (!commitOrStatus(
                    preferences.edit().putBoolean(DnsFilterPolicy.PREF_ALWAYS_ON, true),
                )
            ) {
                // Roll the system assignment back to the snapshot.
                runCatching {
                    val restorePackage = preferences
                        .getString("always_on_vpn_restore_package", "")
                        ?.takeIf { it.isNotBlank() }
                    devicePolicyManager.setAlwaysOnVpnPackage(
                        adminComponent,
                        restorePackage,
                        preferences.getBoolean("always_on_vpn_restore_lockdown", false),
                    )
                }
                return false
            }
            alwaysOn = true
            status = ""
            turnOffPrivateDnsForVpn()
            pendingEnableRollback = "always"
            if (!startVpn()) {
                pendingEnableRollback = null
                val failureStatus = status
                applyAlwaysOn(false)
                status = failureStatus
                return false
            }
            true
        } catch (error: SecurityException) {
            status = error.localizedMessage ?: if (hebrew) "עדכון Always-on VPN נכשל." else "Could not update Always-on VPN."
            app.recordLog("ERROR", "עדכון Always-on VPN נדחה: ${error.message}")
            false
        } catch (error: IllegalStateException) {
            status = error.localizedMessage ?: if (hebrew) "עדכון Always-on VPN נכשל." else "Could not update Always-on VPN."
            app.recordLog("ERROR", "עדכון Always-on VPN נכשל: ${error.message}")
            false
        }
    }

    /**
     * Hotspot-settings guard. Turning it OFF is always allowed, even
     * without Device Owner; turning it on requires ownership and a
     * verified commit after the restriction is applied.
     */
    fun applyBlockHotspot(enabled: Boolean) {
        scope.launch {
            if (!enabled) {
                var released = true
                if (devicePolicyManager.isDeviceOwnerApp(context.packageName)) {
                    released = runCatching {
                        val netFree = withContext(Dispatchers.IO) {
                            NetFreeCertificateManager.checkNetworkStatus().connected == true
                        }
                        SettingPolicyEnforcementManager.setHotspotRestriction(
                            context, enabled = false, netFree = netFree,
                        )
                        true
                    }.getOrDefault(false)
                }
                if (commitOrStatus(
                        preferences.edit().putBoolean(DnsFilterPolicy.PREF_BLOCK_HOTSPOT, false),
                    )
                ) {
                    blockHotspot = false
                    status = if (released) "" else {
                        if (hebrew) "המתג כובה, אבל בלי בעלות על המכשיר אי אפשר לוודא שהגבלת הנקודה החמה הוסרה מהמערכת."
                        else "Switch is off, but without Device Owner the hotspot restriction could not be verified removed from the system."
                    }
                    restartVpnIfActive()
                }
                return@launch
            }
            try {
                check(devicePolicyManager.isDeviceOwnerApp(context.packageName)) {
                    if (hebrew) "נדרשת הרשאת Device Owner." else "Device Owner permission is required."
                }
                val netFree = withContext(Dispatchers.IO) {
                    NetFreeCertificateManager.checkNetworkStatus().connected == true
                }
                SettingPolicyEnforcementManager.setHotspotRestriction(
                    context, enabled = true, netFree = netFree,
                )
                check(
                    preferences.edit().putBoolean(DnsFilterPolicy.PREF_BLOCK_HOTSPOT, true).commit(),
                ) { "Could not save the hotspot guard state." }
                blockHotspot = true
                status = ""
                pendingEnableRollback = "hotspot"
                if (!startVpn()) {
                    pendingEnableRollback = null
                    applyBlockHotspot(false)
                }
            } catch (error: SecurityException) {
                status = error.localizedMessage ?: if (hebrew) "עדכון הגבלת נקודה חמה נכשל." else "Could not update hotspot restriction."
                app.recordLog("ERROR", "עדכון הגבלת נקודה חמה נדחה: ${error.message}")
            } catch (error: IllegalStateException) {
                status = error.localizedMessage ?: if (hebrew) "עדכון הגבלת נקודה חמה נכשל." else "Could not update hotspot restriction."
                app.recordLog("ERROR", "עדכון הגבלת נקודה חמה נכשל: ${error.message}")
            }
        }
    }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            // Both permission and no-permission paths go through the
            // same apply* functions, so ownership/commit semantics are
            // identical however the switch was reached.
            when {
                pendingVpnAction == "strict" -> applyStrict(true)
                pendingVpnAction == "always" -> applyAlwaysOn(true)
                pendingVpnAction == "hotspot" -> applyBlockHotspot(true)
                pendingVpnAction == "full" -> applyFullTraffic(true)
                pendingVpnAction.startsWith("blocked:") ->
                    applyAppMode(pendingVpnAction.removePrefix("blocked:"), DnsAppMode.BLOCKED)
                else -> applyMasterManual(true)
            }
        } else {
            // Permission denied: nothing was written yet, so there is
            // nothing to roll back and no switch is left half-on.
            status = when {
                pendingVpnAction == "strict" ->
                    if (hebrew) "נדרשת הרשאת VPN להפעלת מצב Strict." else "VPN permission is required for strict mode."
                pendingVpnAction == "always" ->
                    if (hebrew) "נדרשת הרשאת VPN להפעלת Always-on." else "VPN permission is required for Always-on."
                pendingVpnAction == "hotspot" ->
                    if (hebrew) "נדרשת הרשאת VPN לניטור שינויי רשת." else "VPN permission is required to monitor network changes."
                pendingVpnAction == "full" ->
                    if (hebrew) "נדרשת הרשאת VPN להפעלת מנוע מלא Strict." else "VPN permission is required for the strict full-traffic engine."
                pendingVpnAction.startsWith("blocked:") ->
                    if (hebrew) "נדרשת הרשאת VPN לחסימת האפליקציה." else "VPN permission is required to block the app."
                else ->
                    if (hebrew) "נדרשת הרשאת VPN להפעלת VPN מקומי." else "VPN permission is required to enable Local VPN."
            }
        }
    }

    fun requestVpnPermission(action: String): Boolean {
        val permissionIntent = VpnService.prepare(context) ?: return false
        pendingVpnAction = action
        vpnPermissionLauncher.launch(permissionIntent)
        return true
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            DnsFilterListWorker.schedule(context)
        }
        if (tunnelWantedByPrefs() && VpnService.prepare(context) == null) startVpn()
    }

    // Roll back an enable whose tunnel then failed to establish, and
    // surface a downgrade instead of claiming strict is running.
    LaunchedEffect(vpnStatus.state) {
        when (vpnStatus.state) {
            ManulVpnRunState.RUNNING_SPLIT,
            ManulVpnRunState.RUNNING_FULL,
            -> pendingEnableRollback = null
            ManulVpnRunState.DOWNGRADED_SPLIT -> {
                pendingEnableRollback = null
                status = if (hebrew) "אזהרה: מנוע מלא Strict לא נפתח במכשיר זה; פועל סינון DNS בלבד (split-tunnel)."
                else "Warning: the strict full-traffic engine could not open on this device; DNS-only split-tunnel filtering is running."
            }
            ManulVpnRunState.FAILED -> {
                val rollback = pendingEnableRollback
                pendingEnableRollback = null
                if (rollback != null) {
                    status = if (hebrew) "הפעלת ה-VPN נכשלה (${vpnStatus.detail}); ההגדרה הוחזרה למצב הקודם."
                    else "VPN failed to start (${vpnStatus.detail}); the setting was rolled back."
                    when {
                        rollback == "strict" -> applyStrict(false)
                        rollback == "full" -> applyFullTraffic(false)
                        rollback == "always" -> applyAlwaysOn(false)
                        rollback == "hotspot" -> applyBlockHotspot(false)
                        rollback.startsWith("blocked:") ->
                            applyAppMode(rollback.removePrefix("blocked:"), DnsAppMode.FILTERED)
                        else -> applyMasterManual(false)
                    }
                }
            }
            ManulVpnRunState.REVOKED -> {
                status = if (hebrew) "Android ביטל את ה-VPN המקומי; הסינון אינו פעיל למרות שהמתגים דלוקים."
                else "Android revoked the local VPN; filtering is not active even though the switches are on."
            }
            else -> Unit
        }
    }

    fun toggleMaster(enabled: Boolean) {
        if (enabled && requestVpnPermission("master")) return
        applyMasterManual(enabled)
    }

    CompositionLocalProvider(LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Column(
            Modifier.fillMaxSize().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {

            TextButton(onClick = onBack) { Text(if (hebrew) "חזרה" else "Back") }
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
            Text(if (hebrew) "סינון" else "Filtering", style = MaterialTheme.typography.headlineSmall)
            Text(
                if (hebrew) "סינון רגיל או DNS פרטי — אחד מכבה את השני."
                else "Regular filtering or Private DNS — one turns the other off.",
                style = MaterialTheme.typography.bodySmall,
            )
            // Fixed order, top of screen: master, then Always-on and
            // Strict immediately below it (never buried in a tab).
            DNS_TOP_SWITCH_ORDER.forEach { switchKey ->
                when (switchKey) {
                    "master" -> DnsSwitchRow(
                        if (hebrew) "סינון רגיל (VPN מקומי)" else "Regular filtering (local VPN)",
                        masterEnabled,
                        onCheckedChange = ::toggleMaster,
                    )
                    "always_on" -> {
                        DnsSwitchRow(
                            if (hebrew) "VPN פעיל תמיד (Always-on)" else "Always-on VPN",
                            alwaysOn,
                        ) { enabled ->
                            // Off is always allowed, even without Device Owner.
                            if (enabled && requestVpnPermission("always")) return@DnsSwitchRow
                            applyAlwaysOn(enabled)
                        }
                        Text(
                            if (hebrew) "הסינון נשאר דלוק תמיד." else "Filtering stays on.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    "strict" -> {
                        DnsSwitchRow(
                            if (hebrew) "Strict: NetFree בלבד" else "Strict: NetFree only",
                            strictNetFree,
                        ) { enabled ->
                            if (enabled && requestVpnPermission("strict")) return@DnsSwitchRow
                            applyStrict(enabled)
                        }
                        Text(
                            if (hebrew) "רק NetFree. בלי NetFree — כמעט הכול חסום."
                            else "NetFree only. Without it, almost everything is blocked.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            // Real tunnel state, not the switch position.
            Text(
                when (vpnStatus.state) {
                    ManulVpnRunState.OFF ->
                        if (hebrew) "כבוי" else "Actual VPN state: off."
                    ManulVpnRunState.STARTING ->
                        if (hebrew) "מתחיל…" else "Actual VPN state: starting…"
                    ManulVpnRunState.RUNNING_SPLIT ->
                        if (hebrew) "פעיל ✓" else "Actual VPN state: running — DNS filtering (split-tunnel)."
                    ManulVpnRunState.RUNNING_FULL ->
                        if (hebrew) "פעיל ✓" else "Actual VPN state: running — strict full-traffic engine."
                    ManulVpnRunState.DOWNGRADED_SPLIT ->
                        if (hebrew) "פעיל חלקית — DNS בלבד"
                        else "Actual VPN state: degraded — strict full-traffic could not open, DNS-only filtering is running."
                    ManulVpnRunState.FAILED ->
                        if (hebrew) "נכשל: ${vpnStatus.detail}"
                        else "Actual VPN state: failed (${vpnStatus.detail}). Filtering is not active."
                    ManulVpnRunState.REVOKED ->
                        if (hebrew) "Android ביטל את ה-VPN"
                        else "Actual VPN state: Android revoked the VPN. Filtering is not active."
                },
                style = MaterialTheme.typography.bodySmall,
                color = when (vpnStatus.state) {
                    ManulVpnRunState.FAILED, ManulVpnRunState.REVOKED,
                    ManulVpnRunState.DOWNGRADED_SPLIT,
                    -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            if (!masterEnabled && (strictNetFree || alwaysOn || blockHotspot)) {
                Text(
                    if (hebrew) "הראשי כבוי — המנהרה פועלת רק בגלל המתגים שלמעלה."
                    else "Master off — tunnel runs only for the switches above.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = activeTab == 0, onClick = { activeTab = 0 }, label = { Text(if (hebrew) "תוכן" else "Content") })
                FilterChip(selected = activeTab == 1, onClick = { activeTab = 1 }, label = { Text(if (hebrew) "אפליקציות" else "Apps") })
                FilterChip(selected = activeTab == 2, onClick = { activeTab = 2 }, label = { Text(if (hebrew) "DNS פרטי" else "Private DNS") })
            }

            if (activeTab == 0) {
                val updatedAt = remember(preferencesRevision) {
                    preferences.getLong(DnsFilterPolicy.PREF_LIST_UPDATED, 0)
                }
                if (updatedAt > 0) {
                    Text(
                        (if (hebrew) "עודכן: " else "Updated: ") +
                            java.text.DateFormat.getDateTimeInstance().format(java.util.Date(updatedAt)),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Button(
                    onClick = {
                        if (!commitOrStatus(
                                preferences.edit()
                                    .putString(DnsFilterPolicy.PREF_LIST_REFRESH_STATE, "running")
                                    .putString(DnsFilterPolicy.PREF_LIST_REFRESH_FAILED, ""),
                            )
                        ) {
                            return@Button
                        }
                        val request = OneTimeWorkRequestBuilder<DnsFilterListWorker>()
                            .setInputData(
                                Data.Builder()
                                    .putBoolean(DnsFilterListWorker.INPUT_FORCE, true)
                                    .build(),
                            )
                            // Same retry spacing as the nightly job: a
                            // failed manual refresh must not re-download
                            // all lists every ~30s in the background.
                            .setBackoffCriteria(
                                BackoffPolicy.EXPONENTIAL,
                                1,
                                java.util.concurrent.TimeUnit.HOURS,
                            )
                            .setConstraints(
                                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build(),
                            )
                            .build()
                        WorkManager.getInstance(context).enqueueUniqueWork(
                            "manul-dns-filter-lists-manual",
                            ExistingWorkPolicy.KEEP,
                            request,
                        )
                        status = if (hebrew) "הרענון התחיל ברקע. אפשר להמשיך להשתמש באפליקציה." else "Refresh started in the background. You can keep using the app."
                    },
                    enabled = refreshState != "running",
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        when (refreshState) {
                            "running" -> if (hebrew) "מרענן רשימות..." else "Refreshing lists..."
                            else -> if (hebrew) "רענן רשימות עכשיו" else "Refresh lists now"
                        },
                    )
                }
                Text(
                    if (hebrew) "מתעדכן לבד בלילה." else "Refreshes itself at night.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (refreshState == "success") {
                    Text(if (hebrew) "הרענון הושלם בהצלחה." else "Refresh completed successfully.")
                } else if (refreshState == "partial" || refreshState == "failed") {
                    Text(
                        if (hebrew) "חלק מהרשימות לא עודכנו: $refreshFailures. הרשימות הקודמות נשמרו." else
                            "Some lists could not be refreshed: $refreshFailures. Previous lists were kept.",
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Card(Modifier.fillMaxWidth(), colors = manulCardColors(), shape = ManulShapes.medium, border = CardDefaults.outlinedCardBorder()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(if (hebrew) "סה״כ דומיינים חסומים" else "Total blocked domains", style = MaterialTheme.typography.titleMedium)
                        Text(
                            totalActiveDomains?.toString() ?: "—",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            if (hebrew) "דומיינים בקטגוריות הפעילות" else "Domains in enabled categories",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (masterEnabled && categoryStates.values.any { it } && totalActiveDomains == 0) {
                    Card(Modifier.fillMaxWidth(), colors = manulCardColors(), shape = ManulShapes.medium, border = CardDefaults.outlinedCardBorder()) {
                        Text(
                            if (hebrew) "⚠ אזהרה: הסינון פעיל אבל 0 דומיינים חסומים בפועל. רעננו את הרשימות או בדקו חיבור לאינטרנט."
                            else "Warning: filtering is on but 0 domains are actually blocked. Refresh the lists or check the connection.",
                            modifier = Modifier.padding(12.dp),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
                DnsFilterPolicy.categories.forEach { category ->
                    val categoryEnabled = categoryStates[category.preferenceKey] ?: false
                    val activeCount = domainCounts[category.id]
                    Card(Modifier.fillMaxWidth(), colors = manulCardColors(), shape = ManulShapes.medium, border = CardDefaults.outlinedCardBorder()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            DnsSwitchRow(
                                if (hebrew) category.titleHe else category.titleEn,
                                categoryEnabled,
                                // Turning a category OFF is always
                                // allowed, even with the master off;
                                // turning it on needs something that
                                // actually applies it.
                                enabled = categoryEnabled || masterEnabled ||
                                    strictNetFree || filterHotspot,
                            ) { enabled ->
                                if (commitOrStatus(
                                        preferences.edit()
                                            .putBoolean(category.preferenceKey, enabled),
                                    )
                                ) {
                                    categoryStates =
                                        categoryStates + (category.preferenceKey to enabled)
                                }
                            }
                            Text(
                                if (activeCount == null) {
                                    if (hebrew) "דומיינים ברשימה: — (יוצג אחרי רענון רשימות)"
                                    else "Domains in list: — (shown after a list refresh)"
                                } else if (hebrew) {
                                    "דומיינים ברשימה: $activeCount" +
                                        if (categoryEnabled && masterEnabled) " (פעיל)" else ""
                                } else {
                                    "Domains in list: $activeCount" +
                                        if (categoryEnabled && masterEnabled) " (active)" else ""
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (categoryEnabled && activeCount == 0) {
                                Text(
                                    if (hebrew) "⚠ הקטגוריה פעילה אבל הרשימה ריקה — אין חסימה בפועל. רעננו רשימות."
                                    else "Warning: category is on but its list is empty — nothing is blocked. Refresh lists.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
                DnsSwitchRow(
                    if (hebrew) "כפיית SafeSearch" else "Force SafeSearch",
                    safeSearch,
                    enabled = safeSearch || masterEnabled || strictNetFree,
                ) { enabled ->
                    if (commitOrStatus(
                            preferences.edit().putBoolean("dns_filter_safe_search", enabled),
                        )
                    ) {
                        safeSearch = enabled
                    }
                }
                DnsSwitchRow(
                    if (hebrew) "חסימת גלישה בסתר ב-Chrome" else "Block Chrome Incognito",
                    incognitoBlocked,
                ) { enabled ->
                    val result = try {
                        ChromeIncognitoPolicy.setBlocked(context, devicePolicyManager, adminComponent, enabled)
                    } catch (error: SecurityException) {
                        error.localizedMessage ?: if (hebrew) "אין הרשאה לשנות מדיניות Chrome." else "Not authorized to change Chrome policy."
                    } catch (error: RuntimeException) {
                        error.localizedMessage ?: if (hebrew) "עדכון מדיניות Chrome נכשל." else "Could not update Chrome policy."
                    }
                    status = result
                    incognitoBlocked = ChromeIncognitoPolicy.isBlocked(context, devicePolicyManager, adminComponent)
                }
                Text(
                    if (hebrew) "Chrome בלבד." else
                        "This policy applies to Chrome only and requires Device Owner. Blocking in other browsers is not guaranteed.",
                    style = MaterialTheme.typography.bodySmall,
                )
                DomainSetEditor(
                    if (hebrew) "רשימה שחורה אישית" else "Personal blacklist",
                    blacklistText,
                    { blacklistText = it },
                    if (hebrew) "דומיין אחד בכל שורה" else "One domain per line",
                    if (hebrew) "שמירת רשימה שחורה" else "Save blacklist",
                ) {
                    if (commitOrStatus(
                            preferences.edit()
                                .putStringSet(DnsFilterPolicy.PREF_BLACKLIST, it.toDomainSet()),
                        )
                    ) {
                        syncedBlacklist = it
                        status = if (hebrew) "הרשימה השחורה נשמרה." else "Blacklist saved."
                    }
                }
                Text(
                    if (hebrew) "Supabase ו-GitHub תמיד פתוחים."
                    else "Supabase and GitHub are always open.",
                    style = MaterialTheme.typography.bodySmall,
                )
                DomainSetEditor(
                    if (hebrew) "רשימה לבנה אישית" else "Personal whitelist",
                    whitelistText,
                    { whitelistText = it },
                    if (hebrew) "דומיין אחד בכל שורה" else "One domain per line",
                    if (hebrew) "שמירת רשימה לבנה" else "Save whitelist",
                ) {
                    if (commitOrStatus(
                            preferences.edit()
                                .putStringSet(DnsFilterPolicy.PREF_WHITELIST, it.toDomainSet()),
                        )
                    ) {
                        syncedWhitelist = it
                        status = if (hebrew) "הרשימה הלבנה נשמרה." else "Whitelist saved."
                    }
                }
                DomainSetEditor(
                    if (hebrew) "חסימת מילות מפתח בדומיין" else "Block domain keywords",
                    keywordText,
                    { keywordText = it },
                    if (hebrew) "מילה אחת בכל שורה" else "One keyword per line",
                    if (hebrew) "שמירת מילות מפתח" else "Save keywords",
                ) {
                    if (commitOrStatus(
                            preferences.edit()
                                .putStringSet(DnsFilterPolicy.PREF_KEYWORDS, it.toDomainSet()),
                        )
                    ) {
                        syncedKeywords = it
                        status = if (hebrew) "מילות המפתח נשמרו." else "Keywords saved."
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        if (hebrew) "יעדים אחרונים" else "Recent destinations",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Button(
                        onClick = {
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { app.database.dnsTrafficLogDao().clear() }
                                    status = if (hebrew) "יעדים אחרונים נמחקו." else "Recent destinations cleared."
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (error: Exception) {
                                    status = error.localizedMessage ?: if (hebrew) "מחיקת היעדים נכשלה." else "Could not clear recent destinations."
                                    app.recordLog("ERROR", "מחיקת היסטוריית DNS נכשלה: ${error.message}")
                                }
                            }
                        },
                        enabled = logs.isNotEmpty(),
                    ) {
                        Text(if (hebrew) "מחק יעדים אחרונים" else "Clear recent destinations")
                    }
                }
                Text(
                    if (hebrew) "חסימות ושגיאות בלבד."
                    else "Blocks and errors only; allowed traffic is not logged.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (logs.isEmpty()) {
                    Text(if (hebrew) "עדיין אין חסימות או שגיאות." else "No blocks or errors yet.")
                }
                logs.forEach { entry ->
                    Card(Modifier.fillMaxWidth(), colors = manulCardColors(), shape = ManulShapes.medium, border = CardDefaults.outlinedCardBorder()) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(entry.domain, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${entry.action} · ${entry.packageName} · " +
                                        java.text.DateFormat.getTimeInstance().format(java.util.Date(entry.timestampMillis)),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            app.database.dnsTrafficLogDao().deleteById(entry.id)
                                        }
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (error: Exception) {
                                        status = error.localizedMessage ?: if (hebrew) "מחיקת היעד נכשלה." else "Could not delete the destination."
                                        app.recordLog("ERROR", "מחיקת יעד מהיסטוריית DNS נכשלה: ${error.message}")
                                    }
                                }
                            }) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = if (hebrew) "מחק יעד" else "Delete destination",
                                )
                            }
                        }
                    }
                }
            } else if (activeTab == 2) {
                Text(
                    if (hebrew) "איך ה־DNS עובד" else "How DNS works",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    if (hebrew) "53 = רגיל עם סינון. 853 = פרטי, בלי הסינון הרגיל."
                    else "How DNS goes out. Blocked stays blocked in every mode.",
                    style = MaterialTheme.typography.bodySmall,
                )
                listOf(
                    Triple(
                        DnsFilterPolicy.DnsTransportMode.REGULAR,
                        if (hebrew) "DNS רגיל (53)" else "Regular DNS (53)",
                        if (hebrew) "עם הסינון הרגיל. לרוב הרשתות." else {
                            "The normal choice for most networks. The VPN filters and forwards DNS as usual."
                        },
                    ),
                    Triple(
                        DnsFilterPolicy.DnsTransportMode.PRIVATE_DOT,
                        if (hebrew) "DNS פרטי (853)" else "Private DNS (853)",
                        if (hebrew) "מוצפן למארח שלמטה. מכבה את הסינון הרגיל." else {
                            "System encrypted DNS to the host below. It bypasses the local VPN DNS filtering."
                        },
                    ),
                ).forEach { (mode, title, explanation) ->
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clickable(enabled = !privateDnsBusy) { selectDnsTransportMode(mode) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        RadioButton(
                            selected = dnsTransportMode == mode,
                            enabled = !privateDnsBusy,
                            onClick = { selectDnsTransportMode(mode) },
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(title, style = MaterialTheme.typography.titleSmall)
                            Text(explanation, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Text(
                    if (hebrew) "DNS פרטי" else "Private DNS",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    if (hebrew) "סינון דרך מארח DNS. מפעיל אותו — הסינון הרגיל נכבה."
                    else "Filtering via a DNS host. Turning it on turns regular filtering off.",
                    style = MaterialTheme.typography.bodySmall,
                )
                // Warning, always visible before the field/switch:
                // system Private DNS bypasses the local VPN's DNS
                // filtering, so enabling it can silently un-filter
                // name resolution even while every VPN switch is on.
                Text(
                    if (hebrew) "⚠ בחר מארח שמסנן בעצמו, אחרת אין סינון."
                    else "Warning: pick a host that filters itself, or there is no filtering.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Text(
                    if (hebrew) "ברירת מחדל: ${PrivateDnsManager.DEFAULT_HOST} (מסנן)"
                    else "Default: ${PrivateDnsManager.DEFAULT_HOST} (filtered)",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = privateDnsHost,
                    onValueChange = { privateDnsHost = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !privateDnsEnabled && !privateDnsBusy,
                    label = {
                        Text(if (hebrew) "מארח DNS" else "DNS host")
                    },
                )
                Button(
                    onClick = {
                        // Activate, not just select: this button used to
                        // only save the choice and point at the switch,
                        // so pressing it looked like activation failed.
                        privateDnsHost = PrivateDnsManager.DEFAULT_HOST
                        activatePrivateDns(PrivateDnsManager.DEFAULT_HOST) {
                            saveDnsTransportMode(DnsFilterPolicy.DnsTransportMode.PRIVATE_DOT)
                        }
                    },
                    enabled = !privateDnsEnabled && !privateDnsBusy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (hebrew) "הפעל DNS פרטי (ברירת מחדל)"
                        else "Activate Manul's default DNS",
                    )
                }
                // FlowRow, not Row: the preset hostnames are long and
                // overflowed off-screen in a single row, so some
                // options could not be reached at all.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PrivateDnsManager.presets.forEach { preset ->
                        FilterChip(
                            selected = privateDnsHost == preset,
                            enabled = !privateDnsEnabled && !privateDnsBusy,
                            onClick = {
                                privateDnsHost = preset
                                commitOrStatus(
                                    preferences.edit()
                                        .putString(PrivateDnsManager.PREF_HOST, preset),
                                )
                            },
                            label = {
                                Text(
                                    if (preset == PrivateDnsManager.DEFAULT_HOST) {
                                        if (hebrew) "ברירת מחדל · $preset"
                                        else "Default · $preset"
                                    } else {
                                        preset
                                    },
                                )
                            },
                        )
                    }
                }
                DnsSwitchRow(
                    if (hebrew) "DNS פרטי פעיל" else "Private DNS on",
                    privateDnsEnabled,
                    enabled = !privateDnsBusy,
                ) { enabled ->
                    if (enabled) {
                        activatePrivateDns(privateDnsHost) {
                            saveDnsTransportMode(DnsFilterPolicy.DnsTransportMode.PRIVATE_DOT)
                        }
                    } else {
                        deactivatePrivateDns {
                            if (dnsTransportMode == DnsFilterPolicy.DnsTransportMode.PRIVATE_DOT) {
                                saveDnsTransportMode(DnsFilterPolicy.DnsTransportMode.REGULAR)
                            }
                        }
                    }
                }
                if (privateDnsBusy) {
                    Text(
                        if (hebrew) "בודק חיבור למארח ומפעיל… זה יכול לקחת כמה שניות."
                        else "Checking the host connection and activating… this can take a few seconds.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                val privateDnsNow = remember(preferencesRevision, privateDnsEnabled) {
                    PrivateDnsManager.current(context, adminComponent)
                }
                if (privateDnsNow != null) {
                    Text(
                        if (hebrew) {
                            "מצב DNS פרטי בפועל: " + when (privateDnsNow.first) {
                                DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME ->
                                    "מארח קבוע ${privateDnsNow.second ?: ""}"
                                DevicePolicyManager.PRIVATE_DNS_MODE_OPPORTUNISTIC -> "אוטומטי"
                                DevicePolicyManager.PRIVATE_DNS_MODE_OFF -> "כבוי"
                                else -> "לא ידוע"
                            }
                        } else {
                            "Actual Private DNS state: " + when (privateDnsNow.first) {
                                DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME ->
                                    "specified host ${privateDnsNow.second ?: ""}"
                                DevicePolicyManager.PRIVATE_DNS_MODE_OPPORTUNISTIC -> "opportunistic"
                                DevicePolicyManager.PRIVATE_DNS_MODE_OFF -> "off"
                                else -> "unknown"
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text(
                    if (hebrew) "הגנות נוספות" else "Extra protections",
                    style = MaterialTheme.typography.titleMedium,
                )
                if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
                    Text(
                        if (hebrew) "שיוך DNS לאפליקציות זמין מ-Android 10; VPN מקומי נתמך גם בגרסאות קודמות." else
                            "Per-app DNS attribution requires Android 10; Local VPN is also available on older versions.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                DnsSwitchRow(
                    if (hebrew) "חסימת הגדרות נקודה חמה מחוץ ל-NetFree" else "Block hotspot settings off NetFree",
                    blockHotspot,
                ) { enabled ->
                    // Off is always allowed, even without Device Owner.
                    if (enabled && !devicePolicyManager.isDeviceOwnerApp(context.packageName)) {
                        status = if (hebrew) "נדרשת הרשאת Device Owner." else "Device Owner permission is required."
                        return@DnsSwitchRow
                    }
                    if (enabled && requestVpnPermission("hotspot")) return@DnsSwitchRow
                    applyBlockHotspot(enabled)
                }
                DnsSwitchRow(
                    if (hebrew) "סינון נקודה חמה בחסימות הרגילות" else "Filter hotspot with the regular blocks",
                    filterHotspot,
                ) { enabled ->
                    if (!commitOrStatus(
                            preferences.edit()
                                .putBoolean(DnsFilterPolicy.PREF_FILTER_HOTSPOT, enabled),
                        )
                    ) {
                        return@DnsSwitchRow
                    }
                    filterHotspot = enabled
                    HotspotFilterProxyService.sync(context)
                    status = if (enabled) {
                        val addresses = HotspotFilterProxyService.proxyAddresses()
                        if (hebrew) {
                            "פרוקסי הסינון מתחיל. במכשיר המחובר לנקודה החמה הגדר פרוקסי ידני ב-Wi-Fi: " +
                                "כתובת ${addresses.firstOrNull() ?: "כתובת הטלפון בנקודה החמה"}, " +
                                "פורט ${HotspotFilterProxyService.PORT}."
                        } else {
                            "Filtering proxy is starting. On the connected device set a manual Wi-Fi proxy: " +
                                "host ${addresses.firstOrNull() ?: "this phone's hotspot address"}, " +
                                "port ${HotspotFilterProxyService.PORT}."
                        }
                    } else {
                        ""
                    }
                }
                if (filterHotspot) {
                    Text(
                        when (hotspotProxyStatus.state) {
                            HotspotProxyRunState.RUNNING ->
                                if (hebrew) "מצב פרוקסי בפועל: פעיל ומאזין." else "Actual proxy state: running and listening."
                            HotspotProxyRunState.STARTING ->
                                if (hebrew) "מצב פרוקסי בפועל: מתחיל…" else "Actual proxy state: starting…"
                            HotspotProxyRunState.FAILED ->
                                if (hebrew) "מצב פרוקסי בפועל: נכשל (${hotspotProxyStatus.detail}). נקודה חמה אינה מסוננת."
                                else "Actual proxy state: failed (${hotspotProxyStatus.detail}). Hotspot is not filtered."
                            HotspotProxyRunState.OFF ->
                                if (hebrew) "מצב פרוקסי בפועל: כבוי." else "Actual proxy state: off."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (hotspotProxyStatus.state == HotspotProxyRunState.FAILED) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                Text(
                    if (hebrew) "במכשיר המחובר: פרוקסי ידני ב-Wi-Fi עם הכתובת והפורט שלמעלה."
                    else "On the connected device: manual Wi-Fi proxy with the address and port above.",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (filterHotspot) {
                    val addresses = remember(preferencesRevision) {
                        HotspotFilterProxyService.proxyAddresses()
                    }
                    Text(
                        if (hebrew) {
                            "כתובת פרוקסי: ${addresses.joinToString(", ").ifEmpty { "הדלק נקודה חמה כדי לראות כתובת" }} " +
                                "· פורט ${HotspotFilterProxyService.PORT}"
                        } else {
                            "Proxy host: ${addresses.joinToString(", ").ifEmpty { "turn the hotspot on to see an address" }} " +
                                "· port ${HotspotFilterProxyService.PORT}"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            } else {
                Text(
                    if (hebrew) "לכל אפליקציה: מסונן / פתוח / חסום. חסום מדליק את הסינון הרגיל."
                    else "Per app: filtered / open / blocked. Blocked turns regular filtering on.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = appSearchQuery,
                    onValueChange = { appSearchQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(if (hebrew) "חיפוש לפי שם או package" else "Search name or package") },
                )
                if (appsLoading) {
                    Text(if (hebrew) "טוען רשימת אפליקציות…" else "Loading app list…")
                } else {
                    val filteredApps = installedApps.filter { info ->
                        appSearchQuery.isBlank() || info.label.contains(appSearchQuery, ignoreCase = true) ||
                            info.packageName.contains(appSearchQuery, ignoreCase = true)
                    }
                    if (filteredApps.isEmpty()) {
                        Text(
                            if (hebrew) "לא נמצאו אפליקציות." else "No applications found.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    // Height follows the content, capped for internal
                    // scrolling: a fixed heightIn(max = 560.dp) made
                    // the LazyColumn claim the full 560dp even with
                    // zero/few apps (e.g. after search filtering),
                    // leaving a huge empty gap in the DNS screen.
                    // ~196dp per card incl. spacing; taller cards
                    // (Strict/blocked notes) simply scroll inside.
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().height(
                            (filteredApps.size * 196).coerceAtMost(560).dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(filteredApps, key = { it.packageName }) { info ->
                            DnsAppPolicyCard(
                                context = context,
                                app = info,
                                preferences = preferences,
                            hebrew = hebrew,
                            strictNetFree = strictNetFree,
                            onModeChanged = { nextMode ->
                                if (nextMode == DnsAppMode.BLOCKED &&
                                    requestVpnPermission("blocked:${info.packageName}")
                                ) {
                                    // Nothing written until permission is
                                    // granted; the card syncs from prefs
                                    // after the launcher applies it.
                                    false
                                } else {
                                    applyAppMode(info.packageName, nextMode)
                                }
                            },
                            )
                        }
                    }
                }
            }
            if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Start)
        
        }
    }
    }
}

/** Top-of-screen switch order: master, Always-on, Strict. */
internal val DNS_TOP_SWITCH_ORDER = listOf("master", "always_on", "strict")

@Composable
private fun DnsSwitchRow(title: String, checked: Boolean, enabled: Boolean = true, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(title, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled, colors = manulSwitchColors())
    }
}

@Composable
private fun DomainSetEditor(
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    saveLabel: String,
    onSave: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            label = { Text(hint) },
        )
        TextButton(onClick = { onSave(value) }) { Text(saveLabel) }
    }
}

@Composable
private fun DnsAppPolicyCard(
    context: Context,
    app: DnsAppInfo,
    preferences: android.content.SharedPreferences,
    hebrew: Boolean,
    strictNetFree: Boolean,
    onModeChanged: (DnsAppMode) -> Boolean,
) {
    var mode by remember(app.packageName) { mutableStateOf(DnsFilterPolicy.appMode(preferences, app.packageName)) }
    DisposableEffect(app.packageName, preferences) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == DnsFilterPolicy.appModeKey(app.packageName)) {
                mode = DnsFilterPolicy.appMode(preferences, app.packageName)
            }
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    // Keyed by package so a reused slot never shows the previous app's icon.
    var icon by remember(app.packageName) { mutableStateOf<Drawable?>(null) }
    LaunchedEffect(app.packageName) {
        icon = withContext(Dispatchers.IO) {
            runCatching { context.packageManager.getApplicationIcon(app.packageName) }.getOrNull()
        }
    }
    val iconBitmap = remember(icon) { icon?.toBitmap()?.asImageBitmap() }
    Card(Modifier.fillMaxWidth(), colors = manulCardColors(), shape = ManulShapes.medium, border = CardDefaults.outlinedCardBorder()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (iconBitmap != null) {
                Image(bitmap = iconBitmap, contentDescription = app.label, modifier = Modifier.size(40.dp))
            } else {
                Text(app.label.take(1).uppercase(), modifier = Modifier.size(40.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(app.label, style = MaterialTheme.typography.titleMedium)
                    if (app.hidden) HiddenAppBadge(hebrew)
                }
                Text(app.packageName, style = MaterialTheme.typography.bodySmall)
                listOf(
                    DnsAppMode.BLOCKED to if (hebrew) "חסום" else "Blocked",
                    DnsAppMode.EXCLUDED to if (hebrew) "פתוח" else "Open",
                    DnsAppMode.FILTERED to if (hebrew) "מסונן" else "Filtered",
                ).forEach { (value, label) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = mode == value,
                            enabled = !(strictNetFree && value == DnsAppMode.EXCLUDED),
                            onClick = {
                                if (mode != value && onModeChanged(value)) mode = value
                            },
                        )
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (strictNetFree && mode == DnsAppMode.EXCLUDED) {
                    Text(
                        if (hebrew) "מצב Strict NetFree עוקף את הגדרת ההחרגה וממשיך לסנן את האפליקציה." else
                            "Strict NetFree overrides this bypass and keeps the app filtered.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (mode == DnsAppMode.BLOCKED) {
                    Text(
                        if (hebrew) "בלי אינטרנט לאפליקציה זו." else "No internet for this app.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

private fun String.toDomainSet(): Set<String> =
    lineSequence().flatMap { it.split(',', ' ', '\t').asSequence() }
        .map(DnsFilterPolicy::normalizeDomain)
        .filter(String::isNotBlank)
        .toSet()

@Suppress("DEPRECATION")
private fun appLabel(context: Context, info: ApplicationInfo): String =
    context.packageManager.getApplicationLabel(info).toString()
