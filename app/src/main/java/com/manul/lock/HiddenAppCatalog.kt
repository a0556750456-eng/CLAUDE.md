package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

/**
 * Durable hidden-app ledger.
 *
 * Android can hide/unhide and test one package by name through
 * DevicePolicyManager, but it has no official API that lists every
 * hidden package. A hidden package may also be absent from
 * PackageManager queries, including MATCH_ALL on some devices, so a
 * scan alone can lose it forever. Manul therefore records every hide
 * before asking Android to apply it and only removes the record after
 * Android verifies that the package is visible again.
 */
internal data class HiddenAppRecord(
    val packageName: String,
    val label: String,
    val source: String,
    val sources: Set<String>,
    val hiddenAtMillis: Long,
    val originallyHidden: Boolean = false,
    // Enabled setting before Manul's extra Settings-list layer, and
    // whether Manul actually applied that layer. Null/false on records
    // written by older versions.
    val originalEnabledSetting: Int? = null,
    val settingsDisableApplied: Boolean = false,
)

internal object HiddenAppSources {
    const val MANUAL = "manual"
    const val PARENTAL = "parental"
    const val REMOTE = "remote"
    const val SCHEDULE = "schedule"
    const val GEOFENCE = "geofence"
    const val PLAY_STORE = "play_store"
    const val DISABLED = "disabled"
    const val DISCOVERED = "discovered"
}

private const val HIDDEN_LEDGER_PACKAGES = "hidden_app_ledger_packages"
private const val HIDDEN_LEDGER_PREFIX = "hidden_app_ledger_"
private val PACKAGE_NAME_REGEX = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")

private fun hiddenPreferences(context: Context): SharedPreferences? =
    (context.applicationContext as? ManulApplication)?.securePreferences

private fun validPackageName(packageName: String): Boolean =
    packageName.isNotBlank() && PACKAGE_NAME_REGEX.matches(packageName)

private fun parseHiddenRecord(
    preferences: SharedPreferences,
    packageName: String,
): HiddenAppRecord {
    val raw = runCatching {
        preferences.getString(HIDDEN_LEDGER_PREFIX + packageName, null)
    }.getOrNull()
    val json = raw?.let { runCatching { JSONObject(it) }.getOrNull() }
    val sources = buildSet {
        val array = json?.optJSONArray("sources") ?: JSONArray()
        for (index in 0 until array.length()) {
            array.optString(index).takeIf(String::isNotBlank)?.let(::add)
        }
        json?.optString("source")?.takeIf(String::isNotBlank)?.let(::add)
        if (isEmpty()) add(HiddenAppSources.DISCOVERED)
    }
    return HiddenAppRecord(
        packageName = packageName,
        label = json?.optString("label").orEmpty().ifBlank { packageName },
        source = json?.optString("source").orEmpty()
            .ifBlank { sources.firstOrNull() ?: HiddenAppSources.DISCOVERED },
        sources = sources,
        hiddenAtMillis = json?.optLong("hidden_at_millis", 0L) ?: 0L,
        originallyHidden = json?.optBoolean("originally_hidden", false) ?: false,
        originalEnabledSetting = json?.takeIf { it.has("original_enabled_setting") }
            ?.optInt("original_enabled_setting"),
        settingsDisableApplied = json?.optBoolean("settings_disable_applied", false) ?: false,
    )
}

internal fun hiddenAppLedger(context: Context): Map<String, HiddenAppRecord> {
    val preferences = hiddenPreferences(context) ?: return emptyMap()
    val packages = runCatching {
        preferences.getStringSet(HIDDEN_LEDGER_PACKAGES, emptySet()).orEmpty()
    }.getOrDefault(emptySet())
    return packages.filter(::validPackageName)
        .associateWith { parseHiddenRecord(preferences, it) }
}

/** Single-record lookup; batch hiding must not re-parse the whole ledger per app. */
internal fun hiddenAppRecord(context: Context, packageName: String): HiddenAppRecord? {
    val preferences = hiddenPreferences(context) ?: return null
    val packages = runCatching {
        preferences.getStringSet(HIDDEN_LEDGER_PACKAGES, emptySet()).orEmpty()
    }.getOrDefault(emptySet())
    if (packageName !in packages) return null
    return parseHiddenRecord(preferences, packageName)
}

