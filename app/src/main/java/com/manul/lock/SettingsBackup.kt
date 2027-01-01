package com.manul.lock

import android.content.SharedPreferences
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.room.withTransaction
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import com.manul.lock.security.PasswordManager
import org.json.JSONObject

/**
 * Settings backup / restore as a plain JSON file chosen through SAF.
 *
 * Exported: non-sensitive SharedPreferences plus weekly schedules,
 * personal presets, daily quotas and location zones from the database.
 * Never exported (and rejected on import too): passwords, tokens,
 * keys, accounts, remote-management/chat state, snapshots used to
 * restore a previous policy, and error/log queues.
 */
private const val BACKUP_FORMAT = "manul-settings-backup"
private const val BACKUP_VERSION = 1

// Hard bounds for restore: a damaged or crafted file must not hang
// or OOM the app, and an oversized backup is rejected whole rather
// than half-applied.
internal const val MAX_BACKUP_CHARS = 4_000_000
private const val MAX_BACKUP_PREFERENCES = 2_000
private const val MAX_BACKUP_ENTRIES = 500
private const val MAX_BACKUP_RANGES = 100
private const val MAX_BACKUP_APPS = 2_000

/**
 * Fresh master-password check for backup export/restore, shared with
 * the launcher layout backup. No master password set = nothing to
 * verify (same rule as the settings backup in 1535).
 */
internal fun freshAdminPasswordOk(
    preferences: SharedPreferences,
    password: String,
): Boolean {
    val manager = PasswordManager(EncryptedPasswordStore(preferences))
    return !manager.hasMasterPassword || manager.verifyMasterPassword(password)
}

/** Read at most [maxChars] chars; throws instead of truncating. */
internal fun readBackupTextLimited(
    input: java.io.InputStream,
    maxChars: Int = MAX_BACKUP_CHARS,
): String {
    val reader = input.bufferedReader()
    val out = StringBuilder()
    val buffer = CharArray(8_192)
    while (true) {
        val read = reader.read(buffer)
        if (read < 0) break
        require(out.length + read <= maxChars) { "Backup file is too large." }
        out.append(buffer, 0, read)
    }
    return out.toString()
}

// Match whole underscore-separated parts, not substrings: "keywords" in
// dns_filter_keywords is an ordinary setting, while the "key" part in
// remote_management_key is a secret and must never be backed up.
private val SENSITIVE_PARTS = setOf(
    "password", "passwords", "token", "secret", "credential", "credentials",
    "supabase", "remote", "chat", "fcm", "adb", "key", "apikey", "aas",
    "email", "snapshot", "restore", "hash", "salt", "session", "pairing",
    "certificate", "certificates", "keystore", "encryption", "master",
    "crash", "pending", "processed", "private",
)

private val SENSITIVE_PHRASES = listOf(
    "google_account", "account_name", "device_id", "user_id",
    "app_lock", "error_report", "error_reporting",
)

private val SENSITIVE_EXACT = setOf(
    "frp", "onboarding_done", "self_protection_consent",
    "protection_list_requires_password", "password_settings_locked",
    "update_protections_lifted",
)

private val SENSITIVE_PREFIXES = listOf(
    "guard_settings_", "setting_policy_", "password_",
)

// The app-lock unlock-duration choice carries no secret; only the
// password/selection state around it stays out of backups.
private val BACKUP_ALLOWED_EXACT = setOf(
    "app_lock_unlock_mode",
    "app_lock_unlock_timer_minutes",
)

internal fun isSensitiveBackupKey(key: String): Boolean {
    val lower = key.lowercase()
    if (lower in BACKUP_ALLOWED_EXACT) return false
    if (lower in SENSITIVE_EXACT) return true
    if (SENSITIVE_PREFIXES.any { lower.startsWith(it) }) return true
    if (SENSITIVE_PHRASES.any { lower == it || lower.startsWith("${it}_") || lower.endsWith("_$it") || "_${it}_" in lower }) {
        return true
    }
    return lower.split('_').any { it in SENSITIVE_PARTS }
}

