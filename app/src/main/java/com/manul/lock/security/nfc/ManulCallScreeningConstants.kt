package com.manul.lock.security.nfc

/**
 * Same call-screening / forced-answer keys and limits as in
 * com.manul.lock (ManulCallScreeningConstants.kt / QrGateUi.kt),
 * declared in this package too so unqualified references from NFC
 * code resolve without an import. Values must stay identical across
 * packages. The keys alone grant nothing: a consumer must still
 * verify whatever credential or session the intent belongs to,
 * exactly like the QR/NFC gate extras, and strip the extras so they
 * cannot linger or be replayed.
 *
 * Note: NfcSunVerifier keeps its own private companion TIMEOUT_MS
 * (10_000, Int, for socket timeouts); inside that class the companion
 * member wins over this top-level Long, so its behavior is unchanged.
 */

/** Intent-extra key asking a gate/consent flow to force an answer. */
const val EXTRA_FORCE_ANSWER = "com.manul.lock.extra.FORCE_ANSWER"

/** Intent-extra key carrying the answer text for a forced answer. */
const val ANSWER_TEXT = "com.manul.lock.extra.ANSWER_TEXT"

/**
 * How long the screening flow may wait for an answer before giving up.
 * Android expects a CallScreeningService to respond within a few
 * seconds, so this stays below that window.
 */
const val TIMEOUT_MS = 4_000L

/** Qualified access to the call-screening keys/limits. */
object ManulCallScreeningConstants {
    const val EXTRA_FORCE_ANSWER = "com.manul.lock.extra.FORCE_ANSWER"
    const val ANSWER_TEXT = "com.manul.lock.extra.ANSWER_TEXT"
    const val TIMEOUT_MS = 4_000L
}
