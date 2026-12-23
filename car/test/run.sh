#!/bin/bash
# run.sh APP: installs APP (spits or luchtig) on the running emulator, runs CarTest and collects the tile pictures.
cd "$(dirname "$0")/../../$1" && mkdir -p results
APP=io.github.zonnestralen.$1
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
adb install -r android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
adb shell am instrument -w $APP.test/androidx.test.runner.AndroidJUnitRunner | tee results/test.txt
adb pull /sdcard/Android/data/$APP/files/. results/ >/dev/null 2>&1
adb logcat -d > results/logcat.txt
grep -E "Smoke *:|CarMedia|ANR in" results/logcat.txt | cut -c1-330 | head -60
grep -A12 "FATAL EXCEPTION" results/logcat.txt | head -40
command -v convert >/dev/null || (sudo apt-get update -q && sudo apt-get install -yq imagemagick) >/dev/null 2>&1
for f in results/*.png; do # small copies in the build log, for reviewers who can't open artifacts
  convert "$f" -resize 300x -quality 60 /tmp/s.jpg && echo "SHOT $(basename "$f" .png) $(base64 -w0 /tmp/s.jpg)"
done
grep -q "^OK (" results/test.txt
