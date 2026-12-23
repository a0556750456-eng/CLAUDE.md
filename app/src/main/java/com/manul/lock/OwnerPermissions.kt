package com.manul.lock

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.os.Build

internal const val ADMIN_RELEASE_PENDING_PREF = "administration_release_pending"

internal data class OwnerPermissionGrantResult(
    val owner: Boolean,
    val granted: List<String>,
    val failed: List<String>,
)

/**
 * Grants every dangerous runtime permission Manul declares when Manul is
 * Device Owner or Profile Owner. Android exposes this through
 * [DevicePolicyManager.setPermissionGrantState]; special access (overlay,
 * usage access, accessibility, notification access, VPN consent, exact
 * alarms, install-unknown-apps, battery exemption) and default-app roles
 * (Home, call screening) have no equivalent silent-grant API and still
 * require the system screens/role dialogs.
 */
internal fun grantRuntimePermissionsIfOwner(context: Context): OwnerPermissionGrantResult {
    val appContext = context.applicationContext
    val dpm = appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        ?: return OwnerPermissionGrantResult(false, emptyList(), emptyList())
    val owner = dpm.isDeviceOwnerApp(appContext.packageName) ||
        dpm.isProfileOwnerApp(appContext.packageName)
    if (!owner) return OwnerPermissionGrantResult(false, emptyList(), emptyList())

    // Once a user starts the explicit full-restore/deactivation flow, do
    // not silently re-grant permissions on the next app start or launcher
    // interaction. A fresh admin activation clears this flag in the receiver.
    val releasePending = runCatching {
        (appContext as ManulApplication).securePreferences
            .getBoolean(ADMIN_RELEASE_PENDING_PREF, false)
    }.getOrDefault(true)
    if (releasePending) return OwnerPermissionGrantResult(true, emptyList(), emptyList())

    val requested = runCatching {
        @Suppress("DEPRECATION")
        appContext.packageManager.getPackageInfo(
            appContext.packageName,
            PackageManager.GET_PERMISSIONS,
        ).requestedPermissions?.toList().orEmpty()
    }.getOrDefault(emptyList())

    val dangerous = requested.filter { permission ->
        runCatching {
            val info = appContext.packageManager.getPermissionInfo(permission, 0)
            @Suppress("DEPRECATION")
            info.protectionLevel and PermissionInfo.PROTECTION_MASK_BASE ==
                PermissionInfo.PROTECTION_DANGEROUS
        }.getOrDefault(false)
    }.sortedWith(
        compareBy(
            { permission ->
                when (permission) {
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION -> 0
                    Manifest.permission.ACCESS_BACKGROUND_LOCATION -> 2
                    else -> 1
                }
            },
            { it },
        ),
    )

    val admin = manulAdminComponent(appContext)
    val granted = mutableListOf<String>()
    val failed = mutableListOf<String>()
    dangerous.forEach { permission ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            permission == Manifest.permission.ACCESS_BACKGROUND_LOCATION &&
            appContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED &&
            appContext.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            failed += permission
            return@forEach
        }
        val ok = runCatching {
            dpm.setPermissionGrantState(
                admin,
                appContext.packageName,
                permission,
                DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED,
            ) && dpm.getPermissionGrantState(admin, appContext.packageName, permission) ==
                DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED
        }.getOrDefault(false)
        if (ok) granted += permission else failed += permission
    }
    // WRITE_SETTINGS is an app-op special permission; owners can often
    // grant it through the same API, which the rotation/brightness tiles
    // need. Best effort, verified by canWrite at the tile.
    runCatching {
        dpm.setPermissionGrantState(
            admin,
            appContext.packageName,
            Manifest.permission.WRITE_SETTINGS,
            DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED,
        )
    }
    return OwnerPermissionGrantResult(true, granted, failed)
}
