package com.manul.lock

import org.json.JSONObject

/**
 * Hard boundary for remote management.
 *
 * A paired manager may mirror and edit the managed device's Manul
 * settings, but must never be able to use that access to cut the
 * management channel itself: no remote sign-out, account/device
 * deletion, unlinking, stopping the remote service, blocking the
 * network path, or locking account/credential recovery. Turning an
 * already-enabled dangerous restriction OFF stays allowed as a rescue
 * path; turning it ON remotely is refused in the manager UI, before
 * staging, and again on the managed device before applying.
 */
internal object RemoteManagementSafety {

    /** Protections whose ON state can sever connectivity or recovery. */
    val blockedProtectionEnable = setOf(
        "wifi_lock",
        "wifi_allowlist",
        "mobile_data",
        "mobile_networks",
        "vpn",
        "private_dns",
        "modify_accounts",
        "remove_user",
        "remove_work_profile",
        "credentials",
        "frp",
    )

    /** Mirrored settings whose ON state can strand remote management. */
    val blockedMirrorEnable = setOf(
        "dns_master",
        "dns_full_traffic",
        "dns_strict_netfree",
        "dns_always_on",
    )

    /** Guard rules that must be enabled locally, never remotely. */
    val blockedGuardEnableIds = setOf("anti_tamper", "settings_owner_hidden")

    private val blockedCommandTypes = setOf(
        "unlink_approve",
        "unlink",
        "sign_out",
        "logout",
        "delete_account",
        "delete_device",
        "remove_device",
        "remote_service_stop",
        "stop_remote_service",
        "disable_remote_management",
        "factory_reset_device",
        "wipe_device",
    )

    fun protectionEnableBlocked(key: String, enabled: Boolean): Boolean =
        enabled && key in blockedProtectionEnable

    fun mirrorEnableBlocked(settingId: String, value: Any?): Boolean =
        value == true && settingId in blockedMirrorEnable

    fun guardEnableBlocked(ruleId: String, enabled: Boolean): Boolean =
        enabled && ruleId in blockedGuardEnableIds

    /**
     * Returns a Hebrew/English refusal reason, or null when the staged
     * command is allowed. This is deliberately payload-based so a new
     * UI entry point cannot bypass it by using a different button.
     */
    fun stagedCommandRefusal(
        commandType: String,
        payload: JSONObject,
        hebrew: Boolean,
    ): String? {
        fun reason(he: String, en: String) = if (hebrew) he else en
        if (commandType in blockedCommandTypes) {
            return reason(
                "הפעולה הזאת חסומה בניהול מרחוק כדי לא לנתק את המכשיר או למחוק חשבון. אפשר לעשות אותה רק במכשיר עצמו.",
                "This action is blocked remotely so it cannot disconnect the device or delete an account. It can only be done on the device itself.",
            )
        }
        return when (commandType) {
            "protection_toggle" -> {
                val key = payload.optString("key")
                val enabled = payload.optBoolean("enabled")
                if (protectionEnableBlocked(key, enabled)) {
                    reason(
                        "אי אפשר להפעיל את ההגנה הזאת מרחוק, כי היא עלולה לחסום את החיבור או את שחזור החשבון. כיבוי שלה מרחוק נשאר אפשרי.",
                        "This protection cannot be enabled remotely because it can block connectivity or account recovery. Turning it off remotely remains available.",
                    )
                } else null
            }
            "setting_value" -> {
                val settingId = payload.optString("setting_id")
                val value = payload.opt("value")
                if (mirrorEnableBlocked(settingId, value)) {
                    reason(
                        "אי אפשר להפעיל את הגדרת הרשת הזאת מרחוק, כי היא עלולה לנתק את הניהול מרחוק. כיבוי שלה מרחוק נשאר אפשרי.",
                        "This network setting cannot be enabled remotely because it can disconnect remote management. Turning it off remotely remains available.",
                    )
                } else null
            }
            "guard_toggle" -> {
                val key = payload.optString("key")
                val rule = stageFiveGuardRules.firstOrNull { it.preferenceKey == key }
                if (rule != null && guardEnableBlocked(rule.id, payload.optBoolean("enabled"))) {
                    reason(
                        "הגנה עצמית מופעלת רק במכשיר עצמו, לא מרחוק.",
                        "Self-protection can only be enabled on the device itself, not remotely.",
                    )
                } else null
            }
            "restriction" -> {
                val value = payload.optString("value")
                if (value == "wifi:block") {
                    reason(
                        "אי אפשר לחסום הגדרות Wi-Fi מרחוק, כי זה עלול לנתק את הניהול מרחוק.",
                        "Wi-Fi settings cannot be blocked remotely because that can disconnect remote management.",
                    )
                } else null
            }
            "app_control" -> {
                val packageName = payload.optString("package_name")
                val operation = payload.optString("operation")
                if (operation in setOf("hide", "suspend") &&
                    packageName in setOf(
                        "com.manul.lock",
                        "com.android.settings",
                        "com.android.systemui",
                        "com.google.android.gms",
                        "com.google.android.gsf",
                        "com.android.vending",
                    )
                ) {
                    reason(
                        "אי אפשר להסתיר או להשהות מרחוק אפליקציית מערכת שחיונית לחיבור ולניהול.",
                        "A system app that is essential for connectivity and management cannot be hidden or suspended remotely.",
                    )
                } else null
            }
            else -> null
        }
    }
}
