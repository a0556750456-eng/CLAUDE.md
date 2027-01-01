package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.os.PersistableBundle
import android.os.UserManager
import android.os.UserHandle
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.LauncherApps
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Second space base-plus: a real second Android user created by Manul as
 * Device Owner. Inside Manul it is clearly labelled and explained; outside
 * Manul nothing reveals it: the user gets a neutral name, no notifications
 * are posted, and leaving is the ordinary system user switch (shade /
 * lock screen user icon), which looks like any normal user switch.
 */
object SecondSpace {
    private const val KEY_USER_ID = "second_space_user_id"
    // Recorded only when createAndManageUser itself succeeded, so a space
    // created before managed spaces existed can never look managed.
    private const val KEY_MANAGED_USER_ID = "second_space_managed_user_id"
    private const val AFFILIATION_ID = "manul-second-space-affiliation-v1"
    // Neutral on purpose: shown by the system, must not say "second space".
    private const val NEUTRAL_NAME = "משתמש"
    private const val KEY_PASSWORD_HASH = "second_space_password_hash"
    private const val KEY_PASSWORD_SALT = "second_space_password_salt"
    private const val KEY_PASSWORD_FAILED_ATTEMPTS = "second_space_password_failed_attempts"
    private const val KEY_PASSWORD_LOCK_DURATION = "second_space_password_lock_duration_ms"
    private const val KEY_PASSWORD_LOCK_ELAPSED_START = "second_space_password_lock_elapsed_start"
    private const val KEY_PASSWORD_LOCK_ELAPSED_DEADLINE =
        "second_space_password_lock_elapsed_deadline"
    private const val PASSWORD_MAX_FREE_ATTEMPTS = 5
    private const val PASSWORD_BASE_LOCK_MILLIS = 30_000L
    private const val PASSWORD_MAX_LOCK_MILLIS = 15 * 60_000L

    // Separate second-space password, stored only as a salted hash.
    // Stock keyguard verifies only the current user, so no app or
    // Device Owner can route a lock-screen PIN to another user; that
    // wiring exists only in maker ROMs such as Xiaomi. This password
    // gates entry from Manul instead.
    // Remove external signs where the platform truly allows it:
    // neutral user name, no user-switcher in shade/lock screen where
    // the maker honours the global setting. System Settings > Users
    // and storage totals still reveal a second user to anyone who
    // opens them; no app can hide those without being the ROM.
    fun applyStealth(context: Context, admin: ComponentName) {
        runCatching {
            val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return
            dpm.setGlobalSetting(admin, "user_switcher_enabled", "0")
        }
    }

    fun hasPassword(preferences: SharedPreferences): Boolean =
        !preferences.getString(KEY_PASSWORD_HASH, null).isNullOrBlank()

    /**
     * Sets the entry password. Returns false without saving (and
     * without crashing in PBKDF2, which rejects empty passwords) for a
     * blank/short password or a failed durable write. The write is a
     * synchronous commit: an async apply lost to process death would
     * leave the space with the old/no password while the UI said saved.
     */
    @Synchronized
    fun setPassword(preferences: SharedPreferences, password: String): Boolean {
        if (password.length < 4) return false
        val salt = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
        val hash = hashPasswordBytes(password, salt) ?: return false
        return preferences.edit()
            .putString(KEY_PASSWORD_SALT, salt.toHex())
            .putString(KEY_PASSWORD_HASH, hash.toHex())
            .remove(KEY_PASSWORD_FAILED_ATTEMPTS)
            .remove(KEY_PASSWORD_LOCK_DURATION)
            .remove(KEY_PASSWORD_LOCK_ELAPSED_START)
            .remove(KEY_PASSWORD_LOCK_ELAPSED_DEADLINE)
            .commit()
    }

    /**
     * Verifies the entry password with the same attempt lockout as the
     * master password: 5 free failures, then 30s doubling to 15min,
     * measured on the monotonic elapsedRealtime clock so moving the
     * wall clock cannot end it, and re-anchored in full after a reboot
     * (elapsedRealtime reset) instead of clearing. An empty password
     * fails closed without counting as an attempt and never reaches
     * PBKDF2. No stored password means no gate (existing behaviour).
     */
    @Synchronized
    fun checkPassword(preferences: SharedPreferences, password: String): Boolean {
        val stored = preferences.getString(KEY_PASSWORD_HASH, null)
        if (stored.isNullOrBlank()) return true
        if (password.isEmpty()) return false
        if (passwordLockRemainingMillis(preferences) > 0L) return false
        val matched = passwordMatches(
            stored,
            preferences.getString(KEY_PASSWORD_SALT, null),
            password,
        )
        if (matched) {
            preferences.edit()
                .remove(KEY_PASSWORD_FAILED_ATTEMPTS)
                .remove(KEY_PASSWORD_LOCK_DURATION)
                .remove(KEY_PASSWORD_LOCK_ELAPSED_START)
                .remove(KEY_PASSWORD_LOCK_ELAPSED_DEADLINE)
                .commit()
        } else {
            recordPasswordFailure(preferences)
        }
        return matched
    }

