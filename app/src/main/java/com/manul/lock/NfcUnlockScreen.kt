package com.manul.lock

import android.app.Activity
import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.manul.lock.security.nfc.PlainNfcCardStore
import com.manul.lock.security.nfc.NfcSunVerifier
import com.manul.lock.security.nfc.NfcVerifyRequest
import com.manul.lock.security.nfc.NfcVerifyResult
import com.manul.lock.security.nfc.Ntag424SunReader
import com.manul.lock.security.nfc.UnconfiguredNfcSunVerifier
import com.manul.lock.security.PasswordManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * NFC password section, shown inside the password settings (next to the
 * QR issue section) — NFC is a password alternative, so it lives with
 * the passwords, not in a separate category.
 *
 * NFC unlock: NTAG 424 DNA SUN (secure), plus optionally registered
 * ordinary cards by UID (cloneable — warning + master approval).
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
internal fun NfcPasswordSection(
    preferences: SharedPreferences,
    hebrew: Boolean,
    hasMaster: Boolean,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val sessions = remember { NfcSessionManager.shared }
    val activeSession by sessions.active.collectAsStateWithLifecycle()

    val verifier: NfcSunVerifier = remember {
        val https = HttpsNfcSunVerifier(BuildConfig.NFC_SUN_VERIFY_URL) { SupabaseRemoteRepository(preferences).accessToken.takeIf { it.isNotBlank() } }
        if (https.isConfigured) https else UnconfiguredNfcSunVerifier
    }
    val serverConfigured = verifier !== UnconfiguredNfcSunVerifier
    val reader = remember(activity) { activity?.let { Ntag424SunReader(it) } }

    var listening by remember { mutableStateOf(false) }
    val plainCards = remember { PlainNfcCardStore(preferences) }
    var plainCardList by remember { mutableStateOf(plainCards.cards()) }
    var plainWarning by remember { mutableStateOf(false) }
    var plainName by remember { mutableStateOf("") }
    var enrollingPlain by remember { mutableStateOf(false) }
    var cardPendingRemoval by remember { mutableStateOf<PlainNfcCardStore.Card?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var remainingMs by remember { mutableLongStateOf(0L) }
    var verifyMasterForEnroll by remember { mutableStateOf(false) }
    // Generation guard shared by both flows: cancelling, disposing, or
    // starting the other flow invalidates in-flight taps/verifications,
    // so a late grant/registration can never land after cancellation.
    var generation by remember { mutableLongStateOf(0L) }

    fun stopListening() {
        generation++
        reader?.stop()
        listening = false
        enrollingPlain = false
    }

    DisposableEffect(reader) {
        onDispose {
            generation++
            reader?.stop()
        }
    }

    // Enrollment was just master-verified, so the armed reader must not
    // stay armed indefinitely: after the timeout it disarms itself and
    // registering needs the warning + master verification again. A tap
    // processed first flips enrollingPlain off and cancels this effect;
    // a tap racing the timeout is dropped by the generation guard in
    // stopListening().
    LaunchedEffect(enrollingPlain) {
        if (!enrollingPlain) return@LaunchedEffect
        delay(PLAIN_CARD_ENROLL_TIMEOUT_MS)
        if (enrollingPlain) {
            stopListening()
            status = if (hebrew) {
                "זמן הרישום הסתיים בלי הצמדת כרטיס. לרישום יש להתחיל שוב, עם אימות מנהל."
            } else {
                "Registration timed out with no card tapped. Start again, with master verification, to register."
            }
        }
    }

    // Live countdown; expiry is enforced by the session manager itself.
    LaunchedEffect(activeSession) {
        while (true) {
            remainingMs = sessions.remainingMs()
            if (remainingMs <= 0L) break
            delay(500L)
        }
    }

    fun startListening() {
        val nfcReader = reader
        if (nfcReader == null || !nfcReader.isHardwarePresent || !nfcReader.isEnabled) {
            status = nfcRejectionText(NfcRejection.NFC_UNAVAILABLE, hebrew)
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
        enrollingPlain = false
        val myGeneration = ++generation
        val started = nfcReader.start { tap ->
            // One tap = one attempt: stop before doing anything else.
            scope.launch {
                if (myGeneration != generation) return@launch
                reader?.stop()
                listening = false
                when (tap) {
                    is Ntag424SunReader.TapResult.PlainCard ->
                        status = if (plainCards.isRegistered(tap.uid)) {
                            if (hebrew) "זה כרטיס רגיל רשום — הוא פותח רק שערי קיוסק ונעילת אפליקציות, לא כאן ולא שער מנהל."
                            else "This is a registered ordinary card — it opens only kiosk and app-lock gates, not here and not a master gate."
                        } else {
                            if (hebrew) "זה כרטיס רגיל לא רשום. לרישום: הכפתור למטה, אחרי אזהרת האבטחה."
                            else "This is an unregistered ordinary card. To register it use the button below, after the security warning."
                        }
                    is Ntag424SunReader.TapResult.Rejected ->
                        status = nfcRejectionText(tap.reason, hebrew)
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
                        if (myGeneration != generation) return@launch
                        status = when (result) {
                            is NfcVerifyResult.Rejected -> nfcRejectionText(result.reason, hebrew)
                            is NfcVerifyResult.Granted -> {
                                val refusal = sessions.accept(
                                    grant = result.grant,
                                    expectedNonce = nonce,
                                    expectedScope = sessionScope,
                                )
                                if (refusal != null) {
                                    nfcRejectionText(refusal, hebrew)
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
            status = nfcRejectionText(NfcRejection.NFC_UNAVAILABLE, hebrew)
        }
    }

    fun startEnrollPlain() {
        val nfcReader = reader
        if (nfcReader == null || !nfcReader.isHardwarePresent || !nfcReader.isEnabled) {
            status = nfcRejectionText(NfcRejection.NFC_UNAVAILABLE, hebrew)
            return
        }
        status = if (hebrew) "הצמידו את הכרטיס הרגיל (רב־קו/אשראי) לגב המכשיר בתוך 60 שניות…"
        else "Hold the ordinary card (transit/payment) against the back of the device within 60 seconds…"
        enrollingPlain = true
        listening = false
        val myGeneration = ++generation
        val started = nfcReader.start { tap ->
            scope.launch {
                if (myGeneration != generation) return@launch
                nfcReader.stop()
                enrollingPlain = false
                status = when (tap) {
                    is Ntag424SunReader.TapResult.PlainCard -> {
                        val name = plainName.ifBlank {
                            if (hebrew) "כרטיס ${plainCardList.size + 1}" else "Card ${plainCardList.size + 1}"
                        }
                        when (plainCards.register(tap.uid, name)) {
                            PlainNfcCardStore.RegisterResult.REGISTERED -> {
                                plainCardList = plainCards.cards()
                                plainName = ""
                                if (hebrew) {
                                    "הכרטיס נרשם. הוא פותח רק שערי קיוסק ונעילת אפליקציות — לא שער מנהל ולא יציאה מקיוסק. זכרו: אפשר להעתיק את מזהה הכרטיס."
                                } else {
                                    "Card registered. It opens only kiosk and app-lock gates — not a master gate or kiosk exit. Remember: a card ID can be copied."
                                }
                            }
                            PlainNfcCardStore.RegisterResult.ALREADY_REGISTERED ->
                                if (hebrew) "הכרטיס הזה כבר רשום." else "This card is already registered."
                            PlainNfcCardStore.RegisterResult.INVALID_UID ->
                                if (hebrew) {
                                    "לא נקרא מזהה כרטיס תקין. נסו להצמיד שוב."
                                } else {
                                    "No valid card ID was read. Try tapping again."
                                }
                            PlainNfcCardStore.RegisterResult.LIMIT_REACHED ->
                                if (hebrew) {
                                    "הגעתם למספר הכרטיסים המרבי. הסירו כרטיס לפני רישום נוסף."
                                } else {
                                    "Maximum number of cards reached. Remove a card before registering another."
                                }
                            PlainNfcCardStore.RegisterResult.SAVE_FAILED ->
                                if (hebrew) {
                                    "שמירת הכרטיס נכשלה; הוא לא נרשם."
                                } else {
                                    "Saving the card failed; it was not registered."
                                }
                        }
                    }
                    is Ntag424SunReader.TapResult.Sun ->
                        if (hebrew) "זה תג מאובטח NTAG 424 DNA — הוא לא צריך רישום כרטיס רגיל."
                        else "This is a secure NTAG 424 DNA tag — it does not need ordinary-card registration."
                    is Ntag424SunReader.TapResult.Rejected -> nfcRejectionText(tap.reason, hebrew)
                }
            }
        }
        if (!started) {
            enrollingPlain = false
            status = nfcRejectionText(NfcRejection.NFC_UNAVAILABLE, hebrew)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Nfc, contentDescription = null)
            Text(
                if (hebrew) " פתיחה בסיסמת NFC (תג)" else " NFC tag unlock",
                style = MaterialTheme.typography.titleMedium,
            )
        }
        Text(
            if (hebrew) {
                "תג מאובטח פותח במקום סיסמת מנהל: בהגדרות הסיסמה, ביציאה מקיוסק ובנעילת אפליקציות. " +
                    "בשערים ההצמדה נצרכת מיד; כאן בהגדרות היא פותחת מושב מנהל בזיכרון בלבד, עד 5 דקות. " +
                    "כרטיס רגיל פותח רק שערי קיוסק ונעילת אפליקציות."
            } else {
                "A secure tag unlocks instead of the master password: in password settings, " +
                    "kiosk exit, and app lock. At gates the tap is consumed immediately; here in " +
                    "settings it opens an in-memory admin session of up to 5 minutes. An ordinary " +
                    "card opens only kiosk and app-lock gates."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!hasMaster) {
            Text(
                if (hebrew) {
                    "קודם הגדירו סיסמת מנהל למעלה — התג פותח במקומה, ובלעדיה אין מה לפתוח."
                } else {
                    "Set a master password above first — the tag unlocks in its place, " +
                        "and without one there is nothing to unlock."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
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
            enabled = hasMaster && reader?.isHardwarePresent == true,
        ) {
            Text(
                when {
                    listening -> if (hebrew) "ביטול המתנה לתג" else "Cancel waiting for tag"
                    else -> if (hebrew) "הצמדת תג NTAG 424 DNA" else "Tap NTAG 424 DNA tag"
                },
            )
        }

        Card(Modifier.fillMaxWidth(), colors = manulCardColors()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (hebrew) "כרטיס רגיל — רב־קו / אשראי (פחות מאובטח)" else "Ordinary card — transit / payment (less secure)",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    if (hebrew) {
                        "אפשר לרשום כרטיס רגיל לפי המזהה שלו. הוא יפתח רק שערי קיוסק ונעילת אפליקציות — " +
                            "לעולם לא שער מנהל ולא יציאה מקיוסק. " +
                            "אזהרה: המזהה גלוי ואפשר להעתיק אותו — מי שיקרא את הכרטיס פעם אחת יוכל לפתוח כמוהו. " +
                            "חלק מכרטיסי האשראי משנים מזהה בכל הצמדה, ואז זה לא יעבוד. " +
                            "הרישום כאן נעשה רק אחרי אימות סיסמת מנהל ואישור האזהרה."
                    } else {
                        "An ordinary card can be registered by its ID. It opens only kiosk and app-lock " +
                            "gates — never a master gate or kiosk exit. " +
                            "Warning: the ID is public and copyable — anyone who reads the card once can unlock like it. " +
                            "Some payment cards change ID on every tap, and then this will not work. " +
                            "Registration here happens only after master-password verification and warning confirmation."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                plainCardList.forEach { card ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(card.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        // Removal needs an explicit confirmation first:
                        // one stray tap must not silently unregister a
                        // card the owner relies on at the gates.
                        OutlinedButton(onClick = { cardPendingRemoval = card }) {
                            Text(if (hebrew) "הסרה" else "Remove")
                        }
                    }
                }
                OutlinedTextField(
                    value = plainName,
                    onValueChange = { plainName = it },
                    label = { Text(if (hebrew) "שם לכרטיס (לא חובה)" else "Card name (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = { if (enrollingPlain) stopListening() else plainWarning = true },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = hasMaster && reader?.isHardwarePresent == true,
                ) {
                    Text(
                        if (enrollingPlain) {
                            if (hebrew) "ביטול המתנה לכרטיס" else "Cancel waiting for card"
                        } else if (hebrew) {
                            "רישום כרטיס רגיל באישור מנהל"
                        } else {
                            "Register ordinary card (master approval)"
                        },
                    )
                }
            }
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
    cardPendingRemoval?.let { card ->
        AlertDialog(
            onDismissRequest = { cardPendingRemoval = null },
            title = { Text(if (hebrew) "הסרת כרטיס רגיל" else "Remove ordinary card") },
            text = {
                Text(
                    if (hebrew) {
                        "להסיר את הכרטיס \"${card.name}\"? הוא לא יפתח עוד שערי קיוסק ונעילת אפליקציות. " +
                            "אפשר לרשום אותו שוב אחר כך, באישור מנהל."
                    } else {
                        "Remove the card \"${card.name}\"? It will no longer open kiosk and app-lock gates. " +
                            "It can be registered again later, with master approval."
                    },
                )
            },
            confirmButton = {
                Button(onClick = {
                    cardPendingRemoval = null
                    if (plainCards.remove(card.uidHash)) {
                        plainCardList = plainCards.cards()
                        status = if (hebrew) "הכרטיס הוסר." else "Card removed."
                    } else {
                        status = if (hebrew) {
                            "הסרת הכרטיס נכשלה; הוא עדיין רשום."
                        } else {
                            "Removing the card failed; it is still registered."
                        }
                    }
                }) {
                    Text(if (hebrew) "הסר" else "Remove")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { cardPendingRemoval = null }) {
                    Text(if (hebrew) "ביטול" else "Cancel")
                }
            },
        )
    }
    if (plainWarning) {
        AlertDialog(
            onDismissRequest = { plainWarning = false },
            title = { Text(if (hebrew) "אזהרת אבטחה" else "Security warning") },
            text = {
                Text(
                    if (hebrew) {
                        "מזהה של כרטיס רגיל אפשר להעתיק. מי שיעתיק אותו יוכל לפתוח את מנעול בדיוק כמו הכרטיס. " +
                            "זה פחות מאובטח בהרבה מתג NTAG 424 DNA. להמשיך לרישום?"
                    } else {
                        "An ordinary card ID can be copied. Whoever copies it can unlock Manul exactly like the card. " +
                            "This is far less secure than an NTAG 424 DNA tag. Continue with registration?"
                    },
                )
            },
            confirmButton = {
                Button(onClick = { plainWarning = false; verifyMasterForEnroll = true }) {
                    Text(if (hebrew) "הבנתי, רשום כרטיס" else "I understand, register card")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { plainWarning = false }) {
                    Text(if (hebrew) "ביטול" else "Cancel")
                }
            },
        )
    }
    if (verifyMasterForEnroll) {
        // Enrollment is re-verified at enrollment time, not inherited
        // from however long ago password settings were unlocked.
        PasswordModal(
            title = if (hebrew) {
                "אימות מנהל לרישום כרטיס רגיל"
            } else {
                "Verify master to register an ordinary card"
            },
            hebrew = hebrew,
            onDismiss = { verifyMasterForEnroll = false },
            onSubmit = { secret, _ ->
                val manager = PasswordManager(EncryptedPasswordStore(preferences))
                if (manager.verifyMasterPassword(secret)) {
                    verifyMasterForEnroll = false
                    startEnrollPlain()
                    null
                } else {
                    val remaining = manager.masterLockRemainingMillis()
                    if (remaining > 0L) {
                        val seconds = (remaining + 999L) / 1000L
                        if (hebrew) {
                            "יותר מדי ניסיונות. נסו שוב בעוד $seconds שניות."
                        } else {
                            "Too many attempts. Try again in $seconds seconds."
                        }
                    } else if (hebrew) {
                        "סיסמת מנהל שגויה."
                    } else {
                        "Incorrect master password."
                    }
                }
            },
        )
    }
}

/** How long a master-verified ordinary-card enrollment stays armed. */
private const val PLAIN_CARD_ENROLL_TIMEOUT_MS = 60_000L

/** Shared Hebrew/English text for every NFC rejection, used by all gates. */
internal fun nfcRejectionText(reason: NfcRejection, hebrew: Boolean): String = when (reason) {
    NfcRejection.NFC_UNAVAILABLE -> if (hebrew) {
        "NFC לא זמין או כבוי במכשיר הזה. הפעילו NFC בהגדרות Android ונסו שוב."
    } else {
        "NFC is unavailable or switched off on this device. Turn NFC on in Android settings and try again."
    }
    NfcRejection.UNSUPPORTED_TAG -> if (hebrew) {
        "לא נקרא מזהה מהכרטיס/תג הזה. נסו להצמיד שוב."
    } else {
        "No ID could be read from this card/tag. Try tapping again."
    }
    NfcRejection.NO_NDEF -> if (hebrew) {
        "לא נמצא תוכן NDEF קריא בתג. התג נדחה."
    } else {
        "No readable NDEF content on the tag. The tag was rejected."
    }
    NfcRejection.STATIC_CONTENT -> if (hebrew) {
        "נדחה: נתוני התג אינם תקינים."
    } else {
        "Rejected: the tag data is not valid."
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
