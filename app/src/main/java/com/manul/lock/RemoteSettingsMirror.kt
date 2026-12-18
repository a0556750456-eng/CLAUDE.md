package com.manul.lock

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import org.json.JSONObject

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
            "stage9_israel_calendar", defaultBoolean = true))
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
            "stage9_minimal_show_battery"))
        add(Entry("launcher_dim_overlay", LAUNCHER_HE, LAUNCHER_EN, "הכהיית רקע", "Dim background",
            "stage9_minimal_dim_overlay", defaultBoolean = true))
        add(Entry("launcher_multi_grid", LAUNCHER_HE, LAUNCHER_EN, "רשת בקיוסק מרובה", "Grid in multi-app kiosk",
            "stage9_multi_grid", defaultBoolean = true))
        add(Entry("launcher_multi_columns", LAUNCHER_HE, LAUNCHER_EN, "עמודות בקיוסק מרובה", "Multi-kiosk columns",
            "stage9_multi_columns", kind = Kind.INT, defaultInt = 3, intRange = 2..4))
        add(Entry("launcher_wallpaper", LAUNCHER_HE, LAUNCHER_EN, "רקע לאונצ'ר (0–7)", "Launcher wallpaper (0–7)",
            "stage9_wallpaper", kind = Kind.INT, defaultInt = 0, intRange = 0..7))
        add(Entry("launcher_website", LAUNCHER_HE, LAUNCHER_EN, "אתר קיוסק", "Kiosk website",
            "stage9_website_url", kind = Kind.STRING))
        // Apps & updates.
        add(Entry("apps_block_stop", APPS_HE, APPS_EN, "חסימת כיבוי/עצירת מנעול דרך ההגדרות", "Block stopping Manul from Settings",
            AppStopBlock.PREF))
        add(Entry("apps_auto_disable_new", APPS_HE, APPS_EN, "השבתת אפליקציות חדשות אוטומטית", "Auto-disable new apps",
            "auto_disable_new_apps"))
        add(Entry("apps_update_notifications", APPS_HE, APPS_EN, "התראות עדכוני אפליקציות", "App update notifications",
            "app_update_notifications"))
        add(Entry("updates_disabled", APPS_HE, APPS_EN, "השהיית עדכוני מנעול", "Pause Manul updates",
            "updates_disabled"))
        // General.
        add(Entry("general_protection_password", GENERAL_HE, GENERAL_EN, "סיסמה לרשימת ההגנות", "Password for protections list",
            "protection_list_requires_password"))
        add(Entry("general_boot_message", GENERAL_HE, GENERAL_EN, "הודעה לאחר אתחול", "Boot message",
            "boot_message"))
        add(Entry("general_auto_close_ui", GENERAL_HE, GENERAL_EN, "סגירת ממשק אוטומטית", "Auto-close UI",
            "auto_close_ui"))
        add(Entry("general_favorite_watchdog", GENERAL_HE, GENERAL_EN, "שומר מועדפים", "Favorites watchdog",
            "favorite_watchdog"))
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

    /** Device-side snapshot: every catalog value as currently stored. */
    fun snapshot(preferences: SharedPreferences): JSONObject {
        val result = JSONObject()
        catalog.forEach { entry ->
            when (entry.kind) {
                Kind.BOOLEAN -> result.put(entry.id, preferences.getBoolean(entry.preferenceKey, entry.defaultBoolean))
                Kind.INT -> result.put(entry.id, preferences.getInt(entry.preferenceKey, entry.defaultInt))
                Kind.STRING -> result.put(entry.id, preferences.getString(entry.preferenceKey, "").orEmpty())
            }
        }
        return result
    }

    /**
     * Device-side apply of one mirrored setting. Validates against the
     * catalog, writes, and verifies by reading back — a command is ACKed
     * only when the device really holds the requested value.
     */
    fun apply(context: Context, preferences: SharedPreferences, settingId: String, value: Any?) {
        val entry = requireNotNull(byId[settingId]) { "Unsupported mirrored setting: $settingId" }
        if (entry.id == "apps_block_stop") {
            // Preference alone is not enforcement: apply the real block
            // (Device Owner restriction and/or Accessibility App Info rules)
            // and fail the command instead of ACKing a false state.
            val enabled = value as? Boolean
                ?: error("Mirrored setting $settingId expects a boolean value.")
            AppStopBlock.setEnabled(context, preferences, enabled)
            check(preferences.getBoolean(entry.preferenceKey, entry.defaultBoolean) == enabled) {
                "Mirrored setting $settingId did not stick on the device."
            }
            return
        }
        val editor = preferences.edit()
        when (entry.kind) {
            Kind.BOOLEAN -> {
                val enabled = value as? Boolean
                    ?: error("Mirrored setting $settingId expects a boolean value.")
                editor.putBoolean(entry.preferenceKey, enabled)
                check(editor.commit()) { "Could not save mirrored setting $settingId." }
                check(preferences.getBoolean(entry.preferenceKey, entry.defaultBoolean) == enabled) {
                    "Mirrored setting $settingId did not stick on the device."
                }
            }
            Kind.INT -> {
                val number = (value as? Number)?.toInt()
                    ?: error("Mirrored setting $settingId expects a numeric value.")
                val range = entry.intRange
                require(range == null || number in range) {
                    "Mirrored setting $settingId value $number is outside ${range?.first}–${range?.last}."
                }
                editor.putInt(entry.preferenceKey, number)
                check(editor.commit()) { "Could not save mirrored setting $settingId." }
                check(preferences.getInt(entry.preferenceKey, entry.defaultInt) == number) {
                    "Mirrored setting $settingId did not stick on the device."
                }
            }
            Kind.STRING -> {
                val text = (value as? String)?.trim()
                    ?: error("Mirrored setting $settingId expects a text value.")
                require(text.length <= 500) { "Mirrored setting $settingId value is too long." }
                editor.putString(entry.preferenceKey, text)
                check(editor.commit()) { "Could not save mirrored setting $settingId." }
                check(preferences.getString(entry.preferenceKey, "").orEmpty() == text) {
                    "Mirrored setting $settingId did not stick on the device."
                }
            }
        }
        if (entry.restartVpn) restartVpnIfRunning(context, preferences, entry, value)
    }

    /**
     * DNS/filter preferences are also watched live by ManulVpnService, but a
     * master/full-traffic change needs the tunnel rebuilt. Restart only when
     * filtering is on; never start a VPN the user did not enable locally
     * (Android requires local consent for the first VPN start).
     */
    private fun restartVpnIfRunning(
        context: Context,
        preferences: SharedPreferences,
        entry: Entry,
        value: Any?,
    ) {
        val masterOn = preferences.getBoolean(DnsFilterPolicy.PREF_MASTER, false)
        runCatching {
            when {
                // Turning the master switch off remotely stops the tunnel.
                entry.id == "dns_master" && value == false ->
                    context.startService(
                        Intent(context, ManulVpnService::class.java)
                            .setAction(ManulVpnService.ACTION_STOP),
                    )
                masterOn ->
                    context.startService(
                        Intent(context, ManulVpnService::class.java)
                            .setAction(ManulVpnService.ACTION_RECONFIGURE),
                    )
                else -> Unit
            }
        }
    }
}
