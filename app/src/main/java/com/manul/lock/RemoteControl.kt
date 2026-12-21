package com.manul.lock

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.projection.MediaProjection
import android.os.Build
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer

/**
 * On-demand remote control (screen view + touch) over WebRTC.
 *
 * Design constraints, by product decision:
 * - Nothing runs in the background for remote control. A request arrives on the
 *   existing Supabase command channel (no new polling), and every piece of
 *   remote-control work (signaling poll, capture, peer connection, foreground
 *   service) exists only between an explicit on-device consent and disconnect.
 * - Consent is per session and never remembered: the managed user must tap
 *   "approve" in [RemoteControlConsentActivity] and then approve Android's own
 *   MediaProjection dialog. Either refusal, or a 60s timeout, ends the request.
 * - A session is hard-limited to [MAX_SESSION_SECONDS], ends on idle (no admin
 *   ping), on ICE failure, and can be disconnected from either side at any time.
 * - Settings mirroring is untouched: this file never reads or writes mirrored
 *   settings, and the sync loop only hands `remote_control_request` commands
 *   to [RemoteControlManager.presentRequest] without blocking.
 */
internal object RemoteControlLimits {
    const val COMMAND_TYPE = "remote_control_request"
    const val CONSENT_WINDOW_MS = 60_000L
    const val MAX_SESSION_SECONDS = 600
    const val MIN_SESSION_SECONDS = 60
    const val SETUP_TIMEOUT_MS = 60_000L
    const val IDLE_TIMEOUT_MS = 60_000L
    const val PING_INTERVAL_MS = 20_000L
    const val SIGNAL_POLL_MS = 1_000L
    const val CAPTURE_MAX_WIDTH = 1280
    const val CAPTURE_FPS = 15

    fun clampDurationSeconds(requested: Int): Int =
        requested.coerceIn(MIN_SESSION_SECONDS, MAX_SESSION_SECONDS)
}

internal data class RemoteControlRequest(
    val sessionId: String,
    val adminName: String,
    val durationSeconds: Int,
    val consentDeadlineMs: Long,
)

/**
 * Single-session state machine. In-memory only: process death ends any session
 * and there is deliberately no persisted "consent granted" flag to resurrect.
 */
internal object RemoteControlManager {
    enum class State { IDLE, AWAITING_CONSENT, CONNECTING, ACTIVE }

    @Volatile var state: State = State.IDLE
        private set
    @Volatile var pendingRequest: RemoteControlRequest? = null
        private set
    @Volatile var activeSessionId: String? = null
        private set
    @Volatile var sessionDeadlineMs: Long = 0L
        private set
    @Volatile var adminName: String = ""
        private set

    /** Registered by [RemoteControlService] while a managed session runs. */
    @Volatile var endHandler: (() -> Unit)? = null

    @Synchronized
    fun presentRequest(request: RemoteControlRequest): Boolean {
        if (state != State.IDLE) return false
        if (System.currentTimeMillis() > request.consentDeadlineMs) return false
        pendingRequest = request
        adminName = request.adminName
        state = State.AWAITING_CONSENT
        return true
    }

    /** Returns the request only if this exact session is still awaiting consent. */
    @Synchronized
    fun consumeConsent(sessionId: String): RemoteControlRequest? {
        val request = pendingRequest ?: return null
        if (state != State.AWAITING_CONSENT || request.sessionId != sessionId) return null
        if (System.currentTimeMillis() > request.consentDeadlineMs) {
            clearLocked()
            return null
        }
        pendingRequest = null
        activeSessionId = sessionId
        state = State.CONNECTING
        return request
    }

    @Synchronized
    fun markActive(sessionId: String, deadlineMs: Long) {
        if (activeSessionId != sessionId) return
        sessionDeadlineMs = deadlineMs
        state = State.ACTIVE
    }

    @Synchronized
    fun clear(sessionId: String? = null) {
        if (sessionId != null && sessionId != activeSessionId &&
            sessionId != pendingRequest?.sessionId
        ) return
        clearLocked()
    }

