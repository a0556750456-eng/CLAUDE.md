package com.manul.lock

import android.app.Activity
import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.manul.lock.security.nfc.HttpsNfcSunVerifier
import com.manul.lock.security.nfc.NfcChallenge
import com.manul.lock.security.nfc.NfcRejection
import com.manul.lock.security.nfc.NfcSessionManager
import com.manul.lock.security.nfc.NfcSessionScope
import com.manul.lock.security.nfc.NfcSunVerifier
import com.manul.lock.security.nfc.NfcVerifyRequest
import com.manul.lock.security.nfc.NfcVerifyResult
import com.manul.lock.security.nfc.Ntag424SunReader
import com.manul.lock.security.nfc.UnconfiguredNfcSunVerifier
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * NFC unlock with NTAG 424 DNA only.
 *
 * A tap is accepted only as a dynamic SUN payload (AES-encrypted PICC data
 * + CMAC, fresh read counter every tap) verified by the server, which is
 * the only holder of the tag keys. UID-only and static-code tags are
 * rejected on-device before any network call, and until a verifier server
 * is configured (BuildConfig.NFC_SUN_VERIFY_URL) every tap fails closed —
 * there is no local fallback. A successful verification opens an in-memory
 * session of at most 5 minutes; it is never stored on disk.
 */
