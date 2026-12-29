package com.manul.lock

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.os.Build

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
    // WRITE_SETTINGS (signature|appop) and WRITE_SECURE_SETTINGS
    // (signature|privileged|development) are NOT runtime permissions:
    // setPermissionGrantState is documented for runtime permissions
    // only, so an owner cannot grant either one, and calling it on
    // every startup risks resetting the app-op / installer grant that
    // the hotspot, airplane and battery-saver tiles depend on (they
    // worked once, then reported the grant missing). Never touch
    // them here: WRITE_SETTINGS is granted by the user on Android's
    // ACTION_MANAGE_WRITE_SETTINGS screen, WRITE_SECURE_SETTINGS
    // once by the installer via pm grant. Tiles verify by read-back.
    return OwnerPermissionGrantResult(true, granted, failed)
}
