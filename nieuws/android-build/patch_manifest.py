"""Adds the permission to see whether there is a connection to the generated AndroidManifest."""
import sys
p = sys.argv[1]
m = open(p).read()
# Without ACCESS_NETWORK_STATE the web page always believes it is online and never hears that the connection is back.
m = m.replace('</manifest>', '    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />\n</manifest>', 1)
if 'android.permission.INTERNET' not in m:
    m = m.replace('</manifest>', '    <uses-permission android:name="android.permission.INTERNET" />\n</manifest>')
open(p, 'w').write(m)