    private fun clearLocked() {
        state = State.IDLE
        pendingRequest = null
        activeSessionId = null
        sessionDeadlineMs = 0L
        adminName = ""
        endHandler = null
    }

    /**
     * The only gate for touch injection: an approved, connected, unexpired
     * session. Checked again for every single input event.
     */
    fun isInputAllowed(): Boolean =
        state == State.ACTIVE &&
            activeSessionId != null &&
            System.currentTimeMillis() < sessionDeadlineMs

    fun remainingMs(): Long =
        if (state == State.ACTIVE) (sessionDeadlineMs - System.currentTimeMillis()).coerceAtLeast(0L) else 0L

    fun requestEnd() {
        endHandler?.invoke() ?: clear()
    }
}

/**
 * Supabase signaling for one session. Used only while a session is being set
 * up; once the WebRTC data channel is open, control/ping/end travel peer to
 * peer and signaling polling stops. Requires migration
 * 013_remote_control_sessions.sql (not applied by this code).
 */
internal class RemoteControlSignaling(private val preferences: SharedPreferences) {
    val userId: String get() = preferences.getString("supabase_user_id", "").orEmpty()
    private val accessToken: String get() = preferences.getString("supabase_access_token", "").orEmpty()
    private val publishableKey: String
        get() = preferences.getString("supabase_publishable_key", "").orEmpty()
            .ifBlank { BuildConfig.SUPABASE_PUBLISHABLE_KEY }

    suspend fun createSession(deviceId: String, durationSeconds: Int): String {
        val row = JSONObject()
            .put("device_id", deviceId)
            .put("admin_uid", userId)
            .put("status", "REQUESTED")
            .put("duration_seconds", RemoteControlLimits.clampDurationSeconds(durationSeconds))
            .put(
                "consent_expires_at",
                java.time.Instant.now().plusMillis(RemoteControlLimits.CONSENT_WINDOW_MS).toString(),
            )
        val created = request(
            "POST", "/rest/v1/remote_control_sessions", row, prefer = "return=representation",
        )
        val session = (created as? JSONArray)?.optJSONObject(0) ?: (created as? JSONObject)
            ?: error("Supabase did not return the remote control session.")
        return session.optString("id").takeIf { it.isNotBlank() }
            ?: error("Supabase created a remote control session without an ID.")
    }

    suspend fun sessionStatus(sessionId: String): String {
        val rows = request(
            "GET",
            "/rest/v1/remote_control_sessions?id=eq.${enc(sessionId)}&select=status",
            null,
        ) as? JSONArray ?: return ""
        return rows.optJSONObject(0)?.optString("status").orEmpty()
    }

    suspend fun updateSessionStatus(sessionId: String, status: String) {
        request(
            "PATCH",
            "/rest/v1/remote_control_sessions?id=eq.${enc(sessionId)}",
            JSONObject().put("status", status)
                .put("updated_at", java.time.Instant.now().toString()),
            prefer = "return=minimal",
        )
    }

    suspend fun sendSignal(sessionId: String, senderRole: String, kind: String, payload: JSONObject) {
        request(
            "POST", "/rest/v1/remote_control_signals",
            JSONObject().put("session_id", sessionId)
                .put("sender_role", senderRole)
                .put("kind", kind)
                .put("payload", payload),
            prefer = "return=minimal",
        )
    }

    suspend fun fetchSignals(sessionId: String, peerRole: String, afterId: Long): JSONArray {
        val rows = request(
            "GET",
            "/rest/v1/remote_control_signals?session_id=eq.${enc(sessionId)}" +
                "&sender_role=eq.${enc(peerRole)}&id=gt.$afterId" +
                "&select=id,kind,payload&order=id.asc",
            null,
        )
        return rows as? JSONArray ?: JSONArray()
    }

