package com.manul.lock

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.manul.lock.security.PasswordCredential
import com.manul.lock.security.QrGateTokenManager
import com.manul.lock.security.nfc.HttpsNfcSunVerifier
import com.manul.lock.security.nfc.NfcChallenge
import com.manul.lock.security.nfc.NfcRejection
import com.manul.lock.security.nfc.NfcSessionManager
import com.manul.lock.security.nfc.PlainNfcCardStore
import com.manul.lock.security.nfc.NfcSessionScope
import com.manul.lock.security.nfc.NfcVerifyRequest
import com.manul.lock.security.nfc.NfcVerifyResult
import com.manul.lock.security.nfc.Ntag424SunReader
import com.manul.lock.security.nfc.UnconfiguredNfcSunVerifier
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/**
 * QR + NFC alternatives for the password gates (master/kiosk).
 *
 * QR: one-time, time-limited, HMAC-signed tokens minted on this device
 * (see QrGateTokenManager) — no password and no reusable secret in the
 * code, and a photographed code works at most once, before it expires.
 * Scanning uses a live in-app QR camera activity; importing QR images
 * from the gallery is intentionally not supported. Nothing is uploaded.
 *
 * NFC: NTAG 424 DNA dynamic SUN, verified by the server; until the
 * verifier server is configured every tap fails closed, exactly like
 * the NFC section in password settings. A verified tap is consumed
 * immediately by the gate that requested it — no standing session.
 * A registered ordinary (plain UID) card is cloneable, so it is only
 * ever a kiosk-level credential: it never grants master, never opens a
 * master-only gate, and a secure tag is never downgraded to plain.
 */

/**
 * Intent-extra keys for handing a gate credential to a kiosk/password
 * gate activity (e.g. [KioskQuickDrawerActivity]).
 *
 * The values are never a static password/PIN: [EXTRA_QR_PIN] carries a
 * one-time, expiring QR gate token that must still pass
 * [QrGateTokenManager.verifyAndConsume], and [EXTRA_NFC_PIN] carries a
 * server-verified NFC grant reference that must still be consumed via
 * [NfcSessionManager]. A consumer must verify (and burn) the value
 * exactly like a typed password, then strip the extra from the intent
 * so the credential does not linger or leak through intent retention.
 * An unverified extra grants nothing.
 */
internal const val EXTRA_QR_PIN = "com.manul.lock.extra.QR_PIN"
internal const val EXTRA_NFC_PIN = "com.manul.lock.extra.NFC_PIN"

/**
 * Intent-extra key asking a gate/consent activity to force an answer
 * instead of waiting for its usual timeout. The key alone grants
 * nothing: a consumer must still verify whatever credential or
 * session the intent belongs to, exactly like the QR/NFC extras
 * above, and strip the extra so it cannot linger or be replayed
 * through intent retention.
 */
internal const val EXTRA_FORCE_ANSWER = "com.manul.lock.extra.FORCE_ANSWER"

/** Qualified access to the gate extra keys, for callers that prefer it. */
internal object PasswordGate {
    const val EXTRA_QR_PIN = "com.manul.lock.extra.QR_PIN"
    const val EXTRA_NFC_PIN = "com.manul.lock.extra.NFC_PIN"
    const val EXTRA_FORCE_ANSWER = "com.manul.lock.extra.FORCE_ANSWER"

    // Same call-screening answer key/limit as the top-level constants
    // in ManulCallScreeningConstants.kt, for qualified access.
    const val ANSWER_TEXT = "com.manul.lock.extra.ANSWER_TEXT"
    const val TIMEOUT_MS = 4_000L
}

/**
 * Buttons shown inside a password dialog: scan a QR token and/or tap an
 * NFC tag instead of typing. [allowed] is the set of credentials this
 * gate accepts; [nfcScope] is the server-grant scope for the NFC tap
 * (a verified tag always grants master rights — it is a possession
 * factor held by the admin). A registered ordinary card grants only
 * [PasswordCredential.KIOSK]. [onCredential] must return an error string
 * to show, or null when the gate accepted the credential; a QR token is
 * burned only after that acceptance.
 */
