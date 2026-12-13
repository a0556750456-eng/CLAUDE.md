package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.view.inputmethod.InputMethodManager
import android.provider.Settings

class PackageAddedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_PACKAGE_ADDED) return
        val packageName = intent.data?.schemeSpecificPart ?: return
        val preferences = (context.applicationContext as ManulApplication).securePreferences
        if (!preferences.getBoolean("auto_disable_new_apps", false) ||
            intent.getBooleanExtra(Intent.EXTRA_REPLACEMENT, false) ||
            packageName == context.packageName
        ) return

        val packageManager = context.packageManager
        if (isEssential(context, packageManager, packageName)) return
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val admin = ComponentName(context, ManulDeviceAdminReceiver::class.java)
        if (!dpm.isDeviceOwnerApp(context.packageName)) return
        runCatching {
            dpm.setPackagesSuspended(
                admin,
                arrayOf(packageName),
                true,
            )
        }
    }

    private fun isEssential(context: Context, packageManager: PackageManager, packageName: String): Boolean {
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
            Intent(Settings.ACTION_SETTINGS),
        ).forEach { launcherIntent ->
            packageManager.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
                .mapTo(protectedPackages) { it.activityInfo.packageName }
        }
        val inputMethods = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        inputMethods.inputMethodList.mapTo(protectedPackages) { it.packageName }
        val info = runCatching {
            packageManager.getApplicationInfo(packageName, 0)
        }.getOrNull() ?: return true
        return packageName in protectedPackages ||
            info.flags and ApplicationInfo.FLAG_PERSISTENT != 0 ||
            info.flags and ApplicationInfo.FLAG_SYSTEM != 0
    }
}