    /** Milliseconds until password attempts are accepted again (0 = open). */
    fun passwordLockRemainingMillis(
        preferences: SharedPreferences,
        elapsedMillis: Long = android.os.SystemClock.elapsedRealtime(),
    ): Long {
        val duration = preferences.getLong(KEY_PASSWORD_LOCK_DURATION, 0L)
            .takeIf { it > 0L }?.coerceAtMost(PASSWORD_MAX_LOCK_MILLIS) ?: return 0L
        val start = preferences.getLong(KEY_PASSWORD_LOCK_ELAPSED_START, Long.MIN_VALUE)
        val deadline = preferences.getLong(KEY_PASSWORD_LOCK_ELAPSED_DEADLINE, Long.MIN_VALUE)
        if (start == Long.MIN_VALUE || deadline == Long.MIN_VALUE) return 0L
        if (elapsedMillis < start) {
            // Reboot reset elapsedRealtime: powered-off time cannot be
            // proven, so restart the full capped lock from now.
            anchorPasswordLock(preferences, duration, elapsedMillis)
            return duration
        }
        return (deadline - elapsedMillis).coerceIn(0L, duration)
    }

    private fun anchorPasswordLock(
        preferences: SharedPreferences,
        durationMillis: Long,
        elapsedMillis: Long = android.os.SystemClock.elapsedRealtime(),
    ) {
        preferences.edit()
            .putLong(KEY_PASSWORD_LOCK_DURATION, durationMillis)
            .putLong(KEY_PASSWORD_LOCK_ELAPSED_START, elapsedMillis)
            .putLong(KEY_PASSWORD_LOCK_ELAPSED_DEADLINE, elapsedMillis + durationMillis)
            .commit()
    }

    private fun recordPasswordFailure(preferences: SharedPreferences) {
        val failures = preferences.getInt(KEY_PASSWORD_FAILED_ATTEMPTS, 0)
            .coerceIn(0, 1_000) + 1
        preferences.edit().putInt(KEY_PASSWORD_FAILED_ATTEMPTS, failures).commit()
        val lock = passwordLockDurationMillis(failures)
        if (lock > 0L) anchorPasswordLock(preferences, lock)
    }

    /** Lock duration after [failures] consecutive failures; 0 = still free. */
    internal fun passwordLockDurationMillis(failures: Int): Long {
        if (failures < PASSWORD_MAX_FREE_ATTEMPTS) return 0L
        val shift = (failures - PASSWORD_MAX_FREE_ATTEMPTS).coerceAtMost(10)
        return (PASSWORD_BASE_LOCK_MILLIS shl shift).coerceAtMost(PASSWORD_MAX_LOCK_MILLIS)
    }

    /**
     * Pure comparison (unit-tested). New values are hex; values written
     * by older builds are Base64 and still verify. Any malformed stored
     * value fails closed instead of throwing.
     */
    internal fun passwordMatches(
        storedHash: String?,
        storedSalt: String?,
        password: String,
    ): Boolean {
        if (password.isEmpty() || storedHash.isNullOrBlank() || storedSalt.isNullOrBlank()) {
            return false
        }
        val expected = decodeStoredBytes(storedHash) ?: return false
        val salt = decodeStoredBytes(storedSalt) ?: return false
        if (expected.size != 32 || salt.size !in 16..64) return false
        val actual = hashPasswordBytes(password, salt) ?: return false
        return java.security.MessageDigest.isEqual(expected, actual)
    }

    private fun hashPasswordBytes(password: String, salt: ByteArray): ByteArray? {
        if (password.isEmpty() || salt.isEmpty()) return null
        val spec = javax.crypto.spec.PBEKeySpec(password.toCharArray(), salt, 120_000, 256)
        return try {
            javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
        } catch (_: Exception) {
            null
        } finally {
            spec.clearPassword()
        }
    }

    private fun decodeStoredBytes(value: String): ByteArray? {
        val trimmed = value.trim()
        // Hex written by this build: 32-byte salt/hash are 64 chars,
        // a 16-byte legacy salt in hex would be 32. Legacy Base64 of
        // those sizes is 24/44 chars with '=' padding, so no ambiguity.
        if ((trimmed.length == 32 || trimmed.length == 64) &&
            trimmed.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        ) {
            return ByteArray(trimmed.length / 2) {
                trimmed.substring(it * 2, it * 2 + 2).toInt(16).toByte()
            }
        }
        return runCatching {
            android.util.Base64.decode(trimmed, android.util.Base64.NO_WRAP)
        }.getOrNull()
    }

    private fun ByteArray.toHex(): String =
        joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /** Removes the password and its lockout state from [editor]. */
    private fun clearPassword(editor: SharedPreferences.Editor): SharedPreferences.Editor =
        editor.remove(KEY_PASSWORD_HASH)
            .remove(KEY_PASSWORD_SALT)
            .remove(KEY_PASSWORD_FAILED_ATTEMPTS)
            .remove(KEY_PASSWORD_LOCK_DURATION)
            .remove(KEY_PASSWORD_LOCK_ELAPSED_START)
            .remove(KEY_PASSWORD_LOCK_ELAPSED_DEADLINE)

    /** Whether Manul is provably the admin (profile owner) inside the space. */
    enum class Kind { NONE, MANAGED, LEGACY_UNMANAGED, UNKNOWN }

