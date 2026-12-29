package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.provider.Settings

/**
 * System Private DNS (DNS-over-TLS) set as Device Owner.
 *
 * Enabling snapshots the previous mode/host; turning off restores that
 * snapshot. Android exposes no "off" setter to a Device Owner, so an
 * original OFF state is restored as opportunistic (the system default).
 * That is the closest state Android allows, not an exact restore, but
 * it is a completed restore: it must never block full restore or
 * deactivation forever, and the snapshot is cleared once it is reached
 * (see [RestoreOutcome.RESTORED_CLOSEST]).
 *
 * A snapshot that is corrupt (unknown mode, provider mode without a
 * valid host) or that Android definitively rejects on restore (the
 * original host no longer serves DoT) is discarded and replaced by the
 * closest safe state instead of being retried forever. A snapshot
 * taken by an enable attempt that then failed before applying anything
 * is deleted again, so it cannot later override a manual change.
 *
 * Restoring with no snapshot never overrides a manually set host: only
 * the host Manul itself recorded as active is removed (to
 * opportunistic, since the original state is unknown). When a restore
 * fails while Manul's host is still active, [PREF_ENABLED] and the
 * snapshot are kept, so the switch stays truthfully on and the restore
 * can be retried (including after turning Private DNS off manually in
 * Android Settings, which the next restore then verifies and clears).
 */
internal object PrivateDnsManager {
    const val PREF_ENABLED = "private_dns_enabled"
    const val PREF_HOST = "private_dns_host"
    const val PREF_RESTORE_MODE = "private_dns_restore_mode"
    private const val PREF_RESTORE_HOST = "private_dns_restore_host"
    private const val PREF_VPN_RESTORE_MODE = "private_dns_vpn_restore_mode"
    private const val PREF_VPN_RESTORE_HOST = "private_dns_vpn_restore_host"
    private const val PREF_VPN_MANUL_ENABLED = "private_dns_vpn_manul_enabled"
    private const val PREF_VPN_TRANSPORT = "private_dns_vpn_transport"

    /**
     * Epoch millis until which an activation attempt is in flight.
     * Android's connectivity check for the new host runs in this app's
     * process, so its DNS lookup and DoT connection pass through
     * Manul's own VPN — where the anti-bypass category, the strict
     * DoH-endpoint list, Strict NetFree and the strict port-853 block
     * all refuse exactly this hostname. The VPN policy therefore
     * exempts the selected host while this marker is fresh (and while
     * Private DNS is enabled, when the system resolver needs it);
     * without the exemption activation always failed with
     * HOST_NOT_SERVING whenever filtering was on.
     */
    const val PREF_ACTIVATING_UNTIL = "private_dns_activating_until"
    private const val ACTIVATION_WINDOW_MILLIS = 3 * 60_000L
    private const val MANUAL_ACTIVATION_WINDOW_MILLIS = 10 * 60_000L

    // The VPN policy refresh is debounced (300ms) and rebuilt in the
    // background; give it time to see the activation marker before
    // Android's connectivity check runs through the tunnel.
    private const val ACTIVATION_POLICY_WAIT_MILLIS = 1_200L
    private const val ACTIVATION_RETRY_WAIT_MILLIS = 1_000L

    enum class RestoreOutcome {
        /** The snapshotted mode/host is in effect again exactly. */
        RESTORED_EXACT,

        /**
         * Manul's host is gone and the closest state Android allows is
         * in effect (original OFF became opportunistic, the original
         * host was rejected and opportunistic was used instead, or
         * there was no snapshot and Manul's host was removed to
         * opportunistic). Completed; must not block deactivation.
         */
        RESTORED_CLOSEST,

        /**
         * Nothing of Manul's was active to restore. A manually set
         * host, if any, was left untouched.
         */
        NOTHING_TO_RESTORE,

        /**
         * The previous state was not restored. [PREF_ENABLED] and any
         * valid snapshot are kept for a retry; in particular the
         * switch is not turned off while Manul's host is still active.
         */
        FAILED,
    }

    data class RestoreResult(
        val outcome: RestoreOutcome,
        /** A corrupt/rejected snapshot was discarded during restore. */
        val snapshotDiscarded: Boolean = false,
        /** A host Manul did not set was left exactly as it was. */
        val manualHostPreserved: Boolean = false,
    )

    /**
     * Manul's default Private DNS host, offered and pre-filled in the
     * DNS settings. Cloudflare Family filters adult/malware domains,
     * which matters because system Private DNS bypasses the local VPN
     * filter. It is only pre-filled/selected here; the user still
     * turns the activation switch on explicitly.
     */
    const val DEFAULT_HOST = "family.cloudflare-dns.com"