@Synchronized
internal fun recordHiddenApp(
    context: Context,
    packageName: String,
    label: String?,
    source: String,
    originallyHidden: Boolean = false,
    originalEnabledSetting: Int? = null,
    settingsDisableApplied: Boolean? = null,
): HiddenAppRecord {
    require(validPackageName(packageName)) { "Invalid package name: $packageName" }
    val preferences = hiddenPreferences(context)
        ?: error("Manul preferences are unavailable; the hidden-app ledger cannot be saved.")
    val existing = hiddenAppRecord(context, packageName)
    val sources = (existing?.sources.orEmpty() + source).filter(String::isNotBlank).toSet()
    val record = HiddenAppRecord(
        packageName = packageName,
        label = label?.takeIf(String::isNotBlank)
            ?: existing?.label?.takeIf { it.isNotBlank() && it != packageName }
            ?: packageName,
        source = existing?.source?.takeIf(String::isNotBlank) ?: source,
        sources = sources,
        hiddenAtMillis = existing?.hiddenAtMillis?.takeIf { it > 0L }
            ?: System.currentTimeMillis(),
        originallyHidden = existing?.originallyHidden ?: originallyHidden,
        originalEnabledSetting = existing?.originalEnabledSetting ?: originalEnabledSetting,
        settingsDisableApplied = settingsDisableApplied
            ?: existing?.settingsDisableApplied ?: false,
    )
    val packages = (hiddenPreferences(context)
        ?.getStringSet(HIDDEN_LEDGER_PACKAGES, emptySet()).orEmpty()) + packageName
    val json = JSONObject()
        .put("label", record.label)
        .put("source", record.source)
        .put("sources", JSONArray(record.sources.sorted()))
        .put("hidden_at_millis", record.hiddenAtMillis)
        .put("originally_hidden", record.originallyHidden)
        .put("settings_disable_applied", record.settingsDisableApplied)
    record.originalEnabledSetting?.let { json.put("original_enabled_setting", it) }
    check(
        preferences.edit()
            .putStringSet(HIDDEN_LEDGER_PACKAGES, packages)
            .putString(HIDDEN_LEDGER_PREFIX + packageName, json.toString())
            .commit(),
    ) { "Could not save the hidden-app ledger for $packageName." }
    return record
}

@Synchronized
private fun removeHiddenAppLedger(context: Context, packageName: String) {
    val preferences = hiddenPreferences(context) ?: return
    val packages = (hiddenPreferences(context)?.getStringSet(HIDDEN_LEDGER_PACKAGES, emptySet()).orEmpty()) - packageName
    check(
        preferences.edit()
            .putStringSet(HIDDEN_LEDGER_PACKAGES, packages)
            .remove(HIDDEN_LEDGER_PREFIX + packageName)
            .commit(),
    ) { "Could not clear the hidden-app ledger for $packageName." }
}

@Synchronized
internal fun removeHiddenAppSource(context: Context, packageName: String, source: String) {
    val record = hiddenAppRecord(context, packageName) ?: return
    val remaining = record.sources - source
    if (remaining.isEmpty()) {
        removeHiddenAppLedger(context, packageName)
        return
    }
    val preferences = hiddenPreferences(context) ?: return
    val json = JSONObject()
        .put("label", record.label)
        .put("source", remaining.first())
        .put("sources", JSONArray(remaining.sorted()))
        .put("hidden_at_millis", record.hiddenAtMillis)
        .put("originally_hidden", record.originallyHidden)
        .put("settings_disable_applied", record.settingsDisableApplied)
    record.originalEnabledSetting?.let { json.put("original_enabled_setting", it) }
    check(
        preferences.edit()
            .putString(HIDDEN_LEDGER_PREFIX + packageName, json.toString())
            .commit(),
    ) { "Could not update the hidden-app ledger for $packageName." }
}

private fun hiddenOwner(context: Context): Pair<DevicePolicyManager, Boolean>? {
    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE)
        as? DevicePolicyManager ?: return null
    val owner = runCatching {
        dpm.isDeviceOwnerApp(context.packageName) ||
            dpm.isProfileOwnerApp(context.packageName)
    }.getOrDefault(false)
    return dpm to owner
}

