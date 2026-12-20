package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.Context
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Hidden apps disappear from Android's ordinary launcher queries, but
 * they must never disappear from Manul's own management/selection
 * menus: Manul hid them, so Manul keeps showing them, marked, until
 * they are unhidden. Actual Home/kiosk surfaces still exclude them.
 */
internal fun manulHiddenPackages(context: Context): Set<String> {
    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        ?: return emptySet()
    val owner = runCatching {
        dpm.isDeviceOwnerApp(context.packageName) || dpm.isProfileOwnerApp(context.packageName)
    }.getOrDefault(false)
    if (!owner) return emptySet()
    val admin = manulAdminComponent(context)
    return runCatching {
        @Suppress("DEPRECATION")
        context.packageManager.getInstalledApplications(android.content.pm.PackageManager.MATCH_ALL)
            .asSequence()
            .map { it.packageName }
            .filter { packageName ->
                runCatching { dpm.isApplicationHidden(admin, packageName) }.getOrDefault(false)
            }
            .toSet()
    }.getOrDefault(emptySet())
}

internal fun isManulHiddenApp(context: Context, packageName: String): Boolean =
    packageName in manulHiddenPackages(context)

@Composable
internal fun HiddenAppBadge(hebrew: Boolean, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Text(
            if (hebrew) "מוסתרת" else "Hidden",
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}
