#!/bin/bash
# On an emulator: opens the app twice, checks that it speaks the whole sentence each time and nothing crashes.
A=io.github.zonnestralen.gobart; R=gobart/results; mkdir -p $R; bad=0
said() { adb logcat -d -s GoBart:V | grep -c "done ltap"; }
waitfor() { for _ in $(seq 60); do [ "$(said)" -ge "$1" ] && { echo "ok   $2"; return; }; sleep 1; done; echo "FAIL $2"; bad=1; }
adb install -r gobart/signed/GoBart.apk || exit 1
adb logcat -c
adb shell am start -W -n $A/.MainActivity
waitfor 1 "speaks when opened"
adb exec-out screencap -p > $R/1-open.png
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 5
adb exec-out screencap -p > $R/2-turned.png
[ "$(said)" = 1 ] && echo "ok   silent when turned" || { echo "FAIL speaks again when turned"; bad=1; }
adb shell settings put system user_rotation 0; sleep 2
adb shell input keyevent 3; sleep 3
adb shell am start -W -n $A/.MainActivity
waitfor 2 "speaks when opened again"
adb logcat -d -s GoBart:V AndroidRuntime:E
adb logcat -d -s AndroidRuntime:E | grep -q $A && { echo "FAIL crash"; bad=1; }
exit $bad
