package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.VpnService
import androidx.core.content.ContextCompat
import com.manul.lock.security.PasswordManager
import org.json.JSONObject
import java.util.Locale

/**
 * Full remote settings mirroring ("whole app inside the app").
 *
 * The managed device reports every catalog setting in its state snapshot
 * (settings.mirror). The administrator screen renders the same catalog with
 * the device's reported values, stages edits into a draft, and Save sends one
 * command batch. After the initial pairing approval there is no per-change
 * approval on the managed device: commands wait in the server queue for up
 * to 48 hours and apply automatically when the device reconnects, each with
 * its own ACK / REJECTED / EXPIRED result.
 *
 * Only preference-backed settings whose preference is the source of truth
 * read by enforcement/UI are catalogued, so writing the preference (with
 * read-back verification) really changes the device. Secrets (password
 * hashes/salts, tokens, keys) are never catalogued, reported, or accepted.
 */
internal object RemoteSettingsMirror {

    enum class Kind { BOOLEAN, INT, STRING }

    data class Entry(
        val id: String,
        val sectionHe: String,
        val sectionEn: String,
        val titleHe: String,
        val titleEn: String,
        val preferenceKey: String,
        val kind: Kind = Kind.BOOLEAN,
        val defaultBoolean: Boolean = false,
        val defaultInt: Int = 0,
        val intRange: IntRange? = null,
        /** Restart the local VPN after applying (DNS/filter settings). */
        val restartVpn: Boolean = false,
    )

    private const val DNS_HE = "סינון אינטרנט ו־DNS"
    private const val DNS_EN = "Internet filtering & DNS"
    private const val LAUNCHER_HE = "לאונצ'ר וקיוסק"
    private const val LAUNCHER_EN = "Launcher & kiosk"
    private const val APPS_HE = "אפליקציות ועדכונים"
    private const val APPS_EN = "Apps & updates"
    private const val GENERAL_HE = "כללי"
    private const val GENERAL_EN = "General"