private data class ParsedBackup(
    val preferences: Map<String, Any>,
    val schedules: List<StoredWeeklySchedule>,
    val presets: List<AutomationPresetEntity>,
    val quotas: List<DailyQuotaEntity>,
    val zones: List<GeofenceZoneEntity>,
    val skippedSensitiveKeys: Int,
    val skippedInvalidKeys: Int = 0,
)

private data class BackupPreview(
    val changedPreferenceKeys: List<String>,
    val currentSchedules: Int,
    val currentPresets: Int,
    val currentQuotas: Int,
    val currentZones: Int,
)

private fun encodePreferenceValue(value: Any): JSONObject? = when (value) {
    is Boolean -> JSONObject().put("t", "b").put("v", value)
    is Int -> JSONObject().put("t", "i").put("v", value)
    is Long -> JSONObject().put("t", "l").put("v", value)
    is Float -> JSONObject().put("t", "f").put("v", value.toDouble())
    is String -> JSONObject().put("t", "s").put("v", value)
    is Set<*> -> JSONObject().put("t", "ss")
        .put("v", JSONArray(value.filterIsInstance<String>().sorted()))
    else -> null
}

private fun decodePreferenceValue(obj: JSONObject): Any? {
    val raw = obj.opt("v") ?: return null
    return when (obj.optString("t")) {
        "b" -> raw as? Boolean
        "i" -> (raw as? Number)?.toInt()
        "l" -> (raw as? Number)?.toLong()
        "f" -> (raw as? Number)?.toFloat()
        "s" -> (raw as? String)?.takeIf { it.length <= 1_000_000 }
        "ss" -> (raw as? JSONArray)?.takeIf { it.length() <= MAX_BACKUP_APPS }?.let { array ->
            (0 until array.length())
                .mapNotNull { array.optString(it).takeIf { v -> v.isNotBlank() && v.length <= 500 } }
                .toSet()
                .takeIf { it.size == array.length() }
        }
        else -> null
    }
}

internal fun encryptSettingsBackup(plain: String, password: String): String {
    require(password.length >= 4) { "Backup password must be at least 4 characters." }
    val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
    val iv = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
    val spec = javax.crypto.spec.PBEKeySpec(password.toCharArray(), salt, 120_000, 256)
    val key = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        .generateSecret(spec).encoded
    val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(
        javax.crypto.Cipher.ENCRYPT_MODE,
        javax.crypto.spec.SecretKeySpec(key, "AES"),
        javax.crypto.spec.GCMParameterSpec(128, iv),
    )
    fun b64(bytes: ByteArray) =
        android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
    return "MANUL-BACKUP-2:" + b64(salt) + ":" + b64(iv) + ":" +
        b64(cipher.doFinal(plain.toByteArray()))
}

internal fun decryptSettingsBackup(text: String, password: String): String {
    require(text.length <= MAX_BACKUP_CHARS) { "Backup file is too large." }
    if (!text.startsWith("MANUL-BACKUP-2:")) return text
    require(password.isNotBlank()) { "Backup password required." }
    val parts = text.removePrefix("MANUL-BACKUP-2:").split(":")
    require(parts.size == 3) { "Damaged backup file." }
    // Exact salt/IV sizes this format writes; anything else is damaged.
    require(parts[0].length <= 64 && parts[1].length <= 64) { "Damaged backup file." }
    fun unb64(value: String) = android.util.Base64.decode(value, android.util.Base64.NO_WRAP)
    val spec = javax.crypto.spec.PBEKeySpec(
        password.toCharArray(), unb64(parts[0]), 120_000, 256,
    )
    val key = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        .generateSecret(spec).encoded
    val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(
        javax.crypto.Cipher.DECRYPT_MODE,
        javax.crypto.spec.SecretKeySpec(key, "AES"),
        javax.crypto.spec.GCMParameterSpec(128, unb64(parts[1])),
    )
    return String(cipher.doFinal(unb64(parts[2])))
}

