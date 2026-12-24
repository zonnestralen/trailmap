"""Registers the widget and the evening-notification receiver in the generated AndroidManifest."""
import sys
p = sys.argv[1]
m = open(p).read()
receiver = '''        <receiver android:name=".ChargeWidget" android:exported="false" android:label="Charge Planner">
            <intent-filter>
                <action android:name="android.appwidget.action.APPWIDGET_UPDATE" />
            </intent-filter>
            <meta-data android:name="android.appwidget.provider" android:resource="@xml/charge_widget_info" />
        </receiver>
        <receiver android:name=".ChargeAlert" android:exported="false">
            <intent-filter>
                <action android:name="android.intent.action.BOOT_COMPLETED" />
                <action android:name="android.intent.action.MY_PACKAGE_REPLACED" />
            </intent-filter>
        </receiver>
'''
m = m.replace('</application>', receiver + '    </application>', 1)
# Without ACCESS_NETWORK_STATE the web page always believes it is online and never hears that the connection is back.
extra = '''    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
    <uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED" />
    <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
'''
m = m.replace('</manifest>', extra + '</manifest>', 1)
if 'android.permission.INTERNET' not in m:
    m = m.replace('</manifest>', '    <uses-permission android:name="android.permission.INTERNET" />\n</manifest>')
open(p, 'w').write(m)
print(m)
