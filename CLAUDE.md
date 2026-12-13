# Manul (מנעול) — Build Status

## Stage 2 (`v0.2.0`, versionCode 4)
- Uses Android Gradle Plugin, Kotlin 2.0, Jetpack Compose, Material 3, Room/KSP, and EncryptedSharedPreferences.
- Hebrew and RTL are enabled on first launch. Switches are the default control; the Info sheet can enable checkboxes and choose the physical side for controls.
- AMOLED dark mode explicitly uses light foreground colors for backgrounds, surfaces, and surface variants.
- Includes the Manul logo, Hebrew/English language selector, eight settings categories, setup wizard, App Center, emergency dialer entry, and quick tools.
- Checks the GitHub Releases API for stable or prerelease builds, displays release notes, downloads `app-release.apk`, and installs it through `PackageInstaller`. Android's package signature verification protects in-place updates; Device Owner installs request no user action where supported.
- The Info sheet includes the update channel, a global update-disable control, NetFree certificate guide shortcut, control alignment, checkbox mode, and logs.
- Room stores timestamped Hebrew error/event logs for crashes, ADB/Device Owner operations, and update checks. The logs screen supports copying and clearing entries.
- Wireless ADB pairing/connect provisions Device Owner with only the fixed `dpm set-device-owner` command. Account visibility is verified manually before provisioning.
- Uninstall protection remains opt-in, is applied only when Manul is Device Owner, and can be disabled again from Preferences.
- Build with `./gradlew assembleRelease`; release signing credentials are supplied outside the repository. The signed artifact is `builds/app-release.apk`.

## Release workflow
GitHub Actions builds and verifies the APK on pushes and pull requests. Configure `MANUL_KEYSTORE_BASE64`, `MANUL_STORE_PASSWORD`, `MANUL_KEY_ALIAS`, and `MANUL_KEY_PASSWORD` as repository secrets to retain the signing identity across releases. If those secrets are absent, Actions generates a temporary key; a manual dispatch on `main` still publishes `v0.2.0`, but that APK cannot update an install signed with another key or receive future in-place updates.

Never commit signing keys or passwords. Device Owner silent installation requires an authorized Device Owner and Android support; otherwise Android requires user confirmation.
