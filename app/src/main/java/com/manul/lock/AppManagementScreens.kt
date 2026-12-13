package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.Intent
import android.net.Uri
import android.widget.ImageView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class ManagedApp(
    val packageName: String,
    val label: String,
    val system: Boolean,
    val launcher: Boolean,
    val hidden: Boolean?,
    val suspended: Boolean?,
    val uninstallBlocked: Boolean?,
)

private enum class AppFilter { LAUNCHER, USER, SYSTEM, ALL, PROTECTED }

@Composable
fun AppCatalogScreen(
    preferences: SharedPreferences,
    devicePolicyManager: DevicePolicyManager,
    adminComponent: ComponentName,
    hebrew: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<ManagedApp>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(AppFilter.LAUNCHER) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var selectedApp by remember { mutableStateOf<ManagedApp?>(null) }
    val owner = remember(devicePolicyManager) {
        devicePolicyManager.isDeviceOwnerApp(context.packageName)
    }
    val strings = if (hebrew) CatalogStrings.hebrew else CatalogStrings.english
    val parentalProtectedPackages = remember(preferences) {
        buildSet {
            addAll(
                preferences.getStringSet(ParentalControlPreferences.MEDIA_PACKAGES, emptySet())
                    .orEmpty(),
            )
            ParentalControlPreferences.settingsActions.forEach { action ->
                addAll(
                    preferences.getStringSet(ParentalControlPreferences.SETTINGS_PREFIX + action, emptySet())
                        .orEmpty(),
                )
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            busy = true
            status = if (hebrew) "ההתקנה נשלחה לאישור Android." else "Installation submitted for Android confirmation."
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { installSelectedApk(context, uri) }
                } catch (error: Exception) {
                    status = error.localizedMessage ?: if (hebrew) "התקנת APK נכשלה." else "APK installation failed."
                } finally {
                    busy = false
                }
            }
        }
    }

    fun refreshApps() {
        scope.launch {
            try {
                apps = withContext(Dispatchers.IO) {
                    loadManagedApps(context, devicePolicyManager, adminComponent, owner)
                }
            } catch (error: Exception) {
                status = error.localizedMessage ?: strings.refreshFailed
            }
        }
    }
    LaunchedEffect(Unit) { refreshApps() }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshApps()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val filteredApps = apps.filter { app ->
        val matchesFilter = when (filter) {
            AppFilter.LAUNCHER -> app.launcher
            AppFilter.USER -> !app.system
            AppFilter.SYSTEM -> app.system
            AppFilter.ALL -> true
            AppFilter.PROTECTED ->
                app.hidden == true || app.suspended == true || app.uninstallBlocked == true ||
                    app.packageName in parentalProtectedPackages
        }
        matchesFilter && (
            app.label.contains(query, ignoreCase = true) ||
                app.packageName.contains(query, ignoreCase = true)
            )
    }
    val activeRestrictions = filteredApps.count { app ->
        app.packageName in parentalProtectedPackages ||
            app.hidden == true || app.suspended == true || app.uninstallBlocked == true
    }
    val activePolicies = filteredApps.sumOf { app ->
        (if (app.hidden == true) 1 else 0) +
            (if (app.suspended == true) 1 else 0) +
            (if (app.uninstallBlocked == true) 1 else 0)
    }
    fun setSuspended(app: ManagedApp, suspended: Boolean) {
        if (!owner) {
            status = strings.ownerRequired
            return
        }
        scope.launch {
            try {
                val rejected = withContext(Dispatchers.IO) {
                    devicePolicyManager.setPackagesSuspended(adminComponent, arrayOf(app.packageName), suspended)
                }
                status = if (rejected.isNotEmpty()) strings.rejected(rejected.joinToString()) else strings.updated
                refreshApps()
            } catch (error: Exception) {
                status = error.localizedMessage ?: strings.actionFailed
            }
        }
    }
    fun setUninstallBlocked(app: ManagedApp, blocked: Boolean) {
        if (!owner) {
            status = strings.ownerRequired
            return
        }
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    devicePolicyManager.setUninstallBlocked(adminComponent, app.packageName, blocked)
                }
                status = strings.updated
                refreshApps()
            } catch (error: Exception) {
                status = error.localizedMessage ?: strings.actionFailed
            }
        }
    }
    fun setHidden(app: ManagedApp, hidden: Boolean) {
        if (!owner) {
            status = strings.ownerRequired
            return
        }
        scope.launch {
            try {
                val changed = withContext(Dispatchers.IO) {
                    devicePolicyManager.setApplicationHidden(adminComponent, app.packageName, hidden)
                }
                status = if (changed) strings.updated else strings.actionFailed
                refreshApps()
            } catch (error: Exception) {
                status = error.localizedMessage ?: strings.actionFailed
            }
        }
    }
    LazyColumn(
        Modifier.fillMaxSize().padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextButton(onClick = onBack) { Text(strings.back) }
                    Text(strings.title, style = MaterialTheme.typography.titleLarge)
                }
                Text(strings.subtitle, style = MaterialTheme.typography.bodyMedium)
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(if (owner) strings.adminActive else strings.adminInactive, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                        Text(strings.adminInfo, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Button(
                    onClick = { picker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream")) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (busy) strings.installing else strings.installApk) }
                if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(strings.search) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppFilter.values().forEach { option ->
                        FilterChip(
                            selected = filter == option,
                            onClick = { filter = option },
                            label = {
                                Text(
                                    when (option) {
                                        AppFilter.ALL -> strings.all
                                        AppFilter.USER -> strings.user
                                        AppFilter.SYSTEM -> strings.system
                                        AppFilter.LAUNCHER -> strings.launcher
                                        AppFilter.PROTECTED -> strings.protected
                                    },
                                )
                            },
                        )
                    }
                }
                Text(
                    "${strings.count(filteredApps.size)} · ${strings.protectedCount(activeRestrictions)} · ${strings.activeCount(activePolicies)}",
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        items(filteredApps, key = { it.packageName }) { app ->
            CompactManagedAppRow(
                app,
                context,
                strings.protected,
                app.packageName in parentalProtectedPackages ||
                    app.hidden == true || app.suspended == true || app.uninstallBlocked == true,
            ) { selectedApp = app }
        }
    }
    selectedApp?.let { app ->
        AlertDialog(
            onDismissRequest = { selectedApp = null },
            title = { Text(app.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(app.packageName, style = MaterialTheme.typography.bodySmall)
                    StatusBadge(strings.deviceOwnerOnly)
                    OwnerManagedSwitch(
                        strings.hideApp,
                        app.hidden == true,
                        owner && app.hidden != null && app.packageName != context.packageName,
                        strings.deviceOwnerOnly,
                    ) { setHidden(app, it) }
                    OwnerManagedSwitch(
                        strings.suspend,
                        app.suspended == true,
                        owner && app.suspended != null && app.packageName != context.packageName,
                        strings.deviceOwnerOnly,
                    ) { setSuspended(app, it) }
                    OwnerManagedSwitch(
                        strings.blockUninstall,
                        app.uninstallBlocked == true,
                        owner && app.uninstallBlocked != null,
                        strings.deviceOwnerOnly,
                    ) { setUninstallBlocked(app, it) }
                    if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = { TextButton(onClick = { selectedApp = null }) { Text(strings.close) } },
        )
    }
}

@Composable
private fun CompactManagedAppRow(
    app: ManagedApp,
    context: Context,
    protectedLabel: String,
    protected: Boolean,
    onClick: () -> Unit,
) {
    Card(onClick = onClick, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AndroidView(
                factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_CENTER } },
                update = { image -> image.setImageDrawable(runCatching {
                    context.packageManager.getApplicationIcon(app.packageName)
                }.getOrNull()) },
                modifier = Modifier.size(38.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(app.label, maxLines = 1, style = MaterialTheme.typography.bodyLarge)
                Text(
                    app.packageName,
                    maxLines = 1,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (protected) StatusBadge(protectedLabel)
        }
    }
}

@Composable
private fun OwnerManagedSwitch(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    ownerLabel: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label)
            if (!enabled) Text(ownerLabel, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = { onCheckedChange(it) },
            enabled = enabled,
        )
        if (!enabled) TextButton(onClick = { onCheckedChange(!checked) }) { Text(ownerLabel) }
    }
}

@Composable
private fun StatusBadge(text: String) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Text(text, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall)
    }
}

