# Manul (מנעול) — Build Status

## Stage 1 (`v0.1.1`, versionCode 2)
- Uses Android Gradle Plugin, Kotlin 2.0, Jetpack Compose, Material 3, Room/KSP, and EncryptedSharedPreferences.
- Includes the Manul vector logo, AMOLED dark and light themes, Hebrew RTL, an eight-category settings grid, App Center, Emergency dialer entry, and an Info bottom sheet.
- Supports keyboard, gamepad, mouse, focus rings, and automatic bring-into-view navigation without screen-transition animations.
- Provides a setup wizard for accessibility, notifications, exact alarms, battery, overlay, Device Owner, and Google-account checks.
- Wireless ADB pairing/connect provisions Device Owner with only the fixed `dpm set-device-owner` command. Account visibility is verified manually before provisioning.
- Uninstall protection is opt-in, applied when Manul is Device Owner, and can be disabled again from Preferences.
- Build with `./gradlew assembleRelease`; release signing credentials are supplied outside the repository. The signed artifact is `builds/app-release.apk`.

## Next stage
Stage 2 (`v0.2.0`): GitHub Self-Update & Logs.
