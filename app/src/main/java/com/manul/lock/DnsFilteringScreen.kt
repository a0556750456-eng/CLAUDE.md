package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import android.net.VpnService
import android.os.UserManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.collectAsState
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
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class DnsAppInfo(val packageName: String, val label: String)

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
    var fullTraffic by remember { mutableStateOf(preferences.getBoolean(DnsFilterPolicy.PREF_FULL_TRAFFIC, false)) }
    var strictNetFree by remember { mutableStateOf(preferences.getBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, false)) }
    var blockHotspot by remember { mutableStateOf(preferences.getBoolean(DnsFilterPolicy.PREF_BLOCK_HOTSPOT, false)) }
    var alwaysOn by remember { mutableStateOf(preferences.getBoolean(DnsFilterPolicy.PREF_ALWAYS_ON, false)) }
    var categoryStates by remember {
        mutableStateOf(DnsFilterPolicy.categories.associate {
            it.preferenceKey to preferences.getBoolean(it.preferenceKey, false)
        })
    }
    var safeSearch by remember { mutableStateOf(preferences.getBoolean("dns_filter_safe_search", false)) }
    var incognitoBlocked by remember { mutableStateOf(false) }
    LaunchedEffect(context, devicePolicyManager, adminComponent) {
        incognitoBlocked = withContext(Dispatchers.IO) {
            ChromeIncognitoPolicy.isBlocked(context, devicePolicyManager, adminComponent)
        }
    }
    var appSearchQuery by rememberSaveable { mutableStateOf("") }
    var blacklistText by rememberSaveable { mutableStateOf(preferences.getStringSet(DnsFilterPolicy.PREF_BLACKLIST, emptySet()).orEmpty().joinToString("\n")) }
    var whitelistText by rememberSaveable { mutableStateOf(preferences.getStringSet(DnsFilterPolicy.PREF_WHITELIST, emptySet()).orEmpty().joinToString("\n")) }
    var keywordText by rememberSaveable { mutableStateOf(preferences.getStringSet(DnsFilterPolicy.PREF_KEYWORDS, emptySet()).orEmpty().joinToString("\n")) }
    val logs by app.database.dnsTrafficLogDao().observeRecent().collectAsState(initial = emptyList())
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
        .filter { masterEnabled && categoryStates[it.preferenceKey] == true }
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
                    context.packageManager.getInstalledApplications(0)
                        .filter { info ->
                            info.packageName != context.packageName &&
                                context.packageManager.getLaunchIntentForPackage(info.packageName) != null
                        }
                        .map { info -> DnsAppInfo(info.packageName, appLabel(context, info)) }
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
    DisposableEffect(preferences) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            preferencesRevision += 1
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    fun startVpn(reconfigure: Boolean = false) {
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ManulVpnService::class.java).setAction(
                    if (reconfigure) ManulVpnService.ACTION_RECONFIGURE else ManulVpnService.ACTION_START,
                ),
            )
        } catch (error: SecurityException) {
            status = error.localizedMessage ?: if (hebrew) "הפעלת VPN מקומי נכשלה." else "Could not start Local VPN."
            app.recordLog("ERROR", "הפעלת VPN מקומי נדחתה: ${error.message}")
        } catch (error: IllegalStateException) {
            status = error.localizedMessage ?: if (hebrew) "הפעלת VPN מקומי נכשלה." else "Could not start Local VPN."
            app.recordLog("ERROR", "הפעלת VPN מקומי נכשלה: ${error.message}")
        }
    }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            var startAfterPermission = true
            when (pendingVpnAction) {
                "strict" -> {
                    preferences.edit()
                        .putBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, true)
                        .putBoolean(DnsFilterPolicy.PREF_MASTER, true)
                        .apply()
                    strictNetFree = true
                    masterEnabled = true
                }
                "always" -> {
                    try {
                        check(devicePolicyManager.isDeviceOwnerApp(context.packageName)) {
                            if (hebrew) "נדרשת הרשאת Device Owner." else "Device Owner permission is required."
                        }
                        if (!preferences.contains("always_on_vpn_restore_package")) {
                            val original = devicePolicyManager.getAlwaysOnVpnPackage(adminComponent)
                            preferences.edit().putString("always_on_vpn_restore_package", original ?: "").commit()
                        }
                        devicePolicyManager.setAlwaysOnVpnPackage(adminComponent, context.packageName, false)
                        preferences.edit().putBoolean(DnsFilterPolicy.PREF_ALWAYS_ON, true).apply()
                        alwaysOn = true
                    } catch (error: SecurityException) {
                        status = error.localizedMessage ?: if (hebrew) "עדכון Always-on VPN נכשל." else "Could not update Always-on VPN."
                        app.recordLog("ERROR", "עדכון Always-on VPN נדחה: ${error.message}")
                        startAfterPermission = false
                    } catch (error: IllegalStateException) {
                        status = error.localizedMessage ?: if (hebrew) "עדכון Always-on VPN נכשל." else "Could not update Always-on VPN."
                        app.recordLog("ERROR", "עדכון Always-on VPN נכשל: ${error.message}")
                        startAfterPermission = false
                    }
                }
                "hotspot" -> {
                    startAfterPermission = false
                    scope.launch {
                        try {
                            check(devicePolicyManager.isDeviceOwnerApp(context.packageName)) {
                                if (hebrew) "נדרשת הרשאת Device Owner." else "Device Owner permission is required."
                            }
                            val netFree = withContext(Dispatchers.IO) {
                                NetFreeCertificateManager.checkNetworkStatus().connected == true
                            }
                            SettingPolicyEnforcementManager.setHotspotRestriction(context, enabled = true, netFree = netFree)
                            preferences.edit().putBoolean(DnsFilterPolicy.PREF_BLOCK_HOTSPOT, true).apply()
                            blockHotspot = true
                            status = ""
                            startVpn()
                        } catch (error: SecurityException) {
                            status = error.localizedMessage ?: if (hebrew) "עדכון הגבלת נקודה חמה נכשל." else "Could not update hotspot restriction."
                            app.recordLog("ERROR", "עדכון הגבלת נקודה חמה נדחה: ${error.message}")
                        } catch (error: IllegalStateException) {
                            status = error.localizedMessage ?: if (hebrew) "עדכון הגבלת נקודה חמה נכשל." else "Could not update hotspot restriction."
                            app.recordLog("ERROR", "עדכון הגבלת נקודה חמה נכשל: ${error.message}")
                        }
                    }
                }
                else -> {
                    preferences.edit().putBoolean(DnsFilterPolicy.PREF_MASTER, true).apply()
                    masterEnabled = true
                }
            }
            if (startAfterPermission) startVpn()
        } else {
            if (pendingVpnAction == "strict") {
                status = if (hebrew) "נדרשת הרשאת VPN להפעלת מצב Strict." else "VPN permission is required for strict mode."
            } else if (pendingVpnAction == "always") {
                status = if (hebrew) "נדרשת הרשאת VPN להפעלת Always-on." else "VPN permission is required for Always-on."
            } else if (pendingVpnAction == "hotspot") {
                status = if (hebrew) "נדרשת הרשאת VPN לניטור שינויי רשת." else "VPN permission is required to monitor network changes."
            } else {
                status = if (hebrew) "נדרשת הרשאת VPN להפעלת VPN מקומי." else "VPN permission is required to enable Local VPN."
            }
        }
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            DnsFilterListWorker.schedule(context)
        }
        val vpnNeeded = masterEnabled || strictNetFree || alwaysOn || blockHotspot
        if (vpnNeeded && VpnService.prepare(context) == null) startVpn()
    }

    fun toggleMaster(enabled: Boolean) {
        if (enabled) {
            val permissionIntent = VpnService.prepare(context)
            if (permissionIntent != null) {
                pendingVpnAction = "master"
                vpnPermissionLauncher.launch(permissionIntent)
            } else {
                preferences.edit().putBoolean(DnsFilterPolicy.PREF_MASTER, true).apply()
                masterEnabled = true
                startVpn()
            }
        } else {
            preferences.edit().putBoolean(DnsFilterPolicy.PREF_MASTER, false).apply()
            masterEnabled = false
            if (strictNetFree || alwaysOn || blockHotspot) {
                status = if (hebrew) "הסינון עדיין פעיל בגלל Strict / Always-on / חסימת נקודה חמה." else
                    "Filtering is still active because of Strict / Always-on / hotspot guard."
            }
            if (!strictNetFree && !alwaysOn && !blockHotspot) {
                context.startService(Intent(context, ManulVpnService::class.java).setAction(ManulVpnService.ACTION_STOP))
            }
        }
    }

    fun restartVpnIfActive(reconfigure: Boolean = false) {
        if (masterEnabled || strictNetFree || alwaysOn || blockHotspot) {
            startVpn(reconfigure)
        } else {
            context.startService(Intent(context, ManulVpnService::class.java).setAction(ManulVpnService.ACTION_STOP))
        }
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
            Text(if (hebrew) "VPN מקומי (Local VPN)" else "Local VPN", style = MaterialTheme.typography.headlineSmall)
            Text(
                if (hebrew) {
                    if (fullTraffic && strictNetFree) {
                        "מנוע מלא Strict + Strict NetFree פעילים: כל האפליקציות עוברות דרך החסימה וכל חיבור נבדק לפי אפליקציה ודומיין. רק במצב Strict נחסמים QUIC, DNS מוצפן (DoH) ופורט 853. תוכן מוצפן עצמו אינו נפתח; החסימה לפי דומיין החיבור."
                    } else if (fullTraffic) {
                        "מנוע מלא Strict פעיל (opt-in): רק דפדפנים, אפליקציות סיכון מוכרות ואפליקציות שסימנתם כחסומות/עם כללי דומיין עוברות דרך החסימה המלאה; שאר האפליקציות עוקפות את המנהרה לגמרי, כולל DNS. רק במצב Strict נחסמים QUIC, DNS מוצפן (DoH) ופורט 853 לאפליקציות שבמיקוד. תוכן מוצפן עצמו אינו נפתח; החסימה לפי דומיין החיבור."
                    } else {
                        "ברירת מחדל — split-tunnel: רק שאילתות DNS מנותבות דרך ה-VPN המקומי ומסוננות; כל שאר התעבורה עוקפת את המנהרה ואינה נחסמת, כולל QUIC ו-DNS מוצפן. הפעילו מנוע מלא Strict כדי לבדוק כל חיבור של דפדפנים ואפליקציות סיכון."
                    }
                } else {
                    if (fullTraffic && strictNetFree) {
                        "Strict full-traffic + Strict NetFree on: every app passes through filtering and every connection is checked by app and domain. QUIC, encrypted DNS (DoH) and port 853 are blocked only in strict mode. Encrypted content itself is not opened; blocking is by connection domain."
                    } else if (fullTraffic) {
                        "Strict full-traffic engine on (opt-in): only browsers, known risk apps and apps you marked blocked or gave domain rules pass through full filtering; all other apps bypass the tunnel entirely, DNS included. QUIC, encrypted DNS (DoH) and port 853 are blocked only in strict mode, for the focused apps. Encrypted content itself is not opened; blocking is by connection domain."
                    } else {
                        "Default split-tunnel: only DNS queries are routed through the local VPN and filtered; all other traffic bypasses the tunnel and is not blocked, including QUIC and encrypted DNS. Enable the strict full-traffic engine to check every connection of browsers and risk apps."
                    }
                },
                style = MaterialTheme.typography.bodySmall,
            )
            DnsSwitchRow(
                if (hebrew) "הפעלת VPN מקומי (Local VPN)" else "Enable Local VPN",
                masterEnabled,
                onCheckedChange = ::toggleMaster,
            )
            DnsSwitchRow(
                if (hebrew) "מנוע מלא Strict (opt-in) — דפדפנים ואפליקציות סיכון בלבד" else "Strict full-traffic engine (opt-in) — browsers and risk apps only",
                fullTraffic,
            ) { enabled ->
                fullTraffic = enabled
                preferences.edit().putBoolean(DnsFilterPolicy.PREF_FULL_TRAFFIC, enabled).apply()
                if (enabled && !masterEnabled) {
                    toggleMaster(true)
                } else if (masterEnabled || strictNetFree || alwaysOn || blockHotspot) {
                    // Routes/app focus change (split DNS <-> strict
                    // 0.0.0.0/0 for focused apps), so the tunnel must be
                    // re-established, not just re-read preferences.
                    startVpn(reconfigure = true)
                }
                status = if (enabled) {
                    if (hebrew) "מנוע מלא Strict הופעל לדפדפנים ואפליקציות סיכון. רק במצב זה נחסמים QUIC, DoH ופורט 853; שאר האפליקציות עוקפות את המנהרה."
                    else "Strict full-traffic engine enabled for browsers and risk apps. QUIC, DoH and port 853 are blocked only in this mode; other apps bypass the tunnel."
                } else {
                    if (hebrew) "מנוע מלא Strict כובה; חזרה ל-split-tunnel — סינון DNS בלבד לכל האפליקציות."
                    else "Strict full-traffic engine off; back to split-tunnel DNS-only filtering for all apps."
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = activeTab == 0, onClick = { activeTab = 0 }, label = { Text(if (hebrew) "תוכן" else "Content") })
                FilterChip(selected = activeTab == 1, onClick = { activeTab = 1 }, label = { Text(if (hebrew) "אפליקציות" else "Apps") })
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
                        preferences.edit()
                            .putString(DnsFilterPolicy.PREF_LIST_REFRESH_STATE, "running")
                            .putString(DnsFilterPolicy.PREF_LIST_REFRESH_FAILED, "")
                            .apply()
                        val request = OneTimeWorkRequestBuilder<DnsFilterListWorker>()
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
                    if (hebrew) {
                        "עדכון אוטומטי מתוזמן בכל לילה בסביבות 03:00, כשיש חיבור לאינטרנט."
                    } else {
                        "Automatic refresh is scheduled nightly around 03:00 when internet is available."
                    },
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

                Card(Modifier.fillMaxWidth()) {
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
                    Card(Modifier.fillMaxWidth()) {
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
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            DnsSwitchRow(
                                if (hebrew) category.titleHe else category.titleEn,
                                categoryEnabled,
                                enabled = masterEnabled || strictNetFree,
                            ) { enabled ->
                                categoryStates = categoryStates + (category.preferenceKey to enabled)
                                preferences.edit().putBoolean(category.preferenceKey, enabled).apply()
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
                DnsSwitchRow(if (hebrew) "כפיית SafeSearch" else "Force SafeSearch", safeSearch, enabled = masterEnabled || strictNetFree) {
                    safeSearch = it
                    preferences.edit().putBoolean("dns_filter_safe_search", it).apply()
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
                    if (hebrew) "ההגדרה נאכפת ב-Chrome בלבד ודורשת Device Owner. בדפדפנים אחרים לא מובטחת חסימה." else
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
                    preferences.edit().putStringSet(DnsFilterPolicy.PREF_BLACKLIST, it.toDomainSet()).apply()
                    status = if (hebrew) "הרשימה השחורה נשמרה." else "Blacklist saved."
                }
                DomainSetEditor(
                    if (hebrew) "רשימה לבנה אישית" else "Personal whitelist",
                    whitelistText,
                    { whitelistText = it },
                    if (hebrew) "דומיין אחד בכל שורה" else "One domain per line",
                    if (hebrew) "שמירת רשימה לבנה" else "Save whitelist",
                ) {
                    preferences.edit().putStringSet(DnsFilterPolicy.PREF_WHITELIST, it.toDomainSet()).apply()
                    status = if (hebrew) "הרשימה הלבנה נשמרה." else "Whitelist saved."
                }
                DomainSetEditor(
                    if (hebrew) "חסימת מילות מפתח בדומיין" else "Block domain keywords",
                    keywordText,
                    { keywordText = it },
                    if (hebrew) "מילה אחת בכל שורה" else "One keyword per line",
                    if (hebrew) "שמירת מילות מפתח" else "Save keywords",
                ) {
                    preferences.edit().putStringSet(DnsFilterPolicy.PREF_KEYWORDS, it.toDomainSet()).apply()
                    status = if (hebrew) "מילות המפתח נשמרו." else "Keywords saved."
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
                    if (hebrew) "מוצגות חסימות ושגיאות בלבד; תעבורה מותרת אינה נרשמת."
                    else "Blocks and errors only; allowed traffic is not logged.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (logs.isEmpty()) {
                    Text(if (hebrew) "עדיין אין חסימות או שגיאות." else "No blocks or errors yet.")
                }
                logs.forEach { entry ->
                    Card(Modifier.fillMaxWidth()) {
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
            } else {
                DnsSwitchRow(
                    if (hebrew) "מצב Strict: NetFree בלבד" else "Strict NetFree-only mode",
                    strictNetFree,
                ) { enabled ->
                    val permissionIntent = if (enabled) VpnService.prepare(context) else null
                    if (permissionIntent != null) {
                        pendingVpnAction = "strict"
                        vpnPermissionLauncher.launch(permissionIntent)
                    } else {
                        preferences.edit().putBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, enabled).apply()
                        strictNetFree = enabled
                        if (enabled) {
                            if (!masterEnabled) {
                                preferences.edit().putBoolean("dns_strict_owns_master", true).apply()
                            }
                            preferences.edit().putBoolean(DnsFilterPolicy.PREF_MASTER, true).apply()
                            masterEnabled = true
                            startVpn()
                        } else {
                            if (preferences.getBoolean("dns_strict_owns_master", false)) {
                                preferences.edit().putBoolean(DnsFilterPolicy.PREF_MASTER, false)
                                    .remove("dns_strict_owns_master").apply()
                                masterEnabled = false
                            }
                            restartVpnIfActive()
                        }
                    }
                }
                Text(
                    if (hebrew) "במצב זה רק netfree.link ו-api.internal.netfree.link מוחרגים מחסימה כשלא אומתה רשת NetFree. עם מנוע מלא Strict כל האפליקציות נכנסות למנהרה (בלי מיקוד דפדפנים/סיכון בלבד), ו-QUIC/DoH/853 נחסמים." else
                        "When NetFree is not detected, only netfree.link and api.internal.netfree.link bypass strict DNS blocking. With the strict full-traffic engine every app enters the tunnel (no browsers/risk-only focus), and QUIC/DoH/853 are blocked.",
                    style = MaterialTheme.typography.bodySmall,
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
                    if (enabled && !devicePolicyManager.isDeviceOwnerApp(context.packageName)) {
                        status = if (hebrew) "נדרשת הרשאת Device Owner." else "Device Owner permission is required."
                        return@DnsSwitchRow
                    }
                    val permissionIntent = if (enabled) VpnService.prepare(context) else null
                    if (permissionIntent != null) {
                        pendingVpnAction = "hotspot"
                        vpnPermissionLauncher.launch(permissionIntent)
                        return@DnsSwitchRow
                    }
                    scope.launch {
                        try {
                            if (!devicePolicyManager.isDeviceOwnerApp(context.packageName)) {
                                error(if (hebrew) "נדרשת הרשאת Device Owner." else "Device Owner permission is required.")
                            }
                            val netFree = withContext(Dispatchers.IO) {
                                NetFreeCertificateManager.checkNetworkStatus().connected == true
                            }
                            SettingPolicyEnforcementManager.setHotspotRestriction(context, enabled = enabled, netFree = netFree)
                            preferences.edit().putBoolean(DnsFilterPolicy.PREF_BLOCK_HOTSPOT, enabled).apply()
                            blockHotspot = enabled
                            status = ""
                            restartVpnIfActive()
                        } catch (error: SecurityException) {
                            status = error.localizedMessage ?: if (hebrew) "עדכון הגבלת הנקודה החמה נכשל." else "Could not update hotspot restriction."
                            app.recordLog("ERROR", "עדכון הגבלת נקודה חמה נדחה: ${error.message}")
                        } catch (error: IllegalStateException) {
                            status = error.localizedMessage ?: if (hebrew) "עדכון הגבלת הנקודה החמה נכשל." else "Could not update hotspot restriction."
                            app.recordLog("ERROR", "עדכון הגבלת נקודה חמה נכשל: ${error.message}")
                        }
                    }
                }
                DnsSwitchRow(
                    if (hebrew) "VPN פעיל תמיד (Always-on)" else "Always-on VPN",
                    alwaysOn,
                ) { enabled ->
                    val permissionIntent = if (enabled) VpnService.prepare(context) else null
                    if (permissionIntent != null) {
                        pendingVpnAction = "always"
                        vpnPermissionLauncher.launch(permissionIntent)
                        return@DnsSwitchRow
                    }
                    try {
                        if (!devicePolicyManager.isDeviceOwnerApp(context.packageName)) {
                            error(if (hebrew) "נדרשת הרשאת Device Owner." else "Device Owner permission is required.")
                        }
                        if (enabled && !preferences.contains("always_on_vpn_restore_package")) {
                            val original = devicePolicyManager.getAlwaysOnVpnPackage(adminComponent)
                            preferences.edit().putString("always_on_vpn_restore_package", original ?: "").commit()
                        }
                        val restorePackage = preferences.getString("always_on_vpn_restore_package", "")?.takeIf { it.isNotBlank() }
                        devicePolicyManager.setAlwaysOnVpnPackage(
                            adminComponent,
                            if (enabled) context.packageName else restorePackage,
                            false,
                        )
                        if (!enabled) preferences.edit().remove("always_on_vpn_restore_package").apply()
                        preferences.edit().putBoolean(DnsFilterPolicy.PREF_ALWAYS_ON, enabled).apply()
                        alwaysOn = enabled
                        status = ""
                        restartVpnIfActive()
                    } catch (error: SecurityException) {
                        status = error.localizedMessage ?: if (hebrew) "עדכון Always-on VPN נכשל." else "Could not update Always-on VPN."
                        app.recordLog("ERROR", "עדכון Always-on VPN נדחה: ${error.message}")
                    } catch (error: IllegalStateException) {
                        status = error.localizedMessage ?: if (hebrew) "עדכון Always-on VPN נכשל." else "Could not update Always-on VPN."
                        app.recordLog("ERROR", "עדכון Always-on VPN נכשל: ${error.message}")
                    }
                }
                Text(if (hebrew) "אפליקציות" else "Applications", style = MaterialTheme.typography.titleLarge)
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
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp),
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
                                if (nextMode == DnsAppMode.BLOCKED && !fullTraffic) {
                                    // Internet-only blocking needs the app
                                    // in the strict tunnel (blocked apps are
                                    // always part of the focus), not DNS only.
                                    fullTraffic = true
                                    preferences.edit()
                                        .putBoolean(DnsFilterPolicy.PREF_FULL_TRAFFIC, true)
                                        .putString(DnsFilterPolicy.appModeKey(info.packageName), nextMode.name)
                                        .apply()
                                    if (!masterEnabled) toggleMaster(true) else restartVpnIfActive(reconfigure = true)
                                    status = if (hebrew) "הופעל מנוע מלא Strict כדי לחסום את האינטרנט של האפליקציה; אפליקציות חסומות תמיד במיקוד."
                                    else "Strict full-traffic engine enabled to block this app's internet; blocked apps are always in focus."
                                    true
                                } else if (nextMode == DnsAppMode.EXCLUDED && strictNetFree) {
                                    status = if (hebrew) "במצב Strict NetFree אי אפשר לעקוף את סינון ה־VPN." else
                                        "App bypass is disabled while Strict NetFree is active."
                                    false
                                } else {
                                    preferences.edit().putString(DnsFilterPolicy.appModeKey(info.packageName), nextMode.name).apply()
                                    restartVpnIfActive(reconfigure = true)
                                    status = ""
                                    true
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
    val icon by androidx.compose.runtime.produceState<Drawable?>(
        initialValue = null,
        app.packageName,
    ) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.packageManager.getApplicationIcon(app.packageName) }.getOrNull()
        }
    }
    val iconBitmap = remember(icon) { icon?.toBitmap()?.asImageBitmap() }
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (iconBitmap != null) {
                Image(bitmap = iconBitmap, contentDescription = app.label, modifier = Modifier.size(40.dp))
            } else {
                Text(app.label.take(1).uppercase(), modifier = Modifier.size(40.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(app.label, style = MaterialTheme.typography.titleMedium)
                Text(app.packageName, style = MaterialTheme.typography.bodySmall)
                listOf(
                    DnsAppMode.BLOCKED to if (hebrew) "חסום — בלי אינטרנט" else "Blocked — no internet",
                    DnsAppMode.EXCLUDED to if (hebrew) "פתוח – ללא סינון VPN" else "Open – bypass VPN filtering",
                    DnsAppMode.FILTERED to if (hebrew) "מסונן דרך VPN" else "Filtered through VPN",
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
                        if (hebrew) "כל חיבורי האפליקציה נחסמים במנוע מלא Strict (אפליקציות חסומות תמיד במיקוד); האפליקציה עצמה ממשיכה לעבוד בלי אינטרנט." else
                            "All of this app's connections are blocked by the strict full-traffic engine (blocked apps are always in focus); the app itself keeps working offline.",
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