@Composable
internal fun NfcUnlockScreen(
    preferences: SharedPreferences,
    hebrew: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val sessions = remember { NfcSessionManager.shared }
    val activeSession by sessions.active.collectAsState()

    val verifier: NfcSunVerifier = remember {
        val https = HttpsNfcSunVerifier(BuildConfig.NFC_SUN_VERIFY_URL)
        if (https.isConfigured) https else UnconfiguredNfcSunVerifier
    }
    val serverConfigured = verifier !== UnconfiguredNfcSunVerifier
    val reader = remember(activity) { activity?.let { Ntag424SunReader(it) } }

    var listening by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var remainingMs by remember { mutableLongStateOf(0L) }

    fun stopListening() {
        reader?.stop()
        listening = false
    }

    DisposableEffect(reader) {
        onDispose { reader?.stop() }
    }

    // Live countdown; expiry is enforced by the session manager itself.
    LaunchedEffect(activeSession) {
        while (true) {
            remainingMs = sessions.remainingMs()
            if (remainingMs <= 0L) break
            delay(500L)
        }
    }

    fun rejectionText(reason: NfcRejection): String = when (reason) {
        NfcRejection.NFC_UNAVAILABLE -> if (hebrew) {
            "NFC לא זמין או כבוי במכשיר הזה. הפעילו NFC בהגדרות Android ונסו שוב."
        } else {
            "NFC is unavailable or switched off on this device. Turn NFC on in Android settings and try again."
        }
        NfcRejection.UNSUPPORTED_TAG -> if (hebrew) {
            "התג הזה אינו NTAG 424 DNA. תגים רגילים נדחים — רק תג NTAG 424 DNA עם SUN מתקבל."
        } else {
            "This tag is not an NTAG 424 DNA. Ordinary tags are rejected — only an NTAG 424 DNA with SUN is accepted."
        }
        NfcRejection.NO_NDEF -> if (hebrew) {
            "לא נמצא תוכן NDEF קריא בתג. התג נדחה."
        } else {
            "No readable NDEF content on the tag. The tag was rejected."
        }
        NfcRejection.STATIC_CONTENT -> if (hebrew) {
            "נדחה: התג מכיל קוד או קישור קבוע. קוד קבוע ו־UID אפשר להעתיק, ולכן הם לעולם לא פותחים את מנעול. נדרש NTAG 424 DNA עם SUN דינמי."
        } else {
            "Rejected: the tag holds a fixed code or link. A static code and a UID can be copied, so they never unlock Manul. An NTAG 424 DNA with dynamic SUN is required."
        }
        NfcRejection.MALFORMED_SUN -> if (hebrew) {
            "נדחה: נתוני ה־SUN בתג פגומים או אינם בפורמט NTAG 424 DNA."
        } else {
            "Rejected: the tag's SUN data is malformed or not in NTAG 424 DNA format."
        }
        NfcRejection.SERVER_NOT_CONFIGURED -> if (hebrew) {
            "שרת האימות עדיין לא מחובר, ולכן שום תג לא יכול לפתוח מושב כרגע. זה מכוון: בלי אימות שרת אין פתיחה מקומית חלופית."
        } else {
            "The verification server is not connected yet, so no tag can open a session right now. This is deliberate: without server verification there is no local fallback."
        }
        NfcRejection.SERVER_REJECTED -> if (hebrew) {
            "השרת דחה את התג. ייתכן שהתג לא רשום, בוטל, או שההצמדה כבר נוצלה."
        } else {
            "The server rejected the tag. It may be unregistered, revoked, or this tap may already have been used."
        }
        NfcRejection.SERVER_UNREACHABLE -> if (hebrew) {
            "לא ניתן להגיע לשרת האימות. בדקו חיבור לאינטרנט ונסו שוב — בלי שרת אין פתיחה."
        } else {
            "The verification server could not be reached. Check the internet connection and try again — without the server there is no unlock."
        }
        NfcRejection.INVALID_GRANT -> if (hebrew) {
            "השרת החזיר אישור לא תקין למושב, והוא נדחה."
        } else {
            "The server returned an invalid session grant, and it was refused."
        }
    }

    fun startListening() {
        val nfcReader = reader
        if (nfcReader == null || !nfcReader.isHardwarePresent || !nfcReader.isEnabled) {
            status = rejectionText(NfcRejection.NFC_UNAVAILABLE)
            return
        }
        val nonce = NfcChallenge.newNonce()
        val sessionScope = NfcSessionScope.ADMIN_SETTINGS
        status = if (hebrew) {
            "הצמידו את תג ה־NTAG 424 DNA לגב המכשיר…"
        } else {
            "Hold the NTAG 424 DNA tag against the back of the device…"
        }
        listening = true
        val started = nfcReader.start { tap ->
            // One tap = one attempt: stop before doing anything else.
            scope.launch {
                stopListening()
                when (tap) {
                    is Ntag424SunReader.TapResult.Rejected ->
                        status = rejectionText(tap.reason)
                    is Ntag424SunReader.TapResult.Sun -> {
                        status = if (hebrew) "מאמת מול השרת…" else "Verifying with the server…"
                        val result = verifier.verify(
                            NfcVerifyRequest(
                                payload = tap.payload,
                                scope = sessionScope,
                                nonce = nonce,
                                deviceId = preferences
                                    .getString(SUPABASE_REMOTE_DEVICE_ID, "")
                                    .orEmpty(),
                                appVersion = BuildConfig.VERSION_NAME,
                            ),
                        )
                        status = when (result) {
                            is NfcVerifyResult.Rejected -> rejectionText(result.reason)
                            is NfcVerifyResult.Granted -> {
                                val refusal = sessions.accept(
                                    grant = result.grant,
                                    expectedNonce = nonce,
                                    expectedScope = sessionScope,
                                )
                                if (refusal != null) {
                                    rejectionText(refusal)
                                } else if (hebrew) {
                                    "התג אומת. מושב מנהל פעיל לזמן מוגבל."
                                } else {
                                    "Tag verified. A time-limited admin session is active."
                                }
                            }
                        }
                    }
                }
            }
        }
        if (!started) {
            listening = false
            status = rejectionText(NfcRejection.NFC_UNAVAILABLE)
        }
    }

    Column(
        Modifier.fillMaxSize().padding(18.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(onClick = { stopListening(); onBack() }) {
                Text(if (hebrew) "חזרה" else "Back")
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Nfc, contentDescription = null)
                Text(
                    if (hebrew) " פתיחה ב־NFC" else " NFC unlock",
                    style = MaterialTheme.typography.titleLarge,
                )
            }
        }

        Card(Modifier.fillMaxWidth(), colors = manulCardColors()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (hebrew) "רק NTAG 424 DNA עם SUN/AES" else "NTAG 424 DNA with SUN/AES only",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    if (hebrew) {
                        "בכל הצמדה התג מייצר נתונים דינמיים מוצפנים ב־AES עם מונה חד־פעמי וחתימת CMAC. " +
                            "השרת — ורק הוא מחזיק את מפתחות התג — מפענח ובודק אותם, דוחה הצמדה חוזרת, " +
                            "ורק אז פותח מושב של עד 5 דקות. תג עם UID בלבד או קוד/קישור קבוע נדחה מיד, " +
                            "כי אפשר להעתיק אותו."
                    } else {
                        "On every tap the tag produces dynamic AES-encrypted data with a one-time " +
                            "counter and a CMAC signature. The server — the only holder of the tag " +
                            "keys — decrypts and checks it, rejects replays, and only then opens a " +
                            "session of up to 5 minutes. A UID-only or fixed-code/link tag is rejected " +
                            "immediately, because it can be copied."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    when {
                        reader == null || !reader.isHardwarePresent -> if (hebrew) {
                            "במכשיר הזה אין NFC."
                        } else {
                            "This device has no NFC."
                        }
                        !reader.isEnabled -> if (hebrew) {
                            "NFC כבוי במכשיר. יש להפעיל אותו בהגדרות Android."
                        } else {
                            "NFC is switched off on this device. Turn it on in Android settings."
                        }
                        !serverConfigured -> if (hebrew) {
                            "מצב: שרת האימות עדיין לא מחובר — הצמדה תידחה עד לחיבור השרת. אין פתיחה מקומית חלופית."
                        } else {
                            "Status: verification server not connected yet — taps will be refused until it is. There is no local fallback."
                        }
                        else -> if (hebrew) {
                            "מצב: מוכן. הצמידו תג NTAG 424 DNA רשום."
                        } else {
                            "Status: ready. Tap a registered NTAG 424 DNA tag."
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        if (activeSession != null && remainingMs > 0L) {
            Card(Modifier.fillMaxWidth(), colors = manulCardColors()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val seconds = (remainingMs + 999L) / 1000L
                    Text(
                        if (hebrew) {
                            "מושב מנהל פעיל — נותרו ${seconds / 60}:${"%02d".format(seconds % 60)} דקות"
                        } else {
                            "Admin session active — ${seconds / 60}:${"%02d".format(seconds % 60)} remaining"
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        if (hebrew) {
                            "המושב נשמר בזיכרון בלבד וייסגר אוטומטית בתום הזמן."
                        } else {
                            "The session is kept in memory only and closes automatically when time runs out."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedButton(
                        onClick = { sessions.clear(); status = null },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (hebrew) "סיום מושב עכשיו" else "End session now")
                    }
                }
            }
        }

        Button(
            onClick = { if (listening) stopListening() else startListening() },
            modifier = Modifier.fillMaxWidth(),
            enabled = reader?.isHardwarePresent == true,
        ) {
            Text(
                when {
                    listening -> if (hebrew) "ביטול המתנה לתג" else "Cancel waiting for tag"
                    else -> if (hebrew) "הצמדת תג NTAG 424 DNA" else "Tap NTAG 424 DNA tag"
                },
            )
        }

        status?.let { message ->
            Card(Modifier.fillMaxWidth(), colors = manulCardColors()) {
                Text(
                    message,
                    Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}