    val presets = listOf(
        DEFAULT_HOST,
        "one.one.one.one",
        "dns.google",
        "dns.quad9.net",
    )

    fun isOwner(context: Context): Boolean {
        val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return false
        return dpm.isDeviceOwnerApp(context.packageName)
    }

    fun normalizeHost(raw: String): String? {
        val host = raw.trim().lowercase()
            .removePrefix("https://").removePrefix("http://")
            .substringBefore('/').substringBefore(':').trimEnd('.')
        if (host.isEmpty() || host.length > 253 || !host.contains('.')) return null
        if (host.any { it.isWhitespace() }) return null
        val labels = host.split('.')
        if (labels.any { it.isEmpty() || it.length > 63 || it.startsWith('-') || it.endsWith('-') }) {
            return null
        }
        if (!host.all { it.isLetterOrDigit() || it == '-' || it == '.' }) return null
        // A bare IP is not a Private DNS hostname; Android needs a name
        // it can validate the TLS certificate against.
        if (labels.all { label -> label.all { it.isDigit() } }) return null
        return host
    }

    /**
     * Current system mode/host, or null when unavailable (API < 29 or
     * unreadable). The DevicePolicyManager getters need Device Owner,
     * so without ownership the underlying global setting is read
     * instead: that is what lets a restore verify that the user turned
     * Private DNS off manually in Android Settings, instead of keeping
     * the switch (and deactivation) blocked forever.
     */
    fun current(context: Context, admin: ComponentName): Pair<Int, String?>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val dpm = context.getSystemService(DevicePolicyManager::class.java)
        if (dpm != null && dpm.isDeviceOwnerApp(context.packageName)) {
            runCatching {
                dpm.getGlobalPrivateDnsMode(admin) to dpm.getGlobalPrivateDnsHost(admin)
            }.getOrNull()?.let { return it }
        }
        return runCatching {
            val resolver = context.contentResolver
            // Settings.Global.PRIVATE_DNS_MODE / PRIVATE_DNS_SPECIFIER.
            // Literal keys: the constants are not present on every API
            // level this file compiles against. An absent mode setting
            // is Android's opportunistic default.
            when (Settings.Global.getString(resolver, "private_dns_mode")) {
                null, "opportunistic" ->
                    DevicePolicyManager.PRIVATE_DNS_MODE_OPPORTUNISTIC to null
                "off" -> DevicePolicyManager.PRIVATE_DNS_MODE_OFF to null
                "hostname" -> DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME to
                    Settings.Global.getString(resolver, "private_dns_specifier")
                        ?.let { normalizeHost(it) ?: it.trim().lowercase() }
                else -> null
            }
        }.getOrNull()
    }

    /** Valid snapshot (mode to host), or null when absent or corrupt. */
    private fun readSnapshot(preferences: SharedPreferences): Pair<Int, String?>? {
        if (!preferences.contains(PREF_RESTORE_MODE)) return null
        val mode = runCatching { preferences.getInt(PREF_RESTORE_MODE, -1) }
            .getOrDefault(-1)
        val host = runCatching { preferences.getString(PREF_RESTORE_HOST, "") }
            .getOrNull()?.let { normalizeHost(it) }
        return when (mode) {
            DevicePolicyManager.PRIVATE_DNS_MODE_OFF,
            DevicePolicyManager.PRIVATE_DNS_MODE_OPPORTUNISTIC,
            -> mode to null
            DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME ->
                host?.let { mode to it }
            else -> null
        }
    }

    private fun clearSnapshot(preferences: SharedPreferences): Boolean =
        preferences.edit()
            .remove(PREF_RESTORE_MODE)
            .remove(PREF_RESTORE_HOST)
            .commit()

    /**
     * Applies [rawHost] as the system Private DNS. Returns null on
     * success, or a Hebrew/English error message. Nothing is changed
     * unless the snapshot was saved first.
     *
     * Must be called off the UI thread: Android's setter is
     * `@WorkerThread` and blocking — it performs a live connectivity
     * check to the resolver before applying anything. Calling it from
     * the switch's UI callback froze/failing the activation.
     */
    fun enable(
        context: Context,
        admin: ComponentName,
        preferences: SharedPreferences,
        rawHost: String,
        hebrew: Boolean,
    ): String? {
        val host = normalizeHost(rawHost) ?: return if (hebrew) {
            "כתובת DNS פרטי לא תקינה. הזן שם מארח, למשל one.one.one.one."
        } else {
            "Invalid Private DNS host. Enter a hostname, e.g. one.one.one.one."
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return if (hebrew) "DNS פרטי זמין מ-Android 10." else "Private DNS requires Android 10."
        }
        val dpm = context.getSystemService(DevicePolicyManager::class.java)
            ?: return if (hebrew) "שירות מדיניות המכשיר אינו זמין." else "Device policy service unavailable."
        if (!dpm.isDeviceOwnerApp(context.packageName)) {
            return if (hebrew) {
                "נדרשת הרשאת מנהל מערכת (Device Owner) כדי לקבוע DNS פרטי."
            } else {
                "Device Owner (system manager) permission is required to set Private DNS."
            }
        }
        val wasEnabled = preferences.getBoolean(PREF_ENABLED, false)
        val savedHost = preferences.getString(PREF_HOST, "")?.let { normalizeHost(it) }
        val (mode, previousHost) = current(context, admin)
            ?: return if (hebrew) "לא ניתן לקרוא את מצב ה-DNS הפרטי הנוכחי."
            else "Could not read the current Private DNS state."
        // Keep the original snapshot only while it backs an active
        // Manul host. A snapshot left behind by a failed enable (switch
        // off) or a corrupt snapshot is corrected by re-snapshotting
        // the current state, instead of later restoring a stale state
        // over a manual change. When Manul's own host is already the
        // current one and the snapshot is missing/corrupt, the current
        // state must not become the "original": the corrupt snapshot
        // is discarded and restore falls back to removing Manul's host
        // to opportunistic.
        val currentIsManulHost = wasEnabled &&
            mode == DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME &&
            savedHost != null && previousHost == savedHost
        var snapshotWritten = false
        if (!wasEnabled || readSnapshot(preferences) == null) {
            if (currentIsManulHost) {
                if (preferences.contains(PREF_RESTORE_MODE)) clearSnapshot(preferences)
            } else {
                val saved = preferences.edit()
                    .putInt(PREF_RESTORE_MODE, mode)
                    .putString(PREF_RESTORE_HOST, previousHost ?: "")
                    .commit()
                if (!saved) {
                    return if (hebrew) "שמירת המצב הקודם נכשלה; לא בוצע שינוי."
                    else "Could not snapshot the previous state; nothing was changed."
                }
                snapshotWritten = true
            }
        }
        // An enable that fails before applying anything must not leave
        // the snapshot it just took behind: with the switch off, that
        // stale snapshot would later be "restored" over whatever the
        // user set manually in the meantime.
        fun discardSnapshotIfUnapplied() {
            // The activation marker never outlives the attempt: a
            // leftover marker would keep exempting this host from VPN
            // filtering after a failed activation.
            preferences.edit().remove(PREF_ACTIVATING_UNTIL).commit()
            if (!snapshotWritten || wasEnabled) return
            val now = current(context, admin)
            val applied = now != null &&
                now.first == DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME &&
                now.second == host
            if (!applied) clearSnapshot(preferences)
        }
        // Mark the activation and record the selected host BEFORE the
        // setter: Android's blocking connectivity check for the host
        // runs in this process, through Manul's own VPN, and the VPN
        // policy exempts exactly this host while the marker is fresh
        // (see PREF_ACTIVATING_UNTIL). The short wait lets the VPN's
        // debounced policy-snapshot refresh pick the marker up before
        // the check resolves/connects; enable() is called off the UI
        // thread, so sleeping here is safe.
        preferences.edit()
            .putString(PREF_HOST, host)
            .putLong(
                PREF_ACTIVATING_UNTIL,
                System.currentTimeMillis() + ACTIVATION_WINDOW_MILLIS,
            )
            .commit()
        Thread.sleep(ACTIVATION_POLICY_WAIT_MILLIS)
        fun attemptSet(): Result<Int> = runCatching {
            dpm.setGlobalPrivateDnsModeSpecifiedHost(admin, host)
        }
        var attempt = attemptSet()
        if (attempt.getOrNull() ==
            DevicePolicyManager.PRIVATE_DNS_SET_ERROR_HOST_NOT_SERVING
        ) {
            // One retry: the first check can still race the VPN policy
            // refresh or a transient network hiccup.
            Thread.sleep(ACTIVATION_RETRY_WAIT_MILLIS)
            attempt = attemptSet()
        }
        val result = attempt.getOrElse { error ->
            discardSnapshotIfUnapplied()
            return error.localizedMessage
                ?: if (hebrew) "קביעת DNS פרטי נכשלה." else "Could not set Private DNS."
        }
        when (result) {
            DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR -> Unit
            DevicePolicyManager.PRIVATE_DNS_SET_ERROR_HOST_NOT_SERVING -> {
                discardSnapshotIfUnapplied()
                return if (hebrew) {
                    "לא ניתן להגיע למארח $host ב-DNS פרטי (DoT) מהרשת הנוכחית; לא בוצע שינוי. בדקו חיבור לאינטרנט ונסו שוב, או בחרו מארח אחר מהרשימה."
                } else {
                    "Host $host cannot be reached over Private DNS (DoT) from the current network; nothing was changed. Check the internet connection and retry, or pick another host from the list."
                }
            }
            DevicePolicyManager.PRIVATE_DNS_SET_ERROR_FAILURE_SETTING -> {
                discardSnapshotIfUnapplied()
                return if (hebrew) {
                    "Android לא הצליח לקבוע DNS פרטי. זה קורה למשל כשיש משתמשים או פרופילים נוספים לא־משויכים במכשיר; הסירו אותם ונסו שוב."
                } else {
                    "Android could not set Private DNS. This happens for example when the device has unaffiliated secondary users or profiles; remove them and retry."
                }
            }
            else -> {
                discardSnapshotIfUnapplied()
                return if (hebrew) "Android דחה את קביעת ה-DNS הפרטי."
                else "Android rejected setting Private DNS."
            }
        }
        val verified = current(context, admin)
        if (verified == null ||
            verified.first != DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME ||
            verified.second != host
        ) {
            discardSnapshotIfUnapplied()
            return if (hebrew) "Android לא החיל את ה-DNS הפרטי." else "Android did not apply Private DNS."
        }
        val saved = preferences.edit()
            .putBoolean(PREF_ENABLED, true)
            .putString(PREF_HOST, host)
            .remove(PREF_ACTIVATING_UNTIL)
            .commit()
        if (!saved) {
            val restored = restoreDetailed(context, admin, preferences)
            return if (restored.outcome == RestoreOutcome.FAILED) {
                // The host is still active: record it truthfully so the
                // switch shows on and turning it off retries the
                // restore, instead of claiming the previous state was
                // restored while Manul's host is still in effect. The
                // snapshot is kept either way for full restore.
                preferences.edit()
                    .putBoolean(PREF_ENABLED, true)
                    .putString(PREF_HOST, host)
                    .remove(PREF_ACTIVATING_UNTIL)
                    .commit()
                if (hebrew) {
                    "שמירת ההגדרה נכשלה והמצב הקודם לא שוחזר; המארח $host עדיין פעיל. כבו את המתג כדי לנסות לשחזר שוב."
                } else {
                    "Could not save the setting and the previous state was not restored; host $host is still active. Turn the switch off to retry the restore."
                }
            } else if (hebrew) {
                "שמירת ההגדרה נכשלה; המצב הקודם שוחזר."
            } else {
                "Could not save the setting; the previous state was restored."
            }
        }
        return null
    }

    /**
     * Prepares a manual activation for devices without Device Owner,
     * where Android only lets the user set Private DNS in system
     * Settings: snapshots the current state, records the selected
     * host, and marks the activation window so the VPN policy exempts
     * the host while the system resolver bootstraps it. The caller
     * then opens the Private DNS settings page; on return,
     * [confirmManualActivation] records success or
     * [cancelManualActivation] discards the snapshot. Returns null on
     * success, or a Hebrew/English error message.
     */
    fun prepareManualActivation(
        context: Context,
        admin: ComponentName,
        preferences: SharedPreferences,
        rawHost: String,
        hebrew: Boolean,
    ): String? {
        val host = normalizeHost(rawHost) ?: return if (hebrew) {
            "כתובת DNS פרטי לא תקינה. הזן שם מארח, למשל one.one.one.one."
        } else {
            "Invalid Private DNS host. Enter a hostname, e.g. one.one.one.one."
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return if (hebrew) "DNS פרטי זמין מ-Android 10." else "Private DNS requires Android 10."
        }
        val (mode, previousHost) = current(context, admin)
            ?: return if (hebrew) "לא ניתן לקרוא את מצב ה-DNS הפרטי הנוכחי."
            else "Could not read the current Private DNS state."
        val wasEnabled = preferences.getBoolean(PREF_ENABLED, false)
        val editor = preferences.edit()
            .putString(PREF_HOST, host)
            .putLong(
                PREF_ACTIVATING_UNTIL,
                System.currentTimeMillis() + MANUAL_ACTIVATION_WINDOW_MILLIS,
            )
        if (!wasEnabled) {
            // Snapshot only a state that is not already this host, so
            // turning off later returns to what was there before.
            if (mode != DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME ||
                previousHost != host
            ) {
                editor.putInt(PREF_RESTORE_MODE, mode)
                    .putString(PREF_RESTORE_HOST, previousHost ?: "")
            } else {
                editor.remove(PREF_RESTORE_MODE).remove(PREF_RESTORE_HOST)
            }
        }
        return if (editor.commit()) {
            null
        } else if (hebrew) {
            "שמירת המצב הקודם נכשלה; לא בוצע שינוי."
        } else {
            "Could not snapshot the previous state; nothing was changed."
        }
    }

    /**
     * After returning from system Settings: true (and the switch is
     * recorded on) only when [rawHost] really is the active Private
     * DNS host now.
     */
    fun confirmManualActivation(
        context: Context,
        admin: ComponentName,
        preferences: SharedPreferences,
        rawHost: String,
    ): Boolean {
        val host = normalizeHost(rawHost) ?: return false
        val now = current(context, admin) ?: return false
        if (now.first != DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME ||
            now.second != host
        ) {
            return false
        }
        return preferences.edit()
            .putBoolean(PREF_ENABLED, true)
            .putString(PREF_HOST, host)
            .remove(PREF_ACTIVATING_UNTIL)
            .commit()
    }

    /**
     * The user came back without setting the host: drop the manual
     * snapshot/marker so a stale snapshot cannot later override a
     * manual change. The host selection itself is kept.
     */
    fun cancelManualActivation(preferences: SharedPreferences) {
        if (preferences.getBoolean(PREF_ENABLED, false)) return
        preferences.edit()
            .remove(PREF_RESTORE_MODE)
            .remove(PREF_RESTORE_HOST)
            .remove(PREF_ACTIVATING_UNTIL)
            .commit()
    }

    /**
     * Restores the snapshotted mode/host and clears the switch, with
     * the outcome distinctions documented on [RestoreOutcome]. Turning
     * off is always allowed to attempt; on [RestoreOutcome.FAILED] the
     * switch and snapshot are kept so the state stays truthful and the
     * restore can be retried.
     */
    fun restoreDetailed(
        context: Context,
        admin: ComponentName,
        preferences: SharedPreferences,
    ): RestoreResult {
        // Completed restore: switch off and snapshot cleared in one
        // commit. A failed commit is reported as FAILED so the caller
        // retries instead of believing the state was recorded.
        fun finish(
            outcome: RestoreOutcome,
            snapshotDiscarded: Boolean = false,
            manualHostPreserved: Boolean = false,
        ): RestoreResult {
            val saved = preferences.edit()
                .putBoolean(PREF_ENABLED, false)
                .remove(PREF_RESTORE_MODE)
                .remove(PREF_RESTORE_HOST)
                .remove(PREF_ACTIVATING_UNTIL)
                .commit()
            return if (saved) {
                RestoreResult(outcome, snapshotDiscarded, manualHostPreserved)
            } else {
                RestoreResult(RestoreOutcome.FAILED, snapshotDiscarded, manualHostPreserved)
            }
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            // Private DNS does not exist here; nothing Manul set can
            // still be active, so a leftover switch/snapshot is simply
            // cleared instead of blocking anything.
            return finish(
                RestoreOutcome.NOTHING_TO_RESTORE,
                snapshotDiscarded = preferences.contains(PREF_RESTORE_MODE),
            )
        }

        val wasEnabled = preferences.getBoolean(PREF_ENABLED, false)
        val savedHost = preferences.getString(PREF_HOST, "")?.let { normalizeHost(it) }
        val snapshot = readSnapshot(preferences)
        var snapshotDiscarded = false
        if (snapshot == null && preferences.contains(PREF_RESTORE_MODE)) {
            // Corrupt snapshot: discard it now and continue with the
            // no-snapshot rules, instead of failing every restore (and
            // every full restore) on it forever. If the removal commit
            // fails, finish() removes it again and enable() corrects
            // an invalid snapshot before trusting it.
            snapshotDiscarded = true
            clearSnapshot(preferences)
        }
        val now = current(context, admin)
        val providerMode = DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME
        // The host Manul itself set is still the active one. With no
        // recorded host, an active provider host while the switch is
        // on is assumed to be Manul's: clearing the switch then would
        // strand it with no way back.
        fun manulHostActive(state: Pair<Int, String?>?): Boolean =
            state != null && state.first == providerMode && wasEnabled &&
                (savedHost == null || state.second == savedHost)
        // A provider host known not to be Manul's: the switch was on
        // with a recorded host and a different host is active instead.
        fun knownManualHost(state: Pair<Int, String?>?): Boolean =
            state != null && state.first == providerMode && wasEnabled &&
                savedHost != null && state.second != savedHost

        if (snapshot == null) {
            if (!wasEnabled) {
                // No snapshot and Manul never claimed a host: a manual
                // host (if any) is the user's and is not overridden
                // with opportunistic.
                return finish(
                    RestoreOutcome.NOTHING_TO_RESTORE,
                    snapshotDiscarded = snapshotDiscarded,
                    manualHostPreserved = now?.first == providerMode,
                )
            }
            if (now == null) return RestoreResult(RestoreOutcome.FAILED, snapshotDiscarded)
            return when {
                now.first == providerMode && savedHost != null && now.second == savedHost -> {
                    // Manul's host with no snapshot to return to: remove
                    // it to opportunistic, the system default.
                    if (!isOwner(context)) {
                        RestoreResult(RestoreOutcome.FAILED, snapshotDiscarded)
                    } else {
                        val dpm = context.getSystemService(DevicePolicyManager::class.java)
                        val applied = dpm != null && runCatching {
                            dpm.setGlobalPrivateDnsModeOpportunistic(admin)
                            true
                        }.getOrDefault(false)
                        val after = if (applied) current(context, admin) else null
                        if (after != null && !manulHostActive(after)) {
                            finish(
                                RestoreOutcome.RESTORED_CLOSEST,
                                snapshotDiscarded,
                                manualHostPreserved = knownManualHost(after),
                            )
                        } else {
                            // Host still active: keep the switch on.
                            RestoreResult(RestoreOutcome.FAILED, snapshotDiscarded)
                        }
                    }
                }
                now.first == providerMode && savedHost == null ->
                    // Cannot tell Manul's host from a manual one; do not
                    // override it and do not claim the switch is off
                    // while a host is active. Turning Private DNS off
                    // manually in Settings makes the next restore clear.
                    RestoreResult(RestoreOutcome.FAILED, snapshotDiscarded)
                now.first == providerMode ->
                    // A different, manually set host replaced Manul's:
                    // preserve it exactly.
                    finish(
                        RestoreOutcome.NOTHING_TO_RESTORE,
                        snapshotDiscarded = snapshotDiscarded,
                        manualHostPreserved = true,
                    )
                else ->
                    // Opportunistic/off: Manul's host is not active.
                    finish(RestoreOutcome.NOTHING_TO_RESTORE, snapshotDiscarded)
            }
        }

        val (mode, host) = snapshot
        if (now != null && now.first == mode &&
            (mode != providerMode || now.second == host)
        ) {
            return finish(RestoreOutcome.RESTORED_EXACT, snapshotDiscarded)
        }
        if (mode == DevicePolicyManager.PRIVATE_DNS_MODE_OFF &&
            now?.first == DevicePolicyManager.PRIVATE_DNS_MODE_OPPORTUNISTIC
        ) {
            // Original OFF, already at the closest state Android
            // allows a Device Owner to set. Completed, not a failure:
            // this must not block full restore/deactivation forever.
            return finish(RestoreOutcome.RESTORED_CLOSEST, snapshotDiscarded)
        }
        if (now == null) {
            // Cannot verify anything; keep switch and snapshot.
            return RestoreResult(RestoreOutcome.FAILED, snapshotDiscarded)
        }
        if (!isOwner(context)) {
            return if (manulHostActive(now)) {
                // Manul's host is still active and only Device Owner
                // (or the user in Android Settings) can remove it.
                // Keep the switch on; after a manual change the next
                // restore verifies and clears instead of blocking
                // forever.
                RestoreResult(RestoreOutcome.FAILED, snapshotDiscarded)
            } else {
                // Manul's host is not active, so deactivation is safe
                // even though the exact original state cannot be set
                // without ownership; the user can set it manually once
                // ownership is gone. A manual host is preserved.
                finish(
                    RestoreOutcome.RESTORED_CLOSEST,
                    snapshotDiscarded = snapshotDiscarded,
                    manualHostPreserved = now.first == providerMode,
                )
            }
        }

        val dpm = context.getSystemService(DevicePolicyManager::class.java)
            ?: return RestoreResult(RestoreOutcome.FAILED, snapshotDiscarded)
        // After a setter ran, decide from the verified state, not from
        // the call alone. Manul's host still active is the one result
        // that keeps switch + snapshot for a retry.
        fun afterSetter(fallbackOutcome: RestoreOutcome): RestoreResult {
            val after = current(context, admin)
                ?: return RestoreResult(RestoreOutcome.FAILED, snapshotDiscarded)
            return when {
                after.first == mode && (mode != providerMode || after.second == host) ->
                    finish(RestoreOutcome.RESTORED_EXACT, snapshotDiscarded)
                mode == DevicePolicyManager.PRIVATE_DNS_MODE_OFF &&
                    after.first == DevicePolicyManager.PRIVATE_DNS_MODE_OPPORTUNISTIC ->
                    finish(RestoreOutcome.RESTORED_CLOSEST, snapshotDiscarded)
                manulHostActive(after) ->
                    RestoreResult(RestoreOutcome.FAILED, snapshotDiscarded)
                knownManualHost(after) ->
                    // A manual host remains; Manul's is gone and the
                    // manual one is not overridden further.
                    finish(
                        RestoreOutcome.RESTORED_CLOSEST,
                        snapshotDiscarded = snapshotDiscarded,
                        manualHostPreserved = true,
                    )
                after.first == providerMode ->
                    // A provider host the setter was supposed to replace
                    // is still active and it cannot be shown to be a
                    // manual one (e.g. a stranded Manul host with the
                    // switch off): keep switch + snapshot for a retry
                    // instead of clearing the ledger and stranding it.
                    RestoreResult(RestoreOutcome.FAILED, snapshotDiscarded)
                else -> finish(fallbackOutcome, snapshotDiscarded)
            }
        }
        return runCatching {
            when (mode) {
                providerMode -> {
                    // host is non-null: readSnapshot only returns a
                    // provider snapshot with a valid host.
                    val result = dpm.setGlobalPrivateDnsModeSpecifiedHost(admin, host!!)
                    if (result == DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR) {
                        afterSetter(RestoreOutcome.RESTORED_CLOSEST)
                    } else {
                        // Android definitively rejects the original host
                        // (e.g. it no longer serves DoT): that snapshot
                        // can never be restored, so discard it and fall
                        // back to opportunistic instead of retrying it
                        // (and blocking deactivation) forever.
                        dpm.setGlobalPrivateDnsModeOpportunistic(admin)
                        val after = current(context, admin)
                        if (after != null &&
                            (after.first != providerMode || knownManualHost(after))
                        ) {
                            finish(
                                RestoreOutcome.RESTORED_CLOSEST,
                                snapshotDiscarded = true,
                                manualHostPreserved = knownManualHost(after),
                            )
                        } else {
                            // Fallback did not remove the active host:
                            // snapshot is kept for a retry, not discarded.
                            RestoreResult(RestoreOutcome.FAILED, snapshotDiscarded)
                        }
                    }
                }
                DevicePolicyManager.PRIVATE_DNS_MODE_OFF -> {
                    // No Device Owner API sets OFF; opportunistic is
                    // the closest system default and counts as a
                    // completed restore (see class doc).
                    dpm.setGlobalPrivateDnsModeOpportunistic(admin)
                    afterSetter(RestoreOutcome.RESTORED_CLOSEST)
                }
                else -> {
                    // Opportunistic snapshot: exact only when verified
                    // opportunistic above; e.g. verified OFF afterwards
                    // is closest, not exact.
                    dpm.setGlobalPrivateDnsModeOpportunistic(admin)
                    afterSetter(RestoreOutcome.RESTORED_CLOSEST)
                }
            }
        }.getOrElse {
            // Setter threw: only a verified already-restored state
            // counts as success; otherwise switch + snapshot are kept
            // for a retry.
            val after = current(context, admin)
            when {
                after != null && after.first == mode &&
                    (mode != providerMode || after.second == host) ->
                    finish(RestoreOutcome.RESTORED_EXACT, snapshotDiscarded)
                mode == DevicePolicyManager.PRIVATE_DNS_MODE_OFF &&
                    after?.first == DevicePolicyManager.PRIVATE_DNS_MODE_OPPORTUNISTIC ->
                    finish(RestoreOutcome.RESTORED_CLOSEST, snapshotDiscarded)
                else -> RestoreResult(RestoreOutcome.FAILED, snapshotDiscarded)
            }
        }
    }


    /**
     * A specified-host Private DNS (DoT) bypasses the local VPN's DNS
     * filtering and, when that host is unreachable, looks like the whole
     * internet is blocked. Turning Manul's VPN on therefore turns a
     * hostname Private DNS off automatically (to opportunistic, the
     * closest state a Device Owner can set) and snapshots it;
     * [restoreAfterVpn] puts it back when the VPN is turned off.
     * Opportunistic/off need no change. Returns an error message only
     * when a hostname is active but could not be turned off.
     * Blocking: call off the UI thread.
     */
    fun disableForVpn(
        context: Context,
        admin: ComponentName,
        preferences: SharedPreferences,
    ): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val (mode, host) = current(context, admin) ?: return null
        if (mode != DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME) return null
        if (!isOwner(context)) {
            return "DNS פרטי עם מארח קבוע ($host) פעיל ועוקף את סינון ה-VPN; בלי Device Owner אי אפשר לכבות אותו אוטומטית. כבו אותו בהגדרות Android > רשת ואינטרנט > DNS פרטי."
        }
        if (!preferences.contains(PREF_VPN_RESTORE_MODE)) {
            val saved = preferences.edit()
                .putInt(PREF_VPN_RESTORE_MODE, mode)
                .putString(PREF_VPN_RESTORE_HOST, host ?: "")
                .putBoolean(PREF_VPN_MANUL_ENABLED, preferences.getBoolean(PREF_ENABLED, false))
                .putString(
                    PREF_VPN_TRANSPORT,
                    preferences.getString(DnsFilterPolicy.PREF_TRANSPORT_MODE, "") ?: "",
                )
                .commit()
            if (!saved) return "שמירת מצב ה-DNS הפרטי לפני כיבוי אוטומטי נכשלה."
        }
        val dpm = context.getSystemService(DevicePolicyManager::class.java)
            ?: return "שירות מדיניות המכשיר אינו זמין לכיבוי DNS פרטי."
        val applied = runCatching {
            dpm.setGlobalPrivateDnsModeOpportunistic(admin)
            true
        }.getOrDefault(false)
        val after = current(context, admin)
        if (!applied || after?.first ==
            DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME
        ) {
            return "Android לא כיבה את ה-DNS הפרטי ($host) לפני הפעלת ה-VPN."
        }
        preferences.edit()
            .putBoolean(PREF_ENABLED, false)
            .putString(
                DnsFilterPolicy.PREF_TRANSPORT_MODE,
                DnsFilterPolicy.DnsTransportMode.REGULAR.name,
            )
            .remove(PREF_ACTIVATING_UNTIL)
            .commit()
        return null
    }

    /**
     * Restores the Private DNS snapshot taken by [disableForVpn] when
     * the VPN is turned off. A different hostname set manually while
     * the VPN was on is preserved. Blocking: call off the UI thread.
     */
    fun restoreAfterVpn(
        context: Context,
        admin: ComponentName,
        preferences: SharedPreferences,
    ): String? {
        if (!preferences.contains(PREF_VPN_RESTORE_MODE)) return null
        val mode = runCatching { preferences.getInt(PREF_VPN_RESTORE_MODE, -1) }
            .getOrDefault(-1)
        val host = preferences.getString(PREF_VPN_RESTORE_HOST, "")
            ?.let { normalizeHost(it) }
        val manulEnabled = preferences.getBoolean(PREF_VPN_MANUL_ENABLED, false)
        val transport = preferences.getString(PREF_VPN_TRANSPORT, "") ?: ""
        fun clearSnapshot() {
            preferences.edit()
                .remove(PREF_VPN_RESTORE_MODE)
                .remove(PREF_VPN_RESTORE_HOST)
                .remove(PREF_VPN_MANUL_ENABLED)
                .remove(PREF_VPN_TRANSPORT)
                .commit()
        }
        if (mode != DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME || host == null) {
            clearSnapshot()
            return null
        }
        val now = current(context, admin)
        if (now?.first == DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME &&
            now.second != host
        ) {
            // Set manually while the VPN was on: do not override it.
            clearSnapshot()
            return null
        }
        if (!isOwner(context)) {
            clearSnapshot()
            return "ה-DNS הפרטי $host כובה בהפעלת ה-VPN, אבל בלי Device Owner אי אפשר להחזיר אותו אוטומטית."
        }
        val dpm = context.getSystemService(DevicePolicyManager::class.java)
            ?: return "שירות מדיניות המכשיר אינו זמין לשחזור DNS פרטי."
        val result = runCatching {
            dpm.setGlobalPrivateDnsModeSpecifiedHost(admin, host)
        }.getOrNull()
        val after = current(context, admin)
        if (result != DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR ||
            after?.first != DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME ||
            after.second != host
        ) {
            return "שחזור ה-DNS הפרטי $host אחרי כיבוי ה-VPN נכשל; המצב נשמר לניסיון נוסף."
        }
        preferences.edit()
            .putBoolean(PREF_ENABLED, manulEnabled)
            .putString(PREF_HOST, host)
            .apply {
                if (transport.isNotBlank()) {
                    putString(DnsFilterPolicy.PREF_TRANSPORT_MODE, transport)
                }
            }
            .commit()
        clearSnapshot()
        return null
    }

    /**
     * Boolean form for callers that only need completed/not: true when
     * the restore completed (exact, closest, or nothing to restore),
     * false only on a real failure. In particular an original OFF
     * state restored to opportunistic is true here, so it cannot block
     * full restore or deactivation forever.
     */
    fun restore(
        context: Context,
        admin: ComponentName,
        preferences: SharedPreferences,
    ): Boolean = restoreDetailed(context, admin, preferences).outcome !=
        RestoreOutcome.FAILED
}
