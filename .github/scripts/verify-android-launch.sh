#!/usr/bin/env bash
set -uo pipefail

adb install -r -g release/app-release.apk || exit 1
adb logcat -c >/dev/null 2>&1 || echo "Warning: this Android image does not allow clearing all log buffers; continuing with package-filtered checks."
failed=0
adb shell am start -W com.manul.lock/.MainActivity || failed=1
sleep 8
adb shell pidof com.manul.lock || failed=1
adb logcat -d | tee "$RUNNER_TEMP/android-runtime.log" >/dev/null || failed=1
if grep -B8 -A2 -F 'Process: com.manul.lock' "$RUNNER_TEMP/android-runtime.log" | grep -Fq 'FATAL EXCEPTION'; then
  echo "Manul crashed during clean startup." >&2
  failed=1
fi
if ! adb shell dumpsys activity activities | grep -E '(mResumedActivity:|topResumedActivity=).*com.manul.lock/\.MainActivity' >/dev/null; then
  echo "MainActivity is not resumed." >&2
  adb shell dumpsys activity activities
  failed=1
fi
if (( failed )); then exit "$failed"; fi

echo "Clean launch passed; injecting a separate crash to verify the fallback."
adb shell am crash com.manul.lock >/dev/null 2>&1 || true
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
dumped=0
for attempt in {1..5}; do
  if adb shell uiautomator dump --compressed /sdcard/crash-window.xml >/dev/null 2>&1; then
    dumped=1
    break
  fi
  sleep 1
done
if (( ! dumped )); then
  echo "Could not inspect the crash fallback UI." >&2
  adb logcat -d -s AndroidRuntime:E ManulCrash:E
  exit 1
fi
adb shell cat /sdcard/crash-window.xml > "$RUNNER_TEMP/crash-window.xml" || exit 1
# am crash injects a RuntimeException ("This is a crash"). The old
# RemoteServiceException assertion was unrelated and failed on API 27+.
if ! grep -Eq 'RuntimeException|This is a crash' "$RUNNER_TEMP/crash-window.xml"; then
  echo "Crash fallback did not display the injected RuntimeException trace." >&2
  cat "$RUNNER_TEMP/crash-window.xml" >&2
  exit 1
fi
if ! grep -q 'resource-id="com.manul.lock:id/crash_report_button"' "$RUNNER_TEMP/crash-window.xml"; then
  echo "Crash fallback did not display the GitHub report button." >&2
  cat "$RUNNER_TEMP/crash-window.xml" >&2
  exit 1
fi
