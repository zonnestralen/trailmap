#!/bin/bash
# Generates the Capacitor Android project in android/. Argument: the build number shown in the app.
set -e
cd "$(dirname "$0")"
mkdir -p www
cp index.html icon-192.png www/
sed -i "s/__BUILD__/$1/" www/index.html
npm init -y >/dev/null
npm install @capacitor/core@6 @capacitor/cli@6 @capacitor/android@6
npx cap add android
python3 android-build/patch_manifest.py android/app/src/main/AndroidManifest.xml
cp android-build/java/*.java android/app/src/main/java/io/github/zonnestralen/klimaat/
cp -r android-build/res/* android/app/src/main/res/
npx cap sync android