private suspend fun buildBackupJson(app: ManulApplication, preferences: SharedPreferences): String {
    val prefs = JSONObject()
    preferences.all.entries
        .filterNot { (key, _) -> isSensitiveBackupKey(key) }
        .sortedBy { it.key }
        .forEach { (key, value) ->
            if (value != null) encodePreferenceValue(value)?.let { prefs.put(key, it) }
        }
    val schedules = JSONArray()
    app.database.weeklyScheduleDao().getAll().forEach { stored ->
        val s = stored.schedule
        schedules.put(
            JSONObject()
                .put("name", s.name).put("enabled", s.enabled)
                .put("daysMask", s.daysMask).put("appPolicy", s.appPolicy)
                .put("appAction", s.appAction)
                .put("homeMode", s.homeMode ?: JSONObject.NULL)
                .put("presetId", s.presetId ?: JSONObject.NULL)
                .put("ranges", JSONArray(stored.ranges.sortedBy { it.position }.map { range ->
                    JSONObject().put("position", range.position)
                        .put("startMinute", range.startMinute)
                        .put("endMinute", range.endMinute)
                }))
                .put("apps", JSONArray(stored.apps.map { it.packageName }.sorted())),
        )
    }
    val presets = JSONArray()
    app.database.automationPresetDao().observeAll().first().forEach { preset ->
        presets.put(
            JSONObject()
                .put("id", preset.id).put("name", preset.name)
                .put("packageNames", preset.packageNames)
                .put("appPolicy", preset.appPolicy)
                .put("homeMode", preset.homeMode ?: JSONObject.NULL)
                .put("userRestrictions", preset.userRestrictions)
                .put("enabled", preset.enabled),
        )
    }
    val quotas = JSONArray()
    app.database.dailyQuotaDao().getAll().forEach { quota ->
        quotas.put(
            JSONObject()
                .put("name", quota.name).put("packageNames", quota.packageNames)
                .put("allowanceMinutes", quota.allowanceMinutes)
                .put("enabled", quota.enabled)
                .put("windowEnabled", quota.windowEnabled)
                .put("windowStartMinute", quota.windowStartMinute)
                .put("windowEndMinute", quota.windowEndMinute),
        )
    }
    val zones = JSONArray()
    app.database.geofenceZoneDao().getAll().forEach { zone ->
        zones.put(
            JSONObject()
                .put("id", zone.id).put("name", zone.name)
                .put("latitude", zone.latitude).put("longitude", zone.longitude)
                .put("radiusMeters", zone.radiusMeters.toDouble())
                .put("packageNames", zone.packageNames)
                .put("homeMode", zone.homeMode ?: JSONObject.NULL)
                .put("presetId", zone.presetId ?: JSONObject.NULL)
                .put("enabled", zone.enabled)
                .put("activeHoursEnabled", zone.activeHoursEnabled)
                .put("activeStartMinute", zone.activeStartMinute)
                .put("activeEndMinute", zone.activeEndMinute)
                .put("groupId", zone.groupId).put("activeRanges", zone.activeRanges)
                .put("appPolicy", zone.appPolicy).put("appAction", zone.appAction)
                .put("daysMask", zone.daysMask),
        )
    }
    return JSONObject()
        .put("format", BACKUP_FORMAT)
        .put("version", BACKUP_VERSION)
        .put("exportedAt", Instant.now().toString())
        .put("appVersion", BuildConfig.VERSION_NAME)
        .put("preferences", prefs)
        .put("schedules", schedules)
        .put("presets", presets)
        .put("quotas", quotas)
        .put("zones", zones)
        .toString(2)
}

private fun JSONObject.optNullableString(key: String): String? =
    if (isNull(key)) null else optString(key).takeIf(String::isNotBlank)

private fun JSONObject.optNullableLong(key: String): Long? =
    if (isNull(key) || !has(key)) null else optLong(key)