    val catalog: List<Entry> = buildList {
        // DNS / internet filtering — preference is read by ManulVpnService.
        add(Entry("dns_master", DNS_HE, DNS_EN, "סינון DNS פעיל", "DNS filtering on",
            DnsFilterPolicy.PREF_MASTER, restartVpn = true))
        add(Entry("dns_full_traffic", DNS_HE, DNS_EN, "מנוע תנועה מלא (מצב קפדני)", "Full-traffic engine (strict)",
            DnsFilterPolicy.PREF_FULL_TRAFFIC, restartVpn = true))
        add(Entry("dns_strict_netfree", DNS_HE, DNS_EN, "NetFree קפדני", "Strict NetFree",
            DnsFilterPolicy.PREF_STRICT_NETFREE, restartVpn = true))
        add(Entry("dns_safe_search", DNS_HE, DNS_EN, "חיפוש בטוח", "SafeSearch",
            "dns_filter_safe_search", restartVpn = true))
        add(Entry("dns_always_on", DNS_HE, DNS_EN, "VPN תמיד פעיל", "Always-on VPN",
            DnsFilterPolicy.PREF_ALWAYS_ON, restartVpn = true))
        add(Entry("dns_block_hotspot", DNS_HE, DNS_EN, "חסימת נקודה חמה", "Block hotspot",
            DnsFilterPolicy.PREF_BLOCK_HOTSPOT, restartVpn = true))
        add(Entry("dns_filter_hotspot", DNS_HE, DNS_EN, "סינון נקודה חמה (פרוקסי)", "Filter hotspot (proxy)",
            DnsFilterPolicy.PREF_FILTER_HOTSPOT, restartVpn = true))
        DnsFilterPolicy.categories.forEach { category ->
            add(Entry(
                "dns_category_${category.id}", DNS_HE, DNS_EN,
                "חסימת ${category.titleHe}", "Block ${category.titleEn}",
                category.preferenceKey, restartVpn = true,
            ))
        }
        // Launcher / kiosk — read by ManulHomeScreen / StageNineScreens.
        add(Entry("launcher_auto_relaunch", LAUNCHER_HE, LAUNCHER_EN, "הפעלה מחדש אוטומטית של קיוסק", "Kiosk auto-relaunch",
            "stage9_auto_relaunch_kiosk"))
        add(Entry("launcher_status_bar", LAUNCHER_HE, LAUNCHER_EN, "הסתרת שורת מצב", "Hide status bar",
            "stage9_status_bar_disabled"))
        add(Entry("launcher_button_symbols", LAUNCHER_HE, LAUNCHER_EN, "סמלי לחצנים", "Button symbols",
            "stage9_button_symbols"))
        add(Entry("launcher_israel_calendar", LAUNCHER_HE, LAUNCHER_EN, "לוח עברי / פרשה", "Hebrew calendar / parasha",
            "stage9_israel_calendar",
            defaultBoolean = Locale.getDefault().country.equals("IL", ignoreCase = true)))
        add(Entry("launcher_tv_mode", LAUNCHER_HE, LAUNCHER_EN, "מצב Android TV", "Android TV mode",
            "stage9_android_tv_mode"))
        add(Entry("launcher_tv_tiles", LAUNCHER_HE, LAUNCHER_EN, "אריחים גדולים", "Large tiles",
            "stage9_tv_tiles"))
        add(Entry("launcher_amoled", LAUNCHER_HE, LAUNCHER_EN, "רקע AMOLED שחור", "AMOLED black background",
            "stage9_minimal_amoled_black"))
        add(Entry("launcher_hide_names", LAUNCHER_HE, LAUNCHER_EN, "הסתרת שמות אפליקציות", "Hide app names",
            "stage9_minimal_hide_app_names"))
        add(Entry("launcher_show_clock", LAUNCHER_HE, LAUNCHER_EN, "הצגת שעון", "Show clock",
            "stage9_minimal_show_clock", defaultBoolean = true))
        add(Entry("launcher_show_date", LAUNCHER_HE, LAUNCHER_EN, "הצגת תאריך", "Show date",
            "stage9_minimal_show_date", defaultBoolean = true))
        add(Entry("launcher_show_battery", LAUNCHER_HE, LAUNCHER_EN, "הצגת סוללה", "Show battery",
            "stage9_minimal_show_battery", defaultBoolean = true))
        add(Entry("launcher_dim_overlay", LAUNCHER_HE, LAUNCHER_EN, "הכהיית רקע", "Dim background",
            "stage9_minimal_dim_overlay", defaultBoolean = true))
        add(Entry("launcher_multi_grid", LAUNCHER_HE, LAUNCHER_EN, "רשת בקיוסק מרובה", "Grid in multi-app kiosk",
            "stage9_multi_grid", defaultBoolean = true))
        add(Entry("launcher_multi_columns", LAUNCHER_HE, LAUNCHER_EN, "עמודות בקיוסק מרובה", "Multi-kiosk columns",
            "stage9_multi_columns", kind = Kind.INT, defaultInt = 3, intRange = 2..4))
        add(Entry("launcher_wallpaper", LAUNCHER_HE, LAUNCHER_EN, "רקע לאונצ'ר (0–7)", "Launcher wallpaper (0–7)",
            "stage9_wallpaper", kind = Kind.INT, defaultInt = 0, intRange = 0..11))
        add(Entry("launcher_website", LAUNCHER_HE, LAUNCHER_EN, "אתר קיוסק", "Kiosk website",
            "stage9_website_url", kind = Kind.STRING))
        add(Entry("launcher_global_landscape", LAUNCHER_HE, LAUNCHER_EN, "נוף גלובלי", "Global landscape",
            "stage9_global_landscape"))
        add(Entry("launcher_notch_spacer", LAUNCHER_HE, LAUNCHER_EN, "מרווח מגרעת", "Notch spacer",
            "stage9_notch_spacer"))
        add(Entry("launcher_left_edge_shade", LAUNCHER_HE, LAUNCHER_EN, "מגירה מקצה שמאל", "Left-edge shade",
            "stage9_left_edge_shade"))
        add(Entry("launcher_top_edge_shade", LAUNCHER_HE, LAUNCHER_EN, "מגירה מקצה עליון", "Top-edge shade",
            "stage9_top_edge_shade", defaultBoolean = true))
        add(Entry("launcher_triple_tap_shade", LAUNCHER_HE, LAUNCHER_EN, "מגירה בהקשה משולשת", "Triple-tap shade",
            "stage9_triple_tap_shade"))
        // Floating-menu icons that cannot cut connectivity or kill the
        // device session. Deliberately NOT mirrored: wifi, cellular,
        // hotspot, airplane, battery_saver, close_app and power icons —
        // enabling them remotely would hand the local user a one-tap way
        // to disconnect the device and break remote control itself.
        listOf(
            Triple("bluetooth", "אייקון Bluetooth בתפריט צף", "Floating Bluetooth icon"),
            Triple("rotation", "אייקון סיבוב מסך בתפריט צף", "Floating auto-rotate icon"),
            Triple("screenshot", "אייקון צילום מסך בתפריט צף", "Floating screenshot icon"),
            Triple("location", "אייקון מיקום בתפריט צף", "Floating location icon"),
            Triple("dnd", "אייקון נא לא להפריע בתפריט צף", "Floating Do Not Disturb icon"),
            Triple("flashlight", "אייקון פנס בתפריט צף", "Floating flashlight icon"),
            Triple("brightness", "אייקון בהירות בתפריט צף", "Floating brightness icon"),
            Triple("volume", "אייקון עוצמת שמע בתפריט צף", "Floating volume icon"),
            Triple("media", "אייקון מדיה בתפריט צף", "Floating media icon"),
        ).forEach { (key, titleHe, titleEn) ->
            add(Entry("launcher_floating_$key", LAUNCHER_HE, LAUNCHER_EN, titleHe, titleEn,
                "stage9_qs_tile_$key"))
        }
        // Apps & updates.
        add(Entry("apps_block_stop", APPS_HE, APPS_EN, "חסימת כיבוי/עצירת מנעול דרך ההגדרות", "Block stopping Manul from Settings",
            AppStopBlock.PREF))
        add(Entry("app_lock_enabled", APPS_HE, APPS_EN, "נעילת אפליקציות פעילה", "App lock on",
            AppLockStore.KEY_ENABLED))
        add(Entry("apps_auto_disable_new", APPS_HE, APPS_EN, "השבתת אפליקציות חדשות אוטומטית", "Auto-disable new apps",
            "auto_disable_new_apps"))
        add(Entry("apps_update_notifications", APPS_HE, APPS_EN, "התראות עדכוני אפליקציות", "App update notifications",
            "app_update_notifications"))
        // No "updates_disabled": pausing Manul updates remotely can
        // strand the managed device on an old build and break remote
        // control itself. It stays a local-only setting (still reported
        // read-only in the application snapshot).
        // General.
        add(Entry("general_protection_password", GENERAL_HE, GENERAL_EN, "סיסמה לרשימת ההגנות", "Password for protections list",
            "protection_list_requires_password"))
        add(Entry("general_boot_message", GENERAL_HE, GENERAL_EN, "הודעה לאחר אתחול", "Boot message",
            "boot_message"))
        add(Entry("general_auto_close_ui", GENERAL_HE, GENERAL_EN, "סגירת ממשק אוטומטית", "Auto-close UI",
            "auto_close_ui"))
        add(Entry("general_favorite_watchdog", GENERAL_HE, GENERAL_EN, "סימון שומר נגישות כמועדף", "Mark accessibility watchdog as favorite",
            "favorite_watchdog"))
        add(Entry("general_accessibility_watchdog", GENERAL_HE, GENERAL_EN, "שומר נגישות (השעיית אפליקציות)", "Accessibility watchdog (suspend apps)",
            AccessibilityWatchdogService.ENABLED))
    }