    /**
     * Pure classification, unit-tested. Entry is allowed only for MANAGED:
     * a legacy space created before managed spaces (Manul was a plain app
     * inside, no exit) and a space whose admin state cannot be verified
     * are both fail-closed, so nobody gets trapped inside again.
     */
    fun classify(exists: Boolean, profileOwnerKnown: Boolean?, recordedManaged: Boolean): Kind =
        when {
            !exists -> Kind.NONE
            // A stale local record must never override proof that Manul
            // is NOT the manager inside that space: that is exactly the
            // trap Abraham fell into.
            profileOwnerKnown == false -> Kind.LEGACY_UNMANAGED
            profileOwnerKnown == true || recordedManaged -> Kind.MANAGED
            else -> Kind.UNKNOWN
        }

    fun entryAllowed(kind: Kind): Boolean = kind == Kind.MANAGED

    /**
     * MANAGED from the local creation record alone is not proof: only
     * Android saying Manul is the profile owner inside is proof. When
     * proof is missing the space may still be entered (the record came
     * from createAndManageUser), but the user must see this warning
     * first instead of a plain "managed, ready" claim.
     */
    fun managedUnverifiedWarning(kind: Kind, profileOwnerVerified: Boolean): Boolean =
        kind == Kind.MANAGED && !profileOwnerVerified

    /** What to do with secondary users that have no local record. */
    internal enum class OrphanDecision {
        /** Recorded space (or none): nothing to recover. */
        NONE,
        /** Exactly one secondary user and Android proves Manul is its
         *  profile owner: it is our managed space whose local record
         *  was lost (e.g. process death after creation), adopt it. */
        ADOPT_VERIFIED,
        /** Unrecorded secondary user(s) without unique proof: report
         *  existence and block creating another, but never adopt,
         *  enter or delete a user that might not be ours. */
        BLOCK_UNRECORDED,
    }

    internal fun orphanDecision(
        recordedExists: Boolean,
        secondaryCount: Int,
        verifiedCount: Int,
    ): OrphanDecision = when {
        recordedExists || secondaryCount <= 0 -> OrphanDecision.NONE
        verifiedCount == 1 -> OrphanDecision.ADOPT_VERIFIED
        else -> OrphanDecision.BLOCK_UNRECORDED
    }

    data class Status(
        val deviceOwner: Boolean,
        val exists: Boolean,
        val userId: Int,
        val currentUserId: Int,
        val kind: Kind,
        val message: String,
        val manulReady: Boolean = false,
        val homeReady: Boolean = false,
        /** True only when Android proved Manul is profile owner inside. */
        val profileOwnerVerified: Boolean = false,
        /** False for an unrecorded secondary user we refuse to adopt,
         *  enter or delete; creation of another space stays blocked. */
        val recorded: Boolean = true,
    ) {
        val unverifiedWarning: Boolean
            get() = managedUnverifiedWarning(kind, profileOwnerVerified)
        val ready: Boolean get() = kind == Kind.MANAGED && manulReady && homeReady
        fun missingNames(hebrew: Boolean): List<String> = buildList {
            if (!manulReady) add(if (hebrew) "מנעול" else "Manul")
            if (!homeReady) add(if (hebrew) "מסך הבית" else "Manul Home")
        }
    }

    private fun dpm(context: Context) =
        context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager

    // UserHandle id/of and some user APIs are hidden in the compile SDK;
    // reflection keeps this compiling and fails clearly at runtime if a
    // manufacturer blocks it.
    private fun userIdOf(handle: UserHandle): Int = runCatching {
        handle.javaClass.getMethod("getIdentifier").invoke(handle) as Int
    }.getOrElse {
        val field = handle.javaClass.getDeclaredField("mHandle")
        field.isAccessible = true
        field.getInt(handle)
    }

    private fun handleOf(id: Int): UserHandle =
        UserHandle::class.java.getMethod("of", Int::class.javaPrimitiveType)
            .invoke(null, id) as UserHandle


    /**
     * True/false when Android tells us whether Manul is the profile owner
     * of [handle]; null when it will not say (hidden API blocked), which
     * the caller must treat as unverified, never as managed.
     */
    private fun profileOwnerKnown(
        manager: DevicePolicyManager,
        context: Context,
        handle: UserHandle?,
        currentUserId: Int,
    ): Boolean? {
        if (handle == null) return null
        if (userIdOf(handle) == currentUserId) {
            return runCatching { manager.isProfileOwnerApp(context.packageName) }.getOrNull()
        }
        val byHandle = runCatching {
            manager.javaClass.getMethod("getProfileOwnerAsUser", UserHandle::class.java)
                .invoke(manager, handle) as? ComponentName
        }
        if (byHandle.isSuccess) return byHandle.getOrNull()?.packageName == context.packageName
        val byId = runCatching {
            manager.javaClass.getMethod(
                "getProfileOwnerAsUser", Int::class.javaPrimitiveType,
            ).invoke(manager, userIdOf(handle)) as? ComponentName
        }
        if (byId.isSuccess) return byId.getOrNull()?.packageName == context.packageName
        return null
    }

