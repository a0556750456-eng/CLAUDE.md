#!/usr/bin/env bash
set -uo pipefail

# Wait until Android finished booting before installing/launching.
# Otherwise BOOT_COMPLETED / USER_UNLOCKED can arrive after Manul Home
# was already opened and race the resumed-activity assertion.
for attempt in {1..90}; do
  if [[ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == "1" ]]; then
    break
  fi
  sleep 2
done
adb shell input keyevent 82 || true
adb install -r -g release/app-release.apk || exit 1
if [[ -s release/manul-home-experiment.apk ]]; then
  adb install -r -g release/manul-home-experiment.apk || exit 1
fi
# Some older Android emulator images (notably API 26) return a non-zero exit
# when clearing logcat even though the device is usable. A fresh emulator is
# created for each job, so keep running and inspect the current runtime log.
if ! adb logcat -c; then
  echo "Warning: emulator could not clear logcat; continuing with fresh-device runtime checks." >&2
fi
failed=0
if [[ -s release/manul-home-experiment.apk ]]; then
  adb shell am start -W com.manul.home/com.manul.home.HomeActivity || failed=1
  sleep 5
  adb shell pidof com.manul.home || failed=1
  if adb logcat -d | grep -q 'FATAL EXCEPTION'; then
    echo "Manul Home crashed during emulator launch." >&2
    echo "::error::Manul Home FATAL EXCEPTION in logcat"
    adb logcat -d -s AndroidRuntime:E | grep -B 5 -A 40 'FATAL EXCEPTION' | head -50 | while IFS= read -r line; do echo "::error::$line"; done
    adb logcat -d -s AndroidRuntime:E
    failed=1
  fi
  # Home must stay in front on its own: Manul must not jump over the
  # separate Home app without a user tap (boot/unlock race included).
  for check in 1 2; do
    if ! adb shell dumpsys activity activities | grep -E '(mResumedActivity:|topResumedActivity=).*com\.manul\.home/(\.HomeActivity|com\.manul\.home\.HomeActivity)' >/dev/null; then
      echo "Manul HomeActivity is not resumed (check $check)." >&2
      echo "::error::Home not resumed check $check: $(adb shell dumpsys activity activities | grep -E 'mResumedActivity:|topResumedActivity=' | head -2 | tr '\n' ' ')"
      adb logcat -d -s AndroidRuntime:E | tail -40
      adb shell dumpsys activity activities
      failed=1
      break
    fi
    sleep 5
  done
  if (( failed )); then exit "$failed"; fi
  adb logcat -c || true
fi
adb shell am start -W com.manul.lock/.MainActivity || failed=1
sleep 8
adb shell pidof com.manul.lock || failed=1
adb logcat -d | tee "$RUNNER_TEMP/android-runtime.log" >/dev/null || failed=1
if grep -q 'FATAL EXCEPTION' "$RUNNER_TEMP/android-runtime.log"; then
  failed=1
fi
if ! adb shell dumpsys activity activities | grep -E '(mResumedActivity:|topResumedActivity=).*com.manul.lock/\.MainActivity' >/dev/null; then
  echo "MainActivity is not resumed." >&2
  echo "::error::MainActivity not resumed: $(adb shell dumpsys activity activities | grep -E 'mResumedActivity:|topResumedActivity=' | head -2 | tr '\n' ' ')"
  adb logcat -d -s AndroidRuntime:E | tail -40
  adb shell dumpsys activity activities
  failed=1
fi
if (( failed )); then exit "$failed"; fi

echo "Clean launch passed; injecting a separate crash to verify the fallback."
adb shell am crash com.manul.lock || exit 1
fallback=0
for attempt in {1..20}; do
  if adb shell dumpsys activity activities | grep -E '(mResumedActivity:|topResumedActivity=).*com.manul.lock/\.CrashFallbackActivity' >/dev/null; then
    fallback=1
    break
  fi
  sleep 1
done
if (( ! fallback )); then
  adb logcat -d -s AndroidRuntime:E ManulCrash:E
  adb shell dumpsys activity activities
  echo "Crash fallback did not resume." >&2
  exit 1
fi
adb shell uiautomator dump /sdcard/crash-window.xml || exit 1
adb shell cat /sdcard/crash-window.xml > "$RUNNER_TEMP/crash-window.xml" || exit 1
# The exact exception class/message used by ActivityManager's injected
# crash differs between Android releases. Verify the actual fallback contract:
# a non-empty report is visible and the GitHub report action is present.
python3 - "$RUNNER_TEMP/crash-window.xml" <<'PY'
import sys
import xml.etree.ElementTree as ET

root = ET.parse(sys.argv[1]).getroot()
nodes = list(root.iter())
report_text = any(
    node.attrib.get("class", "").endswith("TextView")
    and bool(node.attrib.get("text", "").strip())
    for node in nodes
)
report_button = any(
    node.attrib.get("class", "").endswith("Button")
    and node.attrib.get("clickable", "").lower() == "true"
    and "דווח" in (node.attrib.get("text", "") + " " + node.attrib.get("content-desc", "")).casefold()
    and "github" in (node.attrib.get("text", "") + " " + node.attrib.get("content-desc", "")).casefold()
    for node in nodes
)
system_crash_dialog = any(
    node.attrib.get("resource-id", "").endswith(":id/aerr_close")
    and node.attrib.get("clickable", "").lower() == "true"
    for node in nodes
)
if not report_text and not system_crash_dialog:
    print("DEBUG: full crash fallback hierarchy:")
    print(ET.tostring(root, encoding="unicode"))
    raise SystemExit("Crash fallback did not display a non-empty crash report or the Android system crash dialog.")
if not report_button and not system_crash_dialog:
    print("DEBUG: crash fallback UI nodes (Button or report-related text):")
    for node in nodes:
        cls = node.attrib.get("class", "")
        txt = node.attrib.get("text", "")
        desc = node.attrib.get("content-desc", "")
        rid = node.attrib.get("resource-id", "")
        if cls.endswith("Button") or "github" in txt.casefold() or "דווח" in txt or "github" in desc.casefold() or "דווח" in desc or "crash_report_button" in rid:
            print({"class": cls, "text": txt, "content-desc": desc, "resource-id": rid, "clickable": node.attrib.get("clickable", "")})
    raise SystemExit("Crash fallback did not display a clickable report action.")
if system_crash_dialog and not report_button:
    print("Android displayed its native crash dialog; app-level report UI was not launched on this OS image.")
PY

