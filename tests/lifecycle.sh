#!/usr/bin/env bash
set -euo pipefail
serial=$(adb get-serialno)
[[ "$serial" == emulator-* ]] || exit 1
tv() { adb -s "$serial" "$@"; }
[[ "$(tv shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]] || exit 1
tv install -r MinimalHome.apk
start() {
  tv shell am start -W -n tv.minimal.home/.MainActivity
  sleep 3
  tv shell dumpsys window > /tmp/minimal-window
  grep -E 'mCurrentFocus=.*tv.minimal.home' /tmp/minimal-window
}
trap 'tv logcat -b crash -d; tv logcat -d -s MinimalHome:W' EXIT
start
tv shell input keyevent 82
tv shell input keyevent 4
tv shell am start -W -a android.settings.SETTINGS
sleep 2
start
tv shell am force-stop tv.minimal.home
start
tv install -r StudioProbe.apk
tv shell am instrument -w tv.minimal.home/.StudioProbe | tee /tmp/studio-probe
grep -q 'studio=PASS cycles=10 retained=0' /tmp/studio-probe
if tv logcat -b crash -d | grep 'Process: tv.minimal.home'; then exit 1; fi
