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
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class DnsAppInfo(val packageName: String, val label: String, val icon: Drawable)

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
    var activeTab by remember { mutableStateOf(0) }
    var masterEnabled by remember { mutableStateOf(preferences.getBoolean(DnsFilterPolicy.PREF_MASTER, false)) }
    var strictNetFree by remember { mutableStateOf(preferences.getBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, false)) }
    var blockHotspot by remember { mutableStateOf(preferences.getBoolean(DnsFilterPolicy.PREF_BLOCK_HOTSPOT, false)) }
    var alwaysOn by remember { mutableStateOf(preferences.getBoolean(DnsFilterPolicy.PREF_ALWAYS_ON, false)) }
    var categoryStates by remember {
        mutableStateOf(DnsFilterPolicy.categories.associate {
            it.preferenceKey to preferences.getBoolean(it.preferenceKey, false)
        })
    }
    var safeSearch by remember { mutableStateOf(preferences.getBoolean("dns_filter_safe_search", false)) }
    var incognitoBlocked by remember { mutableStateOf(ChromeIncognitoPolicy.isBlocked(context, devicePolicyManager, adminComponent)) }
    var appSearchQuery by remember { mutableStateOf("") }
    var expandedCategoryIds by remember { mutableStateOf(emptySet<String>()) }
    var blacklistText by remember { mutableStateOf(preferences.getStringSet(DnsFilterPolicy.PREF_BLACKLIST, emptySet()).orEmpty().joinToString("\n")) }
    var whitelistText by remember { mutableStateOf(preferences.getStringSet(DnsFilterPolicy.PREF_WHITELIST, emptySet()).orEmpty().joinToString("\n")) }
    var keywordText by remember { mutableStateOf(preferences.getStringSet(DnsFilterPolicy.PREF_KEYWORDS, emptySet()).orEmpty().joinToString("\n")) }
    val logs by app.database.dnsTrafficLogDao().observeRecent().collectAsState(initial = emptyList())
    val installedApps by androidx.compose.runtime.produceState(initialValue = emptyList<DnsAppInfo>(), context) {
        value = withContext(Dispatchers.IO) {
            @Suppress("DEPRECATION")
            context.packageManager.getInstalledApplications(0)
                .filter { it.packageName != context.packageName && context.packageManager.getLaunchIntentForPackage(it.packageName) != null }
                .map { info ->
                    DnsAppInfo(
                        info.packageName,
                        appLabel(context, info),
                        context.packageManager.getApplicationIcon(info),
                    )
                }
                .sortedBy { it.label.lowercase() }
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
        DnsFilterListWorker.schedule(context)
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
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(onClick = onBack) { Text(if (hebrew) "חזרה" else "Back") }
            Text(if (hebrew) "VPN מקומי (Local VPN)" else "Local VPN", style = MaterialTheme.typography.headlineSmall)
            Text(
                if (hebrew) {
                    "VPN מקומי (Local VPN) מסנן שאילתות DNS בלבד; תעבורת TCP, כתובות IP ישירות ו-DNS מוצפן מחוץ למנהרה אינם נחסמים."
                } else {
                    "DNS-only filtering: raw TCP, direct-IP traffic, direct UDP DNS to other resolvers, and encrypted DNS outside this DNS tunnel are not blocked."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            DnsSwitchRow(
                if (hebrew) "הפעלת VPN מקומי (Local VPN)" else "Enable Local VPN",
                masterEnabled,
                ::toggleMaster,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = activeTab == 0, onClick = { activeTab = 0 }, label = { Text(if (hebrew) "תוכן" else "Content") })
                FilterChip(selected = activeTab == 1, onClick = { activeTab = 1 }, label = { Text(if (hebrew) "אפליקציות" else "Apps") })
            }

            if (activeTab == 0) {
                val activeDomains = remember(preferencesRevision, masterEnabled, categoryStates) {
                    if (masterEnabled) {
                        DnsFilterPolicy.categories
                            .filter { preferences.getBoolean(it.preferenceKey, false) }
                            .flatMapTo(mutableSetOf<String>()) { DnsFilterPolicy.domainsForCategory(preferences, it) } +
                            preferences.getStringSet(DnsFilterPolicy.PREF_BLACKLIST, emptySet()).orEmpty() +
                            preferences.all.entries
                                .filter { it.key.startsWith("dns_filter_app_domains_") }
                                .flatMap { (it.value as? Set<*>)?.filterIsInstance<String>().orEmpty() }
                    } else {
                        emptySet()
                    }
                }
                val domainCount = activeDomains.size
                Text(
                    if (hebrew) "תחומים פעילים: $domainCount" else "Active domains: $domainCount",
                    style = MaterialTheme.typography.titleMedium,
                )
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
                if (refreshState == "success") {
                    Text(if (hebrew) "הרענון הושלם בהצלחה." else "Refresh completed successfully.")
                } else if (refreshState == "partial" || refreshState == "failed") {
                    Text(
                        if (hebrew) "חלק מהרשימות לא עודכנו: $refreshFailures. הרשימות הקודמות נשמרו." else
                            "Some lists could not be refreshed: $refreshFailures. Previous lists were kept.",
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                val totalActiveUniqueDomains = remember(preferencesRevision, masterEnabled, categoryStates) {
                    DnsBlocklistStore.countUniqueEnabled(context, preferences, masterEnabled)
                }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(if (hebrew) "סה״כ דומיינים חסומים" else "Total blocked domains", style = MaterialTheme.typography.titleMedium)
                        Text(totalActiveUniqueDomains.toString(), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
                        Text(
                            if (hebrew) "דומיינים ייחודיים בקטגוריות הפעילות" else "Unique domains across enabled categories",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                DnsFilterPolicy.categories.forEach { category ->
                    val categoryEnabled = categoryStates[category.preferenceKey] ?: false
                    val categoryDomains = remember(preferencesRevision, category.id) {
                        DnsBlocklistStore.domains(context, category.id, DnsFilterPolicy.domainsForCategory(preferences, category))
                    }
                    val blockedCount = if (masterEnabled && categoryEnabled) categoryDomains.size else 0
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        DnsSwitchRow(if (hebrew) category.titleHe else category.titleEn, categoryEnabled) { value ->
                            categoryStates = categoryStates + (category.preferenceKey to value)
                            preferences.edit().putBoolean(category.preferenceKey, value).apply()
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                if (hebrew) "בתוקף: $blockedCount מתוך ${categoryDomains.size} דומיינים" else "Active: $blockedCount of ${categoryDomains.size} domains",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(onClick = {
                                expandedCategoryIds = if (category.id in expandedCategoryIds) expandedCategoryIds - category.id else expandedCategoryIds + category.id
                            }) {
                                Text(if (category.id in expandedCategoryIds) {
                                    if (hebrew) "הסתר אתרים" else "Hide domains"
                                } else {
                                    if (hebrew) "הצג את כל האתרים" else "Show all domains"
                                })
                            }
                        }
                        if (category.id in expandedCategoryIds) {
                            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                items(categoryDomains, key = { it }) { domain ->
                                    Text(domain, Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
                DnsSwitchRow(if (hebrew) "כפיית SafeSearch" else "Force SafeSearch", safeSearch) {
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
                    if (enabled && result.startsWith("חסימת גלישה בסתר ב-Chrome הופעלה")) incognitoBlocked = true
                    if (!enabled && result.startsWith("חסימת הגלישה בסתר שהוגדרה על ידי מנעול הוסרה")) incognitoBlocked = false
                    if (!enabled && result.startsWith("אין מדיניות גלישה בסתר")) incognitoBlocked = false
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
                if (logs.isEmpty()) {
                    Text(if (hebrew) "עדיין אין פעילות DNS." else "No DNS activity yet.")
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
                            preferences.edit().putBoolean(DnsFilterPolicy.PREF_MASTER, true).apply()
                            masterEnabled = true
                            startVpn()
                        } else {
                            restartVpnIfActive()
                        }
                    }
                }
                Text(
                    if (hebrew) "במצב זה רק netfree.link ו-api.internal.netfree.link מוחרגים מחסימה כשלא אומתה רשת NetFree." else
                        "When NetFree is not detected, only netfree.link and api.internal.netfree.link bypass strict DNS blocking.",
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
                        devicePolicyManager.setAlwaysOnVpnPackage(
                            adminComponent,
                            if (enabled) context.packageName else null,
                            false,
                        )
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
                            app = info,
                            preferences = preferences,
                            hebrew = hebrew,
                            strictNetFree = strictNetFree,
                            onModeChanged = { nextMode ->
                                if (nextMode == DnsAppMode.EXCLUDED && strictNetFree) {
                                    status = if (hebrew) "במצב Strict NetFree אי אפשר לעקוף את סינון ה־VPN." else
                                        "App bypass is disabled while Strict NetFree is active."
                                    false
                                } else
                                try {
                                    val previousMode = DnsFilterPolicy.appMode(preferences, info.packageName)
                                    if (nextMode == DnsAppMode.BLOCKED || previousMode == DnsAppMode.BLOCKED) {
                                        if (!devicePolicyManager.isDeviceOwnerApp(context.packageName)) {
                                            status = if (hebrew) "חסימה מלאה דורשת הרשאת Device Owner." else "Full app blocking requires Device Owner permission."
                                            false
                                        } else {
                                            val failures = devicePolicyManager.setPackagesSuspended(
                                                adminComponent, arrayOf(info.packageName), nextMode == DnsAppMode.BLOCKED,
                                            )
                                            if (failures.isNotEmpty()) {
                                                status = if (hebrew) "Android לא אפשר לשנות את מצב האפליקציה: ${failures.joinToString()}" else
                                                    "Android could not change app state: ${failures.joinToString()}"
                                                false
                                            } else {
                                                preferences.edit().putString(DnsFilterPolicy.appModeKey(info.packageName), nextMode.name).apply()
                                                restartVpnIfActive(reconfigure = true)
                                                status = ""
                                                true
                                            }
                                        }
                                    } else {
                                        preferences.edit().putString(DnsFilterPolicy.appModeKey(info.packageName), nextMode.name).apply()
                                        restartVpnIfActive(reconfigure = true)
                                        status = ""
                                        true
                                    }
                                } catch (error: SecurityException) {
                                    status = error.localizedMessage ?: if (hebrew) "אין הרשאה לשנות את מצב האפליקציה." else "Not authorized to change this app state."
                                    false
                                } catch (error: RuntimeException) {
                                    status = error.localizedMessage ?: if (hebrew) "שינוי מצב האפליקציה נכשל." else "Could not change app state."
                                    false
                                }
                            },
                        )
                    }
                }
            }
            if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Start)
        }
    }
}

@Composable
private fun DnsSwitchRow(title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(title, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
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
    app: DnsAppInfo,
    preferences: android.content.SharedPreferences,
    hebrew: Boolean,
    strictNetFree: Boolean,
    onModeChanged: (DnsAppMode) -> Boolean,
) {
    var mode by remember(app.packageName) { mutableStateOf(DnsFilterPolicy.appMode(preferences, app.packageName)) }
    val iconBitmap = remember(app.packageName) { app.icon.toBitmap().asImageBitmap() }
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Image(bitmap = iconBitmap, contentDescription = app.label, modifier = Modifier.size(40.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(app.label, style = MaterialTheme.typography.titleMedium)
                Text(app.packageName, style = MaterialTheme.typography.bodySmall)
                listOf(
                    DnsAppMode.BLOCKED to if (hebrew) "חסום לגמרי – האפליקציה מושבתת" else "Fully blocked – app suspended",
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
                        if (hebrew) "נדרשת הרשאת Device Owner. האפליקציה כולה לא תהיה זמינה." else
                            "Device Owner is required. The entire app will be unavailable.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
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
