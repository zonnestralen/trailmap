#!/bin/bash
# Generates the Capacitor Android project in android/. Argument: the build number shown in the app.
set -e
cd "$(dirname "$0")"
mkdir -p www/data
cp index.html app.js years.js stations.js sources.js icon-192.png www/
cp data/*.json www/data/
sed -i "s/__BUILD__/$1/" www/index.html www/app.js
npm init -y >/dev/null
npm install @capacitor/core@6 @capacitor/cli@6 @capacitor/android@6
npx cap add android
cp -r android-build/res/* android/app/src/main/res/
npx cap sync android
grep -q android.permission.INTERNET android/app/src/main/AndroidManifest.xml
# Maven Central answers 429 to GitHub's runners at times, so ask Google's mirror of it first
R="maven { url 'https://maven-central.storage-download.googleapis.com/maven2/' }"
grep -rl --include=*.gradle 'mavenCentral()' android node_modules/@capacitor/android | xargs sed -i "s#mavenCentral()#$R\n        mavenCentral()#"
