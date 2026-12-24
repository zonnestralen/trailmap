#!/bin/bash
# Adds the shared look to an app. Run it from the app's folder, right after `npx cap add android`
# and the copy of the app's own Java. Argument: the app's folder of web files (www).
# MainActivity must register the plugin: registerPlugin(io.github.zonnestralen.look.Look.class)
set -e
HERE="$(cd "$(dirname "$0")" && pwd)"
cp "$HERE"/look.css "$HERE"/look.js "$HERE"/archivo.woff2 "$HERE"/archivo-LICENSE.txt "${1:-www}/"
D=android/app/src/main/java/io/github/zonnestralen/look
mkdir -p "$D"
cp "$HERE/Look.java" "$D/"
