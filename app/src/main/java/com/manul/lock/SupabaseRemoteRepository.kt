package com.manul.lock

import android.content.SharedPreferences
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Base64

/**
 * Basic address validation for the remote-management account form.
 * Ownership is verified separately by Supabase email confirmation.
 */
internal fun isValidRemoteEmailAddress(value: String): Boolean {
    val email = value.trim()
    if (email.length !in 3..254 || email.count { it == '@' } != 1 || email.contains("..")) {
        return false
    }
    val parts = email.split('@', limit = 2)
    val local = parts[0]
    val domain = parts[1]
    if (local.isBlank() || local.length > 64 || local.startsWith('.') || local.endsWith('.')) {
        return false
    }
    if (domain.length !in 3..253 || !domain.contains('.')) return false
    val labels = domain.split('.')
    if (labels.any { label ->
            label.isEmpty() || label.length > 63 ||
                !label.first().isLetterOrDigit() || !label.last().isLetterOrDigit() ||
                label.any { !it.isLetterOrDigit() && it != '-' }
        }) return false
    if (labels.last().length < 2 || labels.last().none { it.isLetter() }) return false
    return local.all { it.isLetterOrDigit() || it in ".!#$%&'*+/=?^`{|}~-" }
}

/**
 * The manager access request row was created, but the email notification to the
 * Root Admin failed. Carries the created [requestId] so the UI can offer a
 * notification retry for that same request instead of creating a duplicate.
 */
internal class ManagerNotificationException(
    val requestId: String,
    cause: Throwable,
) : Exception(
    "הבקשה נוצרה ונשמרה, אבל שליחת המייל למנהל הראשי נכשלה" +
        (cause.message?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: ".") +
        " / The request was created and saved, but emailing the Root Admin failed" +
        (cause.message?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: "."),
    cause,
)

/**
 * Parses a PostgREST response body. Scalar RPCs (text/boolean) return a
 * JSON scalar such as `"12345678901234567890"` or `true`; the quotes are
 * part of the JSON encoding, not of the value. Returning the raw body
 * made the 20-digit device code 22 characters long, so it was silently
 * rejected and never shown, and pairing resolved to a quoted device id
 * that matches no device.
 */
internal fun parseSupabaseResponseBody(raw: String): Any {
    val trimmed = raw.trim()
    return when {
        trimmed.isBlank() -> JSONObject()
        trimmed.startsWith("[") -> JSONArray(trimmed)
        trimmed.startsWith("{") -> JSONObject(trimmed)
        trimmed.startsWith("\"") ->
            runCatching { JSONArray("[$trimmed]").getString(0) }.getOrDefault(trimmed)
        else -> trimmed
    }
}

/** Session can no longer be refreshed; UI must ask the user to sign in again. */
internal class SupabaseSessionExpiredException : IllegalStateException(
    "ההתחברות פגה. יש להתחבר מחדש לחשבון הניהול מרחוק.",
)

internal class SupabaseHttpException(
    val statusCode: Int,
    val detail: String,
) : IllegalStateException(detail.ifBlank { "Supabase HTTP $statusCode" })

/** Expiry (epoch seconds) from a JWT payload, without trusting it for auth. */
internal fun supabaseJwtExpiresAtSeconds(token: String): Long? {
    val parts = token.trim().split('.')
    if (parts.size != 3) return null
    return runCatching {
        val payload = String(Base64.getUrlDecoder().decode(parts[1]), Charsets.UTF_8)
        JSONObject(payload).optLong("exp", 0L).takeIf { it > 0L }
    }.getOrNull()
}

internal fun isSupabaseAccessTokenExpiring(
    token: String,
    nowEpochSeconds: Long = System.currentTimeMillis() / 1000L,
    skewSeconds: Long = 120L,
): Boolean {
    val expiresAt = supabaseJwtExpiresAtSeconds(token) ?: return false
    return expiresAt <= nowEpochSeconds + skewSeconds
}

internal fun isSupabaseSessionExpiredError(statusCode: Int, detail: String): Boolean {
    // A bare 401 is not proof the session expired: RLS, a wrong
    // apikey or a permission denial also return 401, and treating
    // those as expiry cleared a still-valid session. Only an
    // explicit JWT/PostgREST auth error counts.
    if (statusCode != 401 && statusCode != 403) return false
    val text = detail.lowercase()
    return "pgrst303" in text ||
        "jwt expired" in text ||
        "token is expired" in text ||
        "invalid jwt" in text ||
        "invalid token" in text
}

internal fun isSupabaseRefreshTokenRejected(statusCode: Int, detail: String): Boolean {
    val text = detail.lowercase()
    return statusCode in setOf(400, 401, 403) && (
        "refresh token" in text ||
            "invalid_grant" in text ||
            "session_not_found" in text ||
            "session not found" in text
        )
}

internal fun supabaseAuthErrorMessage(detail: String): String? {
    val text = detail.lowercase()
    return when {
        "invalid login credentials" in text ->
            "המייל או הסיסמה אינם נכונים. יש לבדוק ולנסות שוב."
        "email not confirmed" in text ->
            "המייל עדיין לא אומת. יש לאשר את הודעת האימות ואז להתחבר."
        "user already registered" in text || "already been registered" in text ->
            "כבר קיים חשבון עם המייל הזה. יש להתחבר במקום ליצור חשבון חדש."
        "password should be" in text || "weak password" in text ->
            "הסיסמה חלשה מדי. יש לבחור סיסמה ארוכה יותר."
        "rate limit" in text || "too many requests" in text ->
            "נעשו יותר מדי ניסיונות. יש להמתין מעט ולנסות שוב."
        else -> null
    }
}

