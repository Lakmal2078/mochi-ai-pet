#!/usr/bin/env bash
# Physical Android device verification script for Mochi AI Pet + CodePuff integration.
# Usage: bash scripts/run_physical_device_tests.sh
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ANDROID_DIR="${REPO_ROOT}/android"
PKG="com.mochipet"

if ! command -v adb >/dev/null 2>&1; then
  echo "ERROR: adb not found in PATH. Install Android platform-tools first." >&2
  exit 1
fi

DEVICE_COUNT="$(adb devices | awk 'NR>1 && $2=="device" {count++} END {print count+0}')"
if [[ "${DEVICE_COUNT}" -lt 1 ]]; then
  echo "ERROR: No authorized physical Android device detected via 'adb devices'." >&2
  echo "Connect a device with USB Debugging enabled and accept the RSA prompt, then re-run." >&2
  exit 2
fi

echo "==> Detected ${DEVICE_COUNT} Android device(s):"
adb devices -l

echo "==> 1/4 Running Android instrumentation tests (CodePuffDeviceTest: 17 packs + 264 animations + settings)..."
(cd "${ANDROID_DIR}" && gradle connectedDebugAndroidTest --no-daemon)

echo "==> 2/4 Installing debug APK and granting overlay permission for live smoke check..."
adb install -r "${ANDROID_DIR}/app/build/outputs/apk/debug/app-debug.apk"
adb shell appops set "${PKG}" SYSTEM_ALERT_WINDOW allow || true

echo "==> 3/4 Dispatching live verified AI Agent events to PetOverlayService..."
adb logcat -c
adb shell am start-foreground-service -n "${PKG}/.overlay.PetOverlayService"
sleep 2

for payload in \
  '{"agent":"antigravity","session_id":"qa1","event_type":"tool_start","activity":"coding"}' \
  '{"agent":"antigravity","session_id":"qa1","event_type":"tool_start","activity":"test"}' \
  '{"agent":"antigravity","session_id":"qa1","event_type":"tool_end","activity":"test","outcome":"success","test_verdict":"pass"}' \
  '{"agent":"claude","session_id":"qa1","event_type":"permission_request"}' \
  '{"agent":"codex","session_id":"qa1","event_type":"session_end"}'; do
  echo "  -> Sending event: ${payload}"
  adb shell am start-foreground-service \
    -n "${PKG}/.overlay.PetOverlayService" \
    -a "${PKG}.ACTION_AGENT_EVENT" \
    --es extra_agent_event_json "${payload}" >/dev/null
  sleep 2
done

echo "==> 4/4 Checking logcat for crashes or fatal exceptions..."
if adb logcat -d | grep -E "FATAL EXCEPTION|AndroidRuntime.*${PKG}" >/dev/null; then
  echo "ERROR: Crash detected in logcat!" >&2
  adb logcat -d | grep -E -A 15 "FATAL EXCEPTION|AndroidRuntime.*${PKG}" >&2
  exit 3
fi

adb shell am start-foreground-service -n "${PKG}/.overlay.PetOverlayService" -a "${PKG}.ACTION_STOP" >/dev/null || true
echo "SUCCESS: All physical-device tests and live overlay agent event checks passed with zero crashes!"
