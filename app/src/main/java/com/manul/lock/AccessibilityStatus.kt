package com.manul.lock

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityManager

/**
 * Accurate enabled-check for Manul's three dedicated Accessibility services
 * (Settings/shade, WhatsApp, Media/keyword). Each service is approved
 * separately in Android's Accessibility settings; approving one does not
 * approve the others.
 *
 * Why not compare the raw Settings.Secure string to
 * ComponentName.flattenToString()? Android and OEM Settings apps write the
 * enabled-services list in two forms: the long form
 * "com.manul.lock/com.manul.lock.SettingsAndShadeAccessibilityService" and
 * the short form "com.manul.lock/.SettingsAndShadeAccessibilityService".
 * An exact string comparison against only the long form reports a service
 * the user just approved as inactive ("לא פעיל"/"כבוי"). Parsing every
 * entry back into a ComponentName accepts both forms.
 *
 * The AccessibilityManager list is checked as well: it is the system's own
 * record of enabled services and stays correct even if the secure setting
 * string is formatted unexpectedly.
 */
fun isManulAccessibilityServiceEnabled(
    context: Context,
    serviceClass: Class<out AccessibilityService>,
): Boolean {
    if (Settings.Secure.getInt(
            context.contentResolver,
            Settings.Secure.ACCESSIBILITY_ENABLED,
            0,
        ) != 1
    ) {
        return false
    }
    val component = ComponentName(context, serviceClass)
    val enabledServices = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
    ).orEmpty()
    val listedInSettings = enabledServices.split(':').any { entry ->
        val parsed = ComponentName.unflattenFromString(entry.trim())
        parsed == component ||
            entry.trim().equals(component.flattenToString(), ignoreCase = true) ||
            entry.trim().equals(component.flattenToShortString(), ignoreCase = true)
    }
    if (listedInSettings) return true
    val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        ?: return false
    return manager
        .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        .any { info ->
            val id = info.id ?: return@any false
            ComponentName.unflattenFromString(id) == component ||
                id.equals(component.flattenToString(), ignoreCase = true) ||
                id.equals(component.flattenToShortString(), ignoreCase = true)
        }
}

/** True when at least one of Manul's three dedicated services is enabled. */
fun isAnyManulAccessibilityServiceEnabled(context: Context): Boolean =
    listOf(
        SettingsAndShadeAccessibilityService::class.java,
        WhatsAppGuardAccessibilityService::class.java,
        MediaAndKeywordAccessibilityService::class.java,
    ).any { isManulAccessibilityServiceEnabled(context, it) }