    /**
     * logoutUser() only works for a profile owner of a secondary user
     * affiliated with the device owner, so both sides set the same
     * affiliation id: the device owner before entry, and Manul inside
     * the space before logout.
     */
    private fun ensureAffiliation(manager: DevicePolicyManager, admin: ComponentName) {
        runCatching {
            // Merge, never replace: another managed profile's affiliation
            // ids must survive.
            val existing = runCatching { manager.getAffiliationIds(admin) }
                .getOrDefault(emptySet())
            manager.setAffiliationIds(admin, existing + AFFILIATION_ID)
        }
    }

    /**
     * Official way to disable Android's built-in multi-user UI: no
     * lock-screen logout button and DISALLOW_USER_SWITCH for the UI.
     * The device owner can still switchUser() and the affiliated
     * profile owner can still logoutUser(), so the only normal way
     * in or out is Manul's own button. Power-button restart remains
     * the system emergency exit and cannot be removed.
     */
    private fun lockUserSwitchUi(manager: DevicePolicyManager, admin: ComponentName) {
        runCatching { manager.setLogoutEnabled(admin, false) }
        runCatching { manager.addUserRestriction(admin, UserManager.DISALLOW_USER_SWITCH) }
    }

    private fun unlockUserSwitchUi(manager: DevicePolicyManager, admin: ComponentName) {
runCatching { manager.clearUserRestriction(admin, UserManager.DISALLOW_USER_SWITCH) }
        // Space deleted: restore the system logout button too, so every
        // toggle is fully reversible.
        runCatching { manager.setLogoutEnabled(admin, true) }
        runCatching { manager.setGlobalSetting(admin, "user_switcher_enabled", "1") }
    }

    /**
     * Abraham's own "block multiple users" toggle (DISALLOW_ADD_USER)
     * must not block Manul creating its managed space, and must be
     * restored exactly afterwards. It never blocks logout/return:
     * those are direct programmatic switches, not adding a user.
     */
    private fun <T> withAddUserTemporarilyAllowed(
        manager: DevicePolicyManager,
        admin: ComponentName,
        block: () -> T,
    ): T {
        val wasBlocked = runCatching {
            manager.getUserRestrictions(admin)
                .getBoolean(UserManager.DISALLOW_ADD_USER, false)
        }.getOrDefault(false)
        if (wasBlocked) {
            runCatching { manager.clearUserRestriction(admin, UserManager.DISALLOW_ADD_USER) }
        }
        try {
            return block()
        } finally {
            if (wasBlocked) {
                runCatching { manager.addUserRestriction(admin, UserManager.DISALLOW_ADD_USER) }
            }
        }
    }

    private fun packageReadyIn(
        context: Context, pkg: String, target: UserHandle, profileOwner: Boolean?,
    ): Boolean {
        if (pkg == context.packageName && profileOwner == true) {
            // Profile owner proof means Manul itself is installed there.
            val info = runCatching {
                context.getSystemService(LauncherApps::class.java)
                    .getApplicationInfo(pkg, 0, target)
            }.getOrNull()
            return info?.enabled != false
        }
        val info = runCatching {
            context.getSystemService(LauncherApps::class.java)
                .getApplicationInfo(pkg, 0, target)
        }.getOrNull() ?: return false
        return info.enabled
    }

