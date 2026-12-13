# Manul (מנעול) — Build Status

## Stage 1 (`v0.1.2`, versionCode 3)
- Uses Android Gradle Plugin, Kotlin 2.0, Jetpack Compose, Material 3, Room/KSP, and EncryptedSharedPreferences.
- Includes the Manul vector logo, Hebrew-first full RTL UI with an English language toggle in the Info sheet, AMOLED dark and light themes, an eight-category settings grid, App Center, and Emergency dialer entry.
- Supports keyboard, gamepad, mouse, focus rings, and automatic bring-into-view navigation without screen-transition animations.
- Provides a setup wizard for accessibility, notifications, exact alarms, battery, overlay, Device Owner, and Google-account checks, with direct settings buttons for each permission.
- Wireless ADB pairing/connect provisions Device Owner with only the fixed `dpm set-device-owner` command. Account visibility is verified manually before provisioning.
- Uninstall protection is opt-in, applied when Manul is Device Owner, and can be disabled again from Preferences.
- Build with `./gradlew assembleRelease`; release signing credentials are supplied outside the repository. The signed artifact is `builds/app-release.apk`.

## Next stage
Stage 2 (`v0.2.0`): GitHub Self-Update & Logs.
