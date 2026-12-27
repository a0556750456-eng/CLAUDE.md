package com.manul.lock.security.nfc

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom

/**
 * Server-side verification of an NTAG 424 DNA SUN tap.
 *
 * The server is the only party that can verify a tag: it holds the AES-128
 * SDM keys, decrypts the PICC data, checks the CMAC, enforces a strictly
 * increasing SDM read counter per tag (anti-replay / anti-clone), checks the
 * tag is enrolled and not revoked, and only then issues a short-lived,
 * single-scope session grant bound to [NfcVerifyRequest.nonce] and the
 * enrolled device. See docs/NFC_NTAG424_SUN.md for the full contract.
 *
 * Until that server exists, [UnconfiguredNfcSunVerifier] fails closed:
 * no tap can open a session, and there is deliberately no local/UID/static
 * fallback.
 */
internal data class NfcVerifyRequest(
    val payload: NfcSunPayload,
    val scope: NfcSessionScope,
    /** One-time challenge generated on-device for this tap. */
    val nonce: String,
    /** Enrolled managed-device id (Supabase remote device id), if paired. */
    val deviceId: String,
    val appVersion: String,
) {
    override fun toString(): String =
        "NfcVerifyRequest(scope=$scope, redacted)"
}

internal sealed interface NfcVerifyResult {
    data class Granted(val grant: NfcSessionGrant) : NfcVerifyResult
    data class Rejected(val reason: NfcRejection) : NfcVerifyResult
}

internal fun interface NfcSunVerifier {
    suspend fun verify(request: NfcVerifyRequest): NfcVerifyResult
}

/** Default until a verifier endpoint is deployed: always refuse. */
internal object UnconfiguredNfcSunVerifier : NfcSunVerifier {
    override suspend fun verify(request: NfcVerifyRequest): NfcVerifyResult =
        NfcVerifyResult.Rejected(NfcRejection.SERVER_NOT_CONFIGURED)
}

internal object NfcChallenge {
    private val random = SecureRandom()

    /** 32 random bytes, hex. Fresh for every tap; never reused. */
    fun newNonce(): String =
        ByteArray(32).also(random::nextBytes)
            .joinToString("") { "%02X".format(it) }
}

/**
 * HTTPS verifier client. [endpointUrl] comes from BuildConfig
 * (MANUL_NFC_SUN_VERIFY_URL) so it cannot be repointed at runtime from
 * preferences; blank or non-HTTPS means "not configured" and fails closed.
 *
 * [authTokenProvider] supplies the signed-in user's JWT (e.g. Supabase)
 * when the endpoint requires it; the publishable/anon key alone must never
 * be enough for the server to issue a grant.
 */
internal class HttpsNfcSunVerifier(
    private val endpointUrl: String,
    private val authTokenProvider: suspend () -> String? = { null },
) : NfcSunVerifier {

    val isConfigured: Boolean
        get() {
            if (!endpointUrl.startsWith("https://", ignoreCase = true)) return false
            val uri = runCatching { java.net.URI(endpointUrl) }.getOrNull() ?: return false
            // No userinfo/fragment tricks, and a real host is required.
            return !uri.host.isNullOrBlank() && uri.userInfo == null && uri.fragment == null
        }

    override suspend fun verify(request: NfcVerifyRequest): NfcVerifyResult {
        if (!isConfigured) {
            return NfcVerifyResult.Rejected(NfcRejection.SERVER_NOT_CONFIGURED)
        }
        val jwt = runCatching { authTokenProvider() }.getOrNull()
        return withContext(Dispatchers.IO) {
            runCatching { postVerify(request, jwt) }
                .getOrElse { NfcVerifyResult.Rejected(NfcRejection.SERVER_UNREACHABLE) }
        }
    }

    private fun postVerify(request: NfcVerifyRequest, providedJwt: String?): NfcVerifyResult {
        // A signed-in user JWT is mandatory. The publishable/anon key
        // alone must never be enough to ask the server for a grant, so
        // without a JWT we fail closed before any network call.
        val jwt = providedJwt?.trim().orEmpty()
        if (jwt.isBlank() || jwt.length > MAX_TOKEN_LENGTH ||
            request.deviceId.isBlank() || request.deviceId.length > 128 ||
            request.nonce.length != 64 || request.appVersion.length > 64
        ) {
            return NfcVerifyResult.Rejected(NfcRejection.SERVER_NOT_CONFIGURED)
        }
        val body = JSONObject()
            .put("picc_data", request.payload.piccDataHex)
            .put("cmac", request.payload.cmacHex)
            .put("enc", request.payload.encFileDataHex ?: JSONObject.NULL)
            .put("scope", request.scope.wireName)
            .put("nonce", request.nonce)
            .put("device_id", request.deviceId)
            .put("app_version", request.appVersion)
            .toString()

        val connection = com.manul.lock.PermanentHttps.open(endpointUrl)
        return try {
            connection.requestMethod = "POST"
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            // A redirect must never downgrade or repoint a verify request.
            connection.instanceFollowRedirects = false
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("apikey", com.manul.lock.BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            connection.setRequestProperty("Authorization", "Bearer $jwt")
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            val status = connection.responseCode
            // Capped read: a grant response is a few hundred bytes; an
            // unbounded readText() lets a broken/hostile endpoint stream
            // the app out of memory.
            val responseText = runCatching {
                val stream = if (status in 200..299) {
                    connection.inputStream
                } else {
                    connection.errorStream
                } ?: return@runCatching ""
                stream.use { input ->
                    val buffer = ByteArray(MAX_RESPONSE_BYTES + 1)
                    var total = 0
                    while (total < buffer.size) {
                        val read = input.read(buffer, total, buffer.size - total)
                        if (read < 0) break
                        total += read
                    }
                    if (total > MAX_RESPONSE_BYTES) "" else String(buffer, 0, total, Charsets.UTF_8)
                }
            }.getOrNull().orEmpty()

            if (status !in 200..299) {
                // 401/403/409 (replay)/422 etc. are all a plain refusal;
                // the UI must not reveal which check failed.
                return NfcVerifyResult.Rejected(
                    if (status in 400..499) NfcRejection.SERVER_REJECTED
                    else NfcRejection.SERVER_UNREACHABLE,
                )
            }

            val json = runCatching { JSONObject(responseText) }.getOrNull()
                ?: return NfcVerifyResult.Rejected(NfcRejection.SERVER_UNREACHABLE)
            val scope = NfcSessionScope.entries.firstOrNull {
                it.wireName == json.optString("scope")
            } ?: return NfcVerifyResult.Rejected(NfcRejection.INVALID_GRANT)
            val grant = NfcSessionGrant(
                sessionId = json.optString("session_id"),
                scope = scope,
                issuedAtEpochMs = json.optLong("issued_at", 0L),
                expiresAtEpochMs = json.optLong("expires_at", 0L),
                nonce = json.optString("nonce"),
            )
            NfcVerifyResult.Granted(grant)
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val TIMEOUT_MS = 10_000
        const val MAX_RESPONSE_BYTES = 16_384
        const val MAX_TOKEN_LENGTH = 8_192
    }
}
