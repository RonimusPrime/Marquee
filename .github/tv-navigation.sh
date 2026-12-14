#!/usr/bin/env bash
# Fresh emulator only: exercise the empty-library entry and Settings via the real D-pad.
set -euo pipefail
PKG=com.ronimus.marquee
dump_screen() {
  adb shell uiautomator dump /sdcard/marquee-test.xml >/dev/null
  adb shell cat /sdcard/marquee-test.xml | tr -d '\r' > /tmp/marquee-test.xml
}
wait_text() {
  local expected="$1"
  for attempt in $(seq 1 12); do
    if dump_screen && python3 - "$expected" <<'PY'
import sys
import xml.etree.ElementTree as ET
try:
    root = ET.parse("/tmp/marquee-test.xml")
except (OSError, ET.ParseError):
    sys.exit(1)
sys.exit(0 if any(sys.argv[1] in (n.get("text", ""), n.get("content-desc", "")) and n.get("package") == "com.ronimus.marquee" for n in root.iter("node")) else 1)
PY
    then return 0; fi
    sleep 2
  done
  echo "::error::Expected TV screen not found: $expected"
  cat /tmp/marquee-test.xml || true
  return 1
}
wait_text "Open Settings"
adb shell input keyevent KEYCODE_DPAD_CENTER
wait_text "Media folders"
adb shell input keyevent KEYCODE_BACK
wait_text "Open Settings"
adb shell input keyevent KEYCODE_DPAD_CENTER
wait_text "Media folders"
crash=$(adb logcat -d -b crash)
if grep -q "$PKG" <<< "$crash"; then
  echo "::error::Marquee crashed during TV navigation"
  echo "$crash"
  exit 1
fi
adb shell pidof "$PKG" >/dev/null
echo "TV D-pad Home/Settings round trip passed"
