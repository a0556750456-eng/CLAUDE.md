package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class PackageAddedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_PACKAGE_ADDED) return
        val packageName = intent.data?.schemeSpecificPart ?: return
        if (packageName == context.packageName) return

        val app = context.applicationContext as? ManulApplication ?: return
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

