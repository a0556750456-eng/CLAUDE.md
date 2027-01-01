# Stage 1 intentionally retains AndroidX Compose classes through Gradle's R8 rules.

# EncryptedSharedPreferences/MasterKey are reached through
# ManulApplication.securePreferences on every start.
-keep class androidx.security.crypto.** { *; }
-dontwarn com.google.crypto.tink.**
-dontwarn com.google.api.client.**
# Room: ManulApplication.database is a lazy Room database; the
# generated ManulDatabase_Impl and DAO implementations are loaded
# by Room at runtime and must survive R8.
-keep class androidx.room.** { *; }
-keep class * extends androidx.room.RoomDatabase { *; }
-keep class **_Impl { *; }
# WorkManager/App Startup entry points are reached by reflection
# and ServiceLoader-style registration at startup.
-keep class androidx.work.impl.** { *; }
-keep class androidx.startup.** { *; }
-keep class * extends androidx.work.ListenableWorker { *; }
# Room loads ManulDatabase_Impl by reflection from the database
# class name, so the database, its generated impl, DAOs and
# entities must keep their exact names.
-keep class com.manul.lock.ManulDatabase { *; }
-keep class com.manul.lock.ManulDatabase_Impl { *; }
-keep class com.manul.lock.*Dao { *; }
-keep class com.manul.lock.*Dao_Impl { *; }
-keep class com.manul.lock.*Entity { *; }
-keep class com.manul.lock.SetupCheck { *; }
-keep class com.manul.lock.LogEntity { *; }
-keep class com.manul.lock.IgnoredUpdate { *; }
-keep class androidx.sqlite.** { *; }
-keep class androidx.arch.core.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keep class kotlin.** { *; }
-keep class com.manul.lock.ManulApplication { *; }
-keep class com.manul.lock.ManulApplication$Companion { *; }
