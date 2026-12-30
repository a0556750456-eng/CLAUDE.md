package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.UserHandle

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
            profileOwnerKnown == true || recordedManaged -> Kind.MANAGED
            profileOwnerKnown == false -> Kind.LEGACY_UNMANAGED
            else -> Kind.UNKNOWN
        }

    fun entryAllowed(kind: Kind): Boolean = kind == Kind.MANAGED

    data class Status(
        val deviceOwner: Boolean,
        val exists: Boolean,
        val userId: Int,
        val currentUserId: Int,
        val kind: Kind,
        val message: String,
    )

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
        runCatching { manager.setAffiliationIds(admin, setOf(AFFILIATION_ID)) }
    }

    private fun installInto(
        manager: DevicePolicyManager,
        admin: ComponentName,
        pkg: String,
        target: UserHandle,
    ): Boolean = runCatching {
        // installExistingPackage signatures differ across SDKs; try the
        // per-user form first, then the plain form.
        runCatching {
            manager.javaClass.getMethod(
                "installExistingPackage",
                ComponentName::class.java, String::class.java, UserHandle::class.java,
            ).invoke(manager, admin, pkg, target) as Boolean
        }.getOrElse {
            manager.javaClass.getMethod(
                "installExistingPackage",
                ComponentName::class.java, String::class.java,
            ).invoke(manager, admin, pkg) as Boolean
        }
    }.getOrDefault(false)

    fun status(context: Context, preferences: SharedPreferences, admin: ComponentName, hebrew: Boolean): Status {
        val manager = dpm(context)
        val owner = manager.isDeviceOwnerApp(context.packageName)
        val savedId = preferences.getInt(KEY_USER_ID, -1)
        val secondary = runCatching { manager.getSecondaryUsers(admin) }.getOrDefault(emptyList())
        val handle = secondary.firstOrNull { userIdOf(it) == savedId }
            ?: secondary.firstOrNull()
        val current = userIdOf(android.os.Process.myUserHandle())
        val kind = classify(
            exists = handle != null || current != 0,
            // Inside the space, getSecondaryUsers may not answer; whether
            // Manul is the admin here is directly checkable instead.
            profileOwnerKnown = if (current != 0) {
                runCatching { manager.isProfileOwnerApp(context.packageName) }.getOrNull()
            } else {
                profileOwnerKnown(manager, context, handle, current)
            },
            recordedManaged = handle != null &&
                preferences.getInt(KEY_MANAGED_USER_ID, -1) == userIdOf(handle),
        )
        val storageLine = runCatching {
            val stat = android.os.StatFs(android.os.Environment.getDataDirectory().path)
            val totalGb = stat.totalBytes / 1_000_000_000.0
            val freeGb = stat.availableBytes / 1_000_000_000.0
            val secondBytes = handle?.let { h ->
                runCatching {
                    val stats = context.getSystemService(
                        android.app.usage.StorageStatsManager::class.java,
                    )
                    stats.queryStatsForUser(
                        android.os.storage.StorageManager.UUID_DEFAULT, h,
                    ).dataBytes
                }.getOrNull()
            }
            if (hebrew) {
                "אחסון המכשיר: %.0fGB, פנוי %.1fGB.".format(totalGb, freeGb) +
                    (secondBytes?.let {
                        " המרחב השני תופס %.1fGB מתוך זה.".format(it / 1_000_000_000.0)
                    } ?: "") +
                    " כמו בשיאומי האחסון משותף ולא מזויף: הקבצים במרחב השני נספרים " +
                    "בתפוסה הכוללת, אבל בלי קיצור דרך ובלי שם שמגלה אותם; " +
                    "בהגדרות המערכת הם עלולים להופיע כמשתמש אחר."
            } else {
                "Storage: %.0fGB total, %.1fGB free. Shared, never faked.".format(totalGb, freeGb)
            }
        }.getOrDefault("")
        val message = when {
            current != 0 -> if (kind == Kind.MANAGED) {
                if (hebrew) {
                    "אתה עכשיו במרחב השני, ומנעול היא המנהלת גם כאן. חזרה בטוחה: " +
                        "הכפתור כאן למטה, או אייקון המשתמש בתריס/במסך הנעילה. " +
                        "כיבוי והדלקה גם מחזירים למרחב הראשון."
                } else "You are in the second space and Manul manages it. Use the return button below."
            } else if (hebrew) {
                "אתה עכשיו במרחב שני ישן שבו מנעול אינה המנהלת, ולכן אין כאן יציאה " +
                    "מתוך מנעול. חזרה: אייקון המשתמש בתריס או במסך הנעילה ובחירת " +
                    "המשתמש הראשון, או כיבוי והדלקה של הטלפון."
            } else {
                "Old second space where Manul is not the admin. Return via the system " +
                    "user icon or by restarting the phone."
            }
            !owner -> if (hebrew) {
                "מנעול אינה מנהל מערכת, ולכן אי אפשר ליצור מרחב שני אמיתי. " +
                    "אחרי הפעלת מנהל מערכת אפשר ליצור כאן."
            } else "Manul is not Device Owner, so a real second space cannot be created."
            handle == null -> if (hebrew) {
                "עדיין אין מרחב שני. יצירה תוסיף משתמש שני אמיתי ונפרד לגמרי: " +
                    "אפליקציות, חשבונות וקבצים נפרדים. בחוץ הוא ייראה כמשתמש רגיל."
            } else "No second space yet."
            kind == Kind.MANAGED -> if (hebrew) {
                "המרחב השני קיים ומנוהל: מנעול היא המנהלת גם בתוכו, ויש כפתור חזרה. " +
                    "מעבר אליו מחליף משתמש במערכת, בלי שום סימן שזה מרחב שני."
            } else "Second space exists and is managed by Manul, with a return button."
            kind == Kind.LEGACY_UNMANAGED -> if (hebrew) {
                "נמצא מרחב שני ישן שנוצר לפני שמנעול הייתה המנהלת בתוכו. אי אפשר " +
                    "להפוך אותו למנוהל במקום אחרי שכבר נכנסו אליו, ולכן הכניסה אליו " +
                    "דרך מנעול חסומה כדי שלא תיתקע שוב בלי יציאה. לא נגענו בנתונים " +
                    "שם. אפשר להשאיר אותו ככה בלי להיכנס דרך מנעול, או למחוק אותו " +
                    "וליצור מחדש מרחב מנוהל — רק באישור מפורש שלך, וכל האפליקציות, " +
                    "החשבונות והקבצים שבמרחב הישן יימחקו."
            } else {
                "An old second space exists where Manul is not the admin. It cannot be " +
                    "converted in place, entry through Manul is blocked, and its data is " +
                    "untouched. Delete-and-recreate is offered only with explicit " +
                    "confirmation and deletes everything in the old space."
            }
            else -> if (hebrew) {
                "נמצא מרחב שני, אבל אי אפשר לאמת שמנעול היא המנהלת בתוכו, ולכן " +
                    "הכניסה אליו דרך מנעול חסומה כדי שלא תיתקע בלי יציאה. לא נגענו " +
                    "בנתונים שם. אפשר להשאיר אותו ככה, או למחוק וליצור מחדש מרחב " +
                    "מנוהל — רק באישור מפורש שלך, וכל מה שבמרחב הישן יימחק."
            } else {
                "A second space exists but Manul's admin state inside it cannot be " +
                    "verified, so entry through Manul is blocked and its data is untouched."
            }
        }
        return Status(owner, handle != null, handle?.let { userIdOf(it) } ?: -1, current, kind, message + "\n" + storageLine)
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
            val extras = Bundle().apply { putString("affiliation_id", AFFILIATION_ID) }
            val handle: UserHandle = runCatching {
                manager.createAndManageUser(admin, NEUTRAL_NAME, admin, extras, 0)
            }.getOrNull()
                ?: return if (hebrew) {
                    "היצרן חסם יצירת מרחב שני מנוהל במכשיר הזה, ולכן לא נוצר שום " +
                        "מרחב. לא נמחק ולא שונה שום דבר."
                } else {
                    "The manufacturer blocked a managed second space, so none was created."
                }
            preferences.edit()
                .putInt(KEY_USER_ID, userIdOf(handle))
                .putInt(KEY_MANAGED_USER_ID, userIdOf(handle))
                .apply()
            ensureAffiliation(manager, admin)
            runCatching { manager.setLogoutEnabled(admin, true) }
            // Bring Manul + Manul Home into the new user when possible, so
            // the space is manageable from inside too. Failure here does
            // not undo the user; it is reported exactly.
            val installed = listOf("com.manul.lock", "com.manul.home").map { pkg ->
                pkg to installInto(manager, admin, pkg, handle)
            }
            runCatching { manager.startUserInBackground(admin, handle) }
            val ok = installed.filter { it.second }.map { it.first }
            if (hebrew) {
                "נוצר מרחב שני אמיתי. " +
                    if (ok.isEmpty()) {
                        "מנעול ומסך הבית לא הותקנו שם אוטומטית; אפשר להתקין אותם שם ידנית."
                    } else {
                        "הותקנו שם: ${ok.joinToString()}. בהגדרה הראשונית שם בוחרים סיסמה כרגיל."
                    }
            } else "Second space created. Installed there: ${ok.joinToString()}."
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
        // Never enter a space without Manul + Manul Home inside it:
        // that is how a user gets trapped with no way back in Manul.
        val installed = listOf("com.manul.lock", "com.manul.home").map { pkg ->
            pkg to installInto(manager, admin, pkg, handleOf(current.userId))
        }
        if (installed.any { !it.second }) {
            return if (hebrew) {
                "הכניסה נחסמה לבטיחות: מנעול ומסך הבית לא הותקנו במרחב השני " +
                    "(${installed.filter { !it.second }.joinToString { it.first }}), " +
                    "ולכן לא נכנסים לשם בלי דרך חזרה בתוך מנעול."
            } else "Entry blocked: Manul/Home are not installed in the second space."
        }
        ensureAffiliation(manager, admin)
        runCatching { manager.setLogoutEnabled(admin, true) }
        runCatching { manager.startUserInBackground(admin, handleOf(0)) }
        return try {
            val ok = manager.switchUser(admin, handleOf(current.userId))
            if (ok) {
                if (hebrew) "עוברים למרחב השני. חזרה: אייקון המשתמש בתריס או במסך הנעילה, כמו מעבר משתמש רגיל."
                else "Switching. Return via the system user icon."
            } else if (hebrew) {
                "המערכת חסמה את המעבר. אפשר לעבור דרך אייקון המשתמש בתריס."
            } else "Switch blocked; use the system user icon."
        } catch (failure: Exception) {
            if (hebrew) "המעבר נחסם: ${failure.localizedMessage.orEmpty()}"
            else "Switch blocked: ${failure.localizedMessage.orEmpty()}"
        }
    }

    fun switchBack(
        context: Context,
        admin: ComponentName,
        hebrew: Boolean,
    ): String {
        val manager = dpm(context)
        if (!manager.isDeviceOwnerApp(context.packageName)) {
            // Official exit: profile owner of an affiliated secondary
            // user can logoutUser() back to primary when the Device
            // Owner enabled logout (we enable it before every entry).
            // In a legacy space Manul is not the admin, so logout cannot
            // work there and we go straight to the system switcher.
            val loggedOut = if (runCatching {
                    manager.isProfileOwnerApp(context.packageName)
                }.getOrDefault(false)
            ) {
                ensureAffiliation(manager, admin)
                runCatching { manager.logoutUser(admin) }.getOrDefault(-1) == 0
            } else {
                false
            }
            if (loggedOut) {
                return if (hebrew) "יוצאים מהמרחב השני וחוזרים למרחב הראשון."
                else "Logging out of the second space back to the first."
            }
            // Inside the second space Manul is profile owner, not Device
            // Owner, so it cannot switch users itself. Open the system
            // user switcher directly instead of leaving the user stuck.
            val opened = listOf(
                android.content.Intent("android.settings.USER_SETTINGS"),
                android.content.Intent(android.provider.Settings.ACTION_SETTINGS),
            ).any { intent ->
                runCatching {
                    context.startActivity(
                        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                    true
                }.getOrDefault(false)
            }
            return if (hebrew) {
                if (opened) {
                    "נפתח מעבר המשתמשים של המערכת: בחר את המשתמש הראשון כדי לחזור. " +
                        "גם אייקון המשתמש בתריס או במסך הנעילה מחזיר, וכיבוי והדלקה תמיד מחזירים לראשון."
                } else {
                    "חזרה: אייקון המשתמש בתריס או במסך הנעילה, ובחירת המשתמש הראשון. " +
                        "כיבוי והדלקה תמיד מחזירים למרחב הראשון."
                }
            } else "Choose the primary user in the system user switcher."
        }
        return try {
            // null target = primary user.
            val ok = manager.switchUser(admin, null)
            if (ok) {
                if (hebrew) "חוזרים למשתמש הראשי." else "Returning to the primary user."
            } else if (hebrew) {
                "החזרה נחסמה כאן. חוזרים דרך אייקון המשתמש בתריס או במסך הנעילה."
            } else "Use the system user icon to return."
        } catch (failure: Exception) {
            if (hebrew) "חוזרים דרך אייקון המשתמש בתריס או במסך הנעילה."
            else "Use the system user icon to return."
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
            return if (hebrew) "אין מרחב שני למחוק." else "No second space to delete."
        }
        return try {
            val ok = manager.removeUser(admin, handleOf(current.userId))
            if (ok) {
                preferences.edit().remove(KEY_USER_ID).remove(KEY_MANAGED_USER_ID).apply()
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
