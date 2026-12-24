# Manul (מנעול) — Master Roadmap and Product Specification

The six-part Hebrew specification is preserved verbatim in `SPEC_MASTER.md` and in the historical snapshot at the end of this file. The summaries below are not a substitute for that complete specification; implementation must also account for Android platform limitations and verification results.

## Current product decisions — override older historical requirements

- Remote management means Manul protection/settings management only: paired-device settings, protection switches, app controls, queued sync, manager approvals, notifications and chat through the existing Supabase system. Do not implement or restore remote screen viewing, screen sharing, touch/navigation control, MediaProjection or WebRTC physical control. Remove only components dedicated to that feature; preserve shared authentication, pairing, push, chat and settings-sync infrastructure.
- Scheduling is custom user-created rules only. No built-in presets/profiles, preset links, daily usage quotas, Shabbat/holiday automation, location selection or geofencing. Users select days, times, apps and supported actions themselves; use the requested wheel-style hour-then-minute picker. Preserve existing saved schedule data and current rule semantics.
- Do not reintroduce removed features from stale branches or historical specification text. Compare every candidate change with current main and these decisions before applying it.
- Do not change existing UI/layout/theme or working protection behavior as part of maintenance unless explicitly requested. No broad merges of stale branches; cherry-pick/reimplement only reviewed, still-needed changes.


## Stage 1–6 verification status

The stages are **not yet fully verified or complete**. An emulator startup check is not a Device Owner or feature-completeness test. Known unresolved examples include guaranteed mobile-data-only blocking, reliable NFC enforcement before Android 15, the Accessibility fail-safe watchdog, and full keyboard/gamepad focus coverage. Several restrictions depend on Android version, device-owner provisioning, or OEM behavior and must not be presented as enforced without verification.

The opt-in watchdog monitors Accessibility settings while its foreground service is running and attempts to suspend selected nonessential apps if a required service is disabled. It cannot run after force-stop, restarts only after user unlock, cannot prove that an enabled service is connected, and does not automatically release suspended apps. It requires Device Owner and device-level validation; it is not a guaranteed fail-safe. Mobile-data control locks the mobile network configuration and attempts a privileged telephony call; ordinary Device Owner apps generally lack that privilege. The Accessibility fallback only acts on a visible, explicitly labeled and checked mobile-data control, does not cover every OEM or SIM, and cannot guarantee blocking. Turning the rule off does not automatically enable mobile data.

The NFC restriction uses the system radio policy on Android 15+; on older versions Beam and the Settings guard provide only partial protection. The FRP screen uses Android 11+ policy APIs and requires numeric Google User IDs with confirmation; an emulator startup test does not verify actual factory-reset recovery. Both capture controls share Android's capture policy and keep it active while either control is enabled. The microphone uses the Device Owner mute restriction; prior versions may have separately denied app permissions, which this policy does not restore. The watermark uses a foreground notification and attempts to restart after reboot. These changes still require Device Owner and device-level validation.

The boot receiver does not reapply or clear Device Owner restrictions: those policies are persisted by Android, and changing them from stale local preferences can weaken protection. The optional reboot message defaults to OFF. Tests on API 30 and 33 cover a clean startup and a separately injected crash; they do not prove all feature behavior. A `v0.6.4` release is not a completed audit; outstanding work and relevant Device Owner tests remain.

This file is the canonical, permanent specification for all 12 development stages and the eight product categories. Implement and release one stage at a time; after each release, stop and wait for device-testing approval before starting another stage.

## Core Identity and Platform

- **Product:** מנעול (Manul), Android device-management and parental-control app.
- **Application ID:** `com.manul.lock`.
- **Technology:** Kotlin 2.0+, Jetpack Compose, Material 3, Room with KSP, `EncryptedSharedPreferences`, Device Owner APIs, Accessibility services, and `VpnService`.
- **Compatibility:** Android 8.0 (API 26) through Android 16; target SDK 35/36. Keep `coreLibraryDesugaring` enabled for Android 8.
- **Visual identity:** Steel Blue `#38BDF8` and Emerald `#10B981`; AMOLED Dark `#090D12` is the default, with Light `#F1F5F9`.

## Iron Rules

1. **Safe defaults:** All restriction switches and feature toggles in all eight categories start OFF (`false`) on first launch, including basic self-protection of Manul. Password locks remain OFF through Stages 1–11 and may only be introduced in Stage 12. Every setting is independently configurable, has a persistent `☆` favorite, and contributes to a live `X/Y` active counter where applicable.
2. **Consent and truthful enforcement:** Use Android's supported consent and Device Owner APIs. Do not claim a restriction succeeded if Android or an OEM refused it; surface the failure. Never silently enable permissions or conceal the presence of Manul.
3. **Battery and event discipline:** No polling loops, no unnecessary wake locks, and no needless background work. Prefer targeted Accessibility events, platform callbacks, and exact alarms for scheduled work.
4. **Accessibility scope:** Split event handling by package and purpose; inspect content locally, only to enforce explicitly enabled rules. Do not log, store, or transmit screen contents. Keep event types and package scope as narrow as the enabled rules permit.
5. **Compatibility:** Guard API-dependent Device Owner calls, including `setPackagesSuspended`, `setStatusBarDisabled`, `setAutoTimeEnabled`, and `setFactoryResetProtectionPolicy`, by API level and capability. Provide a clearly identified best-effort Accessibility fallback where appropriate; never represent a fallback as equivalent to a system policy.
6. **Responsive, accessible controls:** Support 2.5-inch devices through 9-inch tablets and Samsung DeX/external displays. All interactive controls must be focusable, have a visible focus state, and scroll into view with `BringIntoViewRequester`. Support D-pad/stick/gamepad, keyboard, and mouse, including Enter/Space/DPAD_CENTER/Gamepad A activation and Escape/Backspace/Gamepad B navigation.
7. **Localization and motion:** Hebrew RTL is the first-launch default; English is supported. Preserve zero animations and instant transitions throughout. Keep the interface readable and navigable in both themes and on small screens.
8. **Security and release hygiene:** Never commit signing keys/passwords or user data. Keep signing automated in GitHub Actions and verify the release APK before publishing. Maintain this file when completing a stage.
9. **Stage discipline:** Build, test, and publish one stage only, then stop for the user's real-device testing confirmation.

## Complete 12-Stage Roadmap

1. **Stage 1 (`0.1.0`) — Skeleton, Responsive UI and Onboarding:** Create the independent vector Lock+Shield logo; Hebrew-first RTL responsive AMOLED Dark/Light UI; home screen with protection status ring, category grid, App Center and Info `ⓘ`; permission wizard with AccountManager Google-account check, NsdManager/RemoteInput Wireless ADB, safe Developer Options opener, USB guide, and basic Manul self-protection.
2. **Stage 2 (`0.2.0`) — GitHub Self-Updater and Logs:** GitHub Releases self-updater with Stable/Prebuild channel, disable-all-updates switch, PackageInstaller/silent-install request when Device Owner-authorized, and App Center update listing; automatic UncaughtExceptionHandler crash logger, Room logs and GitHub Issues report flow; language picker, switch/checkbox mode, and control alignment.
3. **Stage 3 (`0.3.0`) — Network and Hardware Locks:** Category 1 Wi-Fi block and allowlist, mobile-data-only blocking where supported, external SD/USB OTG media, USB charge-only, Developer Options/ADB, and Safe Mode restrictions; live counters and `☆` favorites.
4. **Stage 4 (`0.4.0`) — System Hardening and Communications:** Category 2 items 1–22 and 27: Location, NFC, Bluetooth, separate Camera/Microphone, rotation, Quick Share, Airplane mode, hotspot, APN, Cell Broadcasts, Printing, automatic time/timezone, screenshot/screen recording/Assist/Autofill, lockscreen/wallpaper/user icon/volume, lockscreen notifications/system error dialogs, VPN/Private DNS, device password, users/accounts/work profile, security certificates, custom FRP accounts, customizable Watermark overlay, Android Backup Service, and Factory/Network Reset. Category 3 incoming/outgoing calls and SMS blocking.
5. **Stage 5 (`0.5.0`, versionCode 11) — Modular Accessibility and Screen/Button Guards:** Category 2 items 23–26: dedicated event-driven package-scoped Settings/SystemUI, WhatsApp, and conditional Media/Keyword Accessibility services; Quick Settings Edit Pencil and Settings Gear; `setStatusBarDisabled` with auto-collapse fallback; Reset Options; best-effort power-menu and screenshot surfaces; offline configurable on-screen keywords that clear text or go Back; an individual toggle for Settings Search and every listed Settings/OEM section; optional basic Anti-Tamper for Manul App Info and Accessibility entry; event-driven Fail-Safe Watchdog. All restrictions are OFF by default, and password locks remain OFF through Stage 11.
6. **Stage 6 (`0.6.1`, versionCode 13) — App Management and Blocking:** Hide/block, disable, and uninstall list with summary counts, search, User/System/Blocked/Disabled filters, direct Hide/Disable/Uninstall controls, and essential-system-app protection; local `PACKAGE_ADDED` auto-disable with Dialer/IME/essential exemptions; app update notifications and per-app uninstall protection; internal APK/APKS/XAPK/APKM installer via `PackageInstaller` and file-manager intents; separate Google Play disable/hide controls preserving Play Services; unknown-source/global-uninstall restrictions; separate App Info Disable/Archive, Force Stop/Clear Storage/Data, and Open guards through Accessibility plus `setPackagesSuspended` where supported.
7. **Stage 7 (`0.7.0`) — Media and In-App Content Blocking:** Global video playback blocker and message; external SD/USB video block and alert; YouTube Shorts and Instagram Reels blockers; internal System WebView blocker; whitelist-only internal Manul Browser; WhatsApp Channels and Status/Updates blocking.
8. **Stage 8 (`0.8.0`) — App Center and Updates:** Updates tab; Google Account login by WebView using `com.aurora:gplayapi` OAuth/AAS token or anonymous mode; double-confirmed Google Account removal that wipes EncryptedSharedPreferences; F-Droid API index; Update All; Ignore Updates list.
9. **Stage 9 (`0.9.0`) — Launcher and Kiosk Modes:** Horizontal Manul Console forcing landscape; auto-console on HDMI/USB-C/DeX through DisplayListener; Android TV app mode; Notch Spacer; A/B/X/Y versus `✕/○/□/△` prompt style; full Gamepad shortcuts (Select drawer, Y pin, Start+Select kill app, Home drawer, emulator shortcuts); single-app/site kiosk; multi-app/web tiles with Grid/List/Folders, Hebrew-Gregorian date, Parashat HaShavua, and 15 offline wallpapers; Strict LockTask; power toggle; custom swipe/triple-tap Control Shade with direct Manul/Kiosk Settings; RAM, volume, and brightness controls.
10. **Stage 10 (`1.0.0`) — Unified Scheduler and Automation:** Navigation, Study/Work, Basic/Kosher, and Custom profiles; daily app/group screen-time quotas through UsageStatsManager; unlimited weekly schedules with multiple and midnight-crossing ranges; scheduled app/group visibility, kiosk mode and preset linking; offline Shabbat/Jewish-holiday schedules by city/coordinates; geofencing; Most Restrictive Wins.
11. **Stage 11 (`1.1.0`, versionCode 30) — DNS-Only Content Filtering:** One standard DNS-only `VpnService` routes UDP/53 to an on-device resolver, with optional per-app split tunneling, DNS blocking, SafeSearch rewriting, seven category lists, personal domain/keyword rules, NetFree-only DNS mode, optional Device Owner Always-on VPN/hotspot restrictions, WorkManager list refresh, and a Room-backed DNS metadata log. This is not a raw TCP/IP stack or a complete Internet firewall: direct-IP access, UDP DNS sent directly to un-routed resolver IPs, DoH/DoT, and other non-DNS traffic are outside its scope. The existing NetFree status endpoint is unauthenticated HTTP and must not be described as cryptographic network verification.
12. **Stage 12 (`1.2.0`) — Remote Control, Security and Tiered Passwords:** Two-way Firebase Admin/Managed control; 15-minute Maintenance Mode; Device Health with three VPN metrics; Stealth Mode via dialer/NFC; password-free JSON backup/restore with preview; Reset All/Clear Device Owner/Self-Uninstall; permanent Settings Lock with six exceptions; tiered double-entry hashed passwords; password show/hide, numeric/full keyboard, QR scan/export, NFC Master Key, four-or-more-digit Kiosk PIN, admin-controlled passwordless Kiosk Settings, and three-mode App Center access selector.

## Detailed Specification: Eight Categories

### Category 1 — Network, NetFree, Firewall and Content Filtering (default OFF)

1. Wi-Fi Lock and Allowlist: disable/configuration lock (`DISALLOW_CONFIG_WIFI`) and a separate approved-SSID-only list.
2. Mobile Data Lock: block cellular internet while preserving voice, SMS, and Wi-Fi when supported; disclose platform limitations.
3. NetFree-only mode: Local VPN blocks general internet except networks identified through the NetFree HTTPS status endpoint.
4. NetFree CA: user-controlled installation from `https://netfree.link/netfree-ca.crt`, using `DevicePolicyManager.installCaCert()` only when authorized.
5. Local VPN and per-app firewall: master filter, Always-on VPN, update timestamp, per-category active-domain counts, custom domain/subdomain/IP lists, forced Google/Bing/DuckDuckGo/YouTube SafeSearch, DNS/browser keyword rules, app rules and metadata-only destination decisions. The seven filter categories are:
   - NSFW; Gambling; Social & Video (sources from `jsdelivr.net`).
   - Anti-Bypass (VPN/proxy services, DoH/DoT port 853, QUIC UDP 443).
   - Phishing & Malware (`jsdelivr.net`).
   - Ads & Trackers (`oisd.nl` and `jsdelivr.net`).
   - WhatsApp media (`mmg.whatsapp.net`, `media.f*.fna.whatsapp.net`).
   Include Apps and Recent Destinations tabs, search/decision filters, one-tap block/allow, presets, advanced app/domain/IP/port rules, and clear-log control.
6. External Media Block: SD/USB physical media (`DISALLOW_MOUNT_PHYSICAL_MEDIA`).
7. USB File Transfer Block: MTP/PTP/ADB transfer restriction; charging remains available.
8. Developer Options/ADB Block: `DISALLOW_DEBUGGING_FEATURES`.
9. Safe Mode Boot Block: `DISALLOW_SAFE_BOOT`.

### Category 2 — System, Screen and Display Hardening (default OFF)

