#!/bin/bash
# Walks through the freshly installed app three times on the running emulator; collects screenshots and logs.
cd "$(dirname "$0")" && mkdir -p results
APP=io.github.zonnestralen.podcast
bad=0
until [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do sleep 2; done
sleep 20
# the emulator's launcher often shows "isn't responding" on a slow start, over our screen
adb shell pm disable-user --user 0 com.google.android.apps.nexuslauncher >/dev/null 2>&1
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1
for n in 1 2 3; do
  echo "===== round $n"
  adb uninstall $APP >/dev/null 2>&1
  adb install -r app/build/outputs/apk/debug/app-debug.apk
  adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
  adb logcat -c
  adb shell am instrument -w $APP.test/androidx.test.runner.AndroidJUnitRunner | tee results/test$n.txt | grep -vE "^\s+at (java|android|androidx|org|com)"
  adb shell screencap -p /sdcard/end.png && adb pull /sdcard/end.png results/9-end$n.png >/dev/null
  adb pull /sdcard/Android/data/$APP/files/. results/ >/dev/null 2>&1
  adb logcat -d > results/logcat$n.txt
  grep -E "Displayed |ANR in|FATAL EXCEPTION|Smoke *:|W Podcast" results/logcat$n.txt | cut -c1-230 | head -120
  grep -A12 "FATAL EXCEPTION" results/logcat$n.txt | head -40
  grep -q "^OK (" results/test$n.txt || { bad=1; adb shell dumpsys window | grep -E "mCurrentFocus|mFocusedApp"; }
done
# dark mode: Appearance is on Automatic, so the app follows the phone
adb shell cmd uimode night yes >/dev/null
adb shell am start -W -n $APP/.MainActivity >/dev/null; sleep 12
adb shell screencap -p /sdcard/dark.png && adb pull /sdcard/dark.png results/9-dark.png >/dev/null
adb shell pidof $APP >/dev/null || { echo "ChrisCast is not running in dark mode"; bad=1; }
adb shell cmd uimode night no >/dev/null
# a newer build, pretended: the pop-up with what is new, and the bar after Later
cat > /tmp/updates.xml <<'XML'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><int name="newest" value="9999" /><string name="text">- First line of what is new&#10;- A second, longer line that does not fit next to the first one on a phone</string></map>
XML
adb push /tmp/updates.xml /data/local/tmp/updates.xml >/dev/null
adb shell am force-stop $APP
adb shell "run-as $APP cp /data/local/tmp/updates.xml shared_prefs/updates.xml"
adb shell am start -W -n $APP/.MainActivity >/dev/null; sleep 8
adb shell screencap -p /sdcard/u.png && adb pull /sdcard/u.png results/9-update-popup.png >/dev/null
adb shell uiautomator dump /sdcard/ui.xml >/dev/null; adb shell cat /sdcard/ui.xml | grep -q "ChrisCast build 9999 is ready" || { echo "no update pop-up"; bad=1; }
adb shell input keyevent KEYCODE_BACK; sleep 2
adb shell screencap -p /sdcard/u.png && adb pull /sdcard/u.png results/9-update-bar.png >/dev/null
adb shell uiautomator dump /sdcard/ui.xml >/dev/null; adb shell cat /sdcard/ui.xml | grep -q "Build 9999 is ready" || { echo "no update bar"; bad=1; }
# Small copies in the build log, for reviewers who can't open artifacts
for f in results/[1-9]-*.png; do
  convert "$f" -resize 420x -quality 60 /tmp/s.jpg && echo "SHOT $(basename "$f" .png) $(base64 -w0 /tmp/s.jpg)"
done
exit $bad