    fun status(context: Context, preferences: SharedPreferences, admin: ComponentName, hebrew: Boolean): Status {
        val manager = dpm(context)
        val owner = manager.isDeviceOwnerApp(context.packageName)
        val savedId = preferences.getInt(KEY_USER_ID, -1)
        val secondary = runCatching { manager.getSecondaryUsers(admin) }.getOrDefault(emptyList())
        val recordedHandle = secondary.firstOrNull { userIdOf(it) == savedId }
        var handle = recordedHandle
        var recorded = recordedHandle != null
        var unrecordedSecondary = false
        val current = userIdOf(android.os.Process.myUserHandle())
        var ownerKnown = if (current != 0) {
            runCatching { manager.isProfileOwnerApp(context.packageName) }.getOrNull()
        } else profileOwnerKnown(manager, context, handle, current)
        var recordedManaged = handle != null &&
            preferences.getInt(KEY_MANAGED_USER_ID, -1) == userIdOf(handle)
        if (current == 0 && recordedHandle == null && secondary.isNotEmpty()) {
            // A secondary user exists but our local record is gone
            // (process death between creation and the record write, or
            // cleared data). Reporting "no second space" here orphaned
            // it and let create() make another one. Adopt only the
            // unique user Android proves Manul manages; anything else
            // is reported as existing and blocks creation, entry and
            // deletion, because it might not be ours at all.
            val verified = secondary.filter {
                profileOwnerKnown(manager, context, it, current) == true
            }
            when (orphanDecision(false, secondary.size, verified.size)) {
                OrphanDecision.ADOPT_VERIFIED -> {
                    handle = verified.single()
                    ownerKnown = true
                    recorded = true
                    recordedManaged = true
                    preferences.edit()
                        .putInt(KEY_USER_ID, userIdOf(handle))
                        .putInt(KEY_MANAGED_USER_ID, userIdOf(handle))
                        .commit()
                }
                OrphanDecision.BLOCK_UNRECORDED -> {
                    handle = secondary.first()
                    unrecordedSecondary = true
                    ownerKnown = profileOwnerKnown(manager, context, handle, current)
                }
                OrphanDecision.NONE -> Unit
            }
        }
        val kind = if (unrecordedSecondary) {
            Kind.UNKNOWN
        } else {
            classify(
                exists = handle != null || current != 0,
                profileOwnerKnown = ownerKnown,
                recordedManaged = recordedManaged,
            )
        }
        val target = handle ?: if (current != 0) android.os.Process.myUserHandle() else null
        // Profile-owner proof means Manul is installed there by
        // definition, even if LauncherApps cannot see it from here.
        // createAndManageUser installs the admin package in the new
        // user by definition, and LauncherApps cannot reliably see a
        // secondary (non-profile) user from the primary user. A
        // recorded managed space therefore proves Manul is inside
        // with the return button, even when cross-user lookup fails.
        val manulReady = ownerKnown == true || recordedManaged ||
            (target != null && packageReadyIn(context, "com.manul.lock", target, ownerKnown))
        val homeReady = target != null && packageReadyIn(context, "com.manul.home", target, null)
        val message = when {
            current != 0 -> if (kind == Kind.MANAGED) {
                if (hebrew) "אתה במרחב השני. מנעול מנהלת גם כאן." else "You are in the second space."
            } else if (hebrew) "מרחב שני ישן, מנעול אינה מנהלת כאן. חירום: כיבוי והדלקה."
            else "Old second space. Emergency: restart."
            !owner -> if (hebrew) "מנעול אינה מנהל מערכת, אי אפשר ליצור מרחב שני."
                else "Manul is not Device Owner."
            handle == null -> if (hebrew) "עדיין אין מרחב שני." else "No second space yet."
            unrecordedSecondary -> if (hebrew) {
                "קיים בטלפון משתמש שני שלא נרשם במנעול, ואי אפשר להוכיח שהוא " +
                    "המרחב שלנו. לא ייווצר עוד מרחב, וכניסה או מחיקה ממנעול חסומות " +
                    "כדי לא לגעת במשתמש שאולי אינו שלנו. אם הוא מיותר, אפשר למחוק " +
                    "אותו מהגדרות המשתמשים של הטלפון."
            } else {
                "An unrecorded second user exists and cannot be proven to be " +
                    "Manul's space. No new space will be created, and entry or " +
                    "deletion from Manul is blocked. Remove it in system user " +
                    "settings if it is not needed."
            }
            kind == Kind.MANAGED && manulReady && homeReady ->
                if (hebrew) "מוכן: מנעול ומסך הבית מותקנים במרחב השני, ויש דרך חזרה."
                else "Ready: Manul and Home are installed, with a way back."
            kind == Kind.MANAGED -> if (hebrew) {
                val missing = listOfNotNull(
                    if (!manulReady) "מנעול" else null,
                    if (!homeReady) "מסך הבית" else null,
                ).joinToString(", ")
                "המרחב קיים ומנוהל, מנעול כבר בפנים ויש דרך חזרה. חסר שם: $missing; יותקן מבפנים במעבר."
            } else "Managed space exists. Missing apps inside."
            kind == Kind.LEGACY_UNMANAGED ->
                if (hebrew) "מרחב שני ישן שמנעול לא מנהלת בו. כניסה חסומה כדי שלא תיתקע."
                else "Old unmanaged space. Entry blocked."
            else -> if (hebrew) "אי אפשר לאמת את המרחב השני. כניסה חסומה."
                else "Cannot verify second space. Entry blocked."
        }
        if (current == 0 && owner && kind == Kind.MANAGED) {
            applyStealth(context, admin)
            lockUserSwitchUi(manager, admin)
        }
        val fullMessage = if (managedUnverifiedWarning(kind, ownerKnown == true)) {
            message + if (hebrew) {
                " אזהרה: המערכת לא הוכיחה שמנעול היא המנהלת בפנים; " +
                    "זה ידוע רק מרישום היצירה במכשיר. אם כפתור החזרה לא יעבוד, " +
                    "כיבוי והדלקה מחזירים למרחב הראשון."
            } else {
                " Warning: Android did not prove Manul is the admin inside; " +
                    "this is known only from the local creation record. If the " +
                    "return button fails, restart returns to the first space."
            }
        } else message
        return Status(owner, handle != null || current != 0,
            handle?.let { userIdOf(it) } ?: current, current, kind, fullMessage,
            manulReady, homeReady, profileOwnerVerified = ownerKnown == true,
            recorded = recorded || current != 0)
    }