    private val byId: Map<String, Entry> = catalog.associateBy { it.id }

    /** Keys that must never be reported or remotely written. */
    private val secretKeyFragments = listOf(
        "hash", "salt", "token", "password", "secret", "pat", "publishable_key",
    )

    init {
        // "protection_list_requires_password" is only a boolean flag saying a
        // password is required; it holds no password material. Without this
        // exact exception the "password" fragment check below throws on first
        // access and breaks every mirror snapshot / sync.
        check(catalog.none { entry ->
            entry.preferenceKey != "protection_list_requires_password" &&
                secretKeyFragments.any { entry.preferenceKey.contains(it) }
        }) { "Remote mirror catalog must not contain secret preferences." }
        check(byId.size == catalog.size) { "Remote mirror catalog IDs must be unique." }
    }

    // Stored values can have the wrong type (older builds, restores,
    // int-as-string from JSON). A ClassCastException here would break
    // the whole snapshot/apply, so every read coerces or defaults.
    private fun readBoolean(preferences: SharedPreferences, entry: Entry): Boolean =
        when (val raw = preferences.all[entry.preferenceKey]) {
            is Boolean -> raw
            is String -> raw.toBooleanStrictOrNull() ?: entry.defaultBoolean
            is Number -> raw.toInt() != 0
            else -> entry.defaultBoolean
        }