/**
 * Small first-party Supabase Auth + PostgREST client.
 * Uses only the publishable key and the signed-in user's access token.
 * No service_role/secret key is ever accepted by this class.
 */
/** Longest flexible unlock a managed device may request / a manager may grant. */
internal const val MAX_UNLOCK_MINUTES = 24 * 60

internal class SupabaseRemoteRepository(
    private val preferences: SharedPreferences,
) {
    private val baseUrl get() = SupabaseRemoteConfig.projectUrl
    private val publishableKey get() = preferences.getString(KEY_PUBLISHABLE_KEY, "").orEmpty().ifBlank { SupabaseRemoteConfig.publishableKey }
    private val isConfigured get() = baseUrl.startsWith("https://") && baseUrl.endsWith(".supabase.co") && publishableKey.startsWith("sb_publishable_")
    val userId get() = preferences.getString(KEY_USER_ID, "").orEmpty()
    val accessToken get() = preferences.getString(KEY_ACCESS_TOKEN, "").orEmpty()
    val isSignedIn get() = userId.isNotBlank() && accessToken.isNotBlank()

    /** Request whose Root Admin email still needs a retry, if any. Persisted so
     * the retry survives leaving the screen or restarting the app. */
    val pendingManagerNotificationRequestId
        get() = preferences.getString(KEY_PENDING_MANAGER_NOTIFICATION_REQUEST_ID, "").orEmpty()
    val pendingManagerNotificationDeviceId
        get() = preferences.getString(KEY_PENDING_MANAGER_NOTIFICATION_DEVICE_ID, "").orEmpty()

    suspend fun signIn(email: String, password: String): JSONObject {
        require(isValidRemoteEmailAddress(email)) { "יש להזין כתובת דוא״ל תקינה." }
        return (request("POST", "/auth/v1/token?grant_type=password",
            JSONObject().put("email", email.trim()).put("password", password), authenticated = false) as JSONObject)
            .also(::saveSession)
    }

    suspend fun signUp(email: String, password: String, displayName: String): JSONObject {
        require(isValidRemoteEmailAddress(email)) { "יש להזין כתובת דוא״ל תקינה." }
        val result = request("POST", "/auth/v1/signup",
            JSONObject().put("email", email.trim()).put("password", password)
                .put("data", JSONObject().put("display_name", displayName.trim())),
            authenticated = false)
        val json = result as JSONObject
        val user = json.optJSONObject("user")
            ?: error("Supabase לא החזיר פרטי חשבון לאחר ההרשמה.")
        val emailAlreadyConfirmed = listOf("email_confirmed_at", "confirmed_at").any { field ->
            user.has(field) && !user.isNull(field) && user.optString(field).isNotBlank()
        }
        check(!json.has("access_token") && !emailAlreadyConfirmed) {
            "אימות דוא״ל חובה עדיין אינו מופעל בפרויקט Supabase. יש להפעיל Auth → Providers → Email → Confirm email לפני יצירת חשבונות."
        }
        return json
    }

    /**
     * Deletes this device from the server (migration 024 RPC, owner only).
     * The devices row delete cascades to approved admins, pairing and
     * manager-access requests, commands, chat, state, installed apps,
     * push tokens and NFC tags. Returns "DELETED", "NOT_REGISTERED" (this
     * phone was never registered as a device, e.g. manager-only), or
     * "OTHER_ACCOUNT" (registered to a different account, not deleted).
     * Throws with a clear message while the server migration is missing,
     * so the app never claims the device was deleted when it was not.
     */
    suspend fun deleteOwnDevice(deviceId: String): String {
        return try {
            val result = request(
                "POST",
                "/rest/v1/rpc/delete_own_device",
                JSONObject().put("_device_id", deviceId),
            )
            (result as? String)?.trim()?.takeIf { it.isNotBlank() } ?: "DELETED"
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            val message = error.message.orEmpty()
            val rpcMissing = message.contains("delete_own_device") &&
                (message.contains("Could not find") || message.contains("does not exist") ||
                    message.contains("PGRST202") || message.contains("404"))
            if (rpcMissing) {
                throw IllegalStateException(
                    "מחיקת המכשיר מהמאגר דורשת עדכון שרת שעדיין לא הוחל, ולכן לא התנתקת " +
                        "והמכשיר עדיין רשום. יש לאשר את עדכון השרת ואז לנסות שוב.",
                )
            }
            throw error
        }
    }

    suspend fun signOut() {
        runCatching { request("POST", "/auth/v1/logout", JSONObject(), authenticated = true) }
        // A pending notification retry belongs to the signed-out account; never
        // offer to resend it under a different account.
        clearSession()
        preferences.edit()
            .remove(KEY_PENDING_MANAGER_NOTIFICATION_REQUEST_ID)
            .remove(KEY_PENDING_MANAGER_NOTIFICATION_DEVICE_ID).commit()
    }

    /**
     * Refreshes the session, serialized across every repository instance
     * (screen polls + background service share the same preferences).
     * Supabase rotates the refresh token, so two concurrent refreshes with
     * the same token would make one fail and could strand the device
     * signed-out. When [staleAccessToken] no longer matches the stored
     * token, another caller already refreshed and this is a no-op success.
     */
    suspend fun refreshSession(staleAccessToken: String? = null): Boolean =
        refreshMutex.withLock {
            if (staleAccessToken != null && accessToken.isNotBlank() &&
                accessToken != staleAccessToken
            ) {
                return@withLock true
            }
            val refresh = preferences.getString(KEY_REFRESH_TOKEN, "").orEmpty()
            if (refresh.isBlank()) return@withLock false
            try {
                val result = request("POST", "/auth/v1/token?grant_type=refresh_token",
                    JSONObject().put("refresh_token", refresh), authenticated = false)
                saveSession(result as JSONObject)
                true
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: SupabaseHttpException) {
                if (isSupabaseRefreshTokenRejected(error.statusCode, error.detail)) {
                    clearSession()
                }
                false
            } catch (error: Exception) {
                false
            }
        }

    /**
     * Refreshes before the access token expires instead of waiting for a
     * server 401. A network failure while the old token is still valid is
     * not a sign-out; once it has actually expired, fail with a clear
     * Hebrew re-login message rather than a raw "JWT expired".
     */
    suspend fun ensureFreshSession() {
        val token = accessToken
        if (token.isBlank()) throw SupabaseSessionExpiredException()
        if (!isSupabaseAccessTokenExpiring(token)) return
        if (refreshSession(staleAccessToken = token)) return
        val expiresAt = supabaseJwtExpiresAtSeconds(token)
        if (expiresAt != null && expiresAt <= System.currentTimeMillis() / 1000L) {
            throw SupabaseSessionExpiredException()
        }
    }

    /** Fresh access token for direct callers such as NFC verification. */
    suspend fun freshAccessTokenOrNull(): String? =
        runCatching {
            ensureFreshSession()
            accessToken.takeIf { it.isNotBlank() }
        }.getOrNull()

    private fun clearSession() {
        // Synchronous commit: an async apply lost to process death
        // would resurrect a signed-out session on next start.
        preferences.edit()
            .remove(KEY_ACCESS_TOKEN)
            .remove(KEY_REFRESH_TOKEN)
            .remove(KEY_USER_ID)
            .remove(KEY_EXPIRES_AT)
            .commit()
    }

    suspend fun registerDevice(
        deviceId: String,
        displayName: String,
        appVersion: String,
        rootAdminAccessAllowed: Boolean,
    ) {
        require(displayName.trim().length >= 2) { "A custom registration name is required." }
        // Register through the server RPC (migration 022): it inserts a
        // new device, updates this account's own device, and refuses a
        // device already registered to a different account with a clear
        // error. A plain upsert instead dies inside RLS with
        // "new row violates row-level security policy (USING expression)"
        // because the conflict update is checked against the old owner.
        // Ownership is never transferred silently: knowing the device
        // code (which is shared for pairing) must not steal the device.
        try {
            rpc(
                "register_device",
                JSONObject().put("_device_id", deviceId)
                    .put("_display_name", displayName.trim())
                    .put("_app_version", appVersion)
                    .put("_root_admin_access_allowed", rootAdminAccessAllowed),
            )
            return
        } catch (error: Exception) {
            val message = error.message.orEmpty()
            if (message.contains("DEVICE_REGISTERED_TO_OTHER_ACCOUNT")) {
                throw IllegalStateException(
                    "המכשיר הזה כבר רשום בשרת לחשבון אחר, ולכן אי אפשר לרשום אותו לחשבון הנוכחי. " +
                        "יש להתחבר עם החשבון המקורי שאיתו המכשיר נרשם, או ליצור קוד מכשיר חדש. " +
                        "אישור מנהל או מנהל ראשי לא משנה את בעלות המכשיר.",
                )
            }
            // Older server without migration 022: fall back to the upsert
            // so registration keeps working until the migration is applied.
            val rpcMissing = message.contains("register_device") &&
                (message.contains("Could not find") || message.contains("does not exist") ||
                    message.contains("PGRST202") || message.contains("404"))
            if (!rpcMissing) throw error
        }
        val body = JSONObject().put("device_id", deviceId).put("owner_uid", userId)
            .put("display_name", displayName.trim()).put("app_version", appVersion)
            .put("display_name_is_custom", true)
            .put("root_admin_access_allowed", rootAdminAccessAllowed)
        try {
            request("POST", "/rest/v1/devices?on_conflict=device_id", body, prefer = "resolution=merge-duplicates,return=minimal")
        } catch (error: Exception) {
            if (error.message.orEmpty().contains("row-level security")) {
                throw IllegalStateException(
                    "המכשיר הזה כבר רשום בשרת לחשבון אחר, ולכן אי אפשר לרשום אותו לחשבון הנוכחי. " +
                        "יש להתחבר עם החשבון המקורי שאיתו המכשיר נרשם, או ליצור קוד מכשיר חדש.",
                )
            }
            throw error
        }
    }

    /**
     * The device's public pairing code: exactly 20 digits, unique per
     * device, assigned and collision-checked by the server (migration
     * 023, unique index on devices.numeric_code). Older installs whose
     * internal device_id contains letters keep that ID for their existing
     * relations and receive a separate numeric code. Returns null while
     * the server migration has not been applied yet.
     */
    suspend fun ensureNumericDeviceCode(deviceId: String): String? {
        return try {
            val result = request(
                "POST",
                "/rest/v1/rpc/ensure_numeric_device_code",
                JSONObject().put("_device_id", deviceId),
            )
            (result as? String)?.trim()?.takeIf { it.length == 20 && it.all(Char::isDigit) }
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            val message = error.message.orEmpty()
            val rpcMissing = message.contains("ensure_numeric_device_code") &&
                (message.contains("Could not find") || message.contains("does not exist") ||
                    message.contains("PGRST202") || message.contains("404"))
            if (rpcMissing) null else throw error
        }
    }

    /**
     * Resolves a 20-digit pairing code to the internal device_id.
     * Falls back to treating the code itself as the device_id, which is
     * correct for newer installs (their ID is already the numeric code)
     * and keeps pairing working before migration 023 is applied.
     */
    suspend fun resolveNumericDeviceCode(code: String): String {
        val trimmed = code.trim()
        require(trimmed.length == 20 && trimmed.all(Char::isDigit)) {
            "קוד המכשיר חייב להיות בדיוק 20 ספרות."
        }
        return try {
            val result = request(
                "POST",
                "/rest/v1/rpc/resolve_numeric_device_code",
                JSONObject().put("_code", trimmed),
            )
            (result as? String)?.trim()?.takeIf { it.isNotBlank() } ?: trimmed
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            val message = error.message.orEmpty()
            when {
                message.contains("DEVICE_CODE_NOT_FOUND") -> throw IllegalStateException(
                    "לא נמצא מכשיר עם הקוד הזה. יש לבדוק את 20 הספרות ולנסות שוב.",
                )
                message.contains("resolve_numeric_device_code") &&
                    (message.contains("Could not find") || message.contains("does not exist") ||
                        message.contains("PGRST202") || message.contains("404")) -> trimmed
                else -> throw error
            }
        }
    }

    /** The managed device's explicit yes/no choice for Root Admin access. */
    suspend fun deviceRootAdminAccessAllowed(deviceId: String): Boolean {
        val result = request(
            "POST",
            "/rest/v1/rpc/device_root_admin_access_allowed",
            JSONObject().put("_device_id", deviceId),
        )
        return when (result) {
            is Boolean -> result
            is String -> result.trim().equals("true", ignoreCase = true)
            else -> false
        }
    }

    /** Registers this install's FCM token so Supabase can wake it by push
     * instead of the app polling. Token is per-install, never a secret of
     * the user; the server only uses it to send a data-only wake-up. */
    suspend fun registerPushToken(token: String, deviceId: String?) {
        require(token.isNotBlank()) { "Missing FCM token." }
        rpc(
            "register_push_token",
            JSONObject().put("_token", token)
                .put("_device_id", deviceId?.takeIf { it.isNotBlank() } ?: JSONObject.NULL),
        )
    }

    suspend fun updateDeviceHeartbeat(deviceId: String, appVersion: String) {
        request("PATCH", "/rest/v1/devices?device_id=eq.${enc(deviceId)}",
            JSONObject().put("last_seen", java.time.Instant.now().toString()).put("app_version", appVersion),
            prefer = "return=minimal")
    }

    /** Root Admin layer: a manager must be approved before pairing (migration 012). */
    suspend fun createManagerAccessRequest(deviceId: String, requesterName: String): JSONObject {
        val created = request(
            "POST", "/rest/v1/manager_access_requests",
            JSONObject().put("device_id", deviceId).put("requester_uid", userId)
                .put("requester_name", requesterName).put("status", "PENDING"),
            prefer = "return=representation",
        )
        val row = (created as? JSONArray)?.optJSONObject(0) ?: (created as? JSONObject)
            ?: error("Supabase did not return the manager access request.")
        val requestId = row.optString("id").takeIf { it.isNotBlank() }
            ?: error("Supabase created a manager access request without returning its ID.")
        // Email notification is best-effort but never silent, and never a reason
        // to create a second request: on failure the created requestId is saved
        // and carried to the UI, which offers retryManagerNotification instead.
        try {
            request(
                "POST", "/functions/v1/notify-manager-request",
                JSONObject().put("requestId", requestId),
            )
        } catch (error: Exception) {
            rememberPendingManagerNotification(requestId, deviceId)
            throw ManagerNotificationException(requestId, error)
        }
        clearPendingManagerNotification(requestId)
        return row
    }

    /**
     * Resends only the Root Admin email for an already-created manager access
     * request. This never inserts a new request, so retrying cannot duplicate it.
     */
    suspend fun retryManagerNotification(requestId: String) {
        require(requestId.matches(Regex("[0-9a-fA-F-]{36}"))) { "Invalid manager access request ID." }
        try {
            request(
                "POST", "/functions/v1/notify-manager-request",
                JSONObject().put("requestId", requestId),
            )
        } catch (error: Exception) {
            // Keep the retry available (and persisted) until the email succeeds
            // or the user explicitly dismisses it.
            if (pendingManagerNotificationRequestId != requestId) {
                rememberPendingManagerNotification(requestId, pendingManagerNotificationDeviceId)
            }
            throw ManagerNotificationException(requestId, error)
        }
        clearPendingManagerNotification(requestId)
    }

    fun rememberPendingManagerNotification(requestId: String, deviceId: String) {
        preferences.edit()
            .putString(KEY_PENDING_MANAGER_NOTIFICATION_REQUEST_ID, requestId)
            .putString(KEY_PENDING_MANAGER_NOTIFICATION_DEVICE_ID, deviceId)
            .apply()
    }

    /** Clears the saved retry. With [requestId], only if it is still the saved one. */
    fun clearPendingManagerNotification(requestId: String? = null) {
        if (requestId != null && pendingManagerNotificationRequestId != requestId) return
        preferences.edit()
            .remove(KEY_PENDING_MANAGER_NOTIFICATION_REQUEST_ID)
            .remove(KEY_PENDING_MANAGER_NOTIFICATION_DEVICE_ID)
            .apply()
    }

    suspend fun myManagerAccessRequest(deviceId: String): JSONArray =
        getArrayWithOptionalExpiresAt(
            table = "manager_access_requests",
            withExpiresAt = "/rest/v1/manager_access_requests?device_id=eq.${enc(deviceId)}" +
                "&requester_uid=eq.${enc(userId)}&select=id,status,notification_status,created_at,expires_at" +
                "&order=created_at.desc&limit=1",
            withoutExpiresAt = "/rest/v1/manager_access_requests?device_id=eq.${enc(deviceId)}" +
                "&requester_uid=eq.${enc(userId)}&select=id,status,notification_status,created_at" +
                "&order=created_at.desc&limit=1",
        )

    suspend fun isRootAdmin(): Boolean {
        val result = request("POST", "/rest/v1/rpc/is_root_admin", JSONObject())
        return when (result) {
            is Boolean -> result
            is String -> result.trim().equals("true", ignoreCase = true)
            else -> false
        }
    }

    suspend fun pendingManagerRequests(): JSONArray =
        getArrayWithOptionalExpiresAt(
            table = "manager_access_requests",
            withExpiresAt = "/rest/v1/manager_access_requests?status=eq.PENDING" +
                "&select=id,device_id,requester_uid,requester_name,created_at,notification_status,expires_at" +
                "&order=created_at.asc",
            withoutExpiresAt = "/rest/v1/manager_access_requests?status=eq.PENDING" +
                "&select=id,device_id,requester_uid,requester_name,created_at,notification_status" +
                "&order=created_at.asc",
        )

    suspend fun decideManagerAccessRequest(requestId: String, approve: Boolean) {
        rpc(
            "decide_manager_access_request",
            JSONObject().put("_request_id", requestId).put("_approve", approve),
        )
    }

    suspend fun createPairingRequest(deviceId: String, adminName: String) {
        // One pending request per manager/device: re-tapping send must
        // not stack duplicates on the managed device.
        val existing = getArray(
            "/rest/v1/pairing_requests?device_id=eq.${enc(deviceId)}" +
                "&admin_uid=eq.${enc(userId)}&status=eq.PENDING&select=id&limit=1",
        )
        if (existing.length() > 0) return
        try {
            request("POST", "/rest/v1/pairing_requests",
                JSONObject().put("device_id", deviceId).put("admin_uid", userId)
                    .put("admin_name", adminName).put("status", "PENDING"),
                prefer = "return=minimal")
        } catch (error: SupabaseHttpException) {
            // 42501 here is a server policy rejection, not a wrong
            // device code. Migrations 025+026 are applied, so do not
            // blame a missing migration; keep the server detail for
            // diagnosis instead of the raw RLS text alone.
            if (error.statusCode == 403 || "42501" in error.detail ||
                "row-level security" in error.detail
            ) {
                throw IllegalStateException(
                    "השרת חסם את בקשת הצימוד. ודא שהשם שהזנת הוא לפחות " +
                        "שתי אותיות ושהמכשיר המנוהל רשום, ונסה שוב. " +
                        "אם זה חוזר, שלח לוג שגיאות. (${error.detail})",
                    error,
                )
            }
            throw error
        }
    }

    suspend fun pairingRequests(deviceId: String): JSONArray =
        getArray("/rest/v1/pairing_requests?device_id=eq.${enc(deviceId)}&status=eq.PENDING&select=*")

    suspend fun decidePairing(requestId: String, approve: Boolean) {
        rpc("approve_pairing_request", JSONObject().put("_request_id", requestId).put("_approve", approve))
    }

    suspend fun approvedDevices(): JSONArray =
        getArrayWithOptionalExpiresAt(
            table = "approved_admins",
            withExpiresAt = "/rest/v1/approved_admins?admin_uid=eq.${enc(userId)}&select=device_id,admin_name,expires_at,devices(device_id,display_name,app_version,last_seen,device_state(state,state_version,updated_at))",
            withoutExpiresAt = "/rest/v1/approved_admins?admin_uid=eq.${enc(userId)}&select=device_id,admin_name,devices(device_id,display_name,app_version,last_seen,device_state(state,state_version,updated_at))",
        )

    suspend fun approvedAdmins(deviceId: String): JSONArray =
        getArrayWithOptionalExpiresAt(
            table = "approved_admins",
            withExpiresAt = "/rest/v1/approved_admins?device_id=eq.${enc(deviceId)}&select=device_id,admin_uid,admin_name,expires_at&order=created_at.asc",
            withoutExpiresAt = "/rest/v1/approved_admins?device_id=eq.${enc(deviceId)}&select=device_id,admin_uid,admin_name&order=created_at.asc",
        )

    suspend fun removeApprovedAdmin(deviceId: String, adminUid: String) {
        rpc("revoke_approved_admin", JSONObject()
            .put("_device_id", deviceId)
            .put("_admin_uid", adminUid))
    }

    /**
     * Deletes one managed device from this manager's list by revoking only
     * this manager's approved-admin link. The server RPC also cancels this
     * manager's pending/processing commands for that device and cancels the
     * approved manager-access request, so re-adding the device needs a fresh
     * approval/pairing flow. It does not erase the managed phone, delete the
     * device record, or revoke any other manager.
     */
    suspend fun deleteManagedDevice(deviceId: String) {
        require(deviceId.isNotBlank()) { "Missing managed device id" }
        require(userId.isNotBlank()) { "Authentication required" }
        removeApprovedAdmin(deviceId, userId)
    }

    suspend fun device(deviceId: String): JSONArray =
        getArray("/rest/v1/devices?device_id=eq.${enc(deviceId)}&select=*")

    suspend fun state(deviceId: String): JSONArray =
        getArray("/rest/v1/device_state?device_id=eq.${enc(deviceId)}&select=*")

    suspend fun saveState(deviceId: String, state: JSONObject, version: Long) {
        request("POST", "/rest/v1/device_state?on_conflict=device_id",
            JSONObject().put("device_id", deviceId).put("state", state).put("state_version", version)
                .put("updated_at", java.time.Instant.now().toString()),
            prefer = "resolution=merge-duplicates,return=minimal")
    }

    suspend fun installedApps(deviceId: String): JSONArray =
        getArray("/rest/v1/installed_apps?device_id=eq.${enc(deviceId)}&select=*&order=app_name.asc")

    suspend fun replaceInstalledApps(deviceId: String, apps: JSONArray) {
        // The database RPC performs an atomic upsert/prune and preserves hidden or
        // suspended apps that Android may omit from the next PackageManager scan.
        request(
            "POST",
            "/rest/v1/rpc/sync_installed_apps_snapshot",
            JSONObject().put("_device_id", deviceId).put("_apps", apps),
            prefer = "return=minimal",
        )
    }

    suspend fun updateInstalledAppState(
        deviceId: String,
        packageName: String,
        appName: String,
        isHidden: Boolean,
        isDisabled: Boolean,
    ) {
        request(
            "PATCH",
            "/rest/v1/installed_apps?device_id=eq.${enc(deviceId)}&package_name=eq.${enc(packageName)}",
            JSONObject()
                .put("app_name", appName)
                .put("is_hidden", isHidden)
                .put("is_disabled", isDisabled)
                .put("updated_at", java.time.Instant.now().toString()),
            prefer = "return=minimal",
        )
    }

    suspend fun createCommandBatch(
        deviceId: String,
        batchId: String,
        expectedStateVersion: Long,
        commands: JSONArray,
    ): JSONArray {
        val result = request(
            "POST",
            "/rest/v1/rpc/create_remote_command_batch",
            JSONObject()
                .put("_device_id", deviceId)
                .put("_batch_id", batchId)
                .put("_expected_state_version", expectedStateVersion)
                .put("_commands", commands),
        )
        return when (result) {
            is JSONArray -> result
            is JSONObject -> JSONArray().put(result)
            else -> JSONArray()
        }
    }

    suspend fun createCommand(deviceId: String, commandType: String, payload: JSONObject, expectedVersion: Long?): String {
        val row = JSONObject().put("device_id", deviceId).put("admin_uid", userId)
            .put("command_type", commandType).put("payload", payload)
        if (expectedVersion != null) row.put("expected_state_version", expectedVersion)
        val created = request("POST", "/rest/v1/remote_commands", row, prefer = "return=representation")
        val command = (created as? JSONArray)?.optJSONObject(0)
            ?: (created as? JSONObject)
            ?: error("Supabase did not return the created command.")
        return command.optString("id").takeIf { it.isNotBlank() }
            ?: error("Supabase created a command without returning its ID.")
    }

    suspend fun recentCommands(deviceId: String): JSONArray {
        // Expiry sweep is cleanup only; never let it hide the history.
        bestEffortRpc("expire_remote_commands", JSONObject().put("_device_id", deviceId))
        return getArray(
            "/rest/v1/remote_commands?device_id=eq.${enc(deviceId)}&select=id,command_type,status,created_at,completed_at,expires_at&order=created_at.desc&limit=20",
        )
    }

    suspend fun commandStatuses(commandIds: Set<String>): JSONArray {
        require(commandIds.isNotEmpty() && commandIds.all { it.matches(Regex("[0-9a-fA-F-]{36}")) }) {
            "Invalid remote command IDs."
        }
        val filter = "(${commandIds.joinToString(",")})"
        return getArray("/rest/v1/remote_commands?id=in.${enc(filter)}&select=id,status")
    }

    suspend fun pendingCommands(deviceId: String): JSONArray {
        // The expires_at filter below (and claim) enforce the 48-hour queue
        // even if this cleanup sweep fails.
        bestEffortRpc("expire_remote_commands", JSONObject().put("_device_id", deviceId))
        return getArray(
            "/rest/v1/remote_commands?device_id=eq.${enc(deviceId)}&status=in.(PENDING,PROCESSING)" +
                "&expires_at=gt.${enc(java.time.Instant.now().toString())}&select=*&order=created_at.asc",
        )
    }

    suspend fun claimRemoteCommand(commandId: String): Boolean {
        require(commandId.matches(Regex("[0-9a-fA-F-]{36}"))) { "Invalid remote command ID." }
        val result = request(
            "POST",
            "/rest/v1/rpc/claim_remote_command",
            JSONObject().put("_command_id", commandId),
            prefer = "return=representation",
        )
        return when (result) {
            is Boolean -> result
            is String -> result.trim().equals("true", ignoreCase = true)
            else -> false
        }
    }

    suspend fun acknowledgeCommand(commandId: String, result: String) {
        rpc("acknowledge_remote_command", JSONObject().put("_command_id", commandId).put("_result", result))
    }

    suspend fun sendMessage(deviceId: String, role: String, message: String) {
        request("POST", "/rest/v1/chat_messages",
            JSONObject().put("device_id", deviceId).put("sender_uid", userId)
                .put("sender_role", role).put("message", message.trim()),
            prefer = "return=minimal")
    }

    suspend fun messages(deviceId: String): JSONArray {
        // 48-hour deletion is enforced by the query filter below even if the
        // prune RPC fails; a prune failure must not break chat or sync.
        bestEffortRpc("prune_chat_messages", JSONObject().put("_device_id", deviceId))
        val cutoff = enc(java.time.Instant.now().minusSeconds(48 * 60 * 60L).toString())
        // Newest first with a limit, then reversed back to chronological:
        // ascending+limit returned the OLDEST 200, so once a chat passed 200
        // messages in 48 hours the newest ones never appeared at all.
        val recent = getArray(
            "/rest/v1/chat_messages?device_id=eq.${enc(deviceId)}&or=(created_at.gte.$cutoff,is_pinned.eq.true)" +
                "&select=*&order=created_at.desc&limit=200",
        )
        // Pinned messages older than 48 hours survive deletion and must stay
        // visible even when 200 newer messages fill the window above.
        val pinned = try {
            getArray(
                "/rest/v1/chat_messages?device_id=eq.${enc(deviceId)}&is_pinned=eq.true" +
                    "&select=*&order=created_at.desc&limit=50",
            )
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            JSONArray()
        }
        val byId = LinkedHashMap<String, JSONObject>()
        for (index in 0 until recent.length()) {
            val item = recent.optJSONObject(index) ?: continue
            byId[item.optString("id").ifBlank { "recent-$index" }] = item
        }
        for (index in 0 until pinned.length()) {
            val item = pinned.optJSONObject(index) ?: continue
            byId.putIfAbsent(item.optString("id").ifBlank { "pinned-$index" }, item)
        }
        val chronological = byId.values.sortedBy { it.optString("created_at") }
        return JSONArray().also { result -> chronological.forEach(result::put) }
    }

    suspend fun setMessagePinned(deviceId: String, messageId: String, pinned: Boolean) {
        require(messageId.matches(Regex("[0-9a-fA-F-]{36}"))) { "Invalid chat message ID." }
        rpc(
            "set_chat_message_pinned",
            JSONObject().put("_device_id", deviceId)
                .put("_message_id", messageId).put("_pinned", pinned),
        )
    }

    suspend fun markMessagesRead(deviceId: String) {
        rpc("mark_chat_messages_read", JSONObject().put("_device_id", deviceId))
    }

    suspend fun createUnlockRequest(deviceId: String, durationMinutes: Int) {
        require(durationMinutes in 1..MAX_UNLOCK_MINUTES) { "Invalid unlock duration." }
        request("POST", "/rest/v1/unlock_requests",
            JSONObject().put("device_id", deviceId).put("status", "PENDING")
                .put("duration_minutes", durationMinutes), prefer = "return=minimal")
    }

    suspend fun unlockRequests(deviceId: String): JSONArray =
        getArray("/rest/v1/unlock_requests?device_id=eq.${enc(deviceId)}&status=eq.PENDING&expires_at=gt.${enc(java.time.Instant.now().toString())}&select=*&order=created_at.asc")

    suspend fun approvedUnlockRequests(deviceId: String): JSONArray =
        getArray("/rest/v1/unlock_requests?device_id=eq.${enc(deviceId)}&status=eq.APPROVED&expires_at=gt.${enc(java.time.Instant.now().toString())}&select=*&order=decided_at.asc")

    suspend fun decideUnlock(requestId: String, approve: Boolean, durationMinutes: Int? = null) {
        if (approve) {
            require(durationMinutes != null && durationMinutes in 1..MAX_UNLOCK_MINUTES) {
                "Invalid unlock duration."
            }
        }
        rpc(
            "decide_unlock_request",
            JSONObject().put("_request_id", requestId).put("_approve", approve)
                .put("_duration_minutes", durationMinutes ?: JSONObject.NULL),
        )
    }

    private suspend fun rpc(name: String, body: JSONObject) {
        request("POST", "/rest/v1/rpc/$name", body, prefer = "return=minimal")
    }

    /** Cleanup RPCs (prune/expire) whose failure must not block the read. */
    private suspend fun bestEffortRpc(name: String, body: JSONObject) {
        try {
            rpc(name, body)
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            // The caller's own filters still enforce the 48-hour windows.
        }
    }

    /**
     * Reads [withExpiresAt], falling back to [withoutExpiresAt] only when the
     * server clearly says the expires_at column does not exist yet (migration
     * not applied). PostgREST rejects a select of a missing column, so without
     * this fallback every such list would break until the migration lands.
     * Any other failure (auth, network, RLS) is rethrown, never masked.
     * A table known to lack the column is remembered for this process so the
     * polling loops do not repeat a doomed request every few seconds; an app
     * restart retries with expires_at, picking the column up after migration.
     */
    private suspend fun getArrayWithOptionalExpiresAt(
        table: String,
        withExpiresAt: String,
        withoutExpiresAt: String,
    ): JSONArray {
        if (table in tablesWithoutExpiresAt) return getArray(withoutExpiresAt)
        return try {
            getArray(withExpiresAt)
        } catch (error: Exception) {
            if (!isMissingExpiresAtColumn(error)) throw error
            synchronized(tablesWithoutExpiresAt) { tablesWithoutExpiresAt.add(table) }
            getArray(withoutExpiresAt)
        }
    }

    private fun isMissingExpiresAtColumn(error: Throwable): Boolean {
        val message = error.message.orEmpty().lowercase()
        return "expires_at" in message &&
            ("does not exist" in message || "could not find" in message)
    }

    private suspend fun getArray(path: String): JSONArray {
        val response = request("GET", path, null)
        return when (response) {
            is JSONArray -> response
            is JSONObject -> JSONArray().put(response)
            else -> JSONArray()
        }
    }

    private suspend fun request(
        method: String,
        path: String,
        body: Any?,
        authenticated: Boolean = true,
        prefer: String? = null,
        retryAfterRefresh: Boolean = true,
    ): Any = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        check(isConfigured) { "יש להדביק מפתח Supabase Publishable שמתחיל ב-sb_publishable_ לפני ההתחברות." }
        if (authenticated && retryAfterRefresh && !path.startsWith("/auth/v1/logout")) {
            ensureFreshSession()
        }
        // Capture the token this attempt uses, so a 401 can tell whether
        // another caller already refreshed it (then just retry) instead of
        // refreshing again with a rotated refresh token.
        val tokenUsed = accessToken
        if (authenticated && tokenUsed.isBlank()) {
            throw SupabaseSessionExpiredException()
        }
        val connection = PermanentHttps.open(baseUrl + path).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("apikey", publishableKey)
            setRequestProperty("Accept", "application/json")
            if (authenticated) {
                setRequestProperty("Authorization", "Bearer $tokenUsed")
            }
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            if (!prefer.isNullOrBlank()) setRequestProperty("Prefer", prefer)
        }
        try {
            if (body != null) {
                val bytes = body.toString().toByteArray(Charsets.UTF_8)
                connection.outputStream.use { it.write(bytes) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val json = runCatching { JSONObject(raw) }.getOrNull()
                val detail = listOf("message", "msg", "error_description", "error", "code", "hint")
                    .mapNotNull { field -> json?.optString(field)?.takeIf { it.isNotBlank() } }
                    .joinToString(" ")
                val sessionExpired = authenticated &&
                    isSupabaseSessionExpiredError(code, "$detail $raw")
                if (sessionExpired && retryAfterRefresh &&
                    refreshSession(staleAccessToken = tokenUsed)
                ) {
                    return@withContext request(
                        method = method,
                        path = path,
                        body = body,
                        authenticated = true,
                        prefer = prefer,
                        retryAfterRefresh = false,
                    )
                }
                if (sessionExpired) {
                    // Refresh was rejected or the retried request still
                    // says the session is expired. Clear only the local
                    // session (device registration and role stay), and
                    // never surface the raw server text to the user.
                    if (accessToken == tokenUsed) clearSession()
                    throw SupabaseSessionExpiredException()
                }
                val authMessage = if (path.startsWith("/auth/v1/")) {
                    supabaseAuthErrorMessage(detail)
                } else {
                    null
                }
                throw SupabaseHttpException(
                    code,
                    authMessage ?: detail.ifBlank { "Supabase HTTP $code: ${raw.take(180)}" },
                )
            }
            parseSupabaseResponseBody(raw)
        } catch (error: Exception) {
            // Body was fully read on the normal/error paths above, so
            // the socket returns to the keep-alive pool for the next
            // request instead of a fresh TCP+TLS handshake each time.
            // Only a mid-request failure disconnects.
            if (error !is IllegalStateException) connection.disconnect()
            throw error
        }
    }

    private fun saveSession(result: JSONObject) {
        val access = result.optString("access_token")
        val refresh = result.optString("refresh_token")
        val user = result.optJSONObject("user")
        check(access.isNotBlank() && user != null && user.optString("id").isNotBlank()) {
            "Supabase לא החזיר session פעיל. ייתכן שנדרש אימות דוא״ל."
        }
        val editor = preferences.edit().putString(KEY_ACCESS_TOKEN, access)
            .putString(KEY_USER_ID, user.getString("id"))
        if (refresh.isNotBlank()) editor.putString(KEY_REFRESH_TOKEN, refresh)
        val expiresAt = result.optLong("expires_at", 0L).takeIf { it > 0L }
            ?: supabaseJwtExpiresAtSeconds(access)
            ?: result.optLong("expires_in", 0L).takeIf { it > 0L }
                ?.let { System.currentTimeMillis() / 1000L + it }
        if (expiresAt != null) editor.putLong(KEY_EXPIRES_AT, expiresAt)
        // Synchronous commit, never apply: Supabase rotates the
        // refresh token on every refresh, so the old token is already
        // dead server-side. An async apply lost to process death
        // would strand the device with that dead token and force a
        // fresh sign-in. Fail loudly if the durable write fails.
        check(editor.commit()) {
            "שמירת ההתחברות במכשיר נכשלה. יש להתחבר מחדש."
        }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    companion object {
        private const val KEY_ACCESS_TOKEN = "supabase_access_token"
        private const val KEY_REFRESH_TOKEN = "supabase_refresh_token"
        private const val KEY_USER_ID = "supabase_user_id"
        private const val KEY_EXPIRES_AT = "supabase_session_expires_at"
        private const val KEY_PUBLISHABLE_KEY = "supabase_publishable_key"
        private const val KEY_PENDING_MANAGER_NOTIFICATION_REQUEST_ID =
            "supabase_pending_manager_notification_request_id"
        private const val KEY_PENDING_MANAGER_NOTIFICATION_DEVICE_ID =
            "supabase_pending_manager_notification_device_id"

        /** Serializes token refresh across all repository instances. */
        private val refreshMutex = Mutex()

        /** Tables already proven (this process) to have no expires_at column yet. */
        private val tablesWithoutExpiresAt: MutableSet<String> =
            java.util.Collections.synchronizedSet(mutableSetOf())
    }
}
