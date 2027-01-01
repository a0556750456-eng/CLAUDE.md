package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.UserManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.core.content.ContextCompat
import com.manul.lock.security.PasswordManager
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom


/** Creates a hard-to-guess, numeric 20-digit device code. */
internal fun generateNumericDeviceId(random: SecureRandom = SecureRandom()): String = buildString(20) {
    append(random.nextInt(9) + 1) // Avoid a leading zero so it is easy to read aloud.
    repeat(19) { append(random.nextInt(10)) }
}

/**
 * One remote-management section. Sections start collapsed so the whole
 * screen stays short; tapping the header expands or collapses only that
 * section. [forceExpanded] is reserved for live remote-control sessions,
 * whose disconnect action must never be hidden.
 */
@Composable
internal fun RemoteCollapsibleCard(
    title: String,
    hebrew: Boolean,
    stateKey: String = title,
    forceExpanded: Boolean = false,
    initiallyExpanded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    key(stateKey) {
        var expanded by remember { mutableStateOf(initiallyExpanded) }
        val effectiveExpanded = forceExpanded || expanded
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                RemoteCollapsibleHeader(
                    title = title,
                    hebrew = hebrew,
                    expanded = effectiveExpanded,
                    enabled = !forceExpanded,
                    titleStyle = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    onToggle = { expanded = !expanded },
                )
                if (effectiveExpanded) content()
            }
        }
    }
}

/** A collapsible subsection inside an already expanded remote-management card. */
@Composable
internal fun RemoteCollapsibleSubsection(
    title: String,
    hebrew: Boolean,
    stateKey: String = title,
    content: @Composable ColumnScope.() -> Unit,
) {
    key(stateKey) {
        var expanded by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth()) {
            RemoteCollapsibleHeader(
                title = title,
                hebrew = hebrew,
                expanded = expanded,
                enabled = true,
                titleStyle = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(vertical = 6.dp),
                onToggle = { expanded = !expanded },
            )
            if (expanded) {
                Column(
                    Modifier.fillMaxWidth().padding(start = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    content = content,
                )
            }
        }
    }
}

@Composable
private fun RemoteCollapsibleHeader(
    title: String,
    hebrew: Boolean,
    expanded: Boolean,
    enabled: Boolean,
    titleStyle: androidx.compose.ui.text.TextStyle,
    modifier: Modifier = Modifier,
    onToggle: () -> Unit,
) {
    val actionLabel = if (expanded) {
        if (hebrew) "צמצום המדור" else "Collapse section"
    } else {
        if (hebrew) "הרחבת המדור" else "Expand section"
    }
    val stateLabel = if (expanded) {
        if (hebrew) "מורחב" else "Expanded"
    } else {
        if (hebrew) "מצומצם" else "Collapsed"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = "$title. $actionLabel"
                stateDescription = stateLabel
            }
            .clickable(enabled = enabled, role = Role.Button, onClick = onToggle)
            .then(modifier),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, modifier = Modifier.weight(1f), style = titleStyle)
        Icon(
            imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}

internal const val SUPABASE_REMOTE_DEVICE_ID = "supabase_remote_device_id"
internal const val SUPABASE_REMOTE_NUMERIC_CODE = "supabase_remote_numeric_code"

/** A pairing code is exactly 20 digits, never letters. */
internal fun isNumericDeviceCode(value: String?): Boolean =
    value != null && value.length == 20 && value.all { it.isDigit() }
internal const val SUPABASE_REMOTE_ROLE = "supabase_remote_role"

/** A draft keeps only the latest intent for each setting, not contradictory commands. */
internal fun remoteDraftKey(commandType: String, value: String, previewKey: String? = null): String {
    if (!previewKey.isNullOrBlank()) return previewKey
    return when (commandType) {
        "restriction" -> "restriction:${value.substringBefore(':')}"
        "schedule" -> "schedule:state"
        "mode" -> "mode"
        "maintenance" -> "maintenance"
        else -> "$commandType:$value"
    }
}

/** Parses a server expires_at value; null when absent or unparseable. */
internal fun parseManagerExpiry(raw: String?): java.time.Instant? {
    val value = raw?.trim().orEmpty()
    if (value.isBlank() || value.equals("null", ignoreCase = true)) return null
    return runCatching { java.time.Instant.parse(value) }.getOrNull()
        ?: runCatching { java.time.OffsetDateTime.parse(value).toInstant() }.getOrNull()
}

/**
 * True only when the row carries an expires_at that is already in the past.
 * No expires_at (column not migrated yet, or no expiry set) is never expired,
 * and an unparseable value does not block use here; the server stays the
 * authority and must enforce expiry itself.
 */
internal fun isManagerAccessExpired(row: JSONObject): Boolean {
    val expiresAt = parseManagerExpiry(row.optString("expires_at")) ?: return false
    return !expiresAt.isAfter(java.time.Instant.now())
}

/** "Valid until …" / "Expired on …" label, or null when there is no expiry. */
internal fun managerExpiryLabel(row: JSONObject, hebrew: Boolean): String? {
    val raw = row.optString("expires_at").trim()
    if (raw.isBlank() || raw.equals("null", ignoreCase = true)) return null
    val expiresAt = parseManagerExpiry(raw)
    val shown = expiresAt?.let {
        java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(java.time.ZoneId.systemDefault()).format(it)
    } ?: raw
    return when {
        isManagerAccessExpired(row) ->
            if (hebrew) "ההרשאה פגה ב-$shown" else "Access expired on $shown"
        hebrew -> "בתוקף עד $shown"
        else -> "Valid until $shown"
    }
}

/**
 * Supabase-backed remote management. This screen deliberately uses the authenticated
 * user's JWT for every database operation; the publishable key is never treated as a user.
 */