private fun packageLabel(context: Context, packageName: String): String =
    runCatching {
        val info = context.packageManager.getApplicationInfo(
            packageName,
            PackageManager.MATCH_ALL or PackageManager.MATCH_UNINSTALLED_PACKAGES,
        )
        context.packageManager.getApplicationLabel(info).toString()
    }.getOrDefault(packageName)


/**
 * Whether Manul should add the extra disabled layer on top of a hidden
 * package. Pure so the decision is unit-testable without a device.
 */
internal fun shouldApplySettingsDisableLayer(
    essential: Boolean,
    alreadyApplied: Boolean,
    currentEnabledSetting: Int?,
): Boolean = !essential && !alreadyApplied && currentEnabledSetting != null &&
    currentEnabledSetting != PackageManager.COMPONENT_ENABLED_STATE_DISABLED

/**
 * Extra layer so a hidden app also disappears from the phone's own
 * Settings app list on as many devices as Android allows.
 *
 * setApplicationHidden is the strongest reversible hide Android gives
 * a Device/Profile Owner, but whether the OEM Settings app still lists
 * the package is device-dependent: some builds filter hidden packages
 * out, others query with MATCH_ALL and keep showing them. AOSP
 * Settings additionally drops packages whose enabled setting is
 * DISABLED (only DISABLED_USER stays, in the Disabled list), so where
 * Android permits the enabled-setting change, applying DISABLED on top
 * of hidden removes the row there too.
 *
 * Changing another package's enabled setting needs
 * CHANGE_COMPONENT_ENABLED_STATE, which a regular app does not hold,
 * so on many devices Android refuses; that refusal must never fail
 * the hide itself. The original setting is recorded first and
 * restored exactly on unhide. Essential packages are never disabled:
 * hiding them is already reversible, disabling core telephony/home
 * could stick the phone.
 */
