#!/bin/bash
# Installs the app on the running emulator, walks through it and collects screenshots and the log.
cd "$(dirname "$0")" && mkdir -p results
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
adb shell am instrument -w io.github.zonnestralen.podcast.test/androidx.test.runner.AndroidJUnitRunner | tee results/test.txt
adb shell screencap -p /sdcard/end.png && adb pull /sdcard/end.png results/end.png
adb pull /sdcard/Android/data/io.github.zonnestralen.podcast/files/. results/ || true
adb logcat -d > results/logcat.txt
grep -q "^OK (" results/test.txt
