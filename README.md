# Manul (מנעול)

Manul is an Android device-management app. Version `1.3.0` (version code 44) provides a Hebrew-first RTL Compose interface, a Midnight-Slate palette, eight illustrated scenic launcher wallpapers, Device Owner system/network restrictions, package-scoped Accessibility services, app catalog management, split-archive PackageInstaller support, Android Enterprise provisioning, GitHub self-updates, Room-backed event and DNS logs, an HTTPS-only NetFree certificate manager, DNS-only content filtering, and a phone-to-phone ADB provisioner.

Parental Controls require explicitly enabling the relevant Manul Accessibility service(s) in Android Settings. Settings/System UI, WhatsApp, and Media/Keyword rules use separate services; the media service narrows its package scope to selected apps unless the offline keyword rule is enabled. All restriction rules start OFF. Parents can choose App Info actions to block per app, redirect WhatsApp and WhatsApp Business Updates/Status/Channels to Chats, and block WebViews or full-screen video in selected apps. App Info blocking recognizes Hebrew/English labels and resource IDs across Settings/package-installer screens. Accessibility events are evaluated on-device only; content is not logged or transmitted.

Category 1 protections and favorites start OFF. Enabling restrictions requires Manul to be Device Owner. The Wi-Fi SSID allowlist requires Android 13 or later. The mobile-data-only control is shown as unavailable because Android's public Device Owner APIs do not allow a regular app to disable cellular data while retaining Wi-Fi. The Stage 11 VPN routes only UDP DNS to its local resolver; it does not block raw TCP, direct-IP access, direct UDP DNS to other resolvers, or encrypted DNS/QUIC outside this DNS path, so it is not a complete Internet firewall. NetFree status is detection, not cryptographic network verification.

SafeSearch uses fixed IPv4 addresses for the supported Google, YouTube, and Bing names. Other record types for those names receive an empty answer to avoid bypassing the rewrite, which can prevent access on IPv6-only networks. These addresses depend on the providers continuing to support them.

The ads/tracker list exempts Android connectivity checks and selected Google API and image domains. Explicit personal or per-app blocks, other filter categories, and strict NetFree mode still apply to those domains.

The local VPN uses public DNS (`8.8.8.8` and `1.1.1.1`) except in strict NetFree mode or when NetFree is detected, when it uses physical network DNS. If no usable physical resolver is available in those modes, DNS fails rather than falling back to an unfiltered public resolver. Networks that block public DNS or require internal names may need NetFree mode.

The app catalog and parental controls provide launcher, installed-user, system, all, and protected-app filters. Compact app rows open dialogs for per-app rules. Local app-management changes now keep a bounded before/after action history, and remote administrators can request an immediate installed-app inventory refresh; periodic inventory sync includes system apps as well as user apps. Device Owner-only controls are labeled and require an active Device Owner. The quick setup screen opens Android's explicit approval screens for Accessibility, Local VPN permission, overlay, and standard Device Admin; Android does not allow the app to grant these privileges silently, and VPN approval alone does not start a VPN tunnel.

The factory-reset QR screen creates an Android Enterprise managed-device provisioning QR using the published APK and its SHA-256 package checksum. Scan it from Android Setup Wizard on an eligible new or reset device with internet access. This Device Owner provisioning is separate from quick permissions and is subject to Android's setup requirements and user consent.

Switches and Hebrew/RTL are the defaults. The Info sheet provides language, update-channel, checkbox, and physical control-alignment settings. Dark mode uses explicit light text colors across the app.

Password protection is optional and starts OFF, with no preset password. Preferences can configure a master password and a separate numeric kiosk PIN using double entry. The credentials are stored as independently salted PBKDF2-HMAC-SHA256 hashes (120,000 iterations) in encrypted preferences; legacy SHA-256 credentials are upgraded after a successful verification, and passwords cannot be recovered. The master password can protect settings and select App Center access: open, updates-only without a password, or fully locked. In updates-only mode the master password unlocks management. When configured, the kiosk PIN gates entry to kiosk management only; it does not unlock general settings or App Center. A master password can recover/remove the kiosk PIN, and when no master password exists the unprotected password-settings screen can remove it. Protected sessions are cleared when the activity stops. These are in-app guards, not Android device locks; low-entropy PINs remain vulnerable to guessing and there is no attempt throttling yet.

