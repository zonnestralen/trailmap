"""Registers the alert receiver, the widget and the permissions in the generated AndroidManifest."""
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
        <receiver android:name=".Widget" android:exported="false" android:label="Luchtig">
            <intent-filter>
                <action android:name="android.appwidget.action.APPWIDGET_UPDATE" />
            </intent-filter>
            <meta-data android:name="android.appwidget.provider" android:resource="@xml/luchtig_widget_info" />
        </receiver>
        <service android:name=".Widget$Job" android:exported="false" android:permission="android.permission.BIND_JOB_SERVICE" />
'''
m = m.replace('</application>', receiver + '    </application>', 1)
# Alerts must arrive on time (30 minutes before leaving, at sunrise), so this app uses exact alarms.
extra = '''    <uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED" />
    <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
    <uses-permission android:name="android.permission.SCHEDULE_EXACT_ALARM" android:maxSdkVersion="32" />
    <uses-permission android:name="android.permission.USE_EXACT_ALARM" />
    <uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION" />
    <uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />
    <uses-feature android:name="android.hardware.location.gps" android:required="false" />
    <queries>
        <package android:name="io.github.zonnestralen.charge" />
        <package android:name="io.github.zonnestralen.weerjaren" />
    </queries>
'''
m = m.replace('</manifest>', extra + '</manifest>', 1)
if 'android.permission.INTERNET' not in m:
    m = m.replace('</manifest>', '    <uses-permission android:name="android.permission.INTERNET" />\n</manifest>')
open(p, 'w').write(m)
print(m)
