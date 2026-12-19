"""Lets the app see the NPO Start app (package visibility, Android 11+) so episodes open straight in it."""
import sys
p = sys.argv[1]
m = open(p).read()
queries = '''    <queries>
        <package android:name="nl.uitzendinggemist" />
    </queries>
'''
if '<queries>' not in m:
    m = m.replace('</manifest>', queries + '</manifest>', 1)
if 'android.permission.INTERNET' not in m:
    m = m.replace('</manifest>', '    <uses-permission android:name="android.permission.INTERNET" />\n</manifest>', 1)
open(p, 'w').write(m)
print(m)
