package com.manul.lock

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Explicit, per-session consent for remote control. Two separate approvals
 * are required and neither is remembered:
 * 1. tapping "approve" here, and
 * 2. approving Android's own MediaProjection dialog.
 * Rejecting, dismissing, or letting the 60-second window expire ends the
 * request; the admin cannot start capture any other way.
 */
class RemoteControlConsentActivity : ComponentActivity() {
    private var sessionId: String = ""
    private var adminName: String = ""
    private var durationSeconds: Int = RemoteControlLimits.MAX_SESSION_SECONDS
    private var consentDeadlineMs: Long = 0L
    private var decided = false

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            startSessionService(data)
        } else {
            // Android's own consent was refused: that is a rejection.
            reject("projection_denied")
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        sessionId = intent.getStringExtra(EXTRA_SESSION_ID).orEmpty()
        adminName = intent.getStringExtra(EXTRA_ADMIN_NAME).orEmpty()
        durationSeconds = RemoteControlLimits.clampDurationSeconds(
            intent.getIntExtra(EXTRA_DURATION_SECONDS, RemoteControlLimits.MAX_SESSION_SECONDS),
        )
        consentDeadlineMs = intent.getLongExtra(EXTRA_CONSENT_DEADLINE_MS, 0L)

        val preferences = (application as ManulApplication).securePreferences
        val hebrew = preferences.getBoolean("hebrew", true)
        val accessibilityEnabled =
            isManulAccessibilityServiceEnabled(this, RemoteControlAccessibilityService::class.java)

        // A stale or unknown request never shows an approve button.
        val pending = RemoteControlManager.pendingRequest
        if (sessionId.isBlank() || pending?.sessionId != sessionId ||
            System.currentTimeMillis() > consentDeadlineMs
        ) {
            finish()
            return
        }
        RemoteControlNotifications.cancelConsentRequest(this)

        setContent {
            var remainingMs by remember {
                mutableLongStateOf((consentDeadlineMs - System.currentTimeMillis()).coerceAtLeast(0L))
            }
            var approving by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                while (remainingMs > 0L && !decided) {
                    delay(500L)
                    remainingMs = (consentDeadlineMs - System.currentTimeMillis()).coerceAtLeast(0L)
                }
                if (!decided && remainingMs <= 0L) {
                    reject("consent_expired")
                    finish()
                }
            }
            manulHomeTheme(darkMode = preferences.getBoolean("dark_mode", true), hebrew = hebrew) {
                CompositionLocalProvider(
                    LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr,
                ) {
                    Column(
                        Modifier.fillMaxSize().padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Text(
                            if (hebrew) "בקשת שליטה מרחוק" else "Remote control request",
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Card(Modifier.fillMaxWidth()) {
                            Column(
                                Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                val minutes = (durationSeconds / 60).coerceAtLeast(1)
                                Text(
                                    if (hebrew) {
                                        "$adminName מבקש לראות את המסך שלך ולשלוט בו (מגע, החלקות, חזרה/בית) למשך עד $minutes דקות."
                                    } else {
                                        "$adminName asks to view your screen and control it (touch, swipes, back/home) for up to $minutes minutes."
                                    },
                                )
                                Text(
                                    if (hebrew) {
                                        "השליטה מתחילה רק אם תאשר כאן וגם במסך האישור של Android. " +
                                            "בזמן השליטה תופיע התראה קבועה עם כפתור ניתוק, והיא תסתיים אוטומטית בתום הזמן. " +
                                            "האישור תקף לסשן הזה בלבד."
                                    } else {
                                        "Control starts only if you approve here and in Android's own dialog. " +
                                            "A persistent notification with a Disconnect button stays visible, " +
                                            "the session ends automatically at the time limit, and this approval covers this session only."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (!accessibilityEnabled) {
                                    Text(
                                        if (hebrew) {
                                            "שירות הנגישות של השליטה מרחוק כבוי: המנהל יוכל לראות את המסך אבל לא לגעת בו."
                                        } else {
                                            "The remote-control accessibility service is off: the administrator will see the screen but cannot touch it."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                                Text(
                                    if (hebrew) {
                                        "הבקשה תפוג בעוד ${remainingMs / 1000} שניות."
                                    } else {
                                        "This request expires in ${remainingMs / 1000} seconds."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Button(
                                enabled = !approving && remainingMs > 0L,
                                onClick = {
                                    approving = true
                                    approve()
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(if (hebrew) "אישור שליטה" else "Approve control")
                            }
                            OutlinedButton(
                                enabled = !approving,
                                onClick = {
                                    reject("rejected_by_user")
                                    finish()
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(if (hebrew) "דחייה" else "Reject")
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        // Leaving without a decision is a rejection, never an approval.
        if (!decided && isFinishing) reject("dismissed")
        super.onDestroy()
    }

    private fun approve() {
        val request = RemoteControlManager.consumeConsent(sessionId)
        if (request == null) {
            reject("consent_expired")
            finish()
            return
        }
        decided = true
        val preferences = (application as ManulApplication).securePreferences
        // Do not open Android's screen-capture consent until Supabase has
        // accepted this session's CONSENTED state. Previously this write
        // ran fire-and-forget, so the capture flow could start while the
        // administrator still saw REQUESTED and never received an offer.
        lifecycleScope.launch {
            val consentUpdate = runCatching {
                withContext(Dispatchers.IO) {
                    RemoteControlSignaling(preferences)
                        .updateSessionStatus(sessionId, "CONSENTED")
                }
            }
            if (consentUpdate.isFailure) {
                RemoteControlManager.clear(sessionId)
                val hebrew = preferences.getBoolean("hebrew", true)
                Toast.makeText(
                    this@RemoteControlConsentActivity,
                    if (hebrew) {
                        "לא ניתן לאשר את החיבור לשרת. לא התחילה שליטה מרחוק."
                    } else {
                        "Could not confirm the session with the server. Remote control was not started."
                    },
                    Toast.LENGTH_LONG,
                ).show()
                finish()
                return@launch
            }
            val projectionManager = getSystemService(MediaProjectionManager::class.java)
            projectionLauncher.launch(projectionManager.createScreenCaptureIntent())
        }
    }

    private fun startSessionService(projectionIntent: Intent) {
        val serviceIntent = Intent(this, RemoteControlService::class.java).apply {
            action = RemoteControlService.ACTION_START
            putExtra(RemoteControlService.EXTRA_SESSION_ID, sessionId)
            putExtra(RemoteControlService.EXTRA_ADMIN_NAME, adminName)
            putExtra(RemoteControlService.EXTRA_DURATION_SECONDS, durationSeconds)
            putExtra(RemoteControlService.EXTRA_PROJECTION_INTENT, projectionIntent)
        }
        ContextCompat.startForegroundService(this, serviceIntent)
    }

    private fun reject(reason: String) {
        if (decided && reason != "projection_denied") return
        decided = true
        RemoteControlManager.clear(sessionId)
        RemoteControlNotifications.cancelConsentRequest(this)
        val preferences = (application as ManulApplication).securePreferences
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                val signaling = RemoteControlSignaling(preferences)
                signaling.updateSessionStatus(sessionId, "REJECTED")
                signaling.sendSignal(
                    sessionId, "MANAGED", "END",
                    org.json.JSONObject().put("reason", reason),
                )
                signaling.deleteSignals(sessionId)
            }
        }
    }

    companion object {
        const val EXTRA_SESSION_ID = "remote_control_session_id"
        const val EXTRA_ADMIN_NAME = "remote_control_admin_name"
        const val EXTRA_DURATION_SECONDS = "remote_control_duration_seconds"
        const val EXTRA_CONSENT_DEADLINE_MS = "remote_control_consent_deadline_ms"
    }
}
