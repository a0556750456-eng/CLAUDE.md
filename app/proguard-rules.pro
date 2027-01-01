# Stage 1 intentionally retains AndroidX Compose classes through Gradle's R8 rules.

# EncryptedSharedPreferences/MasterKey are reached through
# ManulApplication.securePreferences on every start; R8 full mode
# must not strip the security-crypto implementation classes.
# (Keeping all of Tink instead pulls in its optional google-api
# client references, which are not on the classpath.)
-keep class androidx.security.crypto.** { *; }
-dontwarn com.google.crypto.tink.**
-dontwarn com.google.api.client.**
-keep class androidx.work.** { *; }
