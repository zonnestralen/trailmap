"""Adds the permissions for the location and the connection to the generated AndroidManifest."""
import sys
p = sys.argv[1]
m = open(p).read()
# Without ACCESS_NETWORK_STATE the web page always believes it is online and never hears that the connection is back.
extra = '''    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
    <uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION" />
    <uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />
    <uses-feature android:name="android.hardware.location.gps" android:required="false" />
'''
m = m.replace('</manifest>', extra + '</manifest>', 1)
if 'android.permission.INTERNET' not in m:
    m = m.replace('</manifest>', '    <uses-permission android:name="android.permission.INTERNET" />\n</manifest>')
open(p, 'w').write(m)
