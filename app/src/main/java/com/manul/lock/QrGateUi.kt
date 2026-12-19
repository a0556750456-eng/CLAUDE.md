package com.manul.lock

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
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
import com.manul.lock.security.nfc.NfcSessionScope
import com.manul.lock.security.nfc.NfcVerifyRequest
import com.manul.lock.security.nfc.NfcVerifyResult
import com.manul.lock.security.nfc.Ntag424SunReader
import com.manul.lock.security.nfc.UnconfiguredNfcSunVerifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/**
 * QR + NFC alternatives for the password gates (master/kiosk).
 *
 * QR: one-time, time-limited, HMAC-signed tokens minted on this device
 * (see QrGateTokenManager) — no password and no reusable secret in the
 * code, and a photographed code works at most once, before it expires.
 * Scanning uses the system camera / photo picker, so no camera
 * permission is needed and nothing is uploaded.
 *
 * NFC: NTAG 424 DNA dynamic SUN only, verified by the server; until the
 * verifier server is configured every tap fails closed, exactly like
 * NfcUnlockScreen. A verified tap is consumed immediately by the gate
 * that requested it — it does not leave a standing session behind.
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
 * factor held by the admin). [onCredential] must return an error string
 * to show, or null when the gate accepted the credential.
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
        status = when (val result = tokens.verifyAndConsume(payload, allowed)) {
            is QrGateTokenManager.Result.Granted -> onCredential(result.credential)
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
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicturePreview(),
    ) { bitmap ->
        if (bitmap != null) {
            scope.launch {
                val payload = withContext(Dispatchers.Default) { decodeQrBitmap(bitmap) }
                handleScanned(payload)
            }
        }
    }
    val imageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val payload = withContext(Dispatchers.IO) {
                    loadBitmap(context, uri)?.let { decodeQrBitmap(it) }
                }
                handleScanned(payload)
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { status = null; cameraLauncher.launch(null) },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Default.QrCodeScanner, contentDescription = null)
                Text(if (hebrew) " סריקת QR" else " Scan QR")
            }
            OutlinedButton(
                onClick = { status = null; imageLauncher.launch(arrayOf("image/*")) },
                modifier = Modifier.weight(1f),
            ) {
                Text(if (hebrew) "QR מתמונה" else "QR from image")
            }
        }
        NfcGateButton(
            preferences = preferences,
            hebrew = hebrew,
            nfcScope = nfcScope,
            onStatus = { status = it },
            onVerified = { status = onCredential(PasswordCredential.MASTER) },
        )
        status?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
internal fun NfcGateButton(
    preferences: SharedPreferences,
    hebrew: Boolean,
    nfcScope: NfcSessionScope,
    onStatus: (String?) -> Unit,
    onVerified: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val reader = remember(activity) { activity?.let { Ntag424SunReader(it) } }
    var listening by remember { mutableStateOf(false) }

    DisposableEffect(reader) {
        onDispose { reader?.stop() }
    }

    OutlinedButton(
        onClick = {
            if (listening) {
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
            val verifier = HttpsNfcSunVerifier(BuildConfig.NFC_SUN_VERIFY_URL)
                .takeIf { it.isConfigured } ?: UnconfiguredNfcSunVerifier
            val nonce = NfcChallenge.newNonce()
            onStatus(
                if (hebrew) {
                    "הצמידו את תג ה־NTAG 424 DNA לגב המכשיר…"
                } else {
                    "Hold the NTAG 424 DNA tag against the back of the device…"
                },
            )
            listening = true
            val started = nfcReader.start { tap ->
                scope.launch {
                    nfcReader.stop()
                    listening = false
                    when (tap) {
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
                            when (result) {
                                is NfcVerifyResult.Rejected ->
                                    onStatus(nfcRejectionText(result.reason, hebrew))
                                is NfcVerifyResult.Granted -> {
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
                                        onVerified()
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
        Icon(Icons.Default.Nfc, contentDescription = null)
        Text(
            when {
                listening -> if (hebrew) " ביטול המתנה לתג" else " Cancel waiting for tag"
                else -> if (hebrew) " פתיחה בתג NFC" else " Unlock with NFC tag"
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
                    tokens.revokeAll()
                    issued = null
                    revision++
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

private fun decodeQrBitmap(bitmap: Bitmap): String? {
    val width = bitmap.width
    val height = bitmap.height
    if (width <= 0 || height <= 0) return null
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    val source = RGBLuminanceSource(width, height, pixels)
    val binary = BinaryBitmap(HybridBinarizer(source))
    val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true,
    )
    return try {
        MultiFormatReader().decode(binary, hints).text
    } catch (error: Exception) {
        try {
            MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(source.invert())), hints).text
        } catch (ignored: Exception) {
            null
        }
    }
}

private fun loadBitmap(context: Context, uri: Uri): Bitmap? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, bounds)
    }
    var sample = 1
    while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, options)
    }
} catch (error: Exception) {
    null
}