private fun parseBackupJson(text: String): ParsedBackup {
    require(text.length <= MAX_BACKUP_CHARS) { "Backup file is too large." }
    fun boundedString(obj: JSONObject, key: String, max: Int): String {
        val value = obj.optString(key)
        require(value.length <= max) { "Backup field is too large." }
        return value
    }
    fun boundedArray(root: JSONObject, key: String): JSONArray {
        val array = root.optJSONArray(key) ?: JSONArray()
        require(array.length() <= MAX_BACKUP_ENTRIES) { "Backup has too many entries." }
        return array
    }
    val root = JSONObject(text)
    require(root.optString("format") == BACKUP_FORMAT) { "Not a Manul settings backup." }
    require(root.optInt("version", 0) in 1..BACKUP_VERSION) { "Unsupported backup version." }

    var skipped = 0
    var skippedInvalid = 0
    val prefs = linkedMapOf<String, Any>()
    val prefsObj = root.optJSONObject("preferences") ?: JSONObject()
    require(prefsObj.length() <= MAX_BACKUP_PREFERENCES) {
        "Backup has too many preferences."
    }
    prefsObj.keys().forEach { key ->
        when {
            key.length > 200 -> skippedInvalid++
            isSensitiveBackupKey(key) -> skipped++
            else -> {
                val decoded = prefsObj.optJSONObject(key)?.let(::decodePreferenceValue)
                if (decoded != null) prefs[key] = decoded else skippedInvalid++
            }
        }
    }

    val presets = mutableListOf<AutomationPresetEntity>()
    val presetsArray = boundedArray(root, "presets")
    for (i in 0 until presetsArray.length()) {
        val o = presetsArray.getJSONObject(i)
        ScheduledAppPolicy.valueOf(o.optString("appPolicy", "BLOCK_DURING_RANGE"))
        o.optNullableString("homeMode")?.let(ScheduledHomeMode::valueOf)
        presets += AutomationPresetEntity(
            id = o.optLong("id"),
            name = boundedString(o, "name", 200),
            packageNames = boundedString(o, "packageNames", 50_000),
            appPolicy = o.optString("appPolicy", "BLOCK_DURING_RANGE"),
            homeMode = o.optNullableString("homeMode"),
            userRestrictions = boundedString(o, "userRestrictions", 10_000),
            enabled = o.optBoolean("enabled"),
        )
    }

    val schedules = mutableListOf<StoredWeeklySchedule>()
    val schedulesArray = boundedArray(root, "schedules")
    for (i in 0 until schedulesArray.length()) {
        val o = schedulesArray.getJSONObject(i)
        val daysMask = o.optInt("daysMask")
        require(daysMask and 0x7f.inv() == 0) { "Invalid weekday mask in backup." }
        ScheduledAppPolicy.valueOf(o.optString("appPolicy", "BLOCK_DURING_RANGE"))
        ScheduledAppAction.valueOf(o.optString("appAction", "HIDE"))
        o.optNullableString("homeMode")?.let(ScheduledHomeMode::valueOf)
        val rangesArray = o.optJSONArray("ranges") ?: JSONArray()
        require(rangesArray.length() <= MAX_BACKUP_RANGES) {
            "Backup schedule has too many ranges."
        }
        val ranges = (0 until rangesArray.length()).map { index ->
            val r = rangesArray.getJSONObject(index)
            val start = r.optInt("startMinute")
            val end = r.optInt("endMinute")
            require(start in 0..1439 && end in 0..1439 && (start != end || start == 0)) {
                "Invalid schedule range in backup."
            }
            WeeklyScheduleRangeEntity(0, r.optInt("position", index), start, end)
        }
        val appsArray = o.optJSONArray("apps") ?: JSONArray()
        require(appsArray.length() <= MAX_BACKUP_APPS) {
            "Backup schedule has too many apps."
        }
        val apps = (0 until appsArray.length())
            .map { appsArray.optString(it) }
            .filter { it.isNotBlank() && it.length <= 300 }.distinct()
            .map { WeeklyScheduleAppEntity(0, it) }
        val enabled = o.optBoolean("enabled")
        require(!enabled || (daysMask != 0 && ranges.isNotEmpty())) {
            "Enabled schedule in backup has no days or ranges."
        }
        schedules += StoredWeeklySchedule(
            schedule = WeeklyScheduleEntity(
                id = 0,
                name = boundedString(o, "name", 200),
                enabled = enabled,
                daysMask = daysMask,
                appPolicy = o.optString("appPolicy", "BLOCK_DURING_RANGE"),
                appAction = o.optString("appAction", "HIDE"),
                homeMode = o.optNullableString("homeMode"),
                presetId = o.optNullableLong("presetId"),
            ),
            ranges = ranges,
            apps = apps,
        )
    }

    val quotas = mutableListOf<DailyQuotaEntity>()
    val quotasArray = boundedArray(root, "quotas")
    for (i in 0 until quotasArray.length()) {
        val o = quotasArray.getJSONObject(i)
        val minutes = o.optInt("allowanceMinutes")
        require(minutes in 1..100_000) { "Invalid quota duration in backup." }
        quotas += DailyQuotaEntity(
            id = 0,
            name = boundedString(o, "name", 200),
            packageNames = boundedString(o, "packageNames", 50_000),
            allowanceMinutes = minutes,
            enabled = o.optBoolean("enabled"),
            windowEnabled = o.optBoolean("windowEnabled"),
            windowStartMinute = o.optInt("windowStartMinute", 480).coerceIn(0, 1439),
            windowEndMinute = o.optInt("windowEndMinute", 1200).coerceIn(0, 1439),
        )
    }

    val zones = mutableListOf<GeofenceZoneEntity>()
    val zonesArray = boundedArray(root, "zones")
    for (i in 0 until zonesArray.length()) {
        val o = zonesArray.getJSONObject(i)
        val latitude = o.optDouble("latitude")
        val longitude = o.optDouble("longitude")
        require(latitude in -90.0..90.0 && longitude in -180.0..180.0) {
            "Invalid zone location in backup."
        }
        o.optNullableString("homeMode")?.let(ScheduledHomeMode::valueOf)
        zones += GeofenceZoneEntity(
            id = boundedString(o, "id", 200).ifBlank { UUID.randomUUID().toString() },
            name = boundedString(o, "name", 200),
            latitude = latitude,
            longitude = longitude,
            radiusMeters = ZoneRadiusPolicy.normalize(o.optDouble("radiusMeters", 500.0).toFloat()),
            packageNames = boundedString(o, "packageNames", 50_000),
            homeMode = o.optNullableString("homeMode"),
            presetId = o.optNullableLong("presetId"),
            enabled = o.optBoolean("enabled"),
            activeHoursEnabled = o.optBoolean("activeHoursEnabled"),
            activeStartMinute = o.optInt("activeStartMinute", 1320).coerceIn(0, 1439),
            activeEndMinute = o.optInt("activeEndMinute", 420).coerceIn(0, 1439),
            groupId = boundedString(o, "groupId", 200),
            activeRanges = boundedString(o, "activeRanges", 10_000),
            appPolicy = ScheduledAppPolicy.valueOf(o.optString("appPolicy", "BLOCK_DURING_RANGE")).name,
            appAction = ScheduledAppAction.valueOf(o.optString("appAction", "DISABLE")).name,
            daysMask = o.optInt("daysMask", 127).let { if (it and 127 == 0) 127 else it and 127 },
        )
    }
    require(zones.map { it.id }.distinct().size == zones.size) { "Duplicate zone id in backup." }

    return ParsedBackup(prefs, schedules, presets, quotas, zones, skipped, skippedInvalid)
}

