package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.telecom.TelecomManager
import android.util.Log
import android.view.inputmethod.InputMethodManager

class PackageAddedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_PACKAGE_ADDED) return
        val packageName = intent.data?.schemeSpecificPart ?: return
        val preferences = (context.applicationContext as ManulApplication).securePreferences
        if (!preferences.getBoolean("auto_disable_new_apps", false) ||
            intent.getBooleanExtra(Intent.EXTRA_REPLACING, false) ||
            packageName == context.packageName
        ) return

        if (isEssentialPackage(context, packageName)) return
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val admin = manulAdminComponent(context)
        if (!dpm.isDeviceOwnerApp(context.packageName)) return
        try {
            val existing = PolicyEnforcementManager.sourcePackages(preferences, RestrictionSource.AUTO_INSTALL)
            PolicyEnforcementManager.setSourcePackages(
                context,
                RestrictionSource.AUTO_INSTALL,
                existing + packageName,
            )
            if (!dpm.isPackageSuspended(admin, packageName)) {
                Log.e("ManulPackages", "Android did not suspend newly installed package $packageName")
                (context.applicationContext as ManulApplication).recordLog("ERROR", "Android סירב להשעות אפליקציה חדשה: $packageName")
            }
        } catch (error: SecurityException) {
            Log.e("ManulPackages", "Could not suspend newly installed package $packageName", error)
            (context.applicationContext as ManulApplication).recordLog("ERROR", "השבתת אפליקציה חדשה נכשלה: $packageName: ${error.message}")
        }
    }
}

internal fun isEssentialPackage(context: Context, packageName: String): Boolean {
    val packageManager = context.packageManager
    val protectedPackages = mutableSetOf(
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.google.android.gms",
        "com.google.android.gsf",
        context.packageName,
    )
    listOf(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
        Intent(Intent.ACTION_DIAL),
        Intent(Intent.ACTION_DIAL, Uri.parse("tel:")),
        Intent(Settings.ACTION_SETTINGS),
    ).forEach { launcherIntent ->
        packageManager.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
            .mapTo(protectedPackages) { it.activityInfo.packageName }
    }
    val inputMethods = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    inputMethods.inputMethodList.mapTo(protectedPackages) { it.packageName }
    val telecom = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
    telecom?.defaultDialerPackage?.let(protectedPackages::add)
    val info = try {
        packageManager.getApplicationInfo(packageName, 0)
    } catch (error: PackageManager.NameNotFoundException) {
        Log.w("ManulPackages", "Package no longer exists: $packageName", error)
        return true
    }
    return packageName in protectedPackages ||
        info.flags and ApplicationInfo.FLAG_PERSISTENT != 0 ||
        info.flags and ApplicationInfo.FLAG_SYSTEM != 0
}