    private fun readInt(preferences: SharedPreferences, entry: Entry): Int =
        when (val raw = preferences.all[entry.preferenceKey]) {
            is Number -> raw.toInt()
            is String -> raw.trim().toIntOrNull() ?: entry.defaultInt
            else -> entry.defaultInt
        }

    private fun readString(preferences: SharedPreferences, entry: Entry): String =
        when (val raw = preferences.all[entry.preferenceKey]) {
            is String -> raw
            null -> ""
            else -> raw.toString()
        }

    /**
     * Whether the selected device can perform the requested mirror operation.
     * This is based only on capabilities reported by that device, never the
     * administrator phone. Turning an already-enabled feature OFF remains
     * available as a recovery path even when its enabling prerequisites are gone.
     */
    fun capability(
        entry: Entry,
        deviceState: JSONObject,
        desiredValue: Any?,
        hebrew: Boolean,
    ): RemoteSettingsMirrorSession.Capability {
        val capabilities = deviceState.optJSONObject("capabilities")
            ?: return RemoteSettingsMirrorSession.Capability(
                supported = false,
                reason = if (hebrew) "ממתין לדיווח יכולות מהמכשיר." else "Waiting for the device capability report.",
            )
        val mirror = deviceState.optJSONObject("settings")?.optJSONObject("mirror")
        val currentlyEnabled = entry.kind == Kind.BOOLEAN &&
            mirror?.optBoolean(entry.id, entry.defaultBoolean) == true
        val enabling = when (entry.kind) {
            Kind.BOOLEAN -> (desiredValue as? Boolean) ?: !currentlyEnabled
            else -> false
        }
        if (!enabling) return RemoteSettingsMirrorSession.Capability(supported = true)
        if (RemoteManagementSafety.mirrorEnableBlocked(entry.id, true)) {
            return RemoteSettingsMirrorSession.Capability(
                supported = false,
                reason = if (hebrew) {
                    "אי אפשר להפעיל את הגדרת הרשת הזאת מרחוק, כי היא עלולה לנתק את הניהול מרחוק. כיבוי שלה מרחוק נשאר אפשרי."
                } else {
                    "This network setting cannot be enabled remotely because it can disconnect remote management. Turning it off remotely remains available."
                },
            )
        }

        val missing = when (entry.id) {
            "dns_master", "dns_strict_netfree" ->
                if (!capabilities.optBoolean("vpn_consent")) "vpn" else null
            "dns_always_on" ->
                when {
                    !capabilities.optBoolean("device_owner") -> "owner"
                    !capabilities.optBoolean("vpn_consent") -> "vpn"
                    else -> null
                }
            "dns_block_hotspot" ->
                when {
                    !capabilities.optBoolean("device_owner") -> "owner"
                    !capabilities.optBoolean("vpn_consent") -> "vpn"
                    else -> null
                }
            "launcher_status_bar", "apps_auto_disable_new" ->
                if (!capabilities.optBoolean("device_owner")) "owner" else null
            "general_accessibility_watchdog" ->
                when {
                    !capabilities.optBoolean("device_owner") -> "owner"
                    !capabilities.optBoolean("watchdog_targets_configured") -> "watchdog_targets"
                    else -> null
                }
            "app_lock_enabled" ->
                if (!capabilities.optBoolean("app_lock_password_available")) "app_lock_password" else null
            "general_protection_password" ->
                if (!capabilities.optBoolean("master_password_set")) "master_password" else null
            else -> null
        }
        val reason = when (missing) {
            "owner" -> if (hebrew) "נדרשת הרשאת בעל מכשיר במכשיר הנשלט." else "Device Owner is required on the managed device."
            "vpn" -> if (hebrew) "יש לאשר תחילה את חיבור ה־VPN במכשיר הנשלט." else "VPN permission must first be approved on the managed device."
            "watchdog_targets" -> if (hebrew) "יש לבחור אפליקציות יעד לשירות ההגנה במכשיר עצמו." else "Select watchdog target apps on the managed device first."
            "app_lock_password" -> if (hebrew) "יש להגדיר סיסמת נעילת אפליקציות או סיסמת מנהל במכשיר." else "Set an app-lock or master password on the managed device first."
            "master_password" -> if (hebrew) "יש להגדיר סיסמת מנהל במכשיר הנשלט." else "Set a master password on the managed device first."
            else -> null
        }
        return RemoteSettingsMirrorSession.Capability(
            supported = missing == null,
            reason = reason,
        )
    }