@Composable
internal fun SupabaseRemoteManagementScreen(
    app: ManulApplication,
    preferences: SharedPreferences,
    devicePolicyManager: DevicePolicyManager,
    adminComponent: ComponentName,
    hebrew: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val repository = remember(preferences) { SupabaseRemoteRepository(preferences) }
    var chatNotificationsEnabled by remember {
        mutableStateOf(preferences.getBoolean(RemoteManagementNotifications.PREF_CHAT_ENABLED, true))
    }
    var changeNotificationsEnabled by remember {
        mutableStateOf(preferences.getBoolean(RemoteManagementNotifications.PREF_CHANGES_ENABLED, true))
    }
    LaunchedEffect(Unit) {
        // Retire the previous ntfy link so it cannot restart on the next device boot.
        preferences.edit()
            .remove("remote_management_role")
            .remove("remote_management_server")
            .remove("remote_management_topic")
            .remove("remote_management_key")
            .apply()
    }
    var deviceId by remember {
        mutableStateOf(
            // Keep an existing ID stable so already-registered devices do not lose
            // their Supabase relations. New installations receive a 20-digit code.
            // After a full sign-out deletes the device from the server, a fresh
            // numeric code is generated for the next registration.
            preferences.getString(SUPABASE_REMOTE_DEVICE_ID, null) ?: generateNumericDeviceId()
                .also { preferences.edit().putString(SUPABASE_REMOTE_DEVICE_ID, it).apply() },
        )
    }
    var showSignOutConfirm by remember { mutableStateOf(false) }
    // The public pairing code shown to the user is always 20 digits and
    // unique to this device. New installs already use it as their ID;
    // older installs with letters in their internal ID receive a separate
    // server-assigned numeric code at registration (migration 023), so
    // their existing relations keep working.
    var numericDeviceCode by remember {
        mutableStateOf(
            preferences.getString(SUPABASE_REMOTE_NUMERIC_CODE, null)
                ?.takeIf { isNumericDeviceCode(it) }
                ?: deviceId.takeIf { isNumericDeviceCode(it) },
        )
    }

    // One shared account: the Google account connected in the update center
    // is the account used here too. Only its email/name are reused; the
    // Google token/password never leave the update center, and remote sign-in
    // still uses the separate Manul remote-management password.
    val googleAccountEmail = remember {
        if (preferences.getString(UpdateCenterManager.GOOGLE_ACCOUNT_MODE, UpdateCenterManager.MODE_ANONYMOUS) == UpdateCenterManager.MODE_GOOGLE) {
            preferences.getString(UpdateCenterManager.GOOGLE_ACCOUNT_EMAIL, "").orEmpty().trim()
        } else ""
    }
    val googleAccountName = remember {
        if (googleAccountEmail.isNotBlank()) {
            preferences.getString(UpdateCenterManager.GOOGLE_ACCOUNT_NAME, "").orEmpty().trim()
        } else ""
    }
    var remoteAccountEmail by remember {
        mutableStateOf(preferences.getString("supabase_account_email", "").orEmpty().trim())
    }
    var email by remember { mutableStateOf(googleAccountEmail.ifBlank { remoteAccountEmail }) }
    val emailValid = isValidRemoteEmailAddress(email)
    var publishableKey by remember { mutableStateOf(preferences.getString("supabase_publishable_key", "").orEmpty().ifBlank { BuildConfig.SUPABASE_PUBLISHABLE_KEY }) }
    var password by remember { mutableStateOf("") }
    val phoneNames = remember(context) { phoneOwnNames(context) }
    // Registration name is mandatory and must be chosen by the person; the
    // phone model/name is never prefilled or accepted.
    var displayName by remember {
        mutableStateOf(validSavedRegistrationName(preferences.getString(PREF_REMOTE_CUSTOM_DEVICE_NAME, null), phoneNames))
    }
    var adminName by remember {
        mutableStateOf(
            validSavedRegistrationName(preferences.getString(PREF_REMOTE_CUSTOM_ADMIN_NAME, null), phoneNames)
                .ifBlank { validSavedRegistrationName(googleAccountName, phoneNames) },
        )
    }
    var rootAdminAccessAllowed by remember {
        mutableStateOf(preferences.getBoolean(PREF_ROOT_ADMIN_ACCESS_ALLOWED, false))
    }
    var rootAdminAccessChosen by remember {
        mutableStateOf(preferences.getBoolean(PREF_ROOT_ADMIN_ACCESS_CHOSEN, false))
    }
    val displayNameValid = isCustomRegistrationName(displayName, phoneNames)
    val adminNameValid = isCustomRegistrationName(adminName, phoneNames)
    var signedIn by remember { mutableStateOf(repository.isSignedIn) }
    var role by remember { mutableStateOf(preferences.getString(SUPABASE_REMOTE_ROLE, "").orEmpty()) }
    var adminDeviceId by remember { mutableStateOf("") }
    var devices by remember { mutableStateOf(JSONArray()) }
    var pairingRequests by remember { mutableStateOf(JSONArray()) }
    var approvedAdmins by remember { mutableStateOf(JSONArray()) }
    var isRootAdmin by remember { mutableStateOf(false) }
    var pendingManagerRequests by remember { mutableStateOf(JSONArray()) }
    var managerAccessStatus by remember { mutableStateOf("") }
    // Manager request that was created but whose Root Admin email still needs a
    // retry; restored from preferences so it survives leaving this screen.
    var pendingNotificationRequestId by remember {
        mutableStateOf(repository.pendingManagerNotificationRequestId)
    }
    var pendingNotificationDeviceId by remember {
        mutableStateOf(repository.pendingManagerNotificationDeviceId)
    }
    // Device whose own manager approval is known expired (from a status check),
    // so pairing for it is blocked instead of silently failing on the server.
    var expiredManagerDeviceId by remember { mutableStateOf("") }
    var unlockRequests by remember { mutableStateOf(JSONArray()) }
    // Flexible unlock request: the managed user writes any minutes
    // (5, 15, ...); the manager may approve as written or change it.
    var unlockRequestMinutes by remember { mutableStateOf("15") }
    var messages by remember { mutableStateOf(JSONArray()) }
    var managedMessages by remember { mutableStateOf(JSONArray()) }
    var managedMessageDraft by remember { mutableStateOf("") }
    var selectedDeviceId by remember { mutableStateOf("") }
    var adminPanel by remember { mutableStateOf("settings") }
    // Entering a managed device opens its Manul home screen, then the
    // original Settings categories. This is navigation only: the draft,
    // save/send and per-device state below are unchanged.
    var remoteDestination by remember { mutableStateOf(RemoteMirrorDestination.HOME) }
    // Each device opens on its own Manul home screen. Switching,
    // finishing, deleting or expiring never carries the previous
    // device's category or chat panel into the next device.
    LaunchedEffect(selectedDeviceId) {
        remoteDestination = RemoteMirrorDestination.HOME
        adminPanel = "settings"
    }
    var managedPanel by remember { mutableStateOf("management") }
    var selectedState by remember { mutableStateOf(JSONObject()) }
    // Keep the session holder stable across recompositions and replace its
    // contents explicitly when a device is selected/loaded. A remember(key)
    // value captured by an in-flight switch coroutine can otherwise point at
    // the previous device's mirror session.
    var mirrorSession by remember {
        mutableStateOf(
            RemoteSettingsMirrorSession(
                deviceId = selectedDeviceId,
                baseStateVersion = selectedState.optLong("state_version", 0L),
                snapshot = selectedState,
            ),
        )
    }
    var mirrorRevision by remember { mutableStateOf(0) }
    val previewState = remember(mirrorRevision, selectedDeviceId, selectedState) { mirrorSession.previewSnapshot() }
    var selectedApps by remember { mutableStateOf(JSONArray()) }
    var commandHistory by remember { mutableStateOf(JSONArray()) }
    var pendingChanges by remember { mutableStateOf(JSONObject()) }
    var pendingBatchId by remember { mutableStateOf(java.util.UUID.randomUUID().toString()) }
    var messageDraft by remember { mutableStateOf("") }
    var showFinishManagementConfirmation by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        status = if (granted) {
            if (hebrew) "התראות מנעול אושרו." else "Manul notifications are enabled."
        } else {
            if (hebrew) "ההתראות לא אושרו. אפשר לאשר אותן בהגדרות Android." else "Notifications were not allowed. Enable them in Android settings."
        }
    }
    var busy by remember { mutableStateOf(false) }
    var awaitingAcknowledgementIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var sentBaseStateVersion by remember { mutableStateOf(-1L) }
    // Cancelling a manager from the managed phone always needs a fresh
    // master-password verification on this phone. The settings-entry
    // unlock is deliberately not reused: whoever is holding the managed
    // device must not be able to revoke the manager, opt out of Root
    // Admin, sign out, or leave the managed role on their own.
    val passwordManager = remember(preferences) {
        PasswordManager(EncryptedPasswordStore(preferences))
    }
    var approvedAdminsLoaded by remember { mutableStateOf(false) }
    var pendingProtectedAction by remember { mutableStateOf<String?>(null) }
    var pendingProtectedTargetId by remember { mutableStateOf("") }
    // One specific managed device awaiting delete confirmation. Keeping the
    // id and display name together prevents deleting a different row if the
    // periodic refresh reorders the list while the dialog is open.
    var pendingDeleteManagedDevice by remember { mutableStateOf<Pair<String, String>?>(null) }

    fun reportError(error: Throwable) {
        val sessionExpired = error is SupabaseSessionExpiredException ||
            error.message.orEmpty().contains("JWT expired", ignoreCase = true)
        if (sessionExpired) {
            // Back to the sign-in form with a clear Hebrew message; the
            // device registration and role are kept for after re-login.
            signedIn = false
            status = if (hebrew) {
                "ההתחברות פגה. יש להתחבר מחדש לחשבון הניהול מרחוק."
            } else {
                "Your sign-in expired. Sign in again to remote management."
            }
        } else {
            status = error.localizedMessage ?: if (hebrew) "הפעולה נכשלה." else "Operation failed."
        }
        app.recordLog(
            "ERROR",
            "SUPABASE remote operation failed (${error.javaClass.simpleName}): ${error.message.orEmpty().take(140)}",
        )
    }

    LaunchedEffect(selectedDeviceId, awaitingAcknowledgementIds, lifecycleOwner) {
        // ACK polling is UI-only: pause it entirely while the screen is
        // not visible instead of waking the radio every 2.5s in background.
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
        val expectedIds = awaitingAcknowledgementIds
        if (selectedDeviceId.isNotBlank() && expectedIds.isNotEmpty()) {
            var attempts = 0
            while (isActive && awaitingAcknowledgementIds == expectedIds) {
                delay(2_500L)
                // Bounded: an offline device must not keep the radio
                // polling forever. The 48h queue keeps the change; the
                // screen refresh on return shows the eventual result.
                if (++attempts > 48) {
                    status = if (hebrew) {
                        "השינויים נשלחו וממתינים למכשיר. אפשר לצאת ולחזור מאוחר יותר."
                    } else {
                        "Changes were sent and are waiting for the device. You can leave and check later."
                    }
                    awaitingAcknowledgementIds = emptySet()
                    break
                }
                try {
                    val statuses = repository.commandStatuses(expectedIds)
                    val statusById = buildMap {
                        for (index in 0 until statuses.length()) {
                            val item = statuses.optJSONObject(index) ?: continue
                            put(item.optString("id"), item.optString("status"))
                        }
                    }
                    if (expectedIds.all { statusById[it] == "ACK" }) {
                        val rows = repository.state(selectedDeviceId)
                        selectedState = rows.optJSONObject(0)?.optJSONObject("state") ?: JSONObject()
                        if (selectedState.optLong("state_version", 0L) > sentBaseStateVersion) {
                            mirrorSession.acknowledge(selectedState)
                            sentBaseStateVersion = -1L
                        } else {
                            mirrorSession.refreshReported(selectedState)
                        }
                        selectedApps = repository.installedApps(selectedDeviceId)
                        commandHistory = repository.recentCommands(selectedDeviceId)
                        mirrorRevision += 1
                        status = if (hebrew) {
                            "כל השינויים אושרו במכשיר. ההגדרות עודכנו לפי הדיווח האחרון מהמכשיר."
                        } else {
                            "All changes were acknowledged. Settings now reflect the latest device report."
                        }
                        awaitingAcknowledgementIds = emptySet()
                        break
                    }
                    val failed = expectedIds.firstOrNull {
                        statusById[it] in setOf("REJECTED", "CANCELLED", "FAILED", "EXPIRED")
                    }
                    if (failed != null) {
                        mirrorSession.discard()
                        sentBaseStateVersion = -1L
                        mirrorRevision += 1
                        commandHistory = repository.recentCommands(selectedDeviceId)
                        status = if (hebrew) {
                            "לפחות שינוי אחד לא בוצע. נשארת במסך הניהול כדי לבדוק את התוצאה."
                        } else {
                            "At least one change was not applied. Staying here so you can review the result."
                        }
                        awaitingAcknowledgementIds = emptySet()
                        break
                    }
                } catch (error: kotlinx.coroutines.CancellationException) {
                    throw error
                } catch (error: Exception) {
                    reportError(error)
                }
            }
        }
        }
    }

    LaunchedEffect(selectedDeviceId, selectedState, awaitingAcknowledgementIds) {
        if (selectedDeviceId.isNotBlank()) {
            mirrorSession.refreshReported(selectedState)
            mirrorRevision += 1
        }
    }

    /** True when my approved-admin row for the selected device has expired. */
    fun selectedDeviceAccessExpired(): Boolean {
        if (selectedDeviceId.isBlank()) return false
        for (index in 0 until devices.length()) {
            val device = devices.optJSONObject(index) ?: continue
            if (device.optString("device_id") == selectedDeviceId) {
                return isManagerAccessExpired(device)
            }
        }
        return false
    }

    fun selectedDeviceName(): String {
        for (index in 0 until devices.length()) {
            val device = devices.optJSONObject(index) ?: continue
            if (device.optString("device_id") == selectedDeviceId) {
                val nested = device.optJSONObject("devices") ?: JSONObject()
                return nested.optString("display_name").ifBlank { selectedDeviceId }
            }
        }
        return selectedDeviceId
    }


    suspend fun refreshAdmin() {
        isRootAdmin = runCatching { repository.isRootAdmin() }.getOrDefault(false)
        if (isRootAdmin) {
            pendingManagerRequests = runCatching { repository.pendingManagerRequests() }
                .getOrDefault(JSONArray())
        }
        devices = repository.approvedDevices()
        // Never auto-select, and never keep using, a device whose manager
        // access has expired; its card below explains why it is disabled.
        if (selectedDeviceAccessExpired()) {
            selectedDeviceId = ""
            pendingChanges = JSONObject()
            awaitingAcknowledgementIds = emptySet()
        }
        if (selectedDeviceId.isBlank()) {
            for (index in 0 until devices.length()) {
                val device = devices.optJSONObject(index) ?: continue
                if (!isManagerAccessExpired(device)) {
                    selectedDeviceId = device.optString("device_id")
                    break
                }
            }
        }
        val refreshDeviceId = selectedDeviceId
        if (refreshDeviceId.isNotBlank()) {
            if (mirrorSession.deviceId != refreshDeviceId && pendingChanges.length() == 0) {
                mirrorSession = RemoteSettingsMirrorSession(
                    deviceId = refreshDeviceId,
                    baseStateVersion = 0L,
                    snapshot = JSONObject(),
                )
            }
            val refreshedMessages = repository.messages(refreshDeviceId)
            if (selectedDeviceId != refreshDeviceId) return
            messages = refreshedMessages
            // Only mark read while the chat is actually open; the periodic
            // refresh must not silently mark unseen messages as read.
            if (adminPanel == "chat") {
                repository.markMessagesRead(refreshDeviceId)
                if (selectedDeviceId != refreshDeviceId) return
            }
            val stateRows = repository.state(refreshDeviceId)
            if (selectedDeviceId != refreshDeviceId) return
            selectedState = stateRows.optJSONObject(0)?.optJSONObject("state") ?: JSONObject()
            if (pendingChanges.length() == 0 && awaitingAcknowledgementIds.isEmpty() &&
                sentBaseStateVersion >= 0L &&
                selectedState.optLong("state_version", 0L) > sentBaseStateVersion
            ) {
                mirrorSession.acknowledge(selectedState)
                sentBaseStateVersion = -1L
            } else {
                mirrorSession.refreshReported(selectedState)
            }
            val refreshedApps = repository.installedApps(refreshDeviceId)
            if (selectedDeviceId != refreshDeviceId) return
            selectedApps = refreshedApps
            val refreshedUnlocks = repository.unlockRequests(refreshDeviceId)
            if (selectedDeviceId != refreshDeviceId) return
            unlockRequests = refreshedUnlocks
            val refreshedHistory = repository.recentCommands(refreshDeviceId)
            if (selectedDeviceId != refreshDeviceId) return
            commandHistory = refreshedHistory
        }
    }

    // Every path that cancels or escapes an existing manager from this
    // managed phone funnels through here. Fail closed while the approved
    // manager list has not loaded yet, and when no master password exists
    // at all: without one there is nothing to verify, so the action is
    // blocked instead of silently allowed. Approving a new manager also
    // requires a master password first, so a paired manager can never be
    // cancelled later without one.
    fun requireMasterForManagerChange(action: String, targetId: String = "") {
        if (busy) return
        if (action != "approve_pairing" && role == "managed" && !approvedAdminsLoaded) {
            status = if (hebrew) {
                "רשימת המנהלים עדיין לא נטענה. רעננו ונסו שוב; בינתיים אי אפשר לבטל מנהל."
            } else {
                "The manager list has not loaded yet. Refresh and try again; cancelling a manager is blocked meanwhile."
            }
            return
        }
        if (!passwordManager.hasMasterPassword) {
            status = if (hebrew) {
                "אי אפשר לבטל או לשנות מנהל בלי סיסמת מנהל בטלפון הזה. יש להגדיר סיסמת מנהל קודם."
            } else {
                "A manager cannot be cancelled or changed without a master password on this phone. Set a master password first."
            }
            return
        }
        pendingProtectedTargetId = targetId
        pendingProtectedAction = action
    }

    fun performProtectedManagerAction(action: String, targetId: String) {
        when (action) {
            "revoke_admin" -> scope.launch {
                busy = true
                try {
                    repository.removeApprovedAdmin(deviceId, targetId)
                    approvedAdmins = repository.approvedAdmins(deviceId)
                    approvedAdminsLoaded = true
                    commandHistory = repository.recentCommands(deviceId)
                    status = if (hebrew) "הרשאת המנהל בוטלה, והשינויים הממתינים שלו בוטלו." else "Administrator access revoked; their queued changes were cancelled."
                } catch (error: Exception) { reportError(error) }
                finally { busy = false }
            }
            "approve_pairing" -> scope.launch {
                busy = true
                try {
                    repository.decidePairing(targetId, true)
                    pairingRequests = repository.pairingRequests(deviceId)
                    approvedAdmins = repository.approvedAdmins(deviceId)
                    approvedAdminsLoaded = true
                    status = if (hebrew) "הרשאת הניהול אושרה." else "Management permission approved."
                } catch (error: Exception) { reportError(error) }
                finally { busy = false }
            }
            "register_update" -> scope.launch {
                busy = true
                try {
                    preferences.edit()
                        .putString(PREF_REMOTE_CUSTOM_DEVICE_NAME, displayName.trim())
                        .putBoolean(PREF_ROOT_ADMIN_ACCESS_ALLOWED, rootAdminAccessAllowed)
                        .putBoolean(PREF_ROOT_ADMIN_ACCESS_CHOSEN, true)
                        .apply()
                    repository.registerDevice(
                        deviceId,
                        displayName.trim(),
                        BuildConfig.VERSION_NAME,
                        rootAdminAccessAllowed,
                    )
                    // Assign/confirm this device's unique 20-digit code.
                    val assignedCode = repository.ensureNumericDeviceCode(deviceId)
                    if (assignedCode != null) {
                        numericDeviceCode = assignedCode
                        preferences.edit().putString(SUPABASE_REMOTE_NUMERIC_CODE, assignedCode).apply()
                    }
                    repository.updateDeviceHeartbeat(deviceId, BuildConfig.VERSION_NAME)
                    approvedAdmins = repository.approvedAdmins(deviceId)
                    approvedAdminsLoaded = true
                    status = when {
                        numericDeviceCode == null && hebrew ->
                            "המכשיר נרשם לחשבון, אבל הקוד המספרי עדיין לא התקבל מהשרת. יש ללחוץ שוב על רישום המכשיר."
                        numericDeviceCode == null ->
                            "Device registered, but the numeric code was not received from the server yet. Tap register again."
                        hebrew -> "המכשיר נרשם בהצלחה לחשבון. קוד המכשיר: $numericDeviceCode"
                        else -> "Device registered to this account. Device code: $numericDeviceCode"
                    }
                } catch (error: Exception) { reportError(error) }
                finally { busy = false }
            }
            "switch_to_admin" -> {
                role = "admin"
                preferences.edit().putString(SUPABASE_REMOTE_ROLE, role).apply()
                androidx.core.content.ContextCompat.startForegroundService(
                    context,
                    Intent(context, SupabaseRemoteManagementService::class.java),
                )
                status = if (hebrew) "המכשיר מוגדר כמכשיר מנהל." else "Device set as administrator."
            }
            "sign_out" -> {
                // Full sign-out: delete this device from the server first,
                // then clean every local trace of the connection. If the
                // server delete fails, stay signed in and say so plainly
                // instead of pretending the device was deleted.
                scope.launch {
                    busy = true
                    try {
                        val deleteStatus = repository.deleteOwnDevice(deviceId)
                        repository.signOut()
                        signedIn = false
                        role = ""
                        approvedAdmins = JSONArray()
                        approvedAdminsLoaded = false
                        pairingRequests = JSONArray()
                        devices = JSONArray()
                        selectedDeviceId = ""
                        displayName = ""
                        rootAdminAccessAllowed = false
                        rootAdminAccessChosen = false
                        preferences.edit()
                            .remove(SUPABASE_REMOTE_ROLE)
                            .remove(SUPABASE_REMOTE_DEVICE_ID)
                            .remove(SUPABASE_REMOTE_NUMERIC_CODE)
                            .remove(PREF_REMOTE_CUSTOM_DEVICE_NAME)
                            .remove(PREF_ROOT_ADMIN_ACCESS_ALLOWED)
                            .remove(PREF_ROOT_ADMIN_ACCESS_CHOSEN)
                            .remove("supabase_account_email")
                            .apply()
                        // Next registration is a brand-new device with a
                        // fresh unique 20-digit numeric code.
                        deviceId = generateNumericDeviceId()
                        preferences.edit().putString(SUPABASE_REMOTE_DEVICE_ID, deviceId).apply()
                        numericDeviceCode = deviceId
                        context.stopService(Intent(context, SupabaseRemoteManagementService::class.java))
                        status = when {
                            deleteStatus == "OTHER_ACCOUNT" && hebrew ->
                                "התנתקת מהחשבון. המכשיר רשום לחשבון אחר ולכן לא נמחק מהמאגר."
                            deleteStatus == "OTHER_ACCOUNT" ->
                                "Signed out. The device is registered to another account, so it was not deleted from the server."
                            hebrew ->
                                "התנתקת לגמרי והמכשיר נמחק מהמאגר. לחיבור מחדש צריך להירשם ולצמד מחדש."
                            else ->
                                "Fully signed out and the device was deleted from the server. Reconnecting requires registering and pairing again."
                        }
                    } catch (error: Exception) { reportError(error) }
                    finally { busy = false }
                }
            }
        }
    }

    fun stageChange(
        key: String,
        commandType: String,
        payload: JSONObject,
        previewValue: Any? = null,
        capability: RemoteSettingsMirrorSession.Capability = RemoteSettingsMirrorSession.Capability(supported = true),
    ) {
        // Never build a command from an empty/default snapshot: the manager must
        // first receive the actual settings and state version reported by the device.
        if (selectedState.length() == 0 || !selectedState.has("settings")) {
            status = if (hebrew) {
                "המכשיר עדיין לא דיווח את ההגדרות שלו. מרעננים את מצב המכשיר לפני שליחת שינויים."
            } else {
                "The device has not reported its settings yet. Refresh its state before sending changes."
            }
            return
        }
        if (selectedDeviceAccessExpired()) {
            status = if (hebrew) "הרשאת המנהל למכשיר הזה פגה. אי אפשר לשלוח שינויים."
                else "Your manager access for this device has expired. Changes cannot be sent."
            return
        }
        // Hard safety boundary, checked for every staged command no
        // matter which mirrored screen produced it: remote management
        // must never cut its own connection, account or recovery path.
        RemoteManagementSafety.stagedCommandRefusal(commandType, payload, hebrew)?.let {
            status = it
            return
        }
        // Rotate the batch ID on every draft mutation, not only when the
        // draft was empty: after a save that timed out (but may have reached
        // the server), editing the draft and saving again must not reuse the
        // old batch ID with different contents, or the server's idempotency
        // would return/reject the old batch and the new change never sends.
        // Retrying Save without editing keeps the same ID, as intended.
        pendingBatchId = java.util.UUID.randomUUID().toString()
        sentBaseStateVersion = -1L
        val previewPath = when {
            key.startsWith("protection:") -> "settings.protections.${key.removePrefix("protection:")}"
            key.startsWith("guard:") -> "settings.guard_rules.${key.removePrefix("guard:")}"
            key.startsWith("preference:") -> "settings.appearance.${key.removePrefix("preference:")}"
            key == "remote:bluetooth" -> "settings.remote.bluetooth_blocked"
            key == "remote:wifi" -> "settings.remote.wifi_blocked"
            key.startsWith("mirror:") -> "settings.mirror.${key.removePrefix("mirror:")}"
            else -> null
        }
        mirrorSession.stage(
            settingId = key,
            commandType = commandType,
            payload = payload,
            capability = capability,
            previewPath = previewPath,
            previewValue = previewValue,
        )
        mirrorRevision += 1
        val changes = JSONObject(pendingChanges.toString())
        changes.put(key, JSONObject().put("type", commandType).put("payload", payload))
        pendingChanges = changes
        status = if (hebrew) "יש שינויים שטרם נשמרו." else "You have unsaved changes."
    }

    fun stageProtectionToggle(key: String, enabled: Boolean) {
        stageChange("protection:$key", "protection_toggle",
            JSONObject().put("key", key).put("enabled", enabled).put("issuedAt", System.currentTimeMillis()), enabled)
        if (key == FactoryResetBlockSync.PROTECTION_KEY) {
            // Same switch as the Accessibility reset guard: stage and
            // preview both rows together.
            stageChange(
                "guard:${FactoryResetBlockSync.GUARD_KEY}", "guard_toggle",
                JSONObject().put("key", FactoryResetBlockSync.GUARD_KEY)
                    .put("enabled", enabled).put("issuedAt", System.currentTimeMillis()),
                enabled,
            )
        }
    }

    fun stageGuardToggle(key: String, enabled: Boolean) {
        stageChange("guard:$key", "guard_toggle",
            JSONObject().put("key", key).put("enabled", enabled).put("issuedAt", System.currentTimeMillis()), enabled)
        if (key == FactoryResetBlockSync.GUARD_KEY) {
            stageChange(
                "protection:${FactoryResetBlockSync.PROTECTION_KEY}", "protection_toggle",
                JSONObject().put("key", FactoryResetBlockSync.PROTECTION_KEY)
                    .put("enabled", enabled).put("issuedAt", System.currentTimeMillis()),
                enabled,
            )
        }
    }

    fun stagePreferenceToggle(key: String, enabled: Boolean) {
        stageChange("preference:$key", "preference_toggle",
            JSONObject().put("key", key).put("enabled", enabled).put("issuedAt", System.currentTimeMillis()), enabled)
    }

    fun stageMirrorSetting(entry: RemoteSettingsMirror.Entry, value: Any) {
        val capability = RemoteSettingsMirror.capability(entry, selectedState, value, hebrew)
        if (!capability.supported) {
            status = capability.reason ?: if (hebrew) "ההגדרה אינה נתמכת במכשיר הזה." else "This setting is not supported on this device."
            return
        }
        stageChange(
            "mirror:${entry.id}", "setting_value",
            JSONObject().put("setting_id", entry.id).put("value", value)
                .put("issuedAt", System.currentTimeMillis()),
            value,
            capability,
        )
    }

    fun stageScheduleToggle(scheduleId: Long, enabled: Boolean) {
        stageChange(
            "schedule:$scheduleId", "schedule_toggle",
            JSONObject().put("schedule_id", scheduleId).put("enabled", enabled)
                .put("issuedAt", System.currentTimeMillis()),
        )
    }

    fun stageAppCommand(packageName: String, operation: String) {
        // Visibility and suspension are separate intents: keying both by
        // package alone made staging suspend silently drop a staged hide.
        val group = if (operation in setOf("hide", "unhide")) "visibility" else "suspension"
        stageChange("app:$packageName:$group", "app_control",
            JSONObject().put("package_name", packageName).put("operation", operation).put("issuedAt", System.currentTimeMillis()))
    }

    fun stageSimpleCommand(commandType: String, value: String, previewKey: String? = null, previewValue: Boolean? = null) {
        stageChange(remoteDraftKey(commandType, value, previewKey), commandType,
            JSONObject().put("action", commandType).put("value", value).put("issuedAt", System.currentTimeMillis()),
            previewValue)
    }

    fun discardChanges() {
        mirrorSession.discard()
        mirrorRevision += 1
        pendingChanges = JSONObject()
        pendingBatchId = java.util.UUID.randomUUID().toString()
        status = if (hebrew) "השינויים בוטלו." else "Changes discarded."
    }

    fun saveChanges() {
        if (pendingChanges.length() == 0) return
        if (selectedDeviceAccessExpired()) {
            status = if (hebrew) "הרשאת המנהל למכשיר הזה פגה. השינויים לא נשלחו."
                else "Your manager access for this device has expired. Changes were not sent."
            return
        }
        scope.launch {
            busy = true
            try {
                val batch = mirrorSession.buildCommandBatch()
                check(batch.length() == pendingChanges.length() && batch.length() > 0) {
                    "The remote settings draft is empty or out of sync. Review the pending changes before saving."
                }
                // The server validates and inserts the whole draft in one transaction.
                // Reuse the batch ID if the request must be retried after a network timeout.
                sentBaseStateVersion = mirrorSession.baseStateVersion
                val acceptedCommands = repository.createCommandBatch(selectedDeviceId, pendingBatchId, mirrorSession.baseStateVersion, batch)
                check(acceptedCommands.length() == batch.length()) {
                    "Supabase did not confirm every command in the saved batch."
                }
                val acceptedIds = buildSet {
                    for (index in 0 until acceptedCommands.length()) {
                        val item = acceptedCommands.optJSONObject(index) ?: continue
                        val id = item.optString("command_id").ifBlank { item.optString("id") }
                        if (id.isNotBlank()) add(id)
                    }
                }
                check(acceptedIds.size == batch.length()) {
                    "Supabase accepted the batch but did not return every command ID for acknowledgement tracking."
                }
                mirrorRevision += 1
                pendingChanges = JSONObject()
                pendingBatchId = java.util.UUID.randomUUID().toString()
                awaitingAcknowledgementIds = acceptedIds
                commandHistory = repository.recentCommands(selectedDeviceId)
                status = if (hebrew) {
                    "השינויים נשלחו. המסך יישאר פתוח ויתעדכן לאחר שהמכשיר יאשר את הביצוע."
                } else {
                    "Changes sent. This screen will stay open and refresh after the device acknowledges them."
                }
            } catch (error: Exception) {
                reportError(error)
            } finally {
                busy = false
            }
        }
    }

    fun enqueueCommand(action: String, value: String) {
        // The only immediate (non-draft) command is a read-only inventory
        // refresh. Anything else must go through the draft safety gate.
        if (action != "inventory_refresh") {
            status = if (hebrew) {
                "הפקודה הזאת חסומה בניהול מרחוק כדי לא לנתק את המכשיר או למחוק חשבון."
            } else {
                "This command is blocked remotely so it cannot disconnect the device or delete an account."
            }
            return
        }
        if (selectedDeviceAccessExpired()) {
            status = if (hebrew) "הרשאת המנהל למכשיר הזה פגה. הפקודה לא נשלחה."
                else "Your manager access for this device has expired. The command was not sent."
            return
        }
        scope.launch {
            busy = true
            try {
                val payload = JSONObject()
                    .put("action", action)
                    .put("value", value)
                    .put("issuedAt", System.currentTimeMillis())
                val commandId = repository.createCommand(selectedDeviceId, action, payload, null)
                commandHistory = repository.recentCommands(selectedDeviceId)
                if (action == "inventory_refresh") {
                    status = if (hebrew) "נשלחה בקשת רענון. ממתין לתשובת המכשיר…" else "Refresh requested. Waiting for the device…"
                    var completed = false
                    for (attempt in 0 until 12) {
                        delay(2_500L)
                        val statuses = repository.commandStatuses(setOf(commandId))
                        val commandStatus = statuses.optJSONObject(0)?.optString("status").orEmpty()
                        if (commandStatus == "ACK") {
                            selectedApps = repository.installedApps(selectedDeviceId)
                            val rows = repository.state(selectedDeviceId)
                            selectedState = rows.optJSONObject(0)?.optJSONObject("state") ?: selectedState
                            commandHistory = repository.recentCommands(selectedDeviceId)
                            status = if (hebrew) "רשימת האפליקציות עודכנה מהמכשיר." else "The device app list is up to date."
                            completed = true
                            break
                        }
                        if (commandStatus in setOf("REJECTED", "CANCELLED", "FAILED", "EXPIRED")) {
                            status = if (hebrew) "המכשיר דחה את בקשת הרענון." else "The device rejected the refresh request."
                            completed = true
                            break
                        }
                    }
                    if (!completed) status = if (hebrew) "בקשת הרענון עדיין ממתינה. בדוק שהמכשיר מחובר." else "Refresh is still pending. Check that the device is online."
                } else {
                    status = if (hebrew) "הפקודה נשלחה וממתינה לאישור המכשיר." else "Command queued and awaiting device acknowledgement."
                }
            } catch (error: Exception) { reportError(error) }
            finally { busy = false }
        }
    }

    if (!signedIn) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onBack) { Text(if (hebrew) "חזרה" else "Back") }
                Text(if (hebrew) "ניהול מרחוק" else "Remote management", style = MaterialTheme.typography.titleLarge)
            }
            Text(if (hebrew) "התחברות לחשבון ניהול מאובטח. מכשיר מנוהל הוא הטלפון שמקבל הגדרות; מנהל הוא הטלפון ששולח אותן. אפשר להשתמש באותו חשבון בשני המכשירים." else "Sign in to your secure management account. The managed device receives settings; the administrator sends them. The same account can be used on both phones.")
            if (googleAccountEmail.isNotBlank()) {
                Text(
                    if (hebrew) "משתמש בחשבון Google מהעדכונים: $googleAccountEmail. הזן את סיסמת הניהול מרחוק של מנעול לאותו מייל, לא את סיסמת Google. אם עוד אין חשבון ניהול למייל הזה, צור אותו כאן עם אותו מייל."
                    else "Using the Google account from updates: $googleAccountEmail. Enter the Manul remote-management password for that email, not your Google password. If no management account exists for this email yet, create it here with the same email.",
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                label = { Text(if (hebrew) "דוא״ל" else "Email") },
                supportingText = {
                    if (email.isNotBlank() && !emailValid) Text(
                        if (hebrew) "יש להזין כתובת דוא״ל תקינה, לדוגמה name@example.com."
                        else "Enter a valid email address, for example name@example.com.",
                    )
                },
                isError = email.isNotBlank() && !emailValid,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(password, { password = it }, label = { Text(if (hebrew) "סיסמה" else "Password") }, supportingText = { Text(if (hebrew) "להתחברות לפחות 6 תווים; ליצירת חשבון לפחות 8." else "At least 6 characters to sign in; 8 to create an account.") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(
                adminName,
                { adminName = it },
                label = { Text(if (hebrew) "שם חובה לרישום (לא שם הטלפון)" else "Required registration name (not the phone name)") },
                supportingText = {
                    if (!adminNameValid) Text(
                        if (hebrew) "חובה לרשום שם אחר, לא שם/דגם הטלפון."
                        else "Enter a different name, not the phone name/model.",
                    )
                },
                isError = adminName.isNotBlank() && !adminNameValid,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Button(
                enabled = !busy && emailValid && password.length >= 6,
                onClick = {
                    scope.launch {
                        busy = true
                        try {
                            preferences.edit().putString("supabase_publishable_key", publishableKey).apply()
                            repository.signIn(email, password)
                            remoteAccountEmail = email.trim().lowercase()
                            preferences.edit().putString("supabase_account_email", remoteAccountEmail).apply()
                            signedIn = repository.isSignedIn
                            status = if (hebrew) "התחברת בהצלחה." else "Signed in successfully."
                        } catch (error: Exception) { reportError(error) }
                        finally { busy = false }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (hebrew) "התחברות" else "Sign in") }
            Button(
                enabled = !busy && emailValid && password.length >= 8 && adminNameValid,
                onClick = {
                    scope.launch {
                        busy = true
                        try {
                            preferences.edit().putString("supabase_publishable_key", publishableKey).apply()
                            val result = repository.signUp(email, password, adminName.trim())
                            remoteAccountEmail = email.trim().lowercase()
                            preferences.edit().putString("supabase_account_email", remoteAccountEmail).apply()
                            signedIn = repository.isSignedIn
                            status = if (signedIn) {
                                if (hebrew) "החשבון נוצר והתחברת." else "Account created and signed in."
                            } else {
                                if (hebrew) "נשלח אימייל לאימות. לאחר האימות יש להתחבר." else "Confirmation email sent. Sign in after confirming."
                            }
                            if (result.optJSONObject("user") == null) status = result.toString()
                        } catch (error: Exception) { reportError(error) }
                        finally { busy = false }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (hebrew) "יצירת חשבון" else "Create account") }
            if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.primary)
            Text(
                if (hebrew) "הסיסמה נשמרת רק בשדה ההתחברות ואינה נשלחת לשום מקום מלבד Supabase Auth."
                else "Your password is sent only to Supabase Auth.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    LaunchedEffect(signedIn, role) {
        if (signedIn && role in setOf("managed", "admin")) {
            RemoteManagementNotifications.createChannels(context, hebrew)
            androidx.core.content.ContextCompat.startForegroundService(
                context,
                Intent(context, SupabaseRemoteManagementService::class.java),
            )
        } else {
            context.stopService(Intent(context, SupabaseRemoteManagementService::class.java))
        }
    }

    LaunchedEffect(signedIn, role, deviceId, lifecycleOwner) {
        if (!signedIn) return@LaunchedEffect
        // Screen refresh only while visible; background remote work is
        // push-driven by SupabaseRemoteManagementService, not this loop.
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
        while (isActive) {
            try {
                if (role == "managed") {
                    if (numericDeviceCode == null) {
                        runCatching { repository.ensureNumericDeviceCode(deviceId) }
                            .getOrNull()?.let { code ->
                                numericDeviceCode = code
                                preferences.edit()
                                    .putString(SUPABASE_REMOTE_NUMERIC_CODE, code).apply()
                            }
                    }
                    pairingRequests = repository.pairingRequests(deviceId)
                    approvedAdmins = repository.approvedAdmins(deviceId)
                    approvedAdminsLoaded = true
                    managedMessages = repository.messages(deviceId)
                    if (managedPanel == "chat") repository.markMessagesRead(deviceId)
                } else if (role == "admin") {
                    refreshAdmin()
                }
            } catch (error: Exception) { reportError(error) }
            delay(20_000L)
        }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onBack) { Text(if (hebrew) "חזרה" else "Back") }
            Text(if (hebrew) "ניהול מרחוק" else "Remote management", style = MaterialTheme.typography.titleLarge)
        }
        Text(
            if (hebrew) "מחובר: ${remoteAccountEmail.ifBlank { repository.userId }}"
            else "Signed in: ${remoteAccountEmail.ifBlank { repository.userId }}",
            style = MaterialTheme.typography.bodySmall,
        )
        if (googleAccountEmail.isNotBlank() && remoteAccountEmail.isNotBlank() &&
            !googleAccountEmail.equals(remoteAccountEmail, ignoreCase = true)
        ) {
            Text(
                if (hebrew) "שים לב: חשבון Google בעדכונים הוא $googleAccountEmail, אבל הניהול מרחוק מחובר כ־$remoteAccountEmail. כדי לאחד, התנתק והתחבר שוב עם חשבון Google מהעדכונים."
                else "Note: the Google account in updates is $googleAccountEmail, but remote management is signed in as $remoteAccountEmail. To unify them, sign out and sign in again with the Google account from updates.",
                color = MaterialTheme.colorScheme.error,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                role = "managed"
                preferences.edit().putString(SUPABASE_REMOTE_ROLE, role).apply()
                androidx.core.content.ContextCompat.startForegroundService(context, Intent(context, SupabaseRemoteManagementService::class.java))
                status = if (hebrew) "המכשיר מוגדר כמכשיר מנוהל." else "Device set as managed."
            }, modifier = Modifier.weight(1f)) { Text((if (role == "managed") "✓ " else "") + if (hebrew) "מכשיר מנוהל" else "Managed device") }
            Button(onClick = {
                // Leaving the managed role stops the managed service, so
                // with a manager paired (or not yet known) it needs the
                // master password on this phone first.
                if (role == "managed" && (!approvedAdminsLoaded || approvedAdmins.length() > 0)) {
                    requireMasterForManagerChange("switch_to_admin")
                } else {
                    performProtectedManagerAction("switch_to_admin", "")
                }
            }, modifier = Modifier.weight(1f)) { Text((if (role == "admin") "✓ " else "") + if (hebrew) "מנהל" else "Administrator") }
        }

        Text(
            if (hebrew) "בחר את תפקיד הטלפון הזה: „מכשיר מנוהל” מקבל הגדרות ממנהל מאושר. „מנהל” שולח הגדרות למכשירים שאישרו אותו. מכשיר שרשום בשרת אינו בהכרח מחובר כרגע."
            else "Choose this phone's role: a managed device receives settings from an approved administrator; an administrator sends settings to devices that approved it. A registered device is not necessarily connected now.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.primary)
        if (role in setOf("managed", "admin")) {
            RemoteCollapsibleCard(
                title = if (hebrew) "התראות ניהול מרחוק" else "Remote management notifications",
                hebrew = hebrew,
                stateKey = "notifications",
            ) {
                Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (hebrew) "אפשר לבחור בנפרד אילו אירועים יציגו התראה בטלפון הזה."
                        else "Choose separately which events can notify this phone.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(if (hebrew) "הודעות צ'אט" else "Chat messages", modifier = Modifier.weight(1f))
                        Switch(
                            colors = manulSwitchColors(),
                            checked = chatNotificationsEnabled,
                            onCheckedChange = {
                                chatNotificationsEnabled = it
                                preferences.edit().putBoolean(RemoteManagementNotifications.PREF_CHAT_ENABLED, it).apply()
                            },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(if (hebrew) "שינויים בהגדרות המכשיר" else "Device settings changes", modifier = Modifier.weight(1f))
                        Switch(
                            colors = manulSwitchColors(),
                            checked = changeNotificationsEnabled,
                            onCheckedChange = {
                                changeNotificationsEnabled = it
                                preferences.edit().putBoolean(RemoteManagementNotifications.PREF_CHANGES_ENABLED, it).apply()
                            },
                        )
                    }
                    TextButton(onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) !=
                            android.content.pm.PackageManager.PERMISSION_GRANTED
                        ) {
                            notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            context.startActivity(
                                Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName),
                            )
                        }
                    }) {
                        Text(if (hebrew) "הרשאות וערוצי התראות ב-Android" else "Android notification permissions and channels")
                    }
                }
            }
        }

        if (role == "managed") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = { managedPanel = "management" }, modifier = Modifier.weight(1f)) {
                    Text((if (managedPanel == "management") "✓ " else "") + if (hebrew) "ניהול והרשאות" else "Management")
                }
                Button(onClick = { managedPanel = "chat" }, modifier = Modifier.weight(1f)) {
                    Text((if (managedPanel == "chat") "✓ " else "") + if (hebrew) "צ׳אט (${managedMessages.length()})" else "Chat (${managedMessages.length()})")
                }
            }
            if (managedPanel == "management") {
            RemoteCollapsibleCard(
                title = if (hebrew) "פרטי המכשיר" else "Device details",
                hebrew = hebrew,
                stateKey = "managed-device-details",
            ) {
                Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (numericDeviceCode != null) {
                            if (hebrew) "קוד מכשיר לבקשת ניהול (20 ספרות): $numericDeviceCode"
                            else "Device code for management requests (20 digits): $numericDeviceCode"
                        } else if (hebrew) {
                            "קוד המכשיר המספרי יופיע כאן אחרי רישום המכשיר לחשבון."
                        } else {
                            "The numeric device code will appear here after registering this device."
                        },
                    )
                    OutlinedTextField(
                        displayName,
                        { displayName = it },
                        label = { Text(if (hebrew) "שם חובה למכשיר (לא שם הטלפון)" else "Required device name (not the phone name)") },
                        supportingText = {
                            if (!displayNameValid) Text(
                                if (hebrew) "חובה לרשום שם אחר, לא שם/דגם הטלפון."
                                else "Enter a different name, not the phone name/model.",
                            )
                        },
                        isError = displayName.isNotBlank() && !displayNameValid,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    Text(if (hebrew) "האם לתת גישה למנהל הראשי?" else "Give the Root Admin access?")
                    Text(
                        if (hebrew) {
                            "כן: המנהל הראשי יראה בקשות מנהל למכשיר הזה ויוכל לאשר אותן. לא: המנהל הראשי לא יראה ולא יאשר בקשות למכשיר הזה; רק אישור צימוד במכשיר עצמו."
                        } else {
                            "Yes: the Root Admin can see and approve manager requests for this device. No: the Root Admin cannot see or approve requests for this device; only pairing approval on the device itself."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                rootAdminAccessAllowed = true
                                rootAdminAccessChosen = true
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                (if (rootAdminAccessChosen && rootAdminAccessAllowed) "✓ " else "") +
                                    if (hebrew) "כן, לתת גישה" else "Yes, allow",
                            )
                        }
                        Button(
                            onClick = {
                                rootAdminAccessAllowed = false
                                rootAdminAccessChosen = true
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                (if (rootAdminAccessChosen && !rootAdminAccessAllowed) "✓ " else "") +
                                    if (hebrew) "לא, בלי גישה" else "No access",
                            )
                        }
                    }
                    if (!rootAdminAccessChosen) Text(
                        if (hebrew) "בחרו כן או לא לגישת המנהל הראשי לפני הרישום."
                        else "Choose yes or no for Root Admin access before registering.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Button(onClick = {
                        // Updating registration can opt out of Root Admin
                        // access, which disconnects a paired Root Admin on
                        // the server. With any manager paired (or the list
                        // not loaded yet) that needs the master password.
                        if (!approvedAdminsLoaded || approvedAdmins.length() > 0) {
                            requireMasterForManagerChange("register_update")
                        } else {
                            performProtectedManagerAction("register_update", "")
                        }
                    }, enabled = !busy && displayNameValid && rootAdminAccessChosen, modifier = Modifier.fillMaxWidth()) {
                        Text(if (hebrew) "רישום / עדכון מכשיר" else "Register / update device")
                    }
                }
            }
            RemoteCollapsibleCard(
                title = "${if (hebrew) "מנהלים שאושרו" else "Approved administrators"} · ${approvedAdmins.length()}",
                hebrew = hebrew,
                stateKey = "approved-administrators",
            ) {
                Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (approvedAdmins.length() == 0) Text(if (hebrew) "אין מנהלים מאושרים." else "No approved administrators.")
            for (index in 0 until approvedAdmins.length()) {
                val admin = approvedAdmins.optJSONObject(index) ?: continue
                RemoteCollapsibleCard(
                    title = admin.optString("admin_name").ifBlank {
                        if (hebrew) "מנהל מאושר" else "Approved administrator"
                    },
                    hebrew = hebrew,
                    stateKey = "approved-admin:$index:${admin.optString("admin_uid")}",
                ) {
                    Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(admin.optString("admin_uid"), style = MaterialTheme.typography.bodySmall)
                        managerExpiryLabel(admin, hebrew)?.let { expiryLabel ->
                            Text(
                                expiryLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isManagerAccessExpired(admin)) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                        // Revoking stays available even after expiry, to
                        // clean up — but always only after a fresh master
                        // password verification on this managed phone.
                        TextButton(
                            enabled = !busy,
                            onClick = {
                                requireMasterForManagerChange(
                                    "revoke_admin",
                                    admin.optString("admin_uid"),
                                )
                            },
                        ) { Text(if (hebrew) "ביטול הרשאה" else "Revoke access") }
                    }
                }
            }
                }
            }
            RemoteCollapsibleCard(
                title = "${if (hebrew) "בקשות הרשאה לניהול המכשיר" else "Requests for permission to manage this device"} · ${pairingRequests.length()}",
                hebrew = hebrew,
                stateKey = "pairing-requests",
            ) {
                Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (hebrew) "רק לאחר אישור מפורש כאן האדם יקבל הרשאת מנהל למכשיר."
                else "A requester becomes an approved administrator only after you approve here.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (pairingRequests.length() == 0) {
                Text(if (hebrew) "אין בקשות הרשאה ממתינות." else "No pending permission requests.")
            }
            for (index in 0 until pairingRequests.length()) {
                val request = pairingRequests.optJSONObject(index) ?: continue
                RemoteCollapsibleCard(
                    title = request.optString("admin_name").ifBlank {
                        if (hebrew) "בקשת הרשאה" else "Permission request"
                    },
                    hebrew = hebrew,
                    stateKey = "pairing-request:$index:${request.optString("id")}",
                ) {
                    Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(request.optString("admin_uid"), style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = !busy,
                                onClick = {
                                    // Granting a manager requires the master
                                    // password too, so the manager can never
                                    // later be cancelled without one.
                                    requireMasterForManagerChange(
                                        "approve_pairing",
                                        request.optString("id"),
                                    )
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text(if (hebrew) "אישור הרשאת ניהול" else "Approve management access") }
                            TextButton(
                                enabled = !busy,
                                onClick = {
                                    scope.launch {
                                        busy = true
                                        try {
                                            repository.decidePairing(request.optString("id"), false)
                                            pairingRequests = repository.pairingRequests(deviceId)
                                            status = if (hebrew) "בקשת ההרשאה נדחתה." else "Permission request rejected."
                                        } catch (error: Exception) {
                                            reportError(error)
                                        } finally {
                                            busy = false
                                        }
                                    }
                                },
                            ) { Text(if (hebrew) "דחייה" else "Reject") }
                        }
                    }
                }
            }
                }
            }
            RemoteCollapsibleCard(
                title = if (hebrew) "בקשת פתיחה" else "Unlock request",
                hebrew = hebrew,
                stateKey = "managed-unlock-request",
            ) {
                Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (hebrew) "רשום כמה דקות אתה מבקש, למשל 5 או 15. המנהל יכול לאשר את הזמן שרשמת, לשנות אותו או לדחות."
                else "Write how many minutes you are requesting, for example 5 or 15. The administrator can approve it as written, change it, or reject it.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = unlockRequestMinutes,
                onValueChange = { unlockRequestMinutes = it.filter { ch -> ch.isDigit() }.take(4) },
                label = { Text(if (hebrew) "דקות מבוקשות" else "Requested minutes") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            val requestedMinutes = unlockRequestMinutes.toIntOrNull()
            Button(enabled = !busy && requestedMinutes != null && requestedMinutes in 1..MAX_UNLOCK_MINUTES, onClick = {
                val minutes = requestedMinutes ?: return@Button
                scope.launch {
                    busy = true
                    try {
                        repository.createUnlockRequest(deviceId, minutes)
                        status = if (hebrew) "בקשת פתיחה ל-$minutes דקות נשלחה למנהל." else "A $minutes-minute unlock request was sent to the administrator."
                    } catch (error: Exception) { reportError(error) }
                    finally { busy = false }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(if (hebrew) "שליחת בקשת פתיחה" else "Send unlock request") }
                }
            }
            }
            if (managedPanel == "chat") {
                RemoteCollapsibleCard(
                    title = "${if (hebrew) "צ׳אט עם המנהל" else "Chat with administrator"} · ${managedMessages.length()}",
                    hebrew = hebrew,
                    stateKey = "managed-chat",
                ) {
                    Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (hebrew) "הודעות ועדכונים במקום אחד, בנפרד מהגדרות הניהול." else "Messages and updates in one place, separate from management settings.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(
                            enabled = !busy,
                            onClick = {
                                val refreshTargetId = deviceId
                                scope.launch {
                                    busy = true
                                    try {
                                        val refreshed = repository.messages(refreshTargetId)
                                        if (deviceId == refreshTargetId && managedPanel == "chat") {
                                            managedMessages = refreshed
                                            repository.markMessagesRead(refreshTargetId)
                                            status = if (hebrew) "ההודעות עודכנו." else "Messages refreshed."
                                        }
                                    } catch (error: Exception) {
                                        if (deviceId == refreshTargetId) reportError(error)
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                        ) { Text(if (hebrew) "רענון הודעות" else "Refresh messages") }
            for (index in 0 until managedMessages.length()) {
                val item = managedMessages.optJSONObject(index) ?: continue
                val rawMessage = item.optString("message")
                val messageText = if (rawMessage.startsWith("[DEVICE_SETTING_CHANGE]")) {
                    "⚙️ " + rawMessage.removePrefix("[DEVICE_SETTING_CHANGE]").trim()
                } else rawMessage
                Text("${if (item.optString("sender_role") == "ADMIN") (if (hebrew) "מנהל" else "Administrator") else (if (hebrew) "מכשיר מנוהל" else "Managed device")}: $messageText", style = MaterialTheme.typography.bodyMedium)
                val messageId = item.optString("id")
                if (item.optBoolean("is_pinned")) {
                    Text(if (hebrew) "📌 הודעה מוצמדת" else "📌 Pinned message", color = MaterialTheme.colorScheme.primary)
                }
                TextButton(
                    enabled = !busy && messageId.isNotBlank(),
                    onClick = {
                        scope.launch {
                            busy = true
                            try {
                                repository.setMessagePinned(deviceId, messageId, !item.optBoolean("is_pinned"))
                                managedMessages = repository.messages(deviceId)
                            } catch (error: Exception) { reportError(error) }
                            finally { busy = false }
                        }
                    },
                ) {
                    Text(if (item.optBoolean("is_pinned")) {
                        if (hebrew) "ביטול הצמדה" else "Unpin"
                    } else {
                        if (hebrew) "הצמדת הודעה" else "Pin message"
                    })
                }
            }
            OutlinedTextField(managedMessageDraft, { managedMessageDraft = it }, label = { Text(if (hebrew) "הודעה למנהל" else "Message administrator") }, modifier = Modifier.fillMaxWidth())
            Button(enabled = !busy && managedMessageDraft.isNotBlank(), onClick = {
                scope.launch {
                    busy = true
                    try {
                        repository.sendMessage(deviceId, "MANAGED", managedMessageDraft)
                        managedMessageDraft = ""
                        // A refresh failure after a successful send must not
                        // look like a send failure (duplicate resend).
                        try {
                            managedMessages = repository.messages(deviceId)
                        } catch (error: Exception) {
                            if (error is kotlinx.coroutines.CancellationException) throw error
                        }
                    } catch (error: Exception) { reportError(error) }
                    finally { busy = false }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(if (hebrew) "שליחת הודעה" else "Send message") }
                    }
                }
            }
            Text(if (hebrew) "המכשיר מדווח את ההגדרות, ההגנות, האפליקציות ולוחות הזמנים שלו. מנהל מאושר יכול לשנות רק פעולות שנתמכות ומאושרות במכשיר." else "The device reports its settings, protections, apps and schedules. Approved administrators can change only supported actions authorized on the device.")
        } else if (role == "admin") {
            if (selectedDeviceId.isNotBlank() && !selectedDeviceAccessExpired()) {
                Button(
                    onClick = {
                        adminPanel = "settings"
                        remoteDestination = RemoteMirrorDestination.SETTINGS
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (hebrew) "עריכת הגדרות של ${selectedDeviceName()}"
                        else "Edit settings of ${selectedDeviceName()}",
                    )
                }
                Text(
                    if (hebrew) "ההגדרות של המכשיר הנבחר נמצאות למטה, באותו סדר כמו באפליקציה אצלו. שינוי נכנס לטיוטה ונשלח בשמירה."
                    else "The selected device's settings are below, in the same order as in its app. Edits enter a draft and send on save.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (devices.length() == 0) {
                Text(
                    if (hebrew) "עדיין אין מכשיר שאישר אותך כמנהל, ולכן אין הגדרות של מכשיר אחר לערוך. יש לצמד מכשיר עם קוד 20 הספרות שלו ולאשר את הבקשה במכשיר המנוהל."
                    else "No device has approved you as administrator yet, so there are no other-device settings to edit. Pair a device with its 20-digit code and approve the request on the managed device.",
                    color = MaterialTheme.colorScheme.error,
                )
            }
            RemoteCollapsibleCard(
                title = if (hebrew) {
                    "אישור מנהל ראשי" +
                        if (isRootAdmin && pendingManagerRequests.length() > 0) {
                            " · ${pendingManagerRequests.length()} ממתינות"
                        } else ""
                } else {
                    "Root Admin approval" +
                        if (isRootAdmin && pendingManagerRequests.length() > 0) {
                            " · ${pendingManagerRequests.length()} pending"
                        } else ""
                },
                hebrew = hebrew,
                stateKey = "root-admin-approval",
                initiallyExpanded = isRootAdmin && pendingManagerRequests.length() > 0,
            ) {
                Column(
                    Modifier.padding(horizontal = 14.dp).padding(bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        if (hebrew) {
                            "במכשיר שבחר לאפשר מנהל ראשי, מנהל חדש צריך קודם אישור מנהל ראשי, " +
                                "ורק אחר כך נשלח צימוד שבעל המכשיר מאשר במכשיר עצמו. " +
                                "במכשיר שלא אפשר, הצימוד הולך ישר לבעל המכשיר."
                        } else {
                            "On a device that allowed Root Admin access, a new manager first needs " +
                                "Root Admin approval; pairing is then still approved by the device " +
                                "owner on the device. Opted-out devices pair directly with the owner."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!isRootAdmin) {
                        Text(
                            if (hebrew) "החשבון הזה אינו המנהל הראשי, ולכן בקשות ממתינות לא מוצגות כאן."
                            else "This account is not the Root Admin, so pending requests are not shown here.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else if (pendingManagerRequests.length() == 0) {
                        Text(
                            if (hebrew) "אין בקשות מנהל ממתינות לאישור מנהל ראשי."
                            else "No manager requests are waiting for Root Admin approval.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        for (index in 0 until pendingManagerRequests.length()) {
                            val request = pendingManagerRequests.optJSONObject(index) ?: continue
                            val requestId = request.optString("id")
                            if (requestId.isBlank()) continue
                            val requesterName = request.optString("requester_name")
                                .ifBlank { if (hebrew) "מנהל" else "Manager" }
                            Text(
                                if (hebrew) "$requesterName מבקש לנהל מכשיר שהתיר מנהל ראשי."
                                else "$requesterName asks to manage a device that allowed Root Admin.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(enabled = !busy, onClick = {
                                    scope.launch {
                                        busy = true
                                        try {
                                            repository.decideManagerAccessRequest(requestId, true)
                                            pendingManagerRequests =
                                                repository.pendingManagerRequests()
                                            status = if (hebrew) {
                                                "המנהל אושר על ידי המנהל הראשי. עכשיו הוא שולח צימוד ובעל המכשיר מאשר במכשיר."
                                            } else {
                                                "Manager approved by the Root Admin. Pairing still needs owner approval on the device."
                                            }
                                        } catch (error: Exception) { reportError(error) }
                                        finally { busy = false }
                                    }
                                }) { Text(if (hebrew) "אישור מנהל ראשי" else "Approve") }
                                TextButton(enabled = !busy, onClick = {
                                    scope.launch {
                                        busy = true
                                        try {
                                            repository.decideManagerAccessRequest(requestId, false)
                                            pendingManagerRequests =
                                                repository.pendingManagerRequests()
                                            status = if (hebrew) "בקשת המנהל נדחתה."
                                            else "Manager request rejected."
                                        } catch (error: Exception) { reportError(error) }
                                        finally { busy = false }
                                    }
                                }) { Text(if (hebrew) "דחייה" else "Reject") }
                            }
                        }
                    }
                }
            }
            RemoteCollapsibleCard(
                title = if (hebrew) "צימוד מכשיר" else "Pair a device",
                hebrew = hebrew,
                stateKey = "pair-device",
            ) {
                Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (hebrew) "איך מצמדים: 1) במכשיר המנוהל בוחרים „מכשיר מנוהל” ורושמים אותו. 2) מעתיקים משם את קוד 20 הספרות לכאן. 3) שולחים בקשה ומאשרים אותה במכשיר המנוהל עם סיסמת המנהל שם. האישור נותן למנהל לשלוח הגדרות שיוחלו אוטומטית."
                        else "How pairing works: 1) On the managed device choose Managed device and register it. 2) Copy its 20-digit code here. 3) Send the request and approve it on the managed device with its administrator password. Approval lets the administrator send settings that apply automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        adminDeviceId,
                        { adminDeviceId = it.filter(Char::isDigit).take(20) },
                        label = { Text(if (hebrew) "קוד 20 הספרות מהמכשיר המנוהל" else "20-digit code from the managed device") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Number,
                        ),
                    )
                    OutlinedTextField(
                        adminName,
                        { adminName = it },
                        label = { Text(if (hebrew) "שם חובה למנהל (לא שם הטלפון)" else "Required administrator name (not the phone name)") },
                        supportingText = {
                            if (!adminNameValid) Text(
                                if (hebrew) "חובה לרשום שם אחר, לא שם/דגם הטלפון."
                                else "Enter a different name, not the phone name/model.",
                            )
                        },
                        isError = adminName.isNotBlank() && !adminNameValid,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    Button(
                        enabled = !busy && adminDeviceId.length == 20 && adminDeviceId.all { it.isDigit() } && adminDeviceId != deviceId && adminNameValid,
                        onClick = {
                        scope.launch {
                            busy = true
                            try {
                                preferences.edit().putString(PREF_REMOTE_CUSTOM_ADMIN_NAME, adminName.trim()).apply()
                                // The code is numeric and unique per device;
                                // resolve it to that device before pairing.
                                val targetDeviceId = repository.resolveNumericDeviceCode(adminDeviceId)
                                require(targetDeviceId != deviceId) {
                                    if (hebrew) "זה הקוד של המכשיר הזה עצמו."
                                    else "This is this device's own code."
                                }
                                // Root Admin gate, client-side only: the
                                // server pieces already exist, so an
                                // opted-in device gets pre-approval
                                // before any pairing request is sent.
                                // If the gate check itself fails, fail
                                // closed instead of bypassing it.
                                val gate = rootAdminGate(
                                    deviceAllowsRootAdmin =
                                        repository.deviceRootAdminAccessAllowed(targetDeviceId),
                                    requesterIsRootAdmin =
                                        runCatching { repository.isRootAdmin() }
                                            .getOrDefault(false),
                                    requestStatus = null,
                                    requestExpiresAtEpochMs = null,
                                    nowEpochMs = System.currentTimeMillis(),
                                ).let { preliminary ->
                                    if (preliminary != RootAdminGate.REQUEST_ROOT_ADMIN) {
                                        preliminary
                                    } else {
                                        val mine = repository
                                            .myManagerAccessRequest(targetDeviceId)
                                            .optJSONObject(0)
                                        rootAdminGate(
                                            deviceAllowsRootAdmin = true,
                                            requesterIsRootAdmin = false,
                                            requestStatus = mine?.optString("status"),
                                            requestExpiresAtEpochMs = mine
                                                ?.optString("expires_at")
                                                ?.takeIf { it.isNotBlank() }
                                                ?.let {
                                                    runCatching {
                                                        java.time.Instant.parse(it)
                                                            .toEpochMilli()
                                                    }.getOrNull()
                                                },
                                            nowEpochMs = System.currentTimeMillis(),
                                        )
                                    }
                                }
                                status = when (gate) {
                                    RootAdminGate.DIRECT_PAIRING,
                                    RootAdminGate.PAIRING_APPROVED -> {
                                        repository.createPairingRequest(
                                            targetDeviceId, adminName.trim(),
                                        )
                                        if (hebrew) {
                                            "בקשת הצימוד נשלחה. יש לאשר אותה במכשיר המנוהל."
                                        } else {
                                            "Pairing request sent. Approve it on the managed device."
                                        }
                                    }
                                    RootAdminGate.WAIT_ROOT_ADMIN -> if (hebrew) {
                                        "הבקשה ממתינה לאישור המנהל הראשי. אחרי האישור לחץ שוב שליחת בקשת צימוד."
                                    } else {
                                        "Waiting for Root Admin approval. After approval, tap send pairing again."
                                    }
                                    RootAdminGate.REQUEST_ROOT_ADMIN -> {
                                        try {
                                            repository.createManagerAccessRequest(
                                                targetDeviceId, adminName.trim(),
                                            )
                                            if (hebrew) {
                                                "נשלחה בקשה לאישור המנהל הראשי. אחרי האישור לחץ שוב שליחת בקשת צימוד, ובעל המכשיר יאשר במכשיר."
                                            } else {
                                                "Root Admin approval requested. After approval, tap send pairing again; the owner then approves on the device."
                                            }
                                        } catch (error: ManagerNotificationException) {
                                            pendingNotificationRequestId = error.requestId
                                            pendingNotificationDeviceId = targetDeviceId
                                            if (hebrew) {
                                                "הבקשה נוצרה וממתינה לאישור המנהל הראשי; הודעת המייל אליו נכשלה, אבל הבקשה עצמה קיימת."
                                            } else {
                                                "Request created and waiting for the Root Admin; the email notice failed, but the request exists."
                                            }
                                        }
                                    }
                                }
                            } catch (error: Exception) { reportError(error) }
                            finally { busy = false }
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text(if (hebrew) "שליחת בקשת צימוד" else "Send pairing request") }
                }
            }
            RemoteCollapsibleCard(
                title = "${if (hebrew) "מכשירים שאישרו אותך" else "Devices that approved you"} · ${devices.length()}",
                hebrew = hebrew,
                stateKey = "approved-devices",
                initiallyExpanded = true,
            ) {
                Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (devices.length() == 0) Text(if (hebrew) "עדיין אין מכשירים מאושרים." else "No approved devices yet.")
            for (index in 0 until devices.length()) {
                val device = devices.optJSONObject(index) ?: continue
                val nested = device.optJSONObject("devices") ?: JSONObject()
                val id = device.optString("device_id")
                RemoteCollapsibleCard(
                    title = nested.optString("display_name", id).ifBlank { id } +
                        if (selectedDeviceId == id && !isManagerAccessExpired(device)) {
                            if (hebrew) " · נבחר" else " · Selected"
                        } else if (isManagerAccessExpired(device)) {
                            if (hebrew) " · ההרשאה פגה" else " · Access expired"
                        } else "",
                    hebrew = hebrew,
                    stateKey = "approved-device:$id",
                    initiallyExpanded = selectedDeviceId == id,
                ) {
                    Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(id, style = MaterialTheme.typography.bodySmall)
                        val state = nested.optJSONObject("device_state")?.optJSONObject("state") ?: JSONObject()
                        val battery = state.opt("battery_percent")
                        if (battery != null && battery != JSONObject.NULL) {
                            Text("${if (hebrew) "סוללה" else "Battery"}: $battery% · ${if (hebrew) "גרסה" else "Version"}: ${state.optString("app_version", nested.optString("app_version"))}")
                        } else {
                            Text("${if (hebrew) "גרסת אפליקציה" else "App version"}: ${nested.optString("app_version", "—")}")
                        }
                        Text("${if (hebrew) "דיווח אחרון" else "Last seen"}: ${nested.optString("last_seen", "—")}", style = MaterialTheme.typography.bodySmall)
                        val accessExpired = isManagerAccessExpired(device)
                        managerExpiryLabel(device, hebrew)?.let { expiryLabel ->
                            Text(
                                expiryLabel + if (accessExpired) {
                                    if (hebrew) " אי אפשר לנהל את המכשיר עד לאישור חדש."
                                    else " This device cannot be managed until access is approved again."
                                } else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (accessExpired) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                        Text(if (selectedDeviceId == id && !accessExpired) (if (hebrew) "נבחר" else "Selected") else "")
                        Button(enabled = !accessExpired && !busy, onClick = {
                            if (selectedDeviceId.isNotBlank() && selectedDeviceId != id &&
                                pendingChanges.length() > 0
                            ) {
                                status = if (hebrew) {
                                    "יש טיוטה שלא נשלחה במכשיר הנוכחי. אפשר לשמור ולשלוח אותה או לבטל אותה לפני מעבר למכשיר אחר."
                                } else {
                                    "The current device has an unsent draft. Save and send it, or discard it, before switching devices."
                                }
                            } else if (selectedDeviceId == id) {
                                // Already selected (auto-selected on refresh):
                                // open its settings instead of doing nothing.
                                adminPanel = "settings"
                                remoteDestination = RemoteMirrorDestination.SETTINGS
                                status = if (hebrew) {
                                    "הגדרות המכשיר נמצאות למטה. שינוי נכנס לטיוטה ונשלח בשמירה."
                                } else {
                                    "The device settings are below. Edits enter a draft and send on save."
                                }
                            } else if (selectedDeviceId != id) {
                                val wasWaitingForAck = awaitingAcknowledgementIds.isNotEmpty()
                                if (wasWaitingForAck) {
                                    status = if (hebrew) {
                                        "המעבר בוצע. פקודות שכבר נשלחו למכשיר הקודם ממשיכות בתור; אפשר לבדוק את מצבן בהיסטוריית הפקודות."
                                    } else {
                                        "Switched devices. Commands already sent to the previous device remain queued; check their status in command history."
                                    }
                                }
                                selectedDeviceId = id
                                // Switch the entire management context atomically from the UI's
                                // perspective. Clear every device-scoped value first so the
                                // previous device's chat, app list, unlock requests, and command
                                // history can never appear under the newly selected device.
                                selectedState = JSONObject()
                                mirrorSession = RemoteSettingsMirrorSession(
                                    deviceId = id,
                                    baseStateVersion = 0L,
                                    snapshot = JSONObject(),
                                )
                                selectedApps = JSONArray()
                                messages = JSONArray()
                                messageDraft = ""
                                unlockRequests = JSONArray()
                                commandHistory = JSONArray()
                                pendingChanges = JSONObject()
                                pendingBatchId = java.util.UUID.randomUUID().toString()
                                awaitingAcknowledgementIds = emptySet()
                                mirrorRevision += 1
                                scope.launch {
                                    try {
                                        val rows = repository.state(id)
                                        if (selectedDeviceId != id) return@launch
                                        selectedState = rows.optJSONObject(0)?.optJSONObject("state") ?: JSONObject()
                                        mirrorSession = RemoteSettingsMirrorSession(
                                            deviceId = id,
                                            baseStateVersion = selectedState.optLong("state_version", 0L),
                                            snapshot = selectedState,
                                        )

                                        val apps = repository.installedApps(id)
                                        if (selectedDeviceId != id) return@launch
                                        selectedApps = apps

                                        val unlocks = repository.unlockRequests(id)
                                        if (selectedDeviceId != id) return@launch
                                        unlockRequests = unlocks

                                        val chat = repository.messages(id)
                                        if (selectedDeviceId != id) return@launch
                                        messages = chat
                                        if (adminPanel == "chat") {
                                            repository.markMessagesRead(id)
                                            if (selectedDeviceId != id) return@launch
                                        }

                                        val history = repository.recentCommands(id)
                                        if (selectedDeviceId != id) return@launch
                                        commandHistory = history
                                        mirrorSession.acknowledge(selectedState)
                                        status = if (hebrew) {
                                            "המכשיר, ההגדרות, האפליקציות והצ׳אט עודכנו למכשיר שנבחר."
                                        } else {
                                            "Device, settings, apps, and chat are now loaded for the selected device."
                                        }
                                    } catch (error: Exception) {
                                        if (selectedDeviceId == id) reportError(error)
                                    }
                                }
                            }
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                if (accessExpired) {
                                    if (hebrew) "הרשאת המנהל פגה" else "Manager access expired"
                                } else if (hebrew) "עריכת הגדרות המכשיר" else "Edit device settings",
                            )
                        }
                        TextButton(
                            enabled = !busy && id.isNotBlank(),
                            onClick = {
                                pendingDeleteManagedDevice = id to
                                    nested.optString("display_name", id).ifBlank { id }
                            },
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (hebrew) "הסרת המכשיר מהרשימה שלי" else "Delete device")
                        }
                    }
                }
            }
                }
            }
            if (selectedDeviceId.isNotBlank() && selectedDeviceAccessExpired()) {
                Text(
                    if (hebrew) "הרשאת המנהל למכשיר הנבחר פגה, ולכן מסכי הניהול חסומים עד לאישור חדש."
                    else "Manager access for the selected device has expired, so the management panels are blocked until access is approved again.",
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (selectedDeviceId.isNotBlank() && !selectedDeviceAccessExpired()) {
                if (selectedState.length() == 0 || !selectedState.has("settings")) {
                    Text(
                        if (hebrew) {
                            "המכשיר רשום, אבל עדיין לא דיווח את מצב ההגדרות שלו. לכן אי אפשר לשלוח שינויים עד שהסנכרון מהמכשיר יצליח."
                        } else {
                            "The device is registered but has not reported its settings yet. Changes are disabled until device sync succeeds."
                        },
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                val canApplyDevicePolicy = selectedState.optBoolean("device_owner")
                val remoteCategoryId = RemoteMirrorDestination.categoryId(remoteDestination)
                val remoteCategory = remoteMirrorCategory(remoteCategoryId)
                val showRemoteHome = adminPanel == "settings" &&
                    remoteDestination == RemoteMirrorDestination.HOME
                val showRemoteSettingsHome = adminPanel == "settings" &&
                    remoteDestination == RemoteMirrorDestination.SETTINGS
                val showRemoteDetail = adminPanel == "settings" &&
                    !showRemoteHome && !showRemoteSettingsHome
                val openRemoteChat: () -> Unit = {
                    adminPanel = "chat"
                    val chatDeviceId = selectedDeviceId
                    scope.launch {
                        try {
                            messages = repository.messages(chatDeviceId)
                            if (selectedDeviceId == chatDeviceId && adminPanel == "chat") {
                                repository.markMessagesRead(chatDeviceId)
                            }
                        } catch (error: Exception) {
                            if (selectedDeviceId == chatDeviceId) reportError(error)
                        }
                    }
                }
                if (pendingChanges.length() > 0) {
                    Card(
                        colors = manulCardColors(),
                        shape = ManulShapes.medium,
                        border = androidx.compose.material3.CardDefaults.outlinedCardBorder(),
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                if (hebrew) {
                                    "טיוטה ל${selectedDeviceName()}: ${pendingChanges.length()} שינויים טרם נשלחו"
                                } else {
                                    "Draft for ${selectedDeviceName()}: ${pendingChanges.length()} changes not sent yet"
                                },
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    enabled = !busy,
                                    onClick = { saveChanges() },
                                    modifier = Modifier.weight(1f),
                                ) { Text(if (hebrew) "שמירה ושליחה" else "Save and send") }
                                TextButton(
                                    enabled = !busy,
                                    onClick = { discardChanges() },
                                    modifier = Modifier.weight(1f),
                                ) { Text(if (hebrew) "ביטול טיוטה" else "Discard draft") }
                            }
                        }
                    }
                }
                if (showRemoteHome) {
                    RemoteMirrorHome(
                        hebrew = hebrew,
                        deviceName = selectedDeviceName(),
                        reportedState = selectedState,
                        previewState = previewState,
                        pendingCount = pendingChanges.length(),
                        onOpenSettings = {
                            remoteDestination = RemoteMirrorDestination.SETTINGS
                        },
                        onOpenActive = {
                            remoteDestination = RemoteMirrorDestination.ACTIVE
                        },
                        onOpenUpdates = {
                            remoteDestination = RemoteMirrorDestination.UPDATES
                        },
                        onOpenChat = openRemoteChat,
                        onOpenCommands = {
                            remoteDestination = RemoteMirrorDestination.COMMANDS
                        },
                    )
                } else if (showRemoteSettingsHome) {
                    RemoteMirrorSettingsHome(
                        hebrew = hebrew,
                        onBack = { remoteDestination = RemoteMirrorDestination.HOME },
                        onCategory = { category ->
                            remoteDestination = RemoteMirrorDestination.category(category.id)
                        },
                        onPermissions = {
                            remoteDestination = RemoteMirrorDestination.PERMISSIONS
                        },
                        onHealth = {
                            remoteDestination = RemoteMirrorDestination.HEALTH
                        },
                    )
                } else if (showRemoteDetail) {
                    val detailTitle = when {
                        remoteCategory != null ->
                            if (hebrew) remoteCategory.titleHe else remoteCategory.titleEn
                        remoteDestination == RemoteMirrorDestination.ACTIVE ->
                            if (hebrew) "פעיל עכשיו" else "Active now"
                        remoteDestination == RemoteMirrorDestination.COMMANDS ->
                            if (hebrew) "טיוטה ומצב פקודות" else "Draft and command status"
                        remoteDestination == RemoteMirrorDestination.PERMISSIONS ->
                            if (hebrew) "כל ההרשאות והגדרות החובה" else "All required permissions & settings"
                        remoteDestination == RemoteMirrorDestination.HEALTH ->
                            if (hebrew) "תקינות המכשיר" else "Device health"
                        remoteDestination == RemoteMirrorDestination.UPDATES ->
                            if (hebrew) "מרכז עדכונים" else "Updates center"
                        else -> if (hebrew) "הגדרות" else "Settings"
                    }
                    RemoteMirrorPageHeader(
                        title = detailTitle,
                        hebrew = hebrew,
                        subtitle = if (hebrew) {
                            "הערכים הם כפי שדווחו מ${selectedDeviceName()}. שינוי נכנס לטיוטה של המכשיר הזה בלבד."
                        } else {
                            "Values are as reported by ${selectedDeviceName()}. Edits enter this device's draft only."
                        },
                        onBack = {
                            remoteDestination = if (remoteCategory != null ||
                                remoteDestination == RemoteMirrorDestination.PERMISSIONS ||
                                remoteDestination == RemoteMirrorDestination.HEALTH
                            ) {
                                RemoteMirrorDestination.SETTINGS
                            } else {
                                RemoteMirrorDestination.HOME
                            }
                        },
                    )
                    if (remoteCategoryId == "protection") {
                        RemoteMirrorLockedNote(
                            hebrew = hebrew,
                            textHe = "מכסת הזמן לאפליקציות אינה מדווחת עדיין מהמכשיר בגרסה הזאת, ולכן אי אפשר לשנות אותה מרחוק בלי להציג ערך שגוי. שינוי מכסה נעשה במכשיר עצמו.",
                            textEn = "App time quotas are not reported by the device in this version yet, so they cannot be changed remotely without showing a wrong value. Quotas change on the device itself.",
                        )
                    }
                    if (remoteCategoryId == "schedules") {
                        RemoteMirrorLockedNote(
                            hebrew = hebrew,
                            textHe = "לוחות הזמנים מדווחים מהמכשיר וניתנים להפעלה או כיבוי בטיוטה. אזורי מיקום אינם מדווחים עדיין, ולכן הם לא מוצגים כפקד פעיל.",
                            textEn = "Schedules are reported by the device and can be enabled or disabled in the draft. Location zones are not reported yet, so they are not shown as an active control.",
                        )
                    }
                    if (remoteCategoryId == "system") {
                        val frpEnabled = previewState.optJSONObject("settings")
                            ?.optJSONObject("protections")?.optBoolean("frp", false) == true
                        RemoteMirrorLockedNote(
                            hebrew = hebrew,
                            textHe = "הגנת FRP מותאמת: ${if (frpEnabled) "פעילה" else "לא פעילה"} במכשיר. שינוי חשבונות FRP נעשה רק במכשיר עצמו, כדי לא לחסום שחזור חשבון מרחוק.",
                            textEn = "Custom FRP: ${if (frpEnabled) "active" else "inactive"} on the device. FRP accounts change only on the device itself, so account recovery cannot be blocked remotely.",
                        )
                    }
                } else if (adminPanel == "chat") {
                    RemoteMirrorPageHeader(
                        title = if (hebrew) "צ׳אט עם ${selectedDeviceName()}" else "Chat with ${selectedDeviceName()}",
                        hebrew = hebrew,
                        onBack = {
                            adminPanel = "settings"
                            remoteDestination = RemoteMirrorDestination.HOME
                        },
                    )
                }
                Button(
                    enabled = !busy && awaitingAcknowledgementIds.isEmpty(),
                    onClick = { showFinishManagementConfirmation = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (pendingChanges.length() > 0) {
                            if (hebrew) "סיום ניהול ואישור שליחת הכול (${pendingChanges.length()})"
                            else "Finish management and approve sending all (${pendingChanges.length()})"
                        } else {
                            if (hebrew) "סיום ניהול ${selectedDeviceName()}"
                            else "Finish managing ${selectedDeviceName()}"
                        },
                    )
                }
                if (showFinishManagementConfirmation) {
                    AlertDialog(
                        onDismissRequest = { showFinishManagementConfirmation = false },
                        title = {
                            Text(if (hebrew) "סיום ניהול ${selectedDeviceName()}" else "Finish managing ${selectedDeviceName()}")
                        },
                        text = {
                            Text(
                                if (pendingChanges.length() > 0) {
                                    if (hebrew) "לשלוח עכשיו את כל ${pendingChanges.length()} השינויים למכשיר? הם יוחלו אוטומטית, ואם המכשיר לא מחובר יחכו בתור עד 48 שעות."
                                    else "Send all ${pendingChanges.length()} changes to the device now? They apply automatically, or wait in the queue for up to 48 hours if it is offline."
                                } else {
                                    if (hebrew) "אין שינויים ממתינים. לסיים את ניהול המכשיר הזה?"
                                    else "There are no pending changes. Finish managing this device?"
                                },
                            )
                        },
                        confirmButton = {
                            Button(onClick = {
                                showFinishManagementConfirmation = false
                                if (pendingChanges.length() > 0) {
                                    saveChanges()
                                } else {
                                    selectedDeviceId = ""
                                    adminPanel = "settings"
                                    selectedState = JSONObject()
                                    selectedApps = JSONArray()
                                    messages = JSONArray()
                                    messageDraft = ""
                                    unlockRequests = JSONArray()
                                    commandHistory = JSONArray()
                                    status = if (hebrew) "ניהול המכשיר הסתיים." else "Device management finished."
                                }
                            }) {
                                Text(
                                    if (pendingChanges.length() > 0) {
                                        if (hebrew) "אישור ושליחת הכול" else "Approve and send all"
                                    } else {
                                        if (hebrew) "סיום" else "Finish"
                                    },
                                )
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showFinishManagementConfirmation = false }) {
                                Text(if (hebrew) "חזרה לניהול" else "Back to management")
                            }
                        },
                    )
                }
                if (showRemoteDetail) {
                if (remoteDestination == RemoteMirrorDestination.COMMANDS) RemoteCollapsibleCard(
                    title = "${if (hebrew) "שינויים במכשיר הנבחר" else "Changes for selected device"} · ${pendingChanges.length()}",
                    hebrew = hebrew,
                    stateKey = "selected-device-changes:$selectedDeviceId",
                ) {
                    Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            if (hebrew) "השינויים נשארים בטיוטה עד ללחיצה על שמירה. ביטול מוחק את כל השינויים שטרם נשלחו."
                            else "Changes stay in a draft until Save. Cancel discards all changes not yet sent.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            if (hebrew) "אחרי הצימוד הראשוני לא צריך אישור במכשיר על כל שינוי: שמירה שולחת את הטיוטה, והשינויים מוחלים אוטומטית. אם המכשיר לא מחובר, הם מחכים בתור עד 48 שעות ומוחלים בחיבור הבא. כאן רואים לכל שינוי אם בוצע ואושר, ממתין, נכשל או פג תוקף."
                            else "After the initial pairing, no on-device approval is needed per change: Save sends the draft and changes apply automatically. If the device is offline they wait in a queue for up to 48 hours and apply on reconnect. Each change shows applied/acknowledged, waiting, failed, or expired here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text("${if (hebrew) "שינויים ממתינים" else "Pending changes"}: ${pendingChanges.length()}")
                        if (pendingChanges.length() > 0) {
                            Text(
                                (if (hebrew) "מה יישלח: " else "What will be sent: ") +
                                    pendingChanges.keys().asSequence().joinToString(", "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = !busy && pendingChanges.length() > 0,
                                onClick = { saveChanges() },
                                modifier = Modifier.weight(1f),
                            ) { Text(if (hebrew) "שמירה ושליחה" else "Save and send") }
                            TextButton(
                                enabled = !busy && pendingChanges.length() > 0,
                                onClick = { discardChanges() },
                                modifier = Modifier.weight(1f),
                            ) { Text(if (hebrew) "ביטול" else "Cancel") }
                        }
                    }
                }
                if (remoteDestination in setOf(
                        RemoteMirrorDestination.COMMANDS,
                        RemoteMirrorDestination.HEALTH,
                    )) RemoteCollapsibleCard(
                    title = "${if (hebrew) "סטטוס פקודות אחרונות" else "Recent command status"} · ${commandHistory.length()}",
                    hebrew = hebrew,
                    stateKey = "recent-command-status:$selectedDeviceId",
                ) {
                    Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(
                                enabled = !busy,
                                onClick = {
                                    val refreshTargetId = selectedDeviceId
                                    scope.launch {
                                        busy = true
                                        try {
                                            refreshAdmin()
                                            if (selectedDeviceId == refreshTargetId) {
                                                status = if (hebrew) {
                                                    "מצב המכשיר, רשימת האפליקציות והיסטוריית הפקודות עודכנו."
                                                } else {
                                                    "Device state, app list, and command history refreshed."
                                                }
                                            }
                                        } catch (error: Exception) {
                                            reportError(error)
                                        } finally {
                                            busy = false
                                        }
                                    }
                                },
                            ) {
                                Text(if (hebrew) "רענון עכשיו" else "Refresh now")
                            }
                        }
                        if (commandHistory.length() == 0) {
                            Text(if (hebrew) "עדיין לא נשלחו פקודות למכשיר הזה." else "No commands have been sent to this device yet.", style = MaterialTheme.typography.bodySmall)
                        } else {
                            for (index in 0 until commandHistory.length()) {
                                val command = commandHistory.optJSONObject(index) ?: continue
                                val commandStatus = command.optString("status", "UNKNOWN")
                                val statusLabel = when (commandStatus) {
                                    "ACK" -> if (hebrew) "בוצע ואושר" else "Applied and acknowledged"
                                    "PENDING" -> if (hebrew) "ממתין למכשיר" else "Waiting for device"
                                    "PROCESSING" -> if (hebrew) "המכשיר מבצע" else "Device is applying"
                                    "FAILED" -> if (hebrew) "נכשל" else "Failed"
                                    "REJECTED" -> if (hebrew) "נדחה" else "Rejected"
                                    "CANCELLED" -> if (hebrew) "בוטל — הרשאת המנהל בוטלה" else "Cancelled — administrator access revoked"
                                    "EXPIRED" -> if (hebrew) "פג תוקף" else "Expired"
                                    else -> commandStatus
                                }
                                val expiresAt = command.optString("expires_at")
                                Text(
                                    "${command.optString("command_type")} · $statusLabel" +
                                        if (commandStatus == "PENDING" && expiresAt.isNotBlank()) {
                                            " · ${if (hebrew) "בתור עד" else "Queued until"} $expiresAt"
                                        } else "",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
                if (remoteCategoryId in setOf("network", "system", "communications", "apps")) RemoteCollapsibleCard(
                    title = if (hebrew) "הגנות מכשיר" else "Device protections",
                    hebrew = hebrew,
                    stateKey = "device-protections:$selectedDeviceId",
                ) {
                    Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (hebrew) "המתגים מציגים את המצב בפועל במכשיר. הפעולות דורשות הרשאת Device Owner." else "Switches show the effective device state. Changes require Device Owner.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!canApplyDevicePolicy) Text(
                            if (hebrew) "המכשיר אינו מוגדר כמנהל מכשיר (Device Owner). פעולות מערכת מרחוק נעולות עד שההרשאה תוגדר במכשיר עצמו."
                            else "This device is not Device Owner. Remote system controls stay disabled until that permission is configured locally.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        val protectionState = previewState.optJSONObject("settings")?.optJSONObject("protections") ?: JSONObject()
                        // Reuse the protection catalog from the regular Manul menu so the administrator
                        // sees the same names, grouping, and reported ON/OFF values as the target device.
                        val protectionGroups = listOf(
                            (if (hebrew) "רשת ואינטרנט" else "Network & Internet") to categoryOneProtections,
                            (if (hebrew) "הגדרות ומערכת" else "System settings") to systemProtections,
                            (if (hebrew) "תקשורת" else "Communications") to communicationProtections,
                            (if (hebrew) "אפליקציות והתקנות" else "Apps & installation") to appInstallProtections,
                        )
                        val parentalCapabilities = selectedState.optJSONObject("settings")
                            ?.optJSONObject("parental_controls") ?: JSONObject()
                        val remotelyEditableProtectionIds = buildSet {
                            addAll(setOf(
                                "camera", "screen_capture", "safe_boot",
                                "usb_file_transfer", "physical_media", "backup_service",
                                "unknown_sources", "uninstall_apps",
                                "debugging", "config_location", "bluetooth", "microphone",
                                "bluetooth_sharing", "tethering", "cell_broadcasts", "printing",
                                "autofill", "wallpaper", "user_icon", "volume", "add_user",
                                "remove_user", "modify_accounts", "outgoing_calls", "sms",
                                "airplane", "assist",
                                // Rescue-only: shown locked when off,
                                // switch enabled only to turn off.
                                "wifi_lock", "wifi_allowlist", "mobile_data",
                                "mobile_networks", "vpn", "private_dns",
                                "remove_work_profile", "lockscreen_notifications", "system_errors",
                                "credentials", "factory_reset", "network_reset", "auto_rotate",
                                "nfc", "auto_time", "auto_timezone", "keyguard",
                                "third_party_capture", "incoming_calls", "watermark",
                                // block_app_stop_settings is edited once,
                                // in the settings mirror (apps_block_stop).
                            ))
                            // App-info guards need the Settings Accessibility
                            // service on the managed device.
                            if (parentalCapabilities.optBoolean("settings_service_enabled")) {
                                addAll(setOf("disable_archive", "force_stop_clear", "open_app"))
                            }
                            if (parentalCapabilities.optBoolean("whatsapp_service_enabled")) {
                                add(ParentalControlPreferences.WHATSAPP_CHANNELS)
                                add(ParentalControlPreferences.WHATSAPP_STATUS)
                            }
                            if (parentalCapabilities.optBoolean("media_service_enabled")) {
                                add(ParentalControlPreferences.WEBVIEW)
                                add(ParentalControlPreferences.VIDEO)
                                add(ParentalControlPreferences.EXTERNAL_VIDEO)
                                add(ParentalControlPreferences.SHORTS)
                                add(ParentalControlPreferences.REELS)
                            }
                        }
                        for ((groupIndex, group) in protectionGroups.withIndex()) {
                            val (groupTitle, protections) = group
                            if ((remoteCategoryId == "network" && groupIndex == 0) ||
                                (remoteCategoryId == "system" && groupIndex == 1) ||
                                (remoteCategoryId == "communications" && groupIndex == 2) ||
                                (remoteCategoryId == "apps" && groupIndex == 3)
                            ) RemoteCollapsibleSubsection(
                                title = "$groupTitle · ${protections.count { it.id != "frp" }}",
                                hebrew = hebrew,
                                stateKey = "protection-group:$groupIndex",
                            ) {
                            // Connectivity/account protections are shown
                            // exactly as reported, but locked: enabling
                            // them remotely could sever remote control
                            // or account recovery. If one is already on,
                            // turning it OFF remains a rescue path.
                            // FRP is shown once, as a locked note in the
                            // system category, never on Home.
                            for (protection in protections.filter { it.id != "frp" }) {
                                val key = protection.id
                                val remotelyEditable = key in remotelyEditableProtectionIds
                                val enabled = protectionState.optBoolean(key, false)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(if (hebrew) protection.titleHe else protection.title, style = MaterialTheme.typography.bodyMedium)
                                        if (key in RemoteManagementSafety.blockedProtectionEnable) {
                                            Text(
                                                if (enabled) {
                                                    if (hebrew) "מופעל במכשיר. מרחוק אפשר רק לכבות, כדי לא לחסום חיבור או שחזור חשבון."
                                                    else "On on the device. Remotely it can only be turned off, so connectivity and account recovery stay available."
                                                } else {
                                                    if (hebrew) "נעול בניהול מרחוק: הפעלה מרחוק עלולה לחסום את החיבור או את שחזור החשבון. אפשר להפעיל רק במכשיר עצמו."
                                                    else "Locked remotely: enabling it remotely could block connectivity or account recovery. It can only be enabled on the device itself."
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        if (!remotelyEditable) {
                                            val needsService = when (key) {
                                                ParentalControlPreferences.WHATSAPP_CHANNELS,
                                                ParentalControlPreferences.WHATSAPP_STATUS -> true
                                                ParentalControlPreferences.WEBVIEW,
                                                ParentalControlPreferences.VIDEO,
                                                ParentalControlPreferences.EXTERNAL_VIDEO,
                                                ParentalControlPreferences.SHORTS,
                                                ParentalControlPreferences.REELS -> true
                                                else -> false
                                            }
                                            val serviceAvailable = if (key in setOf(
                                                    ParentalControlPreferences.WHATSAPP_CHANNELS,
                                                    ParentalControlPreferences.WHATSAPP_STATUS,
                                                )
                                            ) parentalCapabilities.optBoolean("whatsapp_service_enabled")
                                            else parentalCapabilities.optBoolean("media_service_enabled")
                                            val message = if (needsService && !serviceAvailable) {
                                                if (hebrew) "נדרש להפעיל את שירות הנגישות המתאים במכשיר עצמו."
                                                else "The required Accessibility service must be enabled on the device."
                                            } else if (hebrew) {
                                                "מוצג לפי מצב המכשיר; עריכה מרחוק אינה נתמכת להגדרה זו."
                                            } else {
                                                "Mirrored from the device; remote editing is not supported for this setting."
                                            }
                                            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        if (remotelyEditable && key in setOf(
                                                ParentalControlPreferences.WHATSAPP_CHANNELS,
                                                ParentalControlPreferences.WHATSAPP_STATUS,
                                                ParentalControlPreferences.WEBVIEW,
                                                ParentalControlPreferences.VIDEO,
                                                ParentalControlPreferences.EXTERNAL_VIDEO,
                                                ParentalControlPreferences.SHORTS,
                                                ParentalControlPreferences.REELS,
                                            )
                                        ) {
                                            Text(
                                                if (hebrew) "הפעולה זמינה כי שירות הנגישות המתאים פעיל במכשיר."
                                                else "Available because the required Accessibility service is active on the device.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    val localServiceProtection = key in setOf(
                                        ParentalControlPreferences.WHATSAPP_CHANNELS,
                                        ParentalControlPreferences.WHATSAPP_STATUS,
                                        ParentalControlPreferences.WEBVIEW,
                                        ParentalControlPreferences.VIDEO,
                                        ParentalControlPreferences.EXTERNAL_VIDEO,
                                        ParentalControlPreferences.SHORTS,
                                        ParentalControlPreferences.REELS,
                                        // Enforced without Device Owner on the
                                        // device (Accessibility / overlay /
                                        // call-screening role / app-stop guard).
                                        "disable_archive", "force_stop_clear", "open_app",
                                        "watermark", "incoming_calls", "block_app_stop_settings",
                                    )
                                    val androidSupportsProtection = key != "bluetooth_sharing" ||
                                        selectedState.optInt("android_api", 0) >= Build.VERSION_CODES.S
                                    Switch(
                                        colors = manulSwitchColors(),
                                        checked = enabled,
                                        // Automatic time/timezone are enable-only
                                        // remotely; turning them off can drift
                                        // the clock and break remote control.
                                        enabled = !busy && remotelyEditable && androidSupportsProtection &&
                                            (localServiceProtection || canApplyDevicePolicy ||
                                                // Factory-reset block is one switch
                                                // with the Accessibility guard, so
                                                // it is editable through that
                                                // layer even without Device Owner.
                                                (key == FactoryResetBlockSync.PROTECTION_KEY &&
                                                    parentalCapabilities.optBoolean(
                                                        "settings_service_enabled",
                                                    ))) &&
                                            !(key in setOf("auto_time", "auto_timezone") && enabled) &&
                                            !(key in RemoteManagementSafety.blockedProtectionEnable && !enabled),
                                        onCheckedChange = { stageProtectionToggle(key, it) },
                                    )
                                }
                            }
                            }
                        }
                        val remoteState = previewState.optJSONObject("settings")?.optJSONObject("remote") ?: JSONObject()
                        if (remoteCategoryId == "network") RemoteCollapsibleSubsection(
                            title = if (hebrew) "חסימות רשת ותחזוקה" else "Network restrictions and maintenance",
                            hebrew = hebrew,
                            stateKey = "network-restrictions-maintenance",
                        ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (hebrew) "חסימת שינוי הגדרות Wi-Fi" else "Wi-Fi settings restriction",
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Switch(
                                colors = manulSwitchColors(),
                                checked = remoteState.optBoolean("wifi_blocked"),
                                enabled = !busy && canApplyDevicePolicy && remoteState.optBoolean("wifi_blocked"),
                                onCheckedChange = { stageSimpleCommand("restriction", "wifi:allow", "remote:wifi", it) },
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (hebrew) "חסימת שינוי הגדרות Bluetooth" else "Bluetooth settings restriction",
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Switch(
                                colors = manulSwitchColors(),
                                checked = remoteState.optBoolean("bluetooth_blocked"),
                                enabled = !busy && canApplyDevicePolicy,
                                onCheckedChange = { stageSimpleCommand("restriction", if (it) "bluetooth:block" else "bluetooth:allow", "remote:bluetooth", it) },
                            )
                        }
                        Button(
                            enabled = !busy && canApplyDevicePolicy,
                            onClick = { stageSimpleCommand("maintenance", "15") },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (hebrew) "מצב תחזוקה ל-15 דקות (לטיוטה)" else "15-minute maintenance mode (stage)")
                        }
                        }
                    }
                }
                // Full settings mirror: the whole app inside the app. Every
                // catalog section renders the managed device's reported
                // values; edits go to the draft above and apply on Save.
                if (remoteCategoryId in setOf("dns", "kiosk", "apps", "system", "accessibility") ||
                    remoteDestination == RemoteMirrorDestination.UPDATES
                ) RemoteCollapsibleCard(
                    title = if (hebrew) "כל הגדרות המכשיר — כמו אפליקציה שלמה" else "All device settings — whole app",
                    hebrew = hebrew,
                    stateKey = "all-device-settings:$selectedDeviceId",
                ) {
                    Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            if (hebrew) "הערכים הם כפי שהם במכשיר הנשלט. שינוי נכנס לטיוטה ומוחל בשמירה, בלי אישור נוסף במכשיר."
                            else "Values are as stored on the managed device. Edits enter the draft and apply on Save, with no extra on-device approval.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val mirrorState = previewState.optJSONObject("settings")
                            ?.optJSONObject("mirror") ?: JSONObject()
                        if (mirrorState.length() == 0) {
                            Text(
                                if (hebrew) "המכשיר עדיין לא דיווח את כל ההגדרות. המתן לסנכרון הבא שלו."
                                else "The device has not reported all settings yet. Wait for its next sync.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        for ((sectionKey, entries) in RemoteSettingsMirror.catalog.groupBy { it.sectionEn }) {
                            val sectionTitle = if (hebrew) entries.first().sectionHe else sectionKey
                            if ((sectionKey == "Internet filtering & DNS" && remoteCategoryId == "dns") ||
                                (sectionKey == "Launcher & kiosk" && remoteCategoryId == "kiosk") ||
                                (sectionKey == "Apps & updates" &&
                                    (remoteCategoryId == "apps" ||
                                        remoteDestination == RemoteMirrorDestination.UPDATES)) ||
                                (sectionKey == "General" &&
                                    remoteCategoryId in setOf("system", "accessibility"))
                            ) RemoteCollapsibleSubsection(
                                title = "$sectionTitle · ${entries.size}",
                                hebrew = hebrew,
                                stateKey = "mirror:$sectionKey",
                            ) {
                            for (entry in entries) {
                            if (remoteDestination == RemoteMirrorDestination.UPDATES &&
                                entry.id != "apps_update_notifications"
                            ) continue
                            if (sectionKey == "General" && remoteCategoryId == "system" &&
                                entry.id in setOf("general_favorite_watchdog", "general_accessibility_watchdog")
                            ) continue
                            if (sectionKey == "General" && remoteCategoryId == "accessibility" &&
                                entry.id !in setOf("general_favorite_watchdog", "general_accessibility_watchdog")
                            ) continue
                            val currentBoolean = mirrorState.optBoolean(entry.id, entry.defaultBoolean)
                            val entryCapability = RemoteSettingsMirror.capability(
                                entry,
                                selectedState,
                                if (entry.kind == RemoteSettingsMirror.Kind.BOOLEAN) !currentBoolean else null,
                                hebrew,
                            )
                            if (!entryCapability.supported) {
                                Text(
                                    "${if (hebrew) entry.titleHe else entry.titleEn}: ${entryCapability.reason.orEmpty()}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            when (entry.kind) {
                                RemoteSettingsMirror.Kind.BOOLEAN -> Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        if (hebrew) entry.titleHe else entry.titleEn,
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Switch(
                                        colors = manulSwitchColors(),
                                        checked = currentBoolean,
                                        enabled = !busy && entryCapability.supported,
                                        onCheckedChange = { stageMirrorSetting(entry, it) },
                                    )
                                }
                                RemoteSettingsMirror.Kind.INT -> Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    val current = mirrorState.optInt(entry.id, entry.defaultInt)
                                    Text(
                                        "${if (hebrew) entry.titleHe else entry.titleEn}: $current",
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    TextButton(
                                        enabled = !busy && entryCapability.supported && (entry.intRange?.contains(current - 1) == true),
                                        onClick = { stageMirrorSetting(entry, current - 1) },
                                    ) { Text("−") }
                                    TextButton(
                                        enabled = !busy && entryCapability.supported && (entry.intRange?.contains(current + 1) == true),
                                        onClick = { stageMirrorSetting(entry, current + 1) },
                                    ) { Text("+") }
                                }
                                RemoteSettingsMirror.Kind.STRING -> {
                                    var draftText by remember(entry.id, mirrorState.optString(entry.id)) {
                                        mutableStateOf(mirrorState.optString(entry.id))
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        OutlinedTextField(
                                            draftText, { draftText = it },
                                            label = { Text(if (hebrew) entry.titleHe else entry.titleEn) },
                                            modifier = Modifier.weight(1f),
                                            singleLine = true,
                                        )
                                        TextButton(
                                            enabled = !busy && entryCapability.supported && draftText.trim() != mirrorState.optString(entry.id),
                                            onClick = { stageMirrorSetting(entry, draftText.trim()) },
                                        ) { Text(if (hebrew) "לטיוטה" else "Stage") }
                                    }
                                }
                            }
                            }
                            }
                        }
                        // Remote deletion of the separate app-lock password
                        // (forgotten on the managed device). Staged in the
                        // draft like every change; Save sends it, the device
                        // deletes the password and turns app lock off.
                        if (remoteCategoryId == "apps") RemoteCollapsibleSubsection(
                            title = if (hebrew) "סיסמת נעילת אפליקציות" else "App-lock password",
                            hebrew = hebrew,
                            stateKey = "mirror-app-lock-password",
                        ) {
                        Text(
                            when {
                                hebrew && mirrorState.has("app_lock_password_set") ->
                                    "סיסמת נעילת אפליקציות במכשיר: " +
                                        if (mirrorState.optBoolean("app_lock_password_set")) "מוגדרת" else "לא מוגדרת"
                                hebrew -> "סיסמת נעילת אפליקציות במכשיר: לא דווח עדיין"
                                mirrorState.has("app_lock_password_set") ->
                                    "App-lock password on device: " +
                                        if (mirrorState.optBoolean("app_lock_password_set")) "set" else "not set"
                                else -> "App-lock password on device: not reported yet"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            enabled = !busy,
                            onClick = { stageSimpleCommand("app_lock_password_delete", "now") },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                if (hebrew) {
                                    "מחיקת סיסמת נעילת אפליקציות במכשיר (לטיוטה)"
                                } else {
                                    "Delete app-lock password on device (stage)"
                                },
                            )
                        }
                        }
                    }
                }
                if (unlockRequests.length() > 0 &&
                    remoteDestination == RemoteMirrorDestination.COMMANDS
                ) {
                    RemoteCollapsibleCard(
                        title = "${if (hebrew) "בקשות פתיחה ממתינות" else "Pending unlock requests"} · ${unlockRequests.length()}",
                        hebrew = hebrew,
                        stateKey = "pending-unlock-requests:$selectedDeviceId",
                    ) {
                        Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (index in 0 until unlockRequests.length()) {
                                val request = unlockRequests.optJSONObject(index) ?: continue
                                val requestedMinutes = request.optInt("duration_minutes", 15)
                                var approvedMinutesText by remember(request.optString("id")) {
                                    mutableStateOf(requestedMinutes.toString())
                                }
                                val approvedMinutes = approvedMinutesText.toIntOrNull()
                                Text("${if (hebrew) "בקשה ל-$requestedMinutes דקות" else "$requestedMinutes-minute request"} · ${request.optString("created_at")}", style = MaterialTheme.typography.bodySmall)
                                OutlinedTextField(
                                    value = approvedMinutesText,
                                    onValueChange = { approvedMinutesText = it.filter { ch -> ch.isDigit() }.take(4) },
                                    label = {
                                        Text(
                                            if (hebrew) "דקות לאישור (אפשר לשנות)"
                                            else "Minutes to approve (editable)",
                                        )
                                    },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(enabled = !busy && approvedMinutes != null && approvedMinutes in 1..MAX_UNLOCK_MINUTES, onClick = {
                                        val minutes = approvedMinutes ?: return@Button
                                        scope.launch {
                                            busy = true
                                            try {
                                                repository.decideUnlock(request.optString("id"), true, minutes)
                                                unlockRequests = repository.unlockRequests(selectedDeviceId)
                                                status = if (hebrew) "בקשת הפתיחה אושרה. המכשיר יפעיל תחזוקה ל-$minutes דקות." else "Unlock approved. The device will enter $minutes-minute maintenance."
                                            } catch (error: Exception) { reportError(error) }
                                            finally { busy = false }
                                        }
                                    }) { Text(if (hebrew) "אישור" else "Approve") }
                                    TextButton(enabled = !busy, onClick = {
                                        scope.launch {
                                            busy = true
                                            try {
                                                repository.decideUnlock(request.optString("id"), false)
                                                unlockRequests = repository.unlockRequests(selectedDeviceId)
                                                status = if (hebrew) "בקשת הפתיחה נדחתה." else "Unlock request rejected."
                                            } catch (error: Exception) { reportError(error) }
                                            finally { busy = false }
                                        }
                                    }) { Text(if (hebrew) "דחייה" else "Reject") }
                                }
                            }
                        }
                    }
                }
                if (remoteDestination in setOf(
                        RemoteMirrorDestination.ACTIVE,
                        RemoteMirrorDestination.PERMISSIONS,
                        RemoteMirrorDestination.HEALTH,
                        RemoteMirrorDestination.UPDATES,
                    ) || remoteCategoryId in setOf(
                        "system", "accessibility", "apps", "kiosk", "schedules", "dns",
                    )) RemoteCollapsibleCard(
                    title = if (hebrew) "הגדרות המכשיר כפי שהן אצלו" else "Mirrored device settings",
                    hebrew = hebrew,
                    stateKey = "mirrored-device-settings:$selectedDeviceId",
                ) {
                    Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            if (hebrew) "הנתונים מגיעים מהמכשיר עצמו. שינויים נשלחים אליו כפקודות וממתינים לאישור ביצוע."
                            else "Values are reported by the device. Changes are sent as commands and await device acknowledgement.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val settings = previewState.optJSONObject("settings") ?: JSONObject()
                        val capabilities = previewState.optJSONObject("capabilities") ?: JSONObject()
                        val applicationSettings = settings.optJSONObject("application") ?: JSONObject()
                        if (remoteDestination in setOf(
                                RemoteMirrorDestination.UPDATES,
                                RemoteMirrorDestination.HEALTH,
                            )) RemoteCollapsibleSubsection(
                            title = if (hebrew) "גרסת אפליקציה ועדכונים" else "App version and updates",
                            hebrew = hebrew,
                            stateKey = "mirrored-version",
                        ) {
                        Text("${if (hebrew) "גרסה" else "Version"}: ${applicationSettings.optString("version_name", selectedState.optString("app_version", "—"))}")
                        Text("${if (hebrew) "ערוץ עדכונים" else "Update channel"}: ${applicationSettings.optString("update_channel", "—")}")
                        Text("${if (hebrew) "עדכונים אוטומטיים" else "Automatic updates"}: ${if (applicationSettings.optBoolean("updates_disabled")) (if (hebrew) "מושהים" else "Paused") else (if (hebrew) "פעילים" else "Enabled")}")
                        }
                        if (remoteDestination in setOf(
                                RemoteMirrorDestination.PERMISSIONS,
                                RemoteMirrorDestination.HEALTH,
                            )) RemoteCollapsibleSubsection(
                            title = if (hebrew) "הרשאות ויכולות במכשיר" else "Device permissions and capabilities",
                            hebrew = hebrew,
                            stateKey = "mirrored-capabilities",
                        ) {
                        val capabilityLabels = listOf(
                            "device_owner" to (if (hebrew) "בעל מכשיר" else "Device Owner"),
                            "profile_owner" to (if (hebrew) "בעל פרופיל" else "Profile Owner"),
                            "settings_accessibility" to (if (hebrew) "נגישות הגדרות" else "Settings accessibility"),
                            "whatsapp_accessibility" to (if (hebrew) "נגישות WhatsApp" else "WhatsApp accessibility"),
                            "media_accessibility" to (if (hebrew) "נגישות מדיה" else "Media accessibility"),
                            "write_settings" to (if (hebrew) "שינוי הגדרות מערכת" else "Modify system settings"),
                            "overlay_permission" to (if (hebrew) "הצגה מעל אפליקציות" else "Display over other apps"),
                            "call_screening_role" to (if (hebrew) "תפקיד סינון שיחות" else "Call screening role"),
                            "wifi_allowlist_supported" to (if (hebrew) "רשימת Wi-Fi נתמכת" else "Wi-Fi allowlist supported"),
                            "bluetooth_sharing_supported" to (if (hebrew) "חסימת שיתוף Bluetooth נתמכת" else "Bluetooth sharing restriction supported"),
                            "nfc_radio_policy_supported" to (if (hebrew) "מדיניות רדיו NFC נתמכת" else "NFC radio policy supported"),
                        )
                        for ((key, label) in capabilityLabels) {
                            val supported = capabilities.optBoolean(key)
                            Text("$label: ${if (supported) (if (hebrew) "כן" else "Yes") else (if (hebrew) "לא" else "No")}")
                        }
                        }
                        val guards = settings.optJSONObject("guard_rules") ?: JSONObject()
                        if (remoteCategoryId == "accessibility" ||
                            remoteDestination == RemoteMirrorDestination.ACTIVE
                        ) RemoteCollapsibleSubsection(
                            title = if (hebrew) "הגנות מערכת ונגישות" else "System and accessibility guards",
                            hebrew = hebrew,
                            stateKey = "mirrored-guards",
                        ) {
                        val keywordCount = settings.optJSONArray("guard_keywords")?.length() ?: 0
                        for (rule in stageFiveGuardRules) {
                            val key = rule.preferenceKey
                            val enabled = guards.optBoolean(key, false)
                            val canEdit = when (rule.id) {
                                "status_bar" -> canApplyDevicePolicy
                                "settings_owner_hidden" -> enabled
                                "anti_tamper" -> false
                                "on_screen_keyword" -> enabled || keywordCount > 0
                                else -> true
                            }
                            val reason = when {
                                rule.id == "status_bar" && !canApplyDevicePolicy ->
                                    if (hebrew) "נדרשת הרשאת בעל מכשיר." else "Device Owner is required."
                                rule.id == "settings_owner_hidden" ->
                                    if (hebrew) "אפשר לכבות אם הופעל בעבר; הפעלה מרחוק חסומה לשמירת אפשרות שחזור." else "Can be turned off if previously enabled; remote enable is blocked to preserve recovery."
                                rule.id == "anti_tamper" ->
                                    if (hebrew) "הגנה עצמית מחייבת הפעלה מקומית במכשיר." else "Self-protection must be enabled locally on the device."
                                rule.id == "on_screen_keyword" && keywordCount == 0 && !enabled ->
                                    if (hebrew) "נדרשת לפחות מילת מפתח אחת שנשמרה במכשיר." else "At least one keyword must already be saved on the device."
                                else -> null
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(if (hebrew) rule.titleHe else rule.title, style = MaterialTheme.typography.bodyMedium)
                                    if (reason != null) {
                                        Text(reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                Switch(
                                    colors = manulSwitchColors(),
                                    checked = enabled,
                                    enabled = !busy && canEdit,
                                    onCheckedChange = { stageGuardToggle(key, it) },
                                )
                            }
                        }
                        }
                        val appearance = settings.optJSONObject("appearance") ?: JSONObject()
                        if (remoteCategoryId == "system") RemoteCollapsibleSubsection(
                            title = if (hebrew) "תצוגה והעדפות" else "Display and preferences",
                            hebrew = hebrew,
                            stateKey = "mirrored-display",
                        ) {
                        val appearanceControls = listOf(
                            Triple("dark_mode", if (hebrew) "ערכת נושא כהה" else "Dark theme", appearance.optBoolean("dark_mode", true)),
                            Triple("hebrew", if (hebrew) "שפה עברית" else "Hebrew language", appearance.optBoolean("hebrew", true)),
                            Triple("checkbox_mode", if (hebrew) "מצב תיבות סימון" else "Checkbox mode", appearance.optBoolean("checkbox_mode", false)),
                            Triple("controls_on_right", if (hebrew) "הצגת בקרות בצד ימין" else "Controls on the right", appearance.optBoolean("controls_on_right", true)),
                        )
                        Text(if (hebrew) "השינויים נשמרים בטיוטה ומשפיעים על המכשיר רק לאחר לחיצה על שמירה." else "Changes stay in the draft and affect the device only after Save.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        for ((key, title, actualValue) in appearanceControls) {
                            val checked = actualValue
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                Switch(
                                    colors = manulSwitchColors(),
                                    checked = checked,
                                    enabled = !busy,
                                    onCheckedChange = { stagePreferenceToggle(key, it) },
                                )
                            }
                        }
                        }
                        val remote = settings.optJSONObject("remote") ?: JSONObject()
                        if (remoteDestination in setOf(
                                RemoteMirrorDestination.PERMISSIONS,
                                RemoteMirrorDestination.HEALTH,
                                RemoteMirrorDestination.ACTIVE,
                            )) RemoteCollapsibleSubsection(
                            title = if (hebrew) "מצב ניהול" else "Management state",
                            hebrew = hebrew,
                            stateKey = "mirrored-management-state",
                        ) {
                        Text("${if (hebrew) "חסימת שינוי Wi-Fi" else "Wi-Fi settings blocked"}: ${remote.optBoolean("wifi_blocked")}")
                        Text("${if (hebrew) "חסימת Bluetooth" else "Bluetooth blocked"}: ${remote.optBoolean("bluetooth_blocked")}")
                        }
                        val keywords = settings.optJSONArray("guard_keywords") ?: JSONArray()
                        if (remoteCategoryId in setOf("accessibility", "dns")) RemoteCollapsibleSubsection(
                            title = "${if (hebrew) "מילות מפתח חסומות" else "Blocked keywords"} · ${keywords.length()}",
                            hebrew = hebrew,
                            stateKey = "mirrored-keywords",
                        ) {
                        if (keywords.length() == 0) {
                            Text(if (hebrew) "לא נשמרו מילות מפתח." else "No blocked keywords saved.")
                        } else {
                            for (index in 0 until keywords.length()) {
                                Text("• ${keywords.optString(index)}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        }
                        val parental = settings.optJSONObject("parental_controls") ?: JSONObject()
                        if (remoteCategoryId in setOf("accessibility", "apps")) RemoteCollapsibleSubsection(
                            title = if (hebrew) "בקרות תוכן ונגישות" else "Content and Accessibility controls",
                            hebrew = hebrew,
                            stateKey = "mirrored-content-controls",
                        ) {
                        Text("${if (hebrew) "סינון WhatsApp" else "WhatsApp filter"}: ${parental.optBoolean("whatsapp_filter")}")
                        Text("${if (hebrew) "שירות נגישות הגדרות" else "Settings Accessibility service"}: ${parental.optBoolean("settings_service_enabled")}")
                        Text("${if (hebrew) "שירות נגישות WhatsApp" else "WhatsApp Accessibility service"}: ${parental.optBoolean("whatsapp_service_enabled")}")
                        Text("${if (hebrew) "שירות נגישות מדיה" else "Media Accessibility service"}: ${parental.optBoolean("media_service_enabled")}")
                        val mediaPackages = parental.optJSONArray("media_packages") ?: JSONArray()
                        Text("${if (hebrew) "אפליקציות מדיה שנבחרו" else "Selected media apps"}: ${mediaPackages.length()}")
                        for (index in 0 until mediaPackages.length()) {
                            Text("• ${mediaPackages.optString(index)}", style = MaterialTheme.typography.bodySmall)
                        }
                        }
                        val settingsRules = parental.optJSONObject("settings_rules") ?: JSONObject()
                        if (remoteCategoryId in setOf("apps", "accessibility")) RemoteCollapsibleSubsection(
                            title = if (hebrew) "כללי הגבלת פעולות באפליקציות" else "Per-app action restrictions",
                            hebrew = hebrew,
                            stateKey = "mirrored-app-rules",
                        ) {
                        for (action in ParentalControlPreferences.settingsActions) {
                            val packages = settingsRules.optJSONArray(action) ?: JSONArray()
                            Text("${action}: ${packages.length()} ${if (hebrew) "אפליקציות" else "apps"}")
                        }
                        }
                        val launcher = settings.optJSONObject("launcher") ?: JSONObject()
                        if (remoteCategoryId == "kiosk" ||
                            remoteDestination == RemoteMirrorDestination.ACTIVE
                        ) RemoteCollapsibleSubsection(
                            title = if (hebrew) "הגדרות לאונצ'ר וקיוסק" else "Launcher and kiosk settings",
                            hebrew = hebrew,
                            stateKey = "mirrored-launcher",
                        ) {
                        Text("${if (hebrew) "אפליקציה יחידה" else "Single app"}: ${launcher.optString("selected_app").ifBlank { "—" }}")
                        Text("${if (hebrew) "אתר קיוסק" else "Kiosk website"}: ${launcher.optString("website_url").ifBlank { "—" }}")
                        val kioskApps = launcher.optJSONArray("multi_apps") ?: JSONArray()
                        val consoleApps = launcher.optJSONArray("pinned_apps") ?: JSONArray()
                        Text("${if (hebrew) "אפליקציות קיוסק" else "Kiosk apps"}: ${kioskApps.length()}")
                        Text("${if (hebrew) "אפליקציות Console" else "Console apps"}: ${consoleApps.length()}")
                        Text("${if (hebrew) "הפעלה מחדש אוטומטית" else "Auto relaunch"}: ${launcher.optBoolean("auto_relaunch")}")
                        Text("${if (hebrew) "הסתרת שורת מצב" else "Hide status bar"}: ${launcher.optBoolean("status_bar_disabled")}")
                        val stagedMode = pendingChanges.optJSONObject("mode")
                            ?.optJSONObject("payload")?.optString("value")
                        val reportedMode = launcher.optString("mode", "off")
                        Text(
                            "${if (hebrew) "מצב פעיל" else "Active mode"}: " +
                                when (stagedMode ?: reportedMode) {
                                    "console" -> "Console"
                                    "kiosk", "multi_home" -> "Kiosk"
                                    "single" -> if (hebrew) "אפליקציה יחידה" else "Single app"
                                    else -> if (hebrew) "כבוי" else "Off"
                                } + if (stagedMode != null) {
                                    if (hebrew) " (בטיוטה)" else " (staged)"
                                } else "",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = !busy && selectedState.optBoolean("device_owner") &&
                                    (stagedMode ?: reportedMode) != "console",
                                onClick = { stageSimpleCommand("mode", "console") },
                            ) { Text("Console") }
                            Button(
                                enabled = !busy && selectedState.optBoolean("device_owner") &&
                                    (stagedMode ?: reportedMode) !in setOf("kiosk", "multi_home"),
                                onClick = { stageSimpleCommand("mode", "kiosk") },
                            ) { Text("Kiosk") }
                            Button(
                                enabled = !busy && selectedState.optBoolean("device_owner") &&
                                    (stagedMode ?: reportedMode) != "off",
                                onClick = { stageSimpleCommand("mode", "off") },
                            ) { Text(if (hebrew) "כיבוי מצב" else "Turn mode off") }
                        }
                        }
                        val schedules = selectedState.optJSONArray("weekly_schedules") ?: JSONArray()
                        if (remoteCategoryId == "schedules" ||
                            remoteDestination == RemoteMirrorDestination.ACTIVE
                        ) RemoteCollapsibleSubsection(
                            title = "${if (hebrew) "לוחות זמנים" else "Schedules"} · ${schedules.length()}",
                            hebrew = hebrew,
                            stateKey = "mirrored-schedules",
                        ) {
                        val stagedScheduleState = pendingChanges.optJSONObject("schedule:state")
                            ?.optJSONObject("payload")?.optString("value")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = !busy && schedules.length() > 0 && stagedScheduleState != "pause",
                                onClick = { stageSimpleCommand("schedule", "pause") },
                            ) { Text(if (hebrew) "השהיית כל הלוחות" else "Pause all schedules") }
                            Button(
                                enabled = !busy && schedules.length() > 0 && stagedScheduleState != "resume",
                                onClick = { stageSimpleCommand("schedule", "resume") },
                            ) { Text(if (hebrew) "חידוש הלוחות" else "Resume schedules") }
                        }
                        if (stagedScheduleState != null) {
                            Text(
                                if (stagedScheduleState == "pause") {
                                    if (hebrew) "השהיית כל הלוחות נמצאת בטיוטה." else "Pause-all is staged."
                                } else {
                                    if (hebrew) "חידוש הלוחות נמצא בטיוטה." else "Resume is staged."
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        for (index in 0 until schedules.length()) {
                            val schedule = schedules.optJSONObject(index) ?: continue
                            // Show the staged draft value, not only the last
                            // device report, or the switch flips straight back
                            // and the same value gets staged again.
                            val stagedEnabled = pendingChanges
                                .optJSONObject("schedule:${schedule.optLong("id")}")
                                ?.optJSONObject("payload")
                                ?.takeIf { it.has("enabled") }
                                ?.optBoolean("enabled")
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(schedule.optString("name"), modifier = Modifier.weight(1f))
                                Switch(
                                    colors = manulSwitchColors(),
                                    checked = stagedEnabled ?: schedule.optBoolean("enabled"),
                                    enabled = !busy && schedule.optLong("id", -1L) > 0L,
                                    onCheckedChange = { stageScheduleToggle(schedule.optLong("id"), it) },
                                )
                            }
                        }
                        }
                        Text("${if (hebrew) "דיווח אחרון" else "Last report"}: ${selectedState.optString("reported_at", "—")}", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (remoteCategoryId == "apps") RemoteCollapsibleCard(
                    title = "${if (hebrew) "אפליקציות במכשיר" else "Apps on device"} · ${selectedApps.length()}",
                    hebrew = hebrew,
                    stateKey = "apps-on-device:$selectedDeviceId",
                ) {
                    Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "${if (hebrew) "עודכן לאחרונה" else "Last refreshed"}: ${selectedState.optString("apps_reported_at", "—")}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            enabled = !busy && selectedDeviceId.isNotBlank(),
                            onClick = { enqueueCommand("inventory_refresh", "now") },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(if (hebrew) "רענון רשימת אפליקציות מהמכשיר" else "Refresh app list from device") }
                        if (!selectedState.optBoolean("device_owner") && !selectedState.optBoolean("profile_owner")) Text(if (hebrew) "פעולות הסתרה והשהיה דורשות Device/Profile Owner במכשיר." else "Hide and suspend actions require Device/Profile Owner on the device.", style = MaterialTheme.typography.bodySmall)
                        if (selectedApps.length() == 0) Text(
                            if (hebrew) "רשימת האפליקציות תופיע לאחר סנכרון ראשון מהמכשיר."
                            else "The app list will appear after the first device sync.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        for (index in 0 until selectedApps.length()) {
                            val item = selectedApps.optJSONObject(index) ?: continue
                            val packageName = item.optString("package_name")
                            // Reflect a staged operation in the buttons, so a
                            // staged hide/suspend can be undone in the draft
                            // instead of staging the same operation again.
                            val stagedVisibility = pendingChanges
                                .optJSONObject("app:$packageName:visibility")
                                ?.optJSONObject("payload")
                                ?.optString("operation")
                            val stagedSuspension = pendingChanges
                                .optJSONObject("app:$packageName:suspension")
                                ?.optJSONObject("payload")
                                ?.optString("operation")
                            val effectiveHidden = when (stagedVisibility) {
                                "hide" -> true
                                "unhide" -> false
                                else -> item.optBoolean("is_hidden")
                            }
                            val effectiveDisabled = when (stagedSuspension) {
                                "suspend" -> true
                                "resume" -> false
                                else -> item.optBoolean("is_disabled")
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(item.optString("app_name", packageName), style = MaterialTheme.typography.bodyMedium)
                                    if (effectiveHidden) HiddenAppBadge(hebrew)
                                }
                                Text(packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(
                                        enabled = !busy && (selectedState.optBoolean("device_owner") || selectedState.optBoolean("profile_owner")),
                                        onClick = {
                                            stageAppCommand(packageName, if (effectiveHidden) "unhide" else "hide")
                                        },
                                    ) {
                                        Text(if (effectiveHidden) (if (hebrew) "הצג" else "Unhide") else (if (hebrew) "הסתר" else "Hide"))
                                    }
                                    TextButton(enabled = !busy && (selectedState.optBoolean("device_owner") || selectedState.optBoolean("profile_owner")), onClick = {
                                        stageAppCommand(packageName, if (effectiveDisabled) "resume" else "suspend")
                                    }) { Text(if (effectiveDisabled) (if (hebrew) "הפעל" else "Resume") else (if (hebrew) "השהה" else "Suspend")) }
                                }
                            }
                        }
                    }
                }
                }
                if (adminPanel == "chat") {
                    RemoteCollapsibleCard(
                        title = "${if (hebrew) "צ׳אט עם" else "Chat with"} ${selectedDeviceName()} · ${messages.length()}",
                        hebrew = hebrew,
                        stateKey = "admin-chat:$selectedDeviceId",
                    ) {
                        Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (hebrew) "השיחה והודעות שינוי ההגדרות מרוכזות כאן, בנפרד מהגדרות המכשיר." else "Conversation and settings-change messages are collected here, separate from device settings.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(
                                enabled = !busy && selectedDeviceId.isNotBlank(),
                                onClick = {
                                    val refreshTargetId = selectedDeviceId
                                    scope.launch {
                                        busy = true
                                        try {
                                            val refreshed = repository.messages(refreshTargetId)
                                            if (selectedDeviceId == refreshTargetId && adminPanel == "chat") {
                                                messages = refreshed
                                                repository.markMessagesRead(refreshTargetId)
                                                status = if (hebrew) "ההודעות עודכנו." else "Messages refreshed."
                                            }
                                        } catch (error: Exception) {
                                            if (selectedDeviceId == refreshTargetId) reportError(error)
                                        } finally {
                                            busy = false
                                        }
                                    }
                                },
                            ) { Text(if (hebrew) "רענון הודעות" else "Refresh messages") }
                for (index in 0 until messages.length()) {
                    val item = messages.optJSONObject(index) ?: continue
                    val rawMessage = item.optString("message")
                        val messageText = if (rawMessage.startsWith("[DEVICE_SETTING_CHANGE]")) {
                        "⚙️ " + rawMessage.removePrefix("[DEVICE_SETTING_CHANGE]").trim()
                    } else rawMessage
                    Text("${if (item.optString("sender_role") == "ADMIN") (if (hebrew) "מנהל" else "Administrator") else (if (hebrew) "מכשיר מנוהל" else "Managed device")}: $messageText", style = MaterialTheme.typography.bodyMedium)
                    val messageId = item.optString("id")
                    if (item.optBoolean("is_pinned")) {
                        Text(if (hebrew) "📌 הודעה מוצמדת" else "📌 Pinned message", color = MaterialTheme.colorScheme.primary)
                    }
                    TextButton(
                        enabled = !busy && messageId.isNotBlank(),
                        onClick = {
                            scope.launch {
                                busy = true
                                try {
                                    val chatDeviceId = selectedDeviceId
                                    repository.setMessagePinned(chatDeviceId, messageId, !item.optBoolean("is_pinned"))
                                    val refreshed = repository.messages(chatDeviceId)
                                    if (selectedDeviceId == chatDeviceId) messages = refreshed
                                } catch (error: Exception) { reportError(error) }
                                finally { busy = false }
                            }
                        },
                    ) {
                        Text(if (item.optBoolean("is_pinned")) {
                            if (hebrew) "ביטול הצמדה" else "Unpin"
                        } else {
                            if (hebrew) "הצמדת הודעה" else "Pin message"
                        })
                    }
                }
                OutlinedTextField(messageDraft, { messageDraft = it }, label = { Text(if (hebrew) "הודעה" else "Message") }, modifier = Modifier.fillMaxWidth())
                Button(enabled = !busy && messageDraft.isNotBlank(), onClick = {
                    scope.launch {
                        busy = true
                        try {
                            val chatDeviceId = selectedDeviceId
                            repository.sendMessage(chatDeviceId, "ADMIN", messageDraft)
                            if (selectedDeviceId == chatDeviceId) messageDraft = ""
                            try {
                                val refreshed = repository.messages(chatDeviceId)
                                if (selectedDeviceId == chatDeviceId) messages = refreshed
                            } catch (error: Exception) {
                                if (error is kotlinx.coroutines.CancellationException) throw error
                            }
                        }
                        catch (error: Exception) { reportError(error) }
                        finally { busy = false }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text(if (hebrew) "שליחה" else "Send") }
                        }
                    }
                }
            }
        } else {
            Text(if (hebrew) "בחר אם המכשיר הזה הוא מכשיר מנוהל או מכשיר מנהל." else "Choose whether this is a managed device or an administrator device.")
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { showSignOutConfirm = true }) {
                Text(if (hebrew) "התנתקות" else "Sign out")
            }
            if (showSignOutConfirm) {
                AlertDialog(
                    onDismissRequest = { showSignOutConfirm = false },
                    title = {
                        Text(if (hebrew) "להתנתק ולמחוק את המכשיר?" else "Sign out and delete this device?")
                    },
                    text = {
                        Text(
                            if (hebrew) {
                                "ההתנתקות תמחק את המכשיר הזה לגמרי מהמאגר בשרת: המנהלים יאבדו גישה אליו, " +
                                    "והצ׳אט, הפקודות וההיסטוריה שלו יימחקו. החיבור המקומי ינוקה, " +
                                    "ולחיבור מחדש יהיה צריך להירשם ולצמד מחדש עם קוד מספרי חדש."
                            } else {
                                "Signing out deletes this device completely from the server: managers lose " +
                                    "access to it, and its chat, commands and history are deleted. The local " +
                                    "connection is cleaned, and reconnecting requires registering and pairing " +
                                    "again with a new numeric code."
                            },
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            showSignOutConfirm = false
                            // Signing out on a managed device cuts the manager
                            // off, so with a manager paired (or not yet known)
                            // it needs the master password on this phone first.
                            if (role == "managed" && (!approvedAdminsLoaded || approvedAdmins.length() > 0)) {
                                requireMasterForManagerChange("sign_out")
                            } else {
                                performProtectedManagerAction("sign_out", "")
                            }
                        }) { Text(if (hebrew) "התנתק ומחק" else "Sign out and delete") }
                    },
                    dismissButton = {
                        TextButton(onClick = { showSignOutConfirm = false }) {
                            Text(if (hebrew) "ביטול" else "Cancel")
                        }
                    },
                )
            }
            TextButton(onClick = {
                scope.launch {
                    try {
                        if (role == "admin") refreshAdmin()
                        else if (role == "managed") {
                            pairingRequests = repository.pairingRequests(deviceId)
                            approvedAdmins = repository.approvedAdmins(deviceId)
                            approvedAdminsLoaded = true
                            repository.updateDeviceHeartbeat(deviceId, BuildConfig.VERSION_NAME)
                        }
                        status = if (hebrew) "הנתונים עודכנו." else "Data refreshed."
                    } catch (error: Exception) { reportError(error) }
                }
            }) { Text(if (hebrew) "רענון" else "Refresh") }
        }
        if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.primary)
        Text(if (hebrew) "המכשיר מדווח מצב והגדרות ברקע. שינויים מוצגים לאחר שהמכשיר קיבל ואישר את הפקודה." else "The device reports status and settings in the background. Changes appear after the device receives and acknowledges the command.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }

    pendingDeleteManagedDevice?.let { (deleteDeviceId, deleteDeviceName) ->
        AlertDialog(
            onDismissRequest = {
                if (!busy) pendingDeleteManagedDevice = null
            },
            title = {
                Text(if (hebrew) "מחיקת המכשיר?" else "Delete this device?")
            },
            text = {
                Text(
                    if (hebrew) {
                        "המכשיר ״$deleteDeviceName״ יימחק מרשימת המכשירים המנוהלים שלך, " +
                            "הרשאת הניהול שלך אליו תבוטל והשינויים הממתינים שלך אליו יבוטלו. " +
                            "כדי לנהל אותו שוב יהיה צורך באישור ובצימוד מחדש. " +
                            "המחיקה לא מוחקת את הטלפון עצמו ולא מבטלת מנהלים אחרים." +
                            if (selectedDeviceId == deleteDeviceId && pendingChanges.length() > 0) {
                                " הטיוטה שלא נשמרה למכשיר הזה תימחק גם היא."
                            } else {
                                ""
                            }
                    } else {
                        "“$deleteDeviceName” will be deleted from your managed-device list, " +
                            "your management access to it will be revoked, and your pending " +
                            "changes for it will be cancelled. Managing it again will require " +
                            "new approval and pairing. This does not erase the phone itself " +
                            "or revoke other managers." +
                            if (selectedDeviceId == deleteDeviceId && pendingChanges.length() > 0) {
                                " The unsaved draft for this device will also be discarded."
                            } else {
                                ""
                            }
                    },
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            try {
                                repository.deleteManagedDevice(deleteDeviceId)
                                if (selectedDeviceId == deleteDeviceId) {
                                    selectedDeviceId = ""
                                    selectedState = JSONObject()
                                    selectedApps = JSONArray()
                                    messages = JSONArray()
                                    unlockRequests = JSONArray()
                                    commandHistory = JSONArray()
                                    pendingChanges = JSONObject()
                                    pendingBatchId = java.util.UUID.randomUUID().toString()
                                    awaitingAcknowledgementIds = emptySet()
                                    mirrorRevision += 1
                                }
                                pendingDeleteManagedDevice = null
                                refreshAdmin()
                                status = if (hebrew) {
                                    "המכשיר ״$deleteDeviceName״ נמחק מרשימת המכשירים המנוהלים."
                                } else {
                                    "“$deleteDeviceName” was deleted from your managed-device list."
                                }
                            } catch (error: Exception) {
                                reportError(error)
                            } finally {
                                busy = false
                            }
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Text(if (hebrew) "מחיקה" else "Delete")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !busy,
                    onClick = { pendingDeleteManagedDevice = null },
                ) {
                    Text(if (hebrew) "ביטול" else "Cancel")
                }
            },
        )
    }

    pendingProtectedAction?.let { action ->
        PasswordModal(
            title = if (hebrew) "סיסמת מנהל" else "Master password",
            hebrew = hebrew,
            onDismiss = {
                pendingProtectedAction = null
                pendingProtectedTargetId = ""
            },
            onSubmit = { secret, _ ->
                if (passwordManager.verifyMasterPassword(secret)) {
                    val targetId = pendingProtectedTargetId
                    pendingProtectedAction = null
                    pendingProtectedTargetId = ""
                    performProtectedManagerAction(action, targetId)
                    null
                } else {
                    val waitSeconds = (passwordManager.masterLockRemainingMillis() + 999L) / 1000L
                    when {
                        waitSeconds > 0 && hebrew -> "יותר מדי ניסיונות. נסו שוב בעוד $waitSeconds שניות."
                        waitSeconds > 0 -> "Too many attempts. Try again in $waitSeconds seconds."
                        hebrew -> "סיסמת מנהל שגויה. המנהל לא בוטל."
                        else -> "Incorrect master password. The manager was not cancelled."
                    }
                }
            },
        )
    }
}
