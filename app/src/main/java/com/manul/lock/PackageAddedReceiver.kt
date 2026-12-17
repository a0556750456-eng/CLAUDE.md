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
        if (packageName == context.packageName) return

        val app = context.applicationContext as ManulApplication
        val preferences = app.securePreferences
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!dpm.isDeviceOwnerApp(context.packageName)) return

        try {
            if (isEssentialPackage(context, packageName)) return

            // Reapply the user's remembered state when the same package is installed again.
            // This does not download or install anything; it only applies state after Android
            // reports that the package has already been installed.
            val isReplacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
            // Restore remembered settings only after a fresh install, never during an app update.
            val restored = !isReplacing && AppStateMemory.restore(context, preferences, packageName)

            // New apps may optionally be suspended. A package with a remembered state must
            // return to that state instead of being assigned a new-app default.
            // Package updates are reconciled without replaying remembered user choices.
            if (!isReplacing && !restored &&
                preferences.getBoolean("auto_disable_new_apps", false)
            ) {
                val existing = PolicyEnforcementManager.sourcePackages(
                    preferences,
                    RestrictionSource.AUTO_INSTALL,
                )
                PolicyEnforcementManager.setSourcePackages(
                    context,
                    RestrictionSource.AUTO_INSTALL,
                    existing + packageName,
                )
                if (!dpm.isPackageSuspended(manulAdminComponent(context), packageName)) {
                    Log.e("ManulPackages", "Android did not suspend newly installed package $packageName")
                    app.recordLog("ERROR", "Android סירב להשעות אפליקציה חדשה: $packageName")
                }
            } else {
                // Also reconcile schedules, quotas, watchdog and other persisted policy sources.
                PolicyEnforcementManager.reconcile(context, preferences)
            }
        } catch (error: Exception) {
            Log.e("ManulPackages", "Could not restore remembered app state for $packageName", error)
            app.recordLog("ERROR", "שחזור מצב אפליקציה נכשל: $packageName: ${error.message}")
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
