"""Registers the widget, the answer of Android's installer, and which apps Vandaag may see, in the generated AndroidManifest."""
import os, re, sys
p = sys.argv[1]
m = open(p).read()
m = m.replace('</application>', '''        <receiver android:name=".TodayWidget" android:exported="false" android:label="Vandaag">
            <intent-filter>
                <action android:name="android.appwidget.action.APPWIDGET_UPDATE" />
            </intent-filter>
            <meta-data android:name="android.appwidget.provider" android:resource="@xml/today_widget_info" />
        </receiver>
        <receiver android:name=".Installer$Answer" android:exported="false" />
    </application>''', 1)
apps = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'java', 'Apps.java')).read()
names = re.findall(r'new App\("\w+", "(\w+)"', apps)
assert len(names) > 10, names
queries = ''.join(f'        <package android:name="io.github.zonnestralen.{n}" />\n' for n in names)
m = m.replace('</manifest>', f'''    <queries>
{queries}    </queries>
    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
    <uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />
    <uses-permission android:name="android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION" />
</manifest>''', 1)
if 'android.permission.INTERNET' not in m:
    m = m.replace('</manifest>', '    <uses-permission android:name="android.permission.INTERNET" />\n</manifest>')
open(p, 'w').write(m)
