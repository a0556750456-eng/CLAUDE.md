package com.manul.lock

import android.app.Application
import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.pm.PackageManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Process
import android.os.UserManager
import android.util.Log
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.Dispatchers
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean

@Entity(tableName = "setup_checks")
data class SetupCheck(
    @PrimaryKey val id: String,
    val granted: Boolean,
    val checkedAtMillis: Long,
)

@Dao
interface SetupCheckDao {
    @Upsert
    suspend fun saveAll(checks: List<SetupCheck>)

    @Query("SELECT * FROM setup_checks")
    fun observeAll(): Flow<List<SetupCheck>>
}

@Entity(
    tableName = "logs",
    indices = [Index(value = ["timestampMillis"])],
)
data class LogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMillis: Long,
    val severity: String,
    val description: String,
)

@Entity(
    tableName = "dns_traffic_logs",
    indices = [Index(value = ["timestampMillis"])],
)
data class DnsTrafficLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMillis: Long,
    val packageName: String,
    val domain: String,
    val action: String,
)

@Dao
interface DnsTrafficLogDao {
    @Insert
    suspend fun insert(entry: DnsTrafficLogEntity)

    @Query("SELECT * FROM dns_traffic_logs ORDER BY timestampMillis DESC, id DESC LIMIT 100")
    fun observeRecent(): Flow<List<DnsTrafficLogEntity>>

    @Query("DELETE FROM dns_traffic_logs WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM dns_traffic_logs")
    suspend fun clear()

    @Query("DELETE FROM dns_traffic_logs WHERE timestampMillis < :cutoffMillis")
    suspend fun deleteOlderThan(cutoffMillis: Long)
}

@Dao
interface LogDao {
    @Insert
    suspend fun insert(entry: LogEntity)

    // Bounded: an unbounded observeAll re-emits (and the logs screen
    // recomposes) the whole history on every new entry.
    @Query("SELECT * FROM logs ORDER BY timestampMillis DESC, id DESC LIMIT 500")
    fun observeAll(): Flow<List<LogEntity>>

    @Query(
        "DELETE FROM logs WHERE id NOT IN " +
            "(SELECT id FROM logs ORDER BY timestampMillis DESC, id DESC LIMIT 1000)",
    )
    suspend fun pruneToNewest()

    @Query("DELETE FROM logs")
    suspend fun clear()
}

@Entity(tableName = "ignored_updates")
data class IgnoredUpdate(
    @PrimaryKey val packageName: String,
    val ignoredAtMillis: Long,
)

@Dao
interface IgnoredUpdateDao {
    @Query("SELECT * FROM ignored_updates ORDER BY packageName COLLATE NOCASE")
    fun observeAll(): Flow<List<IgnoredUpdate>>

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun ignore(update: IgnoredUpdate)

    @Query("DELETE FROM ignored_updates WHERE packageName = :packageName")
    suspend fun unignore(packageName: String)
}

@Database(
    entities = [
        SetupCheck::class, LogEntity::class, IgnoredUpdate::class,
        DnsTrafficLogEntity::class,
        WeeklyScheduleEntity::class, WeeklyScheduleRangeEntity::class, WeeklyScheduleAppEntity::class,
        AutomationPresetEntity::class, DailyQuotaEntity::class, GeofenceZoneEntity::class,
    ],
    version = 12,
    exportSchema = false,
)
abstract class ManulDatabase : RoomDatabase() {
    abstract fun setupCheckDao(): SetupCheckDao
    abstract fun logDao(): LogDao
    abstract fun dnsTrafficLogDao(): DnsTrafficLogDao
    abstract fun ignoredUpdateDao(): IgnoredUpdateDao
    abstract fun weeklyScheduleDao(): WeeklyScheduleDao
    abstract fun automationPresetDao(): AutomationPresetDao
    abstract fun dailyQuotaDao(): DailyQuotaDao
    abstract fun geofenceZoneDao(): GeofenceZoneDao
}

