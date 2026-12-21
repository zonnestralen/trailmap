#!/bin/bash
# Emulator check of the phone screen: seeds sample lists, opens each page, plays a test file, takes screenshots.
cd "$(dirname "$0")" && mkdir -p results
APP=io.github.zonnestralen.vista
until [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do sleep 2; done
sleep 20
# the emulator's launcher often shows "isn't responding" on a slow start, over our screen
adb shell pm disable-user --user 0 com.google.android.apps.nexuslauncher >/dev/null 2>&1
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1
adb install -r app/build/outputs/apk/debug/app-debug.apk
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION ACCESS_BACKGROUND_LOCATION POST_NOTIFICATIONS; do adb shell pm grant $APP android.permission.$p; done
python3 seed.py /tmp/seed
for f in nyt progress; do
  adb push /tmp/seed/$f.xml /data/local/tmp/$f.xml >/dev/null
  adb shell "run-as $APP sh -c 'mkdir -p shared_prefs && cp /data/local/tmp/$f.xml shared_prefs/$f.xml'"
done
adb logcat -c
shot() { sleep 4; adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1; sleep 1; adb shell screencap -p /sdcard/s.png && adb pull /sdcard/s.png "results/$1.png" >/dev/null; }
n=1
for page in later top topics history topic:ai settings; do
  adb shell am start -f 0x24000000 -n $APP/.MainActivity --es page "$page" >/dev/null
  shot "$n-${page/:/-}"; n=$((n+1))
done
# play the first Most read article (the test file) and open the full player
adb shell am start -f 0x24000000 -n $APP/.MainActivity --es page top >/dev/null; sleep 4
tap() { # tap the element whose content-desc starts with $1
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null; adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null
  b=$(grep -o "content-desc=\"$1[^\"]*\"[^>]*bounds=\"\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]\"" /tmp/ui.xml | head -1 | grep -o '\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]')
  [ -z "$b" ] && { echo "not found: $1"; return 1; }
  read x1 y1 x2 y2 <<<"$(echo "$b" | tr -c '0-9' ' ')"
  adb shell input tap $(( (x1+x2)/2 )) $(( (y1+y2)/2 ))
}
tap "Play Test article: how chip" && sleep 6 && shot "$n-mini-player"; n=$((n+1))
tap "Open the player" && shot "$n-full-player"
adb logcat -d > results/logcat.txt
bad=0
if grep -q "FATAL EXCEPTION" results/logcat.txt; then grep -A15 "FATAL EXCEPTION" results/logcat.txt | head -40; bad=1; fi
for f in results/[1-9]-*.png; do
  convert "$f" -resize 360x -quality 55 /tmp/s.jpg && echo "SHOT $(basename "$f" .png) $(base64 -w0 /tmp/s.jpg)"
done
exit $bad
