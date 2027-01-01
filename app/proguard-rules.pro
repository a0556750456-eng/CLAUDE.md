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