1. Location (`DISALLOW_CONFIG_LOCATION`).
2. NFC.
3. Bluetooth (`DISALLOW_BLUETOOTH`).
4. Separate Camera (`setCameraDisabled`) and Microphone controls.
5. Auto-rotate.
6. Bluetooth file transfer and Nearby/Quick Share (`DISALLOW_BLUETOOTH_SHARING`).
7. Airplane mode (`DISALLOW_AIRPLANE_MODE`).
8. Hotspot/tethering (`DISALLOW_CONFIG_TETHERING`).
9. Mobile network/APN (`DISALLOW_CONFIG_MOBILE_NETWORKS`).
10. Cell-broadcast/emergency-alert settings (`DISALLOW_CONFIG_CELL_BROADCASTS`).
11. Printing (`DISALLOW_PRINTING`).
12. Automatic date, time, and timezone (`setAutoTimeEnabled`).
13. Separate screenshot/screen-capture (`setScreenCaptureDisabled`), third-party capture, AI/voice-assist context (`DISALLOW_ASSIST`), and Autofill (`DISALLOW_AUTOFILL`).
14. Separate Keyguard (`setKeyguardDisabled`), wallpaper (`DISALLOW_SET_WALLPAPER`), user icon (`DISALLOW_SET_USER_ICON`), and volume (`DISALLOW_ADJUST_VOLUME`) controls.
15. Lockscreen notifications (`KEYGUARD_DISABLE_SECURE_NOTIFICATIONS`), system error dialogs (`DISALLOW_SYSTEM_ERROR_DIALOGS`), and VPN/Private DNS.
16. Device lockscreen password changes (`DISALLOW_CONFIG_CREDENTIALS`).
17. Separate adding users/guests (`DISALLOW_ADD_USER`) and removing users (`DISALLOW_REMOVE_USER`).
18. Separate account modification (`DISALLOW_MODIFY_ACCOUNTS`) and work-profile removal (`DISALLOW_REMOVE_MANAGED_PROFILE`).
19. Security-certificate installation/management.
20. Separate Factory Reset (`DISALLOW_FACTORY_RESET`), Network Reset (`DISALLOW_NETWORK_RESET`), and App Preferences Reset screens.
21. Custom FRP policy: authorized Google account management through `FactoryResetProtectionPolicy`.
22. Screen watermark overlay and designer (text/Manul stamp, shape, opacity, position, size).
23. Quick Settings Edit pencil and Settings Gear inside SystemUI; separate full status-bar/notification-shade control via `setStatusBarDisabled`.
24. Hardware Buttons Guard for power-menu and hardware screenshot surfaces, using only documented, best-effort Accessibility event handling.
25. Offline On-Screen Keyword Guard: local configurable blocked phrases; clear matching text fields or return/back out.
26. Granular Settings Submenu Blocker: separate controls for Search, Network & Internet, Connected Devices, Apps, Notifications, Battery, Storage, Sound & Vibration, Display, Wallpaper & Style, Accessibility, Security & Privacy, Location, Safety & Emergency, Passwords & Accounts, Digital Wellbeing, Google, System, About Phone, Scheduled Power On/Off, Smart Key, Smart Assistant, Smart Controls, and Memory Expansion.
27. Android Backup Service control (`setBackupServiceEnabled`) for authorized Device Owners.

### Category 3 — Communications (default OFF)

1. Block incoming calls.
2. Block outgoing calls.
3. Block sending and receiving SMS/MMS.

### Category 4 — App Management and Content Blockers (default OFF)

1. Block/Disable/Uninstall app list with summary, search, User/System/Blocked/Disabled filters, and essential-system-app safeguards.
2. Local auto-disable of newly installed apps, exempting Dialer, keyboards/IME, and essential system apps.
3. Update notifications.
4. Per-app uninstall protection (`setUninstallBlocked`).
5. Internal APK/APKS/XAPK/APKM installer using PackageInstaller and file-manager intents.
6. Separate Google Play Store disable and hide controls while retaining background services.
7. WhatsApp and WhatsApp Business Channels/Status/Updates controls; separate rules return the user to Chats when configured.
8. Separate unknown-source install (`DISALLOW_INSTALL_UNKNOWN_SOURCES`), global uninstall (`DISALLOW_UNINSTALL_APPS`), App Info Disable/Archive, and Force Stop/Clear Data controls.
9. App Info Open control, Accessibility guard, and `setPackagesSuspended` where supported.
10. System WebView blocker.
11. General video-playback blocker with message `ניגון וידאו חסום במכשיר`.
12. External-storage video blocker with alert `הפעלת וידאו מאחסון חיצוני חסומה`.
13. Separate YouTube Shorts and Instagram Reels rules while preserving other app features.
14. Whitelist-only Manul Browser; restrict navigation to approved URLs/domains/subdomains and block free URL entry, downloads, and pop-ups.

### Category 5 — Launcher and Kiosk Modes (planned Stage 9; default OFF)

1. Horizontal Manul Console with forced landscape, optional external-display auto-launch through DisplayListener (HDMI/USB-C/DeX), Android TV app mode, Notch Spacer, A/B/X/Y or `✕/○/□/△` prompt styles, large featured card and right-side cover tiles, instant Hero background, HUD with Manul icon/custom tabs/search/device settings/sync/Bluetooth/time/battery/cellular/Wi-Fi/gamepad status, D-pad/stick/keyboard/mouse navigation, Select for App Drawer, Y/△ pin and unpin, Start+Select Force Stop, Home drawer, emulator shortcuts, custom button mapper, ROM shortcuts, and bottom quick bar. Provide tile size choices, AMOLED Dark and Gold-Light themes, optional Quick Bar, and no background music.
2. Single-app/site kiosk with user-authorized LockTask, one locked URL, optional relaunch handling and time/battery badge.
3. Multi-app/web tiles with grid/list, folders, Hebrew/Gregorian date, Parashat HaShavua, 15 offline wallpapers and optional gallery picker.
4. Kiosk controls: strict LockTask, explicit power-off choice, custom shade gestures/shortcut, optional system status-bar restriction, configurable cellular/Wi-Fi/Bluetooth/location/flashlight/RAM/volume/brightness controls, and direct Manul/Kiosk settings entry. Password gates are Stage 12 only.

### Category 6 — Self-Protection, Remote Admin, Maintenance and Passwords

1. Basic Manul self-protection is OFF by default and must remain transparent and user-authorized.
2. Stage 5 Anti-Tamper: optional basic self-protection blocks navigation to Manul's own App Info and its Accessibility Settings entry. This is not a password lock, must not secretly re-enable Accessibility, and must not hide the app or its active services.
3. Event-driven Fail-Safe Watchdog: when restrictions are active, report that required Accessibility enforcement is unavailable when an app/permission lifecycle event allows checking; never claim it can observe events after Android disables the service.
4. Stage 12 remote management and Maintenance Mode require explicit setup, authentication, and user-visible status.
5. Stage 12 backup/restore, reset, Device Owner removal, and self-uninstall tools must present clear confirmation and consequences.
6. Stage 12 Permanent Settings Lock: six user-selectable exceptions.
7. Stage 12 tiered Admin Password and four-or-more-digit Kiosk PIN with double-entry hashing, show/hide control, numeric/full keyboard, QR export/scan, and NFC Master Key.
8. Stage 12 App Center access selector: three explicit modes.

### Category 7 — App Center and Updates (default OFF where a restriction is involved)

1. Stable/Prebuild Updates tab, global updates-disable switch, update details, and user-approved install flow.
2. Optional Google Account login through WebView for `com.aurora:gplayapi` OAuth/AAS; anonymous mode remains available.
3. Removing a Google Account requires double confirmation and explicitly clears encrypted preferences.
4. F-Droid API index support, Update All, and ignored-updates list.
5. Preserve PackageInstaller/system confirmation requirements and signature verification; never promise silent installs without authorized Device Owner capability.

### Category 8 — Scheduler and Automation (default OFF)

1. Navigation, Study/Work, Basic/Kosher, and Custom presets.
2. Daily per-app/group screen-time quotas through UsageStatsManager.
3. Unlimited weekly schedules with multiple ranges and midnight-crossing support.
4. Schedule app/group visibility, kiosk, and preset changes; resolve conflicts with Most Restrictive Wins.
5. Offline Shabbat and Jewish-holiday automation by city/coordinates.
6. Geofencing automation with clear location permission and battery implications.
7. Use event-driven platform scheduling and exact alarms where authorized; no polling loops.

## Stage 7 source and limitations

The Stage 7 source targets `0.7.0` (versionCode 17). Its opt-in media and app-specific rules use the existing event-driven Accessibility services; detection depends on the active service and the UI nodes or class names exposed by third-party apps. Player surfaces and removable-storage origins are often hidden, and app updates can change identifiers. External-video detection uses visible storage terms or video extensions on a recognized player and can also block internal files. Blocking WhatsApp's shared Updates tab also blocks access to statuses there; the older combined WhatsApp rule remains independent. The HTTPS-only internal browser disables JavaScript, file/content access, pop-ups, geolocation and downloads. It checks allowed domains and subdomains in navigation and resource callbacks, but Android WebView does not expose every redirect or network mechanism to those callbacks; this is not a guaranteed firewall. No VPN tunnel is introduced by this stage. Existing watchdog and mobile-data limitations continue to apply. API 30/33 startup checks do not verify these features; physical-device testing remains necessary.

The USB wizard copies the `.admin.ManulDeviceAdminReceiver` component. The legacy receiver remains registered for existing installations; policy calls use the new receiver when it is active and otherwise use the legacy receiver. Provisioning and upgrades with either component require device verification.

## Stage 5 Delivery Record (historical)

- Target release: `v0.5.0`, `versionCode = 11`.
- Stage 5 was released before the user requested Stage 6.
- Keep GitHub Actions automatic release signing and verify the APK/signature before publishing. Never commit signing credentials. Explain signing-key continuity limitations when the workflow uses an ephemeral key.
- Release notes and user-facing controls must accurately disclose Android/OEM limitations and keep all new policy toggles OFF by default, including transparent basic Anti-Tamper self-protection.

## Stages 1–6 Audit and Delivery Record

The `v0.6.1` source update targets `versionName = "0.6.1"` and `versionCode = 13`. The published `v0.5.0` uses code 11 and may have used a different temporary signing identity. GitHub Actions supports protected persistent signing secrets and also generates a testing keystore automatically when those secrets are absent. Signing credentials and private keystores must never be committed.

- **Project layout:** `settings.gradle.kts` includes only `:app`, with namespace and application ID `com.manul.lock`. Stage 4 and Stage 6 sources remain in that module. Run 72 failed in Kotlin compilation; the subsequent source fix moved Compose state into the composable, supplied missing translations, and corrected the Android role and package-replacement APIs. A successful release build is required before publication.
- **Signing:** The `main` workflow verifies the assembled APK and publishes `app-release.apk` for `v0.6.1`. Missing secrets do not fail the build; CI creates a temporary JKS. Persistent secret availability and signing continuity still require repository/CI verification.
- **Stage 1–2:** Hebrew/RTL, AMOLED Dark/Light themes, updater, Room crash logging and Wireless ADB discovery remain source implementations. Full screen-by-screen localization, focus-ring coverage, and zero-motion behavior still require device and source validation.
- **Stage 3:** Device Owner restrictions and Android 13+ SSID policy remain implemented. Mobile-data-only blocking is explicitly unavailable through standard Device Owner policy.
- **Stage 4:** System and communication controls include public Device Owner restrictions; camera/microphone, Auto Time, Keyguard, lockscreen notifications, backup service, NFC/airplane/auto-rotate and custom FRP/watermark screens are included with Android/OEM limitations disclosed. Incoming calls use Android's Call Screening role rather than claiming unsupported Device Owner behavior.
- **Stage 5:** Scoped event-driven Accessibility guards remain best-effort and depend on Android/OEM UI. Hardware shortcut interception is not guaranteed. The watchdog reports unavailable required services; it does not replace Android's service lifecycle.
- **Stage 6:** App catalog summary counts, search, User/System/Blocked/Disabled filters, direct Hide/Disable/Suspend/Uninstall controls, essential-app protection, auto-disable receiver, update notifications, split-archive PackageInstaller, Play Store controls, app-action restrictions and App Info Accessibility guards are included. System/OEM/API behavior still requires physical-device verification.

## Carried-Forward Features to Preserve

- The Hebrew-first RTL Compose application, English language option, AMOLED Dark/Light themes, favorites, counters, checkbox mode, responsive navigation, and onboarding flow remain in place.
- Category 1 Device Owner policies include Wi-Fi lock/allowlist, physical-media mount blocking, USB file-transfer restriction, debugging/ADB restriction, and Safe Mode restriction. Platform-unavailable mobile-data-only blocking remains explicitly unavailable rather than falsely claimed.
- Existing parental controls include per-app App Info actions, WhatsApp/WhatsApp Business Updates/Status/Channels redirection, and selected-app WebView/video controls. Accessibility processing remains local and does not store or transmit screen contents.
- Preserve the GitHub Releases updater, Room-backed event/crash logs, PackageInstaller flow, NetFree certificate manager, Android Enterprise app catalog, factory-reset provisioning QR, and phone-to-phone Wireless ADB/Device Owner setup.
- Device Owner-only actions remain visibly gated and report Android/OEM limitations. Do not silently grant privileges, bypass system consent, or claim VPN approval starts a VPN tunnel.

## v0.6.3 Startup Crash Fix

`versionName = "0.6.3"`, `versionCode = 15`. On Android 13 and later, only query the Wi-Fi SSID policy when Manul is an owner; ordinary installs otherwise throw a `SecurityException` during Compose's first composition. Camera and screen-capture policy checks query the effective policy without requiring an active admin. The application uncaught-exception handler writes `files/crash_trace.txt` and attempts to open a non-exported, native View fallback in a separate process before delegating to Android's crash handler. Android may restrict background activity launches; the trace stays in private app storage if the fallback cannot open. This does not cover process termination without an uncaught exception.

Release builds keep `isMinifyEnabled = false` and `isShrinkResources = false`. Room uses `fallbackToDestructiveMigration()`. If `EncryptedSharedPreferences` cannot be opened, the app reports the failure and preserves the existing encrypted data rather than deleting it or silently using plaintext preferences. The release workflow installs the signed APK on API 30 and 33 emulators, checks that MainActivity remains alive without fatal exceptions for eight seconds, and tests the native fallback with an injected crash. Publishing `v0.6.3` requires successful verification and all four persistent `MANUL_STORE_BASE64`, `MANUL_STORE_PASSWORD`, `MANUL_KEY_ALIAS`, and `MANUL_KEY_PASSWORD` repository secrets. CI may use a temporary key for testing only. The v0.6.2 release used a temporary key, so v0.6.3 cannot upgrade it in place; reinstalling can erase data, and Device Owner installations may need a factory reset.

