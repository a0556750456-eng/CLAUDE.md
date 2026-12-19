package com.manul.lock

import android.content.Intent
import android.content.SharedPreferences
import android.provider.Settings
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack
import kotlin.math.hypot

private enum class AdminRemotePhase { IDLE, WAITING_CONSENT, CONNECTING, ACTIVE, ENDED }

/**
 * Admin side of on-demand remote control. Requesting control never starts
 * capture by itself: the managed user must approve on their device (and in
 * Android's MediaProjection dialog) before any video or touch channel opens.
 * Leaving this panel disconnects the session.
 */
@Composable
internal fun RemoteControlAdminPanel(
    preferences: SharedPreferences,
    repository: SupabaseRemoteRepository,
    selectedDeviceId: String,
    adminDisplayName: String,
    hebrew: Boolean,
    onStatus: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var phase by remember(selectedDeviceId) { mutableStateOf(AdminRemotePhase.IDLE) }
    var sessionId by remember(selectedDeviceId) { mutableStateOf("") }
    var peer by remember(selectedDeviceId) { mutableStateOf<RemoteControlPeer?>(null) }
    var remoteTrack by remember(selectedDeviceId) { mutableStateOf<VideoTrack?>(null) }
    var renderer by remember { mutableStateOf<SurfaceViewRenderer?>(null) }
    var initializedRenderer by remember { mutableStateOf<SurfaceViewRenderer?>(null) }
    var attachedTrack by remember { mutableStateOf<VideoTrack?>(null) }

    fun ensureRendererInit(view: SurfaceViewRenderer) {
        if (initializedRenderer === view) return
        val egl = peer?.eglContext ?: return
        runCatching {
            view.init(egl, null)
            view.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
            view.setEnableHardwareScaler(true)
            view.setMirror(false)
            initializedRenderer = view
        }
    }
    var rendererSize by remember { mutableStateOf(IntSize.Zero) }
    var deadlineMs by remember { mutableLongStateOf(0L) }
    var remainingMs by remember { mutableLongStateOf(0L) }
    var endReason by remember { mutableStateOf("") }

    fun endSession(reason: String) {
        peer?.close()
        peer = null
        remoteTrack = null
        attachedTrack = null
        if (phase != AdminRemotePhase.IDLE) {
            phase = AdminRemotePhase.ENDED
            endReason = reason
        }
    }

    // Leaving the panel (tab switch, device switch, sign-out) disconnects.
    DisposableEffect(selectedDeviceId) {
        onDispose {
            peer?.close()
            peer = null
        }
    }

    LaunchedEffect(phase, deadlineMs) {
        while (isActive && phase == AdminRemotePhase.ACTIVE && deadlineMs > 0L) {
            remainingMs = (deadlineMs - System.currentTimeMillis()).coerceAtLeast(0L)
            if (remainingMs <= 0L) {
                endSession("time_limit")
                break
            }
            delay(500L)
        }
    }

    fun startPeer(id: String) {
        val signaling = RemoteControlSignaling(preferences)
        val remotePeer = RemoteControlPeer(
            context = context.applicationContext,
            signaling = signaling,
            sessionId = id,
            role = "ADMIN",
            onConnected = {
                scope.launch {
                    phase = AdminRemotePhase.ACTIVE
                    deadlineMs = System.currentTimeMillis() +
                        RemoteControlLimits.MAX_SESSION_SECONDS * 1_000L
                }
            },
            onDisconnected = { reason -> scope.launch { endSession(reason) } },
            onControlMessage = { message ->
                if (message.optString("type") == "end") {
                    scope.launch { endSession("disconnected_on_device") }
                }
            },
            onRemoteVideoTrack = { track -> scope.launch { remoteTrack = track } },
        )
        peer = remotePeer
        phase = AdminRemotePhase.CONNECTING
        remotePeer.startAdmin()
        // Renderer can only init once the peer's EGL context exists.
        renderer?.let(::ensureRendererInit)
    }

    fun requestControl() {
        scope.launch {
            try {
                phase = AdminRemotePhase.WAITING_CONSENT
                endReason = ""
                val signaling = RemoteControlSignaling(preferences)
                val id = signaling.createSession(
                    selectedDeviceId,
                    RemoteControlLimits.MAX_SESSION_SECONDS,
                )
                sessionId = id
                repository.createCommand(
                    selectedDeviceId,
                    RemoteControlLimits.COMMAND_TYPE,
                    JSONObject()
                        .put("session_id", id)
                        .put("admin_name", adminDisplayName.ifBlank { "מנהל" })
                        .put("duration_seconds", RemoteControlLimits.MAX_SESSION_SECONDS)
                        .put("issuedAt", System.currentTimeMillis()),
                    null,
                )
                onStatus(
                    if (hebrew) "הבקשה נשלחה. ממתין לאישור במכשיר המנוהל…"
                    else "Request sent. Waiting for approval on the managed device…",
                )
                // Consent wait only: bounded polling while this panel is open,
                // never a background loop.
                val waitDeadline = System.currentTimeMillis() +
                    RemoteControlLimits.CONSENT_WINDOW_MS + 90_000L
                while (isActive && phase == AdminRemotePhase.WAITING_CONSENT &&
                    System.currentTimeMillis() < waitDeadline
                ) {
                    when (signaling.sessionStatus(id)) {
                        "CONSENTED", "ACTIVE" -> {
                            startPeer(id)
                            return@launch
                        }
                        "REJECTED" -> {
                            endSession("rejected")
                            onStatus(
                                if (hebrew) "הבקשה נדחתה במכשיר המנוהל."
                                else "The request was rejected on the managed device.",
                            )
                            return@launch
                        }
                        "ENDED", "EXPIRED" -> {
                            endSession("expired")
                            return@launch
                        }
                    }
                    delay(1_000L)
                }
                if (phase == AdminRemotePhase.WAITING_CONSENT) {
                    runCatching { signaling.updateSessionStatus(id, "EXPIRED") }
                    endSession("consent_timeout")
                    onStatus(
                        if (hebrew) "לא התקבל אישור במכשיר. אפשר לשלוח בקשה חדשה."
                        else "No approval was received on the device. You can send a new request.",
                    )
                }
            } catch (error: Exception) {
                endSession("request_failed")
                onStatus(error.localizedMessage ?: if (hebrew) "בקשת השליטה נכשלה." else "Remote control request failed.")
            }
        }
    }

    fun sendInput(message: JSONObject) {
        if (phase == AdminRemotePhase.ACTIVE) peer?.sendControl(message)
    }

    RemoteCollapsibleCard(
        title = (if (hebrew) "שליטה מרחוק (לפי בקשה)" else "Remote control (on demand)") + when (phase) {
            AdminRemotePhase.WAITING_CONSENT -> if (hebrew) " · ממתינה לאישור" else " · Awaiting approval"
            AdminRemotePhase.CONNECTING -> if (hebrew) " · מתחברת" else " · Connecting"
            AdminRemotePhase.ACTIVE -> if (hebrew) " · פעילה" else " · Active"
            else -> ""
        },
        hebrew = hebrew,
        stateKey = "remote-control-admin",
        // A live or pending session must never hide its disconnect action.
        forceExpanded = phase == AdminRemotePhase.WAITING_CONSENT ||
            phase == AdminRemotePhase.CONNECTING || phase == AdminRemotePhase.ACTIVE,
    ) {
        Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                when (phase) {
                    AdminRemotePhase.IDLE -> if (hebrew) {
                        "שליחת בקשה תציג אישור במכשיר המנוהל. המסך ייראה ויישלט רק אחרי אישור מפורש שם, עד 10 דקות."
                    } else {
                        "Sending a request shows an approval prompt on the managed device. Screen view and control start only after explicit approval there, for up to 10 minutes."
                    }
                    AdminRemotePhase.WAITING_CONSENT -> if (hebrew) {
                        "ממתין לאישור במכשיר המנוהל…"
                    } else {
                        "Waiting for approval on the managed device…"
                    }
                    AdminRemotePhase.CONNECTING -> if (hebrew) "מתחבר…" else "Connecting…"
                    AdminRemotePhase.ACTIVE -> {
                        val seconds = (remainingMs / 1000).toInt()
                        if (hebrew) {
                            "שליטה פעילה · נותרו ${seconds / 60}:${"%02d".format(seconds % 60)} דקות"
                        } else {
                            "Control active · ${seconds / 60}:${"%02d".format(seconds % 60)} left"
                        }
                    }
                    AdminRemotePhase.ENDED -> if (hebrew) {
                        "הסשן הסתיים ($endReason). אפשר לשלוח בקשה חדשה."
                    } else {
                        "Session ended ($endReason). You can send a new request."
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (phase == AdminRemotePhase.CONNECTING || phase == AdminRemotePhase.ACTIVE) {
                AndroidView(
                    factory = { viewContext ->
                        SurfaceViewRenderer(viewContext).also { view ->
                            renderer = view
                            ensureRendererInit(view)
                        }
                    },
                    update = { view ->
                        ensureRendererInit(view)
                        val track = remoteTrack
                        if (track != null && attachedTrack !== track) {
                            attachedTrack?.let { old -> runCatching { old.removeSink(view) } }
                            runCatching { track.addSink(view) }
                            attachedTrack = track
                        }
                    },
                    onRelease = { view ->
                        attachedTrack?.let { track -> runCatching { track.removeSink(view) } }
                        attachedTrack = null
                        runCatching { view.release() }
                        if (renderer === view) renderer = null
                        if (initializedRenderer === view) initializedRenderer = null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(9f / 16f)
                        .onSizeChanged { rendererSize = it }
                        .pointerInput(phase) {
                            if (phase != AdminRemotePhase.ACTIVE) return@pointerInput
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                val downTime = down.uptimeMillis
                                val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                                val width = rendererSize.width.toFloat().coerceAtLeast(1f)
                                val height = rendererSize.height.toFloat().coerceAtLeast(1f)
                                val distance = hypot(
                                    up.position.x - down.position.x,
                                    up.position.y - down.position.y,
                                )
                                val duration = up.uptimeMillis - downTime
                                fun normX(x: Float) = (x / width).coerceIn(0f, 1f).toDouble()
                                fun normY(y: Float) = (y / height).coerceIn(0f, 1f).toDouble()
                                when {
                                    distance > 48f -> sendInput(
                                        JSONObject().put("type", "swipe")
                                            .put("x1", normX(down.position.x))
                                            .put("y1", normY(down.position.y))
                                            .put("x2", normX(up.position.x))
                                            .put("y2", normY(up.position.y))
                                            .put("duration_ms", duration.coerceIn(50L, 2_000L)),
                                    )
                                    duration >= 500L -> sendInput(
                                        JSONObject().put("type", "long_press")
                                            .put("x", normX(down.position.x))
                                            .put("y", normY(down.position.y)),
                                    )
                                    else -> sendInput(
                                        JSONObject().put("type", "tap")
                                            .put("x", normX(down.position.x))
                                            .put("y", normY(down.position.y)),
                                    )
                                }
                            }
                        },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        enabled = phase == AdminRemotePhase.ACTIVE,
                        onClick = { sendInput(JSONObject().put("type", "global").put("action", "back")) },
                        modifier = Modifier.weight(1f),
                    ) { Text(if (hebrew) "חזרה" else "Back") }
                    OutlinedButton(
                        enabled = phase == AdminRemotePhase.ACTIVE,
                        onClick = { sendInput(JSONObject().put("type", "global").put("action", "home")) },
                        modifier = Modifier.weight(1f),
                    ) { Text(if (hebrew) "בית" else "Home") }
                    OutlinedButton(
                        enabled = phase == AdminRemotePhase.ACTIVE,
                        onClick = { sendInput(JSONObject().put("type", "global").put("action", "recents")) },
                        modifier = Modifier.weight(1f),
                    ) { Text(if (hebrew) "אחרונים" else "Recents") }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                if (phase == AdminRemotePhase.IDLE || phase == AdminRemotePhase.ENDED) {
                    Button(
                        onClick = { requestControl() },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (hebrew) "בקשת שליטה מרחוק" else "Request remote control")
                    }
                } else {
                    Button(
                        onClick = { endSession("disconnected_by_admin") },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (hebrew) "ניתוק" else "Disconnect")
                    }
                }
            }
        }
    }
}

