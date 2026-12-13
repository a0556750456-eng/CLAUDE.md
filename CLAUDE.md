# Manul (מנעול) — Master Roadmap and Product Specification

This file is the canonical, permanent specification for all 12 development stages and the eight product categories. Implement and release one stage at a time; after each release, stop and wait for device-testing approval before starting another stage.

## Core Identity and Platform

- **Product:** מנעול (Manul), Android device-management and parental-control app.
- **Application ID:** `com.manul.lock`.
- **Technology:** Kotlin 2.0+, Jetpack Compose, Material 3, Room with KSP, `EncryptedSharedPreferences`, Device Owner APIs, Accessibility services, and `VpnService`.
- **Compatibility:** Android 8.0 (API 26) through Android 16; target SDK 35/36. Keep `coreLibraryDesugaring` enabled for Android 8.
- **Visual identity:** Steel Blue `#38BDF8` and Emerald `#10B981`; AMOLED Dark `#090D12` is the default, with Light `#F1F5F9`.

## Iron Rules

1. **Safe defaults:** All restriction switches and feature toggles in all eight categories start OFF (`false`) on first launch, except basic self-protection of Manul. Password locks remain OFF through Stages 1–11 and may only be introduced in Stage 12. Every setting is independently configurable, has a persistent `☆` favorite, and contributes to a live `X/Y` active counter where applicable.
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
5. **Stage 5 (`0.5.0`, versionCode 11) — Modular Accessibility and Screen/Button Guards:** Category 2 items 23–26: dedicated event-driven package-scoped Settings/SystemUI, WhatsApp, and conditional Media/Keyword Accessibility services; Quick Settings Edit Pencil and Settings Gear; `setStatusBarDisabled` with auto-collapse fallback; Reset Options; best-effort power-menu and screenshot surfaces; offline configurable on-screen keywords that clear text or go Back; an individual toggle for Settings Search and every listed Settings/OEM section; default-on basic Anti-Tamper for Manul App Info and Accessibility entry; event-driven Fail-Safe Watchdog. All restrictions are OFF except basic self-protection, and password locks remain OFF through Stage 11.
6. **Stage 6 (`0.6.1`, versionCode 13) — App Management and Blocking:** Hide/block, disable, and uninstall list with summary counts, search, User/System/Blocked/Disabled filters, direct Hide/Disable/Uninstall controls, and essential-system-app protection; local `PACKAGE_ADDED` auto-disable with Dialer/IME/essential exemptions; app update notifications and per-app uninstall protection; internal APK/APKS/XAPK/APKM installer via `PackageInstaller` and file-manager intents; separate Google Play disable/hide controls preserving Play Services; unknown-source/global-uninstall restrictions; separate App Info Disable/Archive, Force Stop/Clear Storage/Data, and Open guards through Accessibility plus `setPackagesSuspended` where supported.
7. **Stage 7 (`0.7.0`) — Media and In-App Content Blocking:** Global video playback blocker and message; external SD/USB video block and alert; YouTube Shorts and Instagram Reels blockers; internal System WebView blocker; whitelist-only internal Manul Browser; WhatsApp Channels and Status/Updates blocking.
8. **Stage 8 (`0.8.0`) — App Center and Updates:** Updates tab; Google Account login by WebView using `com.aurora:gplayapi` OAuth/AAS token or anonymous mode; double-confirmed Google Account removal that wipes EncryptedSharedPreferences; F-Droid API index; Update All; Ignore Updates list.
9. **Stage 9 (`0.9.0`) — Launcher and Kiosk Modes:** Horizontal Manul Console forcing landscape; auto-console on HDMI/USB-C/DeX through DisplayListener; Android TV app mode; Notch Spacer; A/B/X/Y versus `✕/○/□/△` prompt style; full Gamepad shortcuts (Select drawer, Y pin, Start+Select kill app, Home drawer, emulator shortcuts); single-app/site kiosk; multi-app/web tiles with Grid/List/Folders, Hebrew-Gregorian date, Parashat HaShavua, and 15 offline wallpapers; Strict LockTask; power toggle; custom swipe/triple-tap Control Shade with direct Manul/Kiosk Settings; RAM, volume, and brightness controls.
10. **Stage 10 (`1.0.0`) — Unified Scheduler and Automation:** Navigation, Study/Work, Basic/Kosher, and Custom profiles; daily app/group screen-time quotas through UsageStatsManager; unlimited weekly schedules with multiple and midnight-crossing ranges; scheduled app/group visibility, kiosk mode and preset linking; offline Shabbat/Jewish-holiday schedules by city/coordinates; geofencing; Most Restrictive Wins.
11. **Stage 11 (`1.1.0`) — NetFree, Firewall and Content Filtering:** Weekly NetFree CA from `http://netfree.link/netfree-ca.crt`; NetFree-only `http://api.internal.netfree.link/user/0`; Always-on Local VPN; seven blocklist categories updated through WorkManager; custom Blacklist/Whitelist, Forced SafeSearch, keyword rules, DoH/DoT/QUIC anti-bypass and WhatsApp media host blocking; per-app firewall and live metadata-only recent-destination log.
12. **Stage 12 (`1.2.0`) — Remote Control, Security and Tiered Passwords:** Two-way Firebase Admin/Managed control; 15-minute Maintenance Mode; Device Health with three VPN metrics; Stealth Mode via dialer/NFC; password-free JSON backup/restore with preview; Reset All/Clear Device Owner/Self-Uninstall; permanent Settings Lock with six exceptions; tiered double-entry hashed passwords; password show/hide, numeric/full keyboard, QR scan/export, NFC Master Key, four-or-more-digit Kiosk PIN, admin-controlled passwordless Kiosk Settings, and three-mode App Center access selector.

