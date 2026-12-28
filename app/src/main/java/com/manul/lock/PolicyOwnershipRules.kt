package com.manul.lock

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.ContactsContract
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
    // Play Store itself: schedules, quotas, zones and generic
    // disable/hide must never suspend or hide it, or installs and
    // updates sit on "pending" forever. The explicit Play Store
    // switches in app management are the only way to block it.
    "com.android.vending",
)

@Volatile private var essentialDefaultsCache: Pair<Long, Set<String>>? = null

private fun essentialDefaultPackages(context: Context): Set<String> {
    val now = SystemClock.elapsedRealtime()
    essentialDefaultsCache?.let { (cachedAt, packages) ->
        if (now - cachedAt < 30_000L) return packages
    }
    val defaults = buildSet {
        // Current Home and keyboard are essential even
        // when they are user-installed replacements.
        runCatching {
            context.packageManager.resolveActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                PackageManager.MATCH_ALL,
            )?.activityInfo?.packageName
        }.getOrNull()?.let(::add)
        runCatching {
            Settings.Secure.getString(
                context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD,
            )?.let { ComponentName.unflattenFromString(it)?.packageName }
        }.getOrNull()?.let(::add)
    }
    essentialDefaultsCache = now to defaults
    return defaults
}

/**
 * Communication apps the admin may hide, suspend or disable on purpose:
 * the dialer (calls), contacts and SMS/messaging, including whichever
 * app currently holds the default dialer/SMS role. Core telephony
 * services (com.android.phone, telecom, incallui, providers) stay
 * essential, so incoming calls still ring; only the user-facing apps
 * are blockable, and every block is reversible from the same screen
 * and by full restore.
 */
internal val blockableCommunicationPackages = setOf(
    "com.google.android.dialer",
    "com.android.dialer",
    "com.samsung.android.dialer",
    "com.google.android.contacts",
    "com.android.contacts",
    "com.samsung.android.app.contacts",
    "com.android.mms",
    "com.google.android.apps.messaging",
    "com.samsung.android.messaging",
)

internal fun isBlockableCommunicationPackage(context: Context, packageName: String): Boolean {
    if (packageName in blockableCommunicationPackages) return true
    val defaultDialer = runCatching {
        (context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager)
            ?.defaultDialerPackage
    }.getOrNull()
    if (packageName == defaultDialer) return true
    if (packageName == runCatching { Telephony.Sms.getDefaultSmsPackage(context) }.getOrNull()) {
        return true
    }
    val contactsApp = runCatching {
        context.packageManager.resolveActivity(
            Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI),
            PackageManager.MATCH_ALL,
        )?.activityInfo?.packageName
    }.getOrNull()
    return packageName == contactsApp
}

/**
 * Essential apps must never be hidden, suspended or disabled by Manul:
 * Manul itself, core Android packages, persistent system apps, and the
 * current Home/keyboard. Dialer, contacts and SMS apps are explicitly
 * blockable (see [isBlockableCommunicationPackage]).
 * Classification failure fails closed.
 * MATCH_ALL keeps an already hidden/disabled app classifying, so a
 * legacy block can still be released instead of being re-applied.
 */
internal fun isEssentialPackage(context: Context, packageName: String): Boolean {
    if (packageName.isBlank() || packageName == context.packageName) return true
    if (isBlockableCommunicationPackage(context, packageName)) return false
    if (packageName in essentialSystemPackages ||
        packageName in essentialDefaultPackages(context)
    ) return true
    return try {
        val info = context.packageManager.getApplicationInfo(
            packageName,
            PackageManager.MATCH_ALL or PackageManager.MATCH_UNINSTALLED_PACKAGES,
        )
        // Persistent alone does not make an app essential: only the
        // core list above plus current Home/keyboard are unchangeable,
        // so the phone cannot get stuck. Every other system app may be
        // hidden/disabled reversibly by the admin.
        false
    } catch (error: Exception) {
        // A package Manul itself hid was classified non-essential before
        // hiding and is in the durable ledger. If PackageManager no
        // longer returns it, that absence must not reclassify it as
        // essential and drop it from a schedule/quota/zone source.
        if (isInHiddenAppLedger(context, packageName)) return false
        Log.w("ManulPolicy", "Cannot classify essential package: $packageName", error)
        true
    }
}

/**
 * Installed at all. MATCH_ALL keeps hidden and disabled apps classifying,
 * so releasing a legacy block is not silently skipped.
 */
internal fun isInstalledPackage(context: Context, packageName: String): Boolean {
    return try {
        context.packageManager.getApplicationInfo(
            packageName,
            PackageManager.MATCH_ALL or PackageManager.MATCH_UNINSTALLED_PACKAGES,
        )
        true
    } catch (error: PackageManager.NameNotFoundException) {
        // Hidden by Manul and absent from PackageManager: the ledger
        // is proof it exists for schedule/quota/zone enforcement and
        // for the exact release at the end of the window.
        if (isInHiddenAppLedger(context, packageName)) return true
        Log.w("ManulPolicy", "Cannot classify package: $packageName", error)
        false
    } catch (error: SecurityException) {
        if (isInHiddenAppLedger(context, packageName)) return true
        Log.e("ManulPolicy", "Cannot classify package: $packageName", error)
        false
    }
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