    /** Best effort: SDP/ICE rows must not linger after the session ends. */
    suspend fun deleteSignals(sessionId: String) {
        runCatching {
            request(
                "DELETE",
                "/rest/v1/remote_control_signals?session_id=eq.${enc(sessionId)}",
                null, prefer = "return=minimal",
            )
        }
    }

    private suspend fun request(
        method: String,
        path: String,
        body: JSONObject?,
        prefer: String? = null,
        retryAfterRefresh: Boolean = true,
    ): Any = withContext(Dispatchers.IO) {
        // Use the same serialized refresh path as the rest of remote
        // management. Access tokens expire independently of the settings
        // service, so WebRTC signaling must refresh before declaring a
        // healthy, paired device unreachable.
        val tokenUsed = accessToken
        check(tokenUsed.isNotBlank()) { "צריך להתחבר לחשבון Supabase לפני שליטה מרחוק." }
        val connection = (URL(BuildConfig.SUPABASE_URL + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("apikey", publishableKey)
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Authorization", "Bearer $tokenUsed")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            if (!prefer.isNullOrBlank()) setRequestProperty("Prefer", prefer)
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code == 401 && retryAfterRefresh &&
                SupabaseRemoteRepository(preferences).refreshSession(staleAccessToken = tokenUsed)
            ) {
                return@withContext request(
                    method = method,
                    path = path,
                    body = body,
                    prefer = prefer,
                    retryAfterRefresh = false,
                )
            }
            if (code !in 200..299) {
                val detail = runCatching { JSONObject(raw).optString("message") }.getOrDefault("")
                throw IllegalStateException(detail.ifBlank { "Supabase HTTP $code" })
            }
            when {
                raw.isBlank() -> JSONObject()
                raw.trimStart().startsWith("[") -> JSONArray(raw)
                raw.trimStart().startsWith("{") -> JSONObject(raw)
                else -> raw
            }
        } catch (error: Exception) {
            // Body was fully read on the normal/error paths above, so
            // the socket returns to the keep-alive pool for the next
            // request instead of a fresh TCP+TLS handshake each time.
            // Only a mid-request failure disconnects.
            if (error !is IllegalStateException) connection.disconnect()
            throw error
        }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}

internal object RemoteControlNotifications {
    const val CHANNEL_ID = "manul_remote_control"
    const val CONSENT_NOTIFICATION_ID = 7640
    const val SESSION_NOTIFICATION_ID = 7641

    fun createChannel(context: Context, hebrew: Boolean) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                if (hebrew) "שליטה מרחוק" else "Remote control",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = if (hebrew) {
                    "בקשות אישור וסשנים פעילים של שליטה מרחוק"
                } else {
                    "Remote control consent requests and active sessions"
                }
            },
        )
    }

    /**
     * Heads-up / full-screen consent prompt. The full-screen intent is a
     * request, not a guarantee (Android 14+ may demote it to a heads-up
     * notification); either way nothing starts without the user opening the
     * consent screen and approving there.
     */
    fun showConsentRequest(context: Context, request: RemoteControlRequest, hebrew: Boolean) {
        createChannel(context, hebrew)
        val intent = Intent(context, RemoteControlConsentActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(RemoteControlConsentActivity.EXTRA_SESSION_ID, request.sessionId)
            putExtra(RemoteControlConsentActivity.EXTRA_ADMIN_NAME, request.adminName)
            putExtra(RemoteControlConsentActivity.EXTRA_DURATION_SECONDS, request.durationSeconds)
            putExtra(RemoteControlConsentActivity.EXTRA_CONSENT_DEADLINE_MS, request.consentDeadlineMs)
        }
        val pendingIntent = PendingIntent.getActivity(
            context, request.sessionId.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val minutes = (request.durationSeconds / 60).coerceAtLeast(1)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_manul)
            .setContentTitle(
                if (hebrew) "בקשת שליטה מרחוק" else "Remote control request",
            )
            .setContentText(
                if (hebrew) {
                    "${request.adminName} מבקש לראות ולשלוט במסך עד $minutes דקות. נדרש אישור שלך."
                } else {
                    "${request.adminName} asks to view and control the screen for up to $minutes min. Your approval is required."
                },
            )
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setAutoCancel(true)
            .setTimeoutAfter((request.consentDeadlineMs - System.currentTimeMillis()).coerceAtLeast(1_000L))
            .setContentIntent(pendingIntent)
            .setFullScreenIntent(pendingIntent, true)
            .build()
        context.getSystemService(NotificationManager::class.java)
            ?.notify(CONSENT_NOTIFICATION_ID, notification)
        // Best effort only; background activity starts may be blocked, in
        // which case the notification above is the entry point.
        runCatching { context.startActivity(intent) }
    }

    fun cancelConsentRequest(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(CONSENT_NOTIFICATION_ID)
    }
}