private fun loadManagedApps(
    context: Context,
    dpm: DevicePolicyManager,
    adminComponent: ComponentName,
    owner: Boolean,
): List<ManagedApp> {
    val packageManager = context.packageManager
    val launcherPackages = packageManager.queryIntentActivities(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
        PackageManager.MATCH_ALL,
    ).mapTo(mutableSetOf()) { it.activityInfo.packageName }
    return packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
        .map { info ->
            val packageName = info.packageName
            val suspended = packageManager.isPackageSuspended(packageName)
            val uninstallBlocked = if (owner) {
                dpm.isUninstallBlocked(adminComponent, packageName)
            } else {
                false
            }
            ManagedApp(
                packageName = packageName,
                label = packageManager.getApplicationLabel(info).toString(),
                system = info.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                launcher = packageName in launcherPackages,
                hidden = if (owner) dpm.isApplicationHidden(adminComponent, packageName) else false,
                suspended = suspended,
                uninstallBlocked = uninstallBlocked,
            )
        }
        .sortedBy { it.label.lowercase() }
}

private data class CatalogLanguage(
    val back: String,
    val title: String,
    val subtitle: String,
    val adminActive: String,
    val adminInactive: String,
    val adminInfo: String,
    val installApk: String,
    val installing: String,
    val search: String,
    val all: String,
    val user: String,
    val system: String,
    val launcher: String,
    val protected: String,
    val hideApp: String,
    val suspended: String,
    val uninstallBlocked: String,
    val noRestrictions: String,
    val suspend: String,
    val blockUninstall: String,
    val actionFailed: String,
    val refreshFailed: String,
    val statusUnavailable: String,
    val updated: String,
    val rejected: (String) -> String,
    val count: (Int) -> String,
    val activeCount: (Int) -> String,
    val protectedCount: (Int) -> String,
    val deviceOwnerOnly: String,
    val ownerRequired: String,
    val close: String,
)

