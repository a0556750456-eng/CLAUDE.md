# Manul (מנעול)

Manul is an Android device-management app. Stage 2 (`0.2.0`, version code 4) provides a Hebrew-first RTL Compose interface, setup checks, an opt-in Wireless ADB Device Owner wizard, GitHub self-updates, and Room-backed error/event logs.

Switches and Hebrew/RTL are the defaults. The Info sheet provides language, update-channel, checkbox, and physical control-alignment settings. Dark mode uses explicit light text colors across the app.

## Build

Install JDK 17 and Android SDK Platform 35 / Build Tools 35.0.0, then configure the release signing properties in `~/.gradle/gradle.properties` (never commit signing credentials):

```properties
MANUL_STORE_FILE=/absolute/path/to/release-key.jks
MANUL_STORE_PASSWORD=...
MANUL_KEY_ALIAS=...
MANUL_KEY_PASSWORD=...
```

Run (with the signing properties configured above):

```sh
./gradlew assembleRelease
```

The signed APK is written to `app/build/outputs/apk/release/app-release.apk`. The release artifact is copied to `builds/app-release.apk`.

GitHub Actions builds and verifies an APK, checks that it is at least 3 MB, and uploads it as an artifact. Configure the repository secrets `MANUL_KEYSTORE_BASE64`, `MANUL_STORE_PASSWORD`, `MANUL_KEY_ALIAS`, and `MANUL_KEY_PASSWORD` for a persistent signing identity. If the secrets are absent, the workflow uses a temporary key; in-place updates then require the same signing identity and will not work across builds. Never commit signing keys or passwords.

The in-app updater reads stable and prerelease releases from this repository's GitHub Releases API. Android verifies that an installed update is signed with the same signing identity; Device Owner can request installation without user confirmation on supported Android versions. Without Device Owner, the Android installer requires user interaction. The global update-disable option also blocks manual checks.

The `יומן תקלות (Logs)` screen stores crash and app-event records in Room and supports copying or clearing the log.

The Wireless ADB flow sends only the fixed `dpm set-device-owner` command. It remains unavailable until AccountManager reports no visible Google accounts, the user confirms the system account list is clear, and they explicitly consent to the uninstall-protection consequences.
