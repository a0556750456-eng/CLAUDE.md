package com.manul.lock

import android.content.Context
import android.os.Build
import android.provider.Settings

internal const val PREF_REMOTE_CUSTOM_DEVICE_NAME = "supabase_remote_device_name"
internal const val PREF_REMOTE_CUSTOM_ADMIN_NAME = "supabase_remote_admin_name"
internal const val PREF_ROOT_ADMIN_ACCESS_ALLOWED = "supabase_root_admin_access_allowed"
internal const val PREF_ROOT_ADMIN_ACCESS_CHOSEN = "supabase_root_admin_access_chosen"

/** Names Android itself gives this phone; registration must use another name. */
internal fun phoneOwnNames(context: Context? = null): Set<String> = buildSet {
    add(Build.MODEL)
    add(Build.DEVICE)
    add(Build.PRODUCT)
    add("${Build.MANUFACTURER} ${Build.MODEL}")
    add("Manul device")
    if (context != null) {
        runCatching {
            Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
        }.getOrNull()?.let(::add)
    }
}.map(::normalizeRegistrationName).filter { it.isNotBlank() }.toSet()

internal fun normalizeRegistrationName(name: String): String =
    name.trim().replace(Regex("\\s+"), " ").lowercase()

/**
 * A registration name is mandatory and must be chosen by the person: at
 * least two characters and not the phone's own model/device name.
 */
internal fun isCustomRegistrationName(name: String, phoneNames: Set<String>): Boolean {
    val normalized = normalizeRegistrationName(name)
    return normalized.length >= 2 && normalized !in phoneNames
}

internal fun validSavedRegistrationName(saved: String?, phoneNames: Set<String>): String =
    saved?.trim()?.takeIf { isCustomRegistrationName(it, phoneNames) }.orEmpty()