private object CatalogStrings {
    val english = CatalogLanguage(
        back = "Back",
        title = "App catalog",
        subtitle = "Installed apps and their current management status.",
        adminActive = "Device Owner active",
        adminInactive = "Management controls unavailable",
        adminInfo = "Hide, suspend, and system uninstall blocking require Manul to be Device Owner. These controls are per-app and visibly reflected below.",
        installApk = "Choose APK to install",
        installing = "Starting system installer…",
        search = "Search apps or package names",
        all = "All",
        user = "User",
        system = "System",
        launcher = "Launcher",
        protected = "Protected",
        hideApp = "Hide app",
        suspended = "Suspended",
        uninstallBlocked = "Uninstall blocked",
        noRestrictions = "No restrictions",
        suspend = "Suspend app (focus / screen-time)",
        blockUninstall = "System uninstall block",
        actionFailed = "Android rejected the app management request.",
        refreshFailed = "Could not refresh the installed app catalog.",
        statusUnavailable = "Status unavailable",
        updated = "Management status updated.",
        rejected = { "Android did not suspend: $it" },
        count = { "$it apps" },
        activeCount = { "$it active app restrictions" },
        protectedCount = { "$it protected apps" },
        deviceOwnerOnly = "Requires Device Owner",
        ownerRequired = "Set Manul as Device Owner to use this control.",
        close = "Close",
    )
    val hebrew = CatalogLanguage(
        back = "חזרה",
        title = "קטלוג אפליקציות",
        subtitle = "אפליקציות מותקנות ומצב הניהול הנוכחי שלהן.",
        adminActive = "בעל המכשיר פעיל",
        adminInactive = "בקרות הניהול אינן זמינות",
        adminInfo = "הסתרה, השהיה וחסימת הסרת מערכת דורשות שמנעול יהיה בעל המכשיר. ההגבלות מוצגות לכל אפליקציה.",
        installApk = "בחירת APK להתקנה",
        installing = "מפעיל את מתקין המערכת…",
        search = "חיפוש אפליקציה או שם חבילה",
        all = "הכל",
        user = "מותקנות",
        system = "מערכת",
        launcher = "מסך הבית",
        protected = "מוגנות",
        hideApp = "הסתרת אפליקציה",
        suspended = "מושהית",
        uninstallBlocked = "הסרה חסומה",
        noRestrictions = "ללא הגבלות",
        suspend = "השהיית אפליקציה (מיקוד / זמן מסך)",
        blockUninstall = "חסימת הסרת מערכת",
        actionFailed = "Android דחה את בקשת ניהול האפליקציה.",
        refreshFailed = "לא ניתן לרענן את קטלוג האפליקציות.",
        statusUnavailable = "המצב אינו זמין",
        updated = "מצב הניהול עודכן.",
        rejected = { "Android לא השהה: $it" },
        count = { "$it אפליקציות" },
        activeCount = { "$it הגבלות פעילות" },
        protectedCount = { "$it אפליקציות מוגנות" },
        deviceOwnerOnly = "דורש Device Owner",
        ownerRequired = "יש להגדיר את מנעול כבעל המכשיר כדי להשתמש בבקרה זו.",
        close = "סגירה",
    )
}

