package com.manul.lock

import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.util.Log

internal fun isUserAppFlags(flags: Int?): Boolean =
    flags != null && flags and ApplicationInfo.FLAG_SYSTEM == 0

internal fun isUserAppPackage(context: Context, packageName: String): Boolean =
    try {
        // MATCH_ALL: a Device-Owner-hidden app must still classify.
        // With flags=0 it looks uninstalled, the schedule ledger would
        // drop it from the desired set and release its suspension, and
        // unhiding it mid-window would leave it open until the boundary.
        isUserAppFlags(
            context.packageManager.getApplicationInfo(packageName, PackageManager.MATCH_ALL).flags,
        )
    } catch (error: PackageManager.NameNotFoundException) {
        Log.w("ManulPolicy", "Cannot classify package: $packageName", error)
        false
    } catch (error: SecurityException) {
        Log.e("ManulPolicy", "Cannot classify package: $packageName", error)
        false
    }

private val essentialSystemPackages = setOf(
    "android",
    "com.android.systemui",
    "com.android.settings",
    "com.android.phone",
    "com.android.server.telecom",
    "com.android.telecom",
    "com.android.incallui",
    "com.google.android.dialer",
    "com.android.dialer",
    "com.android.mms",
    "com.google.android.apps.messaging",
    "com.android.providers.settings",
    "com.android.providers.telephony",
    "com.android.providers.media",
    "com.android.providers.media.module",
    "com.android.providers.downloads",
    "com.android.packageinstaller",
    "com.google.android.packageinstaller",
    "com.android.permissioncontroller",
    "com.google.android.permissioncontroller",
    "com.android.certinstaller",
    "com.android.keychain",
    "com.android.shell",
    "com.google.android.gms",
    "com.google.android.gsf",
    "com.android.vending",
)

@Volatile private var essentialDefaultsCache: Pair<Long, Set<String>>? = null

private fun essentialDefaultPackages(context: Context): Set<String> {
    val now = SystemClock.elapsedRealtime()
    essentialDefaultsCache?.let { (cachedAt, packages) ->
        if (now - cachedAt < 30_000L) return packages
    }
    val defaults = buildSet {
        // Current Home, dialer, SMS app and keyboard are essential even
        // when they are user-installed replacements.
        runCatching {
            context.packageManager.resolveActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                PackageManager.MATCH_ALL,
            )?.activityInfo?.packageName
        }.getOrNull()?.let(::add)
        runCatching {
            (context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager)
                ?.defaultDialerPackage
        }.getOrNull()?.let(::add)
        runCatching { Telephony.Sms.getDefaultSmsPackage(context) }
            .getOrNull()?.let(::add)
        runCatching {
            Settings.Secure.getString(
                context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD,
            )?.let { ComponentName.unflattenFromString(it)?.packageName }
        }.getOrNull()?.let(::add)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val roles = context.getSystemService(RoleManager::class.java)
                listOf(
                    RoleManager.ROLE_HOME,
                    RoleManager.ROLE_DIALER,
                    RoleManager.ROLE_SMS,
                    RoleManager.ROLE_EMERGENCY,
                ).forEach { role -> roles?.getRoleHolders(role)?.forEach { add(it) } }
            }
        }
    }
    essentialDefaultsCache = now to defaults
    return defaults
}

/**
 * Essential apps must never be hidden, suspended or disabled by Manul:
 * Manul itself, core Android packages, persistent system apps, and the
 * current Home/dialer/SMS/keyboard. Classification failure fails closed.
 * MATCH_ALL keeps an already hidden/disabled app classifying, so a
 * legacy block can still be released instead of being re-applied.
 */
internal fun isEssentialPackage(context: Context, packageName: String): Boolean {
    if (packageName.isBlank() || packageName == context.packageName ||
        packageName in essentialSystemPackages ||
        packageName in essentialDefaultPackages(context)
    ) return true
    return try {
        val info = context.packageManager.getApplicationInfo(
            packageName, PackageManager.MATCH_ALL,
        )
        info.flags and ApplicationInfo.FLAG_PERSISTENT != 0
    } catch (error: Exception) {
        Log.w("ManulPolicy", "Cannot classify essential package: $packageName", error)
        true
    }
}

/**
 * Installed at all. MATCH_ALL keeps hidden and disabled apps classifying,
 * so releasing a legacy block is not silently skipped.
 */
internal fun isInstalledPackage(context: Context, packageName: String): Boolean =
    try {
        context.packageManager.getApplicationInfo(packageName, PackageManager.MATCH_ALL)
        true
    } catch (error: PackageManager.NameNotFoundException) {
        Log.w("ManulPolicy", "Cannot classify package: $packageName", error)
        false
    } catch (error: SecurityException) {
        Log.e("ManulPolicy", "Cannot classify package: $packageName", error)
        false
    }

internal data class PolicyOwnershipPlan(
    val desired: Set<String>,
    val suspend: Set<String>,
    val release: Set<String>,
)

internal fun resolveMostRestrictiveRestrictions(sources: Collection<Set<String>>): Set<String> =
    sources.flatten().toSet()

internal fun resolvePolicyOwnership(
    sources: Collection<Set<String>>,
    owned: Set<String>,
    alreadySuspended: Set<String>,
): PolicyOwnershipPlan {
    val desired = sources.flatten().toSet()
    return PolicyOwnershipPlan(
        desired = desired,
        suspend = desired - alreadySuspended,
        release = owned - desired,
    )
}

internal data class SettingRestrictionOwnershipPlan(
    val add: Set<String>,
    val clear: Set<String>,
    val keep: Set<String>,
)

internal fun resolveSettingRestrictionOwnership(
    desired: Set<String>,
    owned: Set<String>,
    currentlyEnabled: Set<String>,
): SettingRestrictionOwnershipPlan = SettingRestrictionOwnershipPlan(
    // Never claim an already-enabled restriction that is absent from our ownership ledger.
    add = desired - currentlyEnabled,
    // Only clear restrictions recorded as owned by Manul.
    clear = owned - desired,
    keep = owned intersect desired,
)