@Composable
internal fun GateAlternatives(
    preferences: SharedPreferences,
    hebrew: Boolean,
    allowed: Set<PasswordCredential>,
    nfcScope: NfcSessionScope,
    onCredential: (PasswordCredential) -> String?,
) {
    var status by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tokens = remember(preferences) { QrGateTokenManager(preferences) }

    fun handleScanned(payload: String?) {
        if (payload == null) {
            status = if (hebrew) {
                "לא נמצא קוד QR בתמונה. נסו לצלם מקרוב ובאור טוב."
            } else {
                "No QR code found in the image. Try closer, in good light."
            }
            return
        }
        status = try {
            when (val result = tokens.verify(payload, allowed)) {
            is QrGateTokenManager.Result.Granted -> {
                // Burn only after the gate accepted. A refusal (wrong
                // gate state, other error) must not waste the one-time
                // code; an accepted credential whose burn then fails is
                // reported, never silently treated as a clean QR unlock.
                val refusal = onCredential(result.credential)
                when {
                    refusal != null -> refusal
                    tokens.consume(result) -> null
                    else -> if (hebrew) {
                        "הקוד אומת אך לא ניתן היה לצרוך אותו; הוא לא יעבוד שוב."
                    } else {
                        "The code verified but could not be consumed; it will not work again."
                    }
                }
            }
            is QrGateTokenManager.Result.WrongScope -> if (hebrew) {
                if (result.credential == PasswordCredential.KIOSK) {
                    "זה קוד QR של קיוסק, והשער הזה דורש מנהל. הקוד לא נוצל."
                } else {
                    "זה קוד QR של מנהל, והשער הזה לא מקבל אותו. הקוד לא נוצל."
                }
            } else {
                "This QR token is for the other gate. It was not consumed."
            }
            is QrGateTokenManager.Result.Rejected -> when (result.reason) {
                QrGateTokenManager.Reason.EXPIRED -> if (hebrew) {
                    "קוד ה־QR פג תוקף. הנפיקו קוד חדש בהגדרות הסיסמה."
                } else {
                    "This QR token has expired. Issue a new one in password settings."
                }
                QrGateTokenManager.Reason.UNKNOWN_OR_USED -> if (hebrew) {
                    "קוד ה־QR כבר נוצל או לא הונפק במכשיר הזה. כל קוד עובד פעם אחת בלבד."
                } else {
                    "This QR token was already used, or was not issued on this device. Each code works once."
                }
                QrGateTokenManager.Reason.LOCKED_OUT -> {
                    val seconds = (tokens.lockRemainingMillis() + 999L) / 1000L
                    if (hebrew) {
                        "יותר מדי ניסיונות QR. נסו שוב בעוד $seconds שניות."
                    } else {
                        "Too many QR attempts. Try again in $seconds seconds."
                    }
                }
                else -> if (hebrew) {
                    "קוד ה־QR אינו תקין למנעול."
                } else {
                    "This QR code is not a valid Manul gate token."
                }
            }
            }
        } catch (error: Exception) {
            // Keystore/store failures fail closed with a message, not a crash.
            if (hebrew) {
                "בדיקת קוד ה־QR נכשלה במכשיר. נסו סיסמה."
            } else {
                "QR verification failed on this device. Use the password."
            }
        }
    }

    val activity = context.findActivity()
    val cameraLauncher = rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val scan = com.google.zxing.integration.android.IntentIntegrator.parseActivityResult(
            com.google.zxing.integration.android.IntentIntegrator.REQUEST_CODE,
            result.resultCode,
            result.data,
        )
        if (scan != null) {
            if (scan.contents != null) handleScanned(scan.contents)
            else status = if (hebrew) "הסריקה בוטלה." else "Scan cancelled."
        }
    }


    fun launchScanner() {
        val host = activity
        if (host == null) {
            status = if (hebrew) "לא ניתן לפתוח את המצלמה במסך הזה." else "Camera is unavailable on this screen."
            return
        }
        try {
            val intent = com.google.zxing.integration.android.IntentIntegrator(host)
                .setDesiredBarcodeFormats(com.google.zxing.integration.android.IntentIntegrator.QR_CODE)
                .setPrompt(if (hebrew) "כוונו את המצלמה אל קוד ה־QR" else "Point the camera at the QR code")
                .setBeepEnabled(false)
                .setOrientationLocked(false)
                .createScanIntent()
            cameraLauncher.launch(intent)
        } catch (error: Exception) {
            status = if (hebrew) "לא ניתן לפתוח את סורק המצלמה." else "Could not open the camera scanner."
        }
    }
    // CAMERA is a runtime permission: launching ZXing without it fails
    // silently on a fresh install. Ask first, scan on grant.
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) launchScanner()
        else status = if (hebrew) {
            "בלי הרשאת מצלמה אי אפשר לסרוק QR."
        } else {
            "Camera permission is required to scan QR."
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = {
                    status = null
                    if (ContextCompat.checkSelfPermission(
                            context, android.Manifest.permission.CAMERA,
                        ) == PackageManager.PERMISSION_GRANTED
                    ) {
                        launchScanner()
                    } else {
                        cameraPermissionLauncher.launch(android.Manifest.permission.CAMERA)
                    }
                },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(if (hebrew) " QR" else " QR")
            }
            Box(Modifier.weight(1f)) {
                NfcGateButton(
                    preferences = preferences,
                    hebrew = hebrew,
                    nfcScope = nfcScope,
                    allowed = allowed,
                    onStatus = { status = it },
                    onVerified = { credential -> status = onCredential(credential) },
                )
            }
        }
        status?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
