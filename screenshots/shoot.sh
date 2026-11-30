#!/usr/bin/env bash
# Photographs the app on a running emulator against the recorded demo dashboard.
set -euxo pipefail
PKG=io.github.tym83.claudedash
OUT=screenshots/out
mkdir -p "$OUT"

python3 screenshots/replay.py 7761 > "$OUT/replay.log" 2>&1 &
adb reverse tcp:7761 tcp:7761
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0

# A clean status bar: fixed clock, full battery and signal, no stray icons.
adb shell settings put global sysui_demo_allowed 1
demo() { adb shell am broadcast -a com.android.systemui.demo -e command "$@" > /dev/null; }
demo enter
demo clock -e hhmm 0941
demo battery -e level 86 -e plugged false
demo network -e wifi show -e level 4 -e mobile show -e level 4 -e datatype none
demo notifications -e visible false

shot() { sleep "${2:-4}"; adb exec-out screencap -p > "$OUT/$1.png"; }
tap_text() {
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null
  adb pull /sdcard/ui.xml "$OUT/ui.xml" > /dev/null
  xy=$(python3 - "$1" "$OUT/ui.xml" <<'PY'
import re, sys
want, path = sys.argv[1], sys.argv[2]
for node in re.finditer(r'<node [^>]*>', open(path, encoding="utf-8").read()):
    n = node.group(0)
    text = (re.search(r'text="([^"]*)"', n) or [None, ""])[1] + " " + (re.search(r'content-desc="([^"]*)"', n) or [None, ""])[1]
    if want in text:
        x1, y1, x2, y2 = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n).groups())
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break
PY
)
  [ -n "$xy" ] && adb shell input tap $xy
}

adb shell am start -n "$PKG/.MainActivity"
shot 01-pairing 8

adb shell "am start -a android.intent.action.VIEW -d 'claudedash://pair?url=http://127.0.0.1:7761&code=demo' $PKG"
shot 02-panel 12
adb shell input swipe 540 1900 540 500 600
shot 03-blocks 3
adb shell input swipe 540 2000 540 300 600
adb shell input swipe 540 2000 540 300 600
shot 04-cards 3

adb shell am start -n "$PKG/.MainActivity" --es project project_sheeternetes --es view overview
shot 05-project 6
adb shell input swipe 540 2000 540 700 600
shot 05b-roadmap 3
adb shell am start -n "$PKG/.MainActivity" --es project project_kuberoot --es view chat
shot 06-chat 8

adb shell am start -n "$PKG/.MainActivity" --es page aeman
shot 07-aeman 4

adb shell am start -n "$PKG/.MainActivity" -a io.github.tym83.claudedash.CHECK_NOW
sleep 8
adb shell am start -n "$PKG/.MainActivity" -a io.github.tym83.claudedash.CHECK_NOW
sleep 10
demo notifications -e visible true
adb shell cmd statusbar expand-notifications
shot 08-notification 4
adb shell cmd statusbar collapse
adb shell input keyevent KEYCODE_HOME
sleep 2
# Tapping the notification after leaving the app must land in the project's chat.
adb shell am start -n "$PKG/.MainActivity" --es page projects
sleep 4
adb shell am start -n "$PKG/.MainActivity" --es project project_kuberoot --es view chat
shot 09-from-notification 6