    /** Device-side snapshot: every catalog value as currently stored. */
    fun snapshot(preferences: SharedPreferences): JSONObject {
        val result = JSONObject()
        catalog.forEach { entry ->
            when (entry.kind) {
                Kind.BOOLEAN -> result.put(entry.id, readBoolean(preferences, entry))
                Kind.INT -> result.put(entry.id, readInt(preferences, entry))
                Kind.STRING -> result.put(entry.id, readString(preferences, entry))
            }
        }
        // Existence only, never the secret: lets the manager see whether
        // an app-lock password is set before deleting it remotely.
        result.put(
            "app_lock_password_set",
            PasswordManager(EncryptedPasswordStore(preferences)).hasAppLockPassword,
        )
        return result
    }

    /**
     * Device-side apply of one mirrored setting. Validates against the
     * catalog, applies the REAL enforcement where a preference alone is
     * not the enforcement (always-on VPN, hotspot restriction/proxy,
     * status bar, watchdog service), writes, and verifies by reading
     * back — a command is ACKed only when the device really holds the
     * requested state. Any failure rolls the preference (and, where
     * possible, the enforcement) back to the previous value.
     */
    fun apply(context: Context, preferences: SharedPreferences, settingId: String, value: Any?) {
        val entry = requireNotNull(byId[settingId]) { "Unsupported mirrored setting: $settingId" }
        val requestedBoolean = when (value) {
            is Boolean -> value
            is String -> value.toBooleanStrictOrNull()
            is Number -> value.toInt() != 0
            else -> null
        }
        check(!RemoteManagementSafety.mirrorEnableBlocked(settingId, requestedBoolean)) {
            "This network setting cannot be enabled remotely because it can disconnect remote management."
        }
        when (entry.id) {
            "app_lock_enabled" -> {
                val enabled = coerceBoolean(entry, value)
                if (enabled) {
                    val passwordManager = PasswordManager(EncryptedPasswordStore(preferences))
                    check(passwordManager.hasAppLockPassword || passwordManager.hasMasterPassword) {
                        "Set an app-lock or master password on the device before enabling app lock."
                    }
                }
                AppLockStore.setEnabled(preferences, enabled)
                check(AppLockStore.isEnabled(preferences) == enabled) {
                    "Mirrored setting $settingId did not stick on the device."
                }
                return
            }
            "apps_block_stop" -> {
                val enabled = coerceBoolean(entry, value)
                AppStopBlock.setEnabled(context, preferences, enabled)
                check(readBoolean(preferences, entry) == enabled) {
                    "Mirrored setting $settingId did not stick on the device."
                }
                return
            }
            "dns_always_on" -> {
                applyAlwaysOnVpn(context, preferences, entry, coerceBoolean(entry, value))
                return
            }
            "dns_block_hotspot" -> {
                applyBlockHotspot(context, preferences, entry, coerceBoolean(entry, value))
                return
            }
            "dns_filter_hotspot" -> {
                val enabled = coerceBoolean(entry, value)
                val previous = readBoolean(preferences, entry)
                writeBoolean(preferences, entry, enabled)
                try {
                    // Preference alone does not run the proxy: start/stop
                    // the real foreground service, surfacing failures.
                    val intent = Intent(context, HotspotFilterProxyService::class.java)
                    if (enabled) {
                        ContextCompat.startForegroundService(context, intent)
                    } else {
                        context.stopService(intent)
                    }
                } catch (error: Exception) {
                    writeBoolean(preferences, entry, previous)
                    throw error
                }
                restartVpnIfRunning(context, preferences, entry, enabled)
                return
            }
            "launcher_status_bar" -> {
                val enabled = coerceBoolean(entry, value)
                val dpm = devicePolicyManager(context)
                check(dpm.isDeviceOwnerApp(context.packageName)) {
                    "Changing the status bar requires Device Owner."
                }
                // Launcher-only switch: applies only inside a
                // launcher mode; regular use follows the regular guard.
                writeBoolean(preferences, entry, enabled)
                LauncherSettingsProfile.applyStatusBar(
                    context, preferences, ManulHomeLauncher.isActive(preferences),
                )
                return
            }
            "general_protection_password" -> {
                val enabled = coerceBoolean(entry, value)
                if (enabled) {
                    check(
                        PasswordManager(EncryptedPasswordStore(preferences)).hasMasterPassword,
                    ) { "Set a master password on the device before requiring it for the protections list." }
                }
                writeBoolean(preferences, entry, enabled)
                return
            }
            "apps_auto_disable_new" -> {
                val enabled = coerceBoolean(entry, value)
                if (enabled) {
                    check(devicePolicyManager(context).isDeviceOwnerApp(context.packageName)) {
                        "Auto-disable of new apps requires Device Owner."
                    }
                }
                writeBoolean(preferences, entry, enabled)
                return
            }
            "general_accessibility_watchdog" -> {
                applyWatchdog(context, preferences, entry, coerceBoolean(entry, value))
                return
            }
            "dns_master", "dns_strict_netfree" -> {
                val enabled = coerceBoolean(entry, value)
                if (enabled) requireVpnConsent(context, entry)
                writeBoolean(preferences, entry, enabled)
                restartVpnIfRunning(context, preferences, entry, enabled)
                return
            }
        }
        when (entry.kind) {
            Kind.BOOLEAN -> writeBoolean(preferences, entry, coerceBoolean(entry, value))
            Kind.INT -> {
                val number = coerceInt(entry, value)
                val editor = preferences.edit().putInt(entry.preferenceKey, number)
                if (entry.id == "launcher_wallpaper") {
                    // A custom wallpaper URI overrides the built-in
                    // choice; choosing a built-in remotely must clear it
                    // in the same commit, exactly like the local picker.
                    editor.remove("stage9_custom_wallpaper_uri")
                }
                check(editor.commit()) { "Could not save mirrored setting ${entry.id}." }
                check(readInt(preferences, entry) == number) {
                    "Mirrored setting ${entry.id} did not stick on the device."
                }
            }
            Kind.STRING -> {
                val text = (value as? String)?.trim()
                    ?: error("Mirrored setting ${entry.id} expects a text value.")
                require(text.length <= 500) { "Mirrored setting ${entry.id} value is too long." }
                if (entry.id == "launcher_website" && text.isNotEmpty()) {
                    require(validLockedUrl(text)) {
                        "Mirrored kiosk website is not a valid locked URL."
                    }
                }
                check(preferences.edit().putString(entry.preferenceKey, text).commit()) {
                    "Could not save mirrored setting ${entry.id}."
                }
                check(readString(preferences, entry) == text) {
                    "Mirrored setting ${entry.id} did not stick on the device."
                }
            }
        }
        if (entry.restartVpn) restartVpnIfRunning(context, preferences, entry, value)
    }

