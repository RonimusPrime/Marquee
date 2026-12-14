#!/usr/bin/env bash
# Installs the release APK on the CI emulator, opens Marquee, and fails the build if it crashes or
# isn't running 25 seconds later. Catches launch crashes (like build 79's) before anyone gets them.
set -uo pipefail
APK="$1"
PKG=com.ronimus.marquee

adb install -r "$APK" || { echo "::error::APK didn't install on the emulator"; exit 1; }
adb logcat -c
adb shell am start -W -n "$PKG/.MainActivity"
sleep 25

crash=$(adb logcat -d -b crash)
if echo "$crash" | grep -q "$PKG"; then
  echo "::error::Marquee crashed after launch"
  echo "$crash"
  exit 1
fi
if ! adb shell pidof "$PKG" >/dev/null; then
  echo "::error::Marquee isn't running 25 s after launch"
  adb logcat -d | grep -iE "$PKG|AndroidRuntime" | tail -100
  exit 1
fi
echo "Marquee launched and stayed up"
if [[ "${2:-}" == tv ]]; then
  bash .github/tv-navigation.sh || exit 1
fi