/** Validated input event from the admin data channel. Coordinates are 0..1. */
internal sealed interface RemoteInputEvent {
    data class Tap(val x: Float, val y: Float) : RemoteInputEvent
    data class LongPress(val x: Float, val y: Float) : RemoteInputEvent
    data class Swipe(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val durationMs: Long) : RemoteInputEvent
    data class GlobalAction(val action: String) : RemoteInputEvent

    companion object {
        fun parse(json: JSONObject): RemoteInputEvent? {
            fun coord(name: String): Float? =
                json.optDouble(name, Double.NaN).takeIf { it in 0.0..1.0 }?.toFloat()
            return when (json.optString("type")) {
                "tap" -> {
                    val x = coord("x") ?: return null
                    val y = coord("y") ?: return null
                    Tap(x, y)
                }
                "long_press" -> {
                    val x = coord("x") ?: return null
                    val y = coord("y") ?: return null
                    LongPress(x, y)
                }
                "swipe" -> {
                    val x1 = coord("x1") ?: return null
                    val y1 = coord("y1") ?: return null
                    val x2 = coord("x2") ?: return null
                    val y2 = coord("y2") ?: return null
                    Swipe(x1, y1, x2, y2, json.optLong("duration_ms", 300L).coerceIn(50L, 2_000L))
                }
                "global" -> json.optString("action")
                    .takeIf { it in setOf("back", "home", "recents", "notifications") }
                    ?.let(::GlobalAction)
                else -> null
            }
        }
    }
}

/**
 * One WebRTC peer for one session. The managed side offers (it owns the
 * screen track and the control data channel); the admin side answers and
 * renders the remote track. STUN only for now: peers behind symmetric NAT
 * will fail setup and the session ends cleanly instead of hanging — a TURN
 * server can be added to [iceServers] without protocol changes.
 */