private suspend fun previewBackup(
    app: ManulApplication,
    preferences: SharedPreferences,
    parsed: ParsedBackup,
): BackupPreview {
    val current = preferences.all
    val changed = parsed.preferences.entries
        .filter { (key, value) -> current[key] != value }
        .map { it.key }
        .sorted()
    return BackupPreview(
        changedPreferenceKeys = changed,
        currentSchedules = app.database.weeklyScheduleDao().getAll().size,
        currentPresets = app.database.automationPresetDao().observeAll().first().size,
        currentQuotas = app.database.dailyQuotaDao().getAll().size,
        currentZones = app.database.geofenceZoneDao().getAll().size,
    )
}

private data class BackupApplyResult(
    val databaseApplied: Boolean,
    val preferencesApplied: Boolean,
    val policyReconciled: Boolean,
) {
    val complete: Boolean
        get() = databaseApplied && preferencesApplied && policyReconciled
}

private suspend fun applyBackup(
    app: ManulApplication,
    preferences: SharedPreferences,
    parsed: ParsedBackup,
): BackupApplyResult {
    app.database.withTransaction {
        app.database.geofenceZoneDao().getAll().forEach { app.database.geofenceZoneDao().delete(it.id) }
        app.database.dailyQuotaDao().getAll().forEach { app.database.dailyQuotaDao().delete(it.id) }
        app.database.weeklyScheduleDao().getAll().forEach {
            app.database.weeklyScheduleDao().delete(it.schedule.id)
        }
        app.database.automationPresetDao().observeAll().first().forEach {
            app.database.automationPresetDao().delete(it.id)
        }
        val presetIdMap = mutableMapOf<Long, Long>()
        parsed.presets.forEach { preset ->
            presetIdMap[preset.id] =
                app.database.automationPresetDao().insert(preset.copy(id = 0))
        }
        parsed.schedules.forEach { stored ->
            app.database.weeklyScheduleDao().save(
                stored.schedule.copy(
                    id = 0,
                    presetId = stored.schedule.presetId?.let(presetIdMap::get),
                ),
                stored.ranges,
                stored.apps,
            )
        }
        parsed.quotas.forEach { app.database.dailyQuotaDao().insert(it.copy(id = 0)) }
        parsed.zones.forEach { zone ->
            app.database.geofenceZoneDao().insert(
                zone.copy(presetId = zone.presetId?.let(presetIdMap::get)),
            )
        }
    }
    val editor = preferences.edit()
    parsed.preferences.forEach { (key, value) ->
        when (value) {
            is Boolean -> editor.putBoolean(key, value)
            is Int -> editor.putInt(key, value)
            is Long -> editor.putLong(key, value)
            is Float -> editor.putFloat(key, value)
            is String -> editor.putString(key, value)
            is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
        }
    }
    val preferencesApplied = editor.commit()
    // Restored policy must be enforced now, not after a restart, and
    // a crafted file must not leave protections silently weakened:
    // sensitive protection keys were already rejected on import.
    // A failure in any phase is reported as a partial restore, never
    // as success: the database transaction above has already landed
    // by the time preferences are written.
    val reconciled = preferencesApplied &&
        runCatching { SettingPolicyEnforcementManager.reconcileNow(app) }.isSuccess
    return BackupApplyResult(
        databaseApplied = true,
        preferencesApplied = preferencesApplied,
        policyReconciled = reconciled,
    )
}