## Complete Submitted Specification — Parts 1–4

### Core mission

This repository is the canonical implementation specification and verification record for Manul (`com.manul.lock`). The app must retain a Hebrew-first RTL interface, full English toggle, AMOLED Dark default (`#090D12`) and Light Mode (`#F1F5F9`, accessible text), zero animations, independent favorites and OFF-by-default restrictions, Device Owner/Accessibility/VPN support, event-driven behavior, and universal gamepad/keyboard/mouse navigation. The first supported release series continues from `0.X.Y`; stage work stops after each release for real-device validation.

### Category 1 — Network, NetFree, firewall and content

Wi-Fi lock and allowlist; mobile-data-only block while preserving voice/SMS/Wi-Fi; NetFree-only VPN verification; NetFree CA install and weekly update; Local VPN master/always-on controls; seven blocklists (NSFW, gambling, social/video, anti-bypass, phishing/malware, ads/trackers, WhatsApp media); custom domain/IP rules, keyword/DNS rules, SafeSearch, metadata-only destination log, per-app firewall, external SD/USB media block, charge-only USB, ADB restrictions, and safe-mode block. All controls default OFF.

### Category 2 — System, screen and display

Location, NFC, Bluetooth, camera/microphone, rotation, Quick Share, airplane mode, tethering, mobile/APN, cell broadcasts, printing, auto time/timezone, capture controls, assist/autofill, keyguard/wallpaper/icon/volume, lockscreen notifications/error dialogs/VPN/Private DNS, password change, users/accounts/work profile, credential and reset controls, custom FRP, watermark, status bar/SystemUI, hardware-key guards, keyword guard, granular Settings submenu blocking, and backup-service control. All restrictions default OFF.

### Category 3 — Communications

Incoming-call, outgoing-call, and SMS/MMS restrictions default OFF.

### Category 4 — App management and content

App hide/disable/uninstall catalog, new-app auto-disable with essential-app exemptions, update notifications, uninstall protection, APK/APKS/XAPK/APKM PackageInstaller, Play Store control, WhatsApp Updates/Channels/Status guards, app/action locks, Open/Disable/Force-Stop/Clear-Data guards, WebView/video/external-video blockers, Shorts/Reels blockers, and whitelist-only browser.

### Category 5 — Console and kiosk

Horizontal console with external-display detection, TV mode, notch spacer, prompt style, gamepad/keyboard/mouse controls, drawer/pinning/app termination, bottom bar and controls; single-app/single-website and multi-app/web kiosk grids, folders, clock/Hebrew/Gregorian/Parashat, wallpapers, LockTask, power control and customized quick drawer.

### Category 6 — Self-protection and maintenance

Supabase-based two-way protection/settings management, approved managers, queued settings sync, chat and notifications; watchdog, tiered passwords/PIN/QR/NFC, anti-tamper, maintenance, health checks, reset/removal controls, and JSON backup/restore. No remote screen viewing, screen sharing or physical touch/navigation control. Basic anti-tamper is OFF by default.

### Category 7 — App Center and updates

GitHub Releases Stable/Prebuild channels, updates-disable control, silent-authorized PackageInstaller updates, Google account/WebView integration, F-Droid/Aurora updates, Update All, ignored apps, split APK support, and update/changelog UI.

### Category 8 — Scheduler and automation

Custom user-created time rules only: manually selected days, wheel-based start/end times, selected apps and supported actions/modes. No built-in presets, daily quotas, Shabbat/holiday automation, location or geofencing. Preserve existing schedule data and rule behavior.

### Release verification contract

Before any release: save and maintain this file, audit every source file and TODO/stub/crash, build `assembleRelease`, run API 30/33 emulator launch verification, install `app-release.apk`, launch `MainActivity`, wait 8 seconds, verify `pidof com.manul.lock`, reject any `FATAL EXCEPTION`, verify `CrashFallbackActivity` for post-onCreate crashes and the GitHub report button, bump stage versions exactly, push `main`, publish the matching GitHub Release, and stop after each stage for real-device testing. Do not silently claim Android/OEM capabilities that are unavailable.


## Verbatim user specification (historical snapshot)

אני שולח לך את האפיון המלא, הסופי והבלתי-מקוצר לבניית אפליקציית אנדרואיד בשם "מנעול" (Manul) ב-6 חלקים (חלק 1 מתוך 6). אל תתחיל לכתוב קוד עדיין — רק אשר שקלטת וחכה לחלק 6.

בוא נבנה ביחד אפליקציית שליטה, הקשחה וסינון מתקדמת לאנדרואיד בשם "מנעול" (Manul) ב-Kotlin 2.0+ ו-Jetpack Compose עם Compose Compiler Gradle Plugin, שם חבילה `com.manul.lock`, שתתמוך באנדרואיד 8.0 עד 16 (minSdk 26, targetSdk 35/36). האפליקציה מבוססת על Device Owner, Accessibility Service ו-Local VPN.

כללי ברזל:
1. בדיקת סביבה, GitHub ותיעוד (`CLAUDE.md` ו-`SPEC_MASTER.md`): לפני כתיבת קוד, בדוק נתיב Android SDK, גרסת JDK, Gradle, חיבור Git ו-GitHub CLI (`gh auth status`) ואת כתובת המאגר המקושר (`a0556750456-eng/CLAUDE.md`). שמור ותחזק לאורך כל הפיתוח את קובץ `CLAUDE.md` ואת קובץ הגיבוי הנעול `SPEC_MASTER.md` בשורש הפרויקט לתיעוד מלא של כל 8 הקטגוריות והשלבים שהושלמו.
2. מפתח חתימה קבוע (Keystore): הגדר מפתח חתימה קבוע ב-`build.gradle.kts` / GitHub Actions כך שכל גרסה עתידית תיחתם באותו מפתח לעדכונים חלקים ללא שגיאת התנגשות חבילות.
3. ארכיטקטורה, מתגים כבויים בברירת מחדל, תאימות Android 8.0–16 וסוללה:
   - כלל מתגים וברירת מחדל: כל פונקציה, חסימה או הגבלה בכל 8 הקטגוריות (למעט ההגנה העצמית הבסיסית של "מנעול" עצמה) חייבת להיות נשלטת דרך מתג הדלקה/כיבוי עצמאי (Switch כברירת מחדל — או Checkbox אם הופעל מתג "השתמש בתיבות סימון במקום מתגים") לצד כוכבית ☆ למועדפים בכל שורה, ועם כותרת ותיאור ברורים בעברית — וכל המתגים יהיו כבויים (`false`) כברירת מחדל בהפעלה הראשונה.
   - אחסון: `Room Database` (עם KSP במקום kapt) ללוחות זמנים, יומן תקלות, יומן יעדי רשת ורשימות חסימה גדולות, עם `.fallbackToDestructiveMigration()`; `EncryptedSharedPreferences` לסיסמאות וטוקנים (עם תאימות מלאה ל-`minSdk 26` והגנת `try-catch`).
   - תאימות Android 8.0 (API 26) עד Android 16: הפעל `coreLibraryDesugaring` ב-`build.gradle.kts` לתמיכה מלאה ב-`java.time`. עטוף כל פקודת Device Owner שדורשת API 28+/30+ (כמו `setPackagesSuspended`, `setStatusBarDisabled`, `setAutoTimeEnabled`, `setFactoryResetProtectionPolicy`) בבדיקת `Build.VERSION.SDK_INT` בטוחה, וספק חלופה דרך שירות הנגישות באנדרואיד 8. הגדר במניפסט `foregroundServiceType` מדויק (`specialUse` / `systemExempted` / `connectedDevice`) כולל הרשאות תואמות ותגית `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`, וטיפול ב-`POST_NOTIFICATIONS` ו-`SCHEDULE_EXACT_ALARM`.
   - Event-Driven Architecture: אפס לולאות רקע רציפות (`while(true)` / Polling) ואפס `WakeLock` מיותר. שירות הנגישות יאזין לאירועים ממוקדים בלבד (`TYPE_WINDOW_STATE_CHANGED`, `TYPE_WINDOW_CONTENT_CHANGED`, `TYPE_VIEW_CLICKED`), ו-`AlarmManager.setExactAndAllowWhileIdle` יופעל רק בנקודות המעבר של לוחות הזמנים. אפס `// TODO` או קוד דמה.
