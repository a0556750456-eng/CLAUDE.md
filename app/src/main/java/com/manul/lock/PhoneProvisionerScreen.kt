package com.manul.lock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

private enum class ProvisionerMode { LEGACY_TCP, WIRELESS_PAIRING, USB_OTG }

@Composable
fun PhoneProvisionerScreen(hebrew: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val adb = remember(context) { ManulAdbConnectionManager.get(context) }
    var mode by remember { mutableStateOf(ProvisionerMode.LEGACY_TCP) }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("5555") }
    var pairingPort by remember { mutableStateOf("") }
    var pairingCode by remember { mutableStateOf("") }
    var command by remember { mutableStateOf("") }
    var connected by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmOwner by remember { mutableStateOf(false) }
    var output by remember { mutableStateOf("") }
    val text = if (hebrew) ProvisionerText.hebrew else ProvisionerText.english

    DisposableEffect(adb) {
        onDispose {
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

    Column(
        Modifier.fillMaxSize().padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TextButton(onClick = onBack, enabled = !busy) { Text(text.back) }
            Text(text.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
        Text(text.requirements, style = MaterialTheme.typography.bodyMedium)

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ProvisionerMode.entries.forEach { option ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = mode == option,
                            onClick = {
                                mode = option
                                if (option == ProvisionerMode.LEGACY_TCP) port = "5555"
                            },
                            enabled = option != ProvisionerMode.USB_OTG && !busy,
                        )
                        Text(
                            when (option) {
                                ProvisionerMode.LEGACY_TCP -> text.legacyMode
                                ProvisionerMode.WIRELESS_PAIRING -> text.pairingMode
                                ProvisionerMode.USB_OTG -> text.usbMode
                            },
                        )
                    }
                }
                Text(text.usbUnavailable, style = MaterialTheme.typography.bodySmall)
            }
        }

        if (mode != ProvisionerMode.USB_OTG) {
            OutlinedTextField(
                value = host,
                onValueChange = { host = it.trim() },
                label = { Text(text.ipAddress) },
                singleLine = true,
                enabled = !busy && !connected,
                modifier = Modifier.fillMaxWidth(),
            )
            if (mode == ProvisionerMode.LEGACY_TCP) {
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter(Char::isDigit).take(5) },
                    label = { Text(text.connectionPort) },
                    singleLine = true,
                    enabled = !busy && !connected,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(text.legacyInstructions, style = MaterialTheme.typography.bodySmall)
            } else {
                OutlinedTextField(
                    value = pairingPort,
                    onValueChange = { pairingPort = it.filter(Char::isDigit).take(5) },
                    label = { Text(text.pairingPort) },
                    singleLine = true,
                    enabled = !busy && !connected,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = pairingCode,
                    onValueChange = { pairingCode = it.filter(Char::isDigit).take(6) },
                    label = { Text(text.pairingCode) },
                    singleLine = true,
                    enabled = !busy && !connected,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter(Char::isDigit).take(5) },
                    label = { Text(text.connectionPort) },
                    singleLine = true,
                    enabled = !busy && !connected,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(text.pairingInstructions, style = MaterialTheme.typography.bodySmall)
            }

            if (!connected) {
                Button(
                    onClick = {
                        val targetPort = port.toIntOrNull()
                        val pairPort = pairingPort.toIntOrNull()
                        if (mode == ProvisionerMode.LEGACY_TCP) {
                            perform {
                                require(targetPort != null) { text.invalidPort }
                                if (!adb.connectToTarget(host, targetPort)) {
                                    throw IllegalStateException(text.connectionFailed)
                                }
                                text.connected
                            }
                        } else {
                            perform {
                                require(pairPort != null && targetPort != null) { text.invalidPort }
                                if (!adb.pairWithTarget(host, pairPort, pairingCode)) {
                                    throw IllegalStateException(text.pairingFailed)
                                }
                                if (!adb.connectToTarget(host, targetPort)) {
                                    throw IllegalStateException(text.connectionFailed)
                                }
                                text.connected
                            }
                        }
                    },
                    enabled = !busy && host.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (mode == ProvisionerMode.LEGACY_TCP) text.connect else text.pairConnect) }
            } else {
                Text(text.connected, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                Button(
                    onClick = { confirmOwner = true },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(text.setOwner) }
                Text(text.ownerWarning, style = MaterialTheme.typography.bodySmall)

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
                    onClick = {
                        perform { adb.runTargetCommand(command.trim()) }
                    },
                    enabled = !busy && command.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(text.runDiagnostic) }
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
                        perform {
                            adb.setTargetDeviceOwner()
                        }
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
    val requirements: String,
    val legacyMode: String,
    val pairingMode: String,
    val usbMode: String,
    val usbUnavailable: String,
    val ipAddress: String,
    val connectionPort: String,
    val pairingPort: String,
    val pairingCode: String,
    val legacyInstructions: String,
    val pairingInstructions: String,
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
        requirements = "The target must have Manul installed. Enable USB debugging or Wireless debugging on that target and approve the RSA authorization prompt there. Android does not allow an ADB connection without target-side authorization.",
        legacyMode = "Legacy Wi-Fi / Hotspot (Android 9+)",
        pairingMode = "Wireless debugging pairing (Android 11+)",
        usbMode = "Direct USB-OTG",
        usbUnavailable = "USB-OTG ADB transport is not supported by the embedded ADB library in this build. A cable alone cannot enable debugging or approve the target's authorization prompt.",
        ipAddress = "Target IP address",
        connectionPort = "ADB connection port (usually 5555)",
        pairingPort = "Pairing port from Wireless debugging",
        pairingCode = "6-digit pairing code",
        legacyInstructions = "On the target, turn on Developer options and USB/Wireless debugging, connect both phones to the same Wi-Fi or hotspot, and allow this ADB key on the target. For legacy TCP, the target must already expose ADB on port 5555.",
        pairingInstructions = "On the target, open Developer options → Wireless debugging → Pair device with pairing code. Enter its IP and pairing port here, then enter the separate connection port shown on the Wireless debugging screen.",
        connect = "Connect",
        pairConnect = "Pair and connect",
        connected = "ADB connected and authorized.",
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
        pairingFailed = "ADB pairing failed.",
        connectionFailed = "Could not connect. Check the target IP, port, debugging state and authorization prompt.",
        confirmTitle = "Set Device Owner on target?",
        confirmBody = "This sends dpm set-device-owner to the connected phone. Continue only if you own or administer it, removed all accounts, confirmed its setup state, and want Manul to become its Device Owner.",
        confirm = "Set Device Owner",
        cancel = "Cancel",
    )
    val hebrew = ProvisionerLanguage(
        back = "חזרה",
        title = "הפעלת מכשיר אחר (ללא מחשב)",
        requirements = "יש להתקין את מנעול במכשיר היעד. הפעילו בו ניפוי USB או ניפוי אלחוטי ואשרו במכשיר היעד את בקשת ההרשאה של ADB. Android אינו מאפשר חיבור ADB ללא אישור במכשיר היעד.",
        legacyMode = "Wi-Fi / נקודת גישה (Android 9 ומעלה)",
        pairingMode = "צימוד ניפוי אלחוטי (Android 11 ומעלה)",
        usbMode = "כבל USB-OTG ישיר",
        usbUnavailable = "חיבור ADB דרך USB-OTG אינו נתמך בספריית ADB המשובצת בגרסה זו. כבל לבדו אינו מפעיל ניפוי או מאשר את בקשת ההרשאה במכשיר היעד.",
        ipAddress = "כתובת IP של מכשיר היעד",
        connectionPort = "יציאת ADB (בדרך כלל 5555)",
        pairingPort = "יציאת הצימוד שמוצגת בניפוי אלחוטי",
        pairingCode = "קוד צימוד בן 6 ספרות",
        legacyInstructions = "במכשיר היעד הפעילו אפשרויות למפתחים וניפוי USB/אלחוטי, חברו את שני המכשירים לאותה רשת Wi-Fi או נקודת גישה ואשרו בו את מפתח ADB. בחיבור TCP יש להפעיל מראש יציאת ADB 5555 במכשיר היעד.",
        pairingInstructions = "במכשיר היעד פתחו אפשרויות למפתחים ← ניפוי אלחוטי ← צימוד מכשיר באמצעות קוד. הזינו כאן כתובת IP ויציאת צימוד, וכן את יציאת החיבור הנפרדת שמופיעה במסך ניפוי אלחוטי.",
        connect = "חיבור",
        pairConnect = "צימוד וחיבור",
        connected = "חיבור ADB אושר.",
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
        pairingFailed = "צימוד ADB נכשל.",
        connectionFailed = "החיבור נכשל. בדקו כתובת IP, יציאה, מצב ניפוי ואישור במכשיר היעד.",
        confirmTitle = "להגדיר בעל מכשיר ביעד?",
        confirmBody = "הפקודה dpm set-device-owner תישלח למכשיר המחובר. המשיכו רק אם המכשיר בבעלותכם או בניהולכם, כל החשבונות הוסרו, מצב ההגדרה נבדק ואתם מאשרים להפוך את מנעול לבעל המכשיר.",
        confirm = "הגדרת בעל מכשיר",
        cancel = "ביטול",
    )
}