internal fun NfcGateButton(
    preferences: SharedPreferences,
    hebrew: Boolean,
    nfcScope: NfcSessionScope,
    allowed: Set<PasswordCredential>,
    onStatus: (String?) -> Unit,
    onVerified: (PasswordCredential) -> Unit,
) {
    val context = LocalContext.current
    val activity = context.findActivity()
    val scope = rememberCoroutineScope()
    val reader = remember(activity) { activity?.let { Ntag424SunReader(it) } }
    var listening by remember { mutableStateOf(false) }
    // Generation guard: cancelling (or leaving the screen) invalidates
    // every in-flight tap/verification, so a late server grant can never
    // unlock a gate the user already cancelled. Each start is a new
    // generation; callbacks from older ones are dropped.
    var generation by remember { mutableLongStateOf(0L) }

    DisposableEffect(reader) {
        onDispose {
            generation++
            reader?.stop()
        }
    }

    OutlinedButton(
        onClick = {
            if (listening) {
                generation++
                reader?.stop()
                listening = false
                onStatus(null)
                return@OutlinedButton
            }
            val nfcReader = reader
            if (nfcReader == null || !nfcReader.isHardwarePresent || !nfcReader.isEnabled) {
                onStatus(nfcRejectionText(NfcRejection.NFC_UNAVAILABLE, hebrew))
                return@OutlinedButton
            }
            val verifier = HttpsNfcSunVerifier(BuildConfig.NFC_SUN_VERIFY_URL) { SupabaseRemoteRepository(preferences).freshAccessTokenOrNull() }
                .takeIf { it.isConfigured } ?: UnconfiguredNfcSunVerifier
            val nonce = NfcChallenge.newNonce()
            onStatus(
                if (hebrew) {
                    "הצמידו תג מאובטח או כרטיס רשום לגב המכשיר…"
                } else {
                    "Hold a secure tag or a registered card against the back of the device…"
                },
            )
            listening = true
            val myGeneration = ++generation
            val started = nfcReader.start { tap ->
                scope.launch {
                    if (myGeneration != generation) return@launch
                    nfcReader.stop()
                    listening = false
                    when (tap) {
                        is Ntag424SunReader.TapResult.PlainCard -> {
                            // Ordinary card (Rav-Kav/payment): cloneable,
                            // so kiosk-level only — never master, and
                            // never a master-only gate. Accepted only if
                            // the owner registered it after the warning
                            // AND this gate accepts kiosk credentials.
                            if (PasswordCredential.KIOSK !in allowed) {
                                onStatus(
                                    if (hebrew) {
                                        "כרטיס רגיל לא פותח שער מנהל. השתמשו בתג מאובטח או בסיסמת מנהל."
                                    } else {
                                        "An ordinary card cannot open a master gate. Use a secure tag or the master password."
                                    },
                                )
                            } else if (PlainNfcCardStore(preferences).isRegistered(tap.uid)) {
                                onVerified(PasswordCredential.KIOSK)
                            } else {
                                onStatus(
                                    if (hebrew) {
                                        "הכרטיס הזה לא רשום במנעול. רישום כרטיס רגיל נעשה בהגדרות הסיסמאות, באישור מנהל."
                                    } else {
                                        "This card is not registered in Manul. Register an ordinary card in password settings, with master approval."
                                    },
                                )
                            }
                        }
                        is Ntag424SunReader.TapResult.Rejected ->
                            onStatus(nfcRejectionText(tap.reason, hebrew))
                        is Ntag424SunReader.TapResult.Sun -> {
                            onStatus(if (hebrew) "מאמת מול השרת…" else "Verifying with the server…")
                            val result = verifier.verify(
                                NfcVerifyRequest(
                                    payload = tap.payload,
                                    scope = nfcScope,
                                    nonce = nonce,
                                    deviceId = preferences
                                        .getString(SUPABASE_REMOTE_DEVICE_ID, "")
                                        .orEmpty(),
                                    appVersion = BuildConfig.VERSION_NAME,
                                ),
                            )
                            // Cancelled/disposed while verifying: the
                            // late grant must not unlock anything.
                            if (myGeneration != generation) return@launch
                            when (result) {
                                is NfcVerifyResult.Rejected ->
                                    onStatus(nfcRejectionText(result.reason, hebrew))
                                is NfcVerifyResult.Granted -> {
                                    if (PasswordCredential.MASTER !in allowed) {
                                        // Secure tag = master-level; a gate
                                        // that does not accept master must
                                        // not silently downgrade it.
                                        onStatus(
                                            if (hebrew) {
                                                "תג מאובטח מעניק הרשאת מנהל, והשער הזה לא מקבל אותה."
                                            } else {
                                                "A secure tag grants master rights, which this gate does not accept."
                                            },
                                        )
                                        return@launch
                                    }
                                    val sessions = NfcSessionManager.shared
                                    val refusal = sessions.accept(
                                        grant = result.grant,
                                        expectedNonce = nonce,
                                        expectedScope = nfcScope,
                                    )
                                    // Single-use: the gate consumes the grant
                                    // immediately; no standing session remains.
                                    if (refusal != null || !sessions.consume(nfcScope)) {
                                        onStatus(
                                            nfcRejectionText(
                                                refusal ?: NfcRejection.INVALID_GRANT,
                                                hebrew,
                                            ),
                                        )
                                    } else {
                                        onVerified(PasswordCredential.MASTER)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (!started) {
                listening = false
                onStatus(nfcRejectionText(NfcRejection.NFC_UNAVAILABLE, hebrew))
            }
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Icon(Icons.Default.Nfc, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(
            when {
                listening -> if (hebrew) " ביטול NFC" else " Cancel NFC"
                else -> " NFC"
            },
        )
    }
}

/**
 * Issuing UI, shown only inside the already-unlocked password settings:
 * mint a one-time QR for master or kiosk, see it, revoke outstanding
 * tokens. The QR itself is never stored — only its nonce hash is kept,
 * so closing this screen does not leave a copy of a usable code behind.
 */
@Composable
internal fun QrGateIssueSection(
    preferences: SharedPreferences,
    hebrew: Boolean,
    hasMaster: Boolean,
    hasKiosk: Boolean,
) {
    val tokens = remember(preferences) { QrGateTokenManager(preferences) }
    var credential by remember { mutableStateOf(PasswordCredential.MASTER) }
    var ttlMinutes by remember { mutableIntStateOf(15) }
    var issued by remember { mutableStateOf<QrGateTokenManager.Issued?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var failure by remember { mutableStateOf<String?>(null) }
    val activeCount = remember(revision) { tokens.activeCount() }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (hebrew) "פתיחה בקוד QR חד־פעמי" else "One-time QR unlock",
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            if (hebrew) {
                "הקוד חתום במכשיר הזה, עובד פעם אחת בלבד ופג תוקף בזמן שבחרתם. " +
                    "אין בו סיסמה. מי שמצלם אותו יכול להשתמש בו פעם אחת לפני התפוגה — " +
                    "הציגו אותו רק למי שאמור לפתוח."
            } else {
                "The code is signed on this device, works exactly once, and expires " +
                    "when you choose. It contains no password. Anyone who photographs " +
                    "it can use it once before expiry — show it only to whoever should unlock."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(
                selected = credential == PasswordCredential.MASTER,
                enabled = hasMaster,
                onClick = { credential = PasswordCredential.MASTER },
            )
            Text(if (hebrew) "מנהל" else "Master")
            RadioButton(
                selected = credential == PasswordCredential.KIOSK,
                enabled = hasKiosk,
                onClick = { credential = PasswordCredential.KIOSK },
            )
            Text(if (hebrew) "קיוסק" else "Kiosk")
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            listOf(5, 15, 60).forEach { minutes ->
                RadioButton(
                    selected = ttlMinutes == minutes,
                    onClick = { ttlMinutes = minutes },
                )
                Text(if (hebrew) "$minutes דק׳" else "$minutes min")
            }
        }
        OutlinedButton(
            onClick = {
                failure = try {
                    issued = tokens.issue(credential, ttlMinutes)
                    revision++
                    null
                } catch (error: Exception) {
                    if (hebrew) "הנפקת הקוד נכשלה." else "Could not issue the code."
                }
            },
            enabled = (credential == PasswordCredential.MASTER && hasMaster) ||
                (credential == PasswordCredential.KIOSK && hasKiosk),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Default.QrCodeScanner, contentDescription = null)
            Text(if (hebrew) " הנפקת קוד QR" else " Issue QR code")
        }
        issued?.let { token ->
            val bitmap = remember(token.payload) { encodeQrBitmap(token.payload, 640) }
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = if (hebrew) "קוד QR חד־פעמי" else "One-time QR code",
                    modifier = Modifier.size(240.dp).align(Alignment.CenterHorizontally),
                )
            }
            val expiry = DateFormat.getTimeInstance(DateFormat.SHORT)
                .format(Date(token.expiresAtEpochMs))
            Text(
                if (hebrew) {
                    "קוד ${if (token.credential == PasswordCredential.MASTER) "מנהל" else "קיוסק"} " +
                        "חד־פעמי, בתוקף עד $expiry."
                } else {
                    "One-time ${if (token.credential == PasswordCredential.MASTER) "master" else "kiosk"} " +
                        "code, valid until $expiry."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedButton(
                onClick = { issued = null },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (hebrew) "הסתרת הקוד" else "Hide code")
            }
        }
        if (activeCount > 0) {
            Text(
                if (hebrew) {
                    "קודים פעילים שטרם נוצלו: $activeCount"
                } else {
                    "Outstanding unused codes: $activeCount"
                },
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(
                onClick = {
                    failure = try {
                        tokens.revokeAll()
                        issued = null
                        revision++
                        null
                    } catch (error: Exception) {
                        if (hebrew) {
                            "ביטול הקודים נכשל; ייתכן שהם עדיין פעילים."
                        } else {
                            "Could not revoke the codes; they may still be active."
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (hebrew) "ביטול כל קודי ה־QR הפעילים" else "Revoke all outstanding QR codes")
            }
        }
        failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

private fun encodeQrBitmap(payload: String, sizePx: Int): Bitmap? = try {
    val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, sizePx, sizePx)
    val pixels = IntArray(sizePx * sizePx)
    for (y in 0 until sizePx) {
        for (x in 0 until sizePx) {
            pixels[y * sizePx + x] = if (matrix[x, y]) {
                android.graphics.Color.BLACK
            } else {
                android.graphics.Color.WHITE
            }
        }
    }
    Bitmap.createBitmap(pixels, sizePx, sizePx, Bitmap.Config.ARGB_8888)
} catch (error: Exception) {
    null
}


internal fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}
