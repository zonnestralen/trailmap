"""Registers the check for new episodes and its permissions, and lets the app see the NPO Start app (Android 11+) so episodes open straight in it."""
import sys
p = sys.argv[1]
m = open(p).read()
receiver = '''        <receiver android:name=".Alerts" android:exported="false">
            <intent-filter>
                <action android:name="android.intent.action.BOOT_COMPLETED" />
                <action android:name="android.intent.action.MY_PACKAGE_REPLACED" />
                <action android:name="android.intent.action.TIMEZONE_CHANGED" />
                <action android:name="android.intent.action.TIME_SET" />
            </intent-filter>
        </receiver>
'''
m = m.replace('</application>', receiver + '    </application>', 1)
# Without ACCESS_NETWORK_STATE the web page always believes it is online and never hears that the connection is back.
extra = '''    <queries>
        <package android:name="nl.uitzendinggemist" />
    </queries>
    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
    <uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED" />
    <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
'''
m = m.replace('</manifest>', extra + '</manifest>', 1)
if 'android.permission.INTERNET' not in m:
    m = m.replace('</manifest>', '    <uses-permission android:name="android.permission.INTERNET" />\n</manifest>', 1)
open(p, 'w').write(m)