## Detailed Specification: Eight Categories

### Category 1 — Network, NetFree, Firewall and Content Filtering (default OFF)

1. Wi-Fi Lock and Allowlist: disable/configuration lock (`DISALLOW_CONFIG_WIFI`) and a separate approved-SSID-only list.
2. Mobile Data Lock: block cellular internet while preserving voice, SMS, and Wi-Fi when supported; disclose platform limitations.
3. NetFree-only mode: Local VPN blocks general internet except verified NetFree networks (`http://netfree.link`).
4. NetFree CA: user-controlled installation and weekly update from `http://netfree.link`, using `DevicePolicyManager.installCaCert()` only when authorized.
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

1. Basic Manul self-protection is the only exception to default-OFF restrictions; it must remain transparent and user-authorized.
2. Stage 5 Anti-Tamper: default-on basic self-protection blocks navigation to Manul's own App Info and its Accessibility Settings entry. This is not a password lock, must not secretly re-enable Accessibility, and must not hide the app or its active services.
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

## Stage 5 Delivery Record (historical)

- Target release: `v0.5.0`, `versionCode = 11`.
- Stage 5 was released before the user requested Stage 6.
- Keep GitHub Actions automatic release signing and verify the APK/signature before publishing. Never commit signing credentials. Explain signing-key continuity limitations when the workflow uses an ephemeral key.
- Release notes and user-facing controls must accurately disclose Android/OEM limitations and keep all new policy toggles OFF by default, except transparent basic Anti-Tamper self-protection.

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

Release builds keep `isMinifyEnabled = false` and `isShrinkResources = false`. Room uses `fallbackToDestructiveMigration()`; `EncryptedSharedPreferences` creation recovers from Keystore failures by deleting the corrupted prefs and retrying, then falling back to plain prefs. The release workflow installs the signed APK on an API 33 emulator, checks that MainActivity remains alive without fatal exceptions for eight seconds, and tests the native fallback with an injected crash. Publishing `v0.6.3` requires successful verification and all four persistent `MANUL_STORE_BASE64`, `MANUL_STORE_PASSWORD`, `MANUL_KEY_ALIAS`, and `MANUL_KEY_PASSWORD` repository secrets. CI may use a temporary key for testing only. The v0.6.2 release used a temporary key, so v0.6.3 cannot upgrade it in place; reinstalling can erase data, and Device Owner installations may need a factory reset.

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

Firebase two-way admin/managed modes, watchdog, tiered passwords/PIN/QR/NFC, anti-tamper, 15-minute maintenance, health checks, reset/removal/permanent-lock choices, stealth launch, and JSON backup/restore. Only explicitly documented basic anti-tamper may be ON by default.

### Category 7 — App Center and updates

GitHub Releases Stable/Prebuild channels, updates-disable control, silent-authorized PackageInstaller updates, Google account/WebView integration, F-Droid/Aurora updates, Update All, ignored apps, split APK support, and update/changelog UI.

### Category 8 — Scheduler and automation

Profiles/presets, usage-based daily app limits, weekly schedules with cross-midnight ranges, app/kiosk/preset scheduling with restrictive/shortest-window resolution, offline Shabbat/Jewish holidays, and battery-efficient geofence entry/exit automation.

### Release verification contract

Before any release: save and maintain this file, audit every source file and TODO/stub/crash, build `assembleRelease`, run API 30/33 emulator launch verification, install `app-release.apk`, launch `MainActivity`, wait 8 seconds, verify `pidof com.manul.lock`, reject any `FATAL EXCEPTION`, verify `CrashFallbackActivity` for post-onCreate crashes and the GitHub report button, bump stage versions exactly, push `main`, publish the matching GitHub Release, and stop after each stage for real-device testing. Do not silently claim Android/OEM capabilities that are unavailable.
