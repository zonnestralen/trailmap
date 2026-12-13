"""Registers the Spits home-screen widget in the generated AndroidManifest."""
import sys
p = sys.argv[1]
m = open(p).read()
receiver = '''        <receiver android:name=".SpitsWidget" android:exported="false" android:label="SpitsTracker">
            <intent-filter>
                <action android:name="android.appwidget.action.APPWIDGET_UPDATE" />
            </intent-filter>
            <meta-data android:name="android.appwidget.provider" android:resource="@xml/spits_widget_info" />
        </receiver>
'''
m = m.replace('</application>', receiver + '    </application>', 1)
if 'android.permission.INTERNET' not in m:
    m = m.replace('</manifest>', '    <uses-permission android:name="android.permission.INTERNET" />\n</manifest>')
open(p, 'w').write(m)
print(m)
