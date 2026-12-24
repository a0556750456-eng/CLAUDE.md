#!/usr/bin/env bash
set -uo pipefail

adb install -r -g release/app-release.apk || exit 1
# Some older Android emulator images (notably API 26) return a non-zero exit
# when clearing logcat even though the device is usable. A fresh emulator is
# created for each job, so keep running and inspect the current runtime log.
if ! adb logcat -c; then
  echo "Warning: emulator could not clear logcat; continuing with fresh-device runtime checks." >&2
fi
failed=0
adb shell am start -W com.manul.lock/.MainActivity || failed=1
sleep 8
adb shell pidof com.manul.lock || failed=1
adb logcat -d | tee "$RUNNER_TEMP/android-runtime.log" >/dev/null || failed=1
if grep -q 'FATAL EXCEPTION' "$RUNNER_TEMP/android-runtime.log"; then
  failed=1
fi
if ! adb shell dumpsys activity activities | grep -E '(mResumedActivity:|topResumedActivity=).*com.manul.lock/\.MainActivity' >/dev/null; then
  echo "MainActivity is not resumed." >&2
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
if ! grep -q 'RemoteServiceException' "$RUNNER_TEMP/crash-window.xml"; then
  echo "Crash fallback did not display the injected stack trace." >&2
  exit 1
fi
if ! grep -q 'resource-id="com.manul.lock:id/crash_report_button"' "$RUNNER_TEMP/crash-window.xml"; then
  echo "Crash fallback did not display the GitHub report button." >&2
  cat "$RUNNER_TEMP/crash-window.xml" >&2
  exit 1
fi