    /**
     * Official route: installExistingPackage(admin, pkg) only installs
     * into the CALLING user/profile, so the Device Owner in the first
     * space cannot call it for the second. Instead bind, as user, to
     * Manul's device-admin service running inside the managed second
     * space (affiliated profile owner); that service calls the public
     * two-argument API from inside, then we verify from here.
     */
    fun installApps(
        context: Context, preferences: SharedPreferences,
        admin: ComponentName, hebrew: Boolean,
    ): String {
        val manager = dpm(context)
        val current = status(context, preferences, admin, hebrew)
        if (!current.exists || current.kind != Kind.MANAGED) {
            return if (hebrew) "אין מרחב שני מנוהל להתקין בו."
            else "No managed second space to install into."
        }
        if (current.ready) {
            return if (hebrew) "מנעול ומסך הבית כבר מותקנים במרחב השני."
            else "Manul and Manul Home are already installed there."
        }
        ensureAffiliation(manager, admin)
        val target = handleOf(current.userId)
        // The space must start in background and affiliate itself
        // (profile owner onEnabled / process start) before Android
        // allows bindDeviceAdminServiceAsUser. Retry while it starts
        // instead of failing on the first immediate attempt.
        var started = false
        var bound = false
        var attempt = 0
        while (attempt < 15 && !bound) {
            attempt++
            runCatching { manager.startUserInBackground(admin, target) }
            val bindTargets = runCatching { manager.getBindDeviceAdminTargetUsers(admin) }
                .getOrDefault(emptyList())
            if (bindTargets.none { userIdOf(it) == current.userId }) {
                Thread.sleep(2000)
                continue
            }
            val latch = CountDownLatch(1)
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                    bound = true
                    runCatching {
                        val reply = Messenger(Handler(Looper.getMainLooper()) { latch.countDown(); true })
                        val msg = Message.obtain(null, ManulSecondSpaceAdminService.MSG_INSTALL)
                        msg.replyTo = reply
                        Messenger(service).send(msg)
                    }.onFailure { latch.countDown() }
                }
                override fun onServiceDisconnected(name: ComponentName?) { latch.countDown() }
                override fun onBindingDied(name: ComponentName?) { latch.countDown() }
                override fun onNullBinding(name: ComponentName?) { latch.countDown() }
            }
            val intent = Intent(context, ManulSecondSpaceAdminService::class.java)
            started = runCatching {
                manager.bindDeviceAdminServiceAsUser(
                    admin, intent, connection, Context.BIND_AUTO_CREATE, target,
                )
            }.getOrDefault(false)
            if (started) latch.await(20, TimeUnit.SECONDS)
            runCatching { context.unbindService(connection) }
            if (!bound) Thread.sleep(2000)
        }
        // Verify for real, with a short settle loop.
        var after = status(context, preferences, admin, hebrew)
        var tries = 0
        while (!after.ready && tries < 6) {
            Thread.sleep(500)
            after = status(context, preferences, admin, hebrew)
            tries++
        }
        return when {
            after.ready -> if (hebrew) "מנעול ומסך הבית הותקנו במרחב השני. אפשר לעבור."
                else "Manul and Manul Home are installed. You can switch."
            !started || !bound -> if (hebrew)
                "מבחוץ המערכת לא חיברה את מנעול שבתוך המרחב. אשר את הסיסמה ועבור פנימה; מנעול כבר מנהלת שם ויש כפתור חזרה, וההתקנה תיעשה מבפנים."
                else "Could not reach Manul inside from outside. Confirm the password and enter; install runs from inside, with a return button."
            else -> if (hebrew)
                "עדיין חסר במרחב השני: ${after.missingNames(true).joinToString(", ")}. אשר את הסיסמה ועבור פנימה להתקנה מבפנים; יש דרך חזרה."
                else "Still missing: ${after.missingNames(false).joinToString(", ")}. Enter to install from inside."
        }
    }

    fun create(
        context: Context,
        preferences: SharedPreferences,
        admin: ComponentName,
        hebrew: Boolean,
    ): String {
        val manager = dpm(context)
        if (!manager.isDeviceOwnerApp(context.packageName)) {
            return if (hebrew) "אי אפשר: מנעול אינה מנהל מערכת במכשיר הזה."
            else "Cannot: Manul is not Device Owner."
        }
        val existing = status(context, preferences, admin, hebrew)
        if (existing.exists) {
            return if (hebrew) "המרחב השני כבר קיים, לא נוצר עוד אחד."
            else "Second space already exists."
        }
        return try {
            // Managed user only: Manul automatically becomes the profile
            // owner (admin) inside the second space too. There is no
            // unmanaged fallback: a plain second user is exactly the
            // trap with no admin and no exit, so if the manufacturer
            // blocks a managed user, nothing is created at all.
            val extras = PersistableBundle().apply { putString("affiliation_id", AFFILIATION_ID) }
            val handle: UserHandle = withAddUserTemporarilyAllowed(manager, admin) {
                runCatching {
                    manager.createAndManageUser(admin, NEUTRAL_NAME, admin, extras, 0)
                }.getOrNull()
            }
                ?: return if (hebrew) {
                    "היצרן חסם יצירת מרחב שני מנוהל במכשיר הזה, ולכן לא נוצר שום " +
                        "מרחב. לא נמחק ולא שונה שום דבר."
                } else {
                    "The manufacturer blocked a managed second space, so none was created."
                }
            // Synchronous commit, not apply: process death between
            // creation and an async flush orphaned the new space.
            // If even this fails, status() re-adopts the space from
            // Android's profile-owner proof instead of creating another.
            preferences.edit()
                .putInt(KEY_USER_ID, userIdOf(handle))
                .putInt(KEY_MANAGED_USER_ID, userIdOf(handle))
                .commit()
            ensureAffiliation(manager, admin)
            applyStealth(context, admin)
            lockUserSwitchUi(manager, admin)
            runCatching { manager.startUserInBackground(admin, handle) }
            val installed = installApps(context, preferences, admin, hebrew)
            if (hebrew) "נוצר מרחב שני. $installed" else "Second space created. $installed"
        } catch (failure: Exception) {
            if (hebrew) {
                "היצרן או המערכת חסמו יצירת מרחב שני: ${failure.localizedMessage.orEmpty()}. " +
                    "לא נמחק ולא שונה שום דבר."
            } else "Blocked: ${failure.localizedMessage.orEmpty()}"
        }
    }

    fun switchTo(
        context: Context,
        preferences: SharedPreferences,
        admin: ComponentName,
        hebrew: Boolean,
    ): String {
        val manager = dpm(context)
        val current = status(context, preferences, admin, hebrew)
        if (!current.exists) {
            return if (hebrew) "אין עדיין מרחב שני לעבור אליו." else "No second space yet."
        }
        if (!entryAllowed(current.kind)) {
            return if (hebrew) {
                "הכניסה חסומה: זה מרחב שני ישן או לא מאומת שבו מנעול אינה המנהלת, " +
                    "וכניסה עלולה להשאיר אותך בלי יציאה מתוך מנעול. הנתונים שם לא " +
                    "נגענו בהם; אפשר להשאיר אותו ככה או למחוק וליצור מחדש מנוהל " +
                    "באישור מפורש."
            } else {
                "Entry blocked: Manul is not the verified admin of this space, so " +
                    "entering could leave you without an exit in Manul. Its data is untouched."
            }
        }
        // Managed space: Manul is profile owner inside by definition,
        // so the return button exists there. Entering is the repair
        // path when the maker blocks background start / cross-user
        // bind: affiliation + Home install run from inside on start.
        if (!current.ready) {
            runCatching { installApps(context, preferences, admin, hebrew) }
        }
        ensureAffiliation(manager, admin)
        applyStealth(context, admin)
        lockUserSwitchUi(manager, admin)
        runCatching { manager.startUserInBackground(admin, handleOf(0)) }
        return try {
            val ok = manager.switchUser(admin, handleOf(current.userId))
            if (ok) {
                if (hebrew) "עוברים למרחב השני. חזרה רק מכפתור החזרה במנעול שם, ישירות לכאן."
                else "Switching. Return only via Manul's return button inside."
            } else if (hebrew) {
                "המערכת חסמה את המעבר, ונשארת במרחב הראשון. שום דבר לא שונה."
            } else "Switch blocked; you stayed in the first space."
        } catch (failure: Exception) {
            if (hebrew) "המעבר נחסם: ${failure.localizedMessage.orEmpty()}"
            else "Switch blocked: ${failure.localizedMessage.orEmpty()}"
        }
    }

    /**
     * Called from inside the managed space (process start and the
     * in-space card): affiliate, then install Manul + Home into this
     * user, where installExistingPackage is allowed. Verifies Home
     * locally, where package lookup is reliable.
     */
    fun repairInside(context: Context, admin: ComponentName, hebrew: Boolean): String {
        val manager = dpm(context)
        if (!runCatching { manager.isProfileOwnerApp(context.packageName) }.getOrDefault(false)) {
            return if (hebrew) "מנעול אינה מנהלת במרחב הזה, אי אפשר להתקין מבפנים."
            else "Manul is not the admin in this space."
        }
        ensureAffiliation(manager, admin)
        val lockOk = runCatching { manager.installExistingPackage(admin, "com.manul.lock") }
            .getOrDefault(false)
        val homeOk = runCatching { manager.installExistingPackage(admin, "com.manul.home") }
            .getOrDefault(false)
        runCatching {
            context.packageManager.setApplicationEnabledSetting(
                "com.manul.home",
                android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                android.content.pm.PackageManager.DONT_KILL_APP,
            )
        }
        val homeInstalled = runCatching {
            context.packageManager.getApplicationInfo("com.manul.home", 0).enabled
        }.getOrDefault(false)
        return when {
            homeInstalled -> if (hebrew)
                "מנעול ומסך הבית מותקנים במרחב השני. חזרה בכפתור החזרה למרחב הראשון."
            else "Manul and Home are installed in the second space."
            homeOk || lockOk -> if (hebrew)
                "ההתקנה מבפנים בוצעה, מסך הבית עוד לא נראה מופעל. נסה שוב או חזור בכפתור החזרה."
            else "Install ran from inside; Home is not visible yet."
            else -> if (hebrew)
                "ההתקנה מבפנים נחסמה על ידי המערכת. כפתור החזרה למרחב הראשון עדיין כאן."
            else "Install from inside was blocked. The return button is still here."
        }
    }

    fun switchBack(
        context: Context,
        admin: ComponentName,
        hebrew: Boolean,
    ): String {
        val manager = dpm(context)
        if (!manager.isDeviceOwnerApp(context.packageName)) {
            val profileOwner = runCatching {
                manager.isProfileOwnerApp(context.packageName)
            }.getOrDefault(false)
            var resultCode = -1
            var failure: String? = null
            var affiliated: Boolean? = null
            if (profileOwner) {
                // Clear anything that can block the return path first:
                // a user-switch restriction set from the first space and
                // a disabled logout both block logoutUser() on makers.
                runCatching {
                    manager.clearUserRestriction(admin, UserManager.DISALLOW_USER_SWITCH)
                }
                runCatching { manager.setLogoutEnabled(admin, true) }
                ensureAffiliation(manager, admin)
                affiliated = runCatching { manager.isAffiliatedUser() }.getOrNull()
                repeat(3) { attempt ->
                    val outcome = runCatching { manager.logoutUser(admin) }
                    resultCode = outcome.getOrDefault(-1)
                    failure = outcome.exceptionOrNull()?.let {
                        it.javaClass.simpleName + ": " + it.localizedMessage.orEmpty()
                    }
                    if (resultCode == UserManager.USER_OPERATION_SUCCESS) {
                        return if (hebrew) "יוצאים מהמרחב השני וחוזרים למרחב הראשון."
                        else "Logging out of the second space back to the first."
                    }
                    if (attempt < 2) Thread.sleep(700)
                }
            }
            // Safe fallback, always available: open the system user
            // settings so a manual switch back is possible. Exit safety
            // outranks hiding the second space.
            val openedSettings = runCatching {
                context.startActivity(
                    Intent("android.settings.USER_SETTINGS")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                true
            }.getOrDefault(false)
            val detail = when {
                !profileOwner -> if (hebrew) "מנעול אינה מנהלת במרחב הזה" else "Manul is not admin here"
                affiliated == false -> if (hebrew) "המרחב לא מחובר למרחב הראשון" else "space is not affiliated"
                failure != null -> failure.orEmpty()
                else -> "logoutUser=$resultCode"
            }
            return if (hebrew) {
                "היציאה הישירה נכשלה ($detail). " +
                    if (openedSettings) {
                        "פתחתי את הגדרות המשתמשים של הטלפון: בחר שם את המשתמש הראשון כדי לחזור. " +
                            "כפתור החזרה כאן נשאר תמיד, ובחירום כיבוי והדלקה מחזירים למרחב הראשון."
                    } else {
                        "נסה שוב את כפתור החזרה; בחירום, כיבוי והדלקה מחזירים למרחב הראשון."
                    }
            } else {
                "Direct exit failed ($detail). " +
                    if (openedSettings) "Opened system user settings: pick the first user to return."
                    else "Try the return button again; in an emergency, restart."
            }
        }
        return try {
            val ok = manager.switchUser(admin, null)
            if (ok) {
                if (hebrew) "חוזרים למשתמש הראשי." else "Returning to the primary user."
            } else if (hebrew) {
                "החזרה הישירה נחסמה כאן. בחירום, כיבוי והדלקה מחזירים למרחב הראשון."
            } else "Direct return blocked. In an emergency, restart the phone."
        } catch (failure: Exception) {
            if (hebrew) "החזרה הישירה נכשלה: ${failure.localizedMessage.orEmpty()}"
            else "Direct return failed: ${failure.localizedMessage.orEmpty()}"
        }
    }

    /** Only called after an explicit in-app confirmation. */
    fun delete(
        context: Context,
        preferences: SharedPreferences,
        admin: ComponentName,
        hebrew: Boolean,
    ): String {
        val manager = dpm(context)
        val current = status(context, preferences, admin, hebrew)
        if (!current.exists) {
            clearPassword(preferences.edit()).commit()
            return if (hebrew) "אין מרחב שני למחוק." else "No second space to delete."
        }
        if (!current.recorded) {
            // Unrecorded secondary user that Android did not prove is
            // ours: never delete what might be someone else's user.
            return if (hebrew) {
                "המשתמש השני לא נרשם במנעול ואי אפשר להוכיח שהוא שלנו, " +
                    "לכן מנעול לא מוחקת אותו. אם הוא מיותר, מחק אותו " +
                    "מהגדרות המשתמשים של הטלפון."
            } else {
                "This second user is unrecorded and cannot be proven to " +
                    "be Manul's, so Manul will not delete it. Remove it in " +
                    "system user settings if it is not needed."
            }
        }
        return try {
            val ok = manager.removeUser(admin, handleOf(current.userId))
            if (ok) {
                clearPassword(
                    preferences.edit().remove(KEY_USER_ID).remove(KEY_MANAGED_USER_ID),
                ).commit()
                unlockUserSwitchUi(manager, admin)
                if (hebrew) "המרחב השני נמחק עם כל הנתונים שלו."
                else "Second space deleted with all its data."
            } else if (hebrew) {
                "המחיקה נחסמה על ידי המערכת; שום דבר לא נמחק."
            } else "Deletion blocked; nothing was deleted."
        } catch (failure: Exception) {
            if (hebrew) "המחיקה נחסמה: ${failure.localizedMessage.orEmpty()}; שום דבר לא נמחק."
            else "Deletion blocked; nothing was deleted."
        }
    }

    /**
     * Only called after an explicit in-app confirmation that names the
     * data loss. Deletes the old (legacy or unverified) space and only
     * then creates a fresh managed one. If deletion is blocked, nothing
     * is created and the old space stays exactly as it was.
     */
    fun deleteAndRecreateManaged(
        context: Context,
        preferences: SharedPreferences,
        admin: ComponentName,
        hebrew: Boolean,
    ): String {
        val deleted = delete(context, preferences, admin, hebrew)
        if (status(context, preferences, admin, hebrew).exists) {
            return if (hebrew) {
                "$deleted המרחב הישן עדיין קיים, ולכן לא נוצר מרחב חדש."
            } else "$deleted The old space still exists, so no new space was created."
        }
        val created = create(context, preferences, admin, hebrew)
        return if (hebrew) "$deleted $created" else "$deleted $created"
    }
}