The optional automatic UI close setting is OFF by default. When enabled, stopping the main activity removes its task from Recents, including when opening another app or an Android settings screen; it does not stop Manul's background services or guarantee zero memory or battery usage.

Device health in Preferences displays Device Owner and enabled Accessibility settings, VPN permission and DNS filter configuration, battery optimization exemption, boot message, and control alignment. Its DNS figures cover only the most recent 100 retained log entries. These indicators do not verify that Accessibility or VPN services are running or enforcing rules.

## Build

Install JDK 17 and Android SDK Platform 35 / Build Tools 35.0.0, then configure the release signing properties in `~/.gradle/gradle.properties` (never commit signing credentials):

```properties
MANUL_STORE_FILE=/absolute/path/to/release-key.jks
MANUL_STORE_PASSWORD=...
MANUL_KEY_ALIAS=manul
MANUL_KEY_PASSWORD=...
```

Run (with the signing properties configured above):

```sh
./gradlew assembleRelease
```

The signed APK is written to `app/build/outputs/apk/release/app-release.apk`. Download published builds from this repository's GitHub Releases; CI stages its artifact separately as `builds/app-release.apk`. An old APK formerly checked into that path was v0.1.1, not the current release.

GitHub Actions verifies v1/v2 signatures, APK alignment and uncompressed aligned resources, checks that the APK is at least 3 MB, and installs the staged artifact on API 30 and 33 emulators before publication. It uploads the APK with a URL-safe SHA-256 checksum. GitHub Actions uses repository secrets `MANUL_STORE_BASE64` (base64-encoded keystore), `MANUL_STORE_PASSWORD`, `MANUL_KEY_ALIAS`, and `MANUL_KEY_PASSWORD` when all four are available. If any are missing, CI stops before building the release artifact. It never creates or substitutes a temporary signing key. The release APK must use the existing persistent signing identity; never commit a keystore or passwords.

The release workflow derives the `v`-prefixed tag and title from the single literal numeric `x.y.z` versionName in `app/build.gradle.kts`. It will not replace an existing release.

The in-app updater reads stable and prerelease releases from this repository's GitHub Releases API, including the App Center screen. Android verifies that an installed update is signed with the same signing identity; Device Owner can request installation without user confirmation on supported Android versions. Without Device Owner, the Android installer requires user interaction. The global update-disable option also blocks manual checks.

App Center scans Google Play and the F-Droid index in parallel and shows results as sources finish, reporting failures without discarding results from the other source. Completion time and coverage depend on the network and sources. Anonymous Google Play access depends on Aurora's dispenser; signed-in access depends on Google's unofficial embedded setup and token exchange, which Google may block or change. The account email and AAS token are stored in encrypted preferences; WebView maintains its own cookies. Removing an account also clears all cookies in Manul's internal WebViews, signing out of other websites in its browser.

Ignored updates appear only in the ignored-apps list until restored. App download progress uses the actual combined HTTP content lengths for all APK splits; if a server omits a length, the progress indicator is indeterminate. Installation means the request is submitted to Android, not that installation has completed. The GitHub update and provisioning source is fixed to this repository. App management is in category 4; phone transfer and wireless ADB pairing are in category 6.

Schedules are grouped into collapsible sections. Only user-created custom presets and weekly schedules are available; built-in navigation/study presets and automatic Shabbat/holiday automation have been retired. Weekly schedules can be added and edited in a dialog, and app selections use a searchable installed-app picker. The schedule editor uses an analog clock for hour selection followed by minute selection; new ranges are blank until the user chooses both times. New weekly schedules, quotas, and location zones remain disabled until explicitly enabled; saving a custom preset does not activate it.

Device Owner uninstall protection can be configured per user app. System apps cannot be suspended, disabled, or blocked from uninstall by these controls; coordinator-owned suspensions of system apps are released during reconciliation. App Center warns before offering to hide a system app, and Android may reject hide requests.