@Synchronized
private fun applySettingsDisableLayer(context: Context, packageName: String) {
    val record = hiddenAppRecord(context, packageName) ?: return
    val current = runCatching {
        context.packageManager.getApplicationEnabledSetting(packageName)
    }.getOrNull()
    if (!shouldApplySettingsDisableLayer(
            essential = isEssentialPackage(context, packageName),
            alreadyApplied = record.settingsDisableApplied,
            currentEnabledSetting = current,
        )
    ) return
    // Record the original before touching Android, so a crash between
    // applying and recording can still restore exactly.
    recordHiddenApp(
        context, packageName, record.label, record.source,
        originallyHidden = record.originallyHidden,
        originalEnabledSetting = current,
    )
    val applied = runCatching {
        context.packageManager.setApplicationEnabledSetting(
            packageName,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
        context.packageManager.getApplicationEnabledSetting(packageName) ==
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }.getOrDefault(false)
    if (applied) {
        recordHiddenApp(
            context, packageName, record.label, record.source,
            originallyHidden = record.originallyHidden,
            settingsDisableApplied = true,
        )
    }
}

/** Restores exactly the enabled setting Manul's layer replaced. */
@Synchronized
private fun restoreSettingsDisableLayer(context: Context, packageName: String) {
    val record = hiddenAppRecord(context, packageName) ?: return
    if (!record.settingsDisableApplied) return
    val original = record.originalEnabledSetting
        ?: PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
    context.packageManager.setApplicationEnabledSetting(
        packageName, original, PackageManager.DONT_KILL_APP,
    )
    check(
        runCatching {
            context.packageManager.getApplicationEnabledSetting(packageName)
        }.getOrNull() == original,
    ) { "Android did not restore the enabled setting for $packageName." }
    recordHiddenApp(
        context, packageName, record.label, record.source,
        originallyHidden = record.originallyHidden,
        settingsDisableApplied = false,
    )
}

/**
 * Re-applies the Settings-list layer to apps hidden by older versions
 * (or before an OEM update started listing them), so existing hidden
 * apps get the same treatment as newly hidden ones. Best-effort per
 * package; a refusal on one device/package never blocks the rest.
 */
@Synchronized
internal fun reapplyHiddenSettingsLayer(context: Context) {
    val ownerState = hiddenOwner(context) ?: return
    if (!ownerState.second) return
    val (dpm, _) = ownerState
    val admin = manulAdminComponent(context)
    hiddenAppLedger(context).keys.forEach { packageName ->
        runCatching {
            if (dpm.isApplicationHidden(admin, packageName)) {
                applySettingsDisableLayer(context, packageName)
            }
        }
    }
}

/**
 * Central hide/unhide path. Hiding writes the ledger first and keeps
 * it on failure. Unhiding removes it only after Android verifies the
 * package is no longer hidden.
 */
@Synchronized
internal fun setManulApplicationHidden(
    context: Context,
    packageName: String,
    hidden: Boolean,
    label: String? = null,
    source: String = HiddenAppSources.MANUAL,
): Boolean {
    val (dpm, owner) = hiddenOwner(context)
        ?: error("Device policy is unavailable.")
    check(owner) { "Device/Profile Owner is required to hide or unhide apps." }
    // Manul must remain launchable from Android's app drawer. Hiding the
    // management app itself can make its launcher icon disappear and leave
    // the user without a normal way to reopen the app.
    check(!hidden || packageName != context.packageName) {
        "Manul cannot hide itself; remove only its Home-screen shortcut instead."
    }
    val admin = manulAdminComponent(context)
    if (hidden) {
        val existingRecord = hiddenAppRecord(context, packageName)
        val wasHiddenBeforeThisSource = existingRecord?.originallyHidden
            ?: runCatching { dpm.isApplicationHidden(admin, packageName) }.getOrDefault(false)
        recordHiddenApp(
            context,
            packageName,
            label ?: packageLabel(context, packageName),
            source,
            originallyHidden = wasHiddenBeforeThisSource,
        )
        check(dpm.setApplicationHidden(admin, packageName, true)) {
            "Android rejected hiding $packageName."
        }
        check(dpm.isApplicationHidden(admin, packageName)) {
            "Android did not verify $packageName as hidden."
        }
        recordHiddenApp(context, packageName, label ?: packageLabel(context, packageName), source)
        // Also keep it out of the phone Settings app list where the
        // device allows; refusal never undoes the verified hide.
        runCatching { applySettingsDisableLayer(context, packageName) }
        return true
    }
    // Restore the enabled setting first, while still hidden. A
    // refusal here must not trap the app hidden forever: unhide still
    // proceeds and the app then shows in Manul's Disabled list, where
    // Enable restores it.
    runCatching { restoreSettingsDisableLayer(context, packageName) }
    check(dpm.setApplicationHidden(admin, packageName, false)) {
        "Android rejected unhiding $packageName."
    }
    check(!dpm.isApplicationHidden(admin, packageName)) {
        "Android still reports $packageName as hidden."
    }
    removeHiddenAppLedger(context, packageName)
    return false
}

/**
 * Automatic open mode override: temporarily unhides without touching
 * the ledger, so every hide source returns exactly when the open
 * window ends. Reapplying restores the ledger state.
 */
@Synchronized
internal fun setOpenWindowHiddenOverride(context: Context, packageName: String, open: Boolean) {
    val (dpm, owner) = hiddenOwner(context) ?: return
    if (!owner) return
    val admin = manulAdminComponent(context)
    if (open) {
        runCatching { restoreSettingsDisableLayer(context, packageName) }
        check(dpm.setApplicationHidden(admin, packageName, false)) {
            "Android rejected opening $packageName."
        }
    } else if (hiddenAppRecord(context, packageName) != null) {
        check(dpm.setApplicationHidden(admin, packageName, true)) {
            "Android rejected re-hiding $packageName."
        }
        runCatching { applySettingsDisableLayer(context, packageName) }
    }
}

/**
 * Releases only one hiding source. If another source still owns the
 * hide (for example a manual hide underneath a schedule), the app
 * stays hidden and only the schedule source is removed.
 */
@Synchronized
internal fun unhideManulApplicationForSource(
    context: Context,
    packageName: String,
    source: String,
): Boolean {
    val record = hiddenAppRecord(context, packageName)
    val remainingSources = record?.sources.orEmpty() - source
    if (record?.originallyHidden == true && remainingSources.isEmpty()) {
        // It was already hidden before this schedule/source took ownership.
        // Remove our bookkeeping but leave Android's original hidden state intact.
        // Manul's own Settings-list layer is still ours to restore.
        runCatching { restoreSettingsDisableLayer(context, packageName) }
        removeHiddenAppLedger(context, packageName)
        return true
    }
    if (record != null && remainingSources.isNotEmpty()) {
        removeHiddenAppSource(context, packageName, source)
        return true
    }
    return setManulApplicationHidden(
        context,
        packageName,
        hidden = false,
        label = record?.label,
        source = source,
    )
}

private fun addPackageCandidates(
    target: MutableSet<String>,
    values: Collection<String?>,
) {
    values.forEach { value ->
        value?.split(',', ';', '\n', ' ')?.forEach { token ->
            val candidate = token.trim().trim('"', '\'')
            if (validPackageName(candidate)) target += candidate
        }
    }
}

private fun knownPackageCandidates(context: Context): Set<String> {
    val candidates = mutableSetOf<String>()
    val preferences = hiddenPreferences(context)
    if (preferences != null) {
        RestrictionSource.values().forEach { source ->
            addPackageCandidates(
                candidates,
                PolicyEnforcementManager.sourcePackages(preferences, source),
            )
        }
        listOf(
            AppLockStore.KEY_PACKAGES,
            "parental_hidden_system_packages",
            ParentalControlPreferences.MEDIA_PACKAGES,
            "stage9_multi_apps",
            "stage9_pinned_apps",
            "stage9_lock_task_owned_packages",
        ).forEach { key ->
            addPackageCandidates(
                candidates,
                runCatching { preferences.getStringSet(key, emptySet()).orEmpty() }
                    .getOrDefault(emptySet()),
            )
        }
        ParentalControlPreferences.settingsActions.forEach { action ->
            addPackageCandidates(
                candidates,
                runCatching {
                    preferences.getStringSet(
                        ParentalControlPreferences.SETTINGS_PREFIX + action,
                        emptySet(),
                    ).orEmpty()
                }.getOrDefault(emptySet()),
            )
        }
        listOf(
            ManulHomeLauncher.SINGLE_KIOSK_TARGET,
            "stage9_single_selected_package",
            "stage9_console_selected_package",
            "stage9_selected_app",
            "stage9_last_launched_package",
        ).forEach { key ->
            addPackageCandidates(candidates, listOf(preferences.getString(key, null)))
        }
        // Launcher folders and assignments encode package names in
        // preference keys/values; DNS and parental rules encode them in
        // key suffixes. These are known packages even when the package
        // itself no longer appears in a PackageManager scan.
        runCatching { preferences.all }.getOrDefault(emptyMap()).forEach { (key, value) ->
            when {
                key.startsWith("dns_filter_app_mode_") ->
                    addPackageCandidates(candidates, listOf(key.removePrefix("dns_filter_app_mode_")))
                key.startsWith("dns_filter_app_domains_") ->
                    addPackageCandidates(candidates, listOf(key.removePrefix("dns_filter_app_domains_")))
                key.startsWith("parental_suspended_rules_") ->
                    addPackageCandidates(candidates, listOf(key.removePrefix("parental_suspended_rules_")))
                key == "stage9_launcher_app_categories" && value is Set<*> ->
                    addPackageCandidates(
                        candidates,
                        value.filterIsInstance<String>().map { it.substringAfter('|', "") },
                    )
                key.startsWith("stage9_kiosk_folders_") && value is Set<*> ->
                    addPackageCandidates(candidates, value.filterIsInstance<String>())
            }
        }
    }

    // Schedules, quotas, location zones, presets and ignored updates
    // live in Room. Query only their package columns directly so this
    // synchronous catalog can still find a legacy hidden package that
    // PackageManager no longer returns. Missing tables are ignored.
    val app = context.applicationContext as? ManulApplication
    if (app != null) {
        runCatching {
            val database = app.database.openHelper.readableDatabase
            listOf(
                "SELECT packageName FROM weekly_schedule_apps",
                "SELECT packageNames FROM automation_presets",
                "SELECT packageNames FROM daily_quotas",
                "SELECT packageNames FROM geofence_zones",
                "SELECT packageName FROM ignored_updates",
            ).forEach { sql ->
                runCatching {
                    database.query(sql).use { cursor ->
                        while (cursor.moveToNext()) {
                            addPackageCandidates(candidates, listOf(cursor.getString(0)))
                        }
                    }
                }
            }
        }
    }
    candidates.remove(context.packageName)
    return candidates
}

private fun scannedPackageCandidates(context: Context): Set<String> {
    val packageManager = context.packageManager
    val candidates = mutableSetOf<String>()
    val flags = PackageManager.MATCH_ALL or
        PackageManager.MATCH_UNINSTALLED_PACKAGES or
        PackageManager.MATCH_DISABLED_COMPONENTS
    runCatching {
        @Suppress("DEPRECATION")
        packageManager.getInstalledApplications(flags)
            .mapTo(candidates) { it.packageName }
    }
    runCatching {
        @Suppress("DEPRECATION")
        packageManager.getInstalledPackages(flags)
            .mapTo(candidates) { it.packageName }
    }
    runCatching {
        val probe = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        packageManager.queryIntentActivities(probe, flags)
            .mapNotNullTo(candidates) { it.activityInfo?.packageName }
    }
    candidates.remove(context.packageName)
    return candidates.filterTo(mutableSetOf(), ::validPackageName)
}

/**
 * Every package Manul knows is hidden: durable ledger first, then
 * PackageManager scans and every known local selection, each checked
 * by package name with isApplicationHidden. A verified legacy hidden
 * package is adopted into the ledger so it cannot disappear again.
 */
internal fun manulHiddenPackages(context: Context): Set<String> {
    val ledger = hiddenAppLedger(context)
    val ownerState = hiddenOwner(context)
    if (ownerState == null || !ownerState.second) {
        // Without ownership Android may refuse the per-package check,
        // but the ledger is still Manul's recovery list and must stay
        // visible instead of silently losing the apps it hid.
        return ledger.keys
    }
    val (dpm, _) = ownerState
    val admin = manulAdminComponent(context)
    val candidates = ledger.keys + scannedPackageCandidates(context) +
        knownPackageCandidates(context)
    val hidden = mutableSetOf<String>()
    candidates.forEach { packageName ->
        val isHidden = runCatching {
            dpm.isApplicationHidden(admin, packageName)
        }.getOrNull()
        when (isHidden) {
            true -> {
                hidden += packageName
                if (packageName !in ledger) {
                    runCatching {
                        recordHiddenApp(
                            context,
                            packageName,
                            packageLabel(context, packageName),
                            HiddenAppSources.DISCOVERED,
                        )
                    }
                }
            }
            false -> {
                // Definitive visible state: the record is stale (for
                // example unhidden outside Manul), so it must not keep
                // producing a synthetic row forever.
                if (packageName in ledger) {
                    runCatching { removeHiddenAppLedger(context, packageName) }
                }
            }
            null -> {
                // A failed check is not proof of visibility; keep the
                // ledger entry so recovery remains possible.
                if (packageName in ledger) hidden += packageName
            }
        }
    }
    return hidden
}

internal fun manulHiddenAppRecords(context: Context): List<HiddenAppRecord> {
    val hidden = manulHiddenPackages(context)
    val ledger = hiddenAppLedger(context)
    return hidden.map { packageName ->
        ledger[packageName] ?: HiddenAppRecord(
            packageName = packageName,
            label = packageLabel(context, packageName),
            source = HiddenAppSources.DISCOVERED,
            sources = setOf(HiddenAppSources.DISCOVERED),
            hiddenAtMillis = 0L,
        )
    }.sortedBy { it.label.lowercase() }
}

internal fun isManulHiddenApp(context: Context, packageName: String): Boolean =
    packageName in manulHiddenPackages(context)

/** Ledger-only check: no PackageManager scan, safe for policy classification. */
internal fun isInHiddenAppLedger(context: Context, packageName: String): Boolean =
    packageName in hiddenAppLedger(context)

/**
 * True when the extra Settings-list layer was not applied to a hidden
 * app, so it may still be visible in the phone's own Settings list.
 * Pure so the indication is unit-testable without a device.
 */
internal fun hiddenMayShowInSettings(settingsDisableApplied: Boolean): Boolean =
    !settingsDisableApplied

@Composable
internal fun HiddenInSettingsBadge(hebrew: Boolean, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Text(
            if (hebrew) "ייתכן שעדיין נראית בהגדרות הטלפון" else "May still show in phone Settings",
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
internal fun HiddenAppBadge(hebrew: Boolean, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Text(
            if (hebrew) "מוסתרת" else "Hidden",
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
internal fun DisabledAppBadge(hebrew: Boolean, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = androidx.compose.ui.graphics.Color(0xFF1B5E20),
        contentColor = androidx.compose.ui.graphics.Color.White,
    ) {
        Text(
            if (hebrew) "מושבתת" else "Disabled",
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}