class ManulApplication : Application() {
    private val loggingScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, error ->
            android.util.Log.e("ManulLogs", "Could not persist an event log entry", error)
        },
    )

    override fun onCreate() {
        super.onCreate()
        val processName = (getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager)
            .runningAppProcesses?.firstOrNull { it.pid == Process.myPid() }?.processName
        if (processName == "$packageName:crash") return

        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        val handlingCrash = AtomicBoolean(false)
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            if (handlingCrash.compareAndSet(false, true)) {
                // Queue a sanitized report first (consent-gated, local
                // only); it is sent on a later start with connectivity.
                ErrorReporting.enqueueCrash(this, error)
                try {
                    val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
                    openFileOutput(CRASH_FILE, MODE_PRIVATE).bufferedWriter().use { writer ->
                        writer.write(trace)
                    }
                } catch (writeError: Throwable) {
                    Log.e("ManulCrash", "Could not write crash trace", writeError)
                }
                try {
                    startActivity(
                        Intent(this, CrashFallbackActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                    )
                } catch (launchError: Throwable) {
                    Log.e("ManulCrash", "Could not launch crash fallback", launchError)
                }
            }
            previousHandler?.uncaughtException(thread, error)
            Process.killProcess(Process.myPid())
            kotlin.system.exitProcess(10)
        }
        // Managed second space: as profile owner here, affiliate with
        // the device owner and install Manul Home from inside. Without
        // affiliation, cross-user bind/install are blocked by Android.
        // Runs before the unlock check so a background-started space
        // can affiliate as soon as its process starts.
        runCatching {
            val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            if (dpm.isProfileOwnerApp(packageName) && !dpm.isDeviceOwnerApp(packageName)) {
                val admin = manulAdminComponent(this)
                val ids = runCatching { dpm.getAffiliationIds(admin) }.getOrDefault(emptySet())
                dpm.setAffiliationIds(admin, ids + "manul-second-space-affiliation-v1")
                runCatching { dpm.installExistingPackage(admin, "com.manul.lock") }
                runCatching { dpm.installExistingPackage(admin, "com.manul.home") }
            }
        }
        if (!(getSystemService(Context.USER_SERVICE) as UserManager).isUserUnlocked) return

        // Bluetooth pairing approval inside the launcher: Lock Task
        // hides Android's pairing notification, so Manul intercepts
        // the request only while a launcher mode is active and shows
        // its own approval card there. Other notifications stay off.
        runCatching { BluetoothPairingApprovalCenter.start(this) }
            .onFailure { Log.w("ManulBluetooth", "Could not start pairing receiver", it) }

        // Event-driven auto-rotate block: if another surface turns
        // rotation back on while Manul's protection is desired, turn it
        // off again. No polling or resident work beyond the observer.
        runCatching { AutoRotateBlock.startObserving(this, securePreferences) }
            .onFailure { Log.w("AutoRotateBlock", "Could not start rotation observer", it) }

        loggingScope.launch {
            // A Play install stuck on "pending" is often Manul's own
            // doing: an older schedule/quota/zone suspended or hid the
            // store (it was not essential then), or the Settings-list
            // disable layer stuck. Heal the whole install chain on
            // every start, unless the user explicitly turned on the
            // Play Store disable/hide switches.
            runCatching { healPlayInstallChain() }
                .onFailure { Log.w("PlayHeal", "Play install chain heal failed", it) }
        }

        loggingScope.launch {
            // Automatic VPN-settings lock follows filtering state on
            // every app start too, not only on tunnel start/stop: an
            // install that updated with filtering already on (tunnel
            // kept by Always-on, service never restarted) still gets
            // DISALLOW_CONFIG_VPN, and one with filtering off releases
            // only the filtering source's claim, restoring any
            // pre-existing manual/external lock exactly.
            runCatching {
                SettingPolicyEnforcementManager.setVpnFilteringRestriction(
                    this@ManulApplication,
                    ManulVpnLockSupport.tunnelWanted(securePreferences),
                )
            }.onFailure { Log.w("VpnConfigLock", "VPN config lock sync failed", it) }
        }

        loggingScope.launch {
            // Hidden apps from older versions (or before an OEM update
            // started listing them) get the Settings-list layer too.
            runCatching { reapplyHiddenSettingsLayer(this@ManulApplication) }
                .onFailure { Log.w("HiddenSettings", "Hidden settings layer reapply failed", it) }
        }

        loggingScope.launch {
            // Device/Profile Owner can silently grant Manul's declared
            // runtime permissions; do it on startup so enabling device
            // management is enough for those. Special access and roles
            // still need Android's own approval screens.
            runCatching { grantRuntimePermissionsIfOwner(this@ManulApplication) }
                .onFailure { Log.w("OwnerPermissions", "Runtime permission grant failed", it) }
        }

        loggingScope.launch {
            try {
                DnsFilterListWorker.schedule(this@ManulApplication)
            } catch (error: RuntimeException) {
                Log.e("DnsFilterLists", "Could not schedule nightly DNS list refresh", error)
                recordLog("WARN", "לא ניתן לתזמן עדכון לילי לרשימות חסימת האתרים: ${error.message}")
            }
        }

        loggingScope.launch {
            try {
                if (securePreferences.getBoolean(CacheCleanupWorker.PREF_WEEKLY_CACHE_CLEANUP, true)) {
                    CacheCleanupWorker.schedule(this@ManulApplication)
                } else {
                    CacheCleanupWorker.cancel(this@ManulApplication)
                }
            } catch (error: RuntimeException) {
                Log.e("CacheCleanup", "Could not schedule weekly cache cleanup", error)
            }
        }

        loggingScope.launch {
            // Logs are appended forever (every protection toggle, error
            // and update check); keep only the newest entries so the DB
            // and the logs screen stay bounded on long-lived installs.
            runCatching { database.logDao().pruneToNewest() }
                .onFailure { Log.w("ManulLogs", "Could not prune old log entries", it) }
            val traceFile = getFileStreamPath(CRASH_FILE)
            val modifiedAt = traceFile.lastModified()
            val crashPreferences = getSharedPreferences("manul_crash", MODE_PRIVATE)
            if (shouldImportCrashTrace(
                    modifiedAt,
                    crashPreferences.getLong("imported_trace_at", 0),
                )
            ) {
                // Read once, import once, then delete: a trace left on
                // disk was re-imported (duplicate log/report) whenever
                // the marker write failed, and kept raw crash text
                // around indefinitely. On failure the file stays for
                // one retry on the next start; the marker (committed
                // before deletion) still blocks a duplicate if the
                // delete itself fails.
                runCatching {
                    val trace = traceFile.readText()
                    val summary = ErrorReporting.sanitize(
                        trace.lineSequence().firstOrNull().orEmpty(),
                    )
                    database.logDao().insert(
                        LogEntity(
                            timestampMillis = modifiedAt,
                            severity = "ERROR",
                            description = "קריסת אפליקציה: $summary",
                        ),
                    )
                    ErrorReporting.enqueueCrashTrace(this@ManulApplication, trace)
                    check(
                        crashPreferences.edit()
                            .putLong("imported_trace_at", modifiedAt).commit(),
                    ) { "Could not save crash log import marker" }
                    traceFile.delete()
                }.onFailure { Log.w("ManulCrash", "Could not import crash trace", it) }
            } else if (modifiedAt > 0) {
                // Already imported on an earlier start: drop the stale
                // raw trace instead of keeping/re-showing it.
                runCatching { traceFile.delete() }
            }
            // Send anything queued while offline / before a crash.
            if (ErrorReporting.consent(this@ManulApplication) &&
                ErrorReporting.pendingCount(this@ManulApplication) > 0
            ) {
                ErrorReportWorker.schedule(this@ManulApplication)
            }
        }
    }

    /** Queues a handled error for automatic reporting (consent-gated). */
    fun reportError(screen: String, action: String, error: Throwable) {
        runCatching { ErrorReporting.enqueue(this, screen, action, error) }
    }

    val database: ManulDatabase by lazy {
        Room.databaseBuilder(this, ManulDatabase::class.java, "manul.db")
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12)
            .fallbackToDestructiveMigration()
            .build()
    }

    private fun healPlayInstallChain() {
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!dpm.isDeviceOwnerApp(packageName) && !dpm.isProfileOwnerApp(packageName)) return
        val admin = manulAdminComponent(this)
        val explicitPlayDisabled = securePreferences.getBoolean("play_store_disabled", false)
        val explicitPlayHidden = securePreferences.getBoolean("play_store_hidden", false)
        DnsFilterPolicy.playInstallChainPackages.forEach { chainPackage ->
            val isStore = chainPackage == "com.android.vending"
            if (!(isStore && explicitPlayDisabled)) {
                runCatching {
                    if (dpm.isPackageSuspended(admin, chainPackage)) {
                        dpm.setPackagesSuspended(admin, arrayOf(chainPackage), false)
                    }
                }
                // Legacy enabled-setting disable (Settings-list layer
                // or the old PackageManager Play disable) also stalls
                // installs; restoring may be refused without the
                // system permission, which must not fail the heal.
                runCatching {
                    val setting = packageManager.getApplicationEnabledSetting(chainPackage)
                    if (setting == PackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
                        setting == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER ||
                        setting == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED
                    ) {
                        packageManager.setApplicationEnabledSetting(
                            chainPackage,
                            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                            PackageManager.DONT_KILL_APP,
                        )
                    }
                }
            }
            if (!(isStore && (explicitPlayDisabled || explicitPlayHidden))) {
                runCatching {
                    if (dpm.isApplicationHidden(admin, chainPackage)) {
                        setManulApplicationHidden(
                            this, chainPackage, hidden = false, label = "Google Play",
                        )
                    }
                }
            }
        }
    }

    val securePreferences: SharedPreferences by lazy {
        try {
            createEncryptedPreferences()
        } catch (error: Exception) {
            Log.e("ManulPreferences", "Could not open encrypted preferences", error)
            throw IllegalStateException("Could not open encrypted preferences; existing data was preserved.", error)
        }
    }

    private fun createEncryptedPreferences(): SharedPreferences {
        val masterKey = MasterKey.Builder(this)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            this,
            PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    fun recordLog(severity: String, description: String) {
        // Sanitize before anything is persisted or queued for
        // reporting: callers interpolate exception messages that can
        // carry IP/MAC, tokens, emails, coordinates or file paths,
        // and the local log DB must not store them raw either.
        val safeDescription = ErrorReporting.sanitize(description).take(2_000)
        if (severity == "ERROR") {
            runCatching { ErrorReporting.enqueueLog(this, safeDescription) }
        }
        loggingScope.launch {
            database.logDao().insert(
                LogEntity(
                    timestampMillis = Instant.now().toEpochMilli(),
                    severity = severity,
                    description = safeDescription,
                ),
            )
        }
    }

    companion object {
        const val CRASH_FILE = "crash_trace.txt"
        private const val PREFS_NAME = "manul_preferences"

        fun saveCrashReport(context: Context, report: String) {
            try {
                val safeReport = ErrorReporting.sanitize(report).take(4_000)
                context.getSharedPreferences("manul_crash", MODE_PRIVATE).edit()
                    .putString("last_crash", safeReport)
                    .putLong("last_crash_at", System.currentTimeMillis())
                    .apply()
                (context.applicationContext as? ManulApplication)
                    ?.recordLog("ERROR", "קריסת הפעלה: " + safeReport)
            } catch (_: Throwable) {
            }
        }

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS `logs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `timestampMillis` INTEGER NOT NULL, `severity` TEXT NOT NULL, `description` TEXT NOT NULL)",
                )
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_logs_timestampMillis` ON `logs` (`timestampMillis`)")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS `ignored_updates` (`packageName` TEXT NOT NULL, `ignoredAtMillis` INTEGER NOT NULL, PRIMARY KEY(`packageName`))",
                )
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS `weekly_schedules` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `enabled` INTEGER NOT NULL, `daysMask` INTEGER NOT NULL, `appPolicy` TEXT NOT NULL, `homeMode` TEXT, `presetId` INTEGER)",
                )
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS `weekly_schedule_ranges` (`scheduleId` INTEGER NOT NULL, `position` INTEGER NOT NULL, `startMinute` INTEGER NOT NULL, `endMinute` INTEGER NOT NULL, PRIMARY KEY(`scheduleId`, `position`), FOREIGN KEY(`scheduleId`) REFERENCES `weekly_schedules`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS `weekly_schedule_apps` (`scheduleId` INTEGER NOT NULL, `packageName` TEXT NOT NULL, PRIMARY KEY(`scheduleId`, `packageName`), FOREIGN KEY(`scheduleId`) REFERENCES `weekly_schedules`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_weekly_schedule_apps_packageName` ON `weekly_schedule_apps` (`packageName`)")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS `automation_presets` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `packageNames` TEXT NOT NULL, `appPolicy` TEXT NOT NULL, `homeMode` TEXT, `userRestrictions` TEXT NOT NULL, `enabled` INTEGER NOT NULL)",
                )
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS `daily_quotas` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `packageNames` TEXT NOT NULL, `allowanceMinutes` INTEGER NOT NULL, `enabled` INTEGER NOT NULL)",
                )
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS `geofence_zones` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `latitude` REAL NOT NULL, `longitude` REAL NOT NULL, `radiusMeters` REAL NOT NULL, `packageNames` TEXT NOT NULL, `homeMode` TEXT, `presetId` INTEGER, `enabled` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                )
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Optional geofence active hours; existing zones stay
                // always-on (activeHoursEnabled defaults to 0).
                database.execSQL(
                    "ALTER TABLE `geofence_zones` ADD COLUMN `activeHoursEnabled` INTEGER NOT NULL DEFAULT 0",
                )
                database.execSQL(
                    "ALTER TABLE `geofence_zones` ADD COLUMN `activeStartMinute` INTEGER NOT NULL DEFAULT 1320",
                )
                database.execSQL(
                    "ALTER TABLE `geofence_zones` ADD COLUMN `activeEndMinute` INTEGER NOT NULL DEFAULT 420",
                )
            }
        }

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Location zones become schedule-like: several places
                // share a groupId and several active-hour ranges are
                // stored encoded. Existing zones become one-place
                // groups keeping their current single window.
                database.execSQL(
                    "ALTER TABLE `geofence_zones` ADD COLUMN `groupId` TEXT NOT NULL DEFAULT ''",
                )
                database.execSQL(
                    "ALTER TABLE `geofence_zones` ADD COLUMN `activeRanges` TEXT NOT NULL DEFAULT ''",
                )
                database.execSQL(
                    "UPDATE `geofence_zones` SET `groupId` = `id` WHERE `groupId` = ''",
                )
                database.execSQL(
                    "UPDATE `geofence_zones` SET `activeRanges` = `activeStartMinute` || '-' || `activeEndMinute` WHERE `activeRanges` = ''",
                )
            }
        }

        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Existing weekly schedules retain their previous hide behavior.
                database.execSQL(
                    "ALTER TABLE `weekly_schedules` ADD COLUMN `appAction` TEXT NOT NULL DEFAULT 'HIDE'",
                )
            }
        }

        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Location zones gain the same policy/action choices as
                // weekly schedules; existing zones keep blocking inside
                // the zone by suspension, exactly as before.
                database.execSQL(
                    "ALTER TABLE `geofence_zones` ADD COLUMN `appPolicy` TEXT NOT NULL DEFAULT 'BLOCK_DURING_RANGE'",
                )
                database.execSQL(
                    "ALTER TABLE `geofence_zones` ADD COLUMN `appAction` TEXT NOT NULL DEFAULT 'DISABLE'",
                )
            }
        }

        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Location zones gain schedule-style days; existing
                // zones keep applying every day (127 = all days).
                database.execSQL(
                    "ALTER TABLE `geofence_zones` ADD COLUMN `daysMask` INTEGER NOT NULL DEFAULT 127",
                )
            }
        }

        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Optional daily-quota enforcement window; existing
                // quotas stay all-day (windowEnabled defaults to 0).
                database.execSQL(
                    "ALTER TABLE `daily_quotas` ADD COLUMN `windowEnabled` INTEGER NOT NULL DEFAULT 0",
                )
                database.execSQL(
                    "ALTER TABLE `daily_quotas` ADD COLUMN `windowStartMinute` INTEGER NOT NULL DEFAULT 480",
                )
                database.execSQL(
                    "ALTER TABLE `daily_quotas` ADD COLUMN `windowEndMinute` INTEGER NOT NULL DEFAULT 1200",
                )
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS `dns_traffic_logs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `timestampMillis` INTEGER NOT NULL, `packageName` TEXT NOT NULL, `domain` TEXT NOT NULL, `action` TEXT NOT NULL)",
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_dns_traffic_logs_timestampMillis` ON `dns_traffic_logs` (`timestampMillis`)",
                )
            }
        }
    }
}

/** A crash trace is imported exactly once per file modification. */
internal fun shouldImportCrashTrace(modifiedAtMillis: Long, importedAtMillis: Long): Boolean =
    modifiedAtMillis > 0 && modifiedAtMillis != importedAtMillis