@Composable
fun NetFreeCertificateScreen(
    devicePolicyManager: DevicePolicyManager,
    adminComponent: ComponentName,
    hebrew: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var network by remember { mutableStateOf<NetFreeNetworkStatus?>(null) }
    var certificateInstalled by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var pendingCertificate by remember { mutableStateOf<NetFreeCertificate?>(null) }
    val isDeviceOwner = remember(devicePolicyManager) {
        devicePolicyManager.isDeviceOwnerApp(context.packageName)
    }
    val strings = if (hebrew) CertificateStrings.hebrew else CertificateStrings.english
    fun refreshStatus() {
        scope.launch {
            busy = true
            try {
                val result = withContext(Dispatchers.IO) {
                    NetFreeCertificateManager.checkNetworkStatus() to
                        NetFreeCertificateManager.isCertificateInstalled()
                }
                network = result.first
                certificateInstalled = result.second
            } catch (error: Exception) {
                status = error.localizedMessage ?: strings.checkFailed
            } finally {
                busy = false
            }
        }
    }
    val keyChainLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        status = strings.installIntentOpened
        refreshStatus()
    }
    fun downloadAndContinue(useHttp: Boolean) {
        busy = true
        status = strings.downloading
        scope.launch {
            try {
                val certificate = withContext(Dispatchers.IO) {
                    NetFreeCertificateManager.downloadCertificate(useHttp)
                }
                if (isDeviceOwner) {
                    pendingCertificate = certificate
                } else {
                    keyChainLauncher.launch(NetFreeCertificateManager.createInstallIntent(certificate))
                    status = strings.installIntentOpened
                }
            } catch (error: Exception) {
                status = error.localizedMessage ?: strings.downloadFailed
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(Unit) { refreshStatus() }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshStatus()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TextButton(onClick = onBack) { Text(strings.back) }
            Text(strings.title, style = MaterialTheme.typography.titleLarge)
        }
        Text(strings.subtitle, style = MaterialTheme.typography.bodyMedium)
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(strings.networkTitle, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                Text(
                    when (network?.connected) {
                        true -> strings.connected
                        false -> strings.notConnected
                        null -> if (network == null) strings.checking else strings.unknown
                    },
                )
                network?.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(strings.certificateTitle, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                Text(
                    when (certificateInstalled) {
                        true -> strings.installed
                        false -> strings.notInstalled
                        null -> strings.checking
                    },
                )
                Text(strings.certificateInfo, style = MaterialTheme.typography.bodySmall)
            }
        }
        Button(
            onClick = { downloadAndContinue(useHttp = false) },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (busy) strings.working else strings.downloadInstall) }
        OutlinedButton(
            onClick = { downloadAndContinue(useHttp = true) },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(strings.downloadHttp) }
        Button(onClick = ::refreshStatus, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text(strings.refresh)
        }
        if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    pendingCertificate?.let { certificate ->
        AlertDialog(
            onDismissRequest = { pendingCertificate = null },
            title = { Text(strings.confirmTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(strings.confirmBody)
                    Text(certificate.subject, style = MaterialTheme.typography.bodySmall)
                    Text("SHA-256: ${certificate.sha256}", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingCertificate = null
                        busy = true
                        scope.launch {
                            try {
                                val installed = withContext(Dispatchers.IO) {
                                    devicePolicyManager.installCaCert(adminComponent, certificate.bytes)
                                }
                                status = if (installed) strings.installed else strings.dpmRejected
                                refreshStatus()
                            } catch (error: Exception) {
                                status = error.localizedMessage ?: strings.installFailed
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) { Text(strings.confirmInstall) }
            },
            dismissButton = {
                TextButton(onClick = { pendingCertificate = null }) { Text(strings.cancel) }
            },
        )
    }
}

private data class CertificateLanguage(
    val back: String,
    val title: String,
    val subtitle: String,
    val networkTitle: String,
    val connected: String,
    val notConnected: String,
    val checking: String,
    val unknown: String,
    val certificateTitle: String,
    val installed: String,
    val notInstalled: String,
    val certificateInfo: String,
    val downloadInstall: String,
    val downloadHttp: String,
    val working: String,
    val downloading: String,
    val refresh: String,
    val installIntentOpened: String,
    val confirmTitle: String,
    val confirmBody: String,
    val confirmInstall: String,
    val cancel: String,
    val dpmRejected: String,
    val installFailed: String,
    val downloadFailed: String,
    val checkFailed: String,
)

private object CertificateStrings {
    val english = CertificateLanguage(
        back = "Back",
        title = "NetFree certificate",
        subtitle = "Check network and Android trust status. No certificate is installed until you choose the install action.",
        networkTitle = "NetFree network",
        connected = "NetFree service is reachable",
        notConnected = "NetFree service is not reachable",
        checking = "Checking…",
        unknown = "Status unavailable",
        certificateTitle = "Android CA store",
        installed = "A NetFree CA certificate is installed",
        notInstalled = "No NetFree CA certificate was detected",
        certificateInfo = "Choose HTTPS or direct HTTP explicitly. Redirects are limited to netfree.link subdomains; HTTP is not encrypted, so use it only if you trust the network and verify the certificate details.",
        downloadInstall = "Download certificate and continue",
        downloadHttp = "Download directly over HTTP",
        working = "Working…",
        downloading = "Downloading and validating the NetFree certificate…",
        refresh = "Refresh status",
        installIntentOpened = "Android's certificate installer was opened. Complete or cancel it there.",
        confirmTitle = "Install NetFree CA as Device Owner?",
        confirmBody = "This adds a trusted certificate to Android. Continue only if you intend to trust NetFree HTTPS inspection on this managed device.",
        confirmInstall = "Install certificate",
        cancel = "Cancel",
        dpmRejected = "Android did not accept the CA certificate.",
        installFailed = "Certificate installation failed.",
        downloadFailed = "Certificate download failed.",
        checkFailed = "Could not read certificate status.",
    )
    val hebrew = CertificateLanguage(
        back = "חזרה",
        title = "תעודת NetFree",
        subtitle = "בדיקת הרשת ומצב האמון ב-Android. התעודה לא תותקן ללא בחירת פעולת התקנה.",
        networkTitle = "רשת NetFree",
        connected = "שירות NetFree זמין",
        notConnected = "שירות NetFree אינו זמין",
        checking = "בודק…",
        unknown = "המצב אינו זמין",
        certificateTitle = "מאגר תעודות CA של Android",
        installed = "זוהתה תעודת NetFree מותקנת",
        notInstalled = "לא זוהתה תעודת NetFree",
        certificateInfo = "בחרו במפורש HTTPS או HTTP ישיר. הפניות מוגבלות לתת-מתחמים של netfree.link; HTTP אינו מוצפן, לכן השתמשו בו רק ברשת מהימנה ובדקו את פרטי התעודה.",
        downloadInstall = "הורדת תעודה והמשך",
        downloadHttp = "הורדה ישירה באמצעות HTTP",
        working = "פועל…",
        downloading = "מוריד ומאמת את תעודת NetFree…",
        refresh = "רענון מצב",
        installIntentOpened = "מתקין התעודות של Android נפתח. יש להשלים או לבטל בו.",
        confirmTitle = "להתקין תעודת NetFree כבעל מכשיר?",
        confirmBody = "הפעולה מוסיפה תעודה מהימנה ל-Android. המשיכו רק אם בכוונתכם לאפשר בדיקת HTTPS של NetFree במכשיר מנוהל זה.",
        confirmInstall = "התקנת תעודה",
        cancel = "ביטול",
        dpmRejected = "Android לא קיבל את תעודת ה-CA.",
        installFailed = "התקנת התעודה נכשלה.",
        downloadFailed = "הורדת התעודה נכשלה.",
        checkFailed = "לא ניתן לקרוא את מצב התעודה.",
    )
}
