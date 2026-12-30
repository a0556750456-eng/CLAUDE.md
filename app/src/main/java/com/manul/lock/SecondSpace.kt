package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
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
    // Neutral on purpose: shown by the system, must not say "second space".
    private const val NEUTRAL_NAME = "משתמש"

    data class Status(
        val deviceOwner: Boolean,
        val exists: Boolean,
        val userId: Int,
        val currentUserId: Int,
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
            current != 0 -> if (hebrew) {
                "אתה עכשיו במרחב השני. חזרה בטוחה: הכפתור כאן למטה פותח את " +
                    "מעבר המשתמשים של המערכת, או אייקון המשתמש בתריס/במסך הנעילה. " +
                    "כיבוי והדלקה גם מחזירים למרחב הראשון."
            } else "You are in the second space. Use the return button below."
            !owner -> if (hebrew) {
                "מנעול אינה מנהל מערכת, ולכן אי אפשר ליצור מרחב שני אמיתי. " +
                    "אחרי הפעלת מנהל מערכת אפשר ליצור כאן."
            } else "Manul is not Device Owner, so a real second space cannot be created."
            handle == null -> if (hebrew) {
                "עדיין אין מרחב שני. יצירה תוסיף משתמש שני אמיתי ונפרד לגמרי: " +
                    "אפליקציות, חשבונות וקבצים נפרדים. בחוץ הוא ייראה כמשתמש רגיל."
            } else "No second space yet."
            else -> if (hebrew) {
                "המרחב השני קיים ומוכן. מעבר אליו מחליף משתמש במערכת; " +
                    "חזרה באותה דרך רגילה, בלי שום סימן שזה מרחב שני."
            } else "Second space exists and is ready."
        }
        return Status(owner, handle != null, handle?.let { userIdOf(it) } ?: -1, current, message + "\n" + storageLine)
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
            // Managed user: Manul automatically becomes the profile
            // owner (admin) inside the second space too, so Manul there
            // is not a plain app with no powers.
            val handle: UserHandle? = runCatching {
                manager.createAndManageUser(admin, NEUTRAL_NAME, admin, null, 0)
            }.getOrNull() ?: runCatching {
                manager.javaClass
                    .getMethod("createUser", ComponentName::class.java, String::class.java)
                    .invoke(manager, admin, NEUTRAL_NAME) as? UserHandle
            }.getOrNull()
                ?: return if (hebrew) {
                    "היצרן חסם יצירת משתמש שני במכשיר הזה. לא נמחק ולא שונה שום דבר."
                } else "The manufacturer blocked creating a second user."
            preferences.edit().putInt(KEY_USER_ID, userIdOf(handle)).apply()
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
            // Official exit: profile owner of a secondary user can
            // logoutUser() back to primary when the Device Owner enabled
            // logout (we enable it before every entry).
            val loggedOut = runCatching { manager.logoutUser(admin) }.getOrDefault(-1) == 0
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
                preferences.edit().remove(KEY_USER_ID).apply()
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
}
