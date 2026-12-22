#!/bin/bash
# Runs the plain-Java checks of the decoder and the alert rules.
set -e
cd "$(dirname "$0")"
T=$(mktemp -d)
# Maven Central sometimes answers 429 to GitHub's runners: retry, then use Google's mirror of it
J=org/json/json/20240303/json-20240303.jar
curl -fsS --retry 3 --retry-delay 5 -o "$T/json.jar" "https://repo1.maven.org/maven2/$J" \
  || curl -fsS --retry 3 -o "$T/json.jar" "https://maven-central.storage-download.googleapis.com/maven2/$J"
javac -encoding UTF-8 -cp "$T/json.jar" -d "$T/out" ../android-build/java/Thermo.java ../android-build/java/Rules.java ../android-build/java/SensorLog.java FakeSensor.java LogicTest.java
java -cp "$T/json.jar:$T/out" io.github.zonnestralen.klimaat.LogicTest
