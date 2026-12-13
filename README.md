# Manul (מנעול)

Manul is an Android device-management app. Stage 1 (`0.1.1`, version code 2) provides the Compose home screen, accessibility-friendly navigation, setup checks, and an opt-in Wireless ADB Device Owner wizard.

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

The signed APK is written to `app/build/outputs/apk/release/app-release.apk`. The Stage 1 artifact is copied to `builds/app-release.apk`.

The GitHub Actions build validates `assembleRelease` without release credentials and uploads an unsigned APK artifact. Keep signing keys and passwords out of commits.

The Wireless ADB flow sends only the fixed `dpm set-device-owner` command. It remains unavailable until AccountManager reports no visible Google accounts, the user confirms the system account list is clear, and they explicitly consent to the uninstall-protection consequences.
