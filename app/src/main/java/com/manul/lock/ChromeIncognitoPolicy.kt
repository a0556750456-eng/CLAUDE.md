package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.content.pm.PackageManager

internal object ChromeIncognitoPolicy {
    private const val CHROME_PACKAGE = "com.android.chrome"
    private const val POLICY_KEY = "IncognitoModeAvailability"
    private const val OWNED_KEY = "dns_filter_chrome_incognito_owned"

    fun isBlocked(context: Context, dpm: DevicePolicyManager, admin: ComponentName): Boolean {
        if (!dpm.isDeviceOwnerApp(context.packageName)) return false
        return try {
            dpm.getApplicationRestrictions(admin, CHROME_PACKAGE).getInt(POLICY_KEY, 0) == 1
        } catch (_: RuntimeException) {
            false
        }
    }

    fun setBlocked(
        context: Context,
        dpm: DevicePolicyManager,
        admin: ComponentName,
        enabled: Boolean,
    ): String {
        if (!dpm.isDeviceOwnerApp(context.packageName)) {
            return "נדרשת הרשאת Device Owner כדי לנהל גלישה בסתר ב-Chrome."
        }
        try {
            context.packageManager.getPackageInfo(CHROME_PACKAGE, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return "Chrome לא מותקן במכשיר."
        }

        val preferences = (context.applicationContext as ManulApplication).securePreferences
        val owned = preferences.getBoolean(OWNED_KEY, false)
        val current = dpm.getApplicationRestrictions(admin, CHROME_PACKAGE)
        val existingValue = current.get(POLICY_KEY)

        if (enabled) {
            if (existingValue != null && !owned) {
                return if (existingValue is Int && existingValue == 1) {
                    "גלישה בסתר כבר חסומה על ידי מדיניות קיימת; מנעול לא שינה אותה."
                } else {
                    "קיימת מדיניות Chrome אחרת. מנעול לא ידרוס אותה."
                }
            }
            val updated = Bundle(current)
            updated.putInt(POLICY_KEY, 1)
            dpm.setApplicationRestrictions(admin, CHROME_PACKAGE, updated)
            check(preferences.edit().putBoolean(OWNED_KEY, true).commit()) {
                "לא ניתן לשמור בעלות על מדיניות Chrome."
            }
            return "חסימת גלישה בסתר ב-Chrome הופעלה."
        }

        if (!owned) return "אין מדיניות גלישה בסתר שמנעול רשאי להסיר."
        if (existingValue !is Int || existingValue != 1) {
            preferences.edit().putBoolean(OWNED_KEY, false).apply()
            return "המדיניות השתנתה מחוץ למנעול; לא בוצע שינוי."
        }

        val restored = Bundle(current)
        restored.remove(POLICY_KEY)
        dpm.setApplicationRestrictions(admin, CHROME_PACKAGE, restored)
        check(preferences.edit().putBoolean(OWNED_KEY, false).commit()) {
            "לא ניתן לעדכן את רישום המדיניות."
        }
        return "חסימת הגלישה בסתר שהוגדרה על ידי מנעול הוסרה."
    }
}
