#!/bin/bash
# Gives an app a tile in Vandaag. Run in the app's folder, after its own Android files are in place.
# Arguments: the package of the app and the class of its tile, for example io.github.zonnestralen.spits SpitsTile
set -e
M=android/app/src/main
HERE="$(dirname "${BASH_SOURCE[0]}")"
mkdir -p $M/java/io/github/zonnestralen/tile
cp "$HERE/TileProvider.java" $M/java/io/github/zonnestralen/tile/
python3 - "$M/AndroidManifest.xml" "$1" "$2" <<'PY'
import sys
path, package, name = sys.argv[1:]
m = open(path).read()
# exported, because Vandaag is another app; TileProvider itself refuses every app with another signature
m = m.replace('</application>', f'''        <provider android:name="{package}.{name}" android:authorities="{package}.tile" android:exported="true" />
    </application>''', 1)
open(path, 'w').write(m)
PY
