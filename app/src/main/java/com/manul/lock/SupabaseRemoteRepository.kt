package com.manul.lock

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Small first-party Supabase Auth + PostgREST client.
 * Uses only the publishable key and the signed-in user's access token.
 * No service_role/secret key is ever accepted by this class.
 */
internal class SupabaseRemoteRepository(
    private val preferences: SharedPreferences,
) {
    private val baseUrl get() = SupabaseRemoteConfig.projectUrl
    private val publishableKey get() = preferences.getString(KEY_PUBLISHABLE_KEY, "").orEmpty().ifBlank { SupabaseRemoteConfig.publishableKey }
    private val isConfigured get() = baseUrl.startsWith("https://") && baseUrl.endsWith(".supabase.co") && publishableKey.startsWith("sb_publishable_")
    val userId get() = preferences.getString(KEY_USER_ID, "").orEmpty()
    val accessToken get() = preferences.getString(KEY_ACCESS_TOKEN, "").orEmpty()
    val isSignedIn get() = userId.isNotBlank() && accessToken.isNotBlank()

    suspend fun signIn(email: String, password: String): JSONObject =
        (request("POST", "/auth/v1/token?grant_type=password",
            JSONObject().put("email", email.trim()).put("password", password), authenticated = false) as JSONObject)
            .also(::saveSession)

    suspend fun signUp(email: String, password: String, displayName: String): JSONObject {
        val result = request("POST", "/auth/v1/signup",
            JSONObject().put("email", email.trim()).put("password", password)
                .put("data", JSONObject().put("display_name", displayName.trim())),
            authenticated = false)
        val json = result as JSONObject
        if (json.has("access_token")) saveSession(json)
        return json
    }

    suspend fun signOut() {
        runCatching { request("POST", "/auth/v1/logout", JSONObject(), authenticated = true) }
        preferences.edit().remove(KEY_ACCESS_TOKEN).remove(KEY_REFRESH_TOKEN).remove(KEY_USER_ID).apply()
    }

    suspend fun refreshSession(): Boolean {
        val refresh = preferences.getString(KEY_REFRESH_TOKEN, "").orEmpty()
        if (refresh.isBlank()) return false
        return runCatching {
            val result = request("POST", "/auth/v1/token?grant_type=refresh_token",
                JSONObject().put("refresh_token", refresh), authenticated = false)
            saveSession(result as JSONObject)
            true
        }.getOrDefault(false)
    }

    suspend fun registerDevice(deviceId: String, displayName: String, appVersion: String) {
        val body = JSONObject().put("device_id", deviceId).put("owner_uid", userId)
            .put("display_name", displayName).put("app_version", appVersion)
        request("POST", "/rest/v1/devices?on_conflict=device_id", body, prefer = "resolution=merge-duplicates,return=minimal")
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
        // Email notification is best-effort but never silent: failures surface to the UI.
        request(
            "POST", "/functions/v1/notify-manager-request",
            JSONObject().put("requestId", requestId),
        )
        return row
    }

    suspend fun myManagerAccessRequest(deviceId: String): JSONArray =
        getArray(
            "/rest/v1/manager_access_requests?device_id=eq.${enc(deviceId)}" +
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
        getArray(
            "/rest/v1/manager_access_requests?status=eq.PENDING" +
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
        request("POST", "/rest/v1/pairing_requests",
            JSONObject().put("device_id", deviceId).put("admin_uid", userId)
                .put("admin_name", adminName).put("status", "PENDING"),
            prefer = "return=minimal")
    }

    suspend fun pairingRequests(deviceId: String): JSONArray =
        getArray("/rest/v1/pairing_requests?device_id=eq.${enc(deviceId)}&status=eq.PENDING&select=*")

    suspend fun decidePairing(requestId: String, approve: Boolean) {
        rpc("approve_pairing_request", JSONObject().put("_request_id", requestId).put("_approve", approve))
    }

    suspend fun approvedDevices(): JSONArray =
        getArray("/rest/v1/approved_admins?admin_uid=eq.${enc(userId)}&select=device_id,admin_name,devices(device_id,display_name,app_version,last_seen,device_state(state,state_version,updated_at))")

    suspend fun approvedAdmins(deviceId: String): JSONArray =
        getArray("/rest/v1/approved_admins?device_id=eq.${enc(deviceId)}&select=device_id,admin_uid,admin_name&order=created_at.asc")

    suspend fun removeApprovedAdmin(deviceId: String, adminUid: String) {
        rpc("revoke_approved_admin", JSONObject()
            .put("_device_id", deviceId)
            .put("_admin_uid", adminUid))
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
        rpc("expire_remote_commands", JSONObject().put("_device_id", deviceId))
        return getArray(
            "/rest/v1/remote_commands?device_id=eq.${enc(deviceId)}&select=id,command_type,status,created_at,completed_at&order=created_at.desc&limit=20",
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
        rpc("expire_remote_commands", JSONObject().put("_device_id", deviceId))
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
        rpc("prune_chat_messages", JSONObject().put("_device_id", deviceId))
        val cutoff = enc(java.time.Instant.now().minusSeconds(48 * 60 * 60L).toString())
        return getArray(
            "/rest/v1/chat_messages?device_id=eq.${enc(deviceId)}&or=(created_at.gte.$cutoff,is_pinned.eq.true)" +
                "&select=*&order=created_at.asc&limit=200",
        )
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

    suspend fun createUnlockRequest(deviceId: String) {
        request("POST", "/rest/v1/unlock_requests",
            JSONObject().put("device_id", deviceId).put("status", "PENDING")
                .put("duration_minutes", 15), prefer = "return=minimal")
    }

    suspend fun unlockRequests(deviceId: String): JSONArray =
        getArray("/rest/v1/unlock_requests?device_id=eq.${enc(deviceId)}&status=eq.PENDING&expires_at=gt.${enc(java.time.Instant.now().toString())}&select=*&order=created_at.asc")

    suspend fun approvedUnlockRequests(deviceId: String): JSONArray =
        getArray("/rest/v1/unlock_requests?device_id=eq.${enc(deviceId)}&status=eq.APPROVED&expires_at=gt.${enc(java.time.Instant.now().toString())}&select=*&order=decided_at.asc")

    suspend fun decideUnlock(requestId: String, approve: Boolean) {
        rpc("decide_unlock_request", JSONObject().put("_request_id", requestId).put("_approve", approve))
    }

    private suspend fun rpc(name: String, body: JSONObject) {
        request("POST", "/rest/v1/rpc/$name", body, prefer = "return=minimal")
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
        if (authenticated && accessToken.isBlank()) {
            throw IllegalStateException("צריך להתחבר לחשבון Supabase לפני ביצוע הפעולה.")
        }
        val connection = (URL(baseUrl + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("apikey", publishableKey)
            setRequestProperty("Accept", "application/json")
            if (authenticated) {
                setRequestProperty("Authorization", "Bearer $accessToken")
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
                if (code == 401 && authenticated && retryAfterRefresh && refreshSession()) {
                    connection.disconnect()
                    return@withContext request(
                        method = method,
                        path = path,
                        body = body,
                        authenticated = true,
                        prefer = prefer,
                        retryAfterRefresh = false,
                    )
                }
                val detail = runCatching { JSONObject(raw).optString("message").ifBlank { JSONObject(raw).optString("msg") } }.getOrDefault("")
                throw IllegalStateException(detail.ifBlank { "Supabase HTTP $code: ${raw.take(180)}" })
            }
            when {
                raw.isBlank() -> JSONObject()
                raw.trimStart().startsWith("[") -> JSONArray(raw)
                raw.trimStart().startsWith("{") -> JSONObject(raw)
                else -> raw
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun saveSession(result: JSONObject) {
        val access = result.optString("access_token")
        val refresh = result.optString("refresh_token")
        val user = result.optJSONObject("user")
        check(access.isNotBlank() && user != null && user.optString("id").isNotBlank()) {
            "Supabase לא החזיר session פעיל. ייתכן שנדרש אימות דוא״ל."
        }
        preferences.edit().putString(KEY_ACCESS_TOKEN, access)
            .putString(KEY_REFRESH_TOKEN, refresh)
            .putString(KEY_USER_ID, user.getString("id")).apply()
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    companion object {
        private const val KEY_ACCESS_TOKEN = "supabase_access_token"
        private const val KEY_REFRESH_TOKEN = "supabase_refresh_token"
        private const val KEY_USER_ID = "supabase_user_id"
        private const val KEY_PUBLISHABLE_KEY = "supabase_publishable_key"
    }
}