    private fun devicePolicyManager(context: Context): DevicePolicyManager =
        context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager

    private fun requireVpnConsent(context: Context, entry: Entry) {
        check(VpnService.prepare(context) == null) {
            "VPN permission must be approved locally on the device before enabling ${entry.id} remotely."
        }
    }

    private fun coerceBoolean(entry: Entry, value: Any?): Boolean = when (value) {
        is Boolean -> value
        // JSON transports sometimes deliver booleans as strings; accept
        // only the exact literals, never a truthy guess.
        is String -> value.trim().toBooleanStrictOrNull()
            ?: error("Mirrored setting ${entry.id} expects a boolean value.")
        else -> error("Mirrored setting ${entry.id} expects a boolean value.")
    }

    private fun coerceInt(entry: Entry, value: Any?): Int {
        val number = when (value) {
            is Int -> value
            is Long -> {
                require(value in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) {
                    "Mirrored setting ${entry.id} value is out of range."
                }
                value.toInt()
            }
            is Double -> {
                // 3.0 from JSON is an int; 3.5 is not — never truncate.
                require(value.isFinite() && value % 1.0 == 0.0 &&
                    value >= Int.MIN_VALUE.toDouble() && value <= Int.MAX_VALUE.toDouble()) {
                    "Mirrored setting ${entry.id} expects a whole number."
                }
                value.toInt()
            }
            is Number -> value.toInt()
            is String -> value.trim().toIntOrNull()
                ?: error("Mirrored setting ${entry.id} expects a numeric value.")
            else -> error("Mirrored setting ${entry.id} expects a numeric value.")
        }
        val range = entry.intRange
        require(range == null || number in range) {
            "Mirrored setting ${entry.id} value $number is outside ${range?.first}–${range?.last}."
        }
        return number
    }

