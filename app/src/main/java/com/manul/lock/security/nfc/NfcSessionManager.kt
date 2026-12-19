package com.manul.lock.security.nfc

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest

/**
 * Holds at most one NFC-granted session, in memory only.
 *
 * - Never persisted: process death, reboot, or [clear] ends the session.
 * - Hard TTL cap: even if the server asks for longer, a grant longer than
 *   [MAX_TTL_MS] is refused outright (not silently extended/truncated).
 * - Expiry is tracked on the monotonic clock, so changing the wall clock
 *   cannot stretch a session.
 * - A grant is accepted only for the exact challenge nonce and scope of the
 *   tap that requested it.
 * - [consume] makes a session single-use for sensitive gates; [isActive]
 *   is for showing status. Gates (password/kiosk exit) should call
 *   [consume] with their scope instead of trusting any stored flag.
 */
internal class NfcSessionManager(
    private val wallClockMs: () -> Long = System::currentTimeMillis,
    private val elapsedClockMs: () -> Long = SystemClock::elapsedRealtime,
) {
    internal data class ActiveSession(
        val grant: NfcSessionGrant,
        val deadlineElapsedMs: Long,
    )

    private val _active = MutableStateFlow<ActiveSession?>(null)
    val active: StateFlow<ActiveSession?> = _active.asStateFlow()

    /** Validates [grant] against this tap's challenge; stores it if valid. */
    @Synchronized
    fun accept(
        grant: NfcSessionGrant,
        expectedNonce: String,
        expectedScope: NfcSessionScope,
    ): NfcRejection? {
        val now = wallClockMs()
        val ttlMs = grant.expiresAtEpochMs - grant.issuedAtEpochMs
        val valid = grant.sessionId.length in 16..256 &&
            grant.scope == expectedScope &&
            constantTimeEquals(grant.nonce, expectedNonce) &&
            ttlMs in 1..MAX_TTL_MS &&
            grant.issuedAtEpochMs <= now + CLOCK_SKEW_MS &&
            grant.expiresAtEpochMs > now
        if (!valid) return NfcRejection.INVALID_GRANT
        // A live session is never silently replaced by a grant for a
        // different scope (e.g. an app-lock tap wiping an admin session,
        // or the reverse). Same-scope refresh is fine; otherwise the
        // existing session must expire or be ended explicitly first.
        val existing = _active.value
        if (existing != null && remainingMs() > 0L &&
            existing.grant.scope != expectedScope
        ) {
            return NfcRejection.INVALID_GRANT
        }

        val remainingMs = minOf(grant.expiresAtEpochMs - now, MAX_TTL_MS)
        _active.value = ActiveSession(
            grant = grant,
            deadlineElapsedMs = elapsedClockMs() + remainingMs,
        )
        return null
    }

    @Synchronized
    fun remainingMs(scope: NfcSessionScope? = null): Long {
        val session = _active.value ?: return 0L
        if (scope != null && session.grant.scope != scope) return 0L
        val remaining = session.deadlineElapsedMs - elapsedClockMs()
        if (remaining <= 0L) {
            _active.value = null
            return 0L
        }
        return remaining
    }

    fun isActive(scope: NfcSessionScope): Boolean = remainingMs(scope) > 0L

    /** Single-use check for a sensitive gate: true at most once per grant. */
    @Synchronized
    fun consume(scope: NfcSessionScope): Boolean {
        if (remainingMs(scope) <= 0L) return false
        _active.value = null
        return true
    }

    @Synchronized
    fun clear() {
        _active.value = null
    }

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

    internal companion object {
        /** Sessions are minutes, not hours: 5-minute hard cap. */
        const val MAX_TTL_MS = 5 * 60_000L
        const val CLOCK_SKEW_MS = 30_000L

        /** The one process-wide session holder. */
        val shared: NfcSessionManager by lazy { NfcSessionManager() }
    }
}
