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
# the car screen (a stand-in drawn from the same lists Android Auto reads)
car() { adb shell am start -f 0x24000000 -n $APP/.CarPreview "$@" >/dev/null; }
for t in 0 1 2 3; do car --ei tab $t; shot "$n-car-tab$t"; n=$((n+1)); done
car --ei tab 3 --es open nyt:topic:ai --es title AI; shot "$n-car-topic-ai"; n=$((n+1))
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
car --ez playing true; shot "$n-car-playing"; n=$((n+1))
car --ei tab 2; shot "$n-car-most-read-playing"; n=$((n+1))
# the morning mix: one tap on the ListenList page
adb shell am start -f 0x24000000 -n $APP/.MainActivity --es page later >/dev/null; sleep 3
shot "$n-mix-card"; n=$((n+1))
tap "Play my morning mix" && sleep 10 && shot "$n-mix-playing"; n=$((n+1))
car --ez playing true; shot "$n-car-mix-playing"; n=$((n+1))
car --ei tab 0; shot "$n-car-foryou-mix"; n=$((n+1))
echo "===== MIX LOG"; adb logcat -d -s VistaNyt | grep -iE "mix|headline|Play:|Next in" | cut -c1-200 | tail -20
adb shell am start -f 0x24000000 -n $APP/.MainActivity --es page top >/dev/null; sleep 2
# --- swipes in Most read: left hides (with Undo), right adds to ListenList
center_y() { # y of the element whose content-desc starts with $1
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null; adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null
  grep -o "content-desc=\"$1[^\"]*\"[^>]*bounds=\"\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]\"" /tmp/ui.xml | head -1 \
    | grep -o '\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]' | tr -c '0-9' ' ' | awk '{print int(($2+$4)/2)}'
}
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell am start -f 0x24000000 -n $APP/.MainActivity --es page top >/dev/null; sleep 4
# hold a row: its menu
y=$(center_y "Test article: the economics"); echo "hold at y=$y"
[ -n "$y" ] && adb shell input swipe 500 $y 500 $y 1000 && sleep 1 && adb shell screencap -p /sdcard/s.png && adb pull /sdcard/s.png "results/$n-hold-menu.png" >/dev/null; n=$((n+1))
adb shell input keyevent KEYCODE_BACK; sleep 1
# pull down halfway (and back up, so nothing starts): the hint above the list
adb shell input motionevent DOWN 540 700; for yy in 800 900 1000 1100 1200 1300; do adb shell input motionevent MOVE 540 $yy; done
sleep 1; adb shell screencap -p /sdcard/s.png && adb pull /sdcard/s.png "results/$n-pull-hint.png" >/dev/null; n=$((n+1))
for yy in 1100 900 700 600; do adb shell input motionevent MOVE 540 $yy; done; adb shell input motionevent UP 540 600; sleep 1
y=$(center_y "Test article: Europe"); echo "swipe left at y=$y"
[ -n "$y" ] && adb shell input swipe 700 $y 80 $y 250 && sleep 1 && adb shell screencap -p /sdcard/s.png && adb pull /sdcard/s.png "results/$n-swipe-hide.png" >/dev/null; n=$((n+1))
y=$(center_y "Test article: the economics"); echo "swipe right at y=$y"
[ -n "$y" ] && adb shell input swipe 150 $y 950 $y 250 && sleep 1
adb shell am start -f 0x24000000 -n $APP/.MainActivity --es page later >/dev/null; shot "$n-listenlist-after-swipe"; n=$((n+1))

# dark mode: Appearance is on Automatic, so the app follows the phone
adb shell cmd uimode night yes >/dev/null; sleep 2
for page in later top topics settings; do
  adb shell am start -f 0x24000000 -n $APP/.MainActivity --es page "$page" >/dev/null
  shot "$n-dark-$page"; n=$((n+1))
done
tap "Open the player" && shot "$n-dark-player"; n=$((n+1))
adb shell cmd uimode night no >/dev/null; sleep 2

# a newer build, pretended: the pop-up with what is new, the bar after Later, and the card in Settings
cat > /tmp/updates.xml <<'XML'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><int name="newest" value="9999" /><string name="text">- First line of what is new&#10;- A second, longer line that does not fit next to the first one on a phone</string></map>
XML
adb push /tmp/updates.xml /data/local/tmp/updates.xml >/dev/null
adb shell am force-stop $APP
adb shell "run-as $APP cp /data/local/tmp/updates.xml shared_prefs/updates.xml"
adb shell am start -W -n $APP/.MainActivity --es page later >/dev/null; shot "$n-update-popup"; n=$((n+1))
adb shell uiautomator dump /sdcard/ui.xml >/dev/null; adb shell cat /sdcard/ui.xml | grep -q "NYT Player build 9999 is ready" || { echo "no update pop-up"; upd=1; }
adb shell input keyevent KEYCODE_BACK; shot "$n-update-bar"; n=$((n+1))
adb shell uiautomator dump /sdcard/ui.xml >/dev/null; adb shell cat /sdcard/ui.xml | grep -q "Build 9999 is ready" || { echo "no update bar"; upd=1; }
adb shell am start -f 0x24000000 -n $APP/.MainActivity --es page settings >/dev/null; sleep 2
for i in 1 2 3 4; do adb shell uiautomator dump /sdcard/ui.xml >/dev/null; adb shell cat /sdcard/ui.xml | grep -q "Update now to build 9999" && break; adb shell input swipe 540 1700 540 900 400; sleep 1; done
shot "$n-update-card"; n=$((n+1))
adb shell cat /sdcard/ui.xml | grep -q "Update now to build 9999" || { echo "no update card"; upd=1; }
adb shell "run-as $APP rm shared_prefs/updates.xml"; adb shell am force-stop $APP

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
bad=${upd:-0}
if grep -q "FATAL EXCEPTION" results/logcat.txt; then grep -A15 "FATAL EXCEPTION" results/logcat.txt | head -40; bad=1; fi
for f in results/[0-9]*-*.png; do
  w=360; case "$f" in *car*) w=800;; esac
  convert "$f" -resize ${w}x -quality 60 /tmp/s.jpg && echo "SHOT $(basename "$f" .png) $(base64 -w0 /tmp/s.jpg)"
done
exit $bad
