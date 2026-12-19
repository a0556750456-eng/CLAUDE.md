package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.os.Build

/**
 * System Private DNS (DNS-over-TLS) set as Device Owner.
 *
 * Enabling snapshots the previous mode/host exactly once; turning off
 * restores that snapshot. Android exposes no "off" setter to a Device
 * Owner, so an original OFF state is restored as opportunistic (the
 * system default) and reported as such by callers via [restoreExact].
 */
internal object PrivateDnsManager {
    const val PREF_ENABLED = "private_dns_enabled"
    const val PREF_HOST = "private_dns_host"
    private const val PREF_RESTORE_MODE = "private_dns_restore_mode"
    private const val PREF_RESTORE_HOST = "private_dns_restore_host"

    val presets = listOf(
        "one.one.one.one",
        "dns.google",
        "dns.quad9.net",
        "family.cloudflare-dns.com",
    )

    fun isOwner(context: Context): Boolean {
        val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return false
        return dpm.isDeviceOwnerApp(context.packageName)
    }

    fun normalizeHost(raw: String): String? {
        val host = raw.trim().lowercase()
            .removePrefix("https://").removePrefix("http://")
            .substringBefore('/').substringBefore(':').trimEnd('.')
        if (host.isEmpty() || host.length > 253 || !host.contains('.')) return null
        if (host.any { it.isWhitespace() }) return null
        val labels = host.split('.')
        if (labels.any { it.isEmpty() || it.length > 63 || it.startsWith('-') || it.endsWith('-') }) {
            return null
        }
        if (!host.all { it.isLetterOrDigit() || it == '-' || it == '.' }) return null
        // A bare IP is not a Private DNS hostname; Android needs a name
        // it can validate the TLS certificate against.
        if (labels.all { label -> label.all { it.isDigit() } }) return null
        return host
    }

    /** Current system mode/host, or null when unavailable (API < 29). */
    fun current(context: Context, admin: ComponentName): Pair<Int, String?>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return null
        return runCatching {
            dpm.getGlobalPrivateDnsMode(admin) to dpm.getGlobalPrivateDnsHost(admin)
        }.getOrNull()
    }

    /**
     * Applies [rawHost] as the system Private DNS. Returns null on
     * success, or a Hebrew/English error message. Nothing is changed
     * unless the snapshot was saved first.
     */
    fun enable(
        context: Context,
        admin: ComponentName,
        preferences: SharedPreferences,
        rawHost: String,
        hebrew: Boolean,
    ): String? {
        val host = normalizeHost(rawHost) ?: return if (hebrew) {
            "כתובת DNS פרטי לא תקינה. הזן שם מארח, למשל one.one.one.one."
        } else {
            "Invalid Private DNS host. Enter a hostname, e.g. one.one.one.one."
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return if (hebrew) "DNS פרטי זמין מ-Android 10." else "Private DNS requires Android 10."
        }
        val dpm = context.getSystemService(DevicePolicyManager::class.java)
            ?: return if (hebrew) "שירות מדיניות המכשיר אינו זמין." else "Device policy service unavailable."
        if (!dpm.isDeviceOwnerApp(context.packageName)) {
            return if (hebrew) {
                "נדרשת הרשאת מנהל מערכת (Device Owner) כדי לקבוע DNS פרטי."
            } else {
                "Device Owner (system manager) permission is required to set Private DNS."
            }
        }
        if (!preferences.contains(PREF_RESTORE_MODE)) {
            val (mode, previousHost) = current(context, admin)
                ?: return if (hebrew) "לא ניתן לקרוא את מצב ה-DNS הפרטי הנוכחי."
                else "Could not read the current Private DNS state."
            val saved = preferences.edit()
                .putInt(PREF_RESTORE_MODE, mode)
                .putString(PREF_RESTORE_HOST, previousHost ?: "")
                .commit()
            if (!saved) {
                return if (hebrew) "שמירת המצב הקודם נכשלה; לא בוצע שינוי."
                else "Could not snapshot the previous state; nothing was changed."
            }
        }
        val result = runCatching {
            dpm.setGlobalPrivateDnsModeSpecifiedHost(admin, host)
        }.getOrElse { error ->
            return error.localizedMessage
                ?: if (hebrew) "קביעת DNS פרטי נכשלה." else "Could not set Private DNS."
        }
        when (result) {
            DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR -> Unit
            DevicePolicyManager.PRIVATE_DNS_SET_ERROR_HOST_NOT_SERVING -> {
                return if (hebrew) {
                    "המארח $host אינו מגיש DNS פרטי (DoT) כרגע; לא בוצע שינוי."
                } else {
                    "Host $host is not serving Private DNS (DoT) right now; nothing was changed."
                }
            }
            else -> return if (hebrew) "Android דחה את קביעת ה-DNS הפרטי."
            else "Android rejected setting Private DNS."
        }
        val verified = current(context, admin)
        if (verified == null ||
            verified.first != DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME ||
            verified.second != host
        ) {
            return if (hebrew) "Android לא החיל את ה-DNS הפרטי." else "Android did not apply Private DNS."
        }
        val saved = preferences.edit()
            .putBoolean(PREF_ENABLED, true)
            .putString(PREF_HOST, host)
            .commit()
        if (!saved) {
            restore(context, admin, preferences)
            return if (hebrew) "שמירת ההגדרה נכשלה; המצב הקודם שוחזר."
            else "Could not save the setting; the previous state was restored."
        }
        return null
    }

    /**
     * Restores the snapshotted mode/host and clears the switch.
     * Returns true when the previous state was restored exactly;
     * false when Android could not restore it exactly (original OFF
     * becomes opportunistic, or ownership is gone). Turning off is
     * always allowed.
     */
    fun restore(
        context: Context,
        admin: ComponentName,
        preferences: SharedPreferences,
    ): Boolean {
        var exact = true
        val dpm = context.getSystemService(DevicePolicyManager::class.java)
        if (dpm != null && dpm.isDeviceOwnerApp(context.packageName) &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        ) {
            val mode = preferences.getInt(
                PREF_RESTORE_MODE,
                DevicePolicyManager.PRIVATE_DNS_MODE_OPPORTUNISTIC,
            )
            val host = preferences.getString(PREF_RESTORE_HOST, "")?.takeIf { it.isNotBlank() }
            exact = runCatching {
                when {
                    mode == DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME && host != null ->
                        dpm.setGlobalPrivateDnsModeSpecifiedHost(admin, host) ==
                            DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR
                    mode == DevicePolicyManager.PRIVATE_DNS_MODE_OFF -> {
                        // No Device Owner API sets OFF; opportunistic is
                        // the closest system default.
                        dpm.setGlobalPrivateDnsModeOpportunistic(admin)
                        false
                    }
                    else -> {
                        dpm.setGlobalPrivateDnsModeOpportunistic(admin)
                        true
                    }
                }
            }.getOrDefault(false)
            if (exact) {
                val now = current(context, admin)
                exact = now != null && now.first == mode &&
                    (mode != DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME ||
                        now.second == host)
            }
        } else if (preferences.getBoolean(PREF_ENABLED, false)) {
            exact = false
        }
        val editor = preferences.edit().putBoolean(PREF_ENABLED, false)
        if (exact) {
            editor.remove(PREF_RESTORE_MODE).remove(PREF_RESTORE_HOST)
        }
        editor.commit()
        return exact
    }
}
