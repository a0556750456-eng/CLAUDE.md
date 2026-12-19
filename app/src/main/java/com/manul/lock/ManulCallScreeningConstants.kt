package com.manul.lock

/**
 * Shared keys/limits for the call-screening / forced-answer flow.
 *
 * [EXTRA_FORCE_ANSWER] itself is declared once as a top-level constant
 * in QrGateUi.kt (same package, so it resolves unqualified here and in
 * ManulCallScreeningService); it is repeated inside
 * [ManulCallScreeningConstants] for qualified access. The key alone
 * grants nothing: a consumer must still verify whatever credential or
 * session the intent belongs to, exactly like the QR/NFC gate extras,
 * and strip the extra so it cannot linger or be replayed.
 */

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