internal class RemoteControlPeer(
    private val context: Context,
    private val signaling: RemoteControlSignaling,
    private val sessionId: String,
    private val role: String, // "MANAGED" or "ADMIN"
    private val onConnected: () -> Unit,
    private val onDisconnected: (String) -> Unit,
    private val onControlMessage: (JSONObject) -> Unit,
    private val onRemoteVideoTrack: (VideoTrack) -> Unit = {},
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var eglBase: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var capturer: ScreenCapturerAndroid? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var dataChannel: DataChannel? = null
    private var signalJob: Job? = null
    private var pingJob: Job? = null
    @Volatile private var closed = false
    @Volatile private var connected = false
    private var remoteDescriptionSet = false
    private val pendingIce = mutableListOf<IceCandidate>()
    private var lastSignalId = 0L
    private var lastInputAtMs = 0L

    val eglContext get() = eglBase?.eglBaseContext

    fun startManaged(projectionIntent: Intent) {
        if (!initPeer()) return
        val pc = peerConnection ?: return
        val egl = eglBase ?: return
        val videoFactory = factory ?: return
        runCatching {
            val helper = SurfaceTextureHelper.create("ManulRemoteCapture", egl.eglBaseContext)
            surfaceTextureHelper = helper
            val source = videoFactory.createVideoSource(true)
            videoSource = source
            val screenCapturer = ScreenCapturerAndroid(
                projectionIntent,
                object : MediaProjection.Callback() {
                    override fun onStop() {
                        if (!closed) onDisconnected("projection_stopped")
                    }
                },
            )
            capturer = screenCapturer
            screenCapturer.initialize(helper, context.applicationContext, source.capturerObserver)
            val (width, height) = captureSize()
            screenCapturer.startCapture(width, height, RemoteControlLimits.CAPTURE_FPS)
            val track = videoFactory.createVideoTrack("manul-screen", source)
            track.setEnabled(true)
            videoTrack = track
            pc.addTrack(track, listOf("manul-remote"))
            dataChannel = pc.createDataChannel(
                "control",
                DataChannel.Init().apply { ordered = true },
            )?.also { observeDataChannel(it) }
            pc.createOffer(createSdpObserver { description ->
                pc.setLocalDescription(setSdpObserver { }, description)
                scope.launch {
                    runCatching {
                        signaling.sendSignal(
                            sessionId, role, "OFFER",
                            JSONObject().put("sdp", description.description),
                        )
                    }.onFailure { fail("signaling_failed") }
                }
            }, MediaConstraints())
            startSignalPolling()
        }.onFailure {
            Log.w("ManulRemoteControl", "Could not start screen capture", it)
            fail("capture_failed")
        }
    }

    fun startAdmin() {
        if (!initPeer()) return
        startSignalPolling()
        // Admin proves liveness over the data channel once connected; the
        // managed side ends the session if pings stop (idle timeout).
        pingJob = scope.launch {
            while (isActive && !closed) {
                delay(RemoteControlLimits.PING_INTERVAL_MS)
                if (connected) sendControl(JSONObject().put("type", "ping"))
            }
        }
    }

    fun sendControl(message: JSONObject): Boolean {
        val channel = dataChannel ?: return false
        if (channel.state() != DataChannel.State.OPEN) return false
        val bytes = message.toString().toByteArray(Charsets.UTF_8)
        return runCatching {
            channel.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), false))
        }.getOrDefault(false)
    }

    fun close(sendEndSignal: Boolean = true) {
        if (closed) return
        closed = true
        if (sendEndSignal) {
            sendControl(JSONObject().put("type", "end"))
            CoroutineScope(Dispatchers.IO).launch {
                runCatching {
                    signaling.sendSignal(sessionId, role, "END", JSONObject())
                    signaling.updateSessionStatus(sessionId, "ENDED")
                    signaling.deleteSignals(sessionId)
                }
            }
        }
        signalJob?.cancel()
        pingJob?.cancel()
        runCatching { dataChannel?.close() }
        runCatching { capturer?.stopCapture() }
        runCatching { capturer?.dispose() }
        runCatching { videoTrack?.dispose() }
        runCatching { videoSource?.dispose() }
        runCatching { surfaceTextureHelper?.dispose() }
        runCatching { peerConnection?.close() }
        runCatching { peerConnection?.dispose() }
        runCatching { factory?.dispose() }
        runCatching { eglBase?.release() }
        scope.cancel()
    }

    private fun fail(reason: String) {
        if (closed) return
        onDisconnected(reason)
    }

    private fun initPeer(): Boolean {
        return runCatching {
            ensureFactoryInitialized(context)
            val egl = EglBase.create()
            eglBase = egl
            val peerFactory = PeerConnectionFactory.builder()
                .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
                .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
                .createPeerConnectionFactory()
            factory = peerFactory
            val config = PeerConnection.RTCConfiguration(iceServers()).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            }
            peerConnection = peerFactory.createPeerConnection(config, peerObserver)
                ?: error("PeerConnection creation failed")
            // Setup must complete promptly; a half-open session never lingers.
            scope.launch {
                delay(RemoteControlLimits.SETUP_TIMEOUT_MS)
                if (!closed && !connected) fail("setup_timeout")
            }
            true
        }.onFailure {
            Log.w("ManulRemoteControl", "WebRTC init failed", it)
            fail("webrtc_init_failed")
        }.getOrDefault(false)
    }

    private fun iceServers(): List<PeerConnection.IceServer> = listOf(
        PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
        PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer(),
    )

    private fun captureSize(): Pair<Int, Int> {
        val windowManager = context.getSystemService(WindowManager::class.java)
        val (rawWidth, rawHeight) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && windowManager != null) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            @Suppress("DEPRECATION")
            val metrics = DisplayMetrics().also { windowManager?.defaultDisplay?.getRealMetrics(it) }
            metrics.widthPixels to metrics.heightPixels
        }
        val width = rawWidth.coerceAtLeast(320)
        val height = rawHeight.coerceAtLeast(320)
        val scale = if (width > RemoteControlLimits.CAPTURE_MAX_WIDTH) {
            RemoteControlLimits.CAPTURE_MAX_WIDTH.toFloat() / width
        } else 1f
        fun even(value: Float): Int = (value.toInt() / 2 * 2).coerceAtLeast(2)
        return even(width * scale) to even(height * scale)
    }

    private fun startSignalPolling() {
        val peerRole = if (role == "MANAGED") "ADMIN" else "MANAGED"
        signalJob = scope.launch {
            while (isActive && !closed && !connected) {
                runCatching {
                    val signals = signaling.fetchSignals(sessionId, peerRole, lastSignalId)
                    for (index in 0 until signals.length()) {
                        val signal = signals.optJSONObject(index) ?: continue
                        lastSignalId = lastSignalId.coerceAtLeast(signal.optLong("id", 0L))
                        handleSignal(signal.optString("kind"), signal.optJSONObject("payload") ?: JSONObject())
                    }
                }.onFailure {
                    Log.w("ManulRemoteControl", "Signaling poll failed", it)
                }
                delay(RemoteControlLimits.SIGNAL_POLL_MS)
            }
            // Connected (or closed): signaling polling stops for good. End and
            // liveness now travel over the data channel / ICE state.
        }
    }

    private fun handleSignal(kind: String, payload: JSONObject) {
        val pc = peerConnection ?: return
        when (kind) {
            "OFFER" -> {
                if (role != "ADMIN") return
                val sdp = payload.optString("sdp").takeIf { it.isNotBlank() } ?: return
                pc.setRemoteDescription(setSdpObserver {
                    remoteDescriptionSet = true
                    flushPendingIce()
                    pc.createAnswer(createSdpObserver { answer ->
                        pc.setLocalDescription(setSdpObserver { }, answer)
                        scope.launch {
                            runCatching {
                                signaling.sendSignal(
                                    sessionId, role, "ANSWER",
                                    JSONObject().put("sdp", answer.description),
                                )
                            }.onFailure { fail("signaling_failed") }
                        }
                    }, MediaConstraints())
                }, SessionDescription(SessionDescription.Type.OFFER, sdp))
            }
            "ANSWER" -> {
                if (role != "MANAGED") return
                val sdp = payload.optString("sdp").takeIf { it.isNotBlank() } ?: return
                pc.setRemoteDescription(setSdpObserver {
                    remoteDescriptionSet = true
                    flushPendingIce()
                }, SessionDescription(SessionDescription.Type.ANSWER, sdp))
            }
            "ICE" -> {
                val candidate = IceCandidate(
                    payload.optString("sdp_mid").takeIf { it.isNotBlank() },
                    payload.optInt("sdp_mline_index", 0),
                    payload.optString("candidate"),
                )
                if (candidate.sdp.isBlank()) return
                if (remoteDescriptionSet) pc.addIceCandidate(candidate) else pendingIce.add(candidate)
            }
            "END" -> if (!connected) fail("peer_ended")
        }
    }

    private fun flushPendingIce() {
        val pc = peerConnection ?: return
        pendingIce.forEach { pc.addIceCandidate(it) }
        pendingIce.clear()
    }

    private fun observeDataChannel(channel: DataChannel) {
        channel.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) = Unit
            override fun onStateChange() = Unit
            override fun onMessage(buffer: DataChannel.Buffer) {
                val bytes = ByteArray(buffer.data.remaining())
                buffer.data.get(bytes)
                val message = runCatching { JSONObject(String(bytes, Charsets.UTF_8)) }.getOrNull() ?: return
                // Rate-limit input so a misbehaving peer cannot flood gestures.
                if (message.optString("type") in setOf("tap", "long_press", "swipe", "global")) {
                    val now = System.currentTimeMillis()
                    if (now - lastInputAtMs < 50L) return
                    lastInputAtMs = now
                }
                onControlMessage(message)
            }
        })
    }

    private val peerObserver = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
            when (state) {
                PeerConnection.IceConnectionState.CONNECTED,
                PeerConnection.IceConnectionState.COMPLETED,
                -> if (!connected) {
                    connected = true
                    signalJob?.cancel()
                    onConnected()
                }
                PeerConnection.IceConnectionState.DISCONNECTED -> {
                    // Brief network blips may recover; give ICE a grace period.
                    scope.launch {
                        delay(15_000L)
                        if (!closed && peerConnection?.iceConnectionState() ==
                            PeerConnection.IceConnectionState.DISCONNECTED
                        ) fail("ice_disconnected")
                    }
                }
                PeerConnection.IceConnectionState.FAILED,
                PeerConnection.IceConnectionState.CLOSED,
                -> if (!closed) fail("ice_${state.name.lowercase()}")
                else -> Unit
            }
        }

        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
        override fun onIceCandidate(candidate: IceCandidate) {
            scope.launch {
                runCatching {
                    signaling.sendSignal(
                        sessionId, role, "ICE",
                        JSONObject()
                            .put("sdp_mid", candidate.sdpMid ?: "")
                            .put("sdp_mline_index", candidate.sdpMLineIndex)
                            .put("candidate", candidate.sdp),
                    )
                }
            }
        }

        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
        override fun onAddStream(stream: MediaStream) = Unit
        override fun onRemoveStream(stream: MediaStream) = Unit
        override fun onDataChannel(channel: DataChannel) {
            dataChannel = channel
            observeDataChannel(channel)
        }

        override fun onRenegotiationNeeded() = Unit
        override fun onAddTrack(receiver: RtpReceiver, streams: Array<out MediaStream>) = Unit
        override fun onTrack(transceiver: RtpTransceiver) {
            val track = transceiver.receiver.track() as? VideoTrack ?: return
            track.setEnabled(true)
            onRemoteVideoTrack(track)
        }
    }

    private fun setSdpObserver(onSuccess: () -> Unit): SdpObserver =
        object : SdpObserver {
            override fun onCreateSuccess(description: SessionDescription) = Unit
            override fun onSetSuccess() = onSuccess()
            override fun onCreateFailure(error: String) {
                Log.w("ManulRemoteControl", "SDP create failed: $error")
                fail("sdp_failed")
            }

            override fun onSetFailure(error: String) {
                Log.w("ManulRemoteControl", "SDP set failed: $error")
                fail("sdp_failed")
            }
        }

    private fun createSdpObserver(onSuccess: (SessionDescription) -> Unit): SdpObserver =
        object : SdpObserver {
            override fun onCreateSuccess(description: SessionDescription) {
                onSuccess(description)
            }

            override fun onSetSuccess() = Unit

            override fun onCreateFailure(error: String) {
                Log.w("ManulRemoteControl", "SDP create failed: $error")
                fail("sdp_failed")
            }

            override fun onSetFailure(error: String) {
                Log.w("ManulRemoteControl", "SDP set failed: $error")
                fail("sdp_failed")
            }
        }

    companion object {
        @Volatile private var factoryInitialized = false

        private fun ensureFactoryInitialized(context: Context) {
            if (factoryInitialized) return
            synchronized(this) {
                if (factoryInitialized) return
                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions
                        .builder(context.applicationContext)
                        .createInitializationOptions(),
                )
                factoryInitialized = true
            }
        }
    }
}