4. מספור גרסאות תלת-ספרתי, בדיקת אמולטור ופרסום ל-GitHub: התחל מ-`0.1.0` (`versionCode = 1`). מעבר שלב יעלה את הספרה השנייה (`0.2.0` ... עד `1.2.0`), ותיקון בתוך שלב יעלה את השלישית (`0.1.1`). לפני פרסום Release ב-GitHub Actions, הרץ בדיקת אמולטור אוטומטית (`reactivecircus/android-emulator-runner`) שמתקינה את ה-APK, פותחת את `MainActivity`, מוודאת שהתהליך חי ושאין קריסה ב-`logcat`, ורק אז מפרסמת Release ועוצרת לבדיקת מכשיר.
5. שרידות בהפעלה מחדש: `BroadcastReceiver` ל-`LOCKED_BOOT_COMPLETED` ו-`BOOT_COMPLETED` (כולל מתג להצגת הודעה קצרה לאחר אתחול המכשיר). במהלך שלבים 1 עד 11 השאר את מתגי הסיסמה כבויים בברירת מחדל עד שלב 12.
6. עיצוב רספונסיבי ותמיכה מלאה בשלט משחק, מקלדת ועכבר בכל תפריטי האפליקציה (מ-2.5" עד 9" טאבלטים ומסך חיצוני / Samsung DeX):
   - התאמה אוטומטית באמצעות `BoxWithConstraints` / `WindowSizeClass` לכל גודל ויחס מסך. מסכים קטנטנים (2.5"–3.5"): גופנים קומפקטיים וגלילה מלאה (`verticalScroll`). טאבלטים (עד 9") ומסך חיצוני: פריסת 2–3 עמודות רחבה ו-`android:resizeableActivity="true"`.
   - ניווט מלא בשלט משחק (D-Pad/סטיק), מקלדת חיצונית ועכבר בכל המסכים (דשבורד, הגדרות, חלוניות, רשימות וקיוסק): `focusable` עם מסגרת הדגשה בולטת (`Focus Indication`), גלילה אוטומטית לפריט המסומן (`BringIntoViewRequester`), הפעלה ב-`Enter`/`Space`/`DPAD_CENTER`/כפתור `A`, חזרה ב-`Escape`/`Backspace`/כפתור `B`, ותמיכה מלאה בגלגלת וריחוף עכבר (`Hover`).

תשתית, עיצוב ומסך פתיחה:
- מיתוג: שם האפליקציה במכשיר ובכל המסכים **"מנעול"** (ובאנגלית **Manul**), עם אייקון וקטורי נקי של מנעול ומגן בצבעי כחול-פלדה (`#38BDF8`) ואזמרגד (`#10B981`).
- ערכות נושא ואפס אנימציות: עברית (`iw`/`he`) + יישור מלא לימין (`RTL`) כברירת מחדל + אנגלית. מצב כהה AMOLED (`#090D12` רקע, `#141A22` כרטיסיות עם מסגרת `#232D3B`, טקסט בהיר וקריא `#F8FAFC` / `#CBD5E1`) כברירת מחדל + מצב בהיר (`#F1F5F9` רקע, `#FFFFFF` כרטיסיות). אפס אנימציות מעבר או טעינה.
- מבנה מסך הבית הראשי:
  1. סרגל עליון: כותרת "מנעול", כפתור החלפה מהירה כהה/בהיר, אייקון מידע וכלים (`ⓘ`), ואייקון הגדרות החירום הקבוע.
  2. כרטיס "סטטוס הגנה": טבעת התקדמות סטטית עם מספר ההגנות הפעילות מתוך הכלל, תצוגה מקדימה של 4 ההגנות הפעילות האחרונות + כפתור מתקפל "הצגת כל ההגנות (X)".
  3. כרטיס כניסה ל"ניהול הגדרות" (רשת 8 הקטגוריות ב-2 עמודות עם תג מונה חי `פעילות: X / Y`, מועדפים וחיפוש מהיר) וכרטיס כניסה ל"מרכז האפליקציות" (עם נקודת התראה אדומה קטנה כשיש עדכונים ממתינים).
  4. חלונית מידע וכלים מהירים (`ⓘ`): לוגו "מנעול", בורר שפה (עברית/English), גרסה נוכחית, כפתור "בדיקת עדכונים" מול GitHub + בחירת ערוץ עדכון (יציב/Prebuild), כפתור גישה להתקנת "תעודות נטפרי", מתג בחירת צד הפקדים (ימין/שמאל), מתג "השתמש בתיבות סימון (במקום מתגים)", וכפתור "יומן תקלות (Logs)" (עם שמירת קריסות אוטומטית ב-Room וכפתור שליחת דיווח תקלה ישירות ל-GitHub Issues).
- אשף הגדרה ראשוני (Onboarding): בדיקת הרשאות חסרות (נגישות, התראות, תזמונים מדויקים, מיקום, סוללה ללא הגבלה, הצגה מעל אפליקציות אחרות, Device Owner) עם כפתור ישיר ב-`try-catch` בטוח לכל מסך, בדיקת חשבונות קיימים ב-`AccountManager` עם התראה להסרתם הזמנית לפני `dpm set-device-owner`, זיהוי אוטומטי (`NsdManager`) + התראת הזנה ישירה (`RemoteInput` לקוד 6 ספרות) ל-Wireless ADB באנדרואיד 11+ לצד מדריך USB למחשב לאנדרואיד 8–10, והפעלה אוטומטית של הגנה עצמית (`setUninstallBlocked`) על "מנעול".

---

המשך האפיון המלא (חלק 2 מתוך 6 — אל תתחיל לכתוב קוד עדיין, חכה לחלק 6):

תוכנית 12 השלבים:
- שלב 1 (0.1.0): שלד, עיצוב AMOLED Dark/Light רספונסיבי, לוגו מנעול ומגן, מסך הבית, אשף הרשאות כולל `AccountManager`, זיהוי אוטומטי (`NsdManager`) + התראת הזנה ישירה (`RemoteInput`) ל-Wireless ADB ומדריך USB, והגנה עצמית על "מנעול".
- שלב 2 (0.2.0): עדכון עצמי מ-GitHub Releases API (ערוץ יציב/Prebuild, השבתת כל העדכונים, התקנה שקטה דרך PackageInstaller, הצגת עדכוני "מנעול" גם במרכז האפליקציות), יומן תקלות אוטומטי + דיווח ל-GitHub Issues, בחירת שפה, תיבות סימון, וצד הפקדים (ימין/שמאל).
- שלב 3 (0.3.0): חסימות רשת וחומרה בסיסיות (קטגוריה 1 סעיפים 1–2 ו-6–9) + מוני חסימות פעילות ומועדפים (☆).
- שלב 4 (0.4.0): הקשחת הגדרות ותקשורת (קטגוריה 2 סעיפים 1–22 ו-27 + קטגוריה 3).
- שלב 5 (0.5.0): שירות נגישות וחסימת מסכים, תפריטים ומקשים (קטגוריה 2 סעיפים 23–26 + Anti-Tamper + Fail-Safe Watchdog).
- שלב 6 (0.6.0): ניהול וחסימת אפליקציות (קטגוריה 4 סעיפים 1–6 ו-8–9).
- שלב 7 (0.7.0): חסימת וידאו כללית וחיצונית, Shorts/Reels, WebView פנימי, דפדפן מנעול מסונן Whitelist-Only, וערוצים/סטטוסים בוואטסאפ (קטגוריה 4 סעיפים 7 ו-10–14).
- שלב 8 (0.8.0): מרכז האפליקציות ועדכונים (קטגוריה 7).
- שלב 9 (0.9.0): לאונצ'ר ומצבי קיוסק (קטגוריה 5).
- שלב 10 (1.0.0): לוחות זמנים, מסלולים, מכסות שימוש, שבת וחגים ומיקום (קטגוריה 8).
- שלב 11 (1.1.0): נטפרי, חומת אש וסינון תכנים (קטגוריה 1 סעיפים 3–5).
- שלב 12 (1.2.0): שליטה מרחוק, תחזוקה, תקינות מכשיר, גיבוי וסיסמאות/QR/NFC (קטגוריה 6).

קטגוריה ראשונה: חסימות רשת, נטפרי, חומת אש וסינון תכנים (לכל סעיף מתג הדלקה/כיבוי עצמאי — ברירת מחדל: כולם כבויים)
1. מתג חסימת Wi-Fi מלאה (כיבוי ומניעת הדלקה דרך Device Owner `DISALLOW_CONFIG_WIFI`) + מתג נפרד למצב "רשימת רשתות Wi-Fi מותרות" (Wi-Fi Allowlist): אפשרות להגדיר רשתות Wi-Fi ספציפיות (SSID) שאושרו מראש ולחסום התחברות לכל רשת אחרת.
2. מתג חסימת אינטרנט סלולרי (SIM / Mobile Data): חוסם גלישה בנתונים סלולריים בלבד, בעוד שיחות טלפון, הודעות SMS וחיבור Wi-Fi ממשיכים לעבוד כרגיל.
3. מתג מצב נטפרי בלבד: חסימת אינטרנט כללית שמשאירה גישה פתוחה לרשתות שזוהו באמצעות שרת החיבור של נטפרי (`https://api.internal.netfree.link/user/0`) דרך ה-VPN המקומי.
4. התקנה ועדכון אוטומטי של אישורי נטפרי (כפתור התקנה מיידית + מתג לעדכון אוטומטי שבועי): מנגנון שמוריד את אישור האבטחה הרשמי של נטפרי דרך HTTPS מכתובת `https://netfree.link/netfree-ca.crt` ומתקין אותו במערכת באמצעות `DevicePolicyManager.installCaCert()` רק לאחר אישור מפורש.
5. מנוע סינון תכנים וחומת אש מתקדמת (Local VPN + Always-on VPN + DNS & IP Firewall):
   - מתג ראשי לסינון אתרים בכל המכשיר + מתג לאכיפת **Always-on VPN** (`setAlwaysOnVpnPackage`) למניעת ניתוק ידני + הצגת חותמת זמן של עדכון הרשימות האחרון ומונה כמות דומיינים פעילים בכל קטגוריה.
   - 7 קטגוריות סינון מוכנות (לכל אחת מתג עצמאי ועדכון אוטומטי כל 24 שעות ב-WorkManager):
     א. תכנים אסורים ומבוגרים (NSFW — `https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/domains/nsfw.txt`)
     ב. הימורים והתמכרויות (Gambling — `https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/domains/gambling.txt`)
     ג. רשתות חברתיות ווידאו (Social & Video — `https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/domains/social.txt`)
     ד. עקיפת סינון (Anti-Bypass: שירותי VPN, פרוקסי, DoH/DoT פורט 853 ו-QUIC UDP 443)
     ה. אתרים מתחזים ומזיקים (Phishing & Malware — `https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/domains/tif.txt`)
     ו. פרסומות ומעקבים (Ads & Trackers — `https://big.oisd.nl/domainswild` + `https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/domains/pro.txt`)
     ז. חסימת מדיה בוואטסאפ (`mmg.whatsapp.net`, `media.f*.fna.whatsapp.net`)
   - ניהול רשימות אישיות: הוספת אתרים (כולל תת-דומיינים) וכתובות IP ישירות ל-Blacklist (אתרים שייחסמו) או ל-Whitelist (אתרים שלא ייחסמו), עם כפתור מחיקה/החרגה לכל שורה.
   - מתג אכיפת חיפוש בטוח (Forced SafeSearch) ברמת ה-DNS (Google, Bing, DuckDuckGo, YouTube Restricted Mode) + מתג חסימה לפי מילות מפתח (Keyword Blocking) ב-DNS ובשורת החיפוש בדפדפנים.
   - חומת אש לפי אפליקציה וניטור תעבורה (Per-App Firewall — שתי לשוניות: "אפליקציות" ו-"יעדים אחרונים"):
     * לשונית **אפליקציות**: מתג הפעלה/כיבוי לחומת האש פר-אפליקציה, מתג סינון לכל אפליקציה, ואשף **"חסימת אתר באפליקציה"** ("התחל" — בחירת אפליקציה וזיהוי אוטומטי או הקלדה של הדומיינים שלה לחסימה ספציפית בתוך אותה אפליקציה בלבד).
     * לשונית **יעדים אחרונים (Live Metadata Log)**: תיעוד חי של מטא-דאטה בלבד (שם אפליקציה, Domain, כתובת IP, פורט והחלטה: מותר / חסום / נוטר — ללא שמירת תוכן התעבורה), עם שורת חיפוש, סינון לפי החלטה (`הכול / מותר / חסום / נוטר`), חסימה/התרה בלחיצה מתוך היומן, ותפריט שלוש נקודות עם **"מסלולים"**, **"הוספת כלל מתקדם"** (אפליקציה + דומיין/IP + פורט), ו**"מחיקת היסטוריית היעדים"**.
6. מתג חסימת מדיה חיצונית: מונע קריאה של כרטיסי זיכרון (SD) והתקני אחסון **USB OTG** (`DISALLOW_MOUNT_PHYSICAL_MEDIA`).
7. מתג חסימת העברת קבצים ב-USB: מגביל חיבור USB למחשב למצב "טעינה בלבד" (ללא העברת קבצים ו-ADB — `DISALLOW_USB_FILE_TRANSFER`).
8. מתג חסימת מצב מפתחים ופקודות ADB (`DISALLOW_DEBUGGING_FEATURES`).
9. מתג חסימת אתחול למצב בטוח (`DISALLOW_SAFE_BOOT`).

---

המשך האפיון המלא (חלק 3 מתוך 6 — אל תתחיל לכתוב קוד עדיין, חכה לחלק 6):

קטגוריה שנייה: הקשחת הגדרות מערכת, מסך ותצוגה (סעיפים 1–27 — כולם כבויים בברירת מחדל)
1. מתג נעילת מצב מיקום (Location — מונע כיבוי GPS או שינוי הגדרות מיקום, `DISALLOW_CONFIG_LOCATION`).
2. מתג נעילת NFC.
3. מתג נעילת Bluetooth (`DISALLOW_BLUETOOTH`).
4. מתגים נפרדים לחסימת מצלמה ומיקרופון: מתג **"חסימת מצלמה"** (`setCameraDisabled` — מונע גישה לכל המצלמות במכשיר) ומתג נפרד **"חסימת מיקרופון"** (מונע גישה למיקרופון בכל האפליקציות).
5. מתג נעילת סיבוב מסך.
6. מתג חסימת שיתוף קבצים בבלוטוס ושיתוף מהיר (`DISALLOW_BLUETOOTH_SHARING` — Nearby Share / Quick Share).
7. מתג נעילת מצב טיסה (`DISALLOW_AIRPLANE_MODE` — מניעת שינוי מהתריס ומההגדרות).
8. מתג חסימת נקודה חמה / שיתוף אינטרנט (Hotspot / Tethering Lock) דרך `DISALLOW_CONFIG_TETHERING`.
9. מתג חסימת שינוי הגדרות סלולר ו-APN (`DISALLOW_CONFIG_MOBILE_NETWORKS`).
10. מתג חסימת הגדרות שידור סלולרי והתראות חירום (`DISALLOW_CONFIG_CELL_BROADCASTS`).
11. מתג חסימת הדפסה מהמכשיר (`DISALLOW_PRINTING` — מונע הדפסת מסמכים ותמונות).
12. מתג נעילת תאריך, שעה ואזור זמן אוטומטיים (`setAutoTimeEnabled`).
13. מתגים נפרדים לחסימת צילומי והקלטת מסך (`setScreenCaptureDisabled`), חסימת לכידת תוכן מסך לצד שלישי, חסימת שליחת תוכן מסך לעוזר קולי/AI (`DISALLOW_ASSIST`), וחסימת שירותי מילוי אוטומטי (`DISALLOW_AUTOFILL`).
14. מתגים נפרדים להשבתת מסך הנעילה (`setKeyguardDisabled`), חסימת שינוי טפט (`DISALLOW_SET_WALLPAPER`), חסימת שינוי תמונת פרופיל (`DISALLOW_SET_USER_ICON`), וחסימת שינוי עוצמת שמע (`DISALLOW_ADJUST_VOLUME`).
15. מתגים נפרדים לחסימת תצוגת התראות במסך הנעילה (`KEYGUARD_DISABLE_SECURE_NOTIFICATIONS`), חסימת דיאלוג שגיאות מערכת (`DISALLOW_SYSTEM_ERROR_DIALOGS`), ונעילת VPN ו-Private DNS.
16. מתג חסימת שינוי סיסמת המכשיר (מניעת שינוי קוד/תבנית נעילת המסך).
17. מתגים נפרדים לחסימת הוספת משתמשים/אורחים/פרופילים (`DISALLOW_ADD_USER`) ולחסימת הסרת משתמשים קיימים (`DISALLOW_REMOVE_USER`).
18. מתגים נפרדים לחסימת שינוי חשבונות (`DISALLOW_MODIFY_ACCOUNTS` — מניעת הוספה/הסרה של חשבונות Google וכו') ולחסימת הסרת פרופיל עבודה (`DISALLOW_REMOVE_MANAGED_PROFILE`).
19. מתג חסימת התקנה וניהול של אישורי אבטחה / Certificates (`DISALLOW_CONFIG_CREDENTIALS`).
20. מתגים נפרדים לחסימת איפוס יצרן (`DISALLOW_FACTORY_RESET`), איפוס רשת (`DISALLOW_NETWORK_RESET`) ואיפוס העדפות אפליקציות/מסך אפשרויות איפוס בנגישות.
21. הגנת איפוס מתקדמת — FRP (`FactoryResetProtectionPolicy`): מתג **"הגנת איפוס (FRP)"** + מסך **"הגדר FRP מותאם אישית"** לניהול רשימת חשבונות Google מורשים שרק הם יוכלו להפעיל את המכשיר לאחר איפוס חומרה.
22. סימן מים (Watermark): מתג **"סימן מים"** + מסך **"עיצוב סימן המים"** להצגת טקסט שקוף או חותמת של "מנעול" מעל כל המסכים (Overlay) כדי שיראו שהמכשיר מסונן, עם שליטה בטקסט, בצורה, בעוצמת השקיפות, במיקום ובגודל.
23. מתג חסימת עריכת תריס וכפתור הגדרות בתריס (`com.android.systemui`) + מתג נפרד להשבתת שורת הסטטוס ותריס ההתראות הרגיל של המערכת לגמרי (`setStatusBarDisabled`).
24. מתג **הגנת מקשי צד ותפריט כיבוי (Hardware Buttons Guard)**: חוסם דרך שירות הנגישות פתיחה של תפריט הכיבוי/אתחול (`GLOBAL_ACTION_POWER_DIALOG` / חלונות תפריט כיבוי של המערכת) וצילומי מסך בלחיצה משולבת על מקשי החומרה.
25. מתג **סינון מילות מפתח על המסך (On-Screen Keyword Guard)**: מתג הפעלה/כיבוי + רשימת מילים וביטויים אסורים. שירות הנגישות יזהה הקלדה של מילים אלה בשדות טקסט/חיפוש ויאפס מיד את השדה או יבצע חזרה אחורה (100% מקומי על המכשיר ללא שליחת מידע החוצה).
26. **חסימת כניסה פרטנית לתפריטי הגדרות המערכת (Settings Menu Blocker):** תת-תפריט בקטגוריה 2 הכולל מתג נפרד (כבוי בברירת מחדל) לכל סעיף בהגדרות המערכת (מזוהה ונחסם מיידית דרך שירות הנגישות עם `GLOBAL_ACTION_BACK`):
    - חסימת שורת "חיפוש בהגדרות" בראש מסך ההגדרות (למניעת עקיפה).
    - מתגים נפרדים לכל תפריט: "רשת ואינטרנט", "מכשירים מחוברים", "אפליקציות", "התראות", "סוללה", "אחסון", "צליל ורטט", "תצוגה", "טפט וסגנון", "נגישות", "אבטחה ופרטיות", "מיקום", "בטיחות ומקרי חירום", "סיסמאות, מפתחות גישה וחשבונות", "שימוש חכם בדיגיטל ובקרת הורים", "Google (שירותים והעדפות)", "מערכת", "מידע על הטלפון", "הפעלה וכיבוי מתוזמן", וכן תפריטי החומרה של המכשיר: "מפתח חכם (Smart Key)", "Smart Assistant", "Smart Controls" ו-"Memory Expansion".
27. **ניהול שירות הגיבוי של אנדרואיד (`setBackupServiceEnabled`):** מתג להפעלה או השבתה של שירות הגיבוי המובנה של המערכת בזמן ש-Device Owner פעיל (מאפשר לגיבוי Google לעבוד כרגיל כשמופעל).

קטגוריה שלישית: תקשורת (לכל סעיף מתג עצמאי כבוי בברירת מחדל)
1. מתג חסימת שיחות נכנסות.
2. מתג חסימת שיחות יוצאות.
3. מתג חסימת קבלת ושליחת הודעות SMS.

---

המשך האפיון המלא (חלק 4 מתוך 6 — אל תתחיל לכתוב קוד עדיין, חכה לחלק 6):

קטגוריה רביעית: ניהול וחסימת אפליקציות ותוכן (סעיפים 1–14 — כולם כבויים בברירת מחדל)
1. אפליקציות חסומות (לשונית "חסימה והסרה" בתוך מרכז האפליקציות וגם נגיש מהגדרות):
   - כרטיס סיכום עליון (כמות חסומות, מושבתות, ומוצגות), חיפוש, וסרגל סינון מהיר (משתמש / מערכת / חסומות / מושבתות).
   - בכל כרטיס אפליקציה מופיעים השם, `packageName`, ו-3 כפתורים ברורים: **חסימה (הסתרה מלאה - Hide)**, **השבתה (Disable)**, ו**הסרה (Uninstall)**.
   - אפליקציות מערכת חיוניות (System UI, שירותי Google Play, חייגן, הגדרות ו"מנעול") מוגנות מפני הסרה או השבתה — עבורן תתאפשר רק "חסימה/הסתרה" (Hide).
2. השבתה אוטומטית מקומית של אפליקציות חדשות: מתג הפעלה/כיבוי (כבוי בברירת מחדל) — כאשר פעיל, כל אפליקציה חדשה שמותקנת או מתווספת מושבתת/מושעית אוטומטית מקומית במכשיר עד לאישור ידני מתוך "מנעול". כלל בטיחות: חייגן (Dialer), מקלדות (Keyboards/IME) ואפליקציות מערכת חיוניות מוחרגות אוטומטית ולעולם אינן נחסמות.
3. מתג התראות עדכונים: הפעלה/כיבוי של התראות על עדכונים זמינים (כבוי בברירת מחדל).
4. הגנה מהסרה (רשימה פרטנית): רשימת אפליקציות לבחירה שעליהן מופעלת הגנה ממחיקה (`setUninstallBlocked`).
5. מתקין אפליקציות פנימי (כפתור `+` בראש מרכז האפליקציות): התקנה ועדכון של קבצי APK, APKS, XAPK ו-APKM ישירות מתוך המכשיר (דרך PackageInstaller API), כולל רישום האפליקציה לפתיחת קבצים אלה ישירות מסייר הקבצים.
6. חסימה או הסתרה של חנות האפליקציות: מתג להשבתת Google Play, ומתג נפרד להסתרת האייקון שלה תוך השארתה פעילה ברקע (שניהם כבויים בברירת מחדל).
7. חסימת ערוצים וסטטוסים בוואטסאפ (דרך שירות הנגישות): שני מתגים נפרדים (כבויים בברירת מחדל) המזהים כניסה ללשונית "עדכונים / ערוצים" או למסך צפייה בסטטוסים בתוך וואטסאפ (`com.whatsapp`), ומבצעים מיידית חזרה למסך הצ'אטים הראשי.
8. מתגים נפרדים לחסימת פעולות על אפליקציות אחרות (כבויים בברירת מחדל, בעוד אפליקציית "מנעול" עצמה מוגנת תמיד):
   - מתג לחסימת התקנת אפליקציות ממקורות חיצוניים/קבצים (`DISALLOW_INSTALL_UNKNOWN_SOURCES`).
   - מתג נפרד לחסימת הסרת אפליקציות באופן גורף (`DISALLOW_UNINSTALL_APPS`).
   - מתג נפרד לחסימת השבתה והעברה לארכיון (Disable & Archive): חסימה דרך שירות הנגישות של לחיצה על כפתור "השבת" (Disable) או "העברה לארכיון" (Archive) במסך פרטי האפליקציה בהגדרות עבור אפליקציות אחרות.
   - מתג נפרד לחסימת עצירה מאולצת ומחיקת נתונים: חסימה דרך שירות הנגישות של לחיצה על "אלץ עצירה" (Force Stop) ו-"נקה אחסון/נתונים" (Clear Data) בהגדרות עבור אפליקציות אחרות.
9. חסימת כפתור "פתיחה" (Open) מתוך מסך הגדרות האפליקציה: מתג הפעלה/כיבוי (וכן אפשרות לבחור אפליקציות ספציפיות) שחוסם דרך שירות הנגישות לחיצה על כפתור "פתיחה" (Open) כאשר נמצאים בתוך מסך "פרטי אפליקציה" (App Info) בהגדרות המערכת (`com.android.settings`), ובנוסף מאפשר להפעיל השעיית חבילה (`setPackagesSuspended`).
10. חסימת דפדפנים פנימיים: חסימת גישה ל-System WebView דרך ה-VPN המקומי וזיהוי/סגירה של מסכי דפדפן פנימי דרך שירות הנגישות (מתג הפעלה/כיבוי כבוי בברירת מחדל).
11. מתג חסימת ניגון וידאו כללית (דרך שירות הנגישות): מתג הפעלה/כיבוי (כבוי בברירת מחדל). מזהה פתיחה של רכיבי נגן וידאו (VideoView, SurfaceView או נגני מדיה באפליקציות), מבצע חזרה/סגירה מיידית ומקפיץ הודעה: `"ניגון וידאו חסום במכשיר"`.
12. מתג חסימת הפעלת וידאו מאחסון חיצוני (כיבוי/הדלקה — כבוי בברירת מחדל): חוסם הפעלת קבצי וידאו (mp4, mkv, avi וכו') מתוך כרטיס SD או התקן USB חיצוני, סוגר את הנגן ומקפיץ התראה: `"הפעלת וידאו מאחסון חיצוני חסומה"`.
13. מתגי חסימת סרטונים קצרים בלבד (YouTube Shorts & Instagram Reels Blocker — כבויים בברירת מחדל): שני מתגים נפרדים דרך שירות הנגישות המזהים מעבר ללשונית/נגן Shorts (`com.google.android.youtube`) או Reels (`com.instagram.android`), ומחזירים מיידית למסך הראשי של האפליקציה מבלי לחסום את האפליקציה כולה.
14. **"דפדפן מנעול" פנימי מסונן (Whitelist-Only Browser):** אריח/מסך דפדפן WebView פנימי ונקי בתוך "מנעול" המאפשר גלישה אך ורק לאתרים שהוגדרו ברשימת ה-Whitelist, עם חסימה מוחלטת של שורת כתובת חופשית, חסימת הורדת קבצים וחסימת חלונות קופצים (Pop-ups).

קטגוריה חמישית: לאונצ'ר ומצבי קיוסק (סעיפים 1–4 — מפורט)
1. מצב קונסולה (Manul Console Mode — מיתוג עצמאי של "מנעול", ללא מוזיקת רקע):
   - כפיית מצב אופקי גורף (Force Landscape על כל האפליקציות): נעילת סיבוב לרוחב (`USER_ROTATION` + כיבוי סיבוב אוטומטי) ושכבת ניהול כיוון (`WindowManager` עם `SCREEN_ORIENTATION_LANDSCAPE`) שתאלץ כל אפליקציה להיפתח במצב אופקי מלא, והחזרת הסיבוב המקורי ביציאה.
   - **הפעלה אוטומטית בחיבור למסך חיצוני (Auto-Console on HDMI/USB-C/DeX):** מתג הפעלה/כיבוי המזהה אוטומטית (`DisplayManager.DisplayListener`) חיבור מסך חיצוני ומפעיל את מצב הקונסולה, ומחזיר בניתוק.
   - ממשק לאונצ'ר אופקי במיתוג "מנעול": כרטיס ראשי גדול משמאל עם כפתור "הפעל", שורת אריחי משחקים/אפליקציות מלבניים אנכיים מימין עם תמונות עטיפה (גודל רגיל או גדול למסך טלוויזיה), ורקע Hero עליון מתחלף סטטי ללא אנימציות כבדות.
   - סרגל סטטוס עליון קבוע (Console HUD — אינטראקטיבי ונגיש בשלט): סמל "מנעול", לשוניות סינון מותאמות ("הכל", "משחקים", "אפליקציות", "כלים"), חיפוש מהיר, כפתור "הגדרות מכשיר" (`ACTION_SETTINGS`), כפתור "חשבון מקושר" (`ACTION_SYNC_SETTINGS`), קיצור בלוטוס, ונתונים חיים: שעה, אחוזי סוללה וטעינה, קליטה סלולרית, Wi-Fi ואייקון שלט מחובר.
   - הגדרות נוחות לקונסולה: מתג **"פתיחת אפליקציות במצב Android TV" (`Open Apps in Android TV Mode`)**, מתג **"ריווח למצלמה קדמית" (`Use Notch Spacer`)**, ובורר **"סמלי כפתורים"** (`A/B/X/Y` מול `✕/○/□/△`).
   - ניווט וקיצורי שלט משחק (Gamepad), מקלדת ועכבר: D-Pad/סטיק, A/X להפעלה, B/O לחזרה, L1/R1 ללשוניות, `Select` למגירת כל האפליקציות המלאה (להשאיר מסך בית נקי למועדפים), `Y`/`△` להצמדה/הסרה, כפתור Home בשלט לפתיחת התריס, ושילוב `Start + Select` לסגירה מיידית של האפליקציה הפעילה (`Force Stop` דרך Device Owner) וחזרה לקונסולה — כולל מיפוי כפתורים, סרגל קיצורים תחתון (Kill App, בהירות/ווליום, בלוטוס, DND, תפריט כיבוי/אתחול) וקיצורים למשחקי אימולטור (ROMs).
2. קיוסק לאפליקציה אחת או אתר אינטרנט בודד (Single App / Single Website Kiosk): הצמדה הרמטית (`startLockTask`) לאפליקציה בודדת או WebView נעול על כתובת URL בודדת (ללא שורת כתובת, חסימת הורדות וניווט מחוץ לאתר, יציאה דרך גלגל השיניים בראש המסך), Auto-Relaunch Watchdog ותגית שעה וסוללה.
3. קיוסק למספר אפליקציות ואתרים (Multi-App & Web Tiles Kiosk):
   - מסך בית נקי לאפליקציות שנבחרו + הוספת **"אתרים בקיוסק"** (`+ הוסף אתר`) כך שכל אתר מופיע כאריח ונפתח ב-WebView נעול המוגבל לדומיין ותתי-הדומיינים שלו.
   - בחירה בין תצוגת רשת (Grid 2–5 עמודות) לבין תצוגת רשימה מינימליסטית אנכית על רקע AMOLED שחור, תיקיות מותאמות, ווידג'ט שעון דיגיטלי עם תאריך עברי, תאריך לועזי והצגה אוטומטית של **פרשת השבוע**, וגלריית 15 רקעים מובנים באופליין + בחירת תמונה מהמכשיר.
4. הגבלות ואפשרויות שליטה מתקדמות בתוך הקיוסק:
   - מתג **"הגבלה מחמירה" (Strict Kiosk Lock)** + מתג **"אפשר כיבוי המכשיר"**.
   - **תריס שליטה מותאם אישית (Quick Settings Overlay) ובחירת מיקום פתיחה:** משיכה מלמעלה למטה או מקצה צד שמאל פנימה (ובקונסולה גם כפתור Home בשלט), לצד מתג להשבתת תריס המערכת הרגיל (`setStatusBarDisabled`).
   - **גישה מהירה בהקשה משולשת (Triple-Tap Corner Shortcut):** פתיחת תריס הקיוסק או חלונית הסיסמה ב-3 הקשות מהירות בפינה העליונה של המסך.
   - **התאמת פקדי התריס וכפתורי הפעולה:** קליטה סלולרית/נתונים, Wi-Fi, בלוטוס, מיקום, פנס, **מחיקת זיכרון (RAM / Kill Background Apps)**, ומחווני **שמע ובהירות (Sliders)**.
   - **כפתורי גישה ישירים בתריס השליטה:**
     * **כפתור "הגדרות מנעול":** כפתור ייעודי בראש התריס שמכניס ישירות למסך ההגדרות הראשיות של **"מנעול"** (דורש אימות של **סיסמת המנהל הראשית**).
     * **כפתור "הגדרות קיוסק":** כפתור נפרד בתריס שמכניס לניהול והגדרות הקיוסק (נפתח עם קוד הקיוסק הנפרד, סיסמת מנהל, או ללא סיסמה בהתאם להגדרה).

---

המשך האפיון המלא (חלק 5 מתוך 6 — אל תתחיל לכתוב קוד עדיין, חכה לחלק 6):

קטגוריה שישית: הגנה עצמית, ניהול מרחוק, תחזוקה, הרשאות והסרת ניהול

1. ניהול מרחוק — שיקוף מלא של הגדרות Manul (Remote Settings Mirror):
   - המנהל בוחר מכשיר מצומד ומאושר. נפתח ממשק Manul באותו מבנה ניווט, קטגוריות, מסכי משנה, שדות, מתגים, רשימות, חיפוש, מועדפים וכלי ניהול שקיימים במכשיר המנוהל.
   - אין לבנות מסך הגדרות מרוחק נפרד ומצומצם ואין להציג ערכים של מכשיר המנהל כאילו הם ערכי המכשיר המנוהל. מקור הנתונים בכל מסך חייב להיות המכשיר שנבחר.
   - המכשיר המנוהל מדווח תמונת מצב (snapshot) של הגדרות Manul בפועל, זמן עדכון, גרסת snapshot ומצב הרשאות/יכולות. הממשק המרוחק מציג את הערכים האחרונים שאושרו מהמכשיר.
   - שינוי של מתג, שדה, בחירה או רשימה בממשק המרוחק נשמר כטיוטה מקומית בלבד. המכשיר המנוהל אינו משתנה עד ללחיצה מפורשת על "שמירה". כפתור "ביטול" משליך את הטיוטה ומחזיר את הערכים שאושרו מהמכשיר.
   - בעת שמירה נשלחת חבילת שינויים אחת עם מזהה ייחודי וגרסת בסיס. לאחר אישור המנהל בצימוד הראשוני, שינויי הגדרות רגילים אינם דורשים אישור נוסף מהמכשיר המנוהל: הם נשמרים ב-Supabase ומיושמים אוטומטית כשהמכשיר חוזר לאינטרנט.
   - פקודות שינוי ממתינות עד 48 שעות מרגע יצירתן, כמו הודעות הצ׳אט. לאחר מכן הן מסומנות EXPIRED. לכל פריט נשמרים סטטוס, מזהה idempotency ותוצאת ביצוע; אין להציג הצלחה לפני ACK מהמכשיר.
   - ביטול הרשאת מנהל על ידי בעל המכשיר מבטל את כל הפקודות הממתינות של אותו מנהל ומונע את תפיסתן לביצוע. פקודה שכבר החלה בביצוע עשויה להשלים את הפעולה שכבר התחילה.
   - אם הרשאת Android או יכולת מקומית נדרשת חסרה, הפריט נדחה/נכשל עם סיבה ברורה; אין לעקוף הרשאה מקומית או לבקש אישור נוסף לכל שינוי רגיל.
   - במקרה של כשל חלקי, יוצגו בדיוק הפריטים שבוצעו, נדחו, נכשלו, ממתינים או דורשים הרשאה/פעולה מקומית. ניסיון חוזר לא יחיל שוב פעולה שכבר בוצעה.
   - פעולות שמחייבות הרשאת Android, אישור מערכת או נוכחות פיזית במכשיר יסומנו בהתאם ולא יוצגו כמתג מרוחק פעיל אם אין דרך נתמכת לבצע אותן.
   - יש להשתמש במסכי ההגדרות המקוריים ובחוזה נתונים משותף ככל האפשר: מקור מקומי במכשיר עצמו ומקור מרוחק עבור מכשיר שנבחר. אין לשכפל ולתחזק שתי גרסאות UI של אותן הגדרות.
   - צימוד מנהל נעשה באמצעות בקשת הרשאה מפורשת. במכשיר המנוהל מוצגות בקשות ההצטרפות, פרטי המבקש וכפתורי "אישור הרשאת ניהול" ו"דחייה". רק לאחר אישור בעל המכשיר המבקש מצורף לרשימת המנהלים המאושרים.
   - במסך המכשיר המנוהל מוצגים באופן גלוי מצב הצימוד, המנהלים המאושרים ואפשרות לבטל הרשאת מנהל. אין לנעול את המכשיר כך שרק המנהל המרוחק יוכל לנתק אותו.
   - התקשורת והנתונים מנוהלים דרך תשתית Supabase הקיימת בפרויקט, ולא דרך Firebase כפי שנכתב באפיון הישן. יומן פקודות/פעולות וסטטוסי ACK נשמרים בהתאם למבנה הנתונים הקיים.

2. תחזוקה זמנית ובריאות המכשיר:
   - אפשרות לבקש/להפעיל מצב תחזוקה מוגבל בזמן, עד 15 דקות, עם חזרה אוטומטית למצב הקודם. פעולה מרחוק תכובד רק בהתאם להרשאות, למצב החיבור ולאימותים המקומיים הנדרשים.
   - מסך "תקינות המכשיר" מציג בנפרד את מצב Device Owner, שירותי הנגישות, הרשאת VPN, מצב Always-on VPN, חיבור VPN פעיל והחרגת חיסכון בסוללה. יש להציג מצב אמיתי ולא להציג הרשאה כפעילה רק משום שהוגדרה בעבר.
   - ניתן להציג התראה לאחר אתחול ולבחור את צד הפקדים בממשק.

3. סיסמאות והרשאות:
   - סיסמת מנהל נשמרת כגיבוב מאובטח עם salt ופרמטרי KDF מתאימים; אין לשמור או לייצא סיסמה גלויה.
   - Kiosk PIN הוא קוד נפרד שמאפשר כניסה לניהול קיוסק בלבד. הוא אינו מעניק גישה להגדרות הכלליות או למרכז האפליקציות. סיסמת המנהל יכולה לשמש מסלול שחזור מורשה.
   - הרשאות ניהול מרחוק, הרשאות מנהל מקומי וכניסה לניהול קיוסק הן הרשאות נפרדות ואין לערבב ביניהן.
   - QR קצר-חיים או NFC אינם נחשבים יכולת קיימת עד למימוש ואימות מלאים; אין להציגם כדרך פתיחה פעילה באפיון המימוש.

4. הגנה עצמית:
   - הגנות על מסכי ניהול ושירותי Manul יופעלו רק במידה שהן נתמכות ואינן חוסמות גישה לגיטימית להגדרות Android, שחזור המכשיר או ניהול הרשאות.
   - אין לחסום באופן גורף את מסך פרטי האפליקציה, מסך הנגישות או מסכי מערכת הנחוצים לתחזוקה ולשחזור. כל הגנה חייבת להיות הפיכה מתוך ממשק ברור.

5. הסרת ניהול והסרה:
   - יש לספק מסך שקוף להסבר מצב הניהול, ההרשאות וההשפעה של הסרתן.
   - ביטול Device Owner אינו מתבצע באמצעות קריאה לא נתמכת ל-`DevicePolicyManager.clearDeviceOwnerApp()` מתוך האפליקציה. יש להשתמש במסלול Android הרשמי המתאים למצב ההתקנה ולבעלות המכשיר, ולהציג למשתמש את שלבי המערכת הנדרשים.
   - לפני הסרת Manul יש להשיב, ככל שהמערכת עדיין מאפשרת, את ההגדרות וההגבלות שהאפליקציה שינתה. אין להבטיח הסרה שקטה או עקיפת מנגנוני Android.
   - אין להוסיף נעילה "לצמיתות", מנגנון שמונע מהבעלים להסיר ניהול, או תלות באישור מנהל מרוחק כדי לשחרר את המכשיר.

6. גיבוי ושחזור:
   - ייצוא הגדרות Manul לקובץ מקומי ללא סיסמאות, טוקנים, מפתחות פרטיים או פרטי אימות.
   - לפני ייבוא יש להציג תצוגה מקדימה של השינויים, לאפשר ביטול, ולאמת את הקובץ ואת גרסת הסכמה לפני החלתו.

הערת מימוש: תיאור זה הוא מקור האמת החדש לקטגוריה השישית. יכולת תיחשב "קיימת" רק אם היא מחוברת לממשק, נשמרת, נשלחת/מתקבלת במידת הצורך, מטופלת בצד המכשיר, מחזירה סטטוס אמין ונבדקה. רכיב שקיים רק במסמך, ב-RPC או בטיוטת UI אינו יכול להיחשב מימוש מלא.

קטגוריה שביעית: מרכז אפליקציות ועדכונים (App Center) מקושר ל-GitHub ול-API (סעיפים 1–4)
1. עדכון עצמי ישיר של אפליקציית "מנעול" דרך GitHub Releases API (Self-Update):
   - האפליקציה תהיה מקושרת כברירת מחדל למאגר `a0556750456-eng/CLAUDE.md` (ותאפשר גם לערוך את שם המשתמש, שם המאגר ו-Personal Access Token בהגדרות במידת הצורך), כולל **בחירת ערוץ עדכון** ("ערוץ יציב" מול "ערוץ Prebuild") ו**מתג "השבת את כל העדכונים (כולל ידניים)"**.
   - בדיקת עדכונים אוטומטית ברקע (וגם בלחיצת כפתור "בדוק עדכון מ-GitHub" הן בחלונית המידע `ⓘ` והן בראש מרכז האפליקציות) מול `https://api.github.com/repos/a0556750456-eng/CLAUDE.md/releases` להשוואה מול `BuildConfig.VERSION_NAME` המותקן במכשיר.
   - כאשר מזוהה גרסה חדשה, תוצג התראה וכפתור "הורד והתקן עדכון" — בלחיצה עליו, האפליקציה תוריד את קובץ ה-APK מתוך ה-Release החדש ותתקין אותו שקטות/ישירות מתוך האפליקציה באמצעות `PackageInstaller` והרשאות Device Owner.
2. ניהול חשבון Google במרכז האפליקציות (הוספה והסרה עם אישור):
   - אפשרות להתחבר לחשבון Google אישי ישירות מתוך מרכז האפליקציות (באמצעות WebView פנימי להפקת OAuth/AAS Token עבור `com.aurora:gplayapi`), לצד אפשרות לבחור בחיבור אנונימי ללא חשבון.
   - כאשר מחובר חשבון, יוצגו שם החשבון והאימייל בראש מרכז האפליקציות, ולידם כפתור "הסר חשבון Google".
   - לחיצה על הסרת החשבון תקפיץ חלונית אישור כפולה ("האם אתה בטוח שברצונך להסיר את חשבון Google ממרכז האפליקציות?"), ורק לאחר אישור תמחק לחלוטין את פרטי ההתחברות והטוקנים מהאחסון המוצפן (`EncryptedSharedPreferences`) של האפליקציה.
3. מבנה לשונית "עדכונים" ועדכון אפליקציות צד שלישי דרך API (ללא חנות Google Play):
   - סרגל עליון הכולל כפתור רענון בדיקה (`Refresh`), אייקון גישה לרשימת המוחרגות (🚫), אייקון חיפוש, ושתי לשוניות מעבר מהירות: **"עדכונים"** ו**"חסימה והסרה"**.
   - כרטיס סיכום עליון: טבעת המציגה את מספר העדכונים הממתינים, סטטוס הבדיקה, אימייל חשבון Google המחובר (עם אפשרות להסיר/להחליף חשבון), וכפתור ראשי **"עדכן הכל"**.
   - סריקה מול API פתוח: האפליקציה תסרוק את כל האפליקציות המותקנות (`PackageManager.getInstalledPackages`) ותבדוק מול `com.aurora:gplayapi` (דרך החשבון המחובר או חיבור אנונימי ב-`https://auroraoss.com/api/auth`) ובמקביל מול F-Droid Index API (`https://f-droid.org/repo/index-v1.jar`).
   - כרטיס אפליקציה מפורט לכל עדכון זמין: מציג את שם האפליקציה, `packageName`, תגית מקור העדכון (Google Play / F-Droid / GitHub), גודל הקובץ ב-MB, השוואת גרסאות (`מותקנת -> חדשה`), תקציר מתקפל של "מה חדש" עם כפתור "עוד", תיבת סימון (Checkbox), כפתור **"עדכן"**, וכפתור **"החרג"**.
   - התקנה שקטה: לחיצה על "עדכן" או "עדכן הכל" תוריד את קבצי ה-APK/Split APKs ותתקין אותם שקטות ברקע באמצעות `PackageInstaller` והרשאות ה-Device Owner.
4. החרגת אפליקציות מעדכונים והתראות (Ignore Updates List):
   - אפליקציה שהוחרגה לא תקפיץ התראת מערכת כשיוצא לה עדכון, לא תסומן אוטומטית ולא תתעדכן בלחיצה על "עדכן הכל", וניתן להסיר את ההחרגה מרשימת המוחרגות (🚫) בלחיצה.

---

סוף האפיון המלא (חלק 6 מתוך 6 — בצע את ההוראות המדויקות שלמטה עכשיו):

קטגוריה שמינית: לוחות זמנים, מסלולים, מכסות שימוש, שבת וחגים ומיקום (Unified Scheduler — סעיפים 1–6)
1. מסלולים מוכנים מראש (Presets / Profiles):
   - יצירת מסלולי הגדרות מוגדרים מראש (כגון: "מצב ניווט ורכב" שמשאיר רק Waze ושיחות, "מצב לימודים/עבודה" שנועל רשתות חברתיות ווידאו, "מצב בסיסי/כשר", ומסלולים אישיים מותאמים) שמפעילים או מכבים קבוצת הגדרות וחסימות בלחיצת כפתור אחת.
2. מכסת זמן שימוש יומית (Daily Screen Time Allowance):
   - אפשרות להגדיר לאפליקציה בודדת או לקבוצת אפליקציות מכסת דקות יומית (למשל 45 דקות ביום דרך `UsageStatsManager` מבוסס אירועים). עם סיום המכסה היומית, האפליקציה נחסמת/מושעית אוטומטית עד איפוס המונה בחצות.
3. מנוע לוחות זמנים שבועי (Weekly Schedule Manager):
   - אפשרות ליצור מספר בלתי מוגבל של לוחות זמנים, שלכל אחד שם אופציונלי ומתג הפעלה/כיבוי אישי (כשהמתג כבוי — לוח הזמנים נשמר במערכת בלי להפעיל חסימות).
   - בחירת ימים נוחה: עיגולי ימים (`א'` עד `ש'`) + כפתורי קיצור דרך מהירים: **"כל השבוע"**, **"א'-ה'"**, ו-**"נקה"**.
   - טווחי שעות מרובים וחוצי חצות: כפתור **"+ הוסף טווח שעות"** להוספת מספר חלונות זמן באותו לוח זמנים (למשל `00:00-04:00`, `09:30-13:00`, `17:00-19:00`), כולל תמיכה אוטומטית בטווח שבו שעת הסיום מוקדמת מההתחלה וחלה ביום הבא (כגון `22:00` עד `06:00`).
4. שילוב מלא של נעילת אפליקציות, מסלולים ומצבי קיוסק בתוך כל לוח זמנים:
   - **נעילה/הסתרה של אפליקציות לפי שעות:** בחירת אפליקציות מרשימה (עם חיפוש מהיר, מונה "נבחרו X", וסימון *"כלולה גם בלוח זמנים אחר"* אם יש חפיפה). ניתן להגדיר האם האפליקציות הנבחרות יושבתו/יוסתרו מלאה (`Hide`/`Disable`) בתוך טווח השעות, או שיהיו פתוחות אך ורק בתוך טווח השעות וייחסמו מחוץ לו.
   - **מעבר אוטומטי בין מצבי קיוסק ולאונצ'ר:** בתוך כל לוח זמנים ניתן לבחור לאיזה מצב תצוגה המכשיר יעבור אוטומטית בכניסה לטווח השעות (קיוסק לאפליקציה אחת/אתר בודד, קיוסק מרובה אפליקציות ואתרים, מצב קונסולה אופקי, או מסך רגיל), ולאיזה מצב יחזור כשהזמן מסתיים.
   - **הפעלת מסלול הגדרות (Preset):** אפשרות לקשר ללוח הזמנים מסלול הגדרות שלם שיופעל אוטומטית עם תחילת החלון ויחזור למסלול ברירת המחדל בסיומו.
   - **כלל הכרעה בהתנגשויות (Conflict Resolution):** כאשר מספר לוחות זמנים חופפים באותו זמן, המנוע יפעל לפי הכלל **"המחמיר קובע" (Most Restrictive Wins)** — אם אפליקציה או פעולה חסומה בלוח זמנים אחד ופתוחה באחר, החסימה גוברת. בלוחות זמנים הכוללים מעבר למצב קיוסק, לוח הזמנים הספציפי יותר (טווח שעות קצר יותר) גובר על לוח כללי.
5. **חוקי שבת וחגים אוטומטיים (Shabbat & Jewish Holidays Mode):**
   - מתג הפעלה/כיבוי (כבוי בברירת מחדל) + בחירת עיר או קואורדינטות וזמני הדלקת נרות/צאת השבת (למשל 20/40 דקות לפני השקיעה). המערכת תחשב מקומית באופליין (ללא צורך באינטרנט) את כניסת ויציאת השבת וחגי ישראל ותעביר את המכשיר אוטומטית למסלול/מצב קיוסק שנבחר, ותחזיר למצב הרגיל בצאת השבת/חג.
6. **אוטומציה לפי מיקום (Geofencing):**
   - מתג הפעלה/כיבוי (כבוי בברירת מחדל) + הגדרת אזורים (שם מקום, נקודת ציון ורדיוס במטרים דרך `GeofencingClient` החסכוני בסוללה) להפעלה אוטומטית של מסלול הגדרות (Preset) או מצב קיוסק עם הכניסה לאזור, ושחרור ביציאה ממנו.

---

### הוראת ביצוע מיידית ומדויקת (נכון לעכשיו — אנחנו בגרסה `0.6.3`):
1. **שמירת האפיון המלא ב-GitHub:** שמור מיד את כל 6 החלקים האלה במלואם ללא שום קיצור בתוך `CLAUDE.md` וגם בקובץ הגיבוי `SPEC_MASTER.md` בשורש המאגר `a0556750456-eng/CLAUDE.md`.
2. **השלמה ואימות של שלבים 1 עד 6 בלבד (אל תבנה עדיין את שלב 7!):**
   - עבור על כל הקוד הקיים ב-`main` (אנחנו כעת ב-`v0.6.3`), בדוק שכל סעיף ותת-סעיף של **שלבים 1 עד 6** (תשתית, עברית RTL כברירת מחדל, מצב כהה קריא, מפתח חתימה קבוע, ניווט שלט/מקלדת/עכבר, התראת Wireless ADB, עדכוני GitHub במידע ובמרכז האפליקציות, יומן תקלות אוטומטי + דיווח ל-GitHub, קטגוריה 1 סעיפים 1–2 ו-6–9, קטגוריה 2 סעיפים 1–27, קטגוריה 3 סעיפים 1–3, וקטגוריה 4 סעיפים 1–6 ו-8–9) קיימים, מחוברים לממשק ועובדים ללא `// TODO` או קריסות.
   - השלם ויישם כל דבר שחסר מתוך **שלבים 1 עד 6 בלבד**, והשאר את כל מתגי החסימה כבויים כברירת מחדל.
3. **בדיקת אמולטור, פרסום `v0.6.4` ועצירה מוחלטת לפני שלב 7:**
   - עדכן את `versionName` ל-`"0.6.4"` (`versionCode = 16`), דחוף ל-`main` כך ש-GitHub Actions יריץ את בדיקת האמולטור האוטומטית ויפרסם Release `v0.6.4` עם `app-release.apk`.
   - **עצור מיד בסיום `v0.6.4` והמתן להוראה מפורשת ממני לפני שתתחיל לבנות את שלב 7!**

## Stage 8 implementation record — target `v0.8.0`

- The `v0.8.2` maintenance update targets versionCode 20, combines the GitHub self-update with the App Center update list, and compacts App Center and Home layouts. Publication requires the existing CI build, emulator checks, and persistent signing secrets; device validation remains necessary.
- The Stage 8 source target is `versionName = "0.8.0"` and `versionCode = 18`.

## Stage 9 implementation record — target `v0.9.0`

- Source target: `versionName = "0.9.0"` and `versionCode = 21`.
- Added Hebrew/English Console and Kiosk screens, landscape orientation for the Manul Console activity only (restored on exit), event-driven external-display detection and optional foreground-return kiosk relaunch, launcher filtering/search/pinning, gamepad shortcuts, and opt-in settings. New restriction and automation controls default OFF.
- Added single-app Lock Task and HTTPS WebView flows, multi-app/web tiles with persistent custom folders, 2–5-column/list layouts, 15 static gradient wallpapers plus a custom image picker, live battery/network/gamepad status, permission-gated cellular signal and flashlight controls, and a custom control shade. Lock Task is ordinary screen pinning unless Device Owner policy and an approved package allowlist are available. WebView has JavaScript, file/content access and downloads disabled, and blocks navigation/resources outside the configured HTTPS host and subdomains; it is not a network firewall.
- Premium dark/light palette values and shared rounded theme shapes are updated. Hebrew date formatting uses Android ICU. Weekly Torah portions use KosherJava Zmanim 2.3.0 offline; the Israel/diaspora schedule is configurable and defaults from the device locale. Third-party license/source details are in `THIRD_PARTY_NOTICES.md`.
- Network, Bluetooth, mobile-data, location, and DND shade tiles open Android settings/panels rather than silently changing restricted system state. Brightness, volume and permission-granted flashlight controls act directly. The launch-button remap selects A or X; other gamepad commands retain their documented fixed mappings.
- Auto-relaunch responds to Manul's lifecycle when it returns to the foreground; it is not a privileged global process watchdog. Android does not expose a supported general API for forcing other apps' orientation, force-stopping arbitrary foreground apps, cleaning all background RAM, or presenting a privileged power/reboot menu. The power-menu preference remains informational. Strict Lock Task and status-bar control require Device Owner and device validation. The app does not claim these features are universally enforced.
- GitHub Actions remains responsible for release APK assembly and API 30/33 startup checks. These checks do not validate device-owner or kiosk behavior; perform real-device testing before starting Stage 10.
- GitHub update owner/repository are editable, default to `a0556750456-eng/CLAUDE.md`, and the optional PAT is stored only in `EncryptedSharedPreferences`. Stable and prerelease channels are separate; disabling updates defaults to OFF and blocks manual and automatic update actions.
- Personal Google account support uses an email and user-supplied AAS token stored in encrypted preferences. The user approved this instead of embedded WebView OAuth because the documented `com.aurora:gplayapi` interface does not provide an embedded OAuth/AAS flow. Google passwords are never requested or stored. Anonymous mode requests a token from Aurora's dispenser.
- Google Play integration uses the Maven Central artifact `com.auroraoss:gplayapi:3.3.1`, whose API and Kotlin metadata match this project. The device profile is loaded from the library's Android raw resources for both account modes.
- App Center scans installed updatable packages through `com.aurora:gplayapi` and F-Droid's `index-v1.jar`; F-Droid APK checksums are verified before installation. Ignored package names are stored in Room with a non-destructive schema migration, excluded from notifications and Update All, and unchecked by default.
- App updates are submitted through `PackageInstaller` sessions, including multiple APK splits. Android may still require user confirmation; silent installation is only requested when Device Owner and platform policy allow it.
- Release publication remains conditional on the repository's persistent signing secrets and passing API 30/33 emulator verification. Those startup checks do not verify account login, external update APIs, or Device Owner installation behavior; device validation remains required.

## Stage 10 implementation record — target `v1.0.0`

- Source target: `versionName = "1.0.0"` and `versionCode = 24`.
- Category 8 UI provides Room-backed weekly schedules with Hebrew weekday selection, quick day groups, multiple/overnight ranges, package selection and overlap indicators, app-policy selection, preset links, and scheduled Home modes. New schedules start disabled. Active restrictions from schedule, preset, quota, Shabbat, and geofence sources are combined by package; package suspensions already present outside Manul's ownership are not released.
- `ScheduleBoundaryReceiver` refreshes policy on boot, time/time-zone changes, exact-alarm permission changes, package replacement, explicit UI refresh, and exact scheduled boundaries. Exact alarms require the Android exact-alarm permission. Home mode changes use a separate scheduled preference so the user's independent manual kiosk/console choices are retained when automation clears.
- Built-in vehicle/navigation, study/work, and basic/kosher presets plus custom app presets are available. Custom presets may also apply selected Wi-Fi, Bluetooth, or date/time configuration restrictions. Setting restrictions are source-aware and union active preset locks with independently selected manual locks. Daily quotas account for foreground usage events with `UsageStatsManager` and require the user to grant Usage Access. Quotas are disabled on creation and reset at local midnight.
- Shabbat and Jewish holiday windows are calculated offline with KosherJava Zmanim for supported Israeli cities or custom coordinates/time zones. Candle-lighting choices are 20/30/40 minutes; Havdalah choices are 42/50/72 minutes or 8.5 degrees. Calculation is an aid, not a local halachic ruling.
- Geofencing uses Google Play services Location and requires precise/background location permissions. Zones are disabled on creation; actual transitions and background delivery require device testing and may be affected by Android/OEM location and battery policies.
- New switches and persisted automations default OFF. Automated package restrictions require Device Owner provisioning; unsupported or denied platform operations are logged. GitHub Actions builds the release and performs API 30/33 startup checks. These checks do not validate device-owner enforcement, quota timing, astronomical accuracy, or geofence behavior. Real-device verification is required before relying on enforcement.

## Stage 11 implementation record — target `v1.1.0`

- Source target: `versionName = "1.1.0"` and `versionCode = 30`.
- The existing VPN permission service is unified into `ManulVpnService`. It establishes only `10.111.222.2/32`, advertises `10.111.222.1` as DNS, routes only that resolver address, parses IPv4 UDP/53, and forwards allowed queries through protected UDP sockets to `1.1.1.1` or `8.8.8.8`. It does not implement or route raw TCP.
- The Hebrew RTL DNS screen includes a master switch, per-app excluded/filtered/blocked DNS modes, DNS lists and keyword settings, SafeSearch host rewrites, list status/update action, optional strict DNS mode, optional Device Owner tethering configuration restriction, Always-on VPN, and the latest Room DNS events. All new boolean controls and categories default OFF.
- WorkManager refreshes bundled starter sets plus the remote StevenBlack NSFW and URLhaus malware hosts lists every 24 hours; update failures are reported while bundled rules remain available. The bundled phishing/malware entries are test/starter domains, not a threat-intelligence feed. The list categories are NSFW, gambling, social/video, anti-bypass DNS endpoints, phishing/malware, ads/trackers, and WhatsApp media (`mmg.whatsapp.net`).
- DNS filtering cannot block direct-IP connections, UDP DNS sent directly to resolver IPs other than the configured tunnel address, DoH/DoT, QUIC or other traffic outside the single DNS route. Android UID attribution may be unavailable for some DNS flows; those cases are logged as `uid:unknown` and cannot receive package-specific rules.
- Strict mode uses the `https://api.internal.netfree.link/user/0` response for NetFree detection. The response is protected by HTTPS but is not certificate-pinned. Hotspot restrictions require Device Owner and are managed through Android's `DISALLOW_CONFIG_TETHERING`.
- GitHub Actions remains responsible for release APK assembly and API 30/33 startup checks. Do not treat those checks as validation of DNS interception, package attribution, Device Owner enforcement, list quality, or NetFree detection; verify on real devices before relying on these controls.


---

# עדכון אפיון מאוחד — 16.12.2026

מסמך זה הוא שכבת הדרישות העדכנית מעל האפיון ההיסטורי. במקרה של סתירה בין דרישה היסטורית לבין סעיף מפורש בעדכון זה, העדכון המאוחר גובר. אין למחוק היסטוריה של שלבים/גרסאות שכבר פורסמו; יש לעדכן את התכנון הפעיל ואת המימוש.

## 1. סדר קטגוריות מחייב

יש למיין את כל הדרישות לפי שמונה הקטגוריות הקיימות, ולא לפי סדר שליחת ההודעות:

1. **רשת, נטפרי, VPN וסינון תוכן** — חסימת אתרים, DNS, SafeSearch, גלישה בסתר, רשימות סינון, רשימות אישיות וסינון לפי אפליקציה.
2. **מערכת, מסך והרשאות מכשיר** — הרשאות, מדיניות Device Owner שבבעלות מנעול, הגדרות מערכת, תעודות, הגנת מסך וכללי בטיחות.
3. **תקשורת** — שיחות ו-SMS, בכפוף להרשאות ולמגבלות Android.
4. **ניהול אפליקציות ותוכן** — הסתרה, השבתה, הסרה, הגנת הסרה פרטנית, מרכז אפליקציות, תוכן וידאו ודפדפן פנימי.
5. **לאונצ'ר וקיוסק** — לאונצ'ר קונסולה אופקי, לאונצ'ר מינימלי אנכי, קיוסק לאפליקציה אחת/כמה אפליקציות ואתרים, תריס שליטה ורקעים.
6. **הגנה עצמית, ניהול מרחוק, תחזוקה וסיסמאות** — אשף התקנה, אימות מנהל, ניהול Session, הגנה עצמית בהסכמה, גיבוי/שחזור, תקשורת מרחוק ויומן פעולות.
7. **מרכז עדכונים** — עדכוני מנעול, Google Play/Aurora ו-F-Droid, סריקה, התקנה, התקדמות ורשימת התעלמות.
8. **ניהול זמנים ואוטומציה** — כללים שהמשתמש יוצר, ימים/שעות, מצבי בית, אפליקציות ופקדים זמניים.

## 2. דרישות חדשות/מעודכנות לפי קטגוריה

### קטגוריה 1 — רשת וסינון
- להוסיף בקרת גלישה בסתר (Incognito/Private Browsing), כבויה כברירת מחדל. ב-Chrome ניתן לבדוק אכיפה באמצעות Application Restrictions רק כאשר הדפדפן תומך בכך; בדפדפנים אחרים יש להציג במפורש שמדובר בזיהוי best-effort דרך Accessibility ולא בחסימה מערכתית מובטחת.
- להוסיף SafeSearch כמתג נפרד, כבוי כברירת מחדל, עם תמיכה ב-Google/Bing ובשירותים נוספים רק כאשר נתיב ה-DNS והדפדפן מאפשרים אכיפה אמינה.
- לאחד את רשימות הסינון ולהוסיף מקורות HaGeZi מפורשים עם מקור ראשי וגיבוי:
  - NSFW: `https://hagezi-mirror.dnsbunker.org/domains/nsfw.txt`; גיבוי `https://gitlab.com/hagezi/mirror/-/raw/main/dns-blocklists/domains/nsfw.txt`.
  - Gambling: `https://hagezi-mirror.dnsbunker.org/domains/gambling.txt`; גיבוי `https://gitlab.com/hagezi/mirror/-/raw/main/dns-blocklists/domains/gambling.txt`.
  - Social: `https://hagezi-mirror.dnsbunker.org/domains/social.txt`; גיבוי `https://gitlab.com/hagezi/mirror/-/raw/main/dns-blocklists/domains/social.txt`.
  - DoH/VPN/Proxy bypass: `https://hagezi-mirror.dnsbunker.org/domains/doh-vpn-proxy-bypass.txt`; גיבוי `https://gitlab.com/hagezi/mirror/-/raw/main/dns-blocklists/domains/doh-vpn-proxy-bypass.txt`.
  - Threat/Phishing/Malware: `https://hagezi-mirror.dnsbunker.org/domains/tif.medium.txt`; גיבוי `https://gitlab.com/hagezi/mirror/-/raw/main/dns-blocklists/domains/tif.medium.txt`.
  - Ads & Trackers: `https://hagezi-mirror.dnsbunker.org/domains/pro.txt`; גיבוי `https://gitlab.com/hagezi/mirror/-/raw/main/dns-blocklists/domains/pro.txt`.
- קובצי רשימות יישמרו מקומית, יטופלו שורות ריקות והערות `#`, ייטענו רק קטגוריות פעילות ל-HashSet, וההתאמה תכלול דומיין מדויק ותתי-דומיינים.
- להוסיף רשימת חסימה אישית ורשימת היתר אישית; חסימה ידנית גוברת על היתר ידני.
- במסך סינון לפי אפליקציה: חיפוש לפי שם וחבילה, הצגת האפליקציות המותקנות, והגדרה אם תעבור דרך ה-VPN המסנן או תוחרג ממנו. יש להסביר שהחרגה פירושה תעבורה לא מסוננת.
- אין להציג את מנוע ה-DNS כחומת אש מלאה. יש לשמר את ההגבלות המתועדות לגבי DoH/DoT, כתובות IP ישירות, DNS שאינו מנותב ותעבורה שאינה DNS. אין מעבר שקט לגלישה לא מסוננת בזמן שינוי VPN; אם לא ניתן להבטיח רציפות, יש להציג מצב/שגיאה ברורים.

### קטגוריה 2 — הרשאות ומדיניות מכשיר
- אשף התקנה ראשונית ללא סיסמה, עם אפשרות לסיים ולהיכנס לאפליקציה או לדלג זמנית לבדיקות.
- מסך קבוע לניהול התקנה והרשאות, עם בדיקה חיה של Device Owner, Accessibility, Overlay, Battery Optimization, VPN, All Files ו-Install Packages.
- אין לנסות להפוך את מנעול ל-Device Owner באמצעות ADB אלחוטי או מסלול שעוקף Device Owner קיים. אין להסיר או לשנות ניהול של Switch/SecureGuard או מנהל אחר.
- אין לממש חסימות Anti-Tamper שמונעות מהמשתמש גישה להגדרות Android, Force Stop, ניקוי נתונים, ניהול Accessibility או הסרת מנהל אחר. ניתן להציג סטטוס וקיצורי דרך להגדרות, ולממש הגנה עצמית opt-in על מנעול עצמה בלבד, בכפוף להרשאה מתאימה.
- כל מדיניות שמנעול מפעילה חייבת להירשם ב-ownership ledger עם המצב הקודם, מקור השינוי והערך שמנעול קבע. כיבוי מתג/שחזור רשאי להחזיר רק שינוי שבוצע ונרשם על ידי מנעול, ולא למחוק מדיניות של מנהל אחר.
- אין להשתמש ב-reset גורף או ב-`clearDeviceOwnerApp()` / `ACTION_DELETE` כרצף אוטומטי. שחזור יוגבל למדיניות שבבעלות מנעול ויציג למשתמש מה ניתן ומה לא ניתן לשחזר.

### קטגוריה 4 — אפליקציות ותוכן
- לשמור על הגנה קריטית עבור `com.manul.lock`, `android` ו-`com.android.systemui`; אין לאפשר פעולות Disable/Uninstall על חבילות מערכת חיוניות.
- הסתרה לא תגרום לאפליקציה להיעלם מרשימת הניהול. יש להשתמש ב-`MATCH_ALL` במקום שבו נדרש לכלול חבילות מוסתרות.
- מסך ניהול יאפשר לסנן לפי כל האפליקציות, מסך הבית, מערכת ואפליקציות משתמש, ולנהל הסתרה/השבתה/הסרה בהתאם ליכולת Android.
- כל פעולת הסתרה/השבתה תכלול דרך שקופה להחזיר את האפליקציה. אין לחסום את המשתמש מהגדרות המכשיר או ליצור נעילה בלתי הפיכה.

### קטגוריה 5 — לאונצ'ר וקיוסק
- שלושה מצבי בית נפרדים: לאונצ'ר קונסולה אופקי, לאונצ'ר מינימלי אנכי, וקיוסק לאפליקציה אחת.
- הקונסולה תתמוך באריחים/רשת, התאמת סמלים ושמות, אפליקציות מוצמדות, רקע AMOLED, שעון/סוללה, ניווט שלט/מקלדת/עכבר ותריס פקדים.
- הלאונצ'ר המינימלי יאפשר רשת או רשימה, 2/3/4 עמודות, סמלים, שמות, שעון ותאריך עברי/לועזי, סוללה, מועדפים וטפטים אופליין.
- קיוסק יפעל רק עם הרשאות Android המתאימות ויכלול דרך יציאה ברורה ומאומתת. אין להסתיר או לחסום באופן גורף את בקרות המערכת מחוץ ליכולות המותרות של Lock Task.
- שינוי כיוון מסך חייב לשמור את המצב הקודם ולהחזיר רק אותו ביציאה; אין לדרוס הגדרה ששונתה על ידי גורם אחר בזמן שהמצב פעיל.

### קטגוריה 6 — אבטחה, מנהל וניהול מרחוק
- מסך מידע/כלים יכלול גרסה, שפה, ערכת נושא, בדיקת עדכונים, יומן תקלות וגיבוי/שחזור JSON.
- Dashboard יציג מונה הגנות פעילות, מצב הרשאות והגנות פעילות/כבויות; מידע רגיש יוצג רק לאחר אימות אם המשתמש הפעיל זאת.
- סיסמת מנהל תוגדר בהזנה כפולה וללא סיסמת ברירת מחדל. סיסמת קיוסק נפרדת תהיה אופציונלית. אחסון סודות יהיה מוצפן/מגובב בהתאם לשימוש; אין לשמור סיסמה גולמית או לייצא אותה ב-QR. QR ישמש אסימון/מידע אימות קצר-חיים ומוצפן, לא שחזור סיסמה חשופה.
- AdminSession יישמר בזיכרון בלבד: פתוח בניווט בתוך האפליקציה, ננעל ברקע/כיבוי מסך, ואימות מחדש נדרש תמיד למסך שינוי סיסמאות.
- ניהול מרחוק ידרוש צימוד מפורש ואישור ראשוני מהמכשיר המנוהל. לאחר מכן שינויי הגדרות רגילים יישמרו בתור Supabase וייושמו אוטומטית כשהמכשיר חוזר לאינטרנט, עד 48 שעות; ביטול הרשאת מנהל יסמן את הפקודות הממתינות שלו כ-CANCELLED. הרשאות Android חסרות יגרמו לדחייה מדווחת, ולא לעקיפה. אין פקודות מרחוק שמונעות מהמשתמש שליטה במכשיר, מסירות ניהול של גורם אחר או עוקפות הסכמה.
- Maintenance Mode מוגבל בזמן וגלוי למשתמש. פעולות אתחול/התקנה שקטה יוצגו כאפשריות רק אם Android אישר הרשאה מתאימה.
- הגנת הסרה עצמית כבויה כברירת מחדל. אם אין למנעול הרשאת Device Owner, יש להציג זאת כלא זמינה ולא להציג מתג שמבטיח פעולה שלא תתבצע.

### קטגוריה 7 — מרכז עדכונים
- לאחד את מרכז העדכונים למסך אחד עם מקורות GitHub Releases, Google Play/Aurora ו-F-Droid, חיפוש/סריקה, חשבון או מצב אנונימי, רשימת התעלמות, סינון לפי סוג אפליקציה, עדכון יחיד/עדכון הכל והתקדמות.
- התקנה שקטה תתבצע רק אם Android מעניק למנעול הרשאה לכך. בכל מצב אחר יש להציג את מסך האישור הרגיל. אין לשמור פרטי חשבון/אסימונים לא מוצפנים.
- עדכון מנעול חייב לשמור על אותו signing certificate. אין לשנות keystore או לייצר מפתח חלופי לצורך עדכון התקנה קיימת.

### קטגוריה 8 — ניהול זמנים
- להסיר מהתכנון הפעיל תבניות מוכנות מראש כגון מצב לימודים/לילה/שבת/חג, חישובי זמני שבת ומצב שבת/חג אוטומטי.
- להשאיר כללים מותאמים אישית שהמשתמש יוצר: ימים, שעות התחלה/סיום, מצב מסך הבית, אפליקציות/קבוצות ופקדים זמניים.
- כלל יכול להגדיר מצב בית רגיל/מיוחד/קונסולה, ואילו אפליקציות יוצגו/יוסתרו/יושעו רק אם הדבר נתמך ומותר.
- כללים יתמכו בטווחים שחוצים חצות ובביטול/עריכה. אין ליצור או להפעיל כללים אוטומטיים שלא הוגדרו במפורש על ידי המשתמש.

## 3. כללי מימוש וסדר עבודה
1. לפני שינוי קוד יש לבצע מיפוי של הקוד הקיים, מסכי Compose, ניווט, מודלים, Preferences/Room, Services, Manifest, הרשאות ובדיקות. יש להעדיף הרחבה של רכיב קיים על פני יצירת רכיב כפול.
2. יש לסמן כל דרישה כ: קיימת ומאומתת, קיימת חלקית, חסרה, או לא אפשרית/מוגבלת בפלטפורמה. "קיים בקוד" אינו שווה "עובד במכשיר".
3. לממש לפי שמונת הקטגוריות בסדרן, ובתוך כל קטגוריה לתת עדיפות לתיקוני בטיחות/באגים לפני תוספות UI.
4. אין למחוק קוד אלא לאחר בדיקת כל ה-references, הניווט, ה-Manifest והבדיקות. להסיר רק קוד מת שהוכח שאינו בשימוש.
5. לאחר כל קטגוריה: להריץ בדיקות רלוונטיות ו-build, לבדוק תוצאות GitHub Actions בפועל, לעדכן מסמך זה ואת סטטוס האימות, ולהמתין לאישור בדיקת מכשיר של המשתמש לפני מעבר לשלב/קטגוריה הבאה.
6. כל שינוי קוד ותיעוד יישאר ב-`fix/kingkong-mini4-device-owner` וב-PR #10. אין לבצע merge או לשנות main ללא בקשה מפורשת.
7. לא להעלות מפתחות חתימה, סיסמאות, טוקנים או מידע אישי. אין לשנות את מנגנון החתימה הקיים.


## Chat retention policy — 17.12.2026

- Every chat message is deleted completely once it is older than 48 hours. Pinning never extends retention.
- Supabase runs a scheduled cleanup every 15 minutes, and the insert/prune paths also remove expired rows. This bounds cleanup delay to approximately 15 minutes after the 48-hour expiry.
- Do not retain message bodies or attachments as an archive. Keep only separate minimal operational/audit status where required; audit metadata must not copy message content.

## ארכיון ענפים — לא לשימוש ולא להחזרה

החלטת המשתמש מיום 22.12.2026: הענפים וה-PRs הבאים הוצאו מהתכנון הפעיל. הם מסומנים כארכיון בלבד ואין להשתמש בהם, למזג אותם, להעביר מהם commits/cherry-pick, להעתיק מהם קוד או להסתמך עליהם כבסיס לפיתוח:

- `feature/flexible-schedule-rules` — PR #14.
- `feature/launcher-console-kiosk-unified` — PR #19.
- `fix/settings-sections-organization` — PR #22.
- `fix/all-toggles` — PR #70.
- `fix/design-cleanup` — PR #71.

הסיבה: המשתמש מעדיף לשמור על הגרסה היציבה הקיימת ולא להכניס שינויים ישנים או הרחבות שאינן נדרשות. יש להתייחס לתוכן הענפים האלה כלא מאושר וכלא בשימוש. אין למחוק או לשחזר מהם דבר כחלק מעבודה שוטפת. אם תתגלה בעתיד תקלה אמיתית, יש לבדוק ולתקן אותה באופן ממוקד בענף העבודה הפעיל, בלי להסתמך על הענפים הארכיוניים.

הענף הפעיל לבדיקות נשאר `test/ui-icons-uninstall-picker`; אין למזג ל-`main` או לפרסם עדכון ללא אישור מפורש של המשתמש.


## UX reference — Switch / SecureGuard (24.12.2026)

Read and follow `docs/UX_SWITCH_COMPARISON_SPEC_HE.md` together with `SPEC_MASTER.md` when planning interface, protection, launcher or kiosk changes. The document records the public SecureGuardMDM reference, separates documented features from community reports, compares strengths, and defines prioritized UX improvements for Manul.

Implementation principles:
- Keep Manul's existing breadth; simplify presentation and workflows rather than rebuilding.
- Prefer a compact home, consistent protection rows/statuses, search/favorites, grouped settings, and clear permission explanations.
- Kiosk setup must be previewable and configurable: single app, multiple apps, or console; explicitly allowlist quick controls.
- Report actual Android/OEM support and verified state; never claim success from a button press alone.
- Preserve the ownership ledger and restore only Manul-owned changes. Never modify another administrator's policy.
- Learn UX patterns, do not copy source code without an appropriate license.
- Test branch only. No main merge or Stable release without explicit user approval.


## Mandatory visual originality rule — Manul vs Switch (24.12.2026)

Do NOT make Manul look like Switch. Switch is a usability reference only. Never copy its screens, layouts, colors, iconography, illustrations, typography, animations, assets, or recognizable interaction styling. Preserve and evolve Manul's original **Manul Security Navy & Steel** identity: deep Navy, steel-blue surfaces, indigo/blue accents, Manul's own protection-status ring and layered visual language, AMOLED Dark default and matching Light mode. Reuse only generic usability principles (clarity, grouping, search, real status, short setup flows), redesigned independently for Manul. See section 13 of `docs/UX_SWITCH_COMPARISON_SPEC_HE.md`.