/**
 * Managed-side card: explains the on-demand model, shows a live session with
 * a disconnect button, and links to the accessibility toggle that enables
 * touch (view-only without it). No standing consent is offered here.
 */
@Composable
internal fun RemoteControlManagedCard(hebrew: Boolean) {
    val context = LocalContext.current
    var managerState by remember { mutableStateOf(RemoteControlManager.state) }
    var remainingMs by remember { mutableLongStateOf(RemoteControlManager.remainingMs()) }
    val accessibilityEnabled = remember {
        isManulAccessibilityServiceEnabled(context, RemoteControlAccessibilityService::class.java)
    }
    // UI refresh only while this card is on screen; nothing runs in background.
    LaunchedEffect(Unit) {
        while (isActive) {
            managerState = RemoteControlManager.state
            remainingMs = RemoteControlManager.remainingMs()
            delay(1_000L)
        }
    }
    RemoteCollapsibleCard(
        title = (if (hebrew) "שליטה מרחוק (לפי בקשה)" else "Remote control (on demand)") + when (managerState) {
            RemoteControlManager.State.AWAITING_CONSENT -> if (hebrew) " · ממתינה לאישור" else " · Awaiting approval"
            RemoteControlManager.State.CONNECTING -> if (hebrew) " · מתחברת" else " · Connecting"
            RemoteControlManager.State.ACTIVE -> if (hebrew) " · פעילה" else " · Active"
            RemoteControlManager.State.IDLE -> ""
        },
        hebrew = hebrew,
        stateKey = "remote-control-managed",
        // A live or pending session must never hide its disconnect action.
        forceExpanded = managerState != RemoteControlManager.State.IDLE,
    ) {
        Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                when (managerState) {
                    RemoteControlManager.State.ACTIVE -> {
                        val seconds = (remainingMs / 1000).toInt()
                        if (hebrew) {
                            "${RemoteControlManager.adminName} שולט במסך כעת · נותרו ${seconds / 60}:${"%02d".format(seconds % 60)} דקות"
                        } else {
                            "${RemoteControlManager.adminName} is controlling the screen · ${seconds / 60}:${"%02d".format(seconds % 60)} left"
                        }
                    }
                    RemoteControlManager.State.AWAITING_CONSENT,
                    RemoteControlManager.State.CONNECTING,
                    -> if (hebrew) "בקשת שליטה ממתינה לאישור שלך." else "A control request is awaiting your approval."
                    RemoteControlManager.State.IDLE -> if (hebrew) {
                        "מנהל מאושר יכול לבקש שליטה, אבל היא מתחילה רק אחרי אישור מפורש שלך בכל פעם, עד 10 דקות, עם אפשרות ניתוק מיידית."
                    } else {
                        "An approved administrator can request control, but it starts only after your explicit approval each time, for up to 10 minutes, with instant disconnect."
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (managerState == RemoteControlManager.State.ACTIVE ||
                managerState == RemoteControlManager.State.CONNECTING
            ) {
                Button(
                    onClick = { RemoteControlManager.requestEnd() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (hebrew) "ניתוק שליטה מרחוק" else "Disconnect remote control")
                }
            }
            if (!accessibilityEnabled) {
                Text(
                    if (hebrew) {
                        "כדי לאפשר גם מגע (ולא רק צפייה), הפעל את שירות הנגישות \"שליטה מרחוק של מנעול\" בהגדרות Android. ההפעלה לבדה לא נותנת לאף אחד גישה בלי אישור שלך בכל סשן."
                    } else {
                        "To allow touch (not just viewing), enable the \"Manul remote control\" accessibility service in Android settings. Enabling it alone grants nobody access without your approval each session."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(if (hebrew) "להפעלה: הגדרות ← כל ההרשאות והגדרות החובה." else "Enable it in Settings → All required permissions & settings.")
            }
        }
    }
}
