package com.manul.lock.security.nfc

/**
 * NTAG 424 DNA Secure Unique NFC (SUN) model.
 *
 * Security invariants (do not weaken):
 * - Only a dynamic SUN payload is ever accepted: AES-encrypted PICC data
 *   (UID + SDM read counter) plus the SDM CMAC, as mirrored by the tag into
 *   its NDEF URI on every tap.
 * - A bare UID, a static NDEF text/URL record, a fixed code, or any other
 *   tag technology is rejected. A UID is public and cloneable; it is never
 *   an identity and is never sent to the server as one.
 * - The AES keys (SDM meta / MAC / file-data keys) live ONLY on the server.
 *   This app holds no tag key and therefore cannot verify a tag by itself;
 *   it forwards the SUN payload to the server verifier and trusts only the
 *   short-lived session grant the server returns.
 * - SUN payloads are bearer-like until the server burns the read counter:
 *   never log them, never persist them, never put them in analytics.
 */

/** What a granted NFC session may be used for. One scope per grant. */
internal enum class NfcSessionScope(val wireName: String) {
    ADMIN_SETTINGS("admin_settings"),
    KIOSK_EXIT("kiosk_exit"),
    APP_LOCK("app_lock"),
}

/** Why a tap was refused before/without a server grant. */
internal enum class NfcRejection {
    /** No NFC hardware, or NFC is switched off. */
    NFC_UNAVAILABLE,

    /** Not an ISO-DEP / NDEF Type-4 tag (e.g. MIFARE Classic, Ultralight). */
    UNSUPPORTED_TAG,

    /** Tag has no readable NDEF message. */
    NO_NDEF,

    /**
     * Static content: plain text, a fixed URL/code, or a URI without the
     * dynamic SUN parameters. This is the cloneable case and is always
     * refused, even if the value "looks right".
     */
    STATIC_CONTENT,

    /** SUN parameters present but malformed (length/hex/duplicates). */
    MALFORMED_SUN,

    /** No server verifier is configured yet; fail closed. */
    SERVER_NOT_CONFIGURED,

    /** Server refused the tap (bad CMAC, replayed counter, unknown or
     *  revoked tag, device not enrolled, rate limit, ...). */
    SERVER_REJECTED,

    /** Server unreachable / timed out / non-HTTPS / bad response. */
    SERVER_UNREACHABLE,

    /** Grant did not match the challenge nonce/scope or exceeded the TTL cap. */
    INVALID_GRANT,
}

/**
 * One dynamic SUN read. [piccDataHex] is the AES-128-CBC encrypted PICC data
 * (16 bytes: tag byte + 7-byte UID + 3-byte SDM read counter + padding),
 * [cmacHex] is the truncated 8-byte SDM CMAC, [encFileDataHex] is the
 * optional AES-encrypted mirrored file data. All hex, uppercase-normalized.
 * The plaintext UID/counter are known only to the server after decryption.
 */
internal data class NfcSunPayload(
    val piccDataHex: String,
    val cmacHex: String,
    val encFileDataHex: String?,
) {
    // Never let a payload leak into logs via toString().
    override fun toString(): String = "NfcSunPayload(redacted)"
}

internal sealed interface NfcSunParseResult {
    data class Ok(val payload: NfcSunPayload) : NfcSunParseResult
    data class Rejected(val reason: NfcRejection) : NfcSunParseResult
}

internal object NfcSunParser {
    // NTAG 424 DNA SUN sizes: encrypted PICC data is one AES block,
    // the SDM MAC is truncated to 8 bytes.
    private const val PICC_DATA_HEX_LENGTH = 32
    private const val CMAC_HEX_LENGTH = 16
    private const val MAX_ENC_HEX_LENGTH = 512
    private const val MAX_URI_LENGTH = 2_048
    private val HEX = Regex("^[0-9A-Fa-f]+$")

    /**
     * Parses the URI mirrored by the tag, e.g.
     * `https://verify.example/nfc?picc_data=<32 hex>&cmac=<16 hex>`
     * (optionally `&enc=<hex>` for mirrored file data).
     *
     * Anything without both dynamic parameters is [NfcRejection.STATIC_CONTENT]:
     * a fixed URL or code is cloneable and must never unlock anything.
     */
    fun parseMirroredUri(uri: String): NfcSunParseResult {
        if (uri.length > MAX_URI_LENGTH) {
            return NfcSunParseResult.Rejected(NfcRejection.MALFORMED_SUN)
        }
        val query = uri.substringAfter('?', missingDelimiterValue = "")
        if (query.isBlank()) return NfcSunParseResult.Rejected(NfcRejection.STATIC_CONTENT)

        val params = mutableMapOf<String, String>()
        for (pair in query.split('&')) {
            if (pair.isBlank()) continue
            val name = pair.substringBefore('=').trim().lowercase()
            val value = pair.substringAfter('=', missingDelimiterValue = "").trim()
            if (name.isEmpty()) continue
            // Any duplicated parameter is ambiguous: refuse rather than guess.
            if (params.put(name, value) != null) {
                return NfcSunParseResult.Rejected(NfcRejection.MALFORMED_SUN)
            }
        }

        val piccData = params["picc_data"]
        val cmac = params["cmac"]
        if (piccData.isNullOrBlank() || cmac.isNullOrBlank()) {
            return NfcSunParseResult.Rejected(NfcRejection.STATIC_CONTENT)
        }
        if (!isHexOfLength(piccData, PICC_DATA_HEX_LENGTH) ||
            !isHexOfLength(cmac, CMAC_HEX_LENGTH)
        ) {
            return NfcSunParseResult.Rejected(NfcRejection.MALFORMED_SUN)
        }

        val enc = params["enc"]?.takeIf { it.isNotBlank() }
        if (enc != null &&
            (enc.length > MAX_ENC_HEX_LENGTH || enc.length % 32 != 0 || !HEX.matches(enc))
        ) {
            return NfcSunParseResult.Rejected(NfcRejection.MALFORMED_SUN)
        }

        return NfcSunParseResult.Ok(
            NfcSunPayload(
                piccDataHex = piccData.uppercase(),
                cmacHex = cmac.uppercase(),
                encFileDataHex = enc?.uppercase(),
            ),
        )
    }

    private fun isHexOfLength(value: String, length: Int): Boolean =
        value.length == length && HEX.matches(value)
}

/** A short-lived session grant issued by the server after SUN verification. */
internal data class NfcSessionGrant(
    val sessionId: String,
    val scope: NfcSessionScope,
    val issuedAtEpochMs: Long,
    val expiresAtEpochMs: Long,
    /** Must echo the one-time challenge nonce sent with the verify request,
     *  binding this grant to this tap on this device (no grant replay). */
    val nonce: String,
) {
    override fun toString(): String =
        "NfcSessionGrant(scope=$scope, expiresAtEpochMs=$expiresAtEpochMs, redacted)"
}