    private fun writeBoolean(preferences: SharedPreferences, entry: Entry, enabled: Boolean) {
        check(preferences.edit().putBoolean(entry.preferenceKey, enabled).commit()) {
            "Could not save mirrored setting ${entry.id}."
        }
        check(readBoolean(preferences, entry) == enabled) {
            "Mirrored setting ${entry.id} did not stick on the device."
        }
    }

    /**
     * Always-on is a Device Owner policy, not a preference: set/restore
     * the real always-on package (remembering the original exactly like
     * the local toggle), verify it, and only then ACK.
     */
    private fun applyAlwaysOnVpn(
        context: Context,
        preferences: SharedPreferences,
        entry: Entry,
        enabled: Boolean,
    ) {
        val dpm = devicePolicyManager(context)
        check(dpm.isDeviceOwnerApp(context.packageName)) {
            "Always-on VPN requires Device Owner."
        }
        if (enabled) requireVpnConsent(context, entry)
        val admin = manulAdminComponent(context)
        val previousPackage = dpm.getAlwaysOnVpnPackage(admin)
        val previousPref = readBoolean(preferences, entry)
        val previousLockdown = runCatching {
            dpm.isAlwaysOnVpnLockdownEnabled(admin)
        }.getOrDefault(false)
        if (enabled && !preferences.contains("always_on_vpn_restore_package")) {
            check(
                preferences.edit()
                    .putString("always_on_vpn_restore_package", previousPackage ?: "")
                    .putBoolean("always_on_vpn_restore_lockdown", previousLockdown)
                    .commit(),
            ) { "Could not save the original always-on VPN package." }
        }
        val restorePackage = preferences.getString("always_on_vpn_restore_package", "")
            ?.takeIf { it.isNotBlank() }
        val restoreLockdown = restorePackage != null &&
            preferences.getBoolean("always_on_vpn_restore_lockdown", false)
        try {
            dpm.setAlwaysOnVpnPackage(
                admin,
                if (enabled) context.packageName else restorePackage,
                // Lockdown only in Strict (all traffic in tunnel);
                // disabling restores the snapshot exactly.
                if (enabled) {
                    ManulVpnLockSupport.desiredAlwaysOnLockdown(
                        alwaysOn = true,
                        strictNetFree = preferences.getBoolean(
                            DnsFilterPolicy.PREF_STRICT_NETFREE, false,
                        ),
                    )
                } else {
                    restoreLockdown
                },
            )
            val actual = dpm.getAlwaysOnVpnPackage(admin)
            check(actual == if (enabled) context.packageName else restorePackage) {
                "Android did not apply the always-on VPN policy."
            }
            val editor = preferences.edit().putBoolean(entry.preferenceKey, enabled)
            if (!enabled) {
                editor.remove("always_on_vpn_restore_package")
                    .remove("always_on_vpn_restore_lockdown")
            }
            check(editor.commit()) { "Could not save mirrored setting ${entry.id}." }
        } catch (error: Exception) {
            runCatching {
                dpm.setAlwaysOnVpnPackage(admin, previousPackage, previousLockdown)
            }
            runCatching {
                preferences.edit().putBoolean(entry.preferenceKey, previousPref).commit()
            }
            throw error
        }
        restartVpnIfRunning(context, preferences, entry, enabled)
    }

