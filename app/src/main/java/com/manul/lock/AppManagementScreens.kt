package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
    val suspended: Boolean?,
    val uninstallBlocked: Boolean?,
)

private enum class AppFilter { ALL, USER, SYSTEM }

@Composable
fun AppCatalogScreen(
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
    var filter by remember { mutableStateOf(AppFilter.ALL) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val owner = remember(devicePolicyManager) {
        devicePolicyManager.isDeviceOwnerApp(context.packageName) ||
            devicePolicyManager.isProfileOwnerApp(context.packageName)
    }
    val strings = if (hebrew) CatalogStrings.hebrew else CatalogStrings.english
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
            AppFilter.ALL -> true
            AppFilter.USER -> !app.system
            AppFilter.SYSTEM -> app.system
        }
        matchesFilter && (
            app.label.contains(query, ignoreCase = true) ||
                app.packageName.contains(query, ignoreCase = true)
            )
    }
    val activeRestrictions = filteredApps.sumOf { app ->
        (if (app.suspended == true) 1 else 0) +
            (if (app.uninstallBlocked == true) 1 else 0)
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
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                    },
                                )
                            },
                        )
                    }
                }
                Text(
                    "${strings.count(filteredApps.size)} · ${strings.activeCount(activeRestrictions)}",
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        items(filteredApps, key = { it.packageName }) { app ->
            ManagedAppCard(
                app = app,
                owner = owner,
                hebrew = hebrew,
                onSuspendedChange = { suspended ->
                    scope.launch {
                        try {
                            val rejected = withContext(Dispatchers.IO) {
                                devicePolicyManager.setPackagesSuspended(
                                    adminComponent,
                                    arrayOf(app.packageName),
                                    suspended,
                                )
                            }
                            if (rejected.isNotEmpty()) {
                                status = strings.rejected(rejected.joinToString())
                            } else {
                                status = strings.updated
                            }
                            refreshApps()
                        } catch (error: Exception) {
                            status = error.localizedMessage ?: strings.actionFailed
                        }
                    }
                },
                onUninstallBlockedChange = { blocked ->
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                devicePolicyManager.setUninstallBlocked(
                                    adminComponent,
                                    app.packageName,
                                    blocked,
                                )
                            }
                            status = strings.updated
                            refreshApps()
                        } catch (error: Exception) {
                            status = error.localizedMessage ?: strings.actionFailed
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun ManagedAppCard(
    app: ManagedApp,
    owner: Boolean,
    hebrew: Boolean,
    onSuspendedChange: (Boolean) -> Unit,
    onUninstallBlockedChange: (Boolean) -> Unit,
) {
    val strings = if (hebrew) CatalogStrings.hebrew else CatalogStrings.english
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(app.label, style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            Text(app.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusBadge(if (app.system) strings.system else strings.user)
                if (app.suspended == true) StatusBadge(strings.suspended)
                if (app.uninstallBlocked == true) StatusBadge(strings.uninstallBlocked)
                if (app.suspended == false && app.uninstallBlocked == false) StatusBadge(strings.noRestrictions)
                if (app.suspended == null || app.uninstallBlocked == null) StatusBadge(strings.statusUnavailable)
            }
            HorizontalAppSwitch(
                label = strings.suspend,
                checked = app.suspended == true,
                enabled = owner && app.suspended != null && app.packageName != "com.manul.lock",
                onCheckedChange = onSuspendedChange,
            )
            HorizontalAppSwitch(
                label = strings.blockUninstall,
                checked = app.uninstallBlocked == true,
                enabled = owner && app.uninstallBlocked != null,
                onCheckedChange = onUninstallBlockedChange,
            )
        }
    }
}

@Composable
private fun HorizontalAppSwitch(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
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
)

private object CatalogStrings {
    val english = CatalogLanguage(
        back = "Back",
        title = "App catalog",
        subtitle = "Installed apps and their current management status.",
        adminActive = "Managed profile or Device Owner active",
        adminInactive = "Management controls unavailable",
        adminInfo = "Suspending and uninstall protection require an authorized Android Enterprise profile/device owner. These controls are per-app and visibly reflected below.",
        installApk = "Choose APK to install",
        installing = "Starting system installer…",
        search = "Search apps or package names",
        all = "All",
        user = "User",
        system = "System",
        suspended = "Suspended",
        uninstallBlocked = "Uninstall blocked",
        noRestrictions = "No restrictions",
        suspend = "Suspend app (focus / screen-time)",
        blockUninstall = "Block uninstall (managed profile)",
        actionFailed = "Android rejected the app management request.",
        refreshFailed = "Could not refresh the installed app catalog.",
        statusUnavailable = "Status unavailable",
        updated = "Management status updated.",
        rejected = { "Android did not suspend: $it" },
        count = { "$it apps" },
        activeCount = { "$it active app restrictions" },
    )
    val hebrew = CatalogLanguage(
        back = "חזרה",
        title = "קטלוג אפליקציות",
        subtitle = "אפליקציות מותקנות ומצב הניהול הנוכחי שלהן.",
        adminActive = "פרופיל מנוהל או בעל מכשיר פעיל",
        adminInactive = "בקרות הניהול אינן זמינות",
        adminInfo = "השהיה והגנת הסרה דורשות הרשאת Android Enterprise. ההגבלות הן לכל אפליקציה ומוצגות בבירור.",
        installApk = "בחירת APK להתקנה",
        installing = "מפעיל את מתקין המערכת…",
        search = "חיפוש אפליקציה או שם חבילה",
        all = "הכול",
        user = "משתמש",
        system = "מערכת",
        suspended = "מושהית",
        uninstallBlocked = "הסרה חסומה",
        noRestrictions = "ללא הגבלות",
        suspend = "השהיית אפליקציה (מיקוד / זמן מסך)",
        blockUninstall = "חסימת הסרה (פרופיל מנוהל)",
        actionFailed = "Android דחה את בקשת ניהול האפליקציה.",
        refreshFailed = "לא ניתן לרענן את קטלוג האפליקציות.",
        statusUnavailable = "המצב אינו זמין",
        updated = "מצב הניהול עודכן.",
        rejected = { "Android לא השהה: $it" },
        count = { "$it אפליקציות" },
        activeCount = { "$it הגבלות פעילות" },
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
