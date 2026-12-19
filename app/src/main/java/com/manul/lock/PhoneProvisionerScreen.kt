package com.manul.lock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Provision another phone without a computer.
 *
 * Simple path (default): both phones on the same Wi-Fi/hotspot, the target
 * opens Wireless debugging -> "Pair device with pairing code", and the only
 * thing typed here is the 6-digit code. The pairing and connection endpoints
 * (IP + ports) are discovered automatically over mDNS; this phone's own
 * endpoints are filtered out in [WirelessAdbGuide.startTargetDiscovery].
 * Manual IP/ports and the legacy 5555 path live under "Advanced" only.
 */
@Composable
fun PhoneProvisionerScreen(hebrew: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val adb = remember(context) { ManulAdbConnectionManager.get(context) }
    val text = if (hebrew) ProvisionerText.hebrew else ProvisionerText.english

    var pairingCode by remember { mutableStateOf("") }
    var foundHost by remember { mutableStateOf<String?>(null) }
    var connected by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmOwner by remember { mutableStateOf(false) }
    var output by remember { mutableStateOf("") }
    var advanced by remember { mutableStateOf(false) }
    var manualLegacy by remember { mutableStateOf(false) }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("5555") }
    var pairingPort by remember { mutableStateOf("") }
    var command by remember { mutableStateOf("") }

    // Start looking for the other phone as soon as the screen opens, so by
    // the time the pairing dialog is open on the target we already see it.
    LaunchedEffect(connected) {
        if (!connected) WirelessAdbGuide.startTargetDiscovery(context)
        while (!connected) {
            val (pairing, connect) = WirelessAdbGuide.discoveredEndpoints(context)
            foundHost = pairing?.first ?: connect?.first
            delay(500)
        }
    }
    DisposableEffect(adb) {
        onDispose {
            WirelessAdbGuide.stopDiscovery(context)
            try {
                adb.disconnectTarget()
            } catch (error: IOException) {
                (context.applicationContext as ManulApplication).recordLog(
                    "ERROR",
                    "ניתוק ADB ממכשיר היעד נכשל: ${error.localizedMessage ?: error.javaClass.simpleName}",
                )
            }
        }
    }

    fun perform(action: suspend () -> String) {
        if (busy) return
        busy = true
        output = text.working
        scope.launch {
            try {
                output = withContext(Dispatchers.IO) { action() }
                connected = adb.isConnected()
            } catch (error: Exception) {
                output = error.localizedMessage ?: text.operationFailed
                connected = adb.isConnected()
            } finally {
                busy = false
            }
        }
    }

    suspend fun waitForEndpoint(pairing: Boolean, timeoutMs: Long): Pair<String, Int>? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val endpoints = WirelessAdbGuide.discoveredEndpoints(context)
            val endpoint = if (pairing) endpoints.first else endpoints.second
            if (endpoint != null) return endpoint
            delay(250)
        }
        return null
    }

    Column(
        Modifier.fillMaxSize().padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TextButton(onClick = onBack, enabled = !busy) { Text(text.back) }
            Text(text.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!connected) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    ),
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(text.step1, fontWeight = FontWeight.SemiBold)
                        Text(text.step2, fontWeight = FontWeight.SemiBold)
                        Text(text.step3, fontWeight = FontWeight.SemiBold)
                        Text(
                            foundHost?.let { text.foundDevice(it) } ?: text.searching,
                            color = if (foundHost != null) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                OutlinedTextField(
                    value = pairingCode,
                    onValueChange = { pairingCode = it.filter(Char::isDigit).take(6) },
                    label = { Text(text.pairingCode) },
                    singleLine = true,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = {
                        perform {
                            output = text.searching
                            val pairing = waitForEndpoint(pairing = true, timeoutMs = 20_000)
                                ?: throw IllegalStateException(text.notFound)
                            output = text.pairingNow
                            if (!adb.pairWithTarget(pairing.first, pairing.second, pairingCode)) {
                                throw IllegalStateException(text.pairingFailed)
                            }
                            output = text.connectingNow
                            val connect = waitForEndpoint(pairing = false, timeoutMs = 20_000)
                                ?: throw IllegalStateException(text.connectionFailed)
                            if (!adb.connectToTarget(connect.first, connect.second)) {
                                throw IllegalStateException(text.connectionFailed)
                            }
                            text.connected
                        }
                    },
                    enabled = !busy && pairingCode.length == 6,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(text.pairConnect) }
                Text(text.requirements, style = MaterialTheme.typography.bodySmall)
            } else {
                Text(
                    text.connected,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
                Button(
                    onClick = { confirmOwner = true },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(text.setOwner) }
                Text(text.ownerWarning, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(
                    onClick = {
                        perform {
                            adb.disconnectTarget()
                            text.disconnected
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(text.disconnect) }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(text.advanced, fontWeight = FontWeight.SemiBold)
                Switch(checked = advanced, onCheckedChange = { advanced = it }, enabled = !busy)
            }
            if (advanced && !connected) {
                Text(text.manualHelp, style = MaterialTheme.typography.bodySmall)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text.legacyMode)
                    Switch(
                        checked = manualLegacy,
                        onCheckedChange = {
                            manualLegacy = it
                            if (it) port = "5555"
                        },
                        enabled = !busy,
                    )
                }
                OutlinedTextField(
                    value = host,
                    onValueChange = { raw ->
                        // Accept a pasted "192.168.1.5:37123" and split it for the user.
                        val trimmed = raw.trim()
                        val separator = trimmed.lastIndexOf(':')
                        val pastedPort = if (separator > 0) {
                            trimmed.substring(separator + 1).takeIf {
                                it.isNotEmpty() && it.all(Char::isDigit)
                            }
                        } else {
                            null
                        }
                        if (pastedPort != null) {
                            host = trimmed.substring(0, separator)
                            if (manualLegacy) port = pastedPort else pairingPort = pastedPort
                        } else {
                            host = trimmed
                        }
                    },
                    label = { Text(text.ipAddress) },
                    singleLine = true,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!manualLegacy) {
                    OutlinedTextField(
                        value = pairingPort,
                        onValueChange = { pairingPort = it.filter(Char::isDigit).take(5) },
                        label = { Text(text.pairingPort) },
                        singleLine = true,
                        enabled = !busy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter(Char::isDigit).take(5) },
                    label = { Text(text.connectionPort) },
                    singleLine = true,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    onClick = {
                        val targetPort = port.toIntOrNull()
                        val pairPort = pairingPort.toIntOrNull()
                        perform {
                            require(targetPort != null && targetPort in 1..65535) { text.invalidPort }
                            if (!manualLegacy) {
                                require(pairPort != null && pairPort in 1..65535) { text.invalidPort }
                                require(pairingCode.length == 6) { text.pairingFailed }
                                if (!adb.pairWithTarget(host, pairPort, pairingCode)) {
                                    throw IllegalStateException(text.pairingFailed)
                                }
                            }
                            if (!adb.connectToTarget(host, targetPort)) {
                                throw IllegalStateException(text.connectionFailed)
                            }
                            text.connected
                        }
                    },
                    enabled = !busy && host.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(text.connect) }
            }
            if (advanced && connected) {
                OutlinedTextField(
                    value = command,
                    onValueChange = { command = it },
                    label = { Text(text.diagnosticCommand) },
                    placeholder = { Text("getprop ro.build.version.release") },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(text.diagnosticHelp, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(
                    onClick = { perform { adb.runTargetCommand(command.trim()) } },
                    enabled = !busy && command.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(text.runDiagnostic) }
            }
            if (output.isNotBlank()) Text(output, style = MaterialTheme.typography.bodySmall)
        }
    }

    if (confirmOwner) {
        AlertDialog(
            onDismissRequest = { confirmOwner = false },
            title = { Text(text.confirmTitle) },
            text = { Text(text.confirmBody) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmOwner = false
                        perform { adb.setTargetDeviceOwner() }
                    },
                    enabled = !busy,
                ) { Text(text.confirm) }
            },
            dismissButton = {
                TextButton(onClick = { confirmOwner = false }) { Text(text.cancel) }
            },
        )
    }
}

