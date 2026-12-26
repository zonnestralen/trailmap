#!/bin/bash
# Generates the Capacitor Android project in android/. Argument: the build number shown in the app.
set -e
cd "$(dirname "$0")"
[ -f tariffs.json ] || node tools/build-data.mjs tariffs.json
mkdir -p www
cp index.html style.css core.js app.js update.js tariffs.json ../leaflet.js ../leaflet.css www/
sed -i "s/__BUILD__/$1/" www/update.js
npm init -y >/dev/null
npm install @capacitor/core@6 @capacitor/cli@6 @capacitor/android@6
npx cap add android
M=android/app/src/main
python3 android-build/patch_manifest.py $M/AndroidManifest.xml
cp android-build/java/*.java $M/java/io/github/zonnestralen/parkeren/
cp -r android-build/res/* $M/res/
bash ../look/add.sh www # the one look of all apps
npx cap sync android
# Maven Central answers 429 to GitHub's runners at times, so ask Google's mirror of it first
R="maven { url 'https://maven-central.storage-download.googleapis.com/maven2/' }"
grep -rl --include=*.gradle 'mavenCentral()' android node_modules/@capacitor/android | xargs sed -i "s#mavenCentral()#$R\n        mavenCentral()#"
sed -i -E 's/minSdkVersion = [0-9]+/minSdkVersion = 26/' android/variables.gradle