@Composable
internal fun SettingsBackupSection(
    app: ManulApplication,
    preferences: SharedPreferences,
    hebrew: Boolean,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Pair<ParsedBackup, BackupPreview>?>(null) }
    var backupPassword by remember { mutableStateOf("") }
    var adminPassword by remember { mutableStateOf("") }
    val passwordManager = remember(preferences) {
        PasswordManager(EncryptedPasswordStore(preferences))
    }
    fun freshAdminOk(): Boolean =
        !passwordManager.hasMasterPassword ||
            passwordManager.verifyMasterPassword(adminPassword)

    fun fail(error: Throwable) {
        busy = false
        status = error.localizedMessage
            ?: if (hebrew) "הפעולה נכשלה." else "The operation failed."
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        ExternalResultPending.active = false
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            try {
                val json = encryptSettingsBackup(
                    withContext(Dispatchers.IO) { buildBackupJson(app, preferences) },
                    backupPassword,
                )
                withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openOutputStream(uri, "wt")
                        ?: error(if (hebrew) "לא ניתן לפתוח את הקובץ לכתיבה." else "Could not open the file for writing.")
                    stream.bufferedWriter().use { it.write(json) }
                }
                status = if (hebrew) {
                    "הגיבוי נשמר. סיסמאות, טוקנים ותוכן צ׳אט לא נכללו."
                } else {
                    "Backup saved. Passwords, tokens and chat content were not included."
                }
            } catch (error: Exception) {
                fail(error)
                return@launch
            }
            busy = false
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        ExternalResultPending.active = false
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            try {
                val parsed = withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openInputStream(uri)
                        ?: error(if (hebrew) "לא ניתן לפתוח את הקובץ." else "Could not open the file.")
                    val text = stream.use { readBackupTextLimited(it) }
                    // Legacy plain backups are accepted only behind
                    // the fresh admin check done before the picker.
                    parseBackupJson(decryptSettingsBackup(text, backupPassword))
                }
                val preview = withContext(Dispatchers.IO) { previewBackup(app, preferences, parsed) }
                pending = parsed to preview
                status = ""
            } catch (error: Exception) {
                fail(error)
                return@launch
            }
            busy = false
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = manulCardColors(),
        shape = ManulShapes.medium,
        border = CardDefaults.outlinedCardBorder(),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                if (hebrew) "גיבוי ושחזור הגדרות מוצפן" else "Encrypted settings backup & restore",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                if (hebrew) {
                    "ייצוא הגדרות, לוחות, מכסות ואזורי מיקום לקובץ. בלי סיסמאות, טוקנים, מפתחות או תוכן צ׳אט. שחזור מציג תצוגה מקדימה ומחליף לוחות/מכסות/אזורים קיימים רק אחרי אישור."
                } else {
                    "Export settings, schedules, quotas and zones to a file. No passwords, tokens, keys or chat content. Restore shows a preview and replaces existing schedules/quotas/zones only after confirmation."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = backupPassword, onValueChange = { backupPassword = it },
                label = { Text(if (hebrew) "סיסמת גיבוי (4+ תווים)" else "Backup password (4+ chars)") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            if (passwordManager.hasMasterPassword) {
                OutlinedTextField(
                    value = adminPassword, onValueChange = { adminPassword = it },
                    label = { Text(if (hebrew) "סיסמת מנהל לאישור טרי" else "Master password (fresh check)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        if (backupPassword.length < 4) {
                            status = if (hebrew) "גיבוי חייב סיסמה של 4 תווים לפחות" else "Backup needs a password of at least 4 characters"
                        } else if (!freshAdminOk()) {
                            status = if (hebrew) "סיסמת מנהל שגויה" else "Wrong master password"
                        } else {
                            ExternalResultPending.active = true
                            exportLauncher.launch("manul-settings-backup.json")
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) { Text(if (hebrew) "ייצוא גיבוי" else "Export backup") }
                Button(
                    onClick = {
                        if (!freshAdminOk()) {
                            status = if (hebrew) "סיסמת מנהל שגויה" else "Wrong master password"
                        } else {
                            ExternalResultPending.active = true
                            importLauncher.launch(arrayOf("application/json", "text/plain"))
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) { Text(if (hebrew) "שחזור מגיבוי" else "Restore backup") }
            }
            if (status.isNotBlank()) {
                Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }

    pending?.let { (parsed, preview) ->
        AlertDialog(
            onDismissRequest = { if (!busy) pending = null },
            title = { Text(if (hebrew) "תצוגה מקדימה לשחזור" else "Restore preview") },
            text = {
                Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        if (hebrew) {
                            "הגדרות שישתנו: ${preview.changedPreferenceKeys.size} מתוך ${parsed.preferences.size}"
                        } else {
                            "Preferences that will change: ${preview.changedPreferenceKeys.size} of ${parsed.preferences.size}"
                        },
                    )
                    if (preview.changedPreferenceKeys.isNotEmpty()) {
                        Text(
                            preview.changedPreferenceKeys.joinToString(", "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        if (hebrew) {
                            "לוחות: ${preview.currentSchedules} ← ${parsed.schedules.size} · מצבים אישיים: ${preview.currentPresets} ← ${parsed.presets.size}"
                        } else {
                            "Schedules: ${preview.currentSchedules} → ${parsed.schedules.size} · Personal modes: ${preview.currentPresets} → ${parsed.presets.size}"
                        },
                    )
                    Text(
                        if (hebrew) {
                            "מכסות: ${preview.currentQuotas} ← ${parsed.quotas.size} · אזורי מיקום: ${preview.currentZones} ← ${parsed.zones.size}"
                        } else {
                            "Quotas: ${preview.currentQuotas} → ${parsed.quotas.size} · Zones: ${preview.currentZones} → ${parsed.zones.size}"
                        },
                    )
                    if (parsed.skippedInvalidKeys > 0) {
                        Text(
                            if (hebrew) {
                                "דולגו ${parsed.skippedInvalidKeys} הגדרות לא תקינות בקובץ, הן לא ישוחזרו."
                            } else {
                                "Skipped ${parsed.skippedInvalidKeys} invalid settings in the file; they will not be restored."
                            },
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (parsed.skippedSensitiveKeys > 0) {
                        Text(
                            if (hebrew) {
                                "דולגו ${parsed.skippedSensitiveKeys} מפתחות רגישים בקובץ."
                            } else {
                                "Skipped ${parsed.skippedSensitiveKeys} sensitive keys in the file."
                            },
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Text(
                        if (hebrew) {
                            "אישור יחליף את הלוחות, המכסות והאזורים הקיימים. סיסמאות וטוקנים לא ישתנו."
                        } else {
                            "Confirming replaces existing schedules, quotas and zones. Passwords and tokens are untouched."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        if (!freshAdminOk()) {
                            status = if (hebrew) "סיסמת מנהל שגויה" else "Wrong master password"
                            return@TextButton
                        }
                        busy = true
                        scope.launch {
                            try {
                                val result = withContext(Dispatchers.IO) {
                                    applyBackup(app, preferences, parsed)
                                }
                                ScheduleBoundaryReceiver.requestRefresh(context)
                                ScheduleBoundaryReceiver.requestForceGeofenceRefresh(context)
                                pending = null
                                val skipped = parsed.skippedSensitiveKeys +
                                    parsed.skippedInvalidKeys
                                status = when {
                                    result.complete && skipped == 0 -> if (hebrew) {
                                        "השחזור הוחל. ייתכן שיידרש להפעיל מחדש את מנעול כדי שכל ההגדרות ייכנסו לתוקף."
                                    } else {
                                        "Restore applied. Restarting Manul may be needed for every setting to take effect."
                                    }
                                    result.complete -> if (hebrew) {
                                        "השחזור הוחל חלקית: דולגו $skipped הגדרות מהקובץ."
                                    } else {
                                        "Restore partially applied: $skipped settings from the file were skipped."
                                    }
                                    else -> if (hebrew) {
                                        "השחזור הוחל חלקית בלבד: לוחות/מכסות/אזורים עודכנו, אבל ההגדרות או אכיפת המדיניות לא הושלמו. הפעל מחדש את מנעול ובדוק את ההגדרות."
                                    } else {
                                        "Restore only partially applied: schedules/quotas/zones were updated, but preferences or policy enforcement did not complete. Restart Manul and check the settings."
                                    }
                                }
                            } catch (error: Exception) {
                                fail(error)
                                return@launch
                            }
                            busy = false
                        }
                    },
                ) { Text(if (hebrew) "אישור ושחזור" else "Confirm restore") }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { pending = null }) {
                    Text(if (hebrew) "ביטול" else "Cancel")
                }
            },
        )
    }
}
