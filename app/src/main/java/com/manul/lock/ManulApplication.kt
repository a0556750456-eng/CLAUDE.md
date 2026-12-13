package com.manul.lock

import android.app.Application
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.Flow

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

@Database(entities = [SetupCheck::class], version = 1, exportSchema = false)
abstract class ManulDatabase : RoomDatabase() {
    abstract fun setupCheckDao(): SetupCheckDao
}

class ManulApplication : Application() {
    val database: ManulDatabase by lazy {
        Room.databaseBuilder(this, ManulDatabase::class.java, "manul.db").build()
    }

    val securePreferences by lazy {
        val masterKey = MasterKey.Builder(this)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            this,
            "manul_preferences",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }
}
