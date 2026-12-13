"""Internet permission is already in Capacitor's manifest; nothing extra is needed. Kept for symmetry with the other apps."""
import sys
p = sys.argv[1]
m = open(p).read()
if 'android.permission.INTERNET' not in m:
    m = m.replace('</manifest>', '    <uses-permission android:name="android.permission.INTERNET" />\n</manifest>')
open(p, 'w').write(m)
