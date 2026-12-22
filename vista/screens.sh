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
n=$((n+1))
# steering wheel keys: Next = +30 s, Previous = -15 s, within the same article (paused, so the position stands still)
session_of() { adb shell dumpsys media_session | tr -d '\r' | grep -A25 "NYT Player $APP" ; }
pos() { session_of | grep -o ' position=[0-9]*' | head -1 | cut -d= -f2; }
name() { session_of | grep -m1 'metadata:'; }
wheel=0
adb shell cmd media_session dispatch pause; sleep 2
adb logcat -c
p0=$(pos); t0=$(name)
adb shell cmd media_session dispatch next; sleep 2; p1=$(pos)
adb shell cmd media_session dispatch previous; sleep 2; p2=$(pos); t2=$(name)
echo "===== WHEEL KEYS: $p0 -> next $p1 -> previous $p2"; echo "$t0"; echo "$t2"
session_of | grep -E "state=|custom" | cut -c1-900
[ -n "$p0" ] && [ -n "$p2" ] && [ "$t0" = "$t2" ] && [ $((p1-p0)) -ge 29000 ] && [ $((p1-p0)) -le 31000 ] \
  && [ $((p1-p2)) -ge 14000 ] && [ $((p1-p2)) -le 16000 ] || { echo "WHEEL KEYS FAILED"; session_of; wheel=1; }
# --- swipes in Most read: left hides (with Undo), right adds to ListenList
center_y() { # y of the element whose content-desc starts with $1
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null; adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null
  grep -o "content-desc=\"$1[^\"]*\"[^>]*bounds=\"\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]\"" /tmp/ui.xml | head -1 \
    | grep -o '\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]' | tr -c '0-9' ' ' | awk '{print int(($2+$4)/2)}'
}
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell am start -f 0x24000000 -n $APP/.MainActivity --es page top >/dev/null; sleep 4
y=$(center_y "More for Test article: Europe"); echo "swipe left at y=$y"
[ -n "$y" ] && adb shell input swipe 900 $y 150 $y 250 && sleep 1 && adb shell screencap -p /sdcard/s.png && adb pull /sdcard/s.png "results/$n-swipe-hide.png" >/dev/null; n=$((n+1))
y=$(center_y "More for Test article: the economics"); echo "swipe right at y=$y"
[ -n "$y" ] && adb shell input swipe 150 $y 950 $y 250 && sleep 1
adb shell am start -f 0x24000000 -n $APP/.MainActivity --es page later >/dev/null; shot "$n-listenlist-after-swipe"; n=$((n+1))

echo "===== JOBS"; adb shell dumpsys jobscheduler | grep -iE "vista|#u0a[0-9]+/50[123]" | head -20
echo "===== APP LOG SO FAR"; adb logcat -d -s VistaNyt | cut -c1-200 | tail -30
# --- refresh test: offline every step fails but all are tried; back online only the failed steps run again
adb shell am start -f 0x24000000 -n $APP/.MainActivity --es page settings >/dev/null; sleep 2
adb shell svc wifi disable; adb shell svc data disable; sleep 8
adb logcat -c
adb shell cmd jobscheduler run -f $APP 501
for i in $(seq 1 30); do adb logcat -d -s VistaNyt | grep -qE "Refresh: (all done|done except)" && break; sleep 5; done
adb logcat -d -s VistaNyt > results/refresh-offline.txt
echo "===== REFRESH OFFLINE"; grep -E "Refresh|Most read|: checked|feed failed" results/refresh-offline.txt | cut -c1-220 | head -40
adb shell am start -f 0x24000000 -n $APP/.MainActivity --es page settings >/dev/null; shot "$n-refresh-offline"; n=$((n+1))
adb shell svc wifi enable; adb shell svc data enable
for i in $(seq 1 30); do adb shell ping -c1 -W2 rss.nytimes.com >/dev/null 2>&1 && break; sleep 3; done
echo "network back after ~$((i*3)) s"; sleep 15
adb logcat -c
adb shell cmd jobscheduler run -f $APP 501
for i in $(seq 1 150); do adb logcat -d -s VistaNyt | grep -qE "Refresh: (all done|done except)" && break; sleep 10; done
adb logcat -d -s VistaNyt > results/refresh-online.txt
echo "===== REFRESH ONLINE"; grep -E "Refresh|Most read|: checked|feed failed|HTTP" results/refresh-online.txt | cut -c1-220 | head -60
adb shell am start -f 0x24000000 -n $APP/.MainActivity --es page top >/dev/null; shot "$n-most-read-after-refresh"; n=$((n+1))
adb shell am start -f 0x24000000 -n $APP/.MainActivity --es page settings >/dev/null; shot "$n-refresh-online"; n=$((n+1))
adb logcat -d > results/logcat.txt
bad=0
if grep -q "FATAL EXCEPTION" results/logcat.txt; then grep -A15 "FATAL EXCEPTION" results/logcat.txt | head -40; bad=1; fi
[ "$wheel" = 0 ] || bad=1
for f in results/[0-9]*-*.png; do
  convert "$f" -resize 360x -quality 55 /tmp/s.jpg && echo "SHOT $(basename "$f" .png) $(base64 -w0 /tmp/s.jpg)"
done
exit $bad
