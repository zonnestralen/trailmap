#!/bin/bash
# run.sh APP: installs APP (spits or luchtig) on the running emulator, runs CarTest and collects the tile pictures.
cd "$(dirname "$0")/../../$1" && mkdir -p results
APP=io.github.zonnestralen.$1
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
adb install -r android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
# Some emulator starts have Wi-Fi without internet; reconnect until Android calls a network VALIDATED.
online() { adb shell dumpsys connectivity | sed 's/NOT_VALIDATED//g' | grep -q 'NetworkAgentInfo.*VALIDATED'; }
for try in 1 2 3 4 5; do
  for s in $(seq 20); do online && break 2; sleep 1; done
  adb shell cmd connectivity airplane-mode enable; sleep 3; adb shell cmd connectivity airplane-mode disable
done
online && echo "emulator is online" || echo "the emulator has no internet"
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
