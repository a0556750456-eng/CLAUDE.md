package com.manul.lock

import android.content.Context
import android.telephony.TelephonyManager
import android.util.Log
import java.lang.reflect.InvocationTargetException

/**
 * TelephonyManager.setDataEnabled requires the signature
 * MODIFY_PHONE_STATE permission or carrier privileges. Device/Profile
 * Owner and installer WRITE_SECURE_SETTINGS do not grant either one, so
 * this is only a best-effort request for carrier-privileged builds; the
 * quick tile falls back to Android's official Internet Connectivity
 * Settings Panel outside Lock Task when Android rejects it.
 */
internal enum class MobileDataAttempt { DISABLED, REQUESTED, UNAVAILABLE }

internal fun requestMobileDataOff(context: Context): MobileDataAttempt = requestMobileData(context, false)

internal fun requestMobileDataOn(context: Context): MobileDataAttempt = requestMobileData(context, true)

private fun requestMobileData(context: Context, enabled: Boolean): MobileDataAttempt {
    val telephony = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        ?: return MobileDataAttempt.UNAVAILABLE
    try {
        val setter = TelephonyManager::class.java.getMethod("setDataEnabled", Boolean::class.javaPrimitiveType)
        setter.invoke(telephony, enabled)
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
        if (telephony.isDataEnabled == enabled) MobileDataAttempt.DISABLED else MobileDataAttempt.REQUESTED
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
