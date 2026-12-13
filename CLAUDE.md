# Manul (מנעול) — Build Status

## Stage 6 (`v0.4.2`, versionCode 9)
- Uses Android Gradle Plugin, Kotlin 2.0, Jetpack Compose, Material 3, Room/KSP, and EncryptedSharedPreferences.
- Hebrew and RTL are enabled on first launch. Switches are the default control; the Info sheet can enable checkboxes and choose the physical side for controls.
- AMOLED dark mode explicitly uses light foreground colors for backgrounds, surfaces, and surface variants.
- Includes the Manul logo, Hebrew/English language selector, eight settings categories, setup wizard, App Center, emergency dialer entry, and quick tools.
- Checks the GitHub Releases API for stable or prerelease builds, displays release notes, downloads `app-release.apk`, and installs it through `PackageInstaller`. Android's package signature verification protects in-place updates; Device Owner installs request no user action where supported.
- The Info sheet includes the update channel, a global update-disable control, NetFree Certificate Manager shortcut, control alignment, checkbox mode, and logs.
- Room stores timestamped Hebrew error/event logs for crashes, ADB/Device Owner operations, and update checks. The logs screen supports copying and clearing entries.
- Wireless ADB pairing/connect provisions Device Owner with only the fixed `dpm set-device-owner` command. Account visibility is verified manually before provisioning.
- The phone-to-phone provisioner supports legacy ADB TCP/IP and Android 11+ wireless pairing, with explicit target authorization, fixed Device Owner provisioning, and read-only diagnostic commands. The embedded library has no USB host transport, so USB-OTG ADB is not supported. Target-side ADB debugging and authorization are required; setup-free access is not possible.
- Uninstall protection remains opt-in, is applied only when Manul is Device Owner, and can be disabled again from Preferences.
- Category 1 includes six enforceable Device Owner protections: Wi-Fi disable/configuration lock, Android 13+ Wi-Fi SSID allowlist, physical-media mount blocking, USB file-transfer blocking, debugging/ADB blocking, and Safe Mode blocking. Every protection starts OFF and must be explicitly enabled; Android or OEM limitations are reported instead of being represented as a successful state.
- The mobile-data-only row is intentionally unavailable: Android's public Device Owner APIs do not expose a supported way for a regular app to disable cellular data while retaining Wi-Fi. A local VPN would also intercept Wi-Fi traffic and require a full forwarding tunnel to preserve it, so the app does not claim that a packet drop filter provides this behavior.
- The Category 1 home badge and protection ring display the live count of active supported policies. Each control has a persistent favorite star, and the Favorites screen lists starred controls. The Wi-Fi allowlist has a separate management screen for adding and removing SSIDs; an empty active list blocks all Wi-Fi networks.
- The NetFree Certificate Manager checks `http://netfree.link/` reachability and AndroidCAStore, allows redirects only to `netfree.link` subdomains, and presents HTTPS and direct HTTP certificate downloads as separate user actions. It validates the X.509 certificate subject and validity, then requires Android's certificate confirmation or a separate explicit Device Owner confirmation before installation.
- The App Catalog searches installed user and system packages, displays active suspended/uninstall-blocked indicators, and exposes per-app suspend/uninstall controls only while Manul is Device Owner or Profile Owner. APKs are installed through PackageInstaller with system confirmation.
- Parental Controls are opt-in and require the user to enable Manul's AccessibilityService in Android Settings. Individual rules default OFF: per-app App Info actions (Open, Uninstall, Disable, Archive, Force Stop, Clear Data, Clear Cache), WhatsApp and WhatsApp Business Updates/Status/Channels redirection to Chats, and per-app WebView/video blocking. Accessibility events are evaluated locally, not logged or transmitted; rules are stored in encrypted preferences.
- Build with `./gradlew assembleRelease`; release signing credentials are supplied outside the repository. The signed artifact is `builds/app-release.apk`.

## Release workflow
GitHub Actions builds and verifies the APK on pushes and pull requests. A push to `main` publishes Release `v0.4.2` and attaches `app-release.apk`. The workflow generates a temporary keystore for each build; that APK cannot update an install signed with another key or receive future in-place updates.

Never commit signing keys or passwords. Device Owner silent installation requires an authorized Device Owner and Android support; otherwise Android requires user confirmation. Wi-Fi SSID policies require Android 13 or later. Wi-Fi toggles may be restricted by Android version or the device manufacturer; failures are surfaced in the app.