The opt-in Home activity supports three profiles: landscape Console, portrait Minimal launcher, and single-app/site kiosk. The Minimal launcher supports 2–4 columns or list view, optional app names, clock/date/battery display, AMOLED black or dimmed scenic backgrounds, and user-selected wallpaper. The Home activity is disabled outside active Home modes. These modes use the Home role and do not start Android screen pinning or Lock Task. Enabling a manual mode disables the other manual modes; active scheduled modes take precedence. The exit action disables Home modes and suppresses the currently active scheduled Home mode until it ends or a mode is manually enabled. Device Owner can set and clear Manul's persistent Home preference; without Device Owner, Android controls Home-role selection and may show a chooser. A device-protected active-state snapshot restores the Home component at locked boot; encrypted mode details become available after unlock. Android may restrict background activity launches for automated transitions.

For a single-app kiosk, the Settings/shade Accessibility service must be enabled to provide touchable 18 dp top and left edge strips above other apps. Swiping from a strip opens Manul's quick drawer; Android's background-launch and device-specific restrictions can prevent it. The strips intercept touches along those edges and are removed when the mode ends or the service stops. The optional Device Owner Settings-hide control also disables the status bar and does not depend on Accessibility; restoring Settings requires turning it off in Manul.

The launcher has Wi-Fi and Bluetooth panels and offers Android's floating network panel on Android 10 and newer; that system panel is for network controls, not Bluetooth. Scanning requires Android's runtime permissions and, on some devices, enabled location services. Android 10+ Wi-Fi suggestions may need approval and do not guarantee immediate connection; enterprise and legacy WEP networks are not supported by this panel. Disconnecting or forgetting networks can be restricted. Bluetooth enable/disable depends on Android version and Device Owner status; profile connect, disconnect and unpair are not exposed to regular apps. Android may require its own pairing confirmation even when Manul displays a request. Network and Bluetooth functions require real-device verification.

The Quick Protection wizard can request Accessibility, local VPN consent, overlay access, and standard Device Admin through Android system screens. These permissions do not grant Device Owner; local VPN consent alone does not start a VPN or route traffic. The factory-reset QR screen downloads the latest release APK, calculates its SHA-256 checksum, and encodes Android Enterprise Device Owner provisioning data for scanning from a reset device's setup flow.

The `יומן תקלות (Logs)` screen stores crash and app-event records in Room and supports copying or clearing the log.

The NetFree manager checks `https://api.internal.netfree.link/user/0` for a JSON response and rechecks when the default network changes. The CA status shows the fingerprint and validity dates of a matching installed certificate, not proof of its identity. Certificate downloads use `https://netfree.link/netfree-ca.crt` with HTTPS-only redirects limited to `netfree.link` subdomains. The X.509 certificate is checked before installation, and its subject and SHA-256 fingerprint are shown for review. Installation requires an explicit confirmation; Android may also require its own certificate-installer confirmation. The certificate is not bundled for offline installation. The app catalog searches installed user and system apps, marks active app-protection status, and exposes hide/suspend/uninstall-block actions only to a Device Owner. APK installs use PackageInstaller with system user confirmation.

NetFree status checks and certificate downloads require TLS. The published v0.5.0 used a discarded temporary key, so a build signed with a new persistent key cannot update it in place. Uninstalling an existing Device Owner may require a factory reset; review the migration consequences before installation. Stage 5 restrictions, including basic self-protection, default OFF. Hardware-key interception is best-effort only because Android does not guarantee Accessibility interception of hardware shortcuts.

The phone-to-phone provisioner connects to a target by legacy ADB TCP/IP or Android 11+ wireless pairing, then can send the fixed Device Owner command after explicit confirmation. Custom shell execution is limited to read-only diagnostics. The target must have Manul installed, enable ADB, and authorize the connecting phone; Android does not support setup-free ADB authorization. USB-OTG ADB transport is not available in this build. Device Owner provisioning also requires the target to be in an eligible setup state with no accounts; removing Device Owner may require a factory reset.
