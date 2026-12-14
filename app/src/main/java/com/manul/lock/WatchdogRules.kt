package com.manul.lock

internal data class WatchdogRequirements(
    val settings: Boolean,
    val media: Boolean,
    val whatsapp: Boolean,
)

internal fun watchdogRequirements(values: Map<String, *>, apiLevel: Int): WatchdogRequirements {
    val settingsGuard = values.any { (key, value) ->
        key.startsWith("guard_") &&
            key !in setOf("guard_anti_tamper", "guard_status_bar", "guard_on_screen_keyword", OWNER_HIDE_SETTINGS) &&
            value == true
    }
    val appSettingsGuard = values.any { (key, value) ->
        key.startsWith("parental_settings_") && value is Set<*> && value.isNotEmpty()
    }
    val globalAppGuard = listOf("disable_archive", "force_stop_clear", "open_app")
        .any { values[it] == true }
    val nfcGuard = apiLevel < 35 && values["nfc"] == true
    val mobileDataGuard = values["mobile_data"] == true
    val keywordGuard = values["guard_on_screen_keyword"] == true &&
        (values["guard_keywords"] as? Set<*>)?.isNotEmpty() == true
    val restrictedMedia = (values["parental_media_packages"] as? Set<*>)?.isNotEmpty() == true
    return WatchdogRequirements(
        settings = settingsGuard || appSettingsGuard || globalAppGuard || nfcGuard || mobileDataGuard,
        media = keywordGuard || restrictedMedia || listOf(
            "stage7_webview", "stage7_video", "stage7_external_video", "stage7_shorts", "stage7_reels",
        ).any { values[it] == true },
        whatsapp = listOf("parental_whatsapp_filter", "stage7_whatsapp_channels", "stage7_whatsapp_status")
            .any { values[it] == true },
    )
}

internal fun watchdogNeedsSuspension(
    requirements: WatchdogRequirements,
    available: WatchdogRequirements,
): Boolean =
    (requirements.settings && !available.settings) ||
        (requirements.media && !available.media) ||
        (requirements.whatsapp && !available.whatsapp)
