package com.manul.lock

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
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
import kotlinx.coroutines.runBlocking
import java.time.Instant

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

@Dao
interface LogDao {
    @Insert
    suspend fun insert(entry: LogEntity)

    @Query("SELECT * FROM logs ORDER BY timestampMillis DESC, id DESC")
    fun observeAll(): Flow<List<LogEntity>>

    @Query("DELETE FROM logs")
    suspend fun clear()
}

@Database(entities = [SetupCheck::class, LogEntity::class], version = 2, exportSchema = false)
abstract class ManulDatabase : RoomDatabase() {
    abstract fun setupCheckDao(): SetupCheckDao
    abstract fun logDao(): LogDao
}

class ManulApplication : Application() {
    private val loggingScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, error ->
            android.util.Log.e("ManulLogs", "Could not persist an event log entry", error)
        },
    )

    private val crashHandler = Thread.UncaughtExceptionHandler { thread, error ->
        try {
            runBlocking(Dispatchers.IO) {
                database.logDao().insert(
                    LogEntity(
                        timestampMillis = Instant.now().toEpochMilli(),
                        severity = "ERROR",
                        description = "קריסת אפליקציה: ${error.javaClass.simpleName}: ${error.message ?: "ללא פרטים"}",
                    ),
                )
            }
        } catch (loggingError: Exception) {
            error.addSuppressed(loggingError)
        }
        defaultUncaughtExceptionHandler?.uncaughtException(thread, error)
            ?: android.os.Process.killProcess(android.os.Process.myPid())
    }

    private var defaultUncaughtExceptionHandler: Thread.UncaughtExceptionHandler? = null

    override fun onCreate() {
        super.onCreate()
        try {
            defaultUncaughtExceptionHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler(crashHandler)
        } catch (_: Throwable) {
        }
    }

    val database: ManulDatabase by lazy {
        Room.databaseBuilder(this, ManulDatabase::class.java, "manul.db")
            .addMigrations(MIGRATION_1_2)
            .fallbackToDestructiveMigration()
            .build()
    }

    val securePreferences: SharedPreferences by lazy {
        try {
            createEncryptedPreferences()
        } catch (firstError: Exception) {
            try {
                deleteSharedPreferences(PREFS_NAME)
                createEncryptedPreferences()
            } catch (secondError: Exception) {
                saveCrashReport(this, android.util.Log.getStackTraceString(secondError))
                getSharedPreferences("manul_preferences_fallback", MODE_PRIVATE)
            }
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
        loggingScope.launch {
            database.logDao().insert(
                LogEntity(
                    timestampMillis = Instant.now().toEpochMilli(),
                    severity = severity,
                    description = description,
                ),
            )
        }
    }

    companion object {
        private const val PREFS_NAME = "manul_preferences"

        fun saveCrashReport(context: Context, report: String) {
            try {
                context.getSharedPreferences("manul_crash", MODE_PRIVATE).edit()
                    .putString("last_crash", report)
                    .putLong("last_crash_at", System.currentTimeMillis())
                    .apply()
                (context.applicationContext as? ManulApplication)?.recordLog("ERROR", "קריסת הפעלה: " + report)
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
    }
}
