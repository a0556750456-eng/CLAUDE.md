# Stage 1 intentionally retains AndroidX Compose classes through Gradle's R8 rules.

# EncryptedSharedPreferences/MasterKey are reached through
# ManulApplication.securePreferences on every start.
-keep class androidx.security.crypto.** { *; }
-dontwarn com.google.crypto.tink.**
-dontwarn com.google.api.client.**
# WorkManager/App Startup/lifecycle entry points are reached by
# reflection and ServiceLoader-style registration at startup.
-keep class androidx.work.impl.** { *; }
-keep class androidx.startup.** { *; }
-keep class androidx.lifecycle.ProcessLifecycleOwner { *; }
-keep class * extends androidx.work.ListenableWorker { *; }
