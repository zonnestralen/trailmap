#!/bin/bash
# Runs the plain-Java checks of the decoder and the alert rules.
set -e
cd "$(dirname "$0")"
T=$(mktemp -d)
curl -fsS -o "$T/json.jar" https://repo1.maven.org/maven2/org/json/json/20240303/json-20240303.jar
javac -encoding UTF-8 -cp "$T/json.jar" -d "$T/out" ../android-build/java/Thermo.java ../android-build/java/Rules.java LogicTest.java
java -cp "$T/json.jar:$T/out" io.github.zonnestralen.klimaat.LogicTest
