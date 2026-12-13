package com.manul.lock

import android.content.Context
import android.telephony.TelephonyManager
import android.util.Log
import java.lang.reflect.InvocationTargetException

internal enum class MobileDataAttempt { DISABLED, REQUESTED, UNAVAILABLE }

internal fun requestMobileDataOff(context: Context): MobileDataAttempt {
    val telephony = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        ?: return MobileDataAttempt.UNAVAILABLE
    try {
        val setter = TelephonyManager::class.java.getMethod("setDataEnabled", Boolean::class.javaPrimitiveType)
        setter.invoke(telephony, false)
    } catch (error: NoSuchMethodException) {
        Log.w("ManulMobileData", "Mobile data setter is unavailable", error)
        return MobileDataAttempt.UNAVAILABLE
    } catch (error: IllegalAccessException) {
        Log.w("ManulMobileData", "Mobile data setter is inaccessible", error)
        return MobileDataAttempt.UNAVAILABLE
    } catch (error: InvocationTargetException) {
        Log.w("ManulMobileData", "Android rejected the mobile data request", error.cause ?: error)
        return MobileDataAttempt.UNAVAILABLE
    } catch (error: SecurityException) {
        Log.w("ManulMobileData", "Mobile data setter is not permitted", error)
        return MobileDataAttempt.UNAVAILABLE
    }
    return try {
        if (telephony.isDataEnabled) MobileDataAttempt.REQUESTED else MobileDataAttempt.DISABLED
    } catch (error: SecurityException) {
        Log.w("ManulMobileData", "Cannot verify the mobile data state", error)
        MobileDataAttempt.REQUESTED
    } catch (error: UnsupportedOperationException) {
        Log.w("ManulMobileData", "Cannot verify the mobile data state", error)
        MobileDataAttempt.REQUESTED
    }
}

internal fun isExplicitMobileDataLabel(label: String): Boolean {
    val normalized = label.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")
    return normalized in setOf(
        "mobiledata", "cellulardata", "נתוניםסלולריים", "נתוניםניידים", "גלישהסלולרית",
    )
}

internal fun keepMobileNetworkSettingsLocked(mobileData: Boolean, mobileSettings: Boolean): Boolean =
    mobileData || mobileSettings