private data class ProvisionerLanguage(
    val back: String,
    val title: String,
    val step1: String,
    val step2: String,
    val step3: String,
    val searching: String,
    val foundDevice: (String) -> String,
    val notFound: String,
    val pairingNow: String,
    val connectingNow: String,
    val requirements: String,
    val advanced: String,
    val manualHelp: String,
    val legacyMode: String,
    val ipAddress: String,
    val connectionPort: String,
    val pairingPort: String,
    val pairingCode: String,
    val connect: String,
    val pairConnect: String,
    val connected: String,
    val disconnected: String,
    val setOwner: String,
    val ownerWarning: String,
    val diagnosticCommand: String,
    val diagnosticHelp: String,
    val runDiagnostic: String,
    val disconnect: String,
    val working: String,
    val operationFailed: String,
    val invalidPort: String,
    val pairingFailed: String,
    val connectionFailed: String,
    val confirmTitle: String,
    val confirmBody: String,
    val confirm: String,
    val cancel: String,
)

private object ProvisionerText {
    val english = ProvisionerLanguage(
        back = "Back",
        title = "Provision another device",
        step1 = "1. Connect both phones to the same Wi-Fi (or this phone's hotspot).",
        step2 = "2. On the other phone: Developer options → Wireless debugging → Pair device with pairing code.",
        step3 = "3. Type the 6-digit code shown there. The address is found automatically.",
        searching = "Searching for the other phone…",
        foundDevice = { "Found the other phone ($it). Enter its code." },
        notFound = "The other phone was not found. Check both phones are on the same Wi-Fi and the pairing dialog is open there, or use Advanced below.",
        pairingNow = "Pairing…",
        connectingNow = "Paired. Connecting…",
        requirements = "Manul must be installed on the other phone, and it must approve the connection there. Android does not allow connecting without approval on that phone.",
        advanced = "Advanced (manual address)",
        manualHelp = "Only if automatic search fails: type the other phone's IP (you can paste IP:port). Legacy mode is for a phone already exposing ADB on port 5555.",
        legacyMode = "Legacy port 5555 (Android 9+)",
        ipAddress = "Other phone's IP address",
        connectionPort = "Connection port",
        pairingPort = "Pairing port",
        pairingCode = "6-digit pairing code",
        connect = "Connect manually",
        pairConnect = "Pair and connect",
        connected = "Connected to the other phone.",
        disconnected = "Disconnected.",
        setOwner = "Set Manul as Device Owner",
        ownerWarning = "Use only on a device you own or administer. The target must be set up for Device Owner provisioning, have no accounts, and have Manul installed. Removing Device Owner may require a factory reset.",
        diagnosticCommand = "Read-only diagnostic command",
        diagnosticHelp = "Allowed: getprop [property], pm list packages [-3], cmd package list packages [-3], or dumpsys device_policy. Mutating shell commands are disabled.",
        runDiagnostic = "Run diagnostic",
        disconnect = "Disconnect",
        working = "Working…",
        operationFailed = "ADB operation failed.",
        invalidPort = "Enter a valid port from 1 to 65535.",
        pairingFailed = "Pairing failed. Check the code and that the pairing dialog is still open on the other phone.",
        connectionFailed = "Could not connect. Check both phones are on the same Wi-Fi and Wireless debugging is on.",
        confirmTitle = "Set Device Owner on target?",
        confirmBody = "This sends dpm set-device-owner to the connected phone. Continue only if you own or administer it, removed all accounts, confirmed its setup state, and want Manul to become its Device Owner.",
        confirm = "Set Device Owner",
        cancel = "Cancel",
    )
    val hebrew = ProvisionerLanguage(
        back = "חזרה",
        title = "הפעלת מכשיר אחר (ללא מחשב)",
        step1 = "1. חברו את שני הטלפונים לאותו Wi-Fi (או לנקודת הגישה של הטלפון הזה).",
        step2 = "2. בטלפון השני: אפשרויות למפתחים ← ניפוי אלחוטי ← צימוד מכשיר באמצעות קוד.",
        step3 = "3. הקלידו כאן את הקוד בן 6 הספרות. הכתובת נמצאת אוטומטית.",
        searching = "מחפש את הטלפון השני…",
        foundDevice = { "נמצא הטלפון השני ($it). הזינו את הקוד שלו." },
        notFound = "הטלפון השני לא נמצא. בדקו ששני הטלפונים באותו Wi-Fi וחלון הצימוד פתוח שם, או השתמשו במתקדם למטה.",
        pairingNow = "מבצע צימוד…",
        connectingNow = "הצימוד הצליח. מתחבר…",
        requirements = "מנעול חייבת להיות מותקנת בטלפון השני, והוא צריך לאשר את החיבור שם. אנדרואיד לא מאפשר חיבור בלי אישור בטלפון השני.",
        advanced = "מתקדם (כתובת ידנית)",
        manualHelp = "רק אם החיפוש האוטומטי נכשל: הקלידו את כתובת ה-IP של הטלפון השני (אפשר להדביק IP:יציאה). מצב ישן הוא לטלפון שכבר חושף ADB ביציאה 5555.",
        legacyMode = "יציאה ישנה 5555 (אנדרואיד 9 ומעלה)",
        ipAddress = "כתובת IP של הטלפון השני",
        connectionPort = "יציאת חיבור",
        pairingPort = "יציאת צימוד",
        pairingCode = "קוד צימוד בן 6 ספרות",
        connect = "חיבור ידני",
        pairConnect = "צימוד וחיבור",
        connected = "מחובר לטלפון השני.",
        disconnected = "נותק.",
        setOwner = "הגדרת מנעול כבעל המכשיר",
        ownerWarning = "השתמשו רק במכשיר שבבעלותכם או בניהולכם. נדרשים מכשיר יעד שמוכן להגדרת בעל מכשיר, ללא חשבונות, ומנעול מותקן. להסרת בעל מכשיר ייתכן שיידרש איפוס להגדרות היצרן.",
        diagnosticCommand = "פקודת אבחון לקריאה בלבד",
        diagnosticHelp = "מותר: getprop [מאפיין], pm list packages [-3], cmd package list packages [-3] או dumpsys device_policy. פקודות שמשנות את המכשיר חסומות.",
        runDiagnostic = "הפעלת אבחון",
        disconnect = "ניתוק",
        working = "פועל…",
        operationFailed = "פעולת ADB נכשלה.",
        invalidPort = "יש להזין יציאה תקינה בין 1 ל-65535.",
        pairingFailed = "הצימוד נכשל. בדקו את הקוד וחלון הצימוד עדיין פתוח בטלפון השני.",
        connectionFailed = "החיבור נכשל. בדקו ששני הטלפונים באותו Wi-Fi וניפוי אלחוטי פעיל.",
        confirmTitle = "להגדיר בעל מכשיר ביעד?",
        confirmBody = "הפקודה dpm set-device-owner תישלח למכשיר המחובר. המשיכו רק אם המכשיר בבעלותכם או בניהולכם, כל החשבונות הוסרו, מצב ההגדרה נבדק ואתם מאשרים להפוך את מנעול לבעל המכשיר.",
        confirm = "הגדרת בעל מכשיר",
        cancel = "ביטול",
    )
}