    /**
     * Hotspot blocking is a user restriction driven by NetFree state,
     * not a preference: apply the real restriction and roll back on
     * failure instead of ACKing a switch that enforces nothing.
     */
    private fun applyBlockHotspot(
        context: Context,
        preferences: SharedPreferences,
        entry: Entry,
        enabled: Boolean,
    ) {
        check(devicePolicyManager(context).isDeviceOwnerApp(context.packageName)) {
            "Blocking hotspot settings requires Device Owner."
        }
        if (enabled) requireVpnConsent(context, entry)
        val previous = readBoolean(preferences, entry)
        // Blocking status probe; never let a main-thread/network
        // failure escape as a half-applied command — unknown = not
        // NetFree, which is the restrictive direction for the guard.
        val netFree = runCatching {
            NetFreeCertificateManager.checkNetworkStatus().connected == true
        }.getOrDefault(false)
        try {
            SettingPolicyEnforcementManager.setHotspotRestriction(
                context, enabled = enabled, netFree = netFree,
            )
            writeBoolean(preferences, entry, enabled)
        } catch (error: Exception) {
            runCatching {
                SettingPolicyEnforcementManager.setHotspotRestriction(
                    context, enabled = previous, netFree = netFree,
                )
            }
            runCatching { writeBoolean(preferences, entry, previous) }
            throw error
        }
        restartVpnIfRunning(context, preferences, entry, enabled)
    }

    private fun applyWatchdog(
        context: Context,
        preferences: SharedPreferences,
        entry: Entry,
        enabled: Boolean,
    ) {
        if (enabled) {
            check(devicePolicyManager(context).isDeviceOwnerApp(context.packageName)) {
                "The accessibility watchdog requires Device Owner."
            }
            check(
                preferences.getStringSet(AccessibilityWatchdogService.TARGETS, emptySet())
                    .orEmpty().isNotEmpty(),
            ) { "Select watchdog target apps on the device before enabling it remotely." }
        }
        val previous = readBoolean(preferences, entry)
        writeBoolean(preferences, entry, enabled)
        try {
            if (enabled) {
                ContextCompat.startForegroundService(
                    context, Intent(context, AccessibilityWatchdogService::class.java),
                )
            } else {
                context.stopService(Intent(context, AccessibilityWatchdogService::class.java))
                PolicyEnforcementManager.setSourcePackages(
                    context, RestrictionSource.ACCESSIBILITY_WATCHDOG, emptySet(),
                )
            }
        } catch (error: Exception) {
            runCatching { writeBoolean(preferences, entry, previous) }
            throw error
        }
    }

    /**
     * DNS/filter preferences are also watched live by ManulVpnService, but a
     * master/full-traffic change needs the tunnel rebuilt. Restart only when
     * some guard still needs filtering; turning the master switch off must
     * not stop the tunnel while Strict / Always-on / hotspot guard remain
     * on (the local toggle keeps filtering in exactly that case).
     */
    private fun restartVpnIfRunning(
        context: Context,
        preferences: SharedPreferences,
        entry: Entry,
        value: Any?,
    ) {
        val filteringNeeded = preferences.getBoolean(DnsFilterPolicy.PREF_MASTER, false) ||
            preferences.getBoolean(DnsFilterPolicy.PREF_STRICT_NETFREE, false) ||
            preferences.getBoolean(DnsFilterPolicy.PREF_ALWAYS_ON, false) ||
            preferences.getBoolean(DnsFilterPolicy.PREF_BLOCK_HOTSPOT, false)
        runCatching {
            when {
                filteringNeeded -> {
                    if (VpnService.prepare(context) == null) {
                        context.startService(
                            Intent(context, ManulVpnService::class.java)
                                .setAction(ManulVpnService.ACTION_RECONFIGURE),
                        )
                    }
                }
                // Stop only when a guard switch itself turned off and no
                // guard remains; a category toggle must never kill a
                // tunnel the user started by other means.
                entry.id in setOf(
                    "dns_master", "dns_strict_netfree", "dns_always_on", "dns_block_hotspot",
                ) && value == false -> {
                    context.startService(
                        Intent(context, ManulVpnService::class.java)
                            .setAction(ManulVpnService.ACTION_STOP),
                    )
                }
                else -> Unit
            }
        }
    }
}
