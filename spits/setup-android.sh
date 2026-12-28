#!/bin/bash
# Generates the Capacitor Android project in android/. Argument: the build number shown in the app.
set -e
cd "$(dirname "$0")"
mkdir -p www
cp index.html update.js icon-192.png www/
sed -i "s/__BUILD__/$1/" www/update.js
npm init -y >/dev/null
npm install @capacitor/core@6 @capacitor/cli@6 @capacitor/android@6
npx cap add android
M=android/app/src/main
python3 android-build/patch_manifest.py $M/AndroidManifest.xml
cp android-build/java/*.java $M/java/io/github/zonnestralen/spits/
cp -r android-build/res/* $M/res/
# Android Auto: the shared media app form in car/
python3 ../car/patch_manifest.py $M/AndroidManifest.xml .SpitsCar SpitsTracker
mkdir -p $M/java/io/github/zonnestralen/car
cp ../car/*.java $M/java/io/github/zonnestralen/car/
cp -r ../car/res/* $M/res/
bash ../tile/add.sh io.github.zonnestralen.spits SpitsTile # the tile in Vandaag
bash ../look/add.sh www # the one look of all apps
npx cap sync android
# Maven Central answers 429 to GitHub's runners at times, so ask Google's mirror of it first
R="maven { url 'https://maven-central.storage-download.googleapis.com/maven2/' }"
grep -rl --include=*.gradle 'mavenCentral()' android node_modules/@capacitor/android | xargs sed -i "s#mavenCentral()#$R\n        mavenCentral()#"
