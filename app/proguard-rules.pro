# Stage 1 intentionally retains AndroidX Compose classes through Gradle's R8 rules.

# EncryptedSharedPreferences/MasterKey (security-crypto + Tink) are
# reached through ManulApplication.securePreferences on every start;
# R8 full mode must not strip their implementation classes.
-keep class androidx.security.crypto.** { *; }
-keep class com.google.crypto.tink.** { *; }
-keep class androidx.work.** { *; }
