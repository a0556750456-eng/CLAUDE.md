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

GitHub Actions builds a signed APK, verifies it is at least 3 MB, and uploads it as an artifact. To use a persistent release key, configure the repository secrets `MANUL_KEYSTORE_BASE64`, `MANUL_STORE_PASSWORD`, `MANUL_KEY_ALIAS`, and `MANUL_KEY_PASSWORD`. If any are absent, the workflow creates a temporary signing key for that run; that APK cannot receive future in-place updates, so configure persistent secrets before distributing subsequent releases. Manually dispatching the workflow on `main` also publishes the `v0.1.1` GitHub Release with the APK attached. Never commit signing keys or passwords.

The Wireless ADB flow sends only the fixed `dpm set-device-owner` command. It remains unavailable until AccountManager reports no visible Google accounts, the user confirms the system account list is clear, and they explicitly consent to the uninstall-protection consequences.
